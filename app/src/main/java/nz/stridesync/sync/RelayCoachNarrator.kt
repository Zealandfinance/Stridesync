package nz.stridesync.sync

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import nz.stridesync.engine.narrator.AnonymisedCoachSnapshot
import nz.stridesync.engine.narrator.CoachNarrator
import nz.stridesync.engine.narrator.CoachNarratorVerifier
import nz.stridesync.engine.narrator.NarratorRejectionReason
import nz.stridesync.engine.narrator.NarratorVerificationResult
import nz.stridesync.engine.narrator.NarratorVerdict
import java.io.IOException

data class RelayNarratorOutcome(
    val verification: NarratorVerificationResult,
    val rateLimited: Boolean = false,
    val serverReason: String? = null,
)

/**
 * Android CoachNarrator implementation backed by Cloudflare Worker /v1/narrate.
 * Strictly OFF by default, sends only anonymised numeric snapshots (zero PII/GPS/names),
 * enforces a <= 4 s timeout budget, and falls back deterministically on 429 limits,
 * timeouts, and unverified numbers or sign flips.
 */
class RelayCoachNarrator(
    private val apiClient: RelayApiClient,
    private val bearerTokenProvider: suspend () -> String?,
    override val isEnabled: Boolean = false,
    requestedTimeoutMillis: Long = CoachNarrator.MAX_TIMEOUT_MILLIS,
    private val userIdProvider: (suspend () -> String?)? = null,
) : CoachNarrator {

    override val timeoutMillis: Long =
        requestedTimeoutMillis.coerceIn(1L, CoachNarrator.MAX_TIMEOUT_MILLIS)

    override suspend fun generateSummary(
        snapshot: AnonymisedCoachSnapshot,
        deterministicFallbackText: String,
    ): NarratorVerificationResult = generateFlashcardSummary(
        snapshot = snapshot,
        deterministicFallbackText = deterministicFallbackText,
    ).verification

    suspend fun generateFlashcardSummary(
        snapshot: AnonymisedCoachSnapshot,
        deterministicFallbackText: String,
        flashcardId: String = "flashcard-today",
        category: String = "MISMATCH",
        personaTrack: String = "TRACK_B",
        methodId: String = "PYRAMIDAL",
        severity: String = "CAUTION",
        confidence: String = "HIGH",
        heatConfounder: Boolean = false,
        recommendedActionCode: String = "SWAP_LOW_IMPACT",
        enabledOverride: Boolean? = null,
    ): RelayNarratorOutcome {
        val activeEnabled = enabledOverride ?: isEnabled
        if (!activeEnabled) {
            return RelayNarratorOutcome(
                verification = CoachNarratorVerifier.verify(
                    candidateText = null,
                    snapshot = snapshot,
                    deterministicFallbackText = deterministicFallbackText,
                    enabled = false,
                ),
                serverReason = "DISABLED_BY_DEFAULT",
            )
        }

        val bearerToken = bearerTokenProvider()?.takeIf { it.isNotBlank() }
            ?: return RelayNarratorOutcome(
                verification = NarratorVerificationResult(
                    verdict = NarratorVerdict.FALLBACK_DETERMINISTIC,
                    reason = NarratorRejectionReason.EMPTY_OUTPUT,
                    finalText = deterministicFallbackText,
                    isAiWorded = false,
                ),
                serverReason = "MISSING_BEARER_TOKEN",
            )

        val requestPayload = buildAnonymisedPayload(
            snapshot = snapshot,
            flashcardId = flashcardId,
            category = category,
            personaTrack = personaTrack,
            methodId = methodId,
            severity = severity,
            confidence = confidence,
            heatConfounder = heatConfounder,
            recommendedActionCode = recommendedActionCode,
        )

        val userId = userIdProvider?.invoke()
        val response = try {
            withTimeout(timeoutMillis) {
                apiClient.narrate(
                    bearerToken = bearerToken,
                    payload = requestPayload,
                    timeoutMillis = timeoutMillis,
                    userId = userId,
                )
            }
        } catch (_: TimeoutCancellationException) {
            return RelayNarratorOutcome(
                verification = CoachNarratorVerifier.verify(
                    candidateText = null,
                    snapshot = snapshot,
                    deterministicFallbackText = deterministicFallbackText,
                    enabled = true,
                    timedOut = true,
                ),
                serverReason = "TIMEOUT",
            )
        } catch (ex: IOException) {
            val isTimeout = ex.message?.contains("timeout", ignoreCase = true) == true
            val is429 = (ex as? RelayApiException)?.httpStatus == 429
            return RelayNarratorOutcome(
                verification = CoachNarratorVerifier.verify(
                    candidateText = null,
                    snapshot = snapshot,
                    deterministicFallbackText = deterministicFallbackText,
                    enabled = true,
                    timedOut = isTimeout,
                ),
                rateLimited = is429,
                serverReason = if (is429) "RATE_LIMITED" else if (isTimeout) "TIMEOUT" else "NETWORK_ERROR",
            )
        }

        if (response.status != "ACCEPT") {
            val reason = response.reason ?: "FALLBACK_DETERMINISTIC"
            return RelayNarratorOutcome(
                verification = NarratorVerificationResult(
                    verdict = NarratorVerdict.FALLBACK_DETERMINISTIC,
                    reason = when (reason) {
                        "SIGN_FLIP" -> NarratorRejectionReason.SIGN_FLIP
                        "TIMEOUT", "TIMEOUT_OR_FETCH_ERROR" -> NarratorRejectionReason.TIMEOUT
                        else -> NarratorRejectionReason.UNVERIFIED_NUMBER
                    },
                    finalText = deterministicFallbackText,
                    isAiWorded = false,
                ),
                rateLimited = reason == "RATE_LIMITED",
                serverReason = reason,
            )
        }

        val combinedCandidate = listOfNotNull(
            response.headline?.trim()?.takeIf { it.isNotEmpty() },
            response.body?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" ")

        val verified = CoachNarratorVerifier.verify(
            candidateText = combinedCandidate,
            snapshot = snapshot,
            deterministicFallbackText = deterministicFallbackText,
            enabled = true,
        )
        return RelayNarratorOutcome(
            verification = verified,
            serverReason = if (verified.isAiWorded) "ACCEPT" else verified.reason.name,
        )
    }

    internal fun buildAnonymisedPayload(
        snapshot: AnonymisedCoachSnapshot,
        flashcardId: String,
        category: String,
        personaTrack: String,
        methodId: String,
        severity: String,
        confidence: String,
        heatConfounder: Boolean,
        recommendedActionCode: String,
    ): NarrateRequest {
        val metricsMap = buildMap<String, Double> {
            put("engine_tsb_entering", snapshot.engineTsbEntering)
            put("chassis_tsb_entering", snapshot.chassisTsbEntering)
            put("chassis_ctl_7d_delta", snapshot.chassisCtl7dDelta)
            snapshot.daysToNextEvent?.let { put("days_to_next_event", it.toDouble()) }
            snapshot.engineCtl?.let { put("engine_ctl", it) }
            snapshot.chassisCtl?.let { put("chassis_ctl", it) }
        }
        return NarrateRequest(
            flashcardId = flashcardId,
            category = category,
            personaTrack = personaTrack,
            methodId = methodId,
            severity = severity,
            confidence = confidence,
            heatConfounder = heatConfounder,
            metrics = metricsMap,
            recommendedActionCode = recommendedActionCode,
        )
    }
}
