package nz.stridesync.data

import androidx.room.withTransaction
import nz.stridesync.AppContainer
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.FormCollapseConf
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.codec.ColumnarActivityStream
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.load.ChassisLoadCalculator
import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.HrSample
import nz.stridesync.engine.load.TrimpSexCoefficient
import nz.stridesync.engine.metrics.BiomechanicsFatigueDetector
import nz.stridesync.engine.metrics.LoadFocusCalculator
import nz.stridesync.engine.metrics.LoadFocusSample
import nz.stridesync.engine.metrics.QuarterMetrics
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Debug-only seeder generating a deterministic sample dataset that exercises:
 * - LOW (<14d, ACWR suppressed) and HIGH (28d+) baseline confidence
 * - Dual Engine vs Chassis CTL/TSB with CHASSIS_BOTTLENECK & ENGINE_BOTTLENECK mismatches
 * - Mixed LoadQuality stems (STREAM_EXACT, SUMMARY_EST, GARMIN_PROXY)
 * - Race pins + taper / big-week washes
 * - 3-Bucket Load Focus with HR-lag burst override ("incl. X burst min")
 * - EF & Decoupling steady runs including heat confounders (>= 22.0 C) and missing temp
 * - Q1-Q4 Biomechanical Fatigue rows covering FULL_DYNAMICS, FORM COLLAPSE, BASIC_WRIST, and downhill Q4
 */
object DebugInsightsSampleSeeder {

