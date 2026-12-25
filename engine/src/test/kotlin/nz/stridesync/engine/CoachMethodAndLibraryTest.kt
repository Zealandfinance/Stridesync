package nz.stridesync.engine

import nz.stridesync.engine.coach.AthleteCoachingProfile
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.PivotAction
import nz.stridesync.engine.coach.SmartQueueContext
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.coach.WorkoutTargetBucket
import nz.stridesync.engine.load.MismatchState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CoachMethodAndLibraryTest {

    @Test
    fun `Coaching router covers all 5 methods, phase splits, deloads, smart queue pivots, and steps_json`() {
        val maf = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_A,
                ageYears = 36,
                weeklyKm = 15.0,
                runsPerWeek = 3,
            ),
        )
        assertEquals(CoachingMethod.MAF, maf.method)
        assertEquals(144, maf.mafCeilingBpm)
        assertTrue(CoachingMethodRouter.shouldTriggerMafWalkBreak(150.0, 144, 30.0))

        val pyramidal = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_A,
                ageYears = 32,
                weeklyKm = 30.0,
                runsPerWeek = 4,
            ),
        )
        assertEquals(CoachingMethod.PYRAMIDAL, pyramidal.method)

        val polarized = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = 30,
                weeklyKm = 55.0,
                runsPerWeek = 5,
                planWeeks = 12,
                prefersPolarized = true,
            ),
        )
        assertEquals(CoachingMethod.POLARIZED, polarized.method)

        val vdot = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = 29,
                weeklyKm = 45.0,
                runsPerWeek = 5,
                hasRecentRaceOrTtProxy = true,
                pbFocused = true,
            ),
        )
        assertEquals(CoachingMethod.VDOT, vdot.method)

        val norwegian = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = 27,
                weeklyKm = 85.0,
                weeklyHours = 7.5,
                runsPerWeek = 6,
                baseMonths = 8,
                norwegianOptIn = true,
            ),
        )
        assertEquals(CoachingMethod.NORWEGIAN, norwegian.method)
        assertNotNull(norwegian.persistentCautionNotice)

        // Phase splits
        assertTrue(CoachingMethodRouter.planPhaseSplit(6).skipExtendedBase)
        assertEquals(0.35, CoachingMethodRouter.planPhaseSplit(10).basePct, 1e-6)
        assertEquals(0.40, CoachingMethodRouter.planPhaseSplit(14).basePct, 1e-6)
        assertEquals(0.45, CoachingMethodRouter.planPhaseSplit(20).basePct, 1e-6)

        // Deload cadence
        assertEquals(3, CoachingMethodRouter.resolveDeloadPolicy(AthleteTrack.TRACK_A, 30, 12).deloadEveryNthCycle)
        assertEquals(3, CoachingMethodRouter.resolveDeloadPolicy(AthleteTrack.TRACK_B, 42, 10).deloadEveryNthCycle)
        assertEquals(4, CoachingMethodRouter.resolveDeloadPolicy(AthleteTrack.TRACK_B, 28, 7).deloadEveryNthCycle)

        // Smart Queue priorities 1..5
        val p1 = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext("Tempo", true, false, 50, manualIllnessOrInjury = true),
        )
        assertEquals(PivotAction.REST_OR_EASY_WALK, p1.action)

        val p2 = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext("Intervals", true, false, 60, mismatchState = MismatchState.CHASSIS_BOTTLENECK),
        )
        assertEquals(PivotAction.LOW_IMPACT_CROSS_TRAIN_OR_FLAT_Z1_Z2, p2.action)
        assertEquals(42, p2.adjustedDurationMinutes)

        val p3 = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext("Tempo", true, false, 60, mismatchState = MismatchState.ENGINE_BOTTLENECK),
        )
        assertEquals(PivotAction.Z2_BASE_CAPPED_40M, p3.action)
        assertEquals(40, p3.adjustedDurationMinutes)

        val p4 = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext("Long Run", false, true, 90, priorLongRunFormCollapse = true),
        )
        assertEquals(PivotAction.HOLD_LONG_RUN_FLAT_WITH_STRIDES, p4.action)

        val p5 = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext("Easy", false, false, 45, highAerDeficitPctPoints = 12.0),
        )
        assertEquals(PivotAction.NUDGE_LAGGING_BUCKET, p5.action)
        assertEquals(WorkoutTargetBucket.HIGH_AER, p5.nudgeTargetBucket)

        // Starter workout library covers all 5 methods and round-trips steps_json cleanly
        val starter = StarterWorkoutLibrary.allStarterWorkouts()
        assertEquals(CoachingMethod.entries.toSet(), starter.mapNotNull { it.coachingMethod }.toSet())
        for (workout in starter) {
            val encoded = workout.toStepsJson()
            val decoded = CanonicalWorkoutPlan.fromStepsJson(encoded)
            assertEquals(workout, decoded)
        }
    }
}
