package nz.stridesync.engine.tests

import nz.stridesync.engine.load.MismatchState
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

enum class FitnessTestType(
    val chassisMultiplier: Double,
    val retestIntervalWeeks: IntRange,
    val highImpactTest: Boolean,
) {
    BRONCO(1.40, 6..8, true),
    TT_5K(1.25, 8..12, true),
    RUN_2_4K(1.15, 6..8, false),
    COOPER_12M(1.15, 6..8, false),
    BEEP_20M(1.35, 8..12, true),
    MAF_5K(1.00, 4..6, false),
    MAGIC_MILE(1.10, 4..6, false),
    SPRINT_400M(1.20, 6..8, true),
    TT_1K(1.15, 6..8, false),
}

data class BroncoResult(
    val finishTimeSeconds: Double,
    val turnAdjustedSpeedMps: Double,
    val turnAdjustedPaceSecPerKm: Double,
    val deltaPctVsPrior: Double?,
    val noiseFlag: Int,
    val chassisTurnMultiplier: Double,
)

data class RiegelPredictions(
    val vdot: Double,
    val predicted5kSeconds: Double,
    val predicted10kSeconds: Double,
    val predictedHalfMarathonSeconds: Double,
    val predictedMarathonSeconds: Double,
)

data class MagicMilePredictions(
    val magicMileSeconds: Double,
    val pace5kSecPerMile: Double,
    val pace10kSecPerMile: Double,
    val paceHalfSecPerMile: Double,
    val paceMarathonSecPerMile: Double,
    val pace5kSecPerKm: Double,
    val pace10kSecPerKm: Double,
    val paceHalfSecPerKm: Double,
    val paceMarathonSecPerKm: Double,
)

data class BeepStageEntry(
    val level: Int,
    val shuttlesInLevel: Int,
    val cumulativeShuttles: Int,
    val speedKmh: Double,
)

data class BeepTestResult(
    val level: Int,
    val shuttle: Int,
    val cumulativeShuttles: Int,
    val totalDistanceMeters: Int,
    val speedKmh: Double,
    val roughVo2Max: Double,
)

data class SafetyGateDecision(
    val allowedWithoutWarning: Boolean,
    val recommendedSwap: FitnessTestType?,
    val recommendedShiftDays: Int?,
    val warningMessage: String?,
)

/**
 * Pure-Kotlin calculators for Bronco, Cooper 12m, 2.4 km, Magic Mile, 5 km VDOT/Riegel,
 * 20 m Beep cumulative shuttle table (levels 1..21), and injury safety gating.
 */
object FitnessTestsCalculator {

    const val BRONCO_DISTANCE_M = 1200.0
    const val BRONCO_TURNS = 29
    const val BRONCO_TURN_PENALTY_S = 0.7
    const val BRONCO_TOTAL_TURN_PENALTY_S = 20.3
    const val BRONCO_NOISE_THRESHOLD_PCT = 2.4
    const val BRONCO_CHASSIS_MULTIPLIER = 1.40

    const val METERS_PER_MILE = 1609.344
    const val RIEGEL_EXPONENT = 1.06

    val BEEP_20M_SCHEDULE: List<BeepStageEntry> = buildBeepSchedule()

    fun evaluateBronco(
        finishTimeSeconds: Double,
        priorFinishTimeSeconds: Double? = null,
    ): BroncoResult {
        val netTime = (finishTimeSeconds - BRONCO_TOTAL_TURN_PENALTY_S).coerceAtLeast(1.0)
        val turnAdjustedSpeed = BRONCO_DISTANCE_M / netTime
        val paceSecPerKm = 1000.0 / turnAdjustedSpeed

        var deltaPct: Double? = null
        var noiseFlag = 0
        if (priorFinishTimeSeconds != null && priorFinishTimeSeconds > 0.0) {
            deltaPct = ((finishTimeSeconds - priorFinishTimeSeconds) / priorFinishTimeSeconds) * 100.0
            if (kotlin.math.abs(deltaPct) < BRONCO_NOISE_THRESHOLD_PCT) {
                noiseFlag = 1
            }
        }

        return BroncoResult(
            finishTimeSeconds = finishTimeSeconds,
            turnAdjustedSpeedMps = turnAdjustedSpeed,
            turnAdjustedPaceSecPerKm = paceSecPerKm,
            deltaPctVsPrior = deltaPct,
            noiseFlag = noiseFlag,
            chassisTurnMultiplier = BRONCO_CHASSIS_MULTIPLIER,
        )
    }

    fun evaluateCooper12Min(distanceMeters: Double): Double {
        return (distanceMeters - 504.9) / 44.73
    }

    fun evaluateRun24Km(timeMinutes: Double): Double {
        require(timeMinutes > 0.0) { "2.4 km time must be positive" }
        return (483.0 / timeMinutes) + 3.5
    }

