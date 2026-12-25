package nz.stridesync.engine.metrics

import kotlin.math.sqrt

enum class DecouplingBand {
    STRONG_DURABILITY,
    MODERATE_DRIFT,
    HIGH_DRIFT,
}

enum class SteadyConfidence {
    INSUFFICIENT,
    MODERATE,
    HIGH,
}

data class SteadySample(
    val durationSeconds: Double,
    val hrBpm: Double,
    val speedMps: Double,
    val gapSpeedMps: Double? = null,
    val elevationGainM: Double = 0.0,
)

data class DecouplingResult(
    val isSteadyState: Boolean,
    val confidence: SteadyConfidence,
    val efFirstHalf: Double?,
    val efSecondHalf: Double?,
    val decouplingPct: Double?,
    val band: DecouplingBand?,
    val heatConfounder: Boolean,
    val tempAvailable: Boolean,
    val rejectionReason: String? = null,
)

data class MafTrendObservation(
    val dayOffset: Int,
    val avgHrBpm: Double,
    val paceSecondsPerKm: Double,
)

data class MafTrendResult(
    val referenceHrBpm: Int,
    val qualifyingRunCount: Int,
    val deltaSecPerKm30d: Double?,
    val deltaSecPerKm90d: Double?,
)

/**
 * Computes Efficiency Factor (EF = Speed_m_per_min / AvgHR_bpm), Pa:HR decoupling,
 * heat confounder tagging (>= 22.0 C), and 30d/90d MAF Z2 pace-at-HR trend.
 */
object EfficiencyAndDecouplingCalculator {

    const val MIN_STEADY_DURATION_S = 1500
    const val HIGH_CONF_STEADY_DURATION_S = 2400
    const val WARMUP_DISCARD_S = 600.0
    const val MAX_PAUSE_RATIO = 0.05
    const val MAX_HR_CV = 0.06
    const val MAX_ELEV_GAIN_M_PER_KM = 15.0
    const val HEAT_CONFOUNDER_TEMP_C = 22.0
    const val MAF_HR_TOLERANCE_BPM = 3.0

    fun evaluateFromHalves(
        durationActiveS: Int,
        efFirstHalf: Double,
        efSecondHalf: Double,
        avgTempC: Double? = null,
        pauseRatio: Double = 0.0,
        hrCv: Double = 0.03,
        elevationGainMPerKm: Double = 0.0,
        hasGapPace: Boolean = false,
    ): DecouplingResult {
        val (heatConfounder, tempAvailable) = evaluateHeatConfounder(avgTempC)
        val rejection = steadyGateRejection(
            durationActiveS = durationActiveS,
            pauseRatio = pauseRatio,
            hrCv = hrCv,
            elevationGainMPerKm = elevationGainMPerKm,
            hasGapPace = hasGapPace,
        )
        if (rejection != null || efFirstHalf <= 0.0 || efSecondHalf <= 0.0) {
            return DecouplingResult(
                isSteadyState = false,
                confidence = SteadyConfidence.INSUFFICIENT,
                efFirstHalf = null,
                efSecondHalf = null,
                decouplingPct = null,
                band = null,
                heatConfounder = heatConfounder,
                tempAvailable = tempAvailable,
                rejectionReason = rejection ?: "INVALID_EF",
            )
        }

        val decouplingPct = ((efFirstHalf - efSecondHalf) / efFirstHalf) * 100.0
        val confidence = if (durationActiveS >= HIGH_CONF_STEADY_DURATION_S) {
            SteadyConfidence.HIGH
        } else {
            SteadyConfidence.MODERATE
        }
        return DecouplingResult(
            isSteadyState = true,
            confidence = confidence,
            efFirstHalf = efFirstHalf,
            efSecondHalf = efSecondHalf,
            decouplingPct = decouplingPct,
            band = classifyBand(decouplingPct),
            heatConfounder = heatConfounder,
            tempAvailable = tempAvailable,
        )
    }

    fun evaluateFromHalfSummaries(
        durationActiveS: Int,
        h1SpeedMPerMin: Double,
        h1AvgHrBpm: Double,
        h2SpeedMPerMin: Double,
        h2AvgHrBpm: Double,
        avgTempC: Double? = null,
        pauseRatio: Double = 0.0,
        hrCv: Double = 0.03,
        elevationGainMPerKm: Double = 0.0,
        hasGapPace: Boolean = false,
    ): DecouplingResult {
        val ef1 = if (h1AvgHrBpm > 0.0) h1SpeedMPerMin / h1AvgHrBpm else 0.0
        val ef2 = if (h2AvgHrBpm > 0.0) h2SpeedMPerMin / h2AvgHrBpm else 0.0
        return evaluateFromHalves(
            durationActiveS = durationActiveS,
            efFirstHalf = ef1,
            efSecondHalf = ef2,
            avgTempC = avgTempC,
            pauseRatio = pauseRatio,
            hrCv = hrCv,
            elevationGainMPerKm = elevationGainMPerKm,
            hasGapPace = hasGapPace,
        )
    }

