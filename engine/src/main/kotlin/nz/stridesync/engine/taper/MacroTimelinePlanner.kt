package nz.stridesync.engine.taper

import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.load.MismatchState
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class MacroPhaseKind {
    BASE,
    BUILD,
    PEAK,
    B_BIG_WEEK,
    TAPER,
    RACE,
    POST_RACE_RECOVERY,
    REVERSE_TAPER,
}

data class MacroTimelineDay(
    val date: LocalDate,
    val dayIndex: Int,
    val phase: MacroPhaseKind,
    val volumeMultiplier: Double,
    val cycleIndex: Int,
    val dayInCycle: Int,
    val isDeloadCycle: Boolean,
    val isCycleStart: Boolean,
    val isVolumeClamped: Boolean = false,
)

data class MacroCycleSlice(
    val cycleIndex: Int,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val lengthDays: Int,
    val isDeload: Boolean,
    val projectedEngineLoad: Double,
    val projectedChassisLoad: Double,
)

data class MacroWeeklyBar(
    val weekIndex: Int,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val projectedEngineLoad: Double,
    val projectedChassisLoad: Double,
    val dominantPhase: MacroPhaseKind,
)

data class MacroEventPin(
    val event: RaceEventSpec,
    val dayIndex: Int,
)

data class MacroTimelinePlan(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val cycleLengthDays: Int,
    val deloadEveryNthCycle: Int,
    val days: List<MacroTimelineDay>,
    val cycles: List<MacroCycleSlice>,
    val weeklyBars: List<MacroWeeklyBar>,
    val pins: List<MacroEventPin>,
    val collisions: List<EventCollisionWarning>,
)

/**
 * Pure-Kotlin macro race timeline planner generating proportional phase ribbons
 * (BASE, BUILD, PEAK, B_BIG_WEEK, TAPER descending wedge, POST_RACE_RECOVERY / REVERSE_TAPER),
 * C1/C2/C3 rolling cycle boundaries with deload DL badges, event pins, and aligned projected loads.
 */
object MacroTimelinePlanner {

