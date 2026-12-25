package nz.stridesync.engine.load

import nz.stridesync.engine.hr.HrZone
import kotlin.math.pow

/**
 * Computes mechanical impact (ChassisLoad) decoupled from heart rate.
 * Baseline calibration: 60 min flat easy road run = 50.0 (scale = 0.8333).
 */
object ChassisLoadCalculator {

    const val CHASSIS_SCALE = 0.8333
    const val INTENSITY_EXPONENT = 1.3
    const val MIN_INTENSITY_FACTOR = 0.75
    const val MAX_INTENSITY_FACTOR = 1.85
    const val MIN_GRADE_FACTOR = 1.0
    const val MAX_GRADE_FACTOR = 1.45
    const val LOSS_GRADE_WEIGHT = 0.00035
    const val GAIN_GRADE_WEIGHT = 0.00015

    fun calculate(
        durationMinutes: Double,
        wChassis: Double,
        fSurface: Double,
        gapSpeedMps: Double,
        easySpeedMps: Double,
        elevationGainM: Double = 0.0,
        elevationLossM: Double = 0.0,
    ): Double {
        if (durationMinutes <= 0.0 || wChassis <= 0.0) return 0.0
        val speedRatio = if (easySpeedMps > 0.0) gapSpeedMps / easySpeedMps else 1.0
        val fIntensity = intensityFactor(speedRatio)
        val fGrade = gradeFactor(elevationGainM = elevationGainM, elevationLossM = elevationLossM)
        return CHASSIS_SCALE * durationMinutes * wChassis * fSurface * fIntensity * fGrade
    }

    fun calculateFromSegments(
        segments: List<PaceSegment>,
        wChassis: Double,
        fSurface: Double,
        easySpeedMps: Double,
    ): Double {
        if (segments.isEmpty() || wChassis <= 0.0) return 0.0
        val totalMinutes = segments.sumOf { it.durationSeconds } / 60.0
        if (totalMinutes <= 0.0) return 0.0

        val weightedIntensity = segments.sumOf { segment ->
            val ratio = if (easySpeedMps > 0.0) segment.gapSpeedMps / easySpeedMps else 1.0
            segment.durationSeconds * intensityFactor(ratio)
        } / segments.sumOf { it.durationSeconds }

        val totalGain = segments.sumOf { it.elevationGainM.coerceAtLeast(0.0) }
        val totalLoss = segments.sumOf { it.elevationLossM.coerceAtLeast(0.0) }
        val fGrade = gradeFactor(elevationGainM = totalGain, elevationLossM = totalLoss)

        return CHASSIS_SCALE * totalMinutes * wChassis * fSurface * weightedIntensity * fGrade
    }

    fun calculateWithoutPaceStream(
        durationMinutes: Double,
        wChassis: Double,
        fSurface: Double,
        dominantHrZone: HrZone,
        elevationGainM: Double = 0.0,
        elevationLossM: Double = 0.0,
    ): Double {
        if (durationMinutes <= 0.0 || wChassis <= 0.0) return 0.0
        val fIntensity = zoneIntensityFallback(dominantHrZone)
        val fGrade = gradeFactor(elevationGainM = elevationGainM, elevationLossM = elevationLossM)
        return CHASSIS_SCALE * durationMinutes * wChassis * fSurface * fIntensity * fGrade
    }

    fun intensityFactor(speedRatio: Double): Double {
        if (speedRatio <= 0.0) return MIN_INTENSITY_FACTOR
        return speedRatio.pow(INTENSITY_EXPONENT).coerceIn(MIN_INTENSITY_FACTOR, MAX_INTENSITY_FACTOR)
    }

    fun gradeFactor(elevationGainM: Double, elevationLossM: Double): Double {
        val raw = 1.0 + LOSS_GRADE_WEIGHT * elevationLossM.coerceAtLeast(0.0) +
            GAIN_GRADE_WEIGHT * elevationGainM.coerceAtLeast(0.0)
        return raw.coerceIn(MIN_GRADE_FACTOR, MAX_GRADE_FACTOR)
    }

    fun zoneIntensityFallback(zone: HrZone): Double = when (zone) {
        HrZone.Z1 -> 0.85
        HrZone.Z2 -> 1.00
        HrZone.Z3 -> 1.15
        HrZone.Z4 -> 1.35
        HrZone.Z5 -> 1.55
    }
}
