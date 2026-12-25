package nz.stridesync.ui.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import nz.stridesync.AppContainer
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import nz.stridesync.engine.coach.AthleteCoachingProfile
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.CoachingMethodDecision
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.garmin.GarminEventSyncOutcome
import nz.stridesync.engine.garmin.PortalPendingGarminEventAdapter
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.taper.EventCollisionWarning
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.GpxCourseParser
import nz.stridesync.engine.taper.IcsEventParser
import nz.stridesync.engine.taper.MacroTimelinePlan
import nz.stridesync.engine.taper.MacroTimelinePlanner
import nz.stridesync.engine.taper.MicrocycleTemplateSlot
import nz.stridesync.engine.taper.ParsedGpxCourse
import nz.stridesync.engine.taper.ParsedIcsEvent
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.RaceEventSpec
import nz.stridesync.engine.taper.ScheduledSlotRole
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.engine.taper.TaperEngine
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.sync.WorkoutPushOutcome
import nz.stridesync.ui.onboarding.PinnedDayRole
import nz.stridesync.ui.onboarding.PinnedDayRule
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlanTab {
    TIMELINE,
    QUEUE,
}

data class RetestNudgeUi(
    val testType: FitnessTestType,
    val title: String,
    val daysSinceLastTest: Int?,
    val recommendedIntervalWeeks: IntRange,
    val suppressedReason: String?,
)

data class PostRaceRecalCardUi(
    val event: RaceEventEntity,
    val linkedActivity: ActivityEntity?,
    val estimatedVdot: Double,
    val suggestedEasyPaceSecPerKm: Double,
    val currentEasyPaceSecPerKm: Double?,
)

data class RaceEventDraft(
    val id: String? = null,
    val name: String = "",
    val eventDateLocal: String = LocalDate.now().plusWeeks(10).toString(),
    val distanceM: Int = 21_098,
    val elevationGainM: Double? = null,
    val sportKey: String = "ROAD_RUN",
    val priority: EventPriority = EventPriority.PRIMARY_A,
    val bMode: SecondaryBStrategy = SecondaryBStrategy.MINI_TAPER,
    val goalTimeS: Int? = null,
    val source: RaceEventSource = RaceEventSource.MANUAL,
    val taperDaysOverride: Int? = null,
    val recoveryDaysOverride: Int? = null,
)

sealed interface PlanEvent {
    data class ShowMessage(val message: String) : PlanEvent
    data class OpenFitExportSheet(val plan: CanonicalWorkoutPlan) : PlanEvent
    data class RaceSaved(val eventId: String) : PlanEvent
}

