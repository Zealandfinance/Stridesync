package nz.stridesync.engine

import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.engine.metrics.BiomechanicsFatigueDetector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BiomechanicsMaskTest {

    @Test
    fun `F07 Q4 vs Q2 multi-signal gate, BASIC_WRIST fallback, and -3_0 percent downhill mask`() {
        val fullDynamics = BiomechanicsFatigueDetector.evaluateFromDeltas(
            durationSeconds = 2400,
            q4AvgGradePct = -0.8,
            hrDriftBpm = 4.2,
            cadenceDropPct = 4.0,
            gctLengtheningPct = 6.0,
            voClimbPct = 3.0,
        )
        assertTrue(fullDynamics.formCollapseFlag)
        assertEquals(BiomechanicalConfidence.FULL_DYNAMICS, fullDynamics.confidence)
        assertEquals(3, fullDynamics.triggeredSignals.size)

        val basicWrist = BiomechanicsFatigueDetector.evaluateFromDeltas(
            durationSeconds = 2400,
            q4AvgGradePct = 0.0,
            hrDriftBpm = 4.5,
            cadenceDropPct = 3.6,
            gctLengtheningPct = null,
            voClimbPct = null,
        )
        assertTrue(basicWrist.formCollapseFlag)
        assertEquals(BiomechanicalConfidence.BASIC_WRIST, basicWrist.confidence)

        val singleSignal = BiomechanicsFatigueDetector.evaluateFromDeltas(
            durationSeconds = 2400,
            q4AvgGradePct = 0.0,
            hrDriftBpm = 1.0,
            cadenceDropPct = 4.0,
        )
        assertFalse(singleSignal.formCollapseFlag)

        // Downhill mask: -3.1% masked, -3.0% evaluated normally
        val downhillMasked = BiomechanicsFatigueDetector.evaluateFromDeltas(
            durationSeconds = 2400,
            q4AvgGradePct = -3.1,
            hrDriftBpm = 6.0,
            cadenceDropPct = 5.0,
        )
        assertFalse(downhillMasked.formCollapseFlag)
        assertEquals(BiomechanicalMaskReason.DOWNHILL_Q4, downhillMasked.maskReason)

        val exactBoundary = BiomechanicsFatigueDetector.evaluateFromDeltas(
            durationSeconds = 2400,
            q4AvgGradePct = -3.0,
            hrDriftBpm = 6.0,
            cadenceDropPct = 5.0,
        )
        assertTrue(exactBoundary.formCollapseFlag)
        assertEquals(BiomechanicalMaskReason.NONE, exactBoundary.maskReason)
    }
}
