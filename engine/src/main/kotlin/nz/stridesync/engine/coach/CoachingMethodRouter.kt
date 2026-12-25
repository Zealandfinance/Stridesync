package nz.stridesync.engine.coach

import kotlin.math.roundToInt

/**
 * Routes athletes across MAF, PYRAMIDAL, POLARIZED, VDOT, and opt-in NORWEGIAN,
 * derives phase splits (<8w, 8-11w, 12-16w, 17-24+w), deload cycles, and Smart Queue pivots.
 */
object CoachingMethodRouter {

    const val NORWEGIAN_LACTATE_CAUTION =
        "HR alone approximates 2-3 mmol/L roughly ~60-70% of the time without lactate testing."

    private val BAND_MAF = LoadFocusBand(85..95, 5..15, 0..0)
    private val BAND_PYRAMIDAL = LoadFocusBand(58..70, 22..32, 5..12)
    private val BAND_POLARIZED = LoadFocusBand(55..68, 20..30, 8..15)
    private val BAND_VDOT = LoadFocusBand(55..65, 25..35, 6..12)
    private val BAND_NORWEGIAN = LoadFocusBand(50..62, 30..40, 2..8)

    fun route(profile: AthleteCoachingProfile): CoachingMethodDecision {
        val norwegianEligible = profile.norwegianOptIn &&
            profile.track == AthleteTrack.TRACK_B &&
            (profile.weeklyKm >= 80.0 || profile.weeklyHours >= 7.0) &&
            profile.runsPerWeek >= 6 &&
            profile.baseMonths >= 6

        if (norwegianEligible) {
            return CoachingMethodDecision(
                method = CoachingMethod.NORWEGIAN,
                targetBand = BAND_NORWEGIAN,
                persistentCautionNotice = NORWEGIAN_LACTATE_CAUTION,
                guidanceNotes = listOf("Sub-threshold ~85-90% LTHR + easy volume"),
            )
        }

        val mafEligible = profile.track == AthleteTrack.TRACK_A &&
            (profile.weeklyKm < 20.0 || profile.runsPerWeek < 3 || profile.isReturningFromBreak)

        if (mafEligible || (profile.track == AthleteTrack.TRACK_B && profile.isReturningFromBreak && profile.weeklyKm < 20.0)) {
            val ceiling = mafCeilingBpm(profile.ageYears, profile.mafModifier)
            return CoachingMethodDecision(
                method = CoachingMethod.MAF,
                targetBand = BAND_MAF,
                mafCeilingBpm = ceiling,
                guidanceNotes = listOf("Walk break if HR > ${ceiling + 5} bpm for 30 s"),
            )
        }

        if (profile.track == AthleteTrack.TRACK_B &&
            profile.weeklyKm >= 30.0 &&
            profile.hasRecentRaceOrTtProxy &&
            profile.pbFocused
        ) {
            return CoachingMethodDecision(
                method = CoachingMethod.VDOT,
                targetBand = BAND_VDOT,
                guidanceNotes = listOf("Short R reps target pace/effort, not lagged HR"),
            )
        }

        if (profile.track == AthleteTrack.TRACK_B &&
            profile.weeklyKm >= 40.0 &&
            profile.runsPerWeek >= 4 &&
            profile.planWeeks >= 8 &&
            profile.prefersPolarized
        ) {
            return CoachingMethodDecision(
                method = CoachingMethod.POLARIZED,
                targetBand = BAND_POLARIZED,
                guidanceNotes = listOf("Max 1-2 hard days per 7d eq., >= 48-72 h separation"),
            )
        }

        return CoachingMethodDecision(
            method = CoachingMethod.PYRAMIDAL,
            targetBand = BAND_PYRAMIDAL,
            guidanceNotes = listOf("~75-80% Z1-Z2 / ~12-18% Z3-Z4 / ~5% Z5 time split"),
        )
    }

    fun mafCeilingBpm(ageYears: Int, modifier: MafModifier = MafModifier.STEADY_HEALTHY): Int {
        return (180 - ageYears + modifier.bpmOffset).coerceIn(100, 185)
    }

    fun shouldTriggerMafWalkBreak(
        hrBpm: Double,
        mafCeilingBpm: Int,
        consecutiveSecondsAboveThreshold: Double,
    ): Boolean {
        return hrBpm > mafCeilingBpm + 5 && consecutiveSecondsAboveThreshold >= 30.0
    }

    fun planPhaseSplit(totalWeeks: Int): TrainingPhaseSplit {
        return when {
            totalWeeks < 8 -> {
                val taperWeeks = 2.coerceAtMost(totalWeeks)
                val buildWeeks = (totalWeeks - taperWeeks).coerceAtLeast(0)
                TrainingPhaseSplit(
                    totalWeeks = totalWeeks,
                    basePct = 0.0,
                    buildPct = if (totalWeeks > 0) buildWeeks.toDouble() / totalWeeks else 0.0,
                    peakAndTaperPct = if (totalWeeks > 0) taperWeeks.toDouble() / totalWeeks else 1.0,
                    baseWeeks = 0,
                    buildWeeks = buildWeeks,
                    peakAndTaperWeeks = taperWeeks,
                    skipExtendedBase = true,
                    recommendedTaperDays = 10..14,
                )
            }
            totalWeeks in 8..11 -> buildPhaseSplit(totalWeeks, 0.35, 0.45, 0.20, 10..14)
            totalWeeks in 12..16 -> buildPhaseSplit(totalWeeks, 0.40, 0.40, 0.20, 10..14)
            else -> buildPhaseSplit(totalWeeks, 0.45, 0.35, 0.20, 14..21)
        }
    }