    fun evaluateFromStream(
        samples: List<SteadySample>,
        durationActiveS: Int,
        pauseRatio: Double = 0.0,
        avgTempC: Double? = null,
        useGapIfAvailable: Boolean = true,
    ): DecouplingResult {
        val (heatConfounder, tempAvailable) = evaluateHeatConfounder(avgTempC)
        if (durationActiveS < MIN_STEADY_DURATION_S || pauseRatio >= MAX_PAUSE_RATIO) {
            return DecouplingResult(
                isSteadyState = false,
                confidence = SteadyConfidence.INSUFFICIENT,
                efFirstHalf = null,
                efSecondHalf = null,
                decouplingPct = null,
                band = null,
                heatConfounder = heatConfounder,
                tempAvailable = tempAvailable,
                rejectionReason = if (durationActiveS < MIN_STEADY_DURATION_S) "SHORT_DURATION" else "EXCESS_PAUSES",
            )
        }

        // Discard initial 600 s warmup
        val steadySamples = mutableListOf<SteadySample>()
        var elapsed = 0.0
        for (sample in samples) {
            if (sample.durationSeconds <= 0.0) continue
            val nextElapsed = elapsed + sample.durationSeconds
            if (nextElapsed <= WARMUP_DISCARD_S) {
                elapsed = nextElapsed
                continue
            }
            val effectiveDur = if (elapsed < WARMUP_DISCARD_S) {
                nextElapsed - WARMUP_DISCARD_S
            } else {
                sample.durationSeconds
            }
            steadySamples += sample.copy(durationSeconds = effectiveDur)
            elapsed = nextElapsed
        }

        val steadyDuration = steadySamples.sumOf { it.durationSeconds }
        if (steadyDuration <= 0.0) {
            return DecouplingResult(
                isSteadyState = false,
                confidence = SteadyConfidence.INSUFFICIENT,
                efFirstHalf = null,
                efSecondHalf = null,
                decouplingPct = null,
                band = null,
                heatConfounder = heatConfounder,
                tempAvailable = tempAvailable,
                rejectionReason = "NO_STEADY_SAMPLES",
            )
        }

        val hasGap = useGapIfAvailable && steadySamples.all { it.gapSpeedMps != null }
        val totalDistM = steadySamples.sumOf { it.durationSeconds * ((if (hasGap) it.gapSpeedMps else null) ?: it.speedMps) }
        val totalGainM = steadySamples.sumOf { it.elevationGainM.coerceAtLeast(0.0) }
        val gainPerKm = if (totalDistM > 0.0) totalGainM / (totalDistM / 1000.0) else 0.0
        val hrCv = weightedHrCv(steadySamples)

        val rejection = steadyGateRejection(
            durationActiveS = durationActiveS,
            pauseRatio = pauseRatio,
            hrCv = hrCv,
            elevationGainMPerKm = gainPerKm,
            hasGapPace = hasGap,
        )
        if (rejection != null) {
            return DecouplingResult(
                isSteadyState = false,
                confidence = SteadyConfidence.INSUFFICIENT,
                efFirstHalf = null,
                efSecondHalf = null,
                decouplingPct = null,
                band = null,
                heatConfounder = heatConfounder,
                tempAvailable = tempAvailable,
                rejectionReason = rejection,
            )
        }

        val halfDuration = steadyDuration / 2.0
        var accDur = 0.0
        var h1Dur = 0.0
        var h1Dist = 0.0
        var h1HrWeighted = 0.0
        var h2Dur = 0.0
        var h2Dist = 0.0
        var h2HrWeighted = 0.0

        for (sample in steadySamples) {
            val speed = (if (hasGap) sample.gapSpeedMps else null) ?: sample.speedMps
            val d = sample.durationSeconds
            if (accDur + d <= halfDuration) {
                h1Dur += d
                h1Dist += d * speed
                h1HrWeighted += d * sample.hrBpm
            } else if (accDur >= halfDuration) {
                h2Dur += d
                h2Dist += d * speed
                h2HrWeighted += d * sample.hrBpm
            } else {
                val firstPart = halfDuration - accDur
                val secondPart = d - firstPart
                h1Dur += firstPart
                h1Dist += firstPart * speed
                h1HrWeighted += firstPart * sample.hrBpm
                h2Dur += secondPart
                h2Dist += secondPart * speed
                h2HrWeighted += secondPart * sample.hrBpm
            }
            accDur += d
        }

        if (h1Dur <= 0.0 || h2Dur <= 0.0 || h1HrWeighted <= 0.0 || h2HrWeighted <= 0.0) {
            return DecouplingResult(
                isSteadyState = false,
                confidence = SteadyConfidence.INSUFFICIENT,
                efFirstHalf = null,
                efSecondHalf = null,
                decouplingPct = null,
                band = null,
                heatConfounder = heatConfounder,
                tempAvailable = tempAvailable,
                rejectionReason = "INVALID_HALVES",
            )
        }

        val h1SpeedMPerMin = (h1Dist / h1Dur) * 60.0
        val h1AvgHr = h1HrWeighted / h1Dur
        val h2SpeedMPerMin = (h2Dist / h2Dur) * 60.0
        val h2AvgHr = h2HrWeighted / h2Dur

        return evaluateFromHalfSummaries(
            durationActiveS = durationActiveS,
            h1SpeedMPerMin = h1SpeedMPerMin,
            h1AvgHrBpm = h1AvgHr,
            h2SpeedMPerMin = h2SpeedMPerMin,
            h2AvgHrBpm = h2AvgHr,
            avgTempC = avgTempC,
            pauseRatio = pauseRatio,
            hrCv = hrCv,
            elevationGainMPerKm = gainPerKm,
            hasGapPace = hasGap,
        )
    }

