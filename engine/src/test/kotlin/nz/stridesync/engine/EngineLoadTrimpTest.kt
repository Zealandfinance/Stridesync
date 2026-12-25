package nz.stridesync.engine

import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.EngineLoadSource
import nz.stridesync.engine.load.HrSample
import nz.stridesync.engine.load.TrimpSexCoefficient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineLoadTrimpTest {

    private val rhr = 50
    private val lthr = 170
    private val maxHr = 190
    private val tol = 0.05

    @Test
    fun `F02 Banister hrTSS normalises 60m at LTHR to 100 and matches all sex and clamp fixtures`() {
        val atLthrMale = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 170.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
        )
        assertEquals(100.00, atLthrMale.engineLoadRaw, tol)
        assertEquals(EngineLoadSource.HR_STREAM, atLthrMale.source)

        val atLthrFemale = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 170.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.FEMALE,
            wEngine = 1.00,
        )
        assertEquals(100.00, atLthrFemale.engineLoadRaw, tol)

        val easyZ2Male = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 140.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
        )
        assertEquals(49.70, easyZ2Male.engineLoadRaw, tol)

        val easyZ2Female = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 140.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.FEMALE,
            wEngine = 1.00,
        )
        assertEquals(52.44, easyZ2Female.engineLoadRaw, tol)

        val hard30mMale = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(1800.0, 182.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
        )
        assertEquals(64.84, hard30mMale.engineLoadRaw, tol)

        val cycling60mZ2 = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 140.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 0.90,
        )
        assertEquals(44.73, cycling60mZ2.engineLoadRaw, tol)

        val hrClampHigh = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(600.0, 205.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
        )
        assertEquals(29.57, hrClampHigh.engineLoadRaw, tol)

        val hrFloorZero = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(1200.0, 45.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.MALE,
            wEngine = 1.00,
        )
        assertEquals(0.00, hrFloorZero.engineLoadRaw, tol)

        // Neutral coefficient + readiness factor bounds [0.90, 1.15]
        val atLthrNeutral = EngineLoadCalculator.calculateFromStream(
            samples = listOf(HrSample(3600.0, 170.0)),
            restingHrBpm = rhr,
            lthrBpm = lthr,
            maxHrBpm = maxHr,
            sex = TrimpSexCoefficient.NEUTRAL,
            wEngine = 1.00,
        )
        assertEquals(100.00, atLthrNeutral.engineLoadRaw, tol)

        val lowCaution = EngineLoadCalculator.computeReadinessCautionFactor(hrvRatioTo7dBaseline = 0.50, sleepScore = 35)
        val highReadiness = EngineLoadCalculator.computeReadinessCautionFactor(hrvRatioTo7dBaseline = 1.25, sleepScore = 95)
        assertTrue(lowCaution in 0.90..1.15)
        assertTrue(highReadiness in 0.90..1.15)
        assertEquals(1.15, lowCaution, 1e-6)
        assertEquals(0.91, highReadiness, 0.02)
    }
}
