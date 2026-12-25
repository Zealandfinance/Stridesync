package nz.stridesync.engine.load

/**
 * Tracks dual exponential moving averages (Engine 42/7 d, Chassis 28/7 d),
 * enforces the ACWR cold-start gate below CTL 15.0, and evaluates mismatch precedence.
 */
object DualLoadTracker {

    const val ENGINE_TAU_CTL = 42.0
    const val ENGINE_TAU_ATL = 7.0
    const val CHASSIS_TAU_CTL = 28.0
    const val CHASSIS_TAU_ATL = 7.0
    const val ACWR_MIN_CTL = 15.0

    fun stepEngine(
        previous: LoadMetricsState,
        todayLoad: Double,
    ): DailyLoadSnapshot = stepEma(
        previous = previous,
        todayLoad = todayLoad,
        tauCtl = ENGINE_TAU_CTL,
        tauAtl = ENGINE_TAU_ATL,
    )

    fun stepChassis(
        previous: LoadMetricsState,
        todayLoad: Double,
    ): DailyLoadSnapshot = stepEma(
        previous = previous,
        todayLoad = todayLoad,
        tauCtl = CHASSIS_TAU_CTL,
        tauAtl = CHASSIS_TAU_ATL,
    )

    fun stepDay(
        previousEngine: LoadMetricsState,
        previousChassis: LoadMetricsState,
        todayEngineLoad: Double,
        todayChassisLoad: Double,
        engineAbsFactor: Double = 1.0,
    ): DualDailyLoadResult {
        val engine = stepEngine(previousEngine, todayEngineLoad)
        val chassis = stepChassis(previousChassis, todayChassisLoad)
        val boundedFactor = engineAbsFactor.coerceIn(
            EngineLoadCalculator.MIN_ENGINE_ABS_FACTOR,
            EngineLoadCalculator.MAX_ENGINE_ABS_FACTOR,
        )
        return DualDailyLoadResult(
            engine = engine,
            chassis = chassis,
            engineAbsFactor = boundedFactor,
            engineAtlEff = engine.atl * boundedFactor,
        )
    }

    fun acwrOrNull(ctl: Double, atl: Double): Double? {
        return if (ctl < ACWR_MIN_CTL) null else atl / ctl
    }

    /**
     * Evaluates mismatch state precedence daily:
     * 1. BOTH_OVERREACHED (including F04 catch-all: both < -10 and either <= -20)
     * 2. CHASSIS_BOTTLENECK
     * 3. ENGINE_BOTTLENECK
     * 4. GREEN_BOTH
     */
    fun classifyMismatch(
        engineTsbEntering: Double,
        chassisTsbEntering: Double,
        acwrChassis: Double? = null,
        chassisCtl7dDelta: Double = 0.0,
        hrvBelowBaselineConsecutiveDays: Int = 0,
        rhrDeltaAbove28dMedianBpm: Double = 0.0,
    ): MismatchState {
        val bothSevere = engineTsbEntering <= -25.0 && chassisTsbEntering <= -25.0
        val bothCatchAll = engineTsbEntering < -10.0 &&
            chassisTsbEntering < -10.0 &&
            (engineTsbEntering <= -20.0 || chassisTsbEntering <= -20.0)
        if (bothSevere || bothCatchAll) {
            return MismatchState.BOTH_OVERREACHED
        }

        val chassisOverload = chassisTsbEntering <= -20.0 ||
            (acwrChassis != null && acwrChassis >= 1.35) ||
            chassisCtl7dDelta > 7.0
        if (engineTsbEntering >= -5.0 && chassisOverload) {
            return MismatchState.CHASSIS_BOTTLENECK
        }

        val engineOverload = engineTsbEntering <= -20.0 ||
            hrvBelowBaselineConsecutiveDays >= 2 ||
            rhrDeltaAbove28dMedianBpm >= 5.0
        if (chassisTsbEntering >= -10.0 && engineOverload) {
            return MismatchState.ENGINE_BOTTLENECK
        }

        return MismatchState.GREEN_BOTH
    }

    private fun stepEma(
        previous: LoadMetricsState,
        todayLoad: Double,
        tauCtl: Double,
        tauAtl: Double,
    ): DailyLoadSnapshot {
        val tsbEntering = previous.ctl - previous.atl
        val ctl = previous.ctl + (todayLoad - previous.ctl) / tauCtl
        val atl = previous.atl + (todayLoad - previous.atl) / tauAtl
        val tsbEod = ctl - atl
        val acwr = acwrOrNull(ctl = ctl, atl = atl)
        return DailyLoadSnapshot(
            tsbEntering = tsbEntering,
            ctl = ctl,
            atl = atl,
            tsbEod = tsbEod,
            acwr = acwr,
        )
    }
}
