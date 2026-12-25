package nz.stridesync.engine

import nz.stridesync.engine.load.TrimpSexCoefficient
import nz.stridesync.engine.metrics.LoadFocusCalculator
import nz.stridesync.engine.metrics.LoadFocusSample
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoadFocusBurstOverrideTest {

    @Test
    fun `F05 LoadFocus enforces sum invariant and 10s HR-lag burst override`() {
        val thresholdSpeed = 4.1667 // 120% trigger = 5.00004 m/s
        val samples = buildList {
            // Steady warm-up in Low Aerobic
            repeat(60) {
                add(LoadFocusSample(durationSeconds = 1.0, hrBpm = 140.0, speedMps = 3.2))
            }
            // 9 s burst at 5.05 m/s with lagged HR = 142 -> must stay in low_aer_load
            repeat(9) {
                add(LoadFocusSample(durationSeconds = 1.0, hrBpm = 142.0, speedMps = 5.05))
            }
            // Recovery gap
            repeat(30) {
                add(LoadFocusSample(durationSeconds = 1.0, hrBpm = 138.0, speedMps = 3.0))
            }
            // 15 s burst at 5.05 m/s with lagged HR = 142 -> must override into anaer_load
            repeat(15) {
                add(LoadFocusSample(durationSeconds = 1.0, hrBpm = 142.0, speedMps = 5.05))
            }
            // High Aerobic steady finish (HR = 158, 90%..100% of 170)
            repeat(30) {
                add(LoadFocusSample(durationSeconds = 1.0, hrBpm = 158.0, speedMps = 4.1))
            }
        }

        val breakdown = LoadFocusCalculator.calculate(
            samples = samples,
            restingHrBpm = 50,
            lthrBpm = 170,
            maxHrBpm = 190,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
            thresholdSpeedMps = thresholdSpeed,
        )

        assertEquals(15.0, breakdown.burstOverrideSeconds, 1e-6)
        assertTrue(breakdown.anaerLoad > 0.0)
        assertTrue(breakdown.lowAerLoad > 0.0)
        assertTrue(breakdown.highAerLoad > 0.0)

        val sum = breakdown.lowAerLoad + breakdown.highAerLoad + breakdown.anaerLoad
        assertTrue(abs(sum - breakdown.engineLoadRaw) <= 1e-6)

        // Verify 9 s burst alone produces zero override and stays in low_aer_load
        val shortBurstOnly = LoadFocusCalculator.calculate(
            samples = List(9) { LoadFocusSample(1.0, 142.0, 5.05) },
            restingHrBpm = 50,
            lthrBpm = 170,
            maxHrBpm = 190,
            sex = TrimpSexCoefficient.MALE,
            thresholdSpeedMps = thresholdSpeed,
        )
        assertEquals(0.0, shortBurstOnly.burstOverrideSeconds, 1e-6)
        assertEquals(0.0, shortBurstOnly.anaerLoad, 1e-6)
        assertEquals(shortBurstOnly.engineLoadRaw, shortBurstOnly.lowAerLoad, 1e-6)
    }
}
