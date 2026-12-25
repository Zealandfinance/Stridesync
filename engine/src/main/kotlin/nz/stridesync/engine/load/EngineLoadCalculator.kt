package nz.stridesync.engine.load

import kotlin.math.exp

/**
 * Computes Banister exponential TRIMP normalised so 60 min continuous at LTHR = 100.0
 * (times sport weight wEngine). Also derives the bounded readiness caution factor [0.90, 1.15]
 * applied strictly to engine_atl_eff without altering engine_load_raw.
 */
object EngineLoadCalculator {

    const val MIN_HR_RESERVE_RATIO = 0.0
    const val MAX_HR_RESERVE_RATIO = 1.05
    const val MIN_ENGINE_ABS_FACTOR = 0.90
    const val MAX_ENGINE_ABS_FACTOR = 1.15

    fun calculateFromStream(
        samples: List<HrSample>,
        restingHrBpm: Int,
        lthrBpm: Int,
        maxHrBpm: Int,
        sex: TrimpSexCoefficient,
        wEngine: Double = 1.00,
    ): EngineLoadResult {
        if (samples.isEmpty()) {
            return EngineLoadResult(engineLoadRaw = 0.0, source = EngineLoadSource.HR_STREAM)
        }
        val trimpAtLthr60 = trimpFor60MinAtLthr(restingHrBpm, lthrBpm, maxHrBpm, sex)
        if (trimpAtLthr60 <= 0.0) {
            return EngineLoadResult(engineLoadRaw = 0.0, source = EngineLoadSource.HR_STREAM)
        }
        var trimpSession = 0.0
        for (sample in samples) {
            if (sample.durationSeconds <= 0.0) continue
            val h = reserveRatio(sample.hrBpm, restingHrBpm, maxHrBpm)
            trimpSession += (sample.durationSeconds / 60.0) * h * 0.64 * exp(sex.b * h)
        }
        val load = (trimpSession / trimpAtLthr60) * 100.0 * wEngine
        return EngineLoadResult(engineLoadRaw = load.coerceAtLeast(0.0), source = EngineLoadSource.HR_STREAM)
    }

    /**
     * Computes each sample's raw load contribution in exact order so bucket accumulators
     * sum identically to calculateFromStream().
     */
    fun sampleContributions(
        samples: List<HrSample>,
        restingHrBpm: Int,
        lthrBpm: Int,
        maxHrBpm: Int,
        sex: TrimpSexCoefficient,
        wEngine: Double = 1.00,
    ): DoubleArray {
        val trimpAtLthr60 = trimpFor60MinAtLthr(restingHrBpm, lthrBpm, maxHrBpm, sex)
        if (trimpAtLthr60 <= 0.0) return DoubleArray(samples.size)
        return DoubleArray(samples.size) { index ->
            val sample = samples[index]
            if (sample.durationSeconds <= 0.0) {
                0.0
            } else {
                val h = reserveRatio(sample.hrBpm, restingHrBpm, maxHrBpm)
                val trimpSlice = (sample.durationSeconds / 60.0) * h * 0.64 * exp(sex.b * h)
                ((trimpSlice / trimpAtLthr60) * 100.0 * wEngine).coerceAtLeast(0.0)
            }
        }
    }

    fun calculateFromSummaryOrFallback(
        durationSeconds: Double,
        avgHrBpm: Double?,
        restingHrBpm: Int?,
        lthrBpm: Int?,
        maxHrBpm: Int?,
        sex: TrimpSexCoefficient,
        wEngine: Double = 1.00,
        garminEpocLoad: Double? = null,
        sessionRpe1To10: Int? = null,
    ): EngineLoadResult {
        if (durationSeconds <= 0.0) {
            return EngineLoadResult(engineLoadRaw = 0.0, source = EngineLoadSource.SUMMARY_EST)
        }
        if (avgHrBpm != null && avgHrBpm > 0.0 &&
            restingHrBpm != null && lthrBpm != null && maxHrBpm != null &&
            maxHrBpm > restingHrBpm && lthrBpm > restingHrBpm
        ) {
            val streamResult = calculateFromStream(
                samples = listOf(HrSample(durationSeconds = durationSeconds, hrBpm = avgHrBpm)),
                restingHrBpm = restingHrBpm,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
                sex = sex,
                wEngine = wEngine,
            )
            return streamResult.copy(source = EngineLoadSource.SUMMARY_EST)
        }
        if (garminEpocLoad != null && garminEpocLoad >= 0.0) {
            return EngineLoadResult(
                engineLoadRaw = garminEpocLoad * wEngine,
                source = EngineLoadSource.GARMIN_PROXY,
            )
        }
        if (sessionRpe1To10 != null && sessionRpe1To10 > 0) {
            val rpeRatio = sessionRpe1To10.coerceIn(1, 10) / 10.0
            val estimated = (durationSeconds / 60.0) * (0.5 + rpeRatio) * wEngine
            return EngineLoadResult(
                engineLoadRaw = estimated.coerceAtLeast(0.0),
                source = EngineLoadSource.LOW_CONF,
            )
        }
        return EngineLoadResult(engineLoadRaw = 0.0, source = EngineLoadSource.LOW_CONF)
    }

    /**
     * Bounded daily readiness caution factor in [0.90, 1.15].
     * Applied exclusively to engine_atl_eff, never to engine_load_raw.
     */
    fun computeReadinessCautionFactor(
        hrvRatioTo7dBaseline: Double?,
        sleepScore: Int?,
    ): Double {
        var adjustment = 0.0
        if (hrvRatioTo7dBaseline != null) {
            if (hrvRatioTo7dBaseline < 1.0) {
                adjustment += (1.0 - hrvRatioTo7dBaseline) * 0.50
            } else if (hrvRatioTo7dBaseline > 1.05) {
                adjustment -= ((hrvRatioTo7dBaseline - 1.05) * 0.25).coerceAtMost(0.06)
            }
        }
        if (sleepScore != null) {
            if (sleepScore < 60) {
                adjustment += ((60 - sleepScore) / 60.0) * 0.10
            } else if (sleepScore >= 85) {
                adjustment -= 0.04
            }
        }
        return (1.0 + adjustment).coerceIn(MIN_ENGINE_ABS_FACTOR, MAX_ENGINE_ABS_FACTOR)
    }

    fun reserveRatio(hrBpm: Double, restingHrBpm: Int, maxHrBpm: Int): Double {
        val denominator = (maxHrBpm - restingHrBpm).toDouble()
        if (denominator <= 0.0) return 0.0
        return ((hrBpm - restingHrBpm) / denominator).coerceIn(MIN_HR_RESERVE_RATIO, MAX_HR_RESERVE_RATIO)
    }

    private fun trimpFor60MinAtLthr(
        restingHrBpm: Int,
        lthrBpm: Int,
        maxHrBpm: Int,
        sex: TrimpSexCoefficient,
    ): Double {
        val hLt = reserveRatio(lthrBpm.toDouble(), restingHrBpm, maxHrBpm)
        if (hLt <= 0.0) return 0.0
        return 60.0 * hLt * 0.64 * exp(sex.b * hLt)
    }
}
