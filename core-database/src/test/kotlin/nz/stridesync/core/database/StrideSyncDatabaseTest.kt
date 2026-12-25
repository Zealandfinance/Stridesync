package nz.stridesync.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.codec.ColumnarActivityStream
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import nz.stridesync.engine.garmin.ActivityDeduplicator
import nz.stridesync.engine.garmin.ActivitySourceKind
import nz.stridesync.engine.garmin.IngestedActivityCandidate
import nz.stridesync.engine.garmin.LocalDateAnchor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StrideSyncDatabaseTest {

    private lateinit var db: StrideSyncDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = StrideSyncDatabase.createInMemory(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `all 9 sport_multipliers defaults are pre-seeded on DB creation`() = runBlocking {
        val multipliers = db.athleteAndSyncDao().getAllSportMultipliers()
        assertEquals(9, multipliers.size)

        val byKey = multipliers.associateBy { it.sportKey }
        assertEquals(
            setOf(
                "ROAD_RUN",
                "TRAIL_RUN",
                "TRACK",
                "TREADMILL",
                "CYCLING",
                "FIELD_SPORT",
                "GYM_LEGS",
                "HIKE_WALK",
                "SWIM",
            ),
            byKey.keys,
        )

        val road = byKey.getValue("ROAD_RUN")
        assertEquals(1.00, road.engineWeight, 1e-6)
        assertEquals(1.00, road.chassisWeight, 1e-6)
        assertEquals(1.00, road.defaultSurfaceFactor, 1e-6)
        assertTrue(road.countsAsRunKm)

        val trail = byKey.getValue("TRAIL_RUN")
        assertEquals(1.15, trail.chassisWeight, 1e-6)
        assertEquals(1.08, trail.defaultSurfaceFactor, 1e-6)
        assertTrue(trail.countsAsRunKm)

        val cycling = byKey.getValue("CYCLING")
        assertEquals(0.90, cycling.engineWeight, 1e-6)
        assertEquals(0.30, cycling.chassisWeight, 1e-6)
        assertFalse(cycling.countsAsRunKm)

        val swim = byKey.getValue("SWIM")
        assertEquals(0.80, swim.engineWeight, 1e-6)
        assertEquals(0.00, swim.chassisWeight, 1e-6)
        assertFalse(swim.countsAsRunKm)

        // sync_state singleton row also initialized
        val syncState = db.athleteAndSyncDao().getSyncState()
        assertNotNull(syncState)
        assertEquals(1, syncState!!.id)
        assertEquals(0, syncState.importedFitCount)
    }

    @Test
    fun `GZIP_COL_F32_V1 codec round-trips 1s and 5s streams and preserves NaN wrist-only channels`() {
        val count = 10
        val stream1s = ColumnarActivityStream(
            sampleIntervalS = 1,
            timestampS = FloatArray(count) { it.toFloat() },
            hrBpm = FloatArray(count) { 140f + it },
            speedMps = FloatArray(count) { 3.5f },
            cadenceSpm = FloatArray(count) { 174f },
            elevM = FloatArray(count) { Float.NaN },
            gctMs = FloatArray(count) { Float.NaN },
            voMm = FloatArray(count) { Float.NaN },
        )
        val encoded1s = StreamBlobCodec.encode(stream1s, targetIntervalS = 1)
        assertEquals(StreamBlobCodec.CODEC_NAME, encoded1s.codec)
        assertEquals(1, encoded1s.sampleIntervalS)
        val decoded1s = StreamBlobCodec.decode(encoded1s.blob)
        assertEquals(stream1s, decoded1s)

        val encoded5s = StreamBlobCodec.encode(stream1s, targetIntervalS = 5)
        assertEquals(5, encoded5s.sampleIntervalS)
        val decoded5s = StreamBlobCodec.decode(encoded5s.blob)
        assertEquals(2, decoded5s.size)
        assertEquals(0f, decoded5s.timestampS[0], 1e-5f)
        assertEquals(5f, decoded5s.timestampS[1], 1e-5f)
        assertEquals(142f, decoded5s.hrBpm[0], 1e-4f)
        assertEquals(147f, decoded5s.hrBpm[1], 1e-4f)
        assertTrue(decoded5s.gctMs[0].isNaN())
        assertTrue(decoded5s.voMm[0].isNaN())
    }

    @Test
    fun `F11 Room persists DST local_date NZDT and merges priority 1 over priority 3 webhook`() = runBlocking {
        val nzdtEpochUtc = 1797958800L // 2026-12-22T17:00:00Z -> 2026-12-23T06:00:00+13:00
        val derivedDate = LocalDateAnchor.deriveLocalDateIso(nzdtEpochUtc, utcOffsetMinutes = 780)
        assertEquals("2026-12-23", derivedDate)

        // Verify 1766422800L also shifts Dec 22 UTC -> Dec 23 NZDT
        assertEquals(
            LocalDate.of(2025, 12, 23),
            LocalDateAnchor.deriveLocalDate(1766422800L, utcOffsetMinutes = 780),
        )

        val webhookCandidate = IngestedActivityCandidate(
            id = "act-wh",
            sourceKind = ActivitySourceKind.WEBHOOK_JSON,
            startEpochUtcSeconds = nzdtEpochUtc,
            utcOffsetMinutes = 780,
            sport = "ROAD_RUN",
            durationSeconds = 2500.0,
            distanceMeters = 10020.0,
            title = "Morning Tempo",
            garminActivityId = "garmin-1001",
            hasStreams = false,
        )
        val fitCandidate = IngestedActivityCandidate(
            id = "act-fit",
            sourceKind = ActivitySourceKind.MANUAL_FIT_FULL,
            startEpochUtcSeconds = nzdtEpochUtc + 12L,
            utcOffsetMinutes = 780,
            sport = "ROAD_RUN",
            durationSeconds = 2470.0,
            distanceMeters = 10000.0,
            title = null,
            garminActivityId = null,
            hasStreams = true,
        )
        val merged = ActivityDeduplicator.deduplicate(listOf(webhookCandidate, fitCandidate)).single()

        db.activityDao().upsertActivity(
            ActivityEntity(
                id = merged.id,
                garminActivityId = merged.garminActivityId,
                fitSha256 = "sha-abc-123",
                sourcePriority = merged.sourceKind.priority,
                sportKey = "ROAD_RUN",
                startEpochUtc = merged.startEpochUtcSeconds,
                utcOffsetMinutes = merged.utcOffsetMinutes,
                localDate = derivedDate,
                durationActiveS = merged.durationSeconds.toInt(),
                durationElapsedS = merged.durationSeconds.toInt(),
                distanceM = merged.distanceMeters,
                hasStreams = merged.hasStreams,
                loadQuality = LoadQuality.STREAM_EXACT,
                engineLoadRaw = 82.0,
                chassisLoad = 64.0,
            ),
        )

        // Separate run 45 s apart stays distinct
        db.activityDao().upsertActivity(
            ActivityEntity(
                id = "act-sep",
                sourcePriority = 1,
                sportKey = "ROAD_RUN",
                startEpochUtc = nzdtEpochUtc + 45L,
                utcOffsetMinutes = 780,
                localDate = derivedDate,
                durationActiveS = 1800,
                durationElapsedS = 1800,
                distanceM = 6000.0,
                hasStreams = true,
                loadQuality = LoadQuality.STREAM_EXACT,
            ),
        )

        val rows = db.activityDao().getActivitiesFromDate("2026-12-23")
        assertEquals(2, rows.size)
        val canonical = db.activityDao().findByGarminActivityId("garmin-1001")
        assertNotNull(canonical)
        assertEquals(1, canonical!!.sourcePriority)
        assertEquals(10000.0, canonical.distanceM, 1e-6)
        assertEquals("2026-12-23", canonical.localDate)
    }

    @Test
    fun `F15 PB candidate isolation leaves CONFIRMED untouched and all 16 tables work together`() = runBlocking {
        val dao = db.testsAndRecordsDao()
        val confirmed5k = PersonalRecordEntity(
            id = "pb-5k-conf",
            recordKey = PersonalRecordKey.D_5K,
            valueNumeric = 1185.0,
            datePrecision = DbDatePrecision.EXACT,
            dateLabel = "2026-06-15",
            sortEpochUtc = 1781481600L,
            entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
            status = PersonalRecordStatus.CONFIRMED,
            isGpsSuspect = false,
        )
        dao.upsertPersonalRecord(confirmed5k)

        val incomingCandidate5k = PersonalRecordEntity(
            id = "pb-5k-cand",
            recordKey = PersonalRecordKey.D_5K,
            valueNumeric = 1140.0,
            datePrecision = DbDatePrecision.EXACT,
            dateLabel = "2026-12-23",
            sortEpochUtc = 1798000000L,
            entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
            status = PersonalRecordStatus.CANDIDATE,
            isGpsSuspect = false,
        )
        val gpsSpike400m = PersonalRecordEntity(
            id = "pb-400m-spike",
            recordKey = PersonalRecordKey.D_400M,
            valueNumeric = 41.0,
            datePrecision = DbDatePrecision.EXACT,
            dateLabel = "2026-12-23",
            sortEpochUtc = 1798000000L,
            entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
            status = PersonalRecordStatus.CANDIDATE,
            isGpsSuspect = true,
        )
        dao.upsertPersonalRecords(listOf(incomingCandidate5k, gpsSpike400m))

        val confirmedRows = dao.getConfirmedByRecordKey(PersonalRecordKey.D_5K)
        assertEquals(1, confirmedRows.size)
        assertEquals(1185.0, confirmedRows.single().valueNumeric, 1e-6)

        val candidateRows = dao.getRecordsByStatus(PersonalRecordStatus.CANDIDATE)
        assertEquals(2, candidateRows.size)
        assertTrue(candidateRows.any { it.id == "pb-400m-spike" && it.isGpsSuspect })

        // Smoke write across remaining tables (16 total) including planned_workouts.TEST_DAY & linked_event_id
        db.athleteAndSyncDao().upsertProfile(
            AthleteProfileEntity(
                personaTrack = PersonaTrack.TIME_GOAL,
                updatedUtc = 1798000000L,
            ),
        )
        db.athleteAndSyncDao().insertHrZoneHistory(
            HrZoneHistoryEntity(effectiveFromLocal = "2026-12-01", lthrBpm = 170, maxHrBpm = 190, source = "MANUAL"),
        )
        db.activityDao().upsertActivity(
            ActivityEntity(
                id = "act-1",
                sourcePriority = 1,
                sportKey = "ROAD_RUN",
                startEpochUtc = 1798000000L,
                utcOffsetMinutes = 780,
                localDate = "2026-12-23",
                durationActiveS = 1800,
                durationElapsedS = 1800,
                loadQuality = LoadQuality.STREAM_EXACT,
            ),
        )
        db.activityDao().upsertQuarters(
            (1..4).map { ActivityQuarterEntity("act-1", it, avgHr = 145.0) },
        )
        db.activityDao().upsertStreamBlob(
            ActivityStreamBlobEntity("act-1", 1, StreamBlobCodec.CODEC_NAME, byteArrayOf(1, 2, 3)),
        )
        db.wellnessAndLoadDao().upsertWellness(
            DailyWellnessEntity(localDate = "2026-12-23", sleepScore = 82),
        )
        db.wellnessAndLoadDao().upsertLoadSeries(
            listOf(DailyLoadSeriesEntity(localDate = "2026-12-23", engineCtl = 40.0)),
        )
        db.planningAndEventsDao().upsertTrainingPlan(
            TrainingPlanEntity("plan-1", "PYRAMIDAL", "{}", "2026-12-01", "2027-03-21", 7),
        )
        db.planningAndEventsDao().upsertRaceEvent(
            RaceEventEntity(
                id = "evt-1",
                planId = "plan-1",
                name = "Test 10k",
                eventDateLocal = "2027-03-21",
                distanceM = 10000,
                priority = "PRIMARY_A",
                taperDaysComputed = 10,
                recoveryDaysComputed = 5,
            ),
        )
        db.planningAndEventsDao().upsertPlannedWorkouts(
            listOf(
                PlannedWorkoutEntity(
                    id = "wo-1",
                    planId = "plan-1",
                    microcycleIndex = 1,
                    sequenceOrder = 1,
                    phase = WorkoutPhase.TEST_DAY,
                    scheduledLocalDate = "2026-12-23",
                    title = "Bronco Test",
                    rationaleCode = "TEST_REASSESS",
                    targetBucket = "ANAEROBIC",
                    targetSystem = "PACE_VDOT",
                    stepsJson = "{}",
                    expectedEngineLoad = 55.0,
                    expectedChassisLoad = 70.0,
                    status = PlannedWorkoutStatus.QUEUED,
                    linkedEventId = "evt-1",
                ),
            ),
        )
        db.planningAndEventsDao().upsertInsightFlashcards(
            listOf(
                InsightFlashcardEntity(
                    id = "fc-1",
                    createdLocalDate = "2026-12-23",
                    personaTrack = "TIME_GOAL",
                    category = InsightCategory.MAF,
                    severity = InsightSeverity.INFO,
                    metricSnapshotJson = "{}",
                    templateHeadline = "MAF Baseline",
                    templateBody = "Steady aerobic run logged.",
                ),
            ),
        )
        dao.upsertFitnessTestResult(
            FitnessTestResultEntity(
                id = "test-1",
                testType = "BRONCO",
                performedLocalDate = "2026-12-23",
                linkedActivityId = "act-1",
                finishTimeS = 300.0,
                turnAdjustedSpeedMps = 4.2903,
            ),
        )
        dao.upsertTestSchedule(
            TestScheduleEntity(testType = "BRONCO", enabled = true, retestIntervalDays = 42),
        )

        val workouts = db.planningAndEventsDao().getPlannedWorkoutsFrom("plan-1", "2026-12-23")
        assertEquals(1, workouts.size)
        assertEquals(WorkoutPhase.TEST_DAY, workouts.single().phase)
        assertEquals("evt-1", workouts.single().linkedEventId)
    }
}
