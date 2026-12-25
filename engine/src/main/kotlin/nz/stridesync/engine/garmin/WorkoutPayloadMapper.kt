package nz.stridesync.engine.garmin

import com.garmin.fit.Intensity
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WktStepTarget
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CanonicalWorkoutStep
import nz.stridesync.engine.coach.StepEndCondition
import nz.stridesync.engine.coach.StepTargetType
import nz.stridesync.engine.coach.WorkoutStepType
import kotlin.math.roundToInt

data class FlattenedFitWorkoutStep(
    val messageIndex: Int,
    val stepType: WorkoutStepType,
    val intensity: Intensity,
    val durationTypeName: String,
    val fitDurationType: WktStepDuration,
    val durationValue: Long,
    val targetValue: Long,
    val targetType: StepTargetType?,
    val fitTargetType: WktStepTarget,
    val hrBoundsBpm: Pair<Int, Int>? = null,
    val speedBoundsMps: Pair<Double, Double>? = null,
)

data class GarminWorkoutStepPayload(
    val stepOrder: Int,
    val intensity: String,
    val endConditionId: Int,
    val endConditionSymbol: String,
    val endConditionValue: Int?,
    val workoutTargetTypeId: Int,
    val workoutTargetSymbol: String,
    val targetValueOne: Double? = null,
    val targetValueTwo: Double? = null,
    val iterations: Int? = null,
    val childSteps: List<GarminWorkoutStepPayload> = emptyList(),
)

data class GarminWorkoutPayload(
    val title: String,
    val sport: String,
    val endpointSymbol: String,
    val steps: List<GarminWorkoutStepPayload>,
)

/**
 * Verified Garmin Training API OpenAPI 3.0.1 (`training-api-workouts`) request DTOs.
 */
@Serializable
data class GarminTrainingApiStepDto(
    val stepOrder: Int,
    val type: String,
    val intensity: String? = null,
    val durationType: String? = null,
    val durationValue: Double? = null,
    val durationValueType: String? = null,
    val targetType: String? = null,
    val targetValueLow: Double? = null,
    val targetValueHigh: Double? = null,
    val repeatType: String? = null,
    val repeatValue: Double? = null,
    val skipLastRestStep: Boolean? = null,
    val steps: List<GarminTrainingApiStepDto>? = null,
)

@Serializable
data class GarminTrainingApiWorkoutDto(
    val workoutName: String,
    val description: String? = null,
    val sport: String,
    val estimatedDurationInSecs: Int? = null,
    val estimatedDistanceInMeters: Double? = null,
    val workoutProvider: String = "StrideSync",
    val workoutSourceId: String? = null,
    val steps: List<GarminTrainingApiStepDto>,
) {
    fun toJson(): String = portalJson.encodeToString(this)

    companion object {
        private val portalJson = Json {
            encodeDefaults = true
            explicitNulls = false
        }
    }
}

/**
 * Resolves raw BPM bounds for workout targets, flattens canonical nested REPEAT blocks
 * into FIT workout_step sequence rows, and maps canonical steps_json into both symbolic
 * Starter payloads and verified Garmin Workout Portal OpenAPI 3.0.1 JSON payloads.
 */
object WorkoutPayloadMapper {

    const val MIN_HR_FLOOR_BPM = 60
    const val MIN_HR_SPREAD_BPM = 2

    fun resolveHrBoundsBpm(
        lowPct: Int,
        highPct: Int,
        targetType: String,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): Pair<Int, Int> {
        val parsed = runCatching { StepTargetType.valueOf(targetType) }.getOrNull()
        return resolveHrBoundsBpm(
            lowPct = lowPct,
            highPct = highPct,
            targetType = parsed ?: StepTargetType.HR_MAX_PCT,
            lthrBpm = lthrBpm,
            maxHrBpm = maxHrBpm,
        )
    }

    fun resolveHrBoundsBpm(
        lowPct: Int,
        highPct: Int,
        targetType: StepTargetType,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): Pair<Int, Int> {
        val anchorBpm = when (targetType) {
            StepTargetType.HR_LTHR_PCT -> lthrBpm ?: maxHrBpm
            StepTargetType.HR_MAX_PCT -> maxHrBpm ?: lthrBpm
            else -> lthrBpm ?: maxHrBpm
        } ?: error("At least one HR anchor (lthrBpm or maxHrBpm) is required to resolve HR bounds")

        val rawLow = (anchorBpm * (lowPct / 100.0)).roundToInt()
        val rawHigh = (anchorBpm * (highPct / 100.0)).roundToInt()

        var low = rawLow.coerceAtLeast(MIN_HR_FLOOR_BPM)
        var high = rawHigh.coerceAtLeast(low + MIN_HR_SPREAD_BPM)

        if (maxHrBpm != null && maxHrBpm >= MIN_HR_FLOOR_BPM + MIN_HR_SPREAD_BPM) {
            if (high > maxHrBpm) {
                high = maxHrBpm
                low = low.coerceAtMost(high - MIN_HR_SPREAD_BPM).coerceAtLeast(MIN_HR_FLOOR_BPM)
            }
        }
        return low to high
    }