    fun resolveDeloadPolicy(
        track: AthleteTrack,
        ageYears: Int,
        cycleLengthDays: Int = 7,
    ): DeloadPolicy {
        require(cycleLengthDays in setOf(7, 10, 12, 14)) {
            "Rolling cycle length must be 7, 10, 12, or 14 days"
        }
        val everyNth = if (track == AthleteTrack.TRACK_A || ageYears >= 40) 3 else 4
        return DeloadPolicy(
            cycleLengthDays = cycleLengthDays,
            deloadEveryNthCycle = everyNth,
            volumeMultiplier = 0.72,
            keepLightStrides = true,
            flattenChassisRamp = true,
        )
    }

    /**
     * Evaluates Smart Queue auto-pivot strictly in priority order 1..5.
     */
    fun evaluateSmartQueuePivot(ctx: SmartQueueContext): SmartQueueDecision {
        val systemicIllness = ctx.manualIllnessOrInjury ||
            (ctx.rhrDeltaBpm >= 8.0 && ctx.hrvLowConsecutiveNights >= 2)
        if (systemicIllness) {
            return SmartQueueDecision(
                action = PivotAction.REST_OR_EASY_WALK,
                adjustedDurationMinutes = 0,
                deferQualitySession = ctx.plannedIsQuality,
                rationale = "Illness/injury flag or elevated RHR + depressed HRV; rest or easy walk only.",
            )
        }

        if (ctx.mismatchState == nz.stridesync.engine.load.MismatchState.CHASSIS_BOTTLENECK ||
            ctx.mismatchState == nz.stridesync.engine.load.MismatchState.BOTH_OVERREACHED
        ) {
            val reduced = (ctx.plannedDurationMinutes * 0.70).roundToInt().coerceAtLeast(15)
            return SmartQueueDecision(
                action = PivotAction.LOW_IMPACT_CROSS_TRAIN_OR_FLAT_Z1_Z2,
                adjustedDurationMinutes = reduced,
                deferQualitySession = ctx.plannedIsQuality,
                rationale = "Chassis strain detected; swap running impact for low-impact cross-train or flat Z1-Z2 (-30%).",
            )
        }

        val engineFatigued = ctx.mismatchState == nz.stridesync.engine.load.MismatchState.ENGINE_BOTTLENECK ||
            (ctx.garminReadinessScore != null && ctx.garminReadinessScore < 30) ||
            (ctx.sleepScore != null && ctx.sleepScore < 55) ||
            (ctx.plannedIsQuality && ctx.previousDayWasHard)
        if (engineFatigued) {
            val capped = ctx.plannedDurationMinutes.coerceAtMost(40)
            return SmartQueueDecision(
                action = PivotAction.Z2_BASE_CAPPED_40M,
                adjustedDurationMinutes = capped,
                deferQualitySession = ctx.plannedIsQuality,
                rationale = "Engine fatigue/low readiness or consecutive hard day guard; cap at 40 min Z2 base.",
            )
        }

        if (ctx.plannedIsLongRun && ctx.priorLongRunFormCollapse) {
            return SmartQueueDecision(
                action = PivotAction.HOLD_LONG_RUN_FLAT_WITH_STRIDES,
                adjustedDurationMinutes = ctx.plannedDurationMinutes,
                deferQualitySession = false,
                rationale = "Prior long-run form collapse; hold long run duration flat (+0%) with strides/cadence cue.",
            )
        }

        val deficits = listOf(
            WorkoutTargetBucket.LOW_AER to ctx.lowAerDeficitPctPoints,
            WorkoutTargetBucket.HIGH_AER to ctx.highAerDeficitPctPoints,
            WorkoutTargetBucket.ANAER to ctx.anaerDeficitPctPoints,
        )
        val topDeficit = deficits.maxByOrNull { it.second }
        if (topDeficit != null && topDeficit.second > 10.0) {
            return SmartQueueDecision(
                action = PivotAction.NUDGE_LAGGING_BUCKET,
                adjustedDurationMinutes = ctx.plannedDurationMinutes,
                deferQualitySession = false,
                nudgeTargetBucket = topDeficit.first,
                rationale = "${topDeficit.first.name} lagging by ${"%.1f".format(topDeficit.second)} pp; nudge flexible green slot.",
            )
        }

        return SmartQueueDecision(
            action = PivotAction.EXECUTE_PLANNED,
            adjustedDurationMinutes = ctx.plannedDurationMinutes,
            deferQualitySession = false,
            rationale = "Green across both systems; execute ${ctx.plannedSessionTitle}.",
        )
    }

    private fun buildPhaseSplit(
        totalWeeks: Int,
        basePct: Double,
        buildPct: Double,
        peakPct: Double,
        taperDays: IntRange,
    ): TrainingPhaseSplit {
        val baseW = (totalWeeks * basePct).roundToInt()
        val peakW = (totalWeeks * peakPct).roundToInt().coerceAtLeast(1)
        val buildW = (totalWeeks - baseW - peakW).coerceAtLeast(1)
        return TrainingPhaseSplit(
            totalWeeks = totalWeeks,
            basePct = basePct,
            buildPct = buildPct,
            peakAndTaperPct = peakPct,
            baseWeeks = baseW,
            buildWeeks = buildW,
            peakAndTaperWeeks = peakW,
            skipExtendedBase = false,
            recommendedTaperDays = taperDays,
        )
    }
}