    suspend fun seedFullSampleDataset(container: AppContainer, days: Int = 45) {
        val db = container.database
        val today = LocalDate.now()
        val startDate = today.minusDays((days - 1).toLong())
        val nowUtc = System.currentTimeMillis() / 1000L

        val lthrBpm = 165
        val maxHrBpm = 186
        val restingHr = 50
        val easyPaceSecPerKm = 325.0
        val easySpeedMps = 1000.0 / easyPaceSecPerKm
        val thresholdSpeedMps = easySpeedMps * 1.25

        db.withTransaction {
            val writable = db.openHelper.writableDatabase
            writable.execSQL("DELETE FROM activity_quarters")
            writable.execSQL("DELETE FROM activity_stream_blobs")
            writable.execSQL("DELETE FROM activities")
            writable.execSQL("DELETE FROM daily_wellness")
            writable.execSQL("DELETE FROM daily_load_series")
            writable.execSQL("DELETE FROM insight_flashcards")
            writable.execSQL("DELETE FROM planned_workouts")
            writable.execSQL("DELETE FROM race_events")
            writable.execSQL("DELETE FROM personal_records")
            writable.execSQL("DELETE FROM fitness_test_results")
            writable.execSQL("DELETE FROM test_schedules")
            SportMultiplierSeeds.seedSynchronously(writable)

            val existingProfile = db.athleteAndSyncDao().getProfile()
            val profile = AthleteProfileEntity(
                id = 1,
                personaTrack = existingProfile?.personaTrack ?: PersonaTrack.TIME_GOAL,
                sexCoefficientBand = existingProfile?.sexCoefficientBand ?: SexCoefficientBand.NEUTRAL,
                ageYears = existingProfile?.ageYears ?: 34,
                mafModifier = existingProfile?.mafModifier ?: 0,
                unitSystem = existingProfile?.unitSystem ?: UnitSystem.METRIC,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
                restingHrBaseline = restingHr,
                easyPaceSecPerKm = easyPaceSecPerKm,
                hrAnchorSource = "GARMIN",
                microcycleLengthDays = existingProfile?.microcycleLengthDays ?: 12,
                runDaysPerCycle = existingProfile?.runDaysPerCycle ?: 6,
                activeMethodId = "PYRAMIDAL",
                coachNarratorEnabled = existingProfile?.coachNarratorEnabled ?: false,
                seededCtlEstimate = null,
                updatedUtc = nowUtc,
            )
            db.athleteAndSyncDao().upsertProfile(profile)
            db.athleteAndSyncDao().insertHrZoneHistory(
                HrZoneHistoryEntity(
                    effectiveFromLocal = startDate.toString(),
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                    restingHrBpm = restingHr,
                    source = "DEBUG_SEED",
                ),
            )

            val planId = "plan-debug-sample"
            db.planningAndEventsDao().deactivateOtherPlans(planId)
            db.planningAndEventsDao().upsertTrainingPlan(
                TrainingPlanEntity(
                    id = planId,
                    methodId = CoachingMethod.PYRAMIDAL.name,
                    phaseJson = """{"base":4,"build":6,"taper":2}""",
                    startLocalDate = startDate.toString(),
                    endLocalDate = today.plusDays(21).toString(),
                    microcycleLengthDays = profile.microcycleLengthDays,
                    isActive = true,
                ),
            )

            val races = buildList {
                if (days >= 30) {
                    add(
                        RaceEventEntity(
                            id = "race-past-b-bigwk",
                            planId = planId,
                            name = "Lake Hayes 10K",
                            eventDateLocal = today.minusDays(14).toString(),
                            distanceM = 10_000,
                            elevationGainM = 95.0,
                            sportKey = "ROAD_RUN",
                            priority = "SECONDARY_B",
                            bMode = "MINI_TAPER",
                            source = RaceEventSource.MANUAL,
                            taperDaysComputed = 5,
                            recoveryDaysComputed = 4,
                            status = RaceEventStatus.COMPLETED,
                            linkedActivityId = "act-seed-${today.minusDays(14)}",
                            postRaceRecalFlag = true,
                        ),
                    )
                    add(
                        RaceEventEntity(
                            id = "race-upcoming-b",
                            planId = planId,
                            name = "Wanaka Bridge 10K",
                            eventDateLocal = today.plusDays(44).toString(),
                            distanceM = 10_000,
                            elevationGainM = 140.0,
                            sportKey = "ROAD_RUN",
                            priority = "SECONDARY_B",
                            bMode = "TRAIN_THROUGH",
                            source = RaceEventSource.MANUAL,
                            taperDaysComputed = 3,
                            recoveryDaysComputed = 4,
                            status = RaceEventStatus.UPCOMING,
                        ),
                    )
                }
                add(
                    RaceEventEntity(
                        id = "race-upcoming-a",
                        planId = planId,
                        name = "Queenstown Half Marathon",
                        eventDateLocal = today.plusDays(18).toString(),
                        distanceM = 21_097,
                        elevationGainM = 160.0,
                        sportKey = "ROAD_RUN",
                        priority = "PRIMARY_A",
                        source = RaceEventSource.MANUAL,
                        taperDaysComputed = 10,
                        recoveryDaysComputed = 7,
                        status = RaceEventStatus.UPCOMING,
                    ),
                )
            }
            races.forEach { db.planningAndEventsDao().upsertRaceEvent(it) }

            val starterPlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m()
            val qualityPlan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
            val seededWorkouts = buildList {
                add(
                    PlannedWorkoutEntity(
                        id = "pw-debug-today",
                        planId = planId,
                        microcycleIndex = 4,
                        sequenceOrder = 1,
                        phase = WorkoutPhase.BUILD,
                        scheduledLocalDate = today.toString(),
                        title = starterPlan.title,
                        rationaleCode = "DEBUG_SEED",
                        targetBucket = starterPlan.targetBucket.name,
                        targetSystem = "ENGINE",
                        stepsJson = starterPlan.toStepsJson(),
                        expectedEngineLoad = 48.0,
                        expectedChassisLoad = 46.0,
                        status = PlannedWorkoutStatus.QUEUED,
                    ),
                )
                if (days >= 30) {
                    val slotSpecs = listOf(
                        Triple(1, qualityPlan.title, "BUILD_KEY") to (68.0 to 64.0),
                        Triple(2, "Pinned Cross-Train Spin 40 min", "PINNED_CROSS_TRAIN") to (44.0 to 14.0),
                        Triple(3, "Steady Aerobic 50 min", "AEROBIC_BASE") to (52.0 to 50.0),
                        Triple(5, "Pinned Rest / Mobility", "PINNED_REST") to (0.0 to 0.0),
                        Triple(6, "Long Aerobic Run 75 min", "LONG_RUN") to (78.0 to 82.0),
                        Triple(8, "Taper Threshold Touch 35 min", "TAPER_TOUCH") to (42.0 to 38.0),
                    )
                    slotSpecs.forEachIndexed { idx, (triple, loads) ->
                        val (offset, title, rationale) = triple
                        val useQuality = rationale == "BUILD_KEY"
                        val chosen = if (useQuality) qualityPlan else starterPlan.copy(title = title)
                        add(
                            PlannedWorkoutEntity(
                                id = "pw-debug-d$offset",
                                planId = planId,
                                microcycleIndex = 4,
                                sequenceOrder = idx + 2,
                                phase = if (offset >= 8) WorkoutPhase.TAPER else WorkoutPhase.BUILD,
                                scheduledLocalDate = today.plusDays(offset.toLong()).toString(),
                                title = title,
                                rationaleCode = rationale,
                                targetBucket = chosen.targetBucket.name,
                                targetSystem = if (useQuality) "DUAL_THRESHOLD" else "ENGINE",
                                stepsJson = chosen.toStepsJson(),
                                expectedEngineLoad = loads.first,
                                expectedChassisLoad = loads.second,
                                status = PlannedWorkoutStatus.QUEUED,
                            ),
                        )
                    }
                }
            }
            db.planningAndEventsDao().upsertPlannedWorkouts(seededWorkouts)

            val activities = mutableListOf<ActivityEntity>()
            val quarters = mutableListOf<ActivityQuarterEntity>()
            val blobs = mutableListOf<ActivityStreamBlobEntity>()

            for (dayIndex in 0 until days) {
                val daysAgo = (days - 1) - dayIndex
                val date = today.minusDays(daysAgo.toLong())
                val dateStr = date.toString()
                val startUtc = date.atTime(6, 30).toEpochSecond(ZoneOffset.ofHours(13))

                // Wellness entry (dip HRV/sleep during daysAgo 10..7 to trigger ENGINE_BOTTLENECK)
                val inEngineDip = days >= 25 && daysAgo in 7..10
                db.wellnessAndLoadDao().upsertWellness(
                    DailyWellnessEntity(
                        localDate = dateStr,
                        sleepScore = if (inEngineDip) 58 else 82,
                        sleepDurationS = if (inEngineDip) 21600 else 27900,
                        hrvNightlyMs = if (inEngineDip) 44.0 else 68.0,
                        hrv7dAvgMs = 66.0,
                        hrvBaselineLow = 54.0,
                        hrvBaselineHigh = 82.0,
                        restingHr = if (inEngineDip) 57 else restingHr,
                        garminReadiness = if (inEngineDip) 38 else 78,
                    ),
                )

                val actSpec = pickDayActivitySpec(days = days, daysAgo = daysAgo)
                if (actSpec != null) {
                    val actId = "act-seed-$dateStr"
                    val built = buildSeededActivity(
                        id = actId,
                        localDate = dateStr,
                        startEpochUtc = startUtc,
                        spec = actSpec,
                        restingHr = restingHr,
                        lthrBpm = lthrBpm,
                        maxHrBpm = maxHrBpm,
                        easySpeedMps = easySpeedMps,
                        thresholdSpeedMps = thresholdSpeedMps,
                    )
                    activities += built.activity
                    quarters += built.quarters
                    built.streamBlob?.let { blobs += it }
                }
            }

            db.activityDao().upsertActivities(activities)
            if (quarters.isNotEmpty()) db.activityDao().upsertQuarters(quarters)
            blobs.forEach { db.activityDao().upsertStreamBlob(it) }

            if (days >= 30) {
                val sampleRecords = listOf(
                    PersonalRecordEntity(
                        id = "pb-seed-5k-official",
                        recordKey = PersonalRecordKey.D_5K,
                        valueNumeric = 1245.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(120).toString(),
                        sortEpochUtc = today.minusDays(120).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
                        surface = "ROAD",
                        eventOrRouteName = "Wellington 5K",
                        status = PersonalRecordStatus.CONFIRMED,
                        isCurrentAnchor = true,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-10k-year",
                        recordKey = PersonalRecordKey.D_10K,
                        valueNumeric = 2610.0,
                        datePrecision = DbDatePrecision.YEAR,
                        dateLabel = "2022",
                        sortEpochUtc = LocalDate.of(2022, 6, 1).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
                        surface = "ROAD",
                        eventOrRouteName = "Christchurch 10K",
                        status = PersonalRecordStatus.CONFIRMED,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-5k-cand",
                        recordKey = PersonalRecordKey.D_5K,
                        valueNumeric = 1218.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(1).toString(),
                        sortEpochUtc = today.minusDays(1).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "ROAD",
                        linkedActivityId = "act-seed-${today.minusDays(1)}",
                        status = PersonalRecordStatus.CANDIDATE,
                        isGpsSuspect = false,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-400m-gps",
                        recordKey = PersonalRecordKey.D_400M,
                        valueNumeric = 41.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(2).toString(),
                        sortEpochUtc = today.minusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "ROAD",
                        status = PersonalRecordStatus.CANDIDATE,
                        isGpsSuspect = true,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-max-dist",
                        recordKey = PersonalRecordKey.MAX_DIST_M,
                        valueNumeric = 24200.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(22).toString(),
                        sortEpochUtc = today.minusDays(22).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "TRAIL",
                        status = PersonalRecordStatus.CONFIRMED,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-max-dur",
                        recordKey = PersonalRecordKey.MAX_DUR_S,
                        valueNumeric = 6000.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(22).toString(),
                        sortEpochUtc = today.minusDays(22).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "TRAIL",
                        status = PersonalRecordStatus.CONFIRMED,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-max-elev",
                        recordKey = PersonalRecordKey.MAX_ELEV_M,
                        valueNumeric = 780.0,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(22).toString(),
                        sortEpochUtc = today.minusDays(22).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "TRAIL",
                        status = PersonalRecordStatus.CONFIRMED,
                    ),
                    PersonalRecordEntity(
                        id = "pb-seed-max-7d",
                        recordKey = PersonalRecordKey.MAX_7D_KM,
                        valueNumeric = 64.5,
                        datePrecision = DbDatePrecision.EXACT,
                        dateLabel = today.minusDays(18).toString(),
                        sortEpochUtc = today.minusDays(18).atStartOfDay().toEpochSecond(ZoneOffset.UTC),
                        entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                        surface = "ROAD",
                        status = PersonalRecordStatus.CONFIRMED,
                    ),
                )
                db.testsAndRecordsDao().upsertPersonalRecords(sampleRecords)

                val broncoPrior = nz.stridesync.engine.tests.FitnessTestsCalculator.evaluateBronco(300.0)
                val broncoLatest = nz.stridesync.engine.tests.FitnessTestsCalculator.evaluateBronco(295.0, 300.0)
                db.testsAndRecordsDao().upsertFitnessTestResult(
                    FitnessTestResultEntity(
                        id = "test-seed-bronco-1",
                        testType = "BRONCO",
                        performedLocalDate = today.minusDays(60).toString(),
                        finishTimeS = 300.0,
                        distanceM = 1200.0,
                        turnAdjustedSpeedMps = broncoPrior.turnAdjustedSpeedMps,
                        noiseFlag = false,
                        surface = "TURF",
                    ),
                )
                db.testsAndRecordsDao().upsertFitnessTestResult(
                    FitnessTestResultEntity(
                        id = "test-seed-bronco-2",
                        testType = "BRONCO",
                        performedLocalDate = today.minusDays(10).toString(),
                        finishTimeS = 295.0,
                        distanceM = 1200.0,
                        turnAdjustedSpeedMps = broncoLatest.turnAdjustedSpeedMps,
                        noiseFlag = broncoLatest.noiseFlag == 1,
                        surface = "TURF",
                    ),
                )
                db.testsAndRecordsDao().upsertFitnessTestResult(
                    FitnessTestResultEntity(
                        id = "test-seed-maf-1",
                        testType = "MAF_5K",
                        performedLocalDate = today.minusDays(50).toString(),
                        finishTimeS = 1650.0,
                        distanceM = 5000.0,
                        avgHrBpm = 144.0,
                        surface = "ROAD",
                    ),
                )
                db.testsAndRecordsDao().upsertTestSchedule(
                    TestScheduleEntity(
                        testType = "MAF_5K",
                        enabled = true,
                        retestIntervalDays = 42,
                        lastRemindedDate = today.minusDays(50).toString(),
                    ),
                )
            }

            db.athleteAndSyncDao().ensureSyncStateRow()
            db.athleteAndSyncDao().upsertSyncState(
                nz.stridesync.core.database.entity.SyncStateEntity(
                    id = 1,
                    lastPullUtc = nowUtc,
                    lastRecomputeDate = null,
                    earliestDirtyDate = startDate.toString(),
                    importedFitCount = activities.size,
                ),
            )
        }

        container.recomputeCoordinator.recomputeIfDirty(
            endLocalDateOverride = today.toString(),
            importedFitDelta = 0,
            lastPullUtc = nowUtc,
        )
    }