    /**
     * Flattens canonical steps_json (including nested REPEAT blocks) into FIT workout_step rows.
     * Repeat blocks emit child steps first, followed by REPEAT_UNTIL_STEPS_CMPLT with
     * durationValue = startMessageIndex and targetValue = iterations.
     */
    fun flattenToFitSteps(
        plan: CanonicalWorkoutPlan,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): List<FlattenedFitWorkoutStep> {
        val rows = mutableListOf<FlattenedFitWorkoutStep>()
        for (step in plan.steps.sortedBy { it.order }) {
            if (step.type == WorkoutStepType.REPEAT) {
                val repeatStartIndex = rows.size
                for (child in step.children.sortedBy { it.order }) {
                    rows += buildLeafFitStep(
                        messageIndex = rows.size,
                        step = child,
                        lthrBpm = lthrBpm,
                        maxHrBpm = maxHrBpm,
                    )
                }
                val iterations = (step.iterations ?: 1).coerceAtLeast(1)
                rows += FlattenedFitWorkoutStep(
                    messageIndex = rows.size,
                    stepType = WorkoutStepType.REPEAT,
                    intensity = Intensity.ACTIVE,
                    durationTypeName = "REPEAT_UNTIL_STEPS_CMPLTD",
                    fitDurationType = WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT,
                    durationValue = repeatStartIndex.toLong(),
                    targetValue = iterations.toLong(),
                    targetType = null,
                    fitTargetType = WktStepTarget.OPEN,
                )
            } else {
                rows += buildLeafFitStep(
                    messageIndex = rows.size,
                    step = step,
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                )
            }
        }
        return rows
    }

    fun toGarminPayload(
        plan: CanonicalWorkoutPlan,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): GarminWorkoutPayload {
        val mapped = plan.steps.sortedBy { it.order }.map { step ->
            mapStepPayload(step, lthrBpm, maxHrBpm)
        }
        return GarminWorkoutPayload(
            title = plan.title,
            sport = plan.sport,
            endpointSymbol = GarminPortalConstants.WORKOUT_UPLOAD_ENDPOINT,
            steps = mapped,
        )
    }