    fun evaluateMagicMile(magicMileSeconds: Double): MagicMilePredictions {
        val pace5kMi = magicMileSeconds + 33.0
        val pace10kMi = magicMileSeconds * 1.15
        val paceHmMi = magicMileSeconds * 1.20
        val paceMarMi = magicMileSeconds * 1.30
        return MagicMilePredictions(
            magicMileSeconds = magicMileSeconds,
            pace5kSecPerMile = pace5kMi,
            pace10kSecPerMile = pace10kMi,
            paceHalfSecPerMile = paceHmMi,
            paceMarathonSecPerMile = paceMarMi,
            pace5kSecPerKm = pace5kMi / METERS_PER_MILE * 1000.0,
            pace10kSecPerKm = pace10kMi / METERS_PER_MILE * 1000.0,
            paceHalfSecPerKm = paceHmMi / METERS_PER_MILE * 1000.0,
            paceMarathonSecPerKm = paceMarMi / METERS_PER_MILE * 1000.0,
        )
    }

    /**
     * Daniels-Gilbert VDOT + Riegel race projections from a flat time trial (default 5 km).
     */
    fun evaluateTimeTrialVdot(
        distanceMeters: Double = 5000.0,
        finishTimeSeconds: Double,
    ): RiegelPredictions {
        val timeMin = finishTimeSeconds / 60.0
        val velocityMPerMin = distanceMeters / timeMin
        val vo2 = -4.60 + 0.182258 * velocityMPerMin + 0.000104 * velocityMPerMin * velocityMPerMin
        val pctMax = 0.8 + 0.1894393 * exp(-0.012778 * timeMin) +
            0.2989558 * exp(-0.1932605 * timeMin)
        val vdot = vo2 / pctMax

        return RiegelPredictions(
            vdot = vdot,
            predicted5kSeconds = riegelPredict(distanceMeters, finishTimeSeconds, 5000.0),
            predicted10kSeconds = riegelPredict(distanceMeters, finishTimeSeconds, 10000.0),
            predictedHalfMarathonSeconds = riegelPredict(distanceMeters, finishTimeSeconds, 21097.5),
            predictedMarathonSeconds = riegelPredict(distanceMeters, finishTimeSeconds, 42195.0),
        )
    }

    fun riegelPredict(
        baseDistanceM: Double,
        baseTimeSeconds: Double,
        targetDistanceM: Double,
    ): Double {
        return baseTimeSeconds * (targetDistanceM / baseDistanceM).pow(RIEGEL_EXPONENT)
    }

    fun evaluateBeep20m(level: Int, shuttle: Int): BeepTestResult {
        require(level in 1..21) { "Beep level must be in 1..21" }
        val stage = BEEP_20M_SCHEDULE[level - 1]
        val clampedShuttle = shuttle.coerceIn(1, stage.shuttlesInLevel)
        val priorCumulative = if (level == 1) 0 else BEEP_20M_SCHEDULE[level - 2].cumulativeShuttles
        val totalShuttles = priorCumulative + clampedShuttle
        val fractionalLevel = level + (clampedShuttle - 1).toDouble() / stage.shuttlesInLevel.toDouble()
        val roughVo2Max = 11.5 + 3.5 * fractionalLevel
        return BeepTestResult(
            level = level,
            shuttle = clampedShuttle,
            cumulativeShuttles = totalShuttles,
            totalDistanceMeters = totalShuttles * 20,
            speedKmh = stage.speedKmh,
            roughVo2Max = roughVo2Max,
        )
    }

    fun evaluateSafetyGate(
        testType: FitnessTestType,
        mismatchState: MismatchState,
        isRestReadinessBand: Boolean,
    ): SafetyGateDecision {
        val blockedCondition = mismatchState == MismatchState.CHASSIS_BOTTLENECK ||
            mismatchState == MismatchState.BOTH_OVERREACHED ||
            isRestReadinessBand
        if (testType.highImpactTest && blockedCondition) {
            return SafetyGateDecision(
                allowedWithoutWarning = false,
                recommendedSwap = FitnessTestType.MAF_5K,
                recommendedShiftDays = 4,
                warningMessage = "High-impact test ${testType.name} flagged during ${mismatchState.name}; swap to MAF_5K or shift +4 days.",
            )
        }
        return SafetyGateDecision(
            allowedWithoutWarning = true,
            recommendedSwap = null,
            recommendedShiftDays = null,
            warningMessage = null,
        )
    }

    fun formatPaceMinSec(secondsPerUnit: Double): String {
        val totalRounded = secondsPerUnit.roundToInt().coerceAtLeast(0)
        val mins = totalRounded / 60
        val secs = totalRounded % 60
        return "%d:%02d".format(mins, secs)
    }

    private fun buildBeepSchedule(): List<BeepStageEntry> {
        val shuttlesPerLevel = intArrayOf(
            7, 8, 8, 9, 9, 10, 10, 11, 11, 11,
            12, 12, 13, 13, 13, 14, 14, 15, 15, 16, 16,
        )
        var cumulative = 0
        return shuttlesPerLevel.mapIndexed { idx, shuttles ->
            val level = idx + 1
            cumulative += shuttles
            BeepStageEntry(
                level = level,
                shuttlesInLevel = shuttles,
                cumulativeShuttles = cumulative,
                speedKmh = 8.5 + idx * 0.5,
            )
        }
    }
}
