package nz.stridesync.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Serializable
data class AuthStartRequest(
    @SerialName("athlete_key") val athleteKey: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("consent_version") val consentVersion: String,
)

@Serializable
data class AuthStartResponse(
    @SerialName("authorize_url") val authorizeUrl: String,
    val state: String,
    @SerialName("expires_in_s") val expiresInS: Int,
    @SerialName("portal_constants_verified") val portalConstantsVerified: Boolean = false,
)

@Serializable
data class AuthClaimRequest(
    @SerialName("handoff_code") val handoffCode: String,
    @SerialName("athlete_key") val athleteKey: String,
)

@Serializable
data class AuthClaimResponse(
    @SerialName("relay_bearer_token") val relayBearerToken: String,
    @SerialName("garmin_connected") val garminConnected: Boolean,
    @SerialName("athlete_key") val athleteKey: String,
)

@Serializable
data class RelayEventDto(
    @SerialName("event_id") val eventId: String,
    @SerialName("event_type") val eventType: String,
    @SerialName("garmin_ref_id") val garminRefId: String? = null,
    @SerialName("payload_json") val payloadJson: String? = null,
    @SerialName("r2_object_key") val r2ObjectKey: String? = null,
    @SerialName("received_utc") val receivedUtc: Long,
)

@Serializable
data class RelayEventsResponse(
    val events: List<RelayEventDto> = emptyList(),
)

@Serializable
data class RelayAckRequest(
    @SerialName("event_ids") val eventIds: List<String>,
)

@Serializable
data class RelayAckResponse(
    val acked: Int,
    @SerialName("deleted_r2") val deletedR2: Int = 0,
)

@Serializable
data class WorkoutPushRequest(
    @SerialName("client_workout_id") val clientWorkoutId: String,
    @SerialName("scheduled_date") val scheduledDate: String,
    @SerialName("payload_json") val payloadJson: String,
    @SerialName("athlete_key") val athleteKey: String? = null,
)

@Serializable
data class WorkoutPushResponse(
    @SerialName("client_workout_id") val clientWorkoutId: String,
    @SerialName("garmin_workout_id") val garminWorkoutId: String? = null,
    @SerialName("garmin_schedule_id") val garminScheduleId: String? = null,
    val status: String,
    val idempotent: Boolean = false,
)

@Serializable
data class NarrateRequest(
    @SerialName("flashcard_id") val flashcardId: String,
    val category: String,
    @SerialName("persona_track") val personaTrack: String,
    @SerialName("method_id") val methodId: String,
    val severity: String,
    val confidence: String,
    @SerialName("heat_confounder") val heatConfounder: Boolean,
    val metrics: Map<String, Double>,
    @SerialName("recommended_action_code") val recommendedActionCode: String,
)

@Serializable
data class NarrateResponse(
    val status: String,
    val reason: String? = null,
    val headline: String? = null,
    val body: String? = null,
)

@Serializable
data class GarminConnectionStatusResponse(
    val connected: Boolean = false,
    @SerialName("garmin_user_id") val garminUserId: String? = null,
    @SerialName("expires_at") val expiresAt: Long? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
    @SerialName("session_token") val sessionToken: String? = null,
)

@Serializable
data class GarminDirectActivityDto(
    @SerialName("summary_id") val summaryId: String,
    @SerialName("garmin_user_id") val garminUserId: String,
    @SerialName("activity_type") val activityType: String? = null,
    @SerialName("start_time_seconds") val startTimeSeconds: Long? = null,
    @SerialName("duration_seconds") val durationSeconds: Int? = null,
    @SerialName("distance_meters") val distanceMeters: Double? = null,
    @SerialName("avg_hr") val avgHr: Double? = null,
    @SerialName("raw_json") val rawJson: String? = null,
    @SerialName("r2_fit_key") val r2FitKey: String? = null,
    @SerialName("received_at") val receivedAt: Long = 0L,
)

@Serializable
data class GarminDirectActivitiesResponse(
    val connected: Boolean = false,
    @SerialName("garmin_user_id") val garminUserId: String? = null,
    val activities: List<GarminDirectActivityDto> = emptyList(),
)