    fun buildTimeline(
        startDate: LocalDate,
        today: LocalDate,
        events: List<RaceEventSpec>,
        cycleLengthDays: Int,
        track: AthleteTrack,
        ageYears: Int,
        mismatchState: MismatchState = MismatchState.GREEN_BOTH,
        highVolumeAthlete: Boolean = false,
        baselineDailyEngineLoad: Double = 46.0,
        baselineDailyChassisLoad: Double = 44.0,
        minHorizonWeeks: Int = 12,
        taperOverrideByEventId: Map<String, Int> = emptyMap(),
        recoveryOverrideByEventId: Map<String, Int> = emptyMap(),
    ): MacroTimelinePlan {
        val safeCycleLen = cycleLengthDays.takeIf { it in setOf(7, 10, 12, 14) } ?: 7
        val deloadPolicy = CoachingMethodRouter.resolveDeloadPolicy(
            track = track,
            ageYears = ageYears,
            cycleLengthDays = safeCycleLen,
        )
        val collisions = TaperEngine.detectCollisions(events)

        val upcomingOrCurrentEvents = events.filter { !it.date.isBefore(startDate) }.sortedBy { it.date }
        val primaryUpcoming = upcomingOrCurrentEvents.filter { it.priority == EventPriority.PRIMARY_A }
        val furthestEventDate = upcomingOrCurrentEvents.maxOfOrNull { event ->
            val (_, rec) = resolvedDays(event, highVolumeAthlete, taperOverrideByEventId, recoveryOverrideByEventId)
            val revExtra = if (event.priority == EventPriority.PRIMARY_A && event.id == primaryUpcoming.lastOrNull()?.id) {
                14L
            } else {
                0L
            }
            event.date.plusDays(rec.toLong() + revExtra)
        }
        val minEnd = today.plusWeeks(minHorizonWeeks.toLong())
        val endDate = listOfNotNull(furthestEventDate, minEnd).maxOrNull() ?: minEnd

        val totalDays = ChronoUnit.DAYS.between(startDate, endDate).toInt().coerceAtLeast(safeCycleLen) + 1

        // Initialize baseline BASE / BUILD / PEAK phases anchored to next PRIMARY_A (or rolling build if none)
        val nextA = primaryUpcoming.firstOrNull { !it.date.isBefore(today) } ?: primaryUpcoming.lastOrNull()
        val phaseArray = Array(totalDays) { MacroPhaseKind.BASE }
        val multArray = DoubleArray(totalDays) { 1.0 }
        val clampedArray = BooleanArray(totalDays)

        if (nextA != null) {
            val (taperDays, _) = resolvedDays(nextA, highVolumeAthlete, taperOverrideByEventId, recoveryOverrideByEventId)
            val taperStart = nextA.date.minusDays(taperDays.toLong())
            val weeksToA = ChronoUnit.DAYS.between(startDate, nextA.date).div(7L).toInt().coerceAtLeast(1)
            val split = CoachingMethodRouter.planPhaseSplit(weeksToA)

            val buildWindowDays = ChronoUnit.DAYS.between(startDate, taperStart).toInt().coerceAtLeast(0)
            val peakDays = (buildWindowDays * 0.18).toInt().coerceIn(if (buildWindowDays >= 14) 7 else 0, 21)
            val baseDays = if (split.skipExtendedBase) 0 else (buildWindowDays - peakDays) * split.baseWeeks /
                (split.baseWeeks + split.buildWeeks).coerceAtLeast(1)

            for (i in 0 until totalDays) {
                val d = startDate.plusDays(i.toLong())
                if (d.isBefore(taperStart)) {
                    val idxFromStart = i
                    phaseArray[i] = when {
                        idxFromStart < baseDays -> MacroPhaseKind.BASE
                        idxFromStart < (buildWindowDays - peakDays) -> MacroPhaseKind.BUILD
                        else -> MacroPhaseKind.PEAK
                    }
                    multArray[i] = when (phaseArray[i]) {
                        MacroPhaseKind.BASE -> 0.90
                        MacroPhaseKind.BUILD -> 1.02
                        MacroPhaseKind.PEAK -> 1.08
                        else -> 1.0
                    }
                }
            }
        } else {
            // No future PRIMARY_A: alternate BASE and BUILD with REVERSE_TAPER if recent race exists
            val recentCompletedA = events
                .filter { it.priority == EventPriority.PRIMARY_A && it.date.isBefore(today) }
                .maxByOrNull { it.date }
            val revStart = recentCompletedA?.date?.plusDays(1)
            val revDays = 14
            for (i in 0 until totalDays) {
                val d = startDate.plusDays(i.toLong())
                if (revStart != null && !d.isBefore(revStart) && ChronoUnit.DAYS.between(revStart, d) < revDays) {
                    val idx = ChronoUnit.DAYS.between(revStart, d).toInt()
                    val progress = idx.toDouble() / (revDays - 1).coerceAtLeast(1).toDouble()
                    phaseArray[i] = MacroPhaseKind.REVERSE_TAPER
                    multArray[i] = 0.45 + 0.40 * progress
                } else {
                    val cycleIdx = (i / safeCycleLen) + 1
                    phaseArray[i] = if (cycleIdx % 2 == 1) MacroPhaseKind.BASE else MacroPhaseKind.BUILD
                    multArray[i] = if (phaseArray[i] == MacroPhaseKind.BASE) 0.90 else 1.02
                }
            }
        }

        // Apply rolling deload cycle scaling before stamping event overrides
        for (i in 0 until totalDays) {
            val cycleIdx = (i / safeCycleLen) + 1
            if (cycleIdx % deloadPolicy.deloadEveryNthCycle == 0) {
                multArray[i] *= deloadPolicy.volumeMultiplier
            }
        }

        // Stamp SOCIAL_C, then SECONDARY_B, then PRIMARY_A (highest priority wins)
        for (cEvent in upcomingOrCurrentEvents.filter { it.priority == EventPriority.SOCIAL_C }) {
            val idx = ChronoUnit.DAYS.between(startDate, cEvent.date).toInt()
            if (idx in 0 until totalDays) {
                phaseArray[idx] = MacroPhaseKind.RACE
                multArray[idx] = 1.05
            }
        }

        for (bEvent in upcomingOrCurrentEvents.filter { it.priority == EventPriority.SECONDARY_B }) {
            val (taperDays, recDays) = resolvedDays(bEvent, highVolumeAthlete, taperOverrideByEventId, recoveryOverrideByEventId)
            val strategy = bEvent.secondaryStrategy ?: SecondaryBStrategy.MINI_TAPER
            if (strategy == SecondaryBStrategy.TRAIN_THROUGH) {
                // T-10..T-4: B_BIG_WEEK (1.05-1.15x clamped to 1.00x if CHASSIS_BOTTLENECK)
                for (offset in 10 downTo 4) {
                    val d = bEvent.date.minusDays(offset.toLong())
                    val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                    if (idx in 0 until totalDays) {
                        val eval = TaperEngine.evaluateTrainThroughDay(
                            baseLoad = 1.0,
                            requestedMultiplier = 1.12,
                            mismatchState = mismatchState,
                            projectedChassisCtl7dJump = 0.0,
                        )
                        phaseArray[idx] = MacroPhaseKind.B_BIG_WEEK
                        multArray[idx] = eval.effectiveMultiplier
                        clampedArray[idx] = eval.wasClamped
                    }
                }
                // T-3..T-1 ease
                val easeMults = listOf(0.62, 0.50, 0.35)
                for ((i, offset) in (3 downTo 1).withIndex()) {
                    val d = bEvent.date.minusDays(offset.toLong())
                    val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                    if (idx in 0 until totalDays) {
                        phaseArray[idx] = MacroPhaseKind.TAPER
                        multArray[idx] = easeMults[i]
                    }
                }
            } else {
                val miniPlan = TaperEngine.generateMiniTaperPlan(taperDays.coerceAtLeast(1), bEvent.date)
                for (mp in miniPlan) {
                    val d = mp.date ?: continue
                    val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                    if (idx in 0 until totalDays) {
                        phaseArray[idx] = MacroPhaseKind.TAPER
                        multArray[idx] = mp.loadMultiplier
                    }
                }
            }
            val raceIdx = ChronoUnit.DAYS.between(startDate, bEvent.date).toInt()
            if (raceIdx in 0 until totalDays) {
                phaseArray[raceIdx] = MacroPhaseKind.RACE
                multArray[raceIdx] = 1.25
            }
            for (r in 1..recDays) {
                val d = bEvent.date.plusDays(r.toLong())
                val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                if (idx in 0 until totalDays) {
                    phaseArray[idx] = MacroPhaseKind.POST_RACE_RECOVERY
                    multArray[idx] = 0.45 + (0.25 * r / recDays.coerceAtLeast(1))
                }
            }
        }

        // PRIMARY_A back-anchored last so it always wins
        for (aIndex in primaryUpcoming.indices) {
            val aEvent = primaryUpcoming[aIndex]
            val (taperDays, recDays) = resolvedDays(aEvent, highVolumeAthlete, taperOverrideByEventId, recoveryOverrideByEventId)
            val taperPlan = TaperEngine.generatePrimaryATaperPlan(taperDays.coerceAtLeast(1), track, aEvent.date)
            for (tp in taperPlan) {
                val d = tp.date ?: continue
                val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                if (idx in 0 until totalDays) {
                    phaseArray[idx] = MacroPhaseKind.TAPER
                    multArray[idx] = tp.loadMultiplier
                }
            }
            val raceIdx = ChronoUnit.DAYS.between(startDate, aEvent.date).toInt()
            if (raceIdx in 0 until totalDays) {
                phaseArray[raceIdx] = MacroPhaseKind.RACE
                multArray[raceIdx] = 1.45
            }
            for (r in 1..recDays) {
                val d = aEvent.date.plusDays(r.toLong())
                val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                if (idx in 0 until totalDays) {
                    phaseArray[idx] = MacroPhaseKind.POST_RACE_RECOVERY
                    multArray[idx] = 0.35 + (0.25 * r / recDays.coerceAtLeast(1))
                }
            }
            // If no subsequent PRIMARY_A exists, add 14d REVERSE_TAPER rebuild
            if (aIndex == primaryUpcoming.lastIndex) {
                val revStart = aEvent.date.plusDays((recDays + 1).toLong())
                val revPlan = TaperEngine.generateReverseTaperRebuild(revStart, days = 14)
                for (rp in revPlan) {
                    val d = rp.date ?: continue
                    val idx = ChronoUnit.DAYS.between(startDate, d).toInt()
                    if (idx in 0 until totalDays) {
                        phaseArray[idx] = MacroPhaseKind.REVERSE_TAPER
                        multArray[idx] = rp.loadMultiplier
                    }
                }
            }
        }

        val days = (0 until totalDays).map { i ->
            val cycleIdx = (i / safeCycleLen) + 1
            val dayInCycle = (i % safeCycleLen) + 1
            MacroTimelineDay(
                date = startDate.plusDays(i.toLong()),
                dayIndex = i,
                phase = phaseArray[i],
                volumeMultiplier = multArray[i],
                cycleIndex = cycleIdx,
                dayInCycle = dayInCycle,
                isDeloadCycle = cycleIdx % deloadPolicy.deloadEveryNthCycle == 0,
                isCycleStart = dayInCycle == 1,
                isVolumeClamped = clampedArray[i],
            )
        }

        val cycles = days.groupBy { it.cycleIndex }.entries.sortedBy { it.key }.map { (cIdx, slice) ->
            val eng = slice.sumOf { d -> baselineDailyEngineLoad * d.volumeMultiplier }
            val cha = slice.sumOf { d ->
                val phaseExtra = if (d.phase == MacroPhaseKind.B_BIG_WEEK && !d.isVolumeClamped) 1.08 else 1.0
                baselineDailyChassisLoad * d.volumeMultiplier * phaseExtra
            }
            MacroCycleSlice(
                cycleIndex = cIdx,
                startDate = slice.first().date,
                endDate = slice.last().date,
                lengthDays = slice.size,
                isDeload = slice.first().isDeloadCycle,
                projectedEngineLoad = eng,
                projectedChassisLoad = cha,
            )
        }

        val weeklyBars = days.chunked(7).mapIndexed { wIdx, slice ->
            val eng = slice.sumOf { d -> baselineDailyEngineLoad * d.volumeMultiplier }
            val cha = slice.sumOf { d ->
                val phaseExtra = if (d.phase == MacroPhaseKind.B_BIG_WEEK && !d.isVolumeClamped) 1.08 else 1.0
                baselineDailyChassisLoad * d.volumeMultiplier * phaseExtra
            }
            val domPhase = slice.groupingBy { it.phase }.eachCount().maxByOrNull { it.value }?.key
                ?: MacroPhaseKind.BASE
            MacroWeeklyBar(
                weekIndex = wIdx + 1,
                startDate = slice.first().date,
                endDate = slice.last().date,
                projectedEngineLoad = eng,
                projectedChassisLoad = cha,
                dominantPhase = domPhase,
            )
        }

        val pins = upcomingOrCurrentEvents.mapNotNull { ev ->
            val idx = ChronoUnit.DAYS.between(startDate, ev.date).toInt()
            if (idx in 0 until totalDays) MacroEventPin(ev, idx) else null
        }

        return MacroTimelinePlan(
            startDate = startDate,
            endDate = endDate,
            cycleLengthDays = safeCycleLen,
            deloadEveryNthCycle = deloadPolicy.deloadEveryNthCycle,
            days = days,
            cycles = cycles,
            weeklyBars = weeklyBars,
            pins = pins,
            collisions = collisions,
        )
    }

    private fun resolvedDays(
        event: RaceEventSpec,
        highVolumeAthlete: Boolean,
        taperOverrides: Map<String, Int>,
        recoveryOverrides: Map<String, Int>,
    ): Pair<Int, Int> {
        val (compTaper, compRec) = TaperEngine.resolveTaperAndRecoveryDays(event, highVolumeAthlete)
        return (taperOverrides[event.id] ?: compTaper) to (recoveryOverrides[event.id] ?: compRec)
    }
}
