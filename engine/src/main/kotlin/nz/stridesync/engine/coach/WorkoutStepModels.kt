package nz.stridesync.engine.coach

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class WorkoutTargetBucket {
    LOW_AER,
    HIGH_AER,
    ANAER,
}

@Serializable
enum class WorkoutStepType {
    WARMUP,
    INTERVAL,
    RECOVERY,
    REST,
    COOLDOWN,
    REPEAT,
}

@Serializable
enum class StepEndCondition {
    TIME_S,
    DISTANCE_M,
    OPEN,
}

@Serializable
enum class StepTargetType {
    HR_LTHR_PCT,
    HR_MAX_PCT,
    PACE_VDOT_E,
    PACE_VDOT_M,
    PACE_VDOT_T,
    PACE_VDOT_I,
    PACE_VDOT_R,
    OPEN,
}

@Serializable
data class CanonicalWorkoutStep(
    val order: Int,
    val type: WorkoutStepType,
    val endCondition: StepEndCondition? = null,
    val endValue: Int? = null,
    val targetType: StepTargetType? = null,
    val lowPct: Int? = null,
    val highPct: Int? = null,
    val lowSpeedMps: Double? = null,
    val highSpeedMps: Double? = null,
    val targetIdRef: String? = null,
    val iterations: Int? = null,
    val children: List<CanonicalWorkoutStep> = emptyList(),
)

@Serializable
data class CanonicalWorkoutPlan(
    val schemaVersion: Int = 1,
    val sport: String = "RUNNING",
    val title: String,
    val targetBucket: WorkoutTargetBucket,
    val coachingMethod: CoachingMethod? = null,
    val steps: List<CanonicalWorkoutStep>,
) {
    fun toStepsJson(): String = StepsJsonCodec.encode(this)

    companion object {
        fun fromStepsJson(json: String): CanonicalWorkoutPlan = StepsJsonCodec.decode(json)
    }
}

object StepsJsonCodec {
    val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun encode(plan: CanonicalWorkoutPlan): String = json.encodeToString(plan)

    fun decode(raw: String): CanonicalWorkoutPlan = json.decodeFromString(raw)
}
