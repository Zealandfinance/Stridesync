package nz.stridesync.engine.load

import kotlin.math.roundToInt

enum class ReadinessBand {
    READY,
    CAUTION,
    REST,
}

data class WellnessReadinessAssessment(
    val compositeScore: Int,
    val band: ReadinessBand,
)

/**
 * Deterministic daily readiness composite (0..100) and band (READY | CAUTION | REST)
 * derived from Garmin Health metrics and manual illness/injury flags.
 */
object WellnessReadinessCalculator {

    fun evaluate(
        sleepScore: Int? = null,
        hrvNightlyMs: Double? = null,
        hrv7dAvgMs: Double? = null,
        restingHr: Int? = null,
        restingHr28dMedian: Double? = null,
        bodyBatteryHigh: Int? = null,
        stressAvg: Int? = null,
        garminReadiness: Int? = null,
        illnessOrInjuryManual: Boolean = false,
    ): WellnessReadinessAssessment {
        if (illnessOrInjuryManual) {
            return WellnessReadinessAssessment(compositeScore = 15, band = ReadinessBand.REST)
        }

        var weightedSum = 0.0
        var totalWeight = 0.0

        garminReadiness?.let {
            val clamped = it.coerceIn(0, 100).toDouble()
            weightedSum += clamped * 0.45
            totalWeight += 0.45
        }

        sleepScore?.let {
            val clamped = it.coerceIn(0, 100).toDouble()
            weightedSum += clamped * 0.30
            totalWeight += 0.30
        }

        if (hrvNightlyMs != null && hrv7dAvgMs != null && hrv7dAvgMs > 0.0) {
            val ratio = hrvNightlyMs / hrv7dAvgMs
            val hrvScore = (75.0 + (ratio - 1.0) * 140.0).coerceIn(15.0, 100.0)
            weightedSum += hrvScore * 0.30
            totalWeight += 0.30
        }

        bodyBatteryHigh?.let {
            val clamped = it.coerceIn(0, 100).toDouble()
            weightedSum += clamped * 0.15
            totalWeight += 0.15
        }

        stressAvg?.let {
            val stressScore = 100.0 - it.coerceIn(0, 100)
            weightedSum += stressScore * 0.10
            totalWeight += 0.10
        }

        if (restingHr != null && restingHr28dMedian != null && restingHr28dMedian > 0.0) {
            val deltaBpm = restingHr - restingHr28dMedian
            val rhrScore = (82.0 - deltaBpm * 6.0).coerceIn(10.0, 100.0)
            weightedSum += rhrScore * 0.15
            totalWeight += 0.15
        }

        val composite = if (totalWeight > 0.0) {
            (weightedSum / totalWeight).roundToInt().coerceIn(0, 100)
        } else {
            75
        }

        val band = when {
            composite < 40 -> ReadinessBand.REST
            composite < 65 -> ReadinessBand.CAUTION
            else -> ReadinessBand.READY
        }

        return WellnessReadinessAssessment(
            compositeScore = composite,
            band = band,
        )
    }
}