    /**
     * Maps [plan] into the verified Garmin Training API (`Workout` OpenAPI 3.0.1) payload
     * using string enum discriminators (`WorkoutStep`, `WorkoutRepeatStep`), raw BPM target bounds,
     * and `REPEAT_UNTIL_STEPS_CMPLT`.
     */
    fun toTrainingApiWorkout(
        plan: CanonicalWorkoutPlan,
        clientWorkoutId: String? = null,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): GarminTrainingApiWorkoutDto {
        var nextOrder = 1
        var totalDurationSecs = 0
        var totalDistanceMeters = 0.0

        fun buildLeaf(step: CanonicalWorkoutStep): GarminTrainingApiStepDto {
            val order = nextOrder++
            val intensity = when (step.type) {
                WorkoutStepType.WARMUP -> "WARMUP"
                WorkoutStepType.INTERVAL -> "ACTIVE"
                WorkoutStepType.RECOVERY -> "RECOVERY"
                WorkoutStepType.REST -> "REST"
                WorkoutStepType.COOLDOWN -> "COOLDOWN"
                WorkoutStepType.REPEAT -> "ACTIVE"
            }
            val (durationType, durationValue, durationValueType) = when (step.endCondition) {
                StepEndCondition.TIME_S -> {
                    val secs = (step.endValue ?: 0).coerceAtLeast(1)
                    Triple("TIME", secs.toDouble(), null)
                }
                StepEndCondition.DISTANCE_M -> {
                    val meters = (step.endValue ?: 0).coerceAtLeast(1)
                    Triple("DISTANCE", meters.toDouble(), "METER")
                }
                StepEndCondition.OPEN, null -> Triple("OPEN", null, null)
            }

            val hrBounds = if (step.targetType == StepTargetType.HR_LTHR_PCT ||
                step.targetType == StepTargetType.HR_MAX_PCT
            ) {
                resolveHrBoundsBpm(
                    lowPct = step.lowPct ?: 65,
                    highPct = step.highPct ?: 80,
                    targetType = step.targetType,
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                )
            } else {
                null
            }

            val speedBounds = if (step.lowSpeedMps != null && step.highSpeedMps != null) {
                step.lowSpeedMps to step.highSpeedMps
            } else {
                null
            }

            val (targetType, targetLow, targetHigh) = when {
                hrBounds != null -> Triple("HEART_RATE", hrBounds.first.toDouble(), hrBounds.second.toDouble())
                speedBounds != null -> Triple("SPEED", speedBounds.first, speedBounds.second)
                else -> Triple("OPEN", null, null)
            }

            return GarminTrainingApiStepDto(
                stepOrder = order,
                type = "WorkoutStep",
                intensity = intensity,
                durationType = durationType,
                durationValue = durationValue,
                durationValueType = durationValueType,
                targetType = targetType,
                targetValueLow = targetLow,
                targetValueHigh = targetHigh,
            )
        }

        val mappedSteps = plan.steps.sortedBy { it.order }.map { step ->
            if (step.type == WorkoutStepType.REPEAT) {
                val repeatOrder = nextOrder++
                val iterations = (step.iterations ?: 1).coerceAtLeast(1)
                val children = step.children.sortedBy { it.order }.map { child ->
                    when (child.endCondition) {
                        StepEndCondition.TIME_S -> totalDurationSecs += (child.endValue ?: 0) * iterations
                        StepEndCondition.DISTANCE_M -> totalDistanceMeters += (child.endValue ?: 0) * iterations
                        else -> Unit
                    }
                    buildLeaf(child)
                }
                GarminTrainingApiStepDto(
                    stepOrder = repeatOrder,
                    type = "WorkoutRepeatStep",
                    repeatType = "REPEAT_UNTIL_STEPS_CMPLT",
                    repeatValue = iterations.toDouble(),
                    skipLastRestStep = false,
                    steps = children,
                )
            } else {
                when (step.endCondition) {
                    StepEndCondition.TIME_S -> totalDurationSecs += (step.endValue ?: 0)
                    StepEndCondition.DISTANCE_M -> totalDistanceMeters += (step.endValue ?: 0)
                    else -> Unit
                }
                buildLeaf(step)
            }
        }

        val portalSport = when (plan.sport.uppercase()) {
            "CYCLING", "BIKE" -> "CYCLING"
            "SWIMMING", "SWIM", "LAP_SWIMMING" -> "LAP_SWIMMING"
            "STRENGTH_TRAINING" -> "STRENGTH_TRAINING"
            else -> "RUNNING"
        }

        return GarminTrainingApiWorkoutDto(
            workoutName = plan.title.take(64),
            description = "StrideSync ${plan.coachingMethod?.name ?: "WORKOUT"} (${plan.targetBucket.name})",
            sport = portalSport,
            estimatedDurationInSecs = totalDurationSecs.takeIf { it > 0 },
            estimatedDistanceInMeters = totalDistanceMeters.takeIf { it > 0.0 },
            workoutProvider = "StrideSync",
            workoutSourceId = clientWorkoutId,
            steps = mappedSteps,
        )
    }

    private fun buildLeafFitStep(
        messageIndex: Int,
        step: CanonicalWorkoutStep,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): FlattenedFitWorkoutStep {
        val (durName, fitDur, durVal) = when (step.endCondition) {
            StepEndCondition.TIME_S -> Triple(
                "TIME_S",
                WktStepDuration.TIME,
                (step.endValue ?: 0).toLong(),
            )
            StepEndCondition.DISTANCE_M -> Triple(
                "DISTANCE_M",
                WktStepDuration.DISTANCE,
                (step.endValue ?: 0).toLong(),
            )
            StepEndCondition.OPEN, null -> Triple(
                "OPEN",
                WktStepDuration.OPEN,
                0L,
            )
        }

        val hrBounds = if (step.targetType == StepTargetType.HR_LTHR_PCT ||
            step.targetType == StepTargetType.HR_MAX_PCT
        ) {
            val lowPct = step.lowPct ?: 65
            val highPct = step.highPct ?: 80
            resolveHrBoundsBpm(lowPct, highPct, step.targetType, lthrBpm, maxHrBpm)
        } else {
            null
        }

        val speedBounds = if (step.lowSpeedMps != null && step.highSpeedMps != null) {
            step.lowSpeedMps to step.highSpeedMps
        } else {
            null
        }

        val fitTarget = when {
            hrBounds != null -> WktStepTarget.HEART_RATE
            speedBounds != null -> WktStepTarget.SPEED
            else -> WktStepTarget.OPEN
        }

        return FlattenedFitWorkoutStep(
            messageIndex = messageIndex,
            stepType = step.type,
            intensity = mapIntensity(step.type),
            durationTypeName = durName,
            fitDurationType = fitDur,
            durationValue = durVal,
            targetValue = 0L,
            targetType = step.targetType,
            fitTargetType = fitTarget,
            hrBoundsBpm = hrBounds,
            speedBoundsMps = speedBounds,
        )
    }

