package nz.stridesync.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.garmin.GarminPortalConstants
import nz.stridesync.engine.garmin.GarminWorkoutPayload
import nz.stridesync.engine.garmin.GarminWorkoutStepPayload
import nz.stridesync.engine.garmin.WorkoutPayloadMapper

@Serializable
private data class WireGarminStep(
    val stepOrder: Int,
    val intensity: String,
    val endConditionId: Int,
    val endConditionValue: Int? = null,
    val workoutTargetTypeId: Int,
    val targetValueOne: Double? = null,
    val targetValueTwo: Double? = null,
    val iterations: Int? = null,
    val childSteps: List<WireGarminStep> = emptyList(),
)

@Serializable
private data class WireGarminWorkoutPayload(
    val title: String,
    val sport: String,
    val steps: List<WireGarminStep>,
)

sealed interface WorkoutPushOutcome {
    data class Pushed(
        val clientWorkoutId: String,
        val garminWorkoutId: String?,
        val idempotent: Boolean,
    ) : WorkoutPushOutcome

    data class PortalUnverifiedNotice(
        val message: String,
        val mappedPayload: GarminWorkoutPayload,
    ) : WorkoutPushOutcome

    data class AuthRequired(val reason: String) : WorkoutPushOutcome
    data class Failed(val reason: String) : WorkoutPushOutcome
}

/**
 * Maps canonical workouts via :engine WorkoutPayloadMapper and pushes them through
 * POST /v1/workouts/push. Live API pushes are strictly gated behind portalConstantsVerified,
 * which remains false whenever any GarminPortalConstants field holds VERIFY_* or -1.
 */
