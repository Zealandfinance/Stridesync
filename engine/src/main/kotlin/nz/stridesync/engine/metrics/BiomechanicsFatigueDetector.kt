package nz.stridesync.engine.metrics

enum class BiomechanicalConfidence {
    FULL_DYNAMICS,
    BASIC_WRIST,
    SENSOR_UNAVAILABLE,
}

enum class BiomechanicalMaskReason {
    NONE,
    DURATION_BELOW_30_MIN,
    DOWNHILL_Q4,
    SENSOR_UNAVAILABLE,
}

enum class BiomechanicalSignal {
    HR_DRIFT,
    CADENCE_DROP,
    GCT_LENGTHENING,
    VO_CLIMB,
}

data class QuarterMetrics(
    val avgHrBpm: Double?,
    val avgSpeedMps: Double?,
    val avgCadenceSpm: Double?,
    val avgGctMs: Double? = null,
    val avgVerticalOscillationMm: Double? = null,
    val avgGradePct: Double = 0.0,
)

data class BiomechanicalFatigueResult(
    val formCollapseFlag: Boolean,
    val confidence: BiomechanicalConfidence,
    val maskReason: BiomechanicalMaskReason,
    val triggeredSignals: Set<BiomechanicalSignal>,
)

/**
 * Evaluates Q4 vs Q2 biomechanical fatigue signals on runs >= 30 min.
 * Masks downhill Q4 (< -3.0%) and requires >= 2 concurrent degradation signals.
 */
object BiomechanicsFatigueDetector {

    const val MIN_DURATION_SECONDS = 1800
    const val DOWNHILL_MASK_THRESHOLD_PCT = -3.0
    const val HR_DRIFT_MIN_BPM = 4.0
    const val HR_DRIFT_MIN_PCT = 3.0
    const val CADENCE_DROP_MIN_PCT = 3.5
    const val GCT_LENGTHENING_MIN_PCT = 5.0
    const val VO_CLIMB_MIN_PCT = 6.0
    const val MIN_CONCURRENT_SIGNALS = 2

