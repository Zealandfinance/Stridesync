package nz.stridesync.engine.coach

import kotlinx.serialization.Serializable
import nz.stridesync.engine.load.MismatchState

@Serializable
enum class AthleteTrack {
    TRACK_A,
    TRACK_B,
}

@Serializable
enum class CoachingMethod {
    MAF,
    PYRAMIDAL,
    POLARIZED,
    VDOT,
    NORWEGIAN,
}

enum class MafModifier(val bpmOffset: Int) {
    INJURY_OR_ILLNESS_RECOVERING(-10),
    INCONSISTENT_OR_BEGINNER(-5),
    STEADY_HEALTHY(0),
    VETERAN_TWO_PLUS_YEARS(5),
}

data class LoadFocusBand(
    val lowPctRange: IntRange,
    val highPctRange: IntRange,
    val anaerPctRange: IntRange,
)

data class AthleteCoachingProfile(
    val track: AthleteTrack,
    val ageYears: Int,
    val weeklyKm: Double,
    val weeklyHours: Double = weeklyKm / 10.0,
    val runsPerWeek: Int,
    val baseMonths: Int = 3,
    val planWeeks: Int = 12,
    val isReturningFromBreak: Boolean = false,
    val hasRecentRaceOrTtProxy: Boolean = false,
    val pbFocused: Boolean = false,
    val prefersPolarized: Boolean = false,
    val norwegianOptIn: Boolean = false,
    val mafModifier: MafModifier = MafModifier.STEADY_HEALTHY,
)

data class CoachingMethodDecision(
    val method: CoachingMethod,
    val targetBand: LoadFocusBand,
    val mafCeilingBpm: Int? = null,
    val persistentCautionNotice: String? = null,
    val guidanceNotes: List<String> = emptyList(),
)

data class TrainingPhaseSplit(
    val totalWeeks: Int,
    val basePct: Double,
    val buildPct: Double,
    val peakAndTaperPct: Double,
    val baseWeeks: Int,
    val buildWeeks: Int,
    val peakAndTaperWeeks: Int,
    val skipExtendedBase: Boolean,
    val recommendedTaperDays: IntRange,
)

data class DeloadPolicy(
    val cycleLengthDays: Int,
    val deloadEveryNthCycle: Int,
    val volumeMultiplier: Double,
    val keepLightStrides: Boolean,
    val flattenChassisRamp: Boolean,
)

enum class PivotAction {
    REST_OR_EASY_WALK,
    LOW_IMPACT_CROSS_TRAIN_OR_FLAT_Z1_Z2,
    Z2_BASE_CAPPED_40M,
    HOLD_LONG_RUN_FLAT_WITH_STRIDES,
    NUDGE_LAGGING_BUCKET,
    EXECUTE_PLANNED,
}

enum class ReadinessBand {
    REST,
    LOW,
    MODERATE,
    HIGH,
}

data class SmartQueueContext(
    val plannedSessionTitle: String,
    val plannedIsQuality: Boolean,
    val plannedIsLongRun: Boolean,
    val plannedDurationMinutes: Int,
    val manualIllnessOrInjury: Boolean = false,
    val rhrDeltaBpm: Double = 0.0,
    val hrvLowConsecutiveNights: Int = 0,
    val mismatchState: MismatchState = MismatchState.GREEN_BOTH,
    val garminReadinessScore: Int? = null,
    val sleepScore: Int? = null,
    val previousDayWasHard: Boolean = false,
    val priorLongRunFormCollapse: Boolean = false,
    val lowAerDeficitPctPoints: Double = 0.0,
    val highAerDeficitPctPoints: Double = 0.0,
    val anaerDeficitPctPoints: Double = 0.0,
)

data class SmartQueueDecision(
    val action: PivotAction,
    val adjustedDurationMinutes: Int,
    val deferQualitySession: Boolean,
    val nudgeTargetBucket: WorkoutTargetBucket? = null,
    val rationale: String,
)
