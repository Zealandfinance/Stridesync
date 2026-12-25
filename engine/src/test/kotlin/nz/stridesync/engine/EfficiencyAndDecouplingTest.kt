package nz.stridesync.engine

import nz.stridesync.engine.metrics.DecouplingBand
import nz.stridesync.engine.metrics.EfficiencyAndDecouplingCalculator
import nz.stridesync.engine.metrics.MafTrendObservation
import nz.stridesync.engine.metrics.SteadySample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EfficiencyAndDecouplingTest {

    private val tol = 0.02

    @Test
    fun `F06 EF, decoupling bands, 1500s steady gate, warmup discard, and 22C heat boundary`() {
        val tooShort = EfficiencyAndDecouplingCalculator.evaluateFromHalfSummaries(
            durationActiveS = 1499,
            h1SpeedMPerMin = 200.0,
            h1AvgHrBpm = 140.0,
            h2SpeedMPerMin = 190.0,
            h2AvgHrBpm = 143.5,
        )
        assertFalse(tooShort.isSteadyState)
        assertNull(tooShort.decouplingPct)

        val moderate = EfficiencyAndDecouplingCalculator.evaluateFromHalfSummaries(
            durationActiveS = 2400,
            h1SpeedMPerMin = 200.0,
            h1AvgHrBpm = 140.0,
            h2SpeedMPerMin = 190.0,
            h2AvgHrBpm = 143.5,
            avgTempC = 18.0,
        )
        assertTrue(moderate.isSteadyState)
        assertEquals(7.32, assertNotNull(moderate.decouplingPct), tol)
        assertEquals(DecouplingBand.MODERATE_DRIFT, moderate.band)
        assertFalse(moderate.heatConfounder)
        assertTrue(moderate.tempAvailable)

        val strong = EfficiencyAndDecouplingCalculator.evaluateFromHalves(
            durationActiveS = 2400,
            efFirstHalf = 1.500,
            efSecondHalf = 1.425,
        )
        assertEquals(5.00, assertNotNull(strong.decouplingPct), tol)
        assertEquals(DecouplingBand.STRONG_DURABILITY, strong.band)

        val high = EfficiencyAndDecouplingCalculator.evaluateFromHalves(
            durationActiveS = 2400,
            efFirstHalf = 1.500,
            efSecondHalf = 1.365,
        )
        assertEquals(9.00, assertNotNull(high.decouplingPct), tol)
        assertEquals(DecouplingBand.HIGH_DRIFT, high.band)

        // Heat boundary
        val cool = EfficiencyAndDecouplingCalculator.evaluateHeatConfounder(21.9)
        assertEquals(false to true, cool)
        val hot = EfficiencyAndDecouplingCalculator.evaluateHeatConfounder(22.0)
        assertEquals(true to true, hot)
        val missingTemp = EfficiencyAndDecouplingCalculator.evaluateHeatConfounder(null)
        assertEquals(false to false, missingTemp)

        // Stream warmup discard (first 600 s discarded)
        val stream = buildList {
            // 600 s warmup at lower EF (discarded)
            add(SteadySample(durationSeconds = 600.0, hrBpm = 125.0, speedMps = 2.6))
            // 900 s H1 at 200 m/min (3.3333 m/s), 140 bpm
            add(SteadySample(durationSeconds = 900.0, hrBpm = 140.0, speedMps = 200.0 / 60.0))
            // 900 s H2 at 190 m/min (3.1667 m/s), 143.5 bpm
            add(SteadySample(durationSeconds = 900.0, hrBpm = 143.5, speedMps = 190.0 / 60.0))
        }
        val streamResult = EfficiencyAndDecouplingCalculator.evaluateFromStream(
            samples = stream,
            durationActiveS = 2400,
            avgTempC = 22.0,
        )
        assertTrue(streamResult.isSteadyState)
        assertEquals(7.32, assertNotNull(streamResult.decouplingPct), tol)
        assertTrue(streamResult.heatConfounder)

        // MAF Z2 trend regression (getting faster by ~10 s/km over 30 days)
        val trend = EfficiencyAndDecouplingCalculator.computeMafTrend(
            observations = listOf(
                MafTrendObservation(dayOffset = -30, avgHrBpm = 142.0, paceSecondsPerKm = 340.0),
                MafTrendObservation(dayOffset = -15, avgHrBpm = 143.0, paceSecondsPerKm = 335.0),
                MafTrendObservation(dayOffset = 0, avgHrBpm = 141.0, paceSecondsPerKm = 330.0),
                // Out of +-3 bpm window -> ignored
                MafTrendObservation(dayOffset = 0, avgHrBpm = 160.0, paceSecondsPerKm = 260.0),
            ),
            referenceHrBpm = 142,
            referenceDayOffset = 0,
        )
        assertEquals(3, trend.qualifyingRunCount)
        assertEquals(-10.0, assertNotNull(trend.deltaSecPerKm30d), 0.1)
    }
}
