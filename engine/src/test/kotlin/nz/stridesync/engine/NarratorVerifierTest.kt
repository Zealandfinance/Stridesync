package nz.stridesync.engine

import nz.stridesync.engine.narrator.AnonymisedCoachSnapshot
import nz.stridesync.engine.narrator.CoachNarrator
import nz.stridesync.engine.narrator.CoachNarratorVerifier
import nz.stridesync.engine.narrator.NarratorRejectionReason
import nz.stridesync.engine.narrator.NarratorVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NarratorVerifierTest {

    @Test
    fun `F12 numeric faithfulness verifier accepts exact and rounded tokens and rejects hallucination and sign flips`() {
        val snapshot = AnonymisedCoachSnapshot(
            engineTsbEntering = 4.2,
            chassisTsbEntering = -22.5,
            chassisCtl7dDelta = 6.4,
            daysToNextEvent = 44,
        )
        val fallback = "Engine +4.2, Chassis -22.5. Swap to low-impact cross-train."

        val exact = CoachNarratorVerifier.verify(
            candidateText = "Engine +4.2, Chassis -22.5 after +6.4 jump; 44 days out.",
            snapshot = snapshot,
            deterministicFallbackText = fallback,
        )
        assertEquals(NarratorVerdict.ACCEPT, exact.verdict)
        assertTrue(exact.isAiWorded)

        val rounded = CoachNarratorVerifier.verify(
            candidateText = "Engine +4, Chassis -23; swap to easy bike.",
            snapshot = snapshot,
            deterministicFallbackText = fallback,
        )
        assertEquals(NarratorVerdict.ACCEPT, rounded.verdict)
        assertTrue(rounded.isAiWorded)

        val hallucinated = CoachNarratorVerifier.verify(
            candidateText = "Chassis dropped to -30.0 — take 3 rest days.",
            snapshot = snapshot,
            deterministicFallbackText = fallback,
        )
        assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, hallucinated.verdict)
        assertEquals(NarratorRejectionReason.UNVERIFIED_NUMBER, hallucinated.reason)
        assertFalse(hallucinated.isAiWorded)
        assertEquals(fallback, hallucinated.finalText)

        val signFlip = CoachNarratorVerifier.verify(
            candidateText = "Chassis sits at +22.5 today — push hard.",
            snapshot = snapshot,
            deterministicFallbackText = fallback,
        )
        assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, signFlip.verdict)
        assertEquals(NarratorRejectionReason.SIGN_FLIP, signFlip.reason)
        assertFalse(signFlip.isAiWorded)

        // OFF by default and <= 4s timeout policy
        val defaultNarrator = object : CoachNarrator {
            override suspend fun generateSummary(
                snapshot: AnonymisedCoachSnapshot,
                deterministicFallbackText: String,
            ) = CoachNarratorVerifier.verify(
                candidateText = "Engine +4.2",
                snapshot = snapshot,
                deterministicFallbackText = deterministicFallbackText,
                enabled = isEnabled,
            )
        }
        assertFalse(defaultNarrator.isEnabled)
        assertTrue(defaultNarrator.timeoutMillis <= 4000L)
    }
}
