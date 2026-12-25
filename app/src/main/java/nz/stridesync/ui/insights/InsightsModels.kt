package nz.stridesync.ui.insights

import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.engine.metrics.BiomechanicalSignal

enum class InsightsTimeframe(
    val label: String,
    val days: Long?,
) {
    W6("6W", 42L),
    M3("3M", 90L),
    M6("6M", 180L),
    Y1("1Y", 365L),
    ALL("All", null),
}

enum class InsightsChartType(
    val routeKey: String,
    val title: String,
    val glossaryTopic: String,
) {
    DUAL_LOAD("DUAL_LOAD", "Dual Engine vs. Chassis", "dual-load"),
    LOAD_FOCUS("LOAD_FOCUS", "3-Bucket Load Focus", "load-focus"),
    EFFICIENCY_DECOUPLING("EFFICIENCY_DECOUPLING", "Efficiency & Decoupling", "ef-decoupling"),
    BIOMECH_FATIGUE("BIOMECH_FATIGUE", "Biomechanical Fatigue Q1–Q4", "biomech-fatigue");

    companion object {
        fun fromRouteKey(key: String): InsightsChartType {
            return entries.firstOrNull { it.routeKey.equals(key, ignoreCase = true) } ?: DUAL_LOAD
        }
    }
}

enum class LoadFocusDisplayMode {
    LOAD_PCT,
    TIME_PCT,
}

enum class EfChartTab {
    EF_AND_MAF,
    DECOUPLING_PCT,
}

enum class EfDurationFilter(val label: String, val minSeconds: Int) {
    STEADY_25M("Steady >=25m", 1500),
    LONG_60M("Long >=60m", 3600),
}

data class ChartViewportState(
    val isPanEnabled: Boolean = false,
    val visibleStartDate: String? = null,
    val visibleEndDate: String? = null,
    val inspectedDate: String? = null,
)

data class DualLoadPointUi(
    val localDate: String,
    val epochDay: Double,
    val engineCtl: Double,
    val chassisCtl: Double,
    val engineAtlEff: Double,
    val engineTsb: Double,
    val chassisTsb: Double,
    val acwrEngine: Double?,
    val acwrChassis: Double?,
    val engineLoadRaw: Double,
    val chassisLoad: Double,
    val loadQuality: LoadQuality?,
    val hasActivity: Boolean,
    val mismatchState: String,
    val baselineConfidence: BaselineConfidence,
    val isPeakOrEventTick: Boolean,
    val racePinLabel: String? = null,
)

data class RacePinUi(
    val id: String,
    val name: String,
    val eventDateLocal: String,
    val epochDay: Double,
    val priority: String,
    val isBigWeekTrainThrough: Boolean,
    val taperStartEpochDay: Double,
    val taperEndEpochDay: Double,
)

data class DualLoadChartUiState(
    val points: List<DualLoadPointUi> = emptyList(),
    val racePins: List<RacePinUi> = emptyList(),
    val showAtlEff: Boolean = false,
    val baselineConfidence: BaselineConfidence = BaselineConfidence.LOW,
    val trackedDays: Int = 0,
    val upcomingRaceNote: String? = null,
    val isEmpty: Boolean = true,
)

data class BucketContributorUi(
    val activityId: String,
    val localDate: String,
    val sportKey: String,
    val durationActiveS: Int,
    val distanceM: Double,
    val bucketLoad: Double,
    val shareOfBucketPct: Double,
)

data class LoadFocusBucketUi(
    val bucketKey: String,
    val label: String,
    val actualPct: Double,
    val targetMinPct: Int,
    val targetMaxPct: Int,
    val deltaPp: Double,
    val inRange: Boolean,
    val totalLoad: Double,
    val totalMinutes: Double,
    val burstOverrideMinutes: Double,
    val isMafZeroTarget: Boolean,
    val topContributors: List<BucketContributorUi>,
)

