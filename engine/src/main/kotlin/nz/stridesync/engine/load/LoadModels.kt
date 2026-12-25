package nz.stridesync.engine.load

enum class TrimpSexCoefficient(val b: Double) {
    MALE(1.92),
    FEMALE(1.67),
    NEUTRAL(1.80),
}

enum class EngineLoadSource {
    HR_STREAM,
    SUMMARY_EST,
    GARMIN_PROXY,
    LOW_CONF,
}

data class HrSample(
    val durationSeconds: Double,
    val hrBpm: Double,
)

data class EngineLoadResult(
    val engineLoadRaw: Double,
    val source: EngineLoadSource,
)

enum class SurfaceType(val defaultSurfaceFactor: Double) {
    ROAD(1.00),
    TRACK(0.95),
    TREADMILL(0.95),
    GRAVEL(1.04),
    TRAIL(1.08),
    CROSS_TRAIN(1.00),
}

enum class SportCategory(
    val defaultEngineWeight: Double,
    val defaultChassisWeight: Double,
) {
    RUN_ROAD(1.00, 1.00),
    RUN_TRAIL(1.00, 1.15),
    RUN_TRACK(1.00, 0.90),
    CYCLING(0.90, 0.30),
    SWIMMING(0.85, 0.00),
    WALK_HIKE(0.85, 0.65),
    ELLIPTICAL_LOW_IMPACT(0.90, 0.25),
}

data class PaceSegment(
    val durationSeconds: Double,
    val gapSpeedMps: Double,
    val elevationGainM: Double = 0.0,
    val elevationLossM: Double = 0.0,
)

data class LoadMetricsState(
    val ctl: Double,
    val atl: Double,
)

data class DailyLoadSnapshot(
    val tsbEntering: Double,
    val ctl: Double,
    val atl: Double,
    val tsbEod: Double,
    val acwr: Double?,
)

data class DualDailyLoadResult(
    val engine: DailyLoadSnapshot,
    val chassis: DailyLoadSnapshot,
    val engineAbsFactor: Double,
    val engineAtlEff: Double,
)

enum class MismatchState {
    BOTH_OVERREACHED,
    CHASSIS_BOTTLENECK,
    ENGINE_BOTTLENECK,
    GREEN_BOTH,
}