class WorkoutPushCoordinator(
    private val secretsStore: RelaySecretsStore,
    private val apiClient: RelayApiClient,
    private val database: StrideSyncDatabase? = null,
    private val portalConstantsVerifiedOverride: Boolean? = null,
) {
    private val json = Json { encodeDefaults = false }

    val portalConstantsVerified: Boolean
        get() = portalConstantsVerifiedOverride ?: isPortalConstantsVerified()

    suspend fun pushWorkout(
        clientWorkoutId: String,
        scheduledLocalDate: String,
        plan: CanonicalWorkoutPlan,
        lthrBpm: Int?,
        maxHrBpm: Int?,
        plannedWorkoutId: String? = null,
    ): WorkoutPushOutcome {
        val resolvedLthr = lthrBpm
        val resolvedMaxHr = maxHrBpm ?: if (lthrBpm == null) DEFAULT_FALLBACK_MAX_HR_BPM else null
        val mapped = WorkoutPayloadMapper.toGarminPayload(
            plan = plan,
            lthrBpm = resolvedLthr,
            maxHrBpm = resolvedMaxHr,
        )

        if (portalConstantsVerifiedOverride == false) {
            return WorkoutPushOutcome.PortalUnverifiedNotice(
                message = UNVERIFIED_PORTAL_NOTICE,
                mappedPayload = mapped,
            )
        }

        val creds = secretsStore.readCredentials()
        val connected = when (creds) {
            is RelayCredentialsState.Connected -> creds
            is RelayCredentialsState.Disconnected ->
                return if (!portalConstantsVerified) {
                    WorkoutPushOutcome.PortalUnverifiedNotice(
                        message = UNVERIFIED_PORTAL_NOTICE,
                        mappedPayload = mapped,
                    )
                } else {
                    WorkoutPushOutcome.AuthRequired("DISCONNECTED")
                }
            is RelayCredentialsState.RequiresReconnect ->
                return WorkoutPushOutcome.AuthRequired(creds.reason)
        }

        val isDirectSession = GarminOAuthCoordinator.isDirectToken(connected.relayBearerToken)
        if (!isDirectSession && !portalConstantsVerified) {
            return WorkoutPushOutcome.PortalUnverifiedNotice(
                message = UNVERIFIED_PORTAL_NOTICE,
                mappedPayload = mapped,
            )
        }

        val wireJson = if (isDirectSession) {
            WorkoutPayloadMapper.toTrainingApiWorkout(
                plan = plan,
                clientWorkoutId = clientWorkoutId,
                lthrBpm = resolvedLthr,
                maxHrBpm = resolvedMaxHr,
            ).toJson()
        } else {
            json.encodeToString(mapped.toWire())
        }

        val authBearer = if (isDirectSession) {
            GarminOAuthCoordinator.extractRawDirectBearer(connected.relayBearerToken)
                ?: connected.relayBearerToken
        } else {
            connected.relayBearerToken
        }

        return try {
            val res = apiClient.pushWorkout(
                bearerToken = authBearer,
                clientWorkoutId = clientWorkoutId,
                scheduledDate = scheduledLocalDate,
                payloadJson = wireJson,
                userId = if (isDirectSession) connected.athleteKey else null,
            )
            if (res.status == "PENDING") {
                return WorkoutPushOutcome.PortalUnverifiedNotice(
                    message = UNVERIFIED_PORTAL_NOTICE,
                    mappedPayload = mapped,
                )
            }
            if (plannedWorkoutId != null && database != null) {
                val activePlan = database.planningAndEventsDao().getActiveTrainingPlan()
                if (activePlan != null) {
                    val workouts = database.planningAndEventsDao()
                        .getPlannedWorkoutsFrom(activePlan.id, scheduledLocalDate)
                    val target = workouts.firstOrNull { it.id == plannedWorkoutId }
                    if (target != null) {
                        database.planningAndEventsDao().upsertPlannedWorkouts(
                            listOf(
                                target.copy(
                                    status = PlannedWorkoutStatus.PUSHED,
                                    garminWorkoutId = res.garminWorkoutId,
                                ),
                            ),
                        )
                    }
                }
            }
            WorkoutPushOutcome.Pushed(
                clientWorkoutId = res.clientWorkoutId,
                garminWorkoutId = res.garminWorkoutId,
                idempotent = res.idempotent,
            )
        } catch (e: RelayApiException) {
            when {
                e.httpStatus == 401 -> {
                    secretsStore.clearRelayBearerTokenOnly()
                    WorkoutPushOutcome.AuthRequired(e.errorCode)
                }
                e.upstreamStatus == 403 || e.upstreamStatus == 405 || e.errorCode == "PORTAL_CONSTANTS_UNVERIFIED" ->
                    WorkoutPushOutcome.PortalUnverifiedNotice(
                        message = UNVERIFIED_PORTAL_NOTICE,
                        mappedPayload = mapped,
                    )
                else -> WorkoutPushOutcome.Failed(e.message)
            }
        } catch (e: Exception) {
            WorkoutPushOutcome.Failed(e.message ?: "Workout push failed")
        }
    }

    private fun GarminWorkoutPayload.toWire(): WireGarminWorkoutPayload = WireGarminWorkoutPayload(
        title = title,
        sport = sport,
        steps = steps.map { it.toWire() },
    )

    private fun GarminWorkoutStepPayload.toWire(): WireGarminStep = WireGarminStep(
        stepOrder = stepOrder,
        intensity = intensity,
        endConditionId = endConditionId,
        endConditionValue = endConditionValue,
        workoutTargetTypeId = workoutTargetTypeId,
        targetValueOne = targetValueOne,
        targetValueTwo = targetValueTwo,
        iterations = iterations,
        childSteps = childSteps.map { it.toWire() },
    )

    companion object {
        const val DEFAULT_FALLBACK_MAX_HR_BPM = 186
        const val UNVERIFIED_PORTAL_NOTICE =
            "Wireless Garmin watch push requires Garmin Training API access. Tap Export .FIT / Share .FIT below to copy this workout to your watch via \\GARMIN\\NewFiles."

        fun isPortalConstantsVerified(): Boolean {
            val requiredUrlsAndHeaders = listOf(
                GarminPortalConstants.OAUTH_AUTHORIZE_URL,
                GarminPortalConstants.OAUTH_TOKEN_URL,
                GarminPortalConstants.WORKOUT_UPLOAD_ENDPOINT,
                GarminPortalConstants.WEBHOOK_SIGNATURE_HEADER,
            )
            val requiredNumericIds = listOf(
                GarminPortalConstants.WORKOUT_TARGET_TYPE_HR_CUSTOM_RANGE_ID,
                GarminPortalConstants.WORKOUT_TARGET_TYPE_SPEED_CUSTOM_RANGE_ID,
                GarminPortalConstants.WORKOUT_TARGET_TYPE_OPEN_ID,
                GarminPortalConstants.END_CONDITION_TIME_S_ID,
                GarminPortalConstants.END_CONDITION_DISTANCE_M_ID,
                GarminPortalConstants.END_CONDITION_LAP_BUTTON_ID,
            )
            return requiredUrlsAndHeaders.none { it.isBlank() || it.startsWith("VERIFY_") } &&
                requiredNumericIds.none { it < 0 }
        }
    }
}