@Serializable
data class GarminDirectWellnessDto(
    @SerialName("garmin_user_id") val garminUserId: String,
    @SerialName("calendar_date") val calendarDate: String,
    @SerialName("resting_hr") val restingHr: Int? = null,
    @SerialName("stress_avg") val stressAvg: Int? = null,
    @SerialName("body_battery_high") val bodyBatteryHigh: Int? = null,
    @SerialName("sleep_score") val sleepScore: Int? = null,
    @SerialName("sleep_duration_s") val sleepDurationS: Int? = null,
    @SerialName("hrv_nightly_ms") val hrvNightlyMs: Double? = null,
    @SerialName("hrv_7d_avg_ms") val hrv7dAvgMs: Double? = null,
    @SerialName("updated_at") val updatedAt: Long = 0L,
)

@Serializable
data class GarminDirectWellnessResponse(
    val connected: Boolean = false,
    @SerialName("garmin_user_id") val garminUserId: String? = null,
    val wellness: List<GarminDirectWellnessDto> = emptyList(),
)

@Serializable
data class RelayErrorBody(
    val error: String? = null,
    val reason: String? = null,
    val status: Int? = null,
    val detail: String? = null,
)

class RelayApiException(
    val httpStatus: Int,
    val errorCode: String,
    override val message: String,
    val upstreamStatus: Int? = null,
    val detail: String? = null,
) : IOException(message)

/**
 * HTTP client communicating with the StrideSync Cloudflare Worker relay.
 * Holds zero Garmin or LLM secrets in the APK; authenticates only with the
 * device-scoped 256-bit relay_bearer_token sealed in AndroidKeyStore.
 */
