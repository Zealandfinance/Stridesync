package nz.stridesync.engine.metrics

import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.HrSample
import nz.stridesync.engine.load.TrimpSexCoefficient

data class LoadFocusSample(
    val durationSeconds: Double,
    val hrBpm: Double,
    val speedMps: Double? = null,
)

data class LoadFocusBreakdown(
    val engineLoadRaw: Double,
    val lowAerLoad: Double,
    val highAerLoad: Double,
    val anaerLoad: Double,
    val burstOverrideSeconds: Double,
) {
    val lowAerPct: Double get() = if (engineLoadRaw > 0.0) (lowAerLoad / engineLoadRaw) * 100.0 else 0.0
    val highAerPct: Double get() = if (engineLoadRaw > 0.0) (highAerLoad / engineLoadRaw) * 100.0 else 0.0
    val anaerPct: Double get() = if (engineLoadRaw > 0.0) (anaerLoad / engineLoadRaw) * 100.0 else 0.0
}

/**
 * Partitions session engine_load_raw into Garmin-style 3 buckets (Low Aer, High Aer, Anaerobic)
 * such that low + high + anaer == engineLoadRaw within 1e-6, and applies the >= 10 s HR-lag burst
 * override whenever speed >= 120% of recent threshold speed.
 */
object LoadFocusCalculator {

    const val MIN_BURST_CONSECUTIVE_SECONDS = 10.0
    const val BURST_SPEED_MULTIPLIER = 1.20
    const val SUM_TOLERANCE = 1e-6

    fun calculate(
        samples: List<LoadFocusSample>,
        restingHrBpm: Int,
        lthrBpm: Int,
        maxHrBpm: Int,
        sex: TrimpSexCoefficient,
        wEngine: Double = 1.00,
        thresholdSpeedMps: Double? = null,
    ): LoadFocusBreakdown {
        if (samples.isEmpty()) {
            return LoadFocusBreakdown(0.0, 0.0, 0.0, 0.0, 0.0)
        }

        val hrSamples = samples.map { HrSample(it.durationSeconds, it.hrBpm) }
        val contributions = EngineLoadCalculator.sampleContributions(
            samples = hrSamples,
            restingHrBpm = restingHrBpm,
            lthrBpm = lthrBpm,
            maxHrBpm = maxHrBpm,
            sex = sex,
            wEngine = wEngine,
        )
        val totalEngineLoad = contributions.sum()

        val burstFlags = detectBurstOverrideIndices(samples, thresholdSpeedMps)
        val lowHrUpperExclusive = lthrBpm * 0.90
        val highHrUpperExclusive = lthrBpm.toDouble()

        var low = 0.0
        var high = 0.0
        var anaer = 0.0
        var burstOverrideSeconds = 0.0

        for (i in samples.indices) {
            val sample = samples[i]
            val slice = contributions[i]
            if (burstFlags[i]) {
                anaer += slice
                if (sample.hrBpm < highHrUpperExclusive && sample.durationSeconds > 0.0) {
                    burstOverrideSeconds += sample.durationSeconds
                }
            } else if (sample.hrBpm < lowHrUpperExclusive) {
                low += slice
            } else if (sample.hrBpm < highHrUpperExclusive) {
                high += slice
            } else {
                anaer += slice
            }
        }

        return LoadFocusBreakdown(
            engineLoadRaw = totalEngineLoad,
            lowAerLoad = low,
            highAerLoad = high,
            anaerLoad = anaer,
            burstOverrideSeconds = burstOverrideSeconds,
        )
    }

    fun aggregateRolling28Days(sessions: List<LoadFocusBreakdown>): LoadFocusBreakdown {
        val total = sessions.sumOf { it.engineLoadRaw }
        val low = sessions.sumOf { it.lowAerLoad }
        val high = sessions.sumOf { it.highAerLoad }
        val anaer = sessions.sumOf { it.anaerLoad }
        val burst = sessions.sumOf { it.burstOverrideSeconds }
        return LoadFocusBreakdown(
            engineLoadRaw = total,
            lowAerLoad = low,
            highAerLoad = high,
            anaerLoad = anaer,
            burstOverrideSeconds = burst,
        )
    }

    private fun detectBurstOverrideIndices(
        samples: List<LoadFocusSample>,
        thresholdSpeedMps: Double?,
    ): BooleanArray {
        val flags = BooleanArray(samples.size)
        if (thresholdSpeedMps == null || thresholdSpeedMps <= 0.0) return flags
        val triggerSpeed = thresholdSpeedMps * BURST_SPEED_MULTIPLIER

        var runStart = -1
        var runDuration = 0.0

        fun flushRun(endExclusive: Int) {
            if (runStart >= 0 && runDuration >= MIN_BURST_CONSECUTIVE_SECONDS) {
                for (j in runStart until endExclusive) {
                    flags[j] = true
                }
            }
            runStart = -1
            runDuration = 0.0
        }

        for (i in samples.indices) {
            val sample = samples[i]
            val speed = sample.speedMps
            if (sample.durationSeconds > 0.0 && speed != null && speed >= triggerSpeed) {
                if (runStart < 0) runStart = i
                runDuration += sample.durationSeconds
            } else {
                flushRun(i)
            }
        }
        flushRun(samples.size)
        return flags
    }
}