    fun evaluateHeatConfounder(avgTempC: Double?): Pair<Boolean, Boolean> {
        if (avgTempC == null) return false to false
        return (avgTempC >= HEAT_CONFOUNDER_TEMP_C) to true
    }

    fun classifyBand(decouplingPct: Double): DecouplingBand = when {
        decouplingPct <= 5.0 -> DecouplingBand.STRONG_DURABILITY
        decouplingPct <= 8.0 -> DecouplingBand.MODERATE_DRIFT
        else -> DecouplingBand.HIGH_DRIFT
    }

    /**
     * Computes linear pace-at-HR trend (delta s/km) over 30-day and 90-day windows
     * for steady runs within +/- 3 bpm of the reference MAF/Z2 HR.
     * Negative values indicate faster running at the same HR.
     */
    fun computeMafTrend(
        observations: List<MafTrendObservation>,
        referenceHrBpm: Int,
        referenceDayOffset: Int = 0,
    ): MafTrendResult {
        val qualifying = observations.filter {
            kotlin.math.abs(it.avgHrBpm - referenceHrBpm) <= MAF_HR_TOLERANCE_BPM
        }
        val delta30 = linearDeltaOverWindow(
            observations = qualifying.filter { it.dayOffset in (referenceDayOffset - 30)..referenceDayOffset },
            spanDays = 30.0,
        )
        val delta90 = linearDeltaOverWindow(
            observations = qualifying.filter { it.dayOffset in (referenceDayOffset - 90)..referenceDayOffset },
            spanDays = 90.0,
        )
        return MafTrendResult(
            referenceHrBpm = referenceHrBpm,
            qualifyingRunCount = qualifying.size,
            deltaSecPerKm30d = delta30,
            deltaSecPerKm90d = delta90,
        )
    }

    private fun linearDeltaOverWindow(
        observations: List<MafTrendObservation>,
        spanDays: Double,
    ): Double? {
        if (observations.size < 2) return null
        val meanX = observations.map { it.dayOffset.toDouble() }.average()
        val meanY = observations.map { it.paceSecondsPerKm }.average()
        var num = 0.0
        var den = 0.0
        for (obs in observations) {
            val dx = obs.dayOffset - meanX
            val dy = obs.paceSecondsPerKm - meanY
            num += dx * dy
            den += dx * dx
        }
        if (den <= 1e-9) return null
        val slopePerDay = num / den
        return slopePerDay * spanDays
    }

    private fun steadyGateRejection(
        durationActiveS: Int,
        pauseRatio: Double,
        hrCv: Double,
        elevationGainMPerKm: Double,
        hasGapPace: Boolean,
    ): String? = when {
        durationActiveS < MIN_STEADY_DURATION_S -> "SHORT_DURATION"
        pauseRatio >= MAX_PAUSE_RATIO -> "EXCESS_PAUSES"
        hrCv > MAX_HR_CV -> "HIGH_HR_VARIABILITY"
        !hasGapPace && elevationGainMPerKm >= MAX_ELEV_GAIN_M_PER_KM -> "EXCESS_ELEVATION"
        else -> null
    }

    private fun weightedHrCv(samples: List<SteadySample>): Double {
        val totalDur = samples.sumOf { it.durationSeconds }
        if (totalDur <= 0.0) return 0.0
        val mean = samples.sumOf { it.hrBpm * it.durationSeconds } / totalDur
        if (mean <= 0.0) return 0.0
        val variance = samples.sumOf {
            val diff = it.hrBpm - mean
            diff * diff * it.durationSeconds
        } / totalDur
        return sqrt(variance) / mean
    }
}