data class LoadFocusUiState(
    val trackedDays: Int = 0,
    val isLowWindow: Boolean = true,
    val hasHrData: Boolean = false,
    val method: CoachingMethod = CoachingMethod.PYRAMIDAL,
    val displayMode: LoadFocusDisplayMode = LoadFocusDisplayMode.LOAD_PCT,
    val burstOverrideMinutes: Int = 0,
    val subtitleNote: String = "80/20 time ≈ 55–68% Low load due to exponential TRIMP weighting.",
    val buckets: List<LoadFocusBucketUi> = emptyList(),
)

data class EfPointUi(
    val activityId: String,
    val localDate: String,
    val epochDay: Double,
    val efficiencyFactor: Double,
    val trendEf30d: Double,
    val decouplingPct: Double?,
    val avgHr: Double?,
    val avgPaceSecPerKm: Double?,
    val gapPaceSecPerKm: Double?,
    val durationActiveS: Int,
    val avgTempC: Double?,
    val heatConfounder: Boolean,
    val hasElevationOrGap: Boolean,
    val sportKey: String,
    val isPeakOrEventTick: Boolean,
)

data class EfChartUiState(
    val activeTab: EfChartTab = EfChartTab.EF_AND_MAF,
    val durationFilter: EfDurationFilter = EfDurationFilter.STEADY_25M,
    val excludeHeat: Boolean = false,
    val points: List<EfPointUi> = emptyList(),
    val mafRefHrBpm: Int = 144,
    val delta30dSecPerKm: Double? = null,
    val delta90dSecPerKm: Double? = null,
    val qualifyingCount: Int = 0,
    val hasAnyTempMissing: Boolean = false,
    val allFlatOrRawPace: Boolean = false,
    val inspectedActivityId: String? = null,
)

data class BiomechRowUi(
    val activityId: String,
    val localDate: String,
    val durationActiveS: Int,
    val sportKey: String,
    val confidence: BiomechanicalConfidence,
    val maskReason: BiomechanicalMaskReason,
    val formCollapseFlag: Boolean,
    val triggeredSignals: Set<BiomechanicalSignal>,
    val hrDriftBpm: Double?,
    val hrDriftPct: Double?,
    val cadenceDeltaSpm: Double?,
    val cadenceDropPct: Double?,
    val gctDeltaMs: Double?,
    val gctDeltaPct: Double?,
    val voDeltaMm: Double?,
    val voDeltaPct: Double?,
    val q4GradePct: Double,
    val q1toQ4Hr: List<Double>,
    val q1toQ4Cadence: List<Double>,
    val q1toQ4PaceSecPerKm: List<Double>,
    val q1toQ4Gct: List<Double>,
    val q1toQ4Vo: List<Double>,
)

data class BiomechChartUiState(
    val rows: List<BiomechRowUi> = emptyList(),
    val allBasicWrist: Boolean = false,
    val sensorUnavailableOnly: Boolean = false,
    val expandedActivityId: String? = null,
)

data class SuggestedBucketWorkout(
    val bucketKey: String,
    val plan: CanonicalWorkoutPlan,
    val expectedEngineLoad: Double,
    val expectedChassisLoad: Double,
    val rationale: String,
)

data class InsightsUiState(
    val isLoading: Boolean = true,
    val personaTrack: PersonaTrack = PersonaTrack.ENGINE_BUILDER,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val timeframe: InsightsTimeframe = InsightsTimeframe.W6,
    val baselineConfidence: BaselineConfidence = BaselineConfidence.LOW,
    val trackedDays: Int = 0,
    val dualLoad: DualLoadChartUiState = DualLoadChartUiState(),
    val loadFocus: LoadFocusUiState = LoadFocusUiState(),
    val efDecoupling: EfChartUiState = EfChartUiState(),
    val biomech: BiomechChartUiState = BiomechChartUiState(),
    val viewports: Map<InsightsChartType, ChartViewportState> = InsightsChartType.entries.associateWith {
        ChartViewportState()
    },
    val selectedLoadFocusBucketKey: String? = null,
    val suggestedWorkout: SuggestedBucketWorkout? = null,
)