data class PlanUiState(
    val isLoading: Boolean = true,
    val profile: AthleteProfileEntity? = null,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val personaTrack: PersonaTrack = PersonaTrack.ENGINE_BUILDER,
    val activePlan: TrainingPlanEntity? = null,
    val methodDecision: CoachingMethodDecision? = null,
    val timelinePlan: MacroTimelinePlan? = null,
    val raceEvents: List<RaceEventEntity> = emptyList(),
    val queuedWorkouts: List<PlannedWorkoutEntity> = emptyList(),
    val allWorkouts: List<PlannedWorkoutEntity> = emptyList(),
    val recentActivities: List<ActivityEntity> = emptyList(),
    val mismatchState: MismatchState = MismatchState.GREEN_BOTH,
    val isRestReadiness: Boolean = false,
    val dismissedDualTaperAdvisory: Boolean = false,
    val postRaceRecalCards: List<PostRaceRecalCardUi> = emptyList(),
    val retestNudge: RetestNudgeUi? = null,
    val garminEventSyncLabel: String = "Garmin Race Sync (awaiting portal confirmation)",
    val garminEventSyncEnabled: Boolean = false,
    val todayLocalDate: String = LocalDate.now().toString(),
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlanViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val db = container.database
    private val planningDao = db.planningAndEventsDao()
    private val athleteDao = db.athleteAndSyncDao()
    private val testsDao = db.testsAndRecordsDao()
    private val activityDao = db.activityDao()
    private val wellnessDao = db.wellnessAndLoadDao()

    private val garminEventAdapter = PortalPendingGarminEventAdapter()
    private val dismissedNudgeTestTypes = MutableStateFlow<Set<String>>(emptySet())

    private val _events = MutableSharedFlow<PlanEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PlanEvent> = _events.asSharedFlow()

    private val workoutsFlow = planningDao.observeActiveTrainingPlan()
        .flatMapLatest { plan ->
            if (plan == null) flowOf(emptyList())
            else planningDao.observePlannedWorkoutsForPlan(plan.id)
        }

    private val coreDataFlow = combine(
        athleteDao.observeProfile(),
        planningDao.observeActiveTrainingPlan(),
        planningDao.observeAllActiveRaceEvents(),
        workoutsFlow,
        wellnessDao.observeAllLoadSeries(),
    ) { profile, plan, races, workouts, loadSeries ->
        CorePlanInputs(profile, plan, races, workouts, loadSeries)
    }

    private val secondaryDataFlow = combine(
        testsDao.observeAllFitnessTests(),
        testsDao.observeAllTestSchedules(),
        activityDao.observeActivities(),
        container.uiPreferencesStore.preferencesFlow,
        combine(
            dismissedNudgeTestTypes,
            wellnessDao.observeWellnessForDate(LocalDate.now().toString()),
        ) { dismissed, wellness -> dismissed to wellness },
    ) { tests, schedules, activities, prefs, (dismissedNudges, todayWellness) ->
        SecondaryPlanInputs(
            tests = tests,
            schedules = schedules,
            activities = activities,
            dismissedAdvisory = prefs.dismissedDualTaperAdvisory,
            dismissedNudgeTestTypes = dismissedNudges,
            isRestReadiness = todayWellness?.readinessBand == WellnessReadinessBand.REST ||
                (todayWellness?.illnessInjuryManual == true),
        )
    }

    val uiState: StateFlow<PlanUiState> = combine(
        coreDataFlow,
        secondaryDataFlow,
    ) { core, sec ->
        buildUiState(core, sec)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PlanUiState(isLoading = true),
    )

    private fun buildUiState(core: CorePlanInputs, sec: SecondaryPlanInputs): PlanUiState {
        val profile = core.profile
        val today = LocalDate.now()
        val todayIso = today.toString()
        val track = profile?.personaTrack ?: PersonaTrack.ENGINE_BUILDER
        val engineTrack = if (track == PersonaTrack.ENGINE_BUILDER) AthleteTrack.TRACK_A else AthleteTrack.TRACK_B
        val units = profile?.unitSystem ?: UnitSystem.METRIC
        val cycleLen = (core.plan?.microcycleLengthDays ?: profile?.microcycleLengthDays ?: 7)
            .takeIf { it in setOf(7, 10, 12, 14) } ?: 7

        val latestSeries = core.loadSeries.lastOrNull()
        val mismatch = latestSeries?.mismatchState?.let {
            runCatching { MismatchState.valueOf(it) }.getOrNull()
        } ?: MismatchState.GREEN_BOTH

        val recent7dActs = sec.activities.filter {
            val d = runCatching { LocalDate.parse(it.localDate) }.getOrNull()
            d != null && !d.isBefore(today.minusDays(7))
        }
        val recentWeeklyKm = recent7dActs.sumOf { it.distanceM } / 1000.0
        val avgDailyEng = core.loadSeries.takeLast(28).map { it.engineLoadRaw }
            .filter { it > 0.0 }.average().takeIf { !it.isNaN() }?.coerceIn(25.0, 95.0) ?: 46.0
        val avgDailyCha = core.loadSeries.takeLast(28).map { it.chassisLoad }
            .filter { it > 0.0 }.average().takeIf { !it.isNaN() }?.coerceIn(25.0, 95.0) ?: 44.0

        val methodDecision = CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = engineTrack,
                ageYears = profile?.ageYears ?: 34,
                weeklyKm = recentWeeklyKm.coerceAtLeast(18.0),
                runsPerWeek = profile?.runDaysPerCycle ?: 4,
                planWeeks = 12,
                hasRecentRaceOrTtProxy = sec.tests.isNotEmpty() || core.races.any { it.status == RaceEventStatus.COMPLETED },
                pbFocused = track == PersonaTrack.TIME_GOAL,
                norwegianOptIn = profile?.norwegianOptIn ?: false,
                mafModifier = MafModifier.entries.minByOrNull {
                    abs(it.bpmOffset - (profile?.mafModifier ?: 0))
                } ?: MafModifier.STEADY_HEALTHY,
            ),
        )

        val specs = core.races.mapNotNull { entity -> entity.toEngineSpecOrNull() }
        val planStartDate = core.plan?.startLocalDate?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        } ?: today
        val taperOverrides = core.races.mapNotNull { ev -> ev.taperDaysOverride?.let { ev.id to it } }.toMap()
        val recoveryOverrides = core.races.mapNotNull { ev -> ev.recoveryDaysOverride?.let { ev.id to it } }.toMap()

        val timelinePlan = MacroTimelinePlanner.buildTimeline(
            startDate = planStartDate,
            today = today,
            events = specs,
            cycleLengthDays = cycleLen,
            track = engineTrack,
            ageYears = profile?.ageYears ?: 34,
            mismatchState = mismatch,
            baselineDailyEngineLoad = avgDailyEng,
            baselineDailyChassisLoad = avgDailyCha,
            taperOverrideByEventId = taperOverrides,
            recoveryOverrideByEventId = recoveryOverrides,
        )

        val upcomingQueue = core.workouts
            .filter {
                val scheduled = it.scheduledLocalDate
                it.status != PlannedWorkoutStatus.COMPLETED &&
                    it.status != PlannedWorkoutStatus.SKIPPED &&
                    (scheduled == null || scheduled >= todayIso)
            }
            .sortedWith(compareBy<PlannedWorkoutEntity> { it.scheduledLocalDate ?: "9999-99-99" }.thenBy { it.sequenceOrder })

        val recalCards = core.races
            .filter { it.postRaceRecalFlag }
            .mapNotNull { ev ->
                val linked = ev.linkedActivityId?.let { id -> sec.activities.firstOrNull { it.id == id } }
                val distM = linked?.distanceM?.takeIf { it > 400.0 } ?: ev.distanceM.toDouble()
                val timeS = linked?.durationActiveS?.toDouble()?.takeIf { it > 60.0 }
                    ?: ev.goalTimeS?.toDouble()
                    ?: (distM / 3.4) // conservative 4:54/km fallback if unlinked
                val preds = FitnessTestsCalculator.evaluateTimeTrialVdot(
                    distanceMeters = distM,
                    finishTimeSeconds = timeS,
                )
                // Easy aerobic pace ~1.26x 5k race pace
                val fiveKPaceSecPerKm = preds.predicted5kSeconds / 5.0
                val suggestedEasyPace = (fiveKPaceSecPerKm * 1.26).coerceIn(240.0, 540.0)
                PostRaceRecalCardUi(
                    event = ev,
                    linkedActivity = linked,
                    estimatedVdot = preds.vdot,
                    suggestedEasyPaceSecPerKm = suggestedEasyPace,
                    currentEasyPaceSecPerKm = profile?.easyPaceSecPerKm,
                )
            }

        val todayTimelinePhase = timelinePlan.days.firstOrNull { it.date == today }?.phase
        val suppressRetest = todayTimelinePhase == nz.stridesync.engine.taper.MacroPhaseKind.TAPER ||
            todayTimelinePhase == nz.stridesync.engine.taper.MacroPhaseKind.RACE ||
            todayTimelinePhase == nz.stridesync.engine.taper.MacroPhaseKind.POST_RACE_RECOVERY ||
            upcomingQueue.take(3).any {
                it.phase == WorkoutPhase.TAPER || it.phase == WorkoutPhase.RACE || it.phase == WorkoutPhase.POST_RACE_RECOVERY
            }

        val retestNudge = computeRetestNudge(
            today = today,
            track = track,
            tests = sec.tests,
            schedules = sec.schedules,
            suppressedByPhase = suppressRetest,
            alreadyScheduledQueue = upcomingQueue,
            dismissedTypes = sec.dismissedNudgeTestTypes,
        )

        val gOutcome = garminEventAdapter.fetchUpcomingRaceEvents()
        val garminLabel = when (gOutcome) {
            is GarminEventSyncOutcome.PortalAwaitingConfirmation -> gOutcome.message
            is GarminEventSyncOutcome.Synced -> "Garmin Race Sync (Ready)"
        }

        return PlanUiState(
            isLoading = false,
            profile = profile,
            unitSystem = units,
            personaTrack = track,
            activePlan = core.plan,
            methodDecision = methodDecision,
            timelinePlan = timelinePlan,
            raceEvents = core.races,
            queuedWorkouts = upcomingQueue,
            allWorkouts = core.workouts,
            recentActivities = sec.activities.take(15),
            mismatchState = mismatch,
            isRestReadiness = sec.isRestReadiness,
            dismissedDualTaperAdvisory = sec.dismissedAdvisory,
            postRaceRecalCards = recalCards,
            retestNudge = retestNudge,
            garminEventSyncLabel = garminLabel,
            garminEventSyncEnabled = garminEventAdapter.isPortalConfirmed,
            todayLocalDate = todayIso,
        )
    }

    private fun computeRetestNudge(
        today: LocalDate,
        track: PersonaTrack,
        tests: List<FitnessTestResultEntity>,
        schedules: List<TestScheduleEntity>,
        suppressedByPhase: Boolean,
        alreadyScheduledQueue: List<PlannedWorkoutEntity>,
        dismissedTypes: Set<String>,
    ): RetestNudgeUi? {
        if (suppressedByPhase) return null
        if (alreadyScheduledQueue.any { it.phase == WorkoutPhase.TEST_DAY }) return null

        val preferredType = if (track == PersonaTrack.ENGINE_BUILDER) FitnessTestType.MAF_5K else FitnessTestType.BRONCO
        val candidates = listOf(preferredType, FitnessTestType.RUN_2_4K, FitnessTestType.TT_5K)

        for (testType in candidates) {
            if (testType.name in dismissedTypes) continue
            val schedule = schedules.firstOrNull { it.testType == testType.name }
            if (schedule != null && !schedule.enabled) continue

            val intervalDays = schedule?.retestIntervalDays ?: (testType.retestIntervalWeeks.first * 7)
            val lastResult = tests.firstOrNull { it.testType == testType.name }
            val lastDate = lastResult?.performedLocalDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val daysSince = lastDate?.let { ChronoUnit.DAYS.between(it, today).toInt() }
            val isDue = daysSince == null || daysSince >= intervalDays
            if (isDue) {
                return RetestNudgeUi(
                    testType = testType,
                    title = testDisplayName(testType),
                    daysSinceLastTest = daysSince,
                    recommendedIntervalWeeks = testType.retestIntervalWeeks,
                    suppressedReason = null,
                )
            }
        }
        return null
    }

    fun dismissDualTaperAdvisory() {
        viewModelScope.launch {
            container.uiPreferencesStore.dismissDualTaperAdvisory(true)
        }
    }

    fun dismissRetestNudge(testType: FitnessTestType) {
        dismissedNudgeTestTypes.value = dismissedNudgeTestTypes.value + testType.name
    }

    fun scheduleRetestInQueue(testType: FitnessTestType, targetDate: LocalDate = LocalDate.now().plusDays(2)) {
        viewModelScope.launch {
            val state = uiState.value
            val plan = state.activePlan ?: ensureActivePlanExists()
            val testPlan = buildTestWorkoutPlan(testType)
            val workout = PlannedWorkoutEntity(
                id = "pw-test-${testType.name.lowercase(Locale.US)}-${UUID.randomUUID().toString().take(6)}",
                planId = plan.id,
                microcycleIndex = 1,
                sequenceOrder = 99,
                phase = WorkoutPhase.TEST_DAY,
                scheduledLocalDate = targetDate.toString(),
                title = testPlan.title,
                rationaleCode = "FITNESS_TEST_${testType.name}",
                targetBucket = testPlan.targetBucket.name,
                targetSystem = if (testType.highImpactTest) "DUAL_MAX" else "ENGINE",
                stepsJson = testPlan.toStepsJson(),
                expectedEngineLoad = if (testType == FitnessTestType.MAF_5K) 52.0 else 65.0,
                expectedChassisLoad = 50.0 * testType.chassisMultiplier,
                status = PlannedWorkoutStatus.QUEUED,
            )
            planningDao.upsertPlannedWorkouts(listOf(workout))
            testsDao.upsertTestSchedule(
                TestScheduleEntity(
                    testType = testType.name,
                    enabled = true,
                    retestIntervalDays = testType.retestIntervalWeeks.first * 7,
                    lastRemindedDate = LocalDate.now().toString(),
                ),
            )
            dismissedNudgeTestTypes.value = dismissedNudgeTestTypes.value + testType.name
            _events.emit(PlanEvent.ShowMessage("Scheduled ${testDisplayName(testType)} on $targetDate."))
        }
    }

    fun moveQueueWorkout(workoutId: String, direction: Int) {
        val queue = uiState.value.queuedWorkouts
        val idx = queue.indexOfFirst { it.id == workoutId }
        val targetIdx = idx + direction
        if (idx < 0 || targetIdx !in queue.indices) return
        val source = queue[idx]
        val target = queue[targetIdx]
        if (isWorkoutPinned(source) || isWorkoutPinned(target)) {
            viewModelScope.launch {
                _events.emit(PlanEvent.ShowMessage("Pinned rest/cross-train slots are locked."))
            }
            return
        }
        val updatedA = source.copy(
            scheduledLocalDate = target.scheduledLocalDate,
            sequenceOrder = target.sequenceOrder,
        )
        val updatedB = target.copy(
            scheduledLocalDate = source.scheduledLocalDate,
            sequenceOrder = source.sequenceOrder,
        )
        viewModelScope.launch {
            planningDao.upsertPlannedWorkouts(listOf(updatedA, updatedB))
        }
    }

    fun skipWorkout(workout: PlannedWorkoutEntity) {
        viewModelScope.launch {
            planningDao.upsertPlannedWorkouts(listOf(workout.copy(status = PlannedWorkoutStatus.SKIPPED)))
            _events.emit(PlanEvent.ShowMessage("Skipped '${workout.title}'."))
        }
    }

    fun togglePinWorkoutLock(workout: PlannedWorkoutEntity) {
        val nextRationale = if (workout.rationaleCode.startsWith("PINNED_")) {
            workout.rationaleCode.removePrefix("PINNED_")
        } else {
            "PINNED_${workout.rationaleCode}"
        }
        viewModelScope.launch {
            planningDao.upsertPlannedWorkouts(listOf(workout.copy(rationaleCode = nextRationale)))
        }
    }

    fun pushWorkout(workout: PlannedWorkoutEntity) {
        val plan = runCatching { CanonicalWorkoutPlan.fromStepsJson(workout.stepsJson) }.getOrNull() ?: return
        val profile = uiState.value.profile
        viewModelScope.launch {
            when (
                val outcome = container.workoutPushCoordinator.pushWorkout(
                    clientWorkoutId = workout.id,
                    scheduledLocalDate = workout.scheduledLocalDate ?: uiState.value.todayLocalDate,
                    plan = plan,
                    lthrBpm = profile?.lthrBpm,
                    maxHrBpm = profile?.maxHrBpm,
                    plannedWorkoutId = workout.id,
                )
            ) {
                is WorkoutPushOutcome.Pushed -> {
                    _events.emit(PlanEvent.ShowMessage("Pushed '${workout.title}' to Garmin Connect."))
                }
                is WorkoutPushOutcome.PortalUnverifiedNotice -> {
                    _events.emit(PlanEvent.OpenFitExportSheet(plan))
                }
                is WorkoutPushOutcome.AuthRequired -> {
                    _events.emit(PlanEvent.ShowMessage("Garmin connection required (${outcome.reason}). Opening .FIT export."))
                    _events.emit(PlanEvent.OpenFitExportSheet(plan))
                }
                is WorkoutPushOutcome.Failed -> {
                    _events.emit(PlanEvent.ShowMessage("Push failed: ${outcome.reason}"))
                }
            }
        }
    }

    fun openExportSheet(workout: PlannedWorkoutEntity) {
        val plan = runCatching { CanonicalWorkoutPlan.fromStepsJson(workout.stepsJson) }.getOrNull() ?: return
        viewModelScope.launch {
            _events.emit(PlanEvent.OpenFitExportSheet(plan))
        }
    }

    fun computeDefaultTaperAndRecovery(
        distanceM: Int,
        priority: EventPriority,
        bMode: SecondaryBStrategy,
        elevationGainM: Double?,
        sportKey: String,
    ): Pair<Int, Int> {
        val spec = RaceEventSpec(
            id = "preview",
            name = "Preview",
            date = LocalDate.now().plusWeeks(8),
            distance = distanceCategoryForMeters(distanceM),
            priority = priority,
            secondaryStrategy = if (priority == EventPriority.SECONDARY_B) bMode else null,
            isTrailOrHilly = sportKey == "TRAIL_RUN" || (elevationGainM ?: 0.0) >= 300.0,
            elevationGainMeters = elevationGainM ?: 0.0,
        )
        return TaperEngine.resolveTaperAndRecoveryDays(spec)
    }

    fun previewCollisions(draft: RaceEventDraft): List<EventCollisionWarning> {
        val draftDate = runCatching { LocalDate.parse(draft.eventDateLocal) }.getOrNull() ?: return emptyList()
        val draftSpec = RaceEventSpec(
            id = draft.id ?: "draft-event",
            name = draft.name.ifBlank { "New Event" },
            date = draftDate,
            distance = distanceCategoryForMeters(draft.distanceM),
            priority = draft.priority,
            secondaryStrategy = if (draft.priority == EventPriority.SECONDARY_B) draft.bMode else null,
            isTrailOrHilly = draft.sportKey == "TRAIL_RUN" || (draft.elevationGainM ?: 0.0) >= 300.0,
            elevationGainMeters = draft.elevationGainM ?: 0.0,
        )
        val others = uiState.value.raceEvents
            .filter { it.id != draft.id && it.status == RaceEventStatus.UPCOMING }
            .mapNotNull { it.toEngineSpecOrNull() }
        return TaperEngine.detectCollisions(others + draftSpec)
    }

    fun saveRaceEvent(draft: RaceEventDraft, onSaved: (String) -> Unit = {}) {
        viewModelScope.launch {
            val plan = uiState.value.activePlan ?: ensureActivePlanExists()
            val (compTaper, compRec) = computeDefaultTaperAndRecovery(
                distanceM = draft.distanceM,
                priority = draft.priority,
                bMode = draft.bMode,
                elevationGainM = draft.elevationGainM,
                sportKey = draft.sportKey,
            )
            val eventId = draft.id ?: "race-${UUID.randomUUID().toString().take(8)}"
            val existing = draft.id?.let { planningDao.getRaceEventById(it) }
            val entity = RaceEventEntity(
                id = eventId,
                planId = existing?.planId ?: plan.id,
                name = draft.name.trim().ifBlank { "Target Race" },
                eventDateLocal = draft.eventDateLocal,
                distanceM = draft.distanceM.coerceAtLeast(400),
                elevationGainM = draft.elevationGainM,
                sportKey = draft.sportKey,
                priority = draft.priority.name,
                bMode = if (draft.priority == EventPriority.SECONDARY_B) draft.bMode.name else null,
                goalTimeS = draft.goalTimeS,
                source = existing?.source ?: draft.source,
                garminEventRef = existing?.garminEventRef,
                taperDaysComputed = compTaper,
                taperDaysOverride = draft.taperDaysOverride,
                recoveryDaysComputed = compRec,
                recoveryDaysOverride = draft.recoveryDaysOverride,
                status = existing?.status ?: RaceEventStatus.UPCOMING,
                linkedActivityId = existing?.linkedActivityId,
                postRaceRecalFlag = existing?.postRaceRecalFlag ?: false,
            )

            db.withTransaction {
                planningDao.upsertRaceEvent(entity)
                regenerateBackAnchoredQueueInternal(plan)
            }
            _events.emit(PlanEvent.RaceSaved(eventId))
            _events.emit(PlanEvent.ShowMessage("Saved '${entity.name}' & updated timeline."))
            onSaved(eventId)
        }
    }

    fun deleteRaceEvent(eventId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            val plan = uiState.value.activePlan
            db.withTransaction {
                planningDao.deleteRaceEventById(eventId)
                if (plan != null) {
                    regenerateBackAnchoredQueueInternal(plan)
                }
            }
            _events.emit(PlanEvent.ShowMessage("Removed race event."))
            onDeleted()
        }
    }

    fun linkActivityToRace(eventId: String, activityId: String) {
        viewModelScope.launch {
            val event = planningDao.getRaceEventById(eventId) ?: return@launch
            val isMiniTaperB = event.priority == EventPriority.SECONDARY_B.name &&
                event.bMode == SecondaryBStrategy.MINI_TAPER.name
            val recalFlag = if (isMiniTaperB) {
                TaperEngine.linkSecondaryBPostRaceFit().postRaceRecalFlag == 1
            } else {
                false
            }
            planningDao.upsertRaceEvent(
                event.copy(
                    status = RaceEventStatus.COMPLETED,
                    linkedActivityId = activityId,
                    postRaceRecalFlag = recalFlag,
                ),
            )
            _events.emit(
                PlanEvent.ShowMessage(
                    if (recalFlag) {
                        "Linked run to ${event.name}. Post-race MINI_TAPER VDOT recalibration ready."
                    } else {
                        "Linked run to ${event.name}."
                    },
                ),
            )
        }
    }

    fun applyPostRaceMiniTaperRecalibration(card: PostRaceRecalCardUi) {
        viewModelScope.launch {
            val profile = athleteDao.getProfile() ?: return@launch
            db.withTransaction {
                // Strictly update easyPaceSecPerKm / VDOT projection; NEVER overwrite Garmin LTHR!
                athleteDao.upsertProfile(
                    profile.copy(
                        easyPaceSecPerKm = card.suggestedEasyPaceSecPerKm,
                        updatedUtc = System.currentTimeMillis() / 1000L,
                    ),
                )
                planningDao.upsertRaceEvent(
                    card.event.copy(postRaceRecalFlag = false),
                )
            }
            _events.emit(
                PlanEvent.ShowMessage(
                    String.format(
                        Locale.US,
                        "Updated VDOT %.1f paces (Garmin LTHR unchanged).",
                        card.estimatedVdot,
                    ),
                ),
            )
        }
    }

    fun dismissPostRaceRecalibration(event: RaceEventEntity) {
        viewModelScope.launch {
            planningDao.upsertRaceEvent(event.copy(postRaceRecalFlag = false))
        }
    }

    fun regenerateRollingQueue() {
        viewModelScope.launch {
            val plan = uiState.value.activePlan ?: ensureActivePlanExists()
            db.withTransaction {
                regenerateBackAnchoredQueueInternal(plan)
            }
            _events.emit(PlanEvent.ShowMessage("Regenerated back-anchored rolling cycle queue."))
        }
    }

    fun parseIcsText(icsText: String): List<ParsedIcsEvent> = runCatching {
        IcsEventParser.parse(icsText)
    }.getOrDefault(emptyList())

    fun parseGpxText(gpxXml: String, fallbackName: String): ParsedGpxCourse? = runCatching {
        GpxCourseParser.parse(gpxXml, fallbackName)
    }.getOrNull()

    fun checkGarminEventSync(): GarminEventSyncOutcome {
        return garminEventAdapter.fetchUpcomingRaceEvents()
    }

    fun setNorwegianOptIn(enabled: Boolean) {
        viewModelScope.launch {
            val profile = athleteDao.getProfile() ?: return@launch
            athleteDao.upsertProfile(
                profile.copy(
                    norwegianOptIn = enabled,
                    updatedUtc = System.currentTimeMillis() / 1000L,
                ),
            )
        }
    }

    fun updateTrainingSchedule(
        cycleLengthDays: Int,
        runDaysPerCycle: Int,
        pinnedDayRoles: Map<Int, PinnedDayRole>,
    ) {
        if (cycleLengthDays !in setOf(7, 10, 12, 14)) return
        viewModelScope.launch {
            val profile = athleteDao.getProfile() ?: return@launch
            val pinnedRules = pinnedDayRoles
                .filterValues { it != PinnedDayRole.RUN_FLEX }
                .entries
                .sortedBy { it.key }
                .map { PinnedDayRule(dayIndex = it.key, role = it.value.name) }
            val pinnedJson = Json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(PinnedDayRule.serializer()),
                pinnedRules,
            )
            val updatedProfile = profile.copy(
                microcycleLengthDays = cycleLengthDays,
                runDaysPerCycle = runDaysPerCycle.coerceIn(1, cycleLengthDays),
                pinnedDayRulesJson = pinnedJson,
                updatedUtc = System.currentTimeMillis() / 1000L,
            )
            val plan = uiState.value.activePlan ?: ensureActivePlanExists()
            val updatedPlan = plan.copy(microcycleLengthDays = cycleLengthDays)
            db.withTransaction {
                athleteDao.upsertProfile(updatedProfile)
                planningDao.upsertTrainingPlan(updatedPlan)
                regenerateBackAnchoredQueueInternal(updatedPlan)
            }
            _events.emit(PlanEvent.ShowMessage("Updated ${cycleLengthDays}-day cycle (${runDaysPerCycle} runs) & refreshed queue."))
        }
    }

    private suspend fun ensureActivePlanExists(): TrainingPlanEntity {
        val today = LocalDate.now()
        val profile = athleteDao.getProfile()
        val cycleLen = profile?.microcycleLengthDays ?: 7
        val plan = TrainingPlanEntity(
            id = "plan-${UUID.randomUUID().toString().take(8)}",
            methodId = profile?.activeMethodId ?: CoachingMethod.PYRAMIDAL.name,
            phaseJson = """{"method":"${profile?.activeMethodId ?: "PYRAMIDAL"}"}""",
            startLocalDate = today.toString(),
            endLocalDate = today.plusWeeks(12).toString(),
            microcycleLengthDays = cycleLen,
            isActive = true,
        )
        planningDao.upsertTrainingPlan(plan)
        return plan
    }

    private suspend fun regenerateBackAnchoredQueueInternal(plan: TrainingPlanEntity) {
        val today = LocalDate.now()
        val todayIso = today.toString()
        val profile = athleteDao.getProfile()
        val cycleLen = plan.microcycleLengthDays.takeIf { it in setOf(7, 10, 12, 14) } ?: 7
        val track = if (profile?.personaTrack == PersonaTrack.TIME_GOAL) AthleteTrack.TRACK_B else AthleteTrack.TRACK_A
        val method = runCatching { CoachingMethod.valueOf(plan.methodId) }.getOrDefault(CoachingMethod.PYRAMIDAL)

        val pinnedRules = runCatching {
            Json.decodeFromString<List<PinnedDayRule>>(profile?.pinnedDayRulesJson ?: "[]")
        }.getOrDefault(emptyList()).associateBy { it.dayIndex }

        val templateSlots = (0 until cycleLen).map { offset ->
            val dayNum = offset + 1
            val pinned = pinnedRules[dayNum]?.role
            val isHard = pinned == null && (offset % 3 == 1) && method != CoachingMethod.MAF
            val title = when (pinned) {
                PinnedDayRole.REST.name -> "Pinned Rest"
                PinnedDayRole.CROSS_TRAIN.name -> "Pinned Cross-Train"
                else -> if (isHard) "Quality Session" else if (offset == cycleLen - 2) "Long Aerobic Run" else "Easy Aerobic Base"
            }
            MicrocycleTemplateSlot(
                offsetDaysFromCycleStart = offset,
                isHardSession = isHard,
                title = title,
            )
        }

        val races = planningDao.getUpcomingRaceEvents()
        val specs = races.mapNotNull { it.toEngineSpecOrNull() }
        val maxEventDays = specs.maxOfOrNull { spec ->
            ChronoUnit.DAYS.between(today, spec.date).toInt() + 7
        } ?: 0
        val horizonDays = maxOf(cycleLen * 2, minOf(maxOf(maxEventDays, 21), 56)).toLong()
        val endDate = today.plusDays(horizonDays - 1)

        val anchored = TaperEngine.backAnchorSchedule(
            startDate = today,
            endDate = endDate,
            events = specs,
            cycleLengthDays = cycleLen,
            cycleSlots = templateSlots,
            track = track,
        )

        val basePlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m()
        val qualityPlan = StarterWorkoutLibrary.workoutsForMethod(method)
            .firstOrNull { it.targetBucket.name != "LOW_AER" }
            ?: StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val deloadPolicy = CoachingMethodRouter.resolveDeloadPolicy(
            track = track,
            ageYears = profile?.ageYears ?: 34,
            cycleLengthDays = cycleLen,
        )

        val planStart = runCatching { LocalDate.parse(plan.startLocalDate) }.getOrDefault(today)
        val existingKeptDates = planningDao.getAllWorkoutsForPlan(plan.id)
            .filter { it.status != PlannedWorkoutStatus.QUEUED }
            .mapNotNull { it.scheduledLocalDate }
            .toSet()

        planningDao.deleteQueuedWorkoutsFrom(plan.id, todayIso)

        val newWorkouts = mutableListOf<PlannedWorkoutEntity>()
        anchored.days.forEachIndexed { idx, slot ->
            val dateIso = slot.date.toString()
            if (dateIso in existingKeptDates) return@forEachIndexed
            val elapsed = ChronoUnit.DAYS.between(planStart, slot.date).coerceAtLeast(0L).toInt()
            val cycleIdx = (elapsed / cycleLen) + 1
            val dayInCycle = (elapsed % cycleLen) + 1
            val isDeload = cycleIdx % deloadPolicy.deloadEveryNthCycle == 0
            val pinnedRole = pinnedRules[dayInCycle]?.role

            if (pinnedRole == PinnedDayRole.REST.name && slot.role == ScheduledSlotRole.EASY_OR_AEROBIC) {
                val restPlan = basePlan.copy(title = "Pinned Rest / Mobility 20 min")
                newWorkouts += PlannedWorkoutEntity(
                    id = "${plan.id}-q-$dateIso",
                    planId = plan.id,
                    microcycleIndex = cycleIdx,
                    sequenceOrder = idx + 1,
                    isDeloadCycle = isDeload,
                    phase = WorkoutPhase.BASE,
                    scheduledLocalDate = dateIso,
                    title = restPlan.title,
                    rationaleCode = "PINNED_REST",
                    targetBucket = "LOW_AER",
                    targetSystem = "RECOVERY",
                    stepsJson = restPlan.toStepsJson(),
                    expectedEngineLoad = 0.0,
                    expectedChassisLoad = 0.0,
                    status = PlannedWorkoutStatus.QUEUED,
                )
                return@forEachIndexed
            }

            if (pinnedRole == PinnedDayRole.CROSS_TRAIN.name && slot.role == ScheduledSlotRole.EASY_OR_AEROBIC) {
                val xtPlan = basePlan.copy(sport = "CYCLING", title = "Pinned Low-Impact Cross-Train 40 min")
                newWorkouts += PlannedWorkoutEntity(
                    id = "${plan.id}-q-$dateIso",
                    planId = plan.id,
                    microcycleIndex = cycleIdx,
                    sequenceOrder = idx + 1,
                    isDeloadCycle = isDeload,
                    phase = WorkoutPhase.BUILD,
                    scheduledLocalDate = dateIso,
                    title = xtPlan.title,
                    rationaleCode = "PINNED_CROSS_TRAIN",
                    targetBucket = "LOW_AER",
                    targetSystem = "ENGINE_LOW_IMPACT",
                    stepsJson = xtPlan.toStepsJson(),
                    expectedEngineLoad = 48.0 * slot.volumeMultiplier,
                    expectedChassisLoad = 16.0 * slot.volumeMultiplier,
                    status = PlannedWorkoutStatus.QUEUED,
                )
                return@forEachIndexed
            }

            val phase = when (slot.role) {
                ScheduledSlotRole.PRIMARY_RACE, ScheduledSlotRole.SECONDARY_RACE, ScheduledSlotRole.SOCIAL_RACE -> WorkoutPhase.RACE
                ScheduledSlotRole.TAPER, ScheduledSlotRole.SHAKEOUT -> WorkoutPhase.TAPER
                ScheduledSlotRole.RECOVERY -> WorkoutPhase.POST_RACE_RECOVERY
                ScheduledSlotRole.HARD_QUALITY -> WorkoutPhase.BUILD
                ScheduledSlotRole.EASY_OR_AEROBIC -> WorkoutPhase.BASE
            }

            val chosenPlan = when {
                slot.role == ScheduledSlotRole.HARD_QUALITY -> qualityPlan
                slot.role == ScheduledSlotRole.TAPER || slot.role == ScheduledSlotRole.SHAKEOUT ->
                    basePlan.copy(title = slot.title)
                slot.role == ScheduledSlotRole.PRIMARY_RACE || slot.role == ScheduledSlotRole.SECONDARY_RACE ->
                    basePlan.copy(title = "Race: ${slot.title}")
                else -> basePlan.copy(title = slot.title)
            }

            val mult = slot.volumeMultiplier * (if (isDeload) deloadPolicy.volumeMultiplier else 1.0)
            newWorkouts += PlannedWorkoutEntity(
                id = "${plan.id}-q-$dateIso",
                planId = plan.id,
                microcycleIndex = cycleIdx,
                sequenceOrder = idx + 1,
                isDeloadCycle = isDeload,
                phase = phase,
                scheduledLocalDate = dateIso,
                title = chosenPlan.title,
                rationaleCode = if (slot.trimmedByTaper) "TAPER_TRIMMED" else slot.role.name,
                targetBucket = chosenPlan.targetBucket.name,
                targetSystem = if (slot.isHardSession) "DUAL_THRESHOLD" else "ENGINE_CHASSIS_BALANCED",
                stepsJson = chosenPlan.toStepsJson(),
                expectedEngineLoad = (if (slot.isHardSession) 68.0 else 48.0) * mult,
                expectedChassisLoad = (if (slot.isHardSession) 64.0 else 50.0) * mult,
                status = PlannedWorkoutStatus.QUEUED,
            )
        }
        if (newWorkouts.isNotEmpty()) {
            planningDao.upsertPlannedWorkouts(newWorkouts)
        }
    }

    companion object {
        fun isWorkoutPinned(workout: PlannedWorkoutEntity): Boolean {
            return workout.rationaleCode.startsWith("PINNED") ||
                workout.phase == WorkoutPhase.RACE
        }

        fun distanceCategoryForMeters(distanceM: Int): RaceDistanceCategory = when {
            distanceM <= 7_500 -> RaceDistanceCategory.FIVE_K
            distanceM <= 15_000 -> RaceDistanceCategory.TEN_K
            distanceM <= 30_000 -> RaceDistanceCategory.HALF_MARATHON
            else -> RaceDistanceCategory.MARATHON
        }

        fun testDisplayName(type: FitnessTestType): String = when (type) {
            FitnessTestType.BRONCO -> "Bronco Shuttle (1,200 m)"
            FitnessTestType.TT_5K -> "5 km Time Trial"
            FitnessTestType.RUN_2_4K -> "2.4 km Run (6×400m)"
            FitnessTestType.COOPER_12M -> "Cooper 12-Min Run"
            FitnessTestType.BEEP_20M -> "20 m Beep Test"
            FitnessTestType.MAF_5K -> "MAF 5 km Aerobic Test"
            FitnessTestType.MAGIC_MILE -> "Magic Mile (1,609 m)"
            FitnessTestType.SPRINT_400M -> "400 m Sprint"
            FitnessTestType.TT_1K -> "1 km Time Trial"
        }

        fun buildTestWorkoutPlan(testType: FitnessTestType): CanonicalWorkoutPlan {
            val base = StarterWorkoutLibrary.mafSteadyAerobicBase45m()
            return when (testType) {
                FitnessTestType.MAF_5K -> base.copy(
                    title = "MAF 5 km Aerobic Test",
                    coachingMethod = CoachingMethod.MAF,
                )
                FitnessTestType.TT_5K -> StarterWorkoutLibrary.lthrCruiseIntervals3x8m().copy(
                    title = "5 km Time Trial",
                )
                FitnessTestType.BRONCO -> StarterWorkoutLibrary.polarizedVo2Intervals5x3m().copy(
                    title = "Bronco 1,200 m Shuttle Test",
                )
                FitnessTestType.BEEP_20M -> StarterWorkoutLibrary.polarizedVo2Intervals5x3m().copy(
                    title = "20 m Multi-Stage Beep Test",
                )
                else -> base.copy(title = testDisplayName(testType))
            }
        }

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PlanViewModel(container) as T
                }
            }
    }

    private data class CorePlanInputs(
        val profile: AthleteProfileEntity?,
        val plan: TrainingPlanEntity?,
        val races: List<RaceEventEntity>,
        val workouts: List<PlannedWorkoutEntity>,
        val loadSeries: List<DailyLoadSeriesEntity>,
    )

    private data class SecondaryPlanInputs(
        val tests: List<FitnessTestResultEntity>,
        val schedules: List<TestScheduleEntity>,
        val activities: List<ActivityEntity>,
        val dismissedAdvisory: Boolean,
        val dismissedNudgeTestTypes: Set<String>,
        val isRestReadiness: Boolean,
    )
}

internal fun RaceEventEntity.toEngineSpecOrNull(): RaceEventSpec? {
    val date = runCatching { LocalDate.parse(eventDateLocal) }.getOrNull() ?: return null
    val prio = runCatching { EventPriority.valueOf(priority) }.getOrNull() ?: EventPriority.SOCIAL_C
    val strat = bMode?.let { runCatching { SecondaryBStrategy.valueOf(it) }.getOrNull() }
    return RaceEventSpec(
        id = id,
        name = name,
        date = date,
        distance = PlanViewModel.distanceCategoryForMeters(distanceM),
        priority = prio,
        secondaryStrategy = strat,
        isTrailOrHilly = sportKey == "TRAIL_RUN" || (elevationGainM ?: 0.0) >= 300.0,
        elevationGainMeters = elevationGainM ?: 0.0,
    )
}