    private enum class SeedKind {
        STEADY_LOW_FULL,
        STEADY_LOW_WRIST,
        HEAT_STEADY,
        NO_TEMP_STEADY,
        LONG_DOWNHILL_Q4,
        LONG_COLLAPSE_FULL,
        BURST_STRIDES_STREAM,
        THRESHOLD_HIGH,
        HEAVY_TRAIL_IMPACT,
        CROSS_TRAIN_CYCLE,
        SWIM_ENGINE_SESSION,
        SUMMARY_EST_RUN,
        GARMIN_PROXY_RUN,
    }

    private data class DayActivitySpec(
        val kind: SeedKind,
        val daysAgo: Int,
    )

    private fun pickDayActivitySpec(days: Int, daysAgo: Int): DayActivitySpec? {
        if (days <= 14) {
            return when (daysAgo) {
                8 -> DayActivitySpec(SeedKind.STEADY_LOW_WRIST, daysAgo)
                6 -> DayActivitySpec(SeedKind.BURST_STRIDES_STREAM, daysAgo)
                5 -> DayActivitySpec(SeedKind.HEAT_STEADY, daysAgo)
                3 -> DayActivitySpec(SeedKind.LONG_DOWNHILL_Q4, daysAgo)
                1 -> DayActivitySpec(SeedKind.STEADY_LOW_FULL, daysAgo)
                else -> null
            }
        }

        return when (daysAgo) {
            // Early build (<15 CTL -> ACWR suppressed) + summary/proxy stems
            43 -> DayActivitySpec(SeedKind.SUMMARY_EST_RUN, daysAgo)
            41 -> DayActivitySpec(SeedKind.STEADY_LOW_WRIST, daysAgo)
            39 -> DayActivitySpec(SeedKind.GARMIN_PROXY_RUN, daysAgo)
            37 -> DayActivitySpec(SeedKind.STEADY_LOW_FULL, daysAgo)
            35 -> DayActivitySpec(SeedKind.THRESHOLD_HIGH, daysAgo)
            34 -> DayActivitySpec(SeedKind.STEADY_LOW_WRIST, daysAgo)
            33 -> DayActivitySpec(SeedKind.LONG_COLLAPSE_FULL, daysAgo)
            32 -> DayActivitySpec(SeedKind.HEAT_STEADY, daysAgo)
            31 -> DayActivitySpec(SeedKind.NO_TEMP_STEADY, daysAgo)
            // Rest days 30..25 let Engine TSB climb >= -5 before downhill trail impact block
            // Heavy trail/eccentric impact block with easy Engine load -> CHASSIS_BOTTLENECK (daysAgo 24..22)
            24 -> DayActivitySpec(SeedKind.HEAVY_TRAIL_IMPACT, daysAgo)
            23 -> DayActivitySpec(SeedKind.HEAVY_TRAIL_IMPACT, daysAgo)
            22 -> DayActivitySpec(SeedKind.HEAVY_TRAIL_IMPACT, daysAgo)
            19 -> DayActivitySpec(SeedKind.CROSS_TRAIN_CYCLE, daysAgo)
            17 -> DayActivitySpec(SeedKind.STEADY_LOW_FULL, daysAgo)
            14 -> DayActivitySpec(SeedKind.THRESHOLD_HIGH, daysAgo) // Past Lake Hayes 10K
            // Recovery & low-impact cross-train so Chassis TSB turns positive before Engine Bottleneck
            12 -> DayActivitySpec(SeedKind.CROSS_TRAIN_CYCLE, daysAgo)
            // Engine strain block with zero Chassis impact -> ENGINE_BOTTLENECK (daysAgo 10..8)
            10 -> DayActivitySpec(SeedKind.SWIM_ENGINE_SESSION, daysAgo)
            9 -> DayActivitySpec(SeedKind.SWIM_ENGINE_SESSION, daysAgo)
            8 -> DayActivitySpec(SeedKind.HEAT_STEADY, daysAgo)
            6 -> DayActivitySpec(SeedKind.LONG_COLLAPSE_FULL, daysAgo)
            // Fresh taper & recent steady runs returning to GREEN_BOTH
            4 -> DayActivitySpec(SeedKind.LONG_DOWNHILL_Q4, daysAgo)
            2 -> DayActivitySpec(SeedKind.STEADY_LOW_FULL, daysAgo)
            1 -> DayActivitySpec(SeedKind.BURST_STRIDES_STREAM, daysAgo)
            else -> null
        }
    }