    fun evaluateFromQuarters(
        durationSeconds: Int,
        q2: QuarterMetrics,
        q4: QuarterMetrics,
    ): BiomechanicalFatigueResult {
        if (durationSeconds < MIN_DURATION_SECONDS) {
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = BiomechanicalConfidence.SENSOR_UNAVAILABLE,
                maskReason = BiomechanicalMaskReason.DURATION_BELOW_30_MIN,
                triggeredSignals = emptySet(),
            )
        }
        if (q4.avgGradePct < DOWNHILL_MASK_THRESHOLD_PCT) {
            val conf = resolveConfidence(q2, q4)
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = conf,
                maskReason = BiomechanicalMaskReason.DOWNHILL_Q4,
                triggeredSignals = emptySet(),
            )
        }

        val confidence = resolveConfidence(q2, q4)
        if (confidence == BiomechanicalConfidence.SENSOR_UNAVAILABLE) {
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = confidence,
                maskReason = BiomechanicalMaskReason.SENSOR_UNAVAILABLE,
                triggeredSignals = emptySet(),
            )
        }

        val hrDeltaBpm = if (q2.avgHrBpm != null && q4.avgHrBpm != null) q4.avgHrBpm - q2.avgHrBpm else 0.0
        val hrDeltaPct = if (q2.avgHrBpm != null && q2.avgHrBpm > 0.0 && q4.avgHrBpm != null) {
            ((q4.avgHrBpm - q2.avgHrBpm) / q2.avgHrBpm) * 100.0
        } else {
            0.0
        }
        val steadyOrSlowerPace = if (q2.avgSpeedMps != null && q4.avgSpeedMps != null && q2.avgSpeedMps > 0.0) {
            q4.avgSpeedMps <= q2.avgSpeedMps * 1.01
        } else {
            true
        }

        val cadenceDropPct = if (q2.avgCadenceSpm != null && q2.avgCadenceSpm > 0.0 && q4.avgCadenceSpm != null) {
            ((q2.avgCadenceSpm - q4.avgCadenceSpm) / q2.avgCadenceSpm) * 100.0
        } else {
            0.0
        }

        val gctDeltaPct = if (q2.avgGctMs != null && q2.avgGctMs > 0.0 && q4.avgGctMs != null) {
            ((q4.avgGctMs - q2.avgGctMs) / q2.avgGctMs) * 100.0
        } else {
            null
        }

        val voDeltaPct = if (q2.avgVerticalOscillationMm != null &&
            q2.avgVerticalOscillationMm > 0.0 &&
            q4.avgVerticalOscillationMm != null
        ) {
            ((q4.avgVerticalOscillationMm - q2.avgVerticalOscillationMm) / q2.avgVerticalOscillationMm) * 100.0
        } else {
            null
        }

        return evaluateFromDeltas(
            durationSeconds = durationSeconds,
            q4AvgGradePct = q4.avgGradePct,
            hrDriftBpm = if (steadyOrSlowerPace) hrDeltaBpm else 0.0,
            hrDriftPct = if (steadyOrSlowerPace) hrDeltaPct else 0.0,
            cadenceDropPct = cadenceDropPct,
            gctLengtheningPct = gctDeltaPct,
            voClimbPct = voDeltaPct,
            hasBasicSensors = true,
        )
    }

    fun evaluateFromDeltas(
        durationSeconds: Int = MIN_DURATION_SECONDS,
        q4AvgGradePct: Double = 0.0,
        hrDriftBpm: Double = 0.0,
        hrDriftPct: Double = 0.0,
        cadenceDropPct: Double = 0.0,
        gctLengtheningPct: Double? = null,
        voClimbPct: Double? = null,
        hasBasicSensors: Boolean = true,
    ): BiomechanicalFatigueResult {
        if (durationSeconds < MIN_DURATION_SECONDS) {
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = BiomechanicalConfidence.SENSOR_UNAVAILABLE,
                maskReason = BiomechanicalMaskReason.DURATION_BELOW_30_MIN,
                triggeredSignals = emptySet(),
            )
        }

        val confidence = when {
            !hasBasicSensors -> BiomechanicalConfidence.SENSOR_UNAVAILABLE
            gctLengtheningPct != null && voClimbPct != null -> BiomechanicalConfidence.FULL_DYNAMICS
            else -> BiomechanicalConfidence.BASIC_WRIST
        }

        if (q4AvgGradePct < DOWNHILL_MASK_THRESHOLD_PCT) {
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = confidence,
                maskReason = BiomechanicalMaskReason.DOWNHILL_Q4,
                triggeredSignals = emptySet(),
            )
        }

        if (confidence == BiomechanicalConfidence.SENSOR_UNAVAILABLE) {
            return BiomechanicalFatigueResult(
                formCollapseFlag = false,
                confidence = confidence,
                maskReason = BiomechanicalMaskReason.SENSOR_UNAVAILABLE,
                triggeredSignals = emptySet(),
            )
        }

        val triggered = buildSet {
            if (hrDriftBpm >= HR_DRIFT_MIN_BPM || hrDriftPct >= HR_DRIFT_MIN_PCT) {
                add(BiomechanicalSignal.HR_DRIFT)
            }
            if (cadenceDropPct >= CADENCE_DROP_MIN_PCT) {
                add(BiomechanicalSignal.CADENCE_DROP)
            }
            if (gctLengtheningPct != null && gctLengtheningPct >= GCT_LENGTHENING_MIN_PCT) {
                add(BiomechanicalSignal.GCT_LENGTHENING)
            }
            if (voClimbPct != null && voClimbPct >= VO_CLIMB_MIN_PCT) {
                add(BiomechanicalSignal.VO_CLIMB)
            }
        }

        return BiomechanicalFatigueResult(
            formCollapseFlag = triggered.size >= MIN_CONCURRENT_SIGNALS,
            confidence = confidence,
            maskReason = BiomechanicalMaskReason.NONE,
            triggeredSignals = triggered,
        )
    }

    private fun resolveConfidence(q2: QuarterMetrics, q4: QuarterMetrics): BiomechanicalConfidence {
        val hasBasic = q2.avgHrBpm != null && q4.avgHrBpm != null &&
            q2.avgCadenceSpm != null && q4.avgCadenceSpm != null
        if (!hasBasic) return BiomechanicalConfidence.SENSOR_UNAVAILABLE
        val hasFull = q2.avgGctMs != null && q4.avgGctMs != null &&
            q2.avgVerticalOscillationMm != null && q4.avgVerticalOscillationMm != null
        return if (hasFull) BiomechanicalConfidence.FULL_DYNAMICS else BiomechanicalConfidence.BASIC_WRIST
    }
}
