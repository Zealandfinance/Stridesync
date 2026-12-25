package nz.stridesync.engine

import nz.stridesync.engine.load.ReadinessBand
import nz.stridesync.engine.load.WellnessReadinessCalculator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WellnessReadinessTest {

    @Test
    fun `manual illness overrides all signals to REST`() {
        val result = WellnessReadinessCalculator.evaluate(
            sleepScore = 92,
            hrvNightlyMs = 80.0,
            hrv7dAvgMs = 75.0,
            illnessOrInjuryManual = true,
        )
        assertEquals(ReadinessBand.REST, result.band)
        assertTrue(result.compositeScore < 40)
    }

    @Test
    fun `low sleep and suppressed HRV produce REST or CAUTION`() {
        val restResult = WellnessReadinessCalculator.evaluate(
            sleepScore = 35,
            hrvNightlyMs = 38.0,
            hrv7dAvgMs = 68.0,
            stressAvg = 75,
        )
        assertEquals(ReadinessBand.REST, restResult.band)

        val cautionResult = WellnessReadinessCalculator.evaluate(
            sleepScore = 58,
            hrvNightlyMs = 58.0,
            hrv7dAvgMs = 68.0,
            bodyBatteryHigh = 60,
        )
        assertEquals(ReadinessBand.CAUTION, cautionResult.band)
    }

    @Test
    fun `strong sleep and balanced HRV yield READY`() {
        val result = WellnessReadinessCalculator.evaluate(
            sleepScore = 88,
            hrvNightlyMs = 74.0,
            hrv7dAvgMs = 70.0,
            bodyBatteryHigh = 90,
            stressAvg = 18,
        )
        assertEquals(ReadinessBand.READY, result.band)
        assertTrue(result.compositeScore >= 75)
    }
}