    private data class BuiltSeedActivity(
        val activity: ActivityEntity,
        val quarters: List<ActivityQuarterEntity>,
        val streamBlob: ActivityStreamBlobEntity?,
    )

    private fun buildSeededActivity(
        id: String,
        localDate: String,
        startEpochUtc: Long,
        spec: DayActivitySpec,
        restingHr: Int,
        lthrBpm: Int,
        maxHrBpm: Int,
        easySpeedMps: Double,
        thresholdSpeedMps: Double,
    ): BuiltSeedActivity {
        val progressFactor = ((45 - spec.daysAgo).coerceIn(0, 45)) / 45.0

        val sportKey = when (spec.kind) {
            SeedKind.HEAVY_TRAIL_IMPACT -> "TRAIL_RUN"
            SeedKind.CROSS_TRAIN_CYCLE -> "CYCLING"
            SeedKind.SWIM_ENGINE_SESSION -> "SWIM"
            else -> "ROAD_RUN"
        }

        val durationS = when (spec.kind) {
            SeedKind.LONG_COLLAPSE_FULL -> 4920 // 82m
            SeedKind.LONG_DOWNHILL_Q4 -> 4320 // 72m
            SeedKind.HEAVY_TRAIL_IMPACT -> 6000 // 100m
            SeedKind.HEAT_STEADY -> 2880 // 48m
            SeedKind.STEADY_LOW_FULL, SeedKind.STEADY_LOW_WRIST, SeedKind.NO_TEMP_STEADY -> 2700 // 45m
            SeedKind.BURST_STRIDES_STREAM -> 2400 // 40m
            SeedKind.THRESHOLD_HIGH -> 3000 // 50m
            SeedKind.CROSS_TRAIN_CYCLE -> 3300 // 55m
            SeedKind.SWIM_ENGINE_SESSION -> 3600 // 60m
            SeedKind.SUMMARY_EST_RUN, SeedKind.GARMIN_PROXY_RUN -> 2100 // 35m
        }

        val avgHr = when (spec.kind) {
            SeedKind.THRESHOLD_HIGH -> 161.0
            SeedKind.SWIM_ENGINE_SESSION -> 166.0
            SeedKind.HEAVY_TRAIL_IMPACT -> 102.0
            SeedKind.HEAT_STEADY -> 149.0
            SeedKind.BURST_STRIDES_STREAM -> 145.0
            SeedKind.CROSS_TRAIN_CYCLE -> 134.0
            else -> 143.0
        }

        // Gradually improving pace over the 45 days for realistic EF & MAF trend
        val speedMps = when (spec.kind) {
            SeedKind.THRESHOLD_HIGH -> thresholdSpeedMps
            SeedKind.HEAVY_TRAIL_IMPACT -> easySpeedMps * 1.05
            SeedKind.CROSS_TRAIN_CYCLE, SeedKind.SWIM_ENGINE_SESSION -> easySpeedMps
            SeedKind.HEAT_STEADY -> easySpeedMps * 0.97
            else -> easySpeedMps * (0.96 + progressFactor * 0.08)
        }
        val distanceM = speedMps * durationS
        val avgPace = 1000.0 / speedMps
        val elevGain = when (spec.kind) {
            SeedKind.HEAVY_TRAIL_IMPACT -> 520.0
            SeedKind.LONG_DOWNHILL_Q4 -> 180.0
            SeedKind.STEADY_LOW_WRIST -> 0.0
            else -> 45.0
        }
        val elevLoss = when (spec.kind) {
            SeedKind.HEAVY_TRAIL_IMPACT -> 950.0
            SeedKind.LONG_DOWNHILL_Q4 -> 420.0
            else -> elevGain
        }

        val avgTempC = when (spec.kind) {
            SeedKind.HEAT_STEADY -> if (spec.daysAgo > 15) 24.8 else 26.2
            SeedKind.NO_TEMP_STEADY -> null
            else -> 16.5
        }
        val heatConfounder = avgTempC != null && avgTempC >= 22.0

        val isSteady = spec.kind in setOf(
            SeedKind.STEADY_LOW_FULL,
            SeedKind.STEADY_LOW_WRIST,
            SeedKind.HEAT_STEADY,
            SeedKind.NO_TEMP_STEADY,
            SeedKind.LONG_COLLAPSE_FULL,
            SeedKind.LONG_DOWNHILL_Q4,
        )
        val ef = if (sportKey != "CYCLING" && sportKey != "SWIM") (speedMps * 60.0) / avgHr else null
        val decouplingPct = when (spec.kind) {
            SeedKind.HEAT_STEADY -> if (spec.daysAgo > 15) 7.3 else 9.2
            SeedKind.LONG_COLLAPSE_FULL -> 8.6
            SeedKind.STEADY_LOW_FULL, SeedKind.STEADY_LOW_WRIST, SeedKind.NO_TEMP_STEADY ->
                (4.6 - progressFactor * 2.4).coerceIn(1.8, 5.2)
            SeedKind.LONG_DOWNHILL_Q4 -> 3.9
            else -> null
        }

        val loadQuality = when (spec.kind) {
            SeedKind.SUMMARY_EST_RUN -> LoadQuality.SUMMARY_EST
            SeedKind.GARMIN_PROXY_RUN -> LoadQuality.GARMIN_PROXY
            else -> LoadQuality.STREAM_EXACT
        }

        // Build real 5s columnar stream for BURST_STRIDES_STREAM so LoadFocus time & burst min come from actual decoding
        val streamBlob: ActivityStreamBlobEntity?
        val engineLoadRaw: Double
        val lowAer: Double
        val highAer: Double
        val anaer: Double

        if (spec.kind == SeedKind.BURST_STRIDES_STREAM) {
            val stepS = 5
            val count = durationS / stepS
            val ts = FloatArray(count) { (it * stepS).toFloat() }
            val hrArr = FloatArray(count) { idx ->
                // HR stays in Z2/low Z3 (~144-154) even during short 20s bursts -> triggers HR-lag override!
                if (idx % 30 in 0..3) 153f else 142f
            }
            val spArr = FloatArray(count) { idx ->
                // Every 150s, a 20s (4 samples = 20s >= 10s) fast burst >= 120% thresholdSpeedMps
                if (idx in 20 until count - 10 && idx % 30 in 0..3) {
                    (thresholdSpeedMps * 1.28).toFloat()
                } else {
                    speedMps.toFloat()
                }
            }
            val cadArr = FloatArray(count) { 176f }
            val elevArr = FloatArray(count) { 120f }
            val gctArr = FloatArray(count) { 238f }
            val voArr = FloatArray(count) { 82f }
            val stream = ColumnarActivityStream(stepS, ts, hrArr, spArr, cadArr, elevArr, gctArr, voArr)
            val encoded = StreamBlobCodec.encode(stream, targetIntervalS = 5)
            streamBlob = ActivityStreamBlobEntity(id, encoded.sampleIntervalS, encoded.codec, encoded.blob)

            val focusSamples = (0 until count).map { i ->
                LoadFocusSample(stepS.toDouble(), hrArr[i].toDouble(), spArr[i].toDouble())
            }
            val breakdown = LoadFocusCalculator.calculate(
                samples = focusSamples,
                restingHrBpm = restingHr,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
                sex = TrimpSexCoefficient.NEUTRAL,
                wEngine = 1.0,
                thresholdSpeedMps = thresholdSpeedMps,
            )
            engineLoadRaw = breakdown.engineLoadRaw
            lowAer = breakdown.lowAerLoad
            highAer = breakdown.highAerLoad
            anaer = breakdown.anaerLoad
        } else {
            streamBlob = null
            val wEng = when (sportKey) {
                "CYCLING" -> 0.90
                "SWIM" -> 0.80
                else -> 1.00
            }
            val raw = EngineLoadCalculator.calculateFromStream(
                samples = listOf(HrSample(durationS.toDouble(), avgHr)),
                restingHrBpm = restingHr,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
                sex = TrimpSexCoefficient.NEUTRAL,
                wEngine = wEng,
            ).engineLoadRaw
            engineLoadRaw = raw
            when (spec.kind) {
                SeedKind.THRESHOLD_HIGH, SeedKind.SWIM_ENGINE_SESSION -> {
                    lowAer = raw * 0.25
                    highAer = raw * 0.70
                    anaer = raw * 0.05
                }
                SeedKind.HEAVY_TRAIL_IMPACT -> {
                    lowAer = raw * 0.85
                    highAer = raw * 0.15
                    anaer = 0.0
                }
                else -> {
                    lowAer = raw * 0.90
                    highAer = raw * 0.10
                    anaer = 0.0
                }
            }
        }

        val wCha = when (sportKey) {
            "TRAIL_RUN" -> 1.15
            "CYCLING" -> 0.30
            "SWIM" -> 0.00
            else -> 1.00
        }
        val fSurface = if (sportKey == "TRAIL_RUN") 1.08 else 1.00
        val chassisLoad = ChassisLoadCalculator.calculate(
            durationMinutes = durationS / 60.0,
            wChassis = wCha,
            fSurface = fSurface,
            gapSpeedMps = speedMps,
            easySpeedMps = easySpeedMps,
            elevationGainM = elevGain,
            elevationLossM = elevLoss,
        )

        // Quarters for runs >= 30 min (exclude cycling)
        val actQuarters = if (sportKey != "CYCLING" && sportKey != "SWIM" && durationS >= 1800) {
            buildQuartersForSeed(
                activityId = id,
                kind = spec.kind,
                baseHr = avgHr,
                basePace = avgPace,
            )
        } else {
            emptyList()
        }

        val bioResult = if (actQuarters.size == 4) {
            val q2 = actQuarters[1]
            val q4 = actQuarters[3]
            BiomechanicsFatigueDetector.evaluateFromQuarters(
                durationSeconds = durationS,
                q2 = QuarterMetrics(q2.avgHr, q2.avgPaceSecPerKm?.let { 1000.0 / it }, q2.avgCadenceSpm, q2.avgGctMs, q2.avgVoMm, q2.avgGradePct ?: 0.0),
                q4 = QuarterMetrics(q4.avgHr, q4.avgPaceSecPerKm?.let { 1000.0 / it }, q4.avgCadenceSpm, q4.avgGctMs, q4.avgVoMm, q4.avgGradePct ?: 0.0),
            )
        } else {
            null
        }

        val formConf = when (bioResult?.confidence) {
            nz.stridesync.engine.metrics.BiomechanicalConfidence.FULL_DYNAMICS -> FormCollapseConf.FULL_DYNAMICS
            nz.stridesync.engine.metrics.BiomechanicalConfidence.BASIC_WRIST -> FormCollapseConf.BASIC_WRIST
            else -> FormCollapseConf.NONE
        }

        val activity = ActivityEntity(
            id = id,
            sourcePriority = if (loadQuality == LoadQuality.STREAM_EXACT) 1 else 3,
            sportKey = sportKey,
            startEpochUtc = startEpochUtc,
            utcOffsetMinutes = 780,
            localDate = localDate,
            durationActiveS = durationS,
            durationElapsedS = durationS + 45,
            distanceM = distanceM,
            elevationGainM = elevGain,
            elevationLossM = elevLoss,
            avgHr = avgHr,
            maxHr = (avgHr + 18.0).coerceAtMost(maxHrBpm.toDouble()),
            avgPaceSecPerKm = avgPace,
            gapPaceSecPerKm = if (spec.kind == SeedKind.STEADY_LOW_WRIST) null else avgPace * 0.985,
            avgCadenceSpm = 174.0,
            avgGctMs = if (formConf == FormCollapseConf.FULL_DYNAMICS) 244.0 else null,
            avgVoMm = if (formConf == FormCollapseConf.FULL_DYNAMICS) 84.0 else null,
            avgTempC = avgTempC,
            hasStreams = streamBlob != null,
            hasRunningDynamics = formConf == FormCollapseConf.FULL_DYNAMICS,
            loadQuality = loadQuality,
            engineLoadRaw = engineLoadRaw,
            chassisLoad = chassisLoad,
            lowAerLoad = lowAer,
            highAerLoad = highAer,
            anaerLoad = anaer,
            isSteadyState = isSteady,
            efficiencyFactor = ef,
            decouplingPct = decouplingPct,
            heatConfounder = heatConfounder,
            formCollapseFlag = bioResult?.formCollapseFlag ?: false,
            formCollapseConf = formConf,
        )

        return BuiltSeedActivity(activity, actQuarters, streamBlob)
    }

