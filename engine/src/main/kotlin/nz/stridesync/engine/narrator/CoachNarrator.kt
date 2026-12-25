package nz.stridesync.engine.narrator

import kotlin.math.abs

/**
 * Strictly anonymised numeric snapshot passed to an optional CoachNarrator.
 * Zero PII, zero GPS coordinates, zero athlete names or workout titles.
 */
data class AnonymisedCoachSnapshot(
    val engineTsbEntering: Double,
    val chassisTsbEntering: Double,
    val chassisCtl7dDelta: Double,
    val daysToNextEvent: Int? = null,
    val engineCtl: Double? = null,
    val chassisCtl: Double? = null,
) {
    fun numericValues(): List<Double> = buildList {
        add(engineTsbEntering)
        add(chassisTsbEntering)
        add(chassisCtl7dDelta)
        daysToNextEvent?.let { add(it.toDouble()) }
        engineCtl?.let { add(it) }
        chassisCtl?.let { add(it) }
    }
}

enum class NarratorVerdict {
    ACCEPT,
    FALLBACK_DETERMINISTIC,
}

enum class NarratorRejectionReason {
    NONE,
    DISABLED_BY_DEFAULT,
    TIMEOUT,
    EMPTY_OUTPUT,
    UNVERIFIED_NUMBER,
    SIGN_FLIP,
}

data class NarratorVerificationResult(
    val verdict: NarratorVerdict,
    val reason: NarratorRejectionReason,
    val finalText: String,
    val isAiWorded: Boolean,
)

/**
 * Optional narrative layer (OFF by default, timeout <= 4 s, numeric faithfulness gated).
 */
interface CoachNarrator {
    val isEnabled: Boolean get() = false
    val timeoutMillis: Long get() = MAX_TIMEOUT_MILLIS

    suspend fun generateSummary(
        snapshot: AnonymisedCoachSnapshot,
        deterministicFallbackText: String,
    ): NarratorVerificationResult

    companion object {
        const val MAX_TIMEOUT_MILLIS: Long = 4000L
    }
}

/**
 * Deterministic verifier rejecting any LLM output containing numbers absent from the
 * anonymised snapshot (beyond +-0.1 decimal tolerance or integer rounding +-0.5) or sign flips.
 */
object CoachNarratorVerifier {

    const val DECIMAL_TOLERANCE = 0.1
    const val INTEGER_ROUNDING_TOLERANCE = 0.5
    private val NUMBER_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9_.])([+-]?\d+(?:\.\d+)?)(?![A-Za-z0-9_.])""")

    fun verify(
        candidateText: String?,
        snapshot: AnonymisedCoachSnapshot,
        deterministicFallbackText: String,
        enabled: Boolean = true,
        timedOut: Boolean = false,
    ): NarratorVerificationResult {
        if (!enabled) {
            return fallback(NarratorRejectionReason.DISABLED_BY_DEFAULT, deterministicFallbackText)
        }
        if (timedOut) {
            return fallback(NarratorRejectionReason.TIMEOUT, deterministicFallbackText)
        }
        val trimmed = candidateText?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return fallback(NarratorRejectionReason.EMPTY_OUTPUT, deterministicFallbackText)
        }

        val allowedValues = snapshot.numericValues()
        val matches = NUMBER_TOKEN_REGEX.findAll(trimmed).toList()

        for (match in matches) {
            val rawToken = match.groupValues[1]
            // Skip hyphenated qualifiers such as "7-day" where '-' trails the number rather than leading it,
            // and check explicitly whether a '-' sign was parsed on the token.
            val parsed = rawToken.toDoubleOrNull()
                ?: return fallback(NarratorRejectionReason.UNVERIFIED_NUMBER, deterministicFallbackText)
            val isDecimal = '.' in rawToken
            val tolerance = if (isDecimal) DECIMAL_TOLERANCE else INTEGER_ROUNDING_TOLERANCE

            val exactOrRoundedMatch = allowedValues.any { allowed ->
                sameSignOrZero(parsed, allowed) && abs(parsed - allowed) <= tolerance + 1e-9
            }
            if (exactOrRoundedMatch) continue

            val signFlippedMatch = allowedValues.any { allowed ->
                parsed != 0.0 && allowed != 0.0 &&
                    ((parsed > 0.0 && allowed < 0.0) || (parsed < 0.0 && allowed > 0.0)) &&
                    abs(abs(parsed) - abs(allowed)) <= tolerance + 1e-9
            }
            val reason = if (signFlippedMatch) {
                NarratorRejectionReason.SIGN_FLIP
            } else {
                NarratorRejectionReason.UNVERIFIED_NUMBER
            }
            return fallback(reason, deterministicFallbackText)
        }

        return NarratorVerificationResult(
            verdict = NarratorVerdict.ACCEPT,
            reason = NarratorRejectionReason.NONE,
            finalText = trimmed,
            isAiWorded = true,
        )
    }

    private fun sameSignOrZero(candidate: Double, expected: Double): Boolean {
        if (candidate == 0.0 && expected == 0.0) return true
        return (candidate >= 0.0 && expected >= 0.0) || (candidate <= 0.0 && expected <= 0.0)
    }

    private fun fallback(
        reason: NarratorRejectionReason,
        deterministicFallbackText: String,
    ): NarratorVerificationResult = NarratorVerificationResult(
        verdict = NarratorVerdict.FALLBACK_DETERMINISTIC,
        reason = reason,
        finalText = deterministicFallbackText,
        isAiWorded = false,
    )
}