class RelayApiClient(
    private val baseUrl: String = LIVE_RELAY_BASE_URL,
    private val httpClient: OkHttpClient = defaultClient(),
) {
    private val normalizedBase = baseUrl.trimEnd('/')
    val relayOrigin: String get() = normalizedBase

    fun buildDirectOAuthStartUrl(userId: String): String {
        val encoded = URLEncoder.encode(userId, "UTF-8")
        return "$normalizedBase/v1/auth/start?userId=$encoded"
    }

    suspend fun getConnectionStatus(userId: String): GarminConnectionStatusResponse =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(userId, "UTF-8")
            val req = Request.Builder()
                .url("$normalizedBase/v1/connections/status?userId=$encoded")
                .get()
                .build()
            executeString(req) { raw ->
                json.decodeFromString<GarminConnectionStatusResponse>(raw)
            }
        }

    suspend fun fetchDirectActivities(
        userId: String,
        sinceReceivedUtc: Long? = null,
        limit: Int = 50,
        bearerToken: String? = null,
    ): GarminDirectActivitiesResponse = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(userId, "UTF-8")
        val clamped = limit.coerceIn(1, 100)
        val sincePart = sinceReceivedUtc?.takeIf { it > 0L }?.let { "&since=$it" }.orEmpty()
        val reqBuilder = Request.Builder()
            .url("$normalizedBase/v1/activities?userId=$encoded$sincePart&limit=$clamped")
            .get()
        bearerToken?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Authorization", "Bearer $it") }
        executeString(reqBuilder.build()) { raw ->
            json.decodeFromString<GarminDirectActivitiesResponse>(raw)
        }
    }

    suspend fun downloadDirectActivityFit(
        summaryId: String,
        userId: String,
        bearerToken: String? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        val encodedSummary = URLEncoder.encode(summaryId, "UTF-8")
        val encodedUser = URLEncoder.encode(userId, "UTF-8")
        val reqBuilder = Request.Builder()
            .url("$normalizedBase/v1/activities/$encodedSummary/fit?userId=$encodedUser")
            .get()
        bearerToken?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Authorization", "Bearer $it") }
        httpClient.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw parseError(res.code, res.body?.string())
            }
            res.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun fetchDirectWellness(
        userId: String,
        limit: Int = 30,
        bearerToken: String? = null,
    ): GarminDirectWellnessResponse = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(userId, "UTF-8")
        val clamped = limit.coerceIn(1, 60)
        val reqBuilder = Request.Builder()
            .url("$normalizedBase/v1/wellness?userId=$encoded&limit=$clamped")
            .get()
        bearerToken?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Authorization", "Bearer $it") }
        executeString(reqBuilder.build()) { raw ->
            json.decodeFromString<GarminDirectWellnessResponse>(raw)
        }
    }

    suspend fun deleteDirectConnection(
        userId: String,
        bearerToken: String? = null,
    ) = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(userId, "UTF-8")
        val reqBuilder = Request.Builder()
            .url("$normalizedBase/v1/connections?userId=$encoded")
            .delete()
        bearerToken?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Authorization", "Bearer $it") }
        httpClient.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful && res.code != 204) {
                throw parseError(res.code, res.body?.string())
            }
        }
    }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun authStart(
        athleteKey: String,
        deviceId: String,
        consentVersion: String,
    ): AuthStartResponse = postJson(
        path = "/v1/auth/start",
        bearerToken = null,
        body = json.encodeToString(AuthStartRequest(athleteKey, deviceId, consentVersion)),
    ) { raw -> json.decodeFromString<AuthStartResponse>(raw) }

    suspend fun authClaim(
        handoffCode: String,
        athleteKey: String,
    ): AuthClaimResponse = postJson(
        path = "/v1/auth/claim",
        bearerToken = null,
        body = json.encodeToString(AuthClaimRequest(handoffCode, athleteKey)),
    ) { raw -> json.decodeFromString<AuthClaimResponse>(raw) }

    suspend fun pullEvents(
        bearerToken: String,
        limit: Int = 50,
    ): List<RelayEventDto> = withContext(Dispatchers.IO) {
        val clamped = limit.coerceIn(1, 50)
        val req = Request.Builder()
            .url("$normalizedBase/v1/relay/events?limit=$clamped")
            .header("Authorization", "Bearer $bearerToken")
            .get()
            .build()
        executeString(req) { raw ->
            json.decodeFromString<RelayEventsResponse>(raw).events
        }
    }

    suspend fun downloadFitBytes(
        bearerToken: String,
        eventId: String,
    ): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$normalizedBase/v1/relay/fit/$eventId")
            .header("Authorization", "Bearer $bearerToken")
            .get()
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw parseError(res.code, res.body?.string())
            }
            res.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun ackEvents(
        bearerToken: String,
        eventIds: List<String>,
    ): RelayAckResponse {
        if (eventIds.isEmpty()) return RelayAckResponse(acked = 0, deletedR2 = 0)
        var totalAcked = 0
        var totalDeletedR2 = 0
        for (chunk in eventIds.distinct().chunked(MAX_ACK_IDS)) {
            val res = postJson(
                path = "/v1/relay/ack",
                bearerToken = bearerToken,
                body = json.encodeToString(RelayAckRequest(chunk)),
            ) { raw -> json.decodeFromString<RelayAckResponse>(raw) }
            totalAcked += res.acked
            totalDeletedR2 += res.deletedR2
        }
        return RelayAckResponse(acked = totalAcked, deletedR2 = totalDeletedR2)
    }

    suspend fun pushWorkout(
        bearerToken: String,
        clientWorkoutId: String,
        scheduledDate: String,
        payloadJson: String,
        userId: String? = null,
    ): WorkoutPushResponse {
        val query = userId?.takeIf { it.isNotBlank() }?.let {
            "?userId=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        return postJson(
            path = "/v1/workouts/push$query",
            bearerToken = bearerToken,
            body = json.encodeToString(
                WorkoutPushRequest(
                    clientWorkoutId = clientWorkoutId,
                    scheduledDate = scheduledDate,
                    payloadJson = payloadJson,
                    athleteKey = userId,
                ),
            ),
        ) { raw -> json.decodeFromString<WorkoutPushResponse>(raw) }
    }

    suspend fun deleteWorkout(
        bearerToken: String,
        clientWorkoutId: String,
        userId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val query = userId?.takeIf { it.isNotBlank() }?.let {
            "?userId=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        val req = Request.Builder()
            .url("$normalizedBase/v1/workouts/${URLEncoder.encode(clientWorkoutId, "UTF-8")}$query")
            .header("Authorization", "Bearer $bearerToken")
            .delete()
            .build()
        executeString(req) { Unit }
    }

    suspend fun disconnect(bearerToken: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$normalizedBase/v1/auth/disconnect")
            .header("Authorization", "Bearer $bearerToken")
            .delete()
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful && res.code != 204) {
                throw parseError(res.code, res.body?.string())
            }
        }
    }

    /**
     * Calls Cloudflare Worker POST /v1/narrate with an anonymised numeric snapshot and a strict
     * <= 4 s timeout budget. HTTP 429 daily-cap responses map to FALLBACK_DETERMINISTIC.
     */
    suspend fun narrate(
        bearerToken: String,
        payload: NarrateRequest,
        timeoutMillis: Long = MAX_NARRATOR_TIMEOUT_MS,
        userId: String? = null,
    ): NarrateResponse = withContext(Dispatchers.IO) {
        val clampedTimeout = timeoutMillis.coerceIn(1L, MAX_NARRATOR_TIMEOUT_MS)
        val bodyStr = json.encodeToString(NarrateRequest.serializer(), payload)
        val reqBuilder = Request.Builder()
            .url("$normalizedBase/v1/narrate")
            .header("Authorization", "Bearer $bearerToken")
            .post(bodyStr.toRequestBody(JSON_MEDIA_TYPE))
        userId?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-User-Id", it) }
        val req = reqBuilder.build()
        val scopedClient = httpClient.newBuilder()
            .callTimeout(clampedTimeout, TimeUnit.MILLISECONDS)
            .readTimeout(clampedTimeout, TimeUnit.MILLISECONDS)
            .build()
        scopedClient.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (res.code == 429) {
                return@withContext runCatching {
                    json.decodeFromString(NarrateResponse.serializer(), raw)
                }.getOrElse {
                    NarrateResponse(status = "FALLBACK_DETERMINISTIC", reason = "RATE_LIMITED")
                }
            }
            if (!res.isSuccessful) {
                throw parseError(res.code, raw)
            }
            json.decodeFromString(NarrateResponse.serializer(), raw)
        }
    }

    private suspend fun <T> postJson(
        path: String,
        bearerToken: String?,
        body: String,
        decode: (String) -> T,
    ): T = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url("$normalizedBase$path")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (bearerToken != null) {
            builder.header("Authorization", "Bearer $bearerToken")
        }
        executeString(builder.build(), decode)
    }

    private fun <T> executeString(req: Request, decode: (String) -> T): T {
        httpClient.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw parseError(res.code, raw)
            }
            return decode(raw)
        }
    }

    private fun parseError(code: Int, rawBody: String?): RelayApiException {
        val parsed = rawBody?.let {
            runCatching { json.decodeFromString<RelayErrorBody>(it) }.getOrNull()
        }
        val errCode = parsed?.error ?: parsed?.reason ?: "HTTP_$code"
        val upstreamStatus = parsed?.status
        val detail = parsed?.detail?.trim()?.takeIf { it.isNotEmpty() }
        val suffix = buildString {
            if (upstreamStatus != null) append(" [upstream $upstreamStatus]")
            if (detail != null) append(": ${detail.take(120)}")
        }
        return RelayApiException(
            httpStatus = code,
            errorCode = errCode,
            message = "Relay API error $code ($errCode)$suffix",
            upstreamStatus = upstreamStatus,
            detail = detail,
        )
    }

    companion object {
        const val LIVE_RELAY_BASE_URL = "https://worker.wellywind.workers.dev"
        // Symbolic fallback kept for tests/documentation references (docs/04_sync_security_legal.md)
        const val DEFAULT_SYMBOLIC_BASE_URL = "https://VERIFY_STRIDESYNC_RELAY_ORIGIN"
        const val MAX_ACK_IDS = 100
        const val MAX_NARRATOR_TIMEOUT_MS = 4000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