    private fun buildQuartersForSeed(
        activityId: String,
        kind: SeedKind,
        baseHr: Double,
        basePace: Double,
    ): List<ActivityQuarterEntity> {
        val isFullDynamics = kind in setOf(
            SeedKind.STEADY_LOW_FULL,
            SeedKind.LONG_COLLAPSE_FULL,
            SeedKind.BURST_STRIDES_STREAM,
            SeedKind.THRESHOLD_HIGH,
            SeedKind.HEAVY_TRAIL_IMPACT,
        )
        val isCollapse = kind == SeedKind.LONG_COLLAPSE_FULL
        val isDownhill = kind == SeedKind.LONG_DOWNHILL_Q4
        val isHeat = kind == SeedKind.HEAT_STEADY

        return (1..4).map { qIdx ->
            val hrOffset = when {
                isCollapse -> listOf(-3.0, 0.0, 3.5, 6.5)[qIdx - 1]
                isHeat -> listOf(-2.0, 0.0, 2.5, 5.0)[qIdx - 1]
                else -> listOf(-3.0, 0.0, 1.0, 2.0)[qIdx - 1]
            }
            val cadOffset = when {
                isCollapse -> listOf(1.0, 0.0, -3.5, -7.5)[qIdx - 1]
                else -> listOf(0.5, 0.0, -0.5, -1.5)[qIdx - 1]
            }
            val paceOffset = when {
                isCollapse -> listOf(2.0, 0.0, 4.0, 11.0)[qIdx - 1]
                else -> listOf(3.0, 0.0, -1.0, -2.0)[qIdx - 1]
            }
            val gct = if (isFullDynamics) {
                val gctOff = if (isCollapse) listOf(-2.0, 0.0, 8.0, 16.0)[qIdx - 1] else listOf(-1.0, 0.0, 2.0, 4.0)[qIdx - 1]
                240.0 + gctOff
            } else null

            val vo = if (isFullDynamics) {
                val voOff = if (isCollapse) listOf(-0.5, 0.0, 2.8, 5.8)[qIdx - 1] else listOf(-0.4, 0.0, 0.6, 1.4)[qIdx - 1]
                82.0 + voOff
            } else null

            val grade = if (isDownhill && qIdx == 4) -4.5 else 0.4

            ActivityQuarterEntity(
                activityId = activityId,
                quarterIndex = qIdx,
                avgHr = baseHr + hrOffset,
                avgPaceSecPerKm = basePace + paceOffset,
                avgCadenceSpm = 174.0 + cadOffset,
                avgGctMs = gct,
                avgVoMm = vo,
                avgGradePct = grade,
            )
        }
    }
}
