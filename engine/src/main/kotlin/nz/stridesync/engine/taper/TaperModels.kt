package nz.stridesync.engine.taper

import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.ReadinessBand
import nz.stridesync.engine.load.MismatchState
import java.time.LocalDate

enum class EventPriority {
    PRIMARY_A,
    SECONDARY_B,
    SOCIAL_C,
}

enum class SecondaryBStrategy {
    TRAIN_THROUGH,
    MINI_TAPER,
}

enum class RaceDistanceCategory(
    val distanceMeters: Double,
    val defaultPrimaryTaperDays: Int,
    val defaultPrimaryPostDays: Int,
    val defaultMiniTaperDays: Int,
    val defaultMiniPostDays: Int,
    val defaultTrainThroughPostDays: Int,
    val minPrePrimaryBufferDaysForB: Int,
) {
    FIVE_K(5000.0, 7, 4, 5, 3, 3, 10),
    TEN_K(10000.0, 10, 5, 6, 4, 4, 14),
    HALF_MARATHON(21097.5, 14, 10, 7, 6, 6, 21),
    MARATHON(42195.0, 18, 17, 12, 14, 10, 42),
}

enum class TaperDayKind {
    TAPER_WORKOUT,
    SHAKEOUT_20_30M,
    REST,
    RACE_DAY,
    RECOVERY,
    REVERSE_TAPER_REBUILD,
}

data class TaperDayPlan(
    val dayIndex: Int,
    val date: LocalDate?,
    val loadMultiplier: Double,
    val kind: TaperDayKind,
    val keepRacePaceTouch: Boolean = false,
)

data class RaceEventSpec(
    val id: String,
    val name: String,
    val date: LocalDate,
    val distance: RaceDistanceCategory,
    val priority: EventPriority,
    val secondaryStrategy: SecondaryBStrategy? = null,
    val isTrailOrHilly: Boolean = false,
    val elevationGainMeters: Double = 0.0,
)

data class RaceMorningTargetBand(
    val engineTsbRange: ClosedFloatingPointRange<Double>?,
    val chassisTsbRange: ClosedFloatingPointRange<Double>?,
    val suppressTsbChase: Boolean,
)

data class TrainThroughDayResult(
    val requestedMultiplier: Double,
    val effectiveMultiplier: Double,
    val scaledLoad: Double,
    val wasClamped: Boolean,
)

data class PostRaceLinkResult(
    val postRaceRecalFlag: Int,
    val overwriteGarminLthr: Boolean,
)

enum class EventCollisionCode {
    CONFLICT_DOUBLE_A_PEAK,
    CONFLICT_B_INSIDE_A_TAPER,
    WARN_MARATHON_TRAIN_THROUGH,
    MERGE_RECOVERY_DROP_BIG_WEEK,
    WARN_SOCIAL_C_IN_A_MARATHON_BUILD,
}

data class EventCollisionWarning(
    val code: EventCollisionCode,
    val blocksSilentSave: Boolean,
    val involvedEventIds: List<String>,
    val message: String,
)

enum class ScheduledSlotRole {
    PRIMARY_RACE,
    SECONDARY_RACE,
    SOCIAL_RACE,
    TAPER,
    SHAKEOUT,
    RECOVERY,
    HARD_QUALITY,
    EASY_OR_AEROBIC,
}

data class MicrocycleTemplateSlot(
    val offsetDaysFromCycleStart: Int,
    val isHardSession: Boolean,
    val title: String,
)

data class ScheduledDaySlot(
    val date: LocalDate,
    val role: ScheduledSlotRole,
    val title: String,
    val volumeMultiplier: Double,
    val isHardSession: Boolean,
    val trimmedByTaper: Boolean = false,
)

data class BackAnchoredScheduleResult(
    val days: List<ScheduledDaySlot>,
    val taperStartDate: LocalDate?,
    val taperEndDate: LocalDate?,
    val collisions: List<EventCollisionWarning>,
)

data class RecoveryUnlockDecision(
    val qualityUnlocked: Boolean,
    val reason: String,
)

fun trackDefaults(track: AthleteTrack): Pair<Double, Double> = when (track) {
    AthleteTrack.TRACK_B -> 0.75 to 0.30
    AthleteTrack.TRACK_A -> 0.85 to 0.40
}

fun defaultMismatchForUnlock(
    daysSinceRace: Int,
    minRecoveryDays: Int,
    readinessBand: ReadinessBand,
    chassisTsbEntering: Double,
    mismatchState: MismatchState,
): RecoveryUnlockDecision {
    val unlocked = daysSinceRace >= minRecoveryDays &&
        readinessBand != ReadinessBand.REST &&
        chassisTsbEntering >= -15.0 &&
        mismatchState == MismatchState.GREEN_BOTH
    val reason = if (unlocked) {
        "Quality unlocked after recovery window."
    } else {
        "Quality locked until min recovery days, non-REST readiness, and chassis TSB >= -15."
    }
    return RecoveryUnlockDecision(qualityUnlocked = unlocked, reason = reason)
}