    private fun mapStepPayload(
        step: CanonicalWorkoutStep,
        lthrBpm: Int?,
        maxHrBpm: Int?,
    ): GarminWorkoutStepPayload {
        if (step.type == WorkoutStepType.REPEAT) {
            return GarminWorkoutStepPayload(
                stepOrder = step.order,
                intensity = "REPEAT",
                endConditionId = GarminPortalConstants.END_CONDITION_LAP_BUTTON_ID,
                endConditionSymbol = "VERIFY_END_CONDITION_REPEAT",
                endConditionValue = step.iterations,
                workoutTargetTypeId = GarminPortalConstants.WORKOUT_TARGET_TYPE_OPEN_ID,
                workoutTargetSymbol = GarminPortalConstants.TARGET_REF_OPEN,
                iterations = step.iterations,
                childSteps = step.children.sortedBy { it.order }.map {
                    mapStepPayload(it, lthrBpm, maxHrBpm)
                },
            )
        }

        val (endId, endSymbol) = when (step.endCondition) {
            StepEndCondition.TIME_S -> GarminPortalConstants.END_CONDITION_TIME_S_ID to "VERIFY_END_CONDITION_TIME"
            StepEndCondition.DISTANCE_M -> GarminPortalConstants.END_CONDITION_DISTANCE_M_ID to "VERIFY_END_CONDITION_DISTANCE"
            StepEndCondition.OPEN, null -> GarminPortalConstants.END_CONDITION_LAP_BUTTON_ID to "VERIFY_END_CONDITION_OPEN"
        }

        var targetId = GarminPortalConstants.WORKOUT_TARGET_TYPE_OPEN_ID
        var targetSymbol = GarminPortalConstants.TARGET_REF_OPEN
        var v1: Double? = null
        var v2: Double? = null

        if (step.targetType == StepTargetType.HR_LTHR_PCT || step.targetType == StepTargetType.HR_MAX_PCT) {
            val (lowBpm, highBpm) = resolveHrBoundsBpm(
                lowPct = step.lowPct ?: 65,
                highPct = step.highPct ?: 80,
                targetType = step.targetType,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
            )
            targetId = GarminPortalConstants.WORKOUT_TARGET_TYPE_HR_CUSTOM_RANGE_ID
            targetSymbol = step.targetIdRef ?: GarminPortalConstants.TARGET_REF_HR_CUSTOM_RANGE
            v1 = lowBpm.toDouble()
            v2 = highBpm.toDouble()
        } else if (step.lowSpeedMps != null && step.highSpeedMps != null) {
            targetId = GarminPortalConstants.WORKOUT_TARGET_TYPE_SPEED_CUSTOM_RANGE_ID
            targetSymbol = step.targetIdRef ?: GarminPortalConstants.TARGET_REF_SPEED_CUSTOM_RANGE
            v1 = step.lowSpeedMps
            v2 = step.highSpeedMps
        }

        return GarminWorkoutStepPayload(
            stepOrder = step.order,
            intensity = step.type.name,
            endConditionId = endId,
            endConditionSymbol = endSymbol,
            endConditionValue = step.endValue,
            workoutTargetTypeId = targetId,
            workoutTargetSymbol = targetSymbol,
            targetValueOne = v1,
            targetValueTwo = v2,
        )
    }

    private fun mapIntensity(type: WorkoutStepType): Intensity = when (type) {
        WorkoutStepType.WARMUP -> Intensity.WARMUP
        WorkoutStepType.INTERVAL -> Intensity.ACTIVE
        WorkoutStepType.RECOVERY -> Intensity.RECOVERY
        WorkoutStepType.REST -> Intensity.REST
        WorkoutStepType.COOLDOWN -> Intensity.COOLDOWN
        WorkoutStepType.REPEAT -> Intensity.ACTIVE
    }
}
