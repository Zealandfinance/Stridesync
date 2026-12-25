package nz.stridesync.engine

import nz.stridesync.engine.hr.HrAnchorSource
import nz.stridesync.engine.hr.HrZone
import nz.stridesync.engine.hr.HrZoneResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HrZoneAndGuardrailTest {

    @Test
    fun `F01 resolves Friel LTHR zones, MaxHR fallback, and +5 bpm spike guardrail`() {
        val c1 = HrZoneResolver.resolve(lthrBpm = 170, maxHrBpm = 190, incomingFitMaxHrBpm = 190)
        assertEquals(190, c1.activeMaxHrBpm)
        assertNull(c1.pendingMaxHrBpm)
        assertEquals(HrAnchorSource.LTHR_FRIEL, c1.anchorSource)
        assertEquals(HrZone.Z1, HrZoneResolver.classifyHrZone(144.0, c1))
        assertEquals(HrZone.Z2, HrZoneResolver.classifyHrZone(145.0, c1))
        assertEquals(HrZone.Z3, HrZoneResolver.classifyHrZone(153.0, c1))
        assertEquals(HrZone.Z4, HrZoneResolver.classifyHrZone(169.0, c1))
        assertEquals(HrZone.Z5, HrZoneResolver.classifyHrZone(170.0, c1))

        val c2 = HrZoneResolver.resolve(lthrBpm = 0, maxHrBpm = 190, incomingFitMaxHrBpm = null)
        assertEquals(190, c2.activeMaxHrBpm)
        assertNull(c2.pendingMaxHrBpm)
        assertEquals(HrAnchorSource.MAX_HR_PCT, c2.anchorSource)
        assertEquals(HrZone.Z2, HrZoneResolver.classifyHrZone(124.0, c2))

        // +5 bpm boundary allowed
        val c3 = HrZoneResolver.resolve(lthrBpm = 162, maxHrBpm = 178, incomingFitMaxHrBpm = 183)
        assertEquals(183, c3.activeMaxHrBpm)
        assertNull(c3.pendingMaxHrBpm)
        assertEquals(HrAnchorSource.LTHR_FRIEL, c3.anchorSource)

        // +8 bpm spike blocked and staged to pending
        val c4 = HrZoneResolver.resolve(lthrBpm = 162, maxHrBpm = 178, incomingFitMaxHrBpm = 186)
        assertEquals(178, c4.activeMaxHrBpm)
        assertEquals(186, c4.pendingMaxHrBpm)
        assertEquals(HrAnchorSource.LTHR_FRIEL, c4.anchorSource)

        // Missing both LTHR and MaxHR prompts manual input
        val c5 = HrZoneResolver.resolve(lthrBpm = null, maxHrBpm = null, incomingFitMaxHrBpm = 0)
        assertNull(c5.activeMaxHrBpm)
        assertNull(c5.pendingMaxHrBpm)
        assertEquals(HrAnchorSource.PROMPT_MANUAL, c5.anchorSource)
        assertTrue(c5.zones.isEmpty())

        // HRR Karvonen fallback when LTHR invalid but resting HR present
        val hrr = HrZoneResolver.resolve(lthrBpm = 0, maxHrBpm = 190, restingHrBpm = 50)
        assertEquals(HrAnchorSource.HRR_KARVONEN, hrr.anchorSource)
    }
}
