package nz.stridesync.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.stridesync.AppContainer
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.engine.coach.AthleteCoachingProfile
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.LoadFocusBand
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.coach.WorkoutTargetBucket
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalFatigueResult
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.engine.metrics.BiomechanicsFatigueDetector
import nz.stridesync.engine.metrics.EfficiencyAndDecouplingCalculator
import nz.stridesync.engine.metrics.LoadFocusCalculator
import nz.stridesync.engine.metrics.MafTrendObservation
import nz.stridesync.engine.metrics.QuarterMetrics
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

private data class InsightsControlState(
    val timeframe: InsightsTimeframe = InsightsTimeframe.W6,
    val showAtlEff: Boolean = false,
    val loadFocusDisplayMode: LoadFocusDisplayMode = LoadFocusDisplayMode.LOAD_PCT,
    val efTab: EfChartTab = EfChartTab.EF_AND_MAF,
    val efDurationFilter: EfDurationFilter = EfDurationFilter.STEADY_25M,
    val excludeHeat: Boolean = false,
    val viewports: Map<InsightsChartType, ChartViewportState> = InsightsChartType.entries.associateWith {
        ChartViewportState()
    },
    val expandedBiomechActivityId: String? = null,
    val selectedLoadFocusBucketKey: String? = null,
    val suggestedWorkout: SuggestedBucketWorkout? = null,
    val inspectedEfActivityId: String? = null,
)

private data class ActivityStreamTimeMetrics(
    val lowSeconds: Double,
    val highSeconds: Double,
    val anaerSeconds: Double,
    val burstOverrideSeconds: Double,
)

class InsightsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val controls = MutableStateFlow(InsightsControlState())
    private val streamMetricsCache = MutableStateFlow<Map<String, ActivityStreamTimeMetrics>>(emptyMap())

    private val dbInputsFlow = combine(
        container.database.athleteAndSyncDao().observeProfile(),
        container.database.wellnessAndLoadDao().observeAllLoadSeries(),
        container.database.activityDao().observeActivities(),
        container.database.activityDao().observeQuartersForLongActivities(),
        container.database.planningAndEventsDao().observeAllActiveRaceEvents(),
    ) { profile, loadSeries, activities, quarters, races ->
        DbSnapshot(profile, loadSeries, activities, quarters, races)
    }

    init {
        viewModelScope.launch {
            combine(
                container.database.athleteAndSyncDao().observeProfile(),
                container.database.activityDao().observeActivities(),
            ) { profile, activities -> profile to activities }
                .collect { (profile, activities) ->
                    computeMissingStreamTimeMetrics(profile, activities)
                }
        }
    }

    val uiState: StateFlow<InsightsUiState> = combine(
        dbInputsFlow,
        controls,
        streamMetricsCache,
    ) { db, ctrl, streamMetrics ->
        buildUiState(db, ctrl, streamMetrics)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = InsightsUiState(isLoading = true),
        )

    fun setTimeframe(timeframe: InsightsTimeframe) {
        controls.update { current ->
            current.copy(
                timeframe = timeframe,
                viewports = current.viewports.mapValues { (_, vp) ->
                    vp.copy(visibleStartDate = null, visibleEndDate = null)
                },
            )
        }
    }

    fun toggleShowAtlEff() {
        controls.update { it.copy(showAtlEff = !it.showAtlEff) }
    }

    fun togglePanMode(chartType: InsightsChartType) {
        controls.update { current ->
            val vp = current.viewports[chartType] ?: ChartViewportState()
            current.copy(
                viewports = current.viewports + (chartType to vp.copy(isPanEnabled = !vp.isPanEnabled)),
            )
        }
    }

    fun updateVisibleDateRange(
        chartType: InsightsChartType,
        startDate: String?,
        endDate: String?,
    ) {
        controls.update { current ->
            val vp = current.viewports[chartType] ?: ChartViewportState()
            if (vp.visibleStartDate == startDate && vp.visibleEndDate == endDate) {
                current
            } else {
                current.copy(
                    viewports = current.viewports + (
                        chartType to vp.copy(
                            visibleStartDate = startDate,
                            visibleEndDate = endDate,
                        )
                    ),
                )
            }
        }
    }

    fun setInspectedDate(chartType: InsightsChartType, localDate: String?) {
        controls.update { current ->
            val vp = current.viewports[chartType] ?: ChartViewportState()
            current.copy(
                viewports = current.viewports + (chartType to vp.copy(inspectedDate = localDate)),
            )
        }
    }

    fun setLoadFocusDisplayMode(mode: LoadFocusDisplayMode) {
        controls.update { it.copy(loadFocusDisplayMode = mode) }
    }

    fun openLoadFocusBucketSheet(bucketKey: String) {
        controls.update { it.copy(selectedLoadFocusBucketKey = bucketKey, suggestedWorkout = null) }
    }

    fun dismissLoadFocusBucketSheet() {
        controls.update { it.copy(selectedLoadFocusBucketKey = null, suggestedWorkout = null) }
    }

    fun suggestWorkoutForSelectedBucket() {
        val state = uiState.value
        val key = state.selectedLoadFocusBucketKey ?: return
        val method = state.loadFocus.method
        val (plan, eng, cha, rationale) = when (key) {
            "LOW_AER" -> Quad(
                StarterWorkoutLibrary.mafSteadyAerobicBase45m(),
                48.0,
                46.0,
                "Builds aerobic capillary density and raises Low Aerobic share without excess chassis fatigue.",
            )
            "HIGH_AER" -> {
                val chosen = if (method == CoachingMethod.NORWEGIAN) {
                    StarterWorkoutLibrary.norwegianSubThreshold6x6m()
                } else {
                    StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
                }
                Quad(
                    chosen,
                    72.0,
                    68.0,
                    "Controlled threshold volume targeting 93–98% LTHR to close the High Aerobic gap.",
                )
            }
            else -> {
                if (method == CoachingMethod.MAF) {
                    Quad(
                        StarterWorkoutLibrary.mafSteadyAerobicBase45m(),
                        45.0,
                        45.0,
                        "MAF targets 0% anaerobic load — stay strictly aerobic below your MAF ceiling.",
                    )
                } else {
                    val chosen = if (method == CoachingMethod.VDOT) {
                        StarterWorkoutLibrary.vdotRepetitionSpeed8x200m()
                    } else {
                        StarterWorkoutLibrary.polarizedVo2Intervals5x3m()
                    }
                    Quad(
                        chosen,
                        84.0,
                        78.0,
                        "Targets VO2max and neuromuscular speed; ensure >=48h separation from your last hard day.",
                    )
                }
            }
        }
        controls.update {
            it.copy(
                suggestedWorkout = SuggestedBucketWorkout(
                    bucketKey = key,
                    plan = plan,
                    expectedEngineLoad = eng,
                    expectedChassisLoad = cha,
                    rationale = rationale,
                ),
            )
        }
    }

    fun scheduleSuggestedWorkoutToToday(onScheduled: (String) -> Unit) {
        val suggested = uiState.value.suggestedWorkout ?: return
        viewModelScope.launch {
            val planningDao = container.database.planningAndEventsDao()
            val activePlan = planningDao.getActiveTrainingPlan() ?: return@launch
            val todayIso = LocalDate.now().toString()
            val newId = "insights-suggest-${UUID.randomUUID().toString().take(8)}"
            val entity = nz.stridesync.core.database.entity.PlannedWorkoutEntity(
                id = newId,
                planId = activePlan.id,
                microcycleIndex = 1,
                sequenceOrder = 0,
                isDeloadCycle = false,
                phase = WorkoutPhase.BUILD,
                scheduledLocalDate = todayIso,
                title = suggested.plan.title,
                rationaleCode = "INSIGHTS_LOAD_FOCUS_${suggested.bucketKey}",
                targetBucket = suggested.bucketKey,
                targetSystem = if (suggested.bucketKey == "LOW_AER") "ENGINE" else "BOTH",
                stepsJson = suggested.plan.toStepsJson(),
                expectedEngineLoad = suggested.expectedEngineLoad,
                expectedChassisLoad = suggested.expectedChassisLoad,
                status = PlannedWorkoutStatus.QUEUED,
            )
            planningDao.upsertPlannedWorkouts(listOf(entity))
            controls.update { it.copy(selectedLoadFocusBucketKey = null, suggestedWorkout = null) }
            onScheduled(newId)
        }
    }

    fun setEfTab(tab: EfChartTab) {
        controls.update { it.copy(efTab = tab) }
    }

    fun setEfDurationFilter(filter: EfDurationFilter) {
        controls.update { it.copy(efDurationFilter = filter) }
    }

    fun toggleExcludeHeat() {
        controls.update { it.copy(excludeHeat = !it.excludeHeat) }
    }

    fun setInspectedEfActivity(activityId: String?, localDate: String?) {
        controls.update { current ->
            val vp = current.viewports[InsightsChartType.EFFICIENCY_DECOUPLING] ?: ChartViewportState()
            current.copy(
                inspectedEfActivityId = activityId,
                viewports = current.viewports + (
                    InsightsChartType.EFFICIENCY_DECOUPLING to vp.copy(inspectedDate = localDate)
                ),
            )
        }
    }

    fun toggleBiomechRowExpanded(activityId: String) {
        controls.update { current ->
            val next = if (current.expandedBiomechActivityId == activityId) null else activityId
            current.copy(expandedBiomechActivityId = next)
        }
    }

    private suspend fun computeMissingStreamTimeMetrics(
        profile: AthleteProfileEntity?,
        activities: List<ActivityEntity>,
    ) = withContext(Dispatchers.Default) {
        val anchorDate = maxOfOrNullDate(
            activities.maxOfOrNull { it.localDate },
            LocalDate.now().toString(),
        ) ?: return@withContext
        val cutoff28d = LocalDate.parse(anchorDate).minusDays(27).toString()
        val recentStreamActivities = activities.filter {
            !it.excludedFromBaseline && it.hasStreams && it.localDate >= cutoff28d
        }
        if (recentStreamActivities.isEmpty()) return@withContext

        val lthr = HrZoneResolver.resolve(
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            restingHrBpm = profile?.restingHrBaseline,
        ).activeLthrBpm ?: 160
        val thresholdSpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }
            ?.let { (1000.0 / it) * 1.25 } ?: 4.0

        val existing = streamMetricsCache.value
        val missingIds = recentStreamActivities.map { it.id }.filter { id ->
            val cacheKey = "$id|$lthr|${thresholdSpeedMps.roundToInt()}"
            cacheKey !in existing
        }
        if (missingIds.isEmpty()) return@withContext

        val blobs = container.database.activityDao().getStreamBlobsForActivities(missingIds)
            .associateBy { it.activityId }

        val computed = mutableMapOf<String, ActivityStreamTimeMetrics>()
        for (act in recentStreamActivities) {
            val cacheKey = "${act.id}|$lthr|${thresholdSpeedMps.roundToInt()}"
            val blob = blobs[act.id] ?: continue
            val metrics = runCatching {
                val stream = StreamBlobCodec.decode(blob.blob)
                computeTimeAndBurstFromStream(
                    timestamps = stream.timestampS,
                    hr = stream.hrBpm,
                    speed = stream.speedMps,
                    defaultDt = stream.sampleIntervalS.toDouble(),
                    lthrBpm = lthr,
                    thresholdSpeedMps = thresholdSpeedMps,
                )
            }.getOrNull()
            if (metrics != null) {
                computed[cacheKey] = metrics
            }
        }
        if (computed.isNotEmpty()) {
            streamMetricsCache.update { it + computed }
        }
    }

    private fun computeTimeAndBurstFromStream(
        timestamps: FloatArray,
        hr: FloatArray,
        speed: FloatArray,
        defaultDt: Double,
        lthrBpm: Int,
        thresholdSpeedMps: Double,
    ): ActivityStreamTimeMetrics {
        val n = timestamps.size
        if (n == 0) return ActivityStreamTimeMetrics(0.0, 0.0, 0.0, 0.0)
        val triggerSpeed = thresholdSpeedMps * LoadFocusCalculator.BURST_SPEED_MULTIPLIER
        val burstFlags = BooleanArray(n)
        var runStart = -1
        var runDur = 0.0

        fun sampleDt(i: Int): Double {
            return if (i + 1 < n) {
                (timestamps[i + 1] - timestamps[i]).toDouble().coerceIn(0.5, 30.0)
            } else {
                defaultDt.coerceIn(0.5, 30.0)
            }
        }

        fun flushBurst(endExclusive: Int) {
            if (runStart >= 0 && runDur >= LoadFocusCalculator.MIN_BURST_CONSECUTIVE_SECONDS) {
                for (j in runStart until endExclusive) burstFlags[j] = true
            }
            runStart = -1
            runDur = 0.0
        }

        for (i in 0 until n) {
            val sp = speed[i]
            val dt = sampleDt(i)
            if (!sp.isNaN() && sp >= triggerSpeed) {
                if (runStart < 0) runStart = i
                runDur += dt
            } else {
                flushBurst(i)
            }
        }
        flushBurst(n)

        val lowUpper = lthrBpm * 0.90
        val highUpper = lthrBpm.toDouble()
        var lowS = 0.0
        var highS = 0.0
        var anaerS = 0.0
        var burstOverrideS = 0.0

        for (i in 0 until n) {
            val dt = sampleDt(i)
            val hrVal = hr[i]
            if (hrVal.isNaN() || hrVal <= 0f) continue
            if (burstFlags[i]) {
                anaerS += dt
                if (hrVal < highUpper) {
                    burstOverrideS += dt
                }
            } else if (hrVal < lowUpper) {
                lowS += dt
            } else if (hrVal < highUpper) {
                highS += dt
            } else {
                anaerS += dt
            }
        }
        return ActivityStreamTimeMetrics(lowS, highS, anaerS, burstOverrideS)
    }

    private fun buildUiState(
        db: DbSnapshot,
        ctrl: InsightsControlState,
        streamMetrics: Map<String, ActivityStreamTimeMetrics>,
    ): InsightsUiState {
        val profile = db.profile
        val personaTrack = profile?.personaTrack ?: PersonaTrack.ENGINE_BUILDER
        val unitSystem = profile?.unitSystem ?: UnitSystem.METRIC
        val sortedSeries = db.loadSeries.sortedBy { it.localDate }
        val latestSeries = sortedSeries.lastOrNull()
        val trackedDays = sortedSeries.size
        val overallConf = latestSeries?.baselineConfidence ?: when {
            trackedDays >= 28 -> BaselineConfidence.HIGH
            trackedDays >= 14 -> BaselineConfidence.MED
            else -> BaselineConfidence.LOW
        }

        val dualLoad = buildDualLoadState(
            allSeries = sortedSeries,
            activities = db.activities,
            races = db.races,
            timeframe = ctrl.timeframe,
            showAtlEff = ctrl.showAtlEff,
            overallConfidence = overallConf,
        )

        val loadFocus = buildLoadFocusState(
            profile = profile,
            allSeries = sortedSeries,
            activities = db.activities,
            displayMode = ctrl.loadFocusDisplayMode,
            streamMetrics = streamMetrics,
        )

        val efDecoupling = buildEfChartState(
            profile = profile,
            activities = db.activities,
            timeframe = ctrl.timeframe,
            tab = ctrl.efTab,
            durationFilter = ctrl.efDurationFilter,
            excludeHeat = ctrl.excludeHeat,
            inspectedActivityId = ctrl.inspectedEfActivityId,
        )

        val biomech = buildBiomechState(
            activities = db.activities,
            quarters = db.quarters,
            expandedActivityId = ctrl.expandedBiomechActivityId,
        )

        return InsightsUiState(
            isLoading = false,
            personaTrack = personaTrack,
            unitSystem = unitSystem,
            timeframe = ctrl.timeframe,
            baselineConfidence = overallConf,
            trackedDays = trackedDays,
            dualLoad = dualLoad,
            loadFocus = loadFocus,
            efDecoupling = efDecoupling,
            biomech = biomech,
            viewports = ctrl.viewports,
            selectedLoadFocusBucketKey = ctrl.selectedLoadFocusBucketKey,
            suggestedWorkout = ctrl.suggestedWorkout,
        )
    }

    private fun buildDualLoadState(
        allSeries: List<DailyLoadSeriesEntity>,
        activities: List<ActivityEntity>,
        races: List<RaceEventEntity>,
        timeframe: InsightsTimeframe,
        showAtlEff: Boolean,
        overallConfidence: BaselineConfidence,
    ): DualLoadChartUiState {
        if (allSeries.isEmpty()) {
            return DualLoadChartUiState(
                baselineConfidence = BaselineConfidence.LOW,
                trackedDays = 0,
                showAtlEff = showAtlEff,
                isEmpty = true,
            )
        }

        val endDate = LocalDate.parse(allSeries.last().localDate)
        val cutoffDateStr = timeframe.days?.let { endDate.minusDays(it - 1L).toString() }
        val slicedSeries = if (cutoffDateStr != null) {
            allSeries.filter { it.localDate >= cutoffDateStr }
        } else {
            allSeries
        }

        val activitiesByDate = activities.filter { !it.excludedFromBaseline }.groupBy { it.localDate }
        val raceByDate = races.associateBy { it.eventDateLocal }

        val minEpoch = LocalDate.parse(slicedSeries.first().localDate).toEpochDay().toDouble()
        val maxEpoch = LocalDate.parse(slicedSeries.last().localDate).toEpochDay().toDouble()

        val racePins = races.mapNotNull { race ->
            val date = runCatching { LocalDate.parse(race.eventDateLocal) }.getOrNull() ?: return@mapNotNull null
            val ep = date.toEpochDay().toDouble()
            if (ep < minEpoch || ep > maxEpoch) return@mapNotNull null
            val taperDays = (race.taperDaysOverride ?: race.taperDaysComputed).coerceAtLeast(1)
            val isBigWeek = race.priority == "SECONDARY_B" && race.bMode == "TRAIN_THROUGH"
            RacePinUi(
                id = race.id,
                name = race.name,
                eventDateLocal = race.eventDateLocal,
                epochDay = ep,
                priority = race.priority,
                isBigWeekTrainThrough = isBigWeek,
                taperStartEpochDay = if (isBigWeek) ep - 7.0 else ep - taperDays.toDouble(),
                taperEndEpochDay = ep,
            )
        }

        val nextUpcomingRace = races
            .filter { it.eventDateLocal > allSeries.last().localDate }
            .minByOrNull { it.eventDateLocal }
        val upcomingNote = nextUpcomingRace?.let {
            val daysOut = ChronoUnit.DAYS.between(endDate, LocalDate.parse(it.eventDateLocal)).toInt()
            "Next ${it.priority.substringAfter('_')} race: ${it.name} in ${daysOut}d"
        }

        // Peak / event tick indices for haptic feedback
        val points = slicedSeries.mapIndexed { idx, row ->
            val dayActs = activitiesByDate[row.localDate].orEmpty()
            val dominantQuality = dayActs.minByOrNull { it.sourcePriority }?.loadQuality
            val prev = slicedSeries.getOrNull(idx - 1)
            val next = slicedSeries.getOrNull(idx + 1)
            val isCtlPeak = prev != null && next != null &&
                row.engineCtl > prev.engineCtl && row.engineCtl >= next.engineCtl && row.engineCtl > 5.0
            val isTsbTroughOrPeak = prev != null && next != null && (
                (row.engineTsbEntering < prev.engineTsbEntering && row.engineTsbEntering <= next.engineTsbEntering) ||
                    (row.chassisTsbEntering < prev.chassisTsbEntering && row.chassisTsbEntering <= next.chassisTsbEntering) ||
                    (row.engineTsbEntering > prev.engineTsbEntering && row.engineTsbEntering >= next.engineTsbEntering)
                )
            val isMismatchEvent = row.mismatchState != MismatchState.GREEN_BOTH.name &&
                row.mismatchState != "INSUFFICIENT_DATA" &&
                prev?.mismatchState != row.mismatchState
            val race = raceByDate[row.localDate]
            val epochDay = LocalDate.parse(row.localDate).toEpochDay().toDouble()

            DualLoadPointUi(
                localDate = row.localDate,
                epochDay = epochDay,
                engineCtl = row.engineCtl,
                chassisCtl = row.chassisCtl,
                engineAtlEff = row.engineAtlEff,
                engineTsb = row.engineTsbEntering,
                chassisTsb = row.chassisTsbEntering,
                acwrEngine = if (row.engineCtl < 15.0 || row.baselineConfidence == BaselineConfidence.LOW) {
                    null
                } else {
                    row.acwrEngine
                },
                acwrChassis = if (row.chassisCtl < 15.0 || row.baselineConfidence == BaselineConfidence.LOW) {
                    null
                } else {
                    row.acwrChassis
                },
                engineLoadRaw = row.engineLoadRaw,
                chassisLoad = row.chassisLoad,
                loadQuality = dominantQuality,
                hasActivity = dayActs.isNotEmpty() || row.engineLoadRaw > 0.0,
                mismatchState = row.mismatchState,
                baselineConfidence = row.baselineConfidence,
                isPeakOrEventTick = isCtlPeak || isTsbTroughOrPeak || isMismatchEvent || race != null,
                racePinLabel = race?.let { "${it.priority.substringAfter('_')}: ${it.name}" },
            )
        }

        return DualLoadChartUiState(
            points = points,
            racePins = racePins,
            showAtlEff = showAtlEff,
            baselineConfidence = overallConfidence,
            trackedDays = allSeries.size,
            upcomingRaceNote = upcomingNote,
            isEmpty = false,
        )
    }

    private fun buildLoadFocusState(
        profile: AthleteProfileEntity?,
        allSeries: List<DailyLoadSeriesEntity>,
        activities: List<ActivityEntity>,
        displayMode: LoadFocusDisplayMode,
        streamMetrics: Map<String, ActivityStreamTimeMetrics>,
    ): LoadFocusUiState {
        val anchorDate = maxOfOrNullDate(
            allSeries.lastOrNull()?.localDate,
            activities.maxOfOrNull { it.localDate },
        ) ?: LocalDate.now().toString()
        val cutoff28d = LocalDate.parse(anchorDate).minusDays(27).toString()

        val recentActs = activities.filter { !it.excludedFromBaseline && it.localDate >= cutoff28d }
        val trackedDays = allSeries.size.coerceAtMost(28)
        val isLowWindow = allSeries.size < 14
        val hasHrData = recentActs.any { (it.avgHr ?: 0.0) > 0.0 || it.engineLoadRaw > 0.0 }

        val methodDecision = resolveCoachingDecision(profile, recentActs)
        val loadBand = methodDecision.targetBand
        val timeBand = timeTargetBandFor(methodDecision.method)
        val activeBand = if (displayMode == LoadFocusDisplayMode.LOAD_PCT) loadBand else timeBand

        val lthr = HrZoneResolver.resolve(
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            restingHrBpm = profile?.restingHrBaseline,
        ).activeLthrBpm ?: 160
        val thresholdSpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }
            ?.let { (1000.0 / it) * 1.25 } ?: 4.0

        var lowLoad = 0.0
        var highLoad = 0.0
        var anaerLoad = 0.0
        var lowSec = 0.0
        var highSec = 0.0
        var anaerSec = 0.0
        var burstSec = 0.0

        for (act in recentActs) {
            lowLoad += act.lowAerLoad
            highLoad += act.highAerLoad
            anaerLoad += act.anaerLoad

            val cacheKey = "${act.id}|${lthr}|${thresholdSpeedMps.roundToInt()}"
            val streamTime = streamMetrics[cacheKey]
            if (streamTime != null) {
                lowSec += streamTime.lowSeconds
                highSec += streamTime.highSeconds
                anaerSec += streamTime.anaerSeconds
                burstSec += streamTime.burstOverrideSeconds
            } else {
                val sumLoad = act.lowAerLoad + act.highAerLoad + act.anaerLoad
                if (sumLoad > 0.0 && act.durationActiveS > 0) {
                    lowSec += act.durationActiveS * (act.lowAerLoad / sumLoad)
                    highSec += act.durationActiveS * (act.highAerLoad / sumLoad)
                    anaerSec += act.durationActiveS * (act.anaerLoad / sumLoad)
                }
            }
        }

        val totalLoad = (lowLoad + highLoad + anaerLoad).coerceAtLeast(0.0)
        val totalSec = (lowSec + highSec + anaerSec).coerceAtLeast(0.0)

        fun pct(value: Double, total: Double): Double =
            if (total > 0.0) (value / total) * 100.0 else 0.0

        val lowPct = if (displayMode == LoadFocusDisplayMode.LOAD_PCT) pct(lowLoad, totalLoad) else pct(lowSec, totalSec)
        val highPct = if (displayMode == LoadFocusDisplayMode.LOAD_PCT) pct(highLoad, totalLoad) else pct(highSec, totalSec)
        val anaerPct = if (displayMode == LoadFocusDisplayMode.LOAD_PCT) pct(anaerLoad, totalLoad) else pct(anaerSec, totalSec)

        fun topContributorsFor(selector: (ActivityEntity) -> Double, bucketTotal: Double): List<BucketContributorUi> {
            return recentActs
                .filter { selector(it) > 0.0 }
                .sortedByDescending { selector(it) }
                .take(5)
                .map { act ->
                    val loadVal = selector(act)
                    BucketContributorUi(
                        activityId = act.id,
                        localDate = act.localDate,
                        sportKey = act.sportKey,
                        durationActiveS = act.durationActiveS,
                        distanceM = act.distanceM,
                        bucketLoad = loadVal,
                        shareOfBucketPct = if (bucketTotal > 0.0) (loadVal / bucketTotal) * 100.0 else 0.0,
                    )
                }
        }

        fun makeBucket(
            key: String,
            label: String,
            actualPct: Double,
            range: IntRange,
            bucketLoad: Double,
            bucketSec: Double,
            burstOverrideMin: Double,
            isMafZeroTarget: Boolean,
            contributors: List<BucketContributorUi>,
        ): LoadFocusBucketUi {
            val inRange = actualPct >= range.first.toDouble() - 0.05 && actualPct <= range.last.toDouble() + 0.05
            val deltaPp = when {
                actualPct < range.first -> actualPct - range.first
                actualPct > range.last -> actualPct - range.last
                else -> 0.0
            }
            return LoadFocusBucketUi(
                bucketKey = key,
                label = label,
                actualPct = actualPct,
                targetMinPct = range.first,
                targetMaxPct = range.last,
                deltaPp = deltaPp,
                inRange = inRange,
                totalLoad = bucketLoad,
                totalMinutes = bucketSec / 60.0,
                burstOverrideMinutes = burstOverrideMin,
                isMafZeroTarget = isMafZeroTarget,
                topContributors = contributors,
            )
        }

        val burstMinInt = (burstSec / 60.0).roundToInt()
        val isMaf = methodDecision.method == CoachingMethod.MAF

        val buckets = listOf(
            makeBucket(
                key = "LOW_AER",
                label = "Low Aerobic",
                actualPct = lowPct,
                range = activeBand.lowPctRange,
                bucketLoad = lowLoad,
                bucketSec = lowSec,
                burstOverrideMin = 0.0,
                isMafZeroTarget = false,
                contributors = topContributorsFor({ it.lowAerLoad }, lowLoad),
            ),
            makeBucket(
                key = "HIGH_AER",
                label = "High Aerobic",
                actualPct = highPct,
                range = activeBand.highPctRange,
                bucketLoad = highLoad,
                bucketSec = highSec,
                burstOverrideMin = 0.0,
                isMafZeroTarget = false,
                contributors = topContributorsFor({ it.highAerLoad }, highLoad),
            ),
            makeBucket(
                key = "ANAER",
                label = "Anaerobic",
                actualPct = anaerPct,
                range = activeBand.anaerPctRange,
                bucketLoad = anaerLoad,
                bucketSec = anaerSec,
                burstOverrideMin = burstSec / 60.0,
                isMafZeroTarget = isMaf,
                contributors = topContributorsFor({ it.anaerLoad }, anaerLoad),
            ),
        )

        val subtitle = when (displayMode) {
            LoadFocusDisplayMode.LOAD_PCT ->
                "80/20 time ≈ 55–68% Low load (${methodDecision.method.name} target bands shown)."
            LoadFocusDisplayMode.TIME_PCT ->
                "Time % view shows minutes per HR zone (~78–82% Low time ≈ 55–68% Low load)."
        }

        return LoadFocusUiState(
            trackedDays = trackedDays,
            isLowWindow = isLowWindow,
            hasHrData = hasHrData,
            method = methodDecision.method,
            displayMode = displayMode,
            burstOverrideMinutes = burstMinInt,
            subtitleNote = subtitle,
            buckets = buckets,
        )
    }

    private fun buildEfChartState(
        profile: AthleteProfileEntity?,
        activities: List<ActivityEntity>,
        timeframe: InsightsTimeframe,
        tab: EfChartTab,
        durationFilter: EfDurationFilter,
        excludeHeat: Boolean,
        inspectedActivityId: String?,
    ): EfChartUiState {
        val allSteady = activities
            .filter { act ->
                !act.excludedFromBaseline &&
                    act.isSteadyState &&
                    act.efficiencyFactor != null &&
                    act.efficiencyFactor!! > 0.0 &&
                    act.durationActiveS >= durationFilter.minSeconds &&
                    (!excludeHeat || !act.heatConfounder)
            }
            .sortedBy { it.localDate }

        val mafRefHr = CoachingMethodRouter.mafCeilingBpm(
            ageYears = profile?.ageYears ?: 34,
            modifier = MafModifier.entries.minByOrNull { abs(it.bpmOffset - (profile?.mafModifier ?: 0)) }
                ?: MafModifier.STEADY_HEALTHY,
        )

        if (allSteady.isEmpty()) {
            return EfChartUiState(
                activeTab = tab,
                durationFilter = durationFilter,
                excludeHeat = excludeHeat,
                points = emptyList(),
                mafRefHrBpm = mafRefHr,
                qualifyingCount = 0,
                hasAnyTempMissing = activities.any { it.isSteadyState && it.avgTempC == null },
                allFlatOrRawPace = false,
                inspectedActivityId = inspectedActivityId,
            )
        }

        val endDate = LocalDate.parse(allSteady.last().localDate)
        val cutoffDateStr = timeframe.days?.let { endDate.minusDays(it - 1L).toString() }
        val visibleSteady = if (cutoffDateStr != null) {
            allSteady.filter { it.localDate >= cutoffDateStr }
        } else {
            allSteady
        }

        // Compute 30d/90d MAF trend across qualifying steady runs (anchored to endDate)
        val mafObservations = allSteady.mapNotNull { act ->
            val hr = act.avgHr ?: return@mapNotNull null
            val pace = act.gapPaceSecPerKm ?: act.avgPaceSecPerKm ?: return@mapNotNull null
            val offset = ChronoUnit.DAYS.between(endDate, LocalDate.parse(act.localDate)).toInt()
            MafTrendObservation(
                dayOffset = offset,
                avgHrBpm = hr,
                paceSecondsPerKm = pace,
            )
        }
        val mafTrend = EfficiencyAndDecouplingCalculator.computeMafTrend(
            observations = mafObservations,
            referenceHrBpm = mafRefHr,
            referenceDayOffset = 0,
        )

        val peakEf = visibleSteady.maxOfOrNull { it.efficiencyFactor ?: 0.0 }
        val peakDec = visibleSteady.mapNotNull { it.decouplingPct }.maxOrNull()

        val points = visibleSteady.map { act ->
            val actDate = LocalDate.parse(act.localDate)
            val window30Start = actDate.minusDays(29).toString()
            val windowEfs = allSteady
                .filter { it.localDate in window30Start..act.localDate }
                .mapNotNull { it.efficiencyFactor }
            val trendEf = if (windowEfs.isNotEmpty()) windowEfs.average() else act.efficiencyFactor!!
            val hasElevOrGap = act.gapPaceSecPerKm != null || (act.elevationGainM ?: 0.0) > 0.0
            val isPeak = (peakEf != null && act.efficiencyFactor == peakEf) ||
                (peakDec != null && act.decouplingPct == peakDec) ||
                act.heatConfounder

            EfPointUi(
                activityId = act.id,
                localDate = act.localDate,
                epochDay = actDate.toEpochDay().toDouble(),
                efficiencyFactor = act.efficiencyFactor!!,
                trendEf30d = trendEf,
                decouplingPct = act.decouplingPct,
                avgHr = act.avgHr,
                avgPaceSecPerKm = act.avgPaceSecPerKm,
                gapPaceSecPerKm = act.gapPaceSecPerKm,
                durationActiveS = act.durationActiveS,
                avgTempC = act.avgTempC,
                heatConfounder = act.heatConfounder,
                hasElevationOrGap = hasElevOrGap,
                sportKey = act.sportKey,
                isPeakOrEventTick = isPeak,
            )
        }

        return EfChartUiState(
            activeTab = tab,
            durationFilter = durationFilter,
            excludeHeat = excludeHeat,
            points = points,
            mafRefHrBpm = mafRefHr,
            delta30dSecPerKm = mafTrend.deltaSecPerKm30d,
            delta90dSecPerKm = mafTrend.deltaSecPerKm90d,
            qualifyingCount = mafTrend.qualifyingRunCount,
            hasAnyTempMissing = visibleSteady.any { it.avgTempC == null },
            allFlatOrRawPace = visibleSteady.isNotEmpty() && visibleSteady.all { it.gapPaceSecPerKm == null },
            inspectedActivityId = inspectedActivityId,
        )
    }

    private fun buildBiomechState(
        activities: List<ActivityEntity>,
        quarters: List<ActivityQuarterEntity>,
        expandedActivityId: String?,
    ): BiomechChartUiState {
        val longRuns = activities
            .filter { !it.excludedFromBaseline && it.durationActiveS >= BiomechanicsFatigueDetector.MIN_DURATION_SECONDS }
            .sortedWith(compareByDescending<ActivityEntity> { it.localDate }.thenByDescending { it.startEpochUtc })
            .take(12)

        if (longRuns.isEmpty()) {
            return BiomechChartUiState(
                rows = emptyList(),
                allBasicWrist = false,
                sensorUnavailableOnly = false,
                expandedActivityId = expandedActivityId,
            )
        }

        val quartersByAct = quarters.groupBy { it.activityId }

        val rows = longRuns.mapNotNull { act ->
            val actQuarters = quartersByAct[act.id]?.sortedBy { it.quarterIndex }.orEmpty()
            if (actQuarters.size < 4) return@mapNotNull null

            val q2 = actQuarters[1]
            val q4 = actQuarters[3]

            val q2Metrics = QuarterMetrics(
                avgHrBpm = q2.avgHr,
                avgSpeedMps = q2.avgPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it },
                avgCadenceSpm = q2.avgCadenceSpm,
                avgGctMs = q2.avgGctMs,
                avgVerticalOscillationMm = q2.avgVoMm,
                avgGradePct = q2.avgGradePct ?: 0.0,
            )
            val q4Metrics = QuarterMetrics(
                avgHrBpm = q4.avgHr,
                avgSpeedMps = q4.avgPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it },
                avgCadenceSpm = q4.avgCadenceSpm,
                avgGctMs = q4.avgGctMs,
                avgVerticalOscillationMm = q4.avgVoMm,
                avgGradePct = q4.avgGradePct ?: 0.0,
            )
            val result: BiomechanicalFatigueResult = BiomechanicsFatigueDetector.evaluateFromQuarters(
                durationSeconds = act.durationActiveS,
                q2 = q2Metrics,
                q4 = q4Metrics,
            )

            val hrDriftBpm = if (q2.avgHr != null && q4.avgHr != null) q4.avgHr!! - q2.avgHr!! else null
            val hrDriftPct = if (q2.avgHr != null && q2.avgHr!! > 0.0 && q4.avgHr != null) {
                ((q4.avgHr!! - q2.avgHr!!) / q2.avgHr!!) * 100.0
            } else null

            val cadenceDeltaSpm = if (q2.avgCadenceSpm != null && q4.avgCadenceSpm != null) {
                q4.avgCadenceSpm!! - q2.avgCadenceSpm!!
            } else null
            val cadenceDropPct = if (q2.avgCadenceSpm != null && q2.avgCadenceSpm!! > 0.0 && q4.avgCadenceSpm != null) {
                ((q2.avgCadenceSpm!! - q4.avgCadenceSpm!!) / q2.avgCadenceSpm!!) * 100.0
            } else null

            val gctDeltaMs = if (q2.avgGctMs != null && q4.avgGctMs != null) q4.avgGctMs!! - q2.avgGctMs!! else null
            val gctDeltaPct = if (q2.avgGctMs != null && q2.avgGctMs!! > 0.0 && q4.avgGctMs != null) {
                ((q4.avgGctMs!! - q2.avgGctMs!!) / q2.avgGctMs!!) * 100.0
            } else null

            val voDeltaMm = if (q2.avgVoMm != null && q4.avgVoMm != null) q4.avgVoMm!! - q2.avgVoMm!! else null
            val voDeltaPct = if (q2.avgVoMm != null && q2.avgVoMm!! > 0.0 && q4.avgVoMm != null) {
                ((q4.avgVoMm!! - q2.avgVoMm!!) / q2.avgVoMm!!) * 100.0
            } else null

            BiomechRowUi(
                activityId = act.id,
                localDate = act.localDate,
                durationActiveS = act.durationActiveS,
                sportKey = act.sportKey,
                confidence = result.confidence,
                maskReason = result.maskReason,
                formCollapseFlag = result.formCollapseFlag,
                triggeredSignals = result.triggeredSignals,
                hrDriftBpm = hrDriftBpm,
                hrDriftPct = hrDriftPct,
                cadenceDeltaSpm = cadenceDeltaSpm,
                cadenceDropPct = cadenceDropPct,
                gctDeltaMs = gctDeltaMs,
                gctDeltaPct = gctDeltaPct,
                voDeltaMm = voDeltaMm,
                voDeltaPct = voDeltaPct,
                q4GradePct = q4.avgGradePct ?: 0.0,
                q1toQ4Hr = actQuarters.mapNotNull { it.avgHr },
                q1toQ4Cadence = actQuarters.mapNotNull { it.avgCadenceSpm },
                q1toQ4PaceSecPerKm = actQuarters.mapNotNull { it.avgPaceSecPerKm },
                q1toQ4Gct = actQuarters.mapNotNull { it.avgGctMs },
                q1toQ4Vo = actQuarters.mapNotNull { it.avgVoMm },
            )
        }

        val allSensorUnavailable = rows.isNotEmpty() && rows.all {
            it.confidence == BiomechanicalConfidence.SENSOR_UNAVAILABLE
        }
        val allBasicWrist = rows.isNotEmpty() && rows.none {
            it.confidence == BiomechanicalConfidence.FULL_DYNAMICS
        } && !allSensorUnavailable

        return BiomechChartUiState(
            rows = rows,
            allBasicWrist = allBasicWrist,
            sensorUnavailableOnly = allSensorUnavailable,
            expandedActivityId = expandedActivityId,
        )
    }

    private fun resolveCoachingDecision(
        profile: AthleteProfileEntity?,
        recentActs: List<ActivityEntity>,
    ) = when (profile?.activeMethodId?.uppercase()) {
        "MAF" -> CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_A,
                ageYears = profile.ageYears ?: 34,
                weeklyKm = 12.0,
                runsPerWeek = 2,
                isReturningFromBreak = true,
            ),
        )
        "NORWEGIAN" -> CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = profile.ageYears ?: 34,
                weeklyKm = 85.0,
                weeklyHours = 8.0,
                runsPerWeek = 6,
                baseMonths = 8,
                norwegianOptIn = true,
            ),
        )
        "POLARIZED" -> CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = profile.ageYears ?: 34,
                weeklyKm = 50.0,
                runsPerWeek = 5,
                planWeeks = 12,
                prefersPolarized = true,
            ),
        )
        "VDOT" -> CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = profile.ageYears ?: 34,
                weeklyKm = 45.0,
                runsPerWeek = 4,
                hasRecentRaceOrTtProxy = true,
                pbFocused = true,
            ),
        )
        "PYRAMIDAL" -> CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = AthleteTrack.TRACK_B,
                ageYears = profile.ageYears ?: 34,
                weeklyKm = 35.0,
                runsPerWeek = 4,
            ),
        )
        else -> {
            val totalKm28d = recentActs.sumOf { it.distanceM } / 1000.0
            val weeklyKm = (totalKm28d / 4.0).coerceAtLeast(if (profile?.seededCtlEstimate != null) 25.0 else 0.0)
            val runsPerWeek = (recentActs.size / 4.0).roundToInt().coerceAtLeast(profile?.runDaysPerCycle ?: 3)
            val track = if (profile?.personaTrack == PersonaTrack.TIME_GOAL) {
                AthleteTrack.TRACK_B
            } else {
                AthleteTrack.TRACK_A
            }
            CoachingMethodRouter.route(
                AthleteCoachingProfile(
                    track = track,
                    ageYears = profile?.ageYears ?: 34,
                    weeklyKm = weeklyKm,
                    runsPerWeek = runsPerWeek,
                    norwegianOptIn = profile?.norwegianOptIn ?: false,
                    mafModifier = MafModifier.entries.minByOrNull {
                        abs(it.bpmOffset - (profile?.mafModifier ?: 0))
                    } ?: MafModifier.STEADY_HEALTHY,
                ),
            )
        }
    }

    private fun timeTargetBandFor(method: CoachingMethod): LoadFocusBand = when (method) {
        CoachingMethod.MAF -> LoadFocusBand(90..100, 0..10, 0..0)
        CoachingMethod.PYRAMIDAL -> LoadFocusBand(75..82, 12..18, 3..7)
        CoachingMethod.POLARIZED -> LoadFocusBand(78..85, 8..15, 7..12)
        CoachingMethod.VDOT -> LoadFocusBand(72..80, 15..22, 4..9)
        CoachingMethod.NORWEGIAN -> LoadFocusBand(68..76, 20..28, 1..5)
    }

    private fun maxOfOrNullDate(a: String?, b: String?): String? = listOfNotNull(a, b).maxOrNull()

    private data class DbSnapshot(
        val profile: AthleteProfileEntity?,
        val loadSeries: List<DailyLoadSeriesEntity>,
        val activities: List<ActivityEntity>,
        val quarters: List<ActivityQuarterEntity>,
        val races: List<RaceEventEntity>,
    )

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return InsightsViewModel(container) as T
                }
            }
    }
}
