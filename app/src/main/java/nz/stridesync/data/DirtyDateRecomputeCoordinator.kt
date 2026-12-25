package nz.stridesync.data

import androidx.room.withTransaction
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.coach.PivotAction
import nz.stridesync.engine.coach.SmartQueueContext
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.DualLoadTracker
import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.LoadMetricsState
import nz.stridesync.engine.load.MismatchState
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

data class RecomputeSummary(
    val recomputedDays: Int,
    val earliestDate: String?,
)

/**
 * Runs a single incremental forward recompute pass inside a Room transaction starting from
 * sync_state.earliest_dirty_date, updating daily_load_series, insight_flashcards, and
 * planned_workouts forward from that date.
 */
class DirtyDateRecomputeCoordinator(
    private val database: StrideSyncDatabase,
) {
    private val athleteAndSyncDao = database.athleteAndSyncDao()
    private val activityDao = database.activityDao()
    private val wellnessAndLoadDao = database.wellnessAndLoadDao()
    private val planningAndEventsDao = database.planningAndEventsDao()

    suspend fun recomputeIfDirty(
        endLocalDateOverride: String? = null,
        importedFitDelta: Int = 0,
        lastPullUtc: Long? = null,
    ): RecomputeSummary {
        return database.withTransaction {
            val syncState = athleteAndSyncDao.getSyncState()
            val dirtyDateStr = syncState?.earliestDirtyDate
            if (dirtyDateStr == null) {
                if (importedFitDelta > 0 || lastPullUtc != null) {
                    athleteAndSyncDao.ensureSyncStateRow()
                    val recomputeDate = syncState?.lastRecomputeDate ?: LocalDate.now().toString()
                    athleteAndSyncDao.markRecomputed(
                        recomputeDate = recomputeDate,
                        importedDelta = importedFitDelta,
                        lastPullUtc = lastPullUtc,
                    )
                }
                return@withTransaction RecomputeSummary(0, null)
            }

            val profile = athleteAndSyncDao.getProfile()
            val allActivities = activityDao.getAllActivitiesOrdered()
            val latestActivityDate = allActivities.maxOfOrNull { it.localDate }
            val endDateStr = listOfNotNull(
                endLocalDateOverride,
                latestActivityDate,
                dirtyDateStr,
            ).maxOrNull() ?: dirtyDateStr

            val startDate = LocalDate.parse(dirtyDateStr)
            val endDate = LocalDate.parse(endDateStr)

            val prevSeriesDay = wellnessAndLoadDao.getLoadSeriesBefore(dirtyDateStr)
            var engState = LoadMetricsState(
                ctl = prevSeriesDay?.engineCtl ?: (profile?.seededCtlEstimate ?: 0.0),
                atl = prevSeriesDay?.engineAtl ?: (profile?.seededCtlEstimate ?: 0.0),
            )
            var chaState = LoadMetricsState(
                ctl = prevSeriesDay?.chassisCtl ?: 0.0,
                atl = prevSeriesDay?.chassisAtl ?: 0.0,
            )

            // Look back up to 28 days before startDate for rolling 28d load focus, chassis CTL 7d delta,
            // and 28d RHR median
            val lookbackStart = startDate.minusDays(28).toString()
            val priorSeries = wellnessAndLoadDao.getLoadSeriesFrom(lookbackStart)
                .filter { it.localDate < dirtyDateStr }
            val activitiesByDate = allActivities.groupBy { it.localDate }

            val wellnessList = wellnessAndLoadDao.getWellnessRange(lookbackStart, endDateStr)
            val wellnessByDate = wellnessList.associateBy { it.localDate }

            val totalPriorSeries = wellnessAndLoadDao.getAllLoadSeries()
                .count { it.localDate < dirtyDateStr }

            val chassisCtlHistory = mutableMapOf<LocalDate, Double>()
            for (s in priorSeries) {
                chassisCtlHistory[LocalDate.parse(s.localDate)] = s.chassisCtl
            }

            val bucketHistory = ArrayDeque<Triple<Double, Double, Double>>()
            for (dayOffset in 27 downTo 1) {
                val dStr = startDate.minusDays(dayOffset.toLong()).toString()
                val acts = activitiesByDate[dStr].orEmpty().filter { !it.excludedFromBaseline }
                bucketHistory.addLast(
                    Triple(
                        acts.sumOf { it.lowAerLoad },
                        acts.sumOf { it.highAerLoad },
                        acts.sumOf { it.anaerLoad },
                    ),
                )
            }

            val rhrHistory = ArrayDeque<Int>()
            for (w in wellnessList.filter { it.localDate < dirtyDateStr }) {
                w.restingHr?.let { rhrHistory.addLast(it) }
            }

            val recomputedRows = mutableListOf<DailyLoadSeriesEntity>()
            val newFlashcards = mutableListOf<InsightFlashcardEntity>()
            var consecutiveLowHrvDays = 0
            val totalDays = ChronoUnit.DAYS.between(startDate, endDate).toInt() + 1

            for (offset in 0 until totalDays) {
                val curDate = startDate.plusDays(offset.toLong())
                val curDateStr = curDate.toString()
                val dayActivities = activitiesByDate[curDateStr].orEmpty().filter { !it.excludedFromBaseline }

                val dayEngineLoad = dayActivities.sumOf { it.engineLoadRaw }
                val dayChassisLoad = dayActivities.sumOf { it.chassisLoad }
                val dayLow = dayActivities.sumOf { it.lowAerLoad }
                val dayHigh = dayActivities.sumOf { it.highAerLoad }
                val dayAnaer = dayActivities.sumOf { it.anaerLoad }

                bucketHistory.addLast(Triple(dayLow, dayHigh, dayAnaer))
                while (bucketHistory.size > 28) bucketHistory.removeFirst()

                val low28d = bucketHistory.sumOf { it.first }
                val high28d = bucketHistory.sumOf { it.second }
                val anaer28d = bucketHistory.sumOf { it.third }

                val wellness = wellnessByDate[curDateStr]
                val hrvRatio = if (wellness?.hrvNightlyMs != null && wellness.hrv7dAvgMs != null && wellness.hrv7dAvgMs!! > 0.0) {
                    wellness.hrvNightlyMs!! / wellness.hrv7dAvgMs!!
                } else {
                    null
                }
                val isHrvBelowBand = wellness?.hrvNightlyMs != null &&
                    wellness.hrvBaselineLow != null &&
                    wellness.hrvNightlyMs!! < wellness.hrvBaselineLow!!
                consecutiveLowHrvDays = if (isHrvBelowBand) consecutiveLowHrvDays + 1 else 0

                val rhrMedian = medianInt(rhrHistory)
                val rhrDelta = if (wellness?.restingHr != null && rhrMedian != null) {
                    wellness.restingHr!! - rhrMedian
                } else {
                    0.0
                }
                wellness?.restingHr?.let {
                    rhrHistory.addLast(it)
                    while (rhrHistory.size > 28) rhrHistory.removeFirst()
                }

                val absFactor = EngineLoadCalculator.computeReadinessCautionFactor(
                    hrvRatioTo7dBaseline = hrvRatio,
                    sleepScore = wellness?.sleepScore,
                )

                val dayStep = DualLoadTracker.stepDay(
                    previousEngine = engState,
                    previousChassis = chaState,
                    todayEngineLoad = dayEngineLoad,
                    todayChassisLoad = dayChassisLoad,
                    engineAbsFactor = absFactor,
                )
                engState = LoadMetricsState(dayStep.engine.ctl, dayStep.engine.atl)
                chaState = LoadMetricsState(dayStep.chassis.ctl, dayStep.chassis.atl)
                chassisCtlHistory[curDate] = dayStep.chassis.ctl

                val chassisCtl7dAgo = chassisCtlHistory[curDate.minusDays(7)] ?: 0.0
                val chassisCtl7dDelta = dayStep.chassis.ctl - chassisCtl7dAgo

                val cumulativeDays = totalPriorSeries + offset + 1
                val baselineConf = when {
                    cumulativeDays >= 28 -> BaselineConfidence.HIGH
                    cumulativeDays >= 14 -> BaselineConfidence.MED
                    else -> BaselineConfidence.LOW
                }

                val mismatchState = if (cumulativeDays < 7 && allActivities.size < 3) {
                    "INSUFFICIENT_DATA"
                } else {
                    DualLoadTracker.classifyMismatch(
                        engineTsbEntering = dayStep.engine.tsbEntering,
                        chassisTsbEntering = dayStep.chassis.tsbEntering,
                        acwrChassis = dayStep.chassis.acwr,
                        chassisCtl7dDelta = chassisCtl7dDelta,
                        hrvBelowBaselineConsecutiveDays = consecutiveLowHrvDays,
                        rhrDeltaAbove28dMedianBpm = rhrDelta,
                    ).name
                }

                val easyHrRef = HrZoneResolver.resolve(
                    lthrBpm = profile?.lthrBpm,
                    maxHrBpm = profile?.maxHrBpm,
                    restingHrBpm = profile?.restingHrBaseline,
                ).zones.getOrNull(1)?.maxBpmInclusive ?: CoachingMethodRouter.mafCeilingBpm(
                    ageYears = profile?.ageYears ?: 34,
                    modifier = MafModifier.entries.minByOrNull {
                        abs(it.bpmOffset - (profile?.mafModifier ?: 0))
                    } ?: MafModifier.STEADY_HEALTHY,
                )

                val mafPace = dayActivities
                    .firstOrNull { act ->
                        act.isSteadyState &&
                            act.avgPaceSecPerKm != null &&
                            act.sportKey in setOf("ROAD_RUN", "TRAIL_RUN", "TRACK", "TREADMILL") &&
                            (act.avgHr == null || act.avgHr!! <= easyHrRef + 4.0)
                    }
                    ?.avgPaceSecPerKm

                recomputedRows += DailyLoadSeriesEntity(
                    localDate = curDateStr,
                    engineLoadRaw = dayEngineLoad,
                    engineAbsFactor = dayStep.engineAbsFactor,
                    chassisLoad = dayChassisLoad,
                    engineCtl = dayStep.engine.ctl,
                    engineAtl = dayStep.engine.atl,
                    engineAtlEff = dayStep.engineAtlEff,
                    engineTsbEntering = dayStep.engine.tsbEntering,
                    engineTsbEod = dayStep.engine.tsbEod,
                    chassisCtl = dayStep.chassis.ctl,
                    chassisAtl = dayStep.chassis.atl,
                    chassisTsbEntering = dayStep.chassis.tsbEntering,
                    chassisTsbEod = dayStep.chassis.tsbEod,
                    acwrEngine = dayStep.engine.acwr,
                    acwrChassis = dayStep.chassis.acwr,
                    lowAer28d = low28d,
                    highAer28d = high28d,
                    anaer28d = anaer28d,
                    mismatchState = mismatchState,
                    baselineConfidence = baselineConf,
                    mafPaceSecPerKm = mafPace,
                )

                val track = profile?.personaTrack?.name ?: "ENGINE_BUILDER"
                if (mismatchState == MismatchState.CHASSIS_BOTTLENECK.name ||
                    mismatchState == MismatchState.ENGINE_BOTTLENECK.name ||
                    mismatchState == MismatchState.BOTH_OVERREACHED.name
                ) {
                    newFlashcards += InsightFlashcardEntity(
                        id = "mismatch-$curDateStr",
                        createdLocalDate = curDateStr,
                        personaTrack = track,
                        category = InsightCategory.MISMATCH,
                        severity = if (mismatchState == MismatchState.BOTH_OVERREACHED.name) {
                            InsightSeverity.ALERT
                        } else {
                            InsightSeverity.CAUTION
                        },
                        metricSnapshotJson = """{"engine_tsb_entering":${"%.2f".format(java.util.Locale.US, dayStep.engine.tsbEntering)},"chassis_tsb_entering":${"%.2f".format(java.util.Locale.US, dayStep.chassis.tsbEntering)}}""",
                        templateHeadline = "Load balance alert ($mismatchState)",
                        templateBody = "Engine TSB ${"%.1f".format(java.util.Locale.US, dayStep.engine.tsbEntering)}, Chassis TSB ${"%.1f".format(java.util.Locale.US, dayStep.chassis.tsbEntering)}.",
                    )
                }
            }

            wellnessAndLoadDao.deleteLoadSeriesFrom(dirtyDateStr)
            wellnessAndLoadDao.upsertLoadSeries(recomputedRows)

            planningAndEventsDao.deleteFlashcardsFromDate(dirtyDateStr)
            if (newFlashcards.isNotEmpty()) {
                planningAndEventsDao.upsertInsightFlashcards(newFlashcards)
            }

            val activePlan = planningAndEventsDao.getActiveTrainingPlan()
            val latestDay = recomputedRows.lastOrNull()
            if (activePlan != null && latestDay != null) {
                val mismatchEnum = runCatching { MismatchState.valueOf(latestDay.mismatchState) }
                    .getOrDefault(MismatchState.GREEN_BOTH)
                val planned = planningAndEventsDao.getPlannedWorkoutsFrom(activePlan.id, dirtyDateStr)
                val updatedWorkouts = planned.mapNotNull { workout ->
                    if (workout.status != PlannedWorkoutStatus.QUEUED) return@mapNotNull null
                    val decision = CoachingMethodRouter.evaluateSmartQueuePivot(
                        SmartQueueContext(
                            plannedSessionTitle = workout.title,
                            plannedIsQuality = workout.targetBucket != "LOW_AER",
                            plannedIsLongRun = false,
                            plannedDurationMinutes = 45,
                            mismatchState = mismatchEnum,
                        ),
                    )
                    if (decision.action != PivotAction.EXECUTE_PLANNED) {
                        workout.copy(
                            status = PlannedWorkoutStatus.PIVOTED,
                            pivotReasonCode = decision.action.name,
                        )
                    } else {
                        null
                    }
                }
                if (updatedWorkouts.isNotEmpty()) {
                    planningAndEventsDao.upsertPlannedWorkouts(updatedWorkouts)
                }
            }

            athleteAndSyncDao.ensureSyncStateRow()
            athleteAndSyncDao.markRecomputed(
                recomputeDate = endDateStr,
                importedDelta = importedFitDelta,
                lastPullUtc = lastPullUtc,
            )

            RecomputeSummary(
                recomputedDays = recomputedRows.size,
                earliestDate = dirtyDateStr,
            )
        }
    }

    private fun medianInt(values: Collection<Int>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid].toDouble()
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }
}
