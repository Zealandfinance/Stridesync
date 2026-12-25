package nz.stridesync.engine.coach

/**
 * Starter structured workout library covering MAF, PYRAMIDAL, POLARIZED, VDOT, and NORWEGIAN,
 * represented as canonical steps_json definitions.
 */
object StarterWorkoutLibrary {

    const val GARMIN_HR_CUSTOM_RANGE_REF = "GARMIN_HR_CUSTOM_RANGE"

    fun lthrCruiseIntervals3x8m(): CanonicalWorkoutPlan = CanonicalWorkoutPlan(
        schemaVersion = 1,
        sport = "RUNNING",
        title = "LTHR Cruise Intervals 3x8 min",
        targetBucket = WorkoutTargetBucket.HIGH_AER,
        coachingMethod = CoachingMethod.PYRAMIDAL,
        steps = listOf(
            CanonicalWorkoutStep(
                order = 1,
                type = WorkoutStepType.WARMUP,
                endCondition = StepEndCondition.TIME_S,
                endValue = 600,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 72,
                highPct = 84,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
            CanonicalWorkoutStep(
                order = 2,
                type = WorkoutStepType.REPEAT,
                iterations = 3,
                children = listOf(
                    CanonicalWorkoutStep(
                        order = 1,
                        type = WorkoutStepType.INTERVAL,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 480,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 93,
                        highPct = 98,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                    CanonicalWorkoutStep(
                        order = 2,
                        type = WorkoutStepType.RECOVERY,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 120,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 65,
                        highPct = 79,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                ),
            ),
            CanonicalWorkoutStep(
                order = 3,
                type = WorkoutStepType.COOLDOWN,
                endCondition = StepEndCondition.TIME_S,
                endValue = 480,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 65,
                highPct = 80,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
        ),
    )

    fun mafSteadyAerobicBase45m(): CanonicalWorkoutPlan = CanonicalWorkoutPlan(
        schemaVersion = 1,
        sport = "RUNNING",
        title = "MAF Aerobic Base 45 min",
        targetBucket = WorkoutTargetBucket.LOW_AER,
        coachingMethod = CoachingMethod.MAF,
        steps = listOf(
            CanonicalWorkoutStep(
                order = 1,
                type = WorkoutStepType.WARMUP,
                endCondition = StepEndCondition.TIME_S,
                endValue = 480,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 68,
                highPct = 78,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
            CanonicalWorkoutStep(
                order = 2,
                type = WorkoutStepType.INTERVAL,
                endCondition = StepEndCondition.TIME_S,
                endValue = 1920,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 78,
                highPct = 86,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
            CanonicalWorkoutStep(
                order = 3,
                type = WorkoutStepType.COOLDOWN,
                endCondition = StepEndCondition.TIME_S,
                endValue = 300,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 65,
                highPct = 76,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
        ),
    )

    fun polarizedVo2Intervals5x3m(): CanonicalWorkoutPlan = CanonicalWorkoutPlan(
        schemaVersion = 1,
        sport = "RUNNING",
        title = "Polarized VO2 5x3 min",
        targetBucket = WorkoutTargetBucket.ANAER,
        coachingMethod = CoachingMethod.POLARIZED,
        steps = listOf(
            CanonicalWorkoutStep(
                order = 1,
                type = WorkoutStepType.WARMUP,
                endCondition = StepEndCondition.TIME_S,
                endValue = 900,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 70,
                highPct = 84,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
            CanonicalWorkoutStep(
                order = 2,
                type = WorkoutStepType.REPEAT,
                iterations = 5,
                children = listOf(
                    CanonicalWorkoutStep(
                        order = 1,
                        type = WorkoutStepType.INTERVAL,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 180,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 100,
                        highPct = 106,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                    CanonicalWorkoutStep(
                        order = 2,
                        type = WorkoutStepType.RECOVERY,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 180,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 62,
                        highPct = 75,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                ),
            ),
            CanonicalWorkoutStep(
                order = 3,
                type = WorkoutStepType.COOLDOWN,
                endCondition = StepEndCondition.TIME_S,
                endValue = 600,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 65,
                highPct = 78,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
        ),
    )

    fun vdotRepetitionSpeed8x200m(): CanonicalWorkoutPlan = CanonicalWorkoutPlan(
        schemaVersion = 1,
        sport = "RUNNING",
        title = "VDOT R-Pace 8x200 m",
        targetBucket = WorkoutTargetBucket.ANAER,
        coachingMethod = CoachingMethod.VDOT,
        steps = listOf(
            CanonicalWorkoutStep(
                order = 1,
                type = WorkoutStepType.WARMUP,
                endCondition = StepEndCondition.TIME_S,
                endValue = 900,
                targetType = StepTargetType.PACE_VDOT_E,
            ),
            CanonicalWorkoutStep(
                order = 2,
                type = WorkoutStepType.REPEAT,
                iterations = 8,
                children = listOf(
                    CanonicalWorkoutStep(
                        order = 1,
                        type = WorkoutStepType.INTERVAL,
                        endCondition = StepEndCondition.DISTANCE_M,
                        endValue = 200,
                        targetType = StepTargetType.PACE_VDOT_R,
                    ),
                    CanonicalWorkoutStep(
                        order = 2,
                        type = WorkoutStepType.RECOVERY,
                        endCondition = StepEndCondition.DISTANCE_M,
                        endValue = 200,
                        targetType = StepTargetType.OPEN,
                    ),
                ),
            ),
            CanonicalWorkoutStep(
                order = 3,
                type = WorkoutStepType.COOLDOWN,
                endCondition = StepEndCondition.TIME_S,
                endValue = 600,
                targetType = StepTargetType.PACE_VDOT_E,
            ),
        ),
    )

    fun norwegianSubThreshold6x6m(): CanonicalWorkoutPlan = CanonicalWorkoutPlan(
        schemaVersion = 1,
        sport = "RUNNING",
        title = "Sub-Threshold Controlled 6x6 min",
        targetBucket = WorkoutTargetBucket.HIGH_AER,
        coachingMethod = CoachingMethod.NORWEGIAN,
        steps = listOf(
            CanonicalWorkoutStep(
                order = 1,
                type = WorkoutStepType.WARMUP,
                endCondition = StepEndCondition.TIME_S,
                endValue = 900,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 70,
                highPct = 82,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
            CanonicalWorkoutStep(
                order = 2,
                type = WorkoutStepType.REPEAT,
                iterations = 6,
                children = listOf(
                    CanonicalWorkoutStep(
                        order = 1,
                        type = WorkoutStepType.INTERVAL,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 360,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 85,
                        highPct = 90,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                    CanonicalWorkoutStep(
                        order = 2,
                        type = WorkoutStepType.RECOVERY,
                        endCondition = StepEndCondition.TIME_S,
                        endValue = 60,
                        targetType = StepTargetType.HR_LTHR_PCT,
                        lowPct = 62,
                        highPct = 75,
                        targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
                    ),
                ),
            ),
            CanonicalWorkoutStep(
                order = 3,
                type = WorkoutStepType.COOLDOWN,
                endCondition = StepEndCondition.TIME_S,
                endValue = 600,
                targetType = StepTargetType.HR_LTHR_PCT,
                lowPct = 65,
                highPct = 78,
                targetIdRef = GARMIN_HR_CUSTOM_RANGE_REF,
            ),
        ),
    )

    fun allStarterWorkouts(): List<CanonicalWorkoutPlan> = listOf(
        mafSteadyAerobicBase45m(),
        lthrCruiseIntervals3x8m(),
        polarizedVo2Intervals5x3m(),
        vdotRepetitionSpeed8x200m(),
        norwegianSubThreshold6x6m(),
    )

    fun workoutsForMethod(method: CoachingMethod): List<CanonicalWorkoutPlan> {
        return allStarterWorkouts().filter { it.coachingMethod == method }
    }
}
