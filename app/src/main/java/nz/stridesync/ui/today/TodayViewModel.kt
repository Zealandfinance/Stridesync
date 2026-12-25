package nz.stridesync.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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
import nz.stridesync.AppContainer
import androidx.room.withTransaction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.coach.PivotAction
import nz.stridesync.engine.coach.SmartQueueContext
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.coach.WorkoutStepType
import nz.stridesync.engine.coach.WorkoutTargetBucket
import nz.stridesync.engine.garmin.LocalDateAnchor
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.ChassisLoadCalculator
import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.load.TrimpSexCoefficient
import nz.stridesync.engine.narrator.AnonymisedCoachSnapshot
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.TaperEngine
import nz.stridesync.sync.WorkoutPushOutcome
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToInt

enum class TrafficVerdict {
    GO,
    STEADY,
    EASY,
    REST,
}

sealed interface TodayEvent {
    data class ShowUndoSnackbar(
        val message: String,
        val undoAction: () -> Unit,
    ) : TodayEvent

    data class ShowMessage(val message: String) : TodayEvent
    data class OpenFitExportSheet(val plan: CanonicalWorkoutPlan) : TodayEvent
}

data class TodayUiState(
    val isLoading: Boolean = true,
    val profile: AthleteProfileEntity? = null,
    val personaTrack: PersonaTrack = PersonaTrack.ENGINE_BUILDER,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val todayLocalDate: String = LocalDate.now().toString(),
    val cycleLabel: String = "Cycle 1 · Day 1/7",
    // Guardrails (Slot 0)
    val pendingMaxHrBpm: Int? = null,
    val currentMaxHrBpm: Int? = null,
    val mismatchState: MismatchState = MismatchState.GREEN_BOTH,
    val illnessInjuryManual: Boolean = false,
    val baselineConfidence: BaselineConfidence = BaselineConfidence.LOW,
    // Post-run within 6h
    val latestRecentActivity: ActivityEntity? = null,
    // Hero Verdict (Slot 1)
    val trafficVerdict: TrafficVerdict = TrafficVerdict.STEADY,
    val trafficHeadline: String = "Steady aerobic day",
    val trackAVerdictSentence: String = "Keep effort conversational and cap heart rate below your easy ceiling.",
    val readinessBand: WellnessReadinessBand = WellnessReadinessBand.READY,
    val readinessScore: Int? = null,
    val trackBVerdictSentence: String = "Both Engine and Chassis are balanced for your planned session.",
    val engineCtl: Double = 0.0,
    val chassisCtl: Double = 0.0,
    val engineTsb: Double = 0.0,
    val chassisTsb: Double = 0.0,
    val acwrEngine: Double? = null,
    val acwrChassis: Double? = null,
    // Today's Session (Slot 2)
    val todaySession: PlannedWorkoutEntity? = null,
    val todayCompletedWorkout: PlannedWorkoutEntity? = null,
    val todayPlan: CanonicalWorkoutPlan? = null,
    val hasAnyActivities: Boolean = false,
    val singleHrCeilingBpm: Int = 145,
    val hrZoneTargetLabel: String = "132–145 bpm",
    val stepPills: List<String> = emptyList(),
    // Mini Race Countdown (Slot 3)
    val nextRace: RaceEventEntity? = null,
    val raceCountdownText: String = "",
    val racePhaseLabel: String = "Base Phase",
    val raceTaperTsbTarget: String = "+8 to +16",
    // Visual Teasers (Slot 4)
    val loadSeries42d: List<DailyLoadSeriesEntity> = emptyList(),
    val mafPaceDeltaCaption: String = "Need >= 2 steady runs for Free Speed trend",
    val lowAer28d: Double = 0.0,
    val highAer28d: Double = 0.0,
    val anaer28d: Double = 0.0,
    // Flashcards (Slot 5)
    val orderedFlashcards: List<InsightFlashcardEntity> = emptyList(),
    // Rolling Queue Preview (Slot 6)
    val upcomingQueue: List<PlannedWorkoutEntity> = emptyList(),
    val projected7dChassisRamp: Double = 0.0,
)

class TodayViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _events = MutableSharedFlow<TodayEvent>()
    val events: SharedFlow<TodayEvent> = _events.asSharedFlow()

    private val _trackALoadExpanded = MutableStateFlow(false)
    val trackALoadExpanded: StateFlow<Boolean> = _trackALoadExpanded

    private val todayIsoFlow = MutableStateFlow(LocalDate.now().toString())
    private val narratedCardsAttempted = mutableSetOf<String>()

    fun refreshTodayDate() {
        val current = LocalDate.now().toString()
        if (todayIsoFlow.value != current) {
            todayIsoFlow.value = current
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val activePlanWorkoutsFlow = container.database.planningAndEventsDao()
        .observeActiveTrainingPlan()
        .flatMapLatest { plan ->
            if (plan == null) flowOf(null to emptyList())
            else container.database.planningAndEventsDao()
                .observePlannedWorkoutsForPlan(plan.id)
                .flatMapLatest { list -> flowOf(plan to list) }
        }

    private val firstCombinedFlow = combine(
        container.database.athleteAndSyncDao().observeProfile(),
        container.database.wellnessAndLoadDao().observeAllLoadSeries(),
        container.database.activityDao().observeActivities(),
        container.database.wellnessAndLoadDao().observeAllWellness(),
    ) { profile, loadSeries, activities, wellness ->
        Quad(profile, loadSeries, activities, wellness)
    }

    val uiState: StateFlow<TodayUiState> = combine(
        firstCombinedFlow,
        activePlanWorkoutsFlow,
        container.database.planningAndEventsDao().observeInsightFlashcards(),
        container.database.planningAndEventsDao().observeUpcomingRaceEvents(),
        todayIsoFlow,
    ) { quad, planPair, flashcards, races, todayIso ->
        buildUiState(
            profile = quad.a,
            loadSeries = quad.b,
            activities = quad.c,
            wellnessList = quad.d,
            planCycleDays = planPair.first?.microcycleLengthDays ?: quad.a?.microcycleLengthDays ?: 7,
            planStartDate = planPair.first?.startLocalDate,
            allWorkouts = planPair.second,
            flashcards = flashcards,
            races = races,
            todayIso = todayIso,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState(isLoading = true),
    )

    init {
        viewModelScope.launch {
            uiState.collect { state ->
                maybeNarrateTopFlashcard(state)
            }
        }
    }

    private suspend fun maybeNarrateTopFlashcard(state: TodayUiState) {
        val profile = state.profile ?: return
        if (!profile.coachNarratorEnabled) return
        val card = state.orderedFlashcards.firstOrNull { !it.dismissed && it.narratorOverrideBody.isNullOrBlank() }
            ?: return
        if (!narratedCardsAttempted.add(card.id)) return

        val creds = container.secretsStore.readCredentials()
        if (creds !is RelayCredentialsState.Connected) return

        val latestSeries = state.loadSeries42d.lastOrNull()
        val prev7Series = state.loadSeries42d.getOrNull((state.loadSeries42d.size - 8).coerceAtLeast(0))
        val cha7dDelta = if (latestSeries != null && prev7Series != null) {
            latestSeries.chassisCtl - prev7Series.chassisCtl
        } else {
            0.0
        }
        val daysToEvent = state.nextRace?.eventDateLocal?.let { dateStr ->
            runCatching {
                ChronoUnit.DAYS.between(LocalDate.parse(state.todayLocalDate), LocalDate.parse(dateStr)).toInt()
            }.getOrNull()
        }
        val snapshot = AnonymisedCoachSnapshot(
            engineTsbEntering = state.engineTsb,
            chassisTsbEntering = state.chassisTsb,
            chassisCtl7dDelta = cha7dDelta,
            daysToNextEvent = daysToEvent,
            engineCtl = state.engineCtl,
            chassisCtl = state.chassisCtl,
        )

        val outcome = container.coachNarrator.generateFlashcardSummary(
            snapshot = snapshot,
            deterministicFallbackText = card.templateBody,
            flashcardId = card.id,
            category = card.category.name,
            personaTrack = if (state.personaTrack == PersonaTrack.ENGINE_BUILDER) "TRACK_A" else "TRACK_B",
            methodId = profile.activeMethodId,
            severity = card.severity.name,
            confidence = state.baselineConfidence.name,
            heatConfounder = state.latestRecentActivity?.heatConfounder ?: false,
            recommendedActionCode = "REVIEW_SESSION",
            enabledOverride = true,
        )
        if (outcome.verification.isAiWorded) {
            container.database.planningAndEventsDao().upsertInsightFlashcards(
                listOf(
                    card.copy(
                        narratorOverrideBody = outcome.verification.finalText,
                        narratorModelTag = outcome.serverReason ?: "relay",
                    ),
                ),
            )
        }
    }

    fun toggleTrackALoadExpanded() {
        _trackALoadExpanded.value = !_trackALoadExpanded.value
    }

    fun resolvePendingMaxHr(acceptNew: Boolean) {
        val profile = uiState.value.profile ?: return
        val pending = profile.pendingMaxHrBpm ?: return
        val nowUtc = System.currentTimeMillis() / 1000L
        val todayIso = LocalDate.now().toString()
        viewModelScope.launch {
            if (acceptNew) {
                container.database.athleteAndSyncDao().upsertProfile(
                    profile.copy(
                        maxHrBpm = pending,
                        pendingMaxHrBpm = null,
                        pendingMaxHrActId = null,
                        updatedUtc = nowUtc,
                    ),
                )
                container.database.athleteAndSyncDao().insertHrZoneHistory(
                    HrZoneHistoryEntity(
                        effectiveFromLocal = todayIso,
                        lthrBpm = profile.lthrBpm,
                        maxHrBpm = pending,
                        restingHrBpm = profile.restingHrBaseline,
                        source = "ATHLETE_CONFIRMED",
                    ),
                )
                container.database.athleteAndSyncDao().markDirtyDate(todayIso)
                container.recomputeCoordinator.recomputeIfDirty()
                _events.emit(TodayEvent.ShowMessage("Max HR updated to $pending bpm."))
            } else {
                container.database.athleteAndSyncDao().upsertProfile(
                    profile.copy(
                        pendingMaxHrBpm = null,
                        pendingMaxHrActId = null,
                        updatedUtc = nowUtc,
                    ),
                )
                _events.emit(TodayEvent.ShowMessage("Kept ${profile.maxHrBpm ?: "--"} bpm Max HR."))
            }
        }
    }

    fun toggleIllnessInjuryFlag() {
        val todayIso = LocalDate.now().toString()
        viewModelScope.launch {
            val existing = container.database.wellnessAndLoadDao().getWellnessForDate(todayIso)
            val nextFlag = !(existing?.illnessInjuryManual ?: false)
            val updated = (existing ?: DailyWellnessEntity(localDate = todayIso)).copy(
                illnessInjuryManual = nextFlag,
                readinessBand = if (nextFlag) WellnessReadinessBand.REST else WellnessReadinessBand.READY,
            )
            container.database.wellnessAndLoadDao().upsertWellness(updated)
            container.database.athleteAndSyncDao().ensureSyncStateRow()
            container.database.athleteAndSyncDao().markDirtyDate(todayIso)
            container.recomputeCoordinator.recomputeIfDirty()
            _events.emit(
                TodayEvent.ShowUndoSnackbar(
                    message = if (nextFlag) "Illness/injury flag set — today pivoted to rest." else "Cleared illness/injury flag.",
                    undoAction = {
                        viewModelScope.launch {
                            container.database.wellnessAndLoadDao().upsertWellness(
                                updated.copy(
                                    illnessInjuryManual = !nextFlag,
                                    readinessBand = existing?.readinessBand ?: WellnessReadinessBand.READY,
                                ),
                            )
                            container.database.athleteAndSyncDao().ensureSyncStateRow()
                            container.database.athleteAndSyncDao().markDirtyDate(todayIso)
                            container.recomputeCoordinator.recomputeIfDirty()
                        }
                    },
                ),
            )
        }
    }

    fun logManualRun(
        title: String,
        sportKey: String,
        durationMinutes: Int,
        distanceKm: Double,
        rpe1To10: Int,
        plannedWorkoutId: String? = null,
    ) {
        val durMin = durationMinutes.coerceIn(5, 600)
        val distM = (distanceKm * 1000.0).coerceAtLeast(0.0)
        val rpe = rpe1To10.coerceIn(1, 10)
        val todayIso = LocalDate.now().toString()
        todayIsoFlow.value = todayIso
        val nowEpoch = System.currentTimeMillis() / 1000L
        val offsetMin = TimeZone.getDefault().getOffset(nowEpoch * 1000L) / 60000
        val localDate = LocalDateAnchor.deriveLocalDateIso(nowEpoch, offsetMin)

        viewModelScope.launch {
            val profile = uiState.value.profile
            val mult = container.database.athleteAndSyncDao().getSportMultiplier(sportKey)
                ?: SportMultiplierSeeds.DEFAULTS.firstOrNull { it.sportKey == sportKey }
                ?: SportMultiplierSeeds.DEFAULTS.first()

            val sexCoeff = when (profile?.sexCoefficientBand ?: SexCoefficientBand.NEUTRAL) {
                SexCoefficientBand.MALE -> TrimpSexCoefficient.MALE
                SexCoefficientBand.FEMALE -> TrimpSexCoefficient.FEMALE
                SexCoefficientBand.NEUTRAL -> TrimpSexCoefficient.NEUTRAL
            }
            val durationS = durMin * 60
            val engineRes = EngineLoadCalculator.calculateFromSummaryOrFallback(
                durationSeconds = durationS.toDouble(),
                avgHrBpm = null,
                restingHrBpm = profile?.restingHrBaseline ?: 55,
                lthrBpm = profile?.lthrBpm,
                maxHrBpm = profile?.maxHrBpm,
                sex = sexCoeff,
                wEngine = mult.engineWeight,
                sessionRpe1To10 = rpe,
            )
            val easySpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it } ?: 3.0
            val gapSpeed = if (distM > 100.0) distM / durationS.toDouble() else easySpeedMps
            val chassisLoad = ChassisLoadCalculator.calculate(
                durationMinutes = durMin.toDouble(),
                wChassis = mult.chassisWeight,
                fSurface = mult.defaultSurfaceFactor,
                gapSpeedMps = gapSpeed,
                easySpeedMps = easySpeedMps,
                elevationGainM = 0.0,
                elevationLossM = 0.0,
            )

            val (lowAer, highAer, anaer) = when {
                rpe <= 5 -> Triple(engineRes.engineLoadRaw, 0.0, 0.0)
                rpe <= 8 -> Triple(0.0, engineRes.engineLoadRaw, 0.0)
                else -> Triple(0.0, 0.0, engineRes.engineLoadRaw)
            }
            val avgPace = if (distM > 10.0) durationS.toDouble() / (distM / 1000.0) else null
            val activityId = "manual-${UUID.randomUUID().toString().take(8)}"
            val entity = ActivityEntity(
                id = activityId,
                sourcePriority = 4, // MANUAL_ENTRY
                sportKey = sportKey,
                startEpochUtc = nowEpoch,
                utcOffsetMinutes = offsetMin,
                localDate = localDate,
                durationActiveS = durationS,
                durationElapsedS = durationS,
                distanceM = distM,
                avgPaceSecPerKm = avgPace,
                hasStreams = false,
                loadQuality = LoadQuality.LOW_CONF,
                engineLoadRaw = engineRes.engineLoadRaw,
                chassisLoad = chassisLoad,
                lowAerLoad = lowAer,
                highAerLoad = highAer,
                anaerLoad = anaer,
            )

            val targetWorkout = plannedWorkoutId?.let { id ->
                container.database.planningAndEventsDao().getPlannedWorkoutById(id)
            }

            container.database.withTransaction {
                container.database.activityDao().upsertActivity(entity)
                if (targetWorkout != null) {
                    container.database.planningAndEventsDao().upsertPlannedWorkouts(
                        listOf(
                            targetWorkout.copy(
                                status = PlannedWorkoutStatus.COMPLETED,
                                linkedActivityId = activityId,
                            ),
                        ),
                    )
                }
                container.database.athleteAndSyncDao().ensureSyncStateRow()
                container.database.athleteAndSyncDao().markDirtyDate(localDate)
            }
            container.recomputeCoordinator.recomputeIfDirty()

            _events.emit(
                TodayEvent.ShowUndoSnackbar(
                    message = "Logged '$title' (${durMin} min · Engine +${engineRes.engineLoadRaw.roundToInt()}).",
                    undoAction = {
                        viewModelScope.launch {
                            container.database.withTransaction {
                                container.database.activityDao().deleteActivityById(activityId)
                                if (targetWorkout != null) {
                                    container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(targetWorkout))
                                }
                                container.database.athleteAndSyncDao().ensureSyncStateRow()
                                container.database.athleteAndSyncDao().markDirtyDate(localDate)
                            }
                            container.recomputeCoordinator.recomputeIfDirty()
                        }
                    },
                ),
            )
        }
    }

    fun pushTodaySession() {
        val state = uiState.value
        val workout = state.todaySession ?: return
        val plan = state.todayPlan ?: return
        val profile = state.profile
        viewModelScope.launch {
            val outcome = container.workoutPushCoordinator.pushWorkout(
                clientWorkoutId = workout.id,
                scheduledLocalDate = workout.scheduledLocalDate ?: state.todayLocalDate,
                plan = plan,
                lthrBpm = profile?.lthrBpm,
                maxHrBpm = profile?.maxHrBpm,
                plannedWorkoutId = workout.id,
            )
            when (outcome) {
                is WorkoutPushOutcome.Pushed -> {
                    _events.emit(TodayEvent.ShowMessage("Pushed '${workout.title}' to Garmin Connect."))
                }
                is WorkoutPushOutcome.PortalUnverifiedNotice -> {
                    _events.emit(TodayEvent.OpenFitExportSheet(plan))
                }
                is WorkoutPushOutcome.AuthRequired -> {
                    _events.emit(TodayEvent.ShowMessage("Garmin connection required (${outcome.reason}). Opening .FIT export."))
                    _events.emit(TodayEvent.OpenFitExportSheet(plan))
                }
                is WorkoutPushOutcome.Failed -> {
                    _events.emit(TodayEvent.ShowMessage("Push failed: ${outcome.reason}"))
                }
            }
        }
    }

    fun exportTodaySessionFit() {
        val plan = uiState.value.todayPlan ?: return
        viewModelScope.launch {
            _events.emit(TodayEvent.OpenFitExportSheet(plan))
        }
    }

    fun pivotTodaySession(manualToCrossTrain: Boolean = false) {
        val state = uiState.value
        val workout = state.todaySession ?: return
        val previous = workout.copy()
        val decision = CoachingMethodRouter.evaluateSmartQueuePivot(
            SmartQueueContext(
                plannedSessionTitle = workout.title,
                plannedIsQuality = workout.targetBucket != "LOW_AER",
                plannedIsLongRun = workout.title.contains("Long", ignoreCase = true),
                plannedDurationMinutes = 45,
                manualIllnessOrInjury = state.illnessInjuryManual,
                mismatchState = state.mismatchState,
            ),
        )
        val newTitle: String
        val newPlan: CanonicalWorkoutPlan
        val reasonCode: String
        val engLoad: Double
        val chaLoad: Double

        if (manualToCrossTrain || decision.action == PivotAction.LOW_IMPACT_CROSS_TRAIN_OR_FLAT_Z1_Z2) {
            newTitle = "Easy Cross-Train / Flat Z1-Z2 (${decision.adjustedDurationMinutes.coerceAtLeast(30)} min)"
            newPlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m().copy(
                sport = "CYCLING",
                title = newTitle,
            )
            reasonCode = PivotAction.LOW_IMPACT_CROSS_TRAIN_OR_FLAT_Z1_Z2.name
            engLoad = 42.0
            chaLoad = 18.0
        } else if (decision.action == PivotAction.REST_OR_EASY_WALK) {
            newTitle = "Rest / Easy Walk 20 min"
            newPlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m().copy(title = newTitle)
            reasonCode = PivotAction.REST_OR_EASY_WALK.name
            engLoad = 12.0
            chaLoad = 10.0
        } else {
            newTitle = "Easy Z2 Base (${decision.adjustedDurationMinutes.coerceAtMost(40)} min)"
            newPlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m().copy(title = newTitle)
            reasonCode = PivotAction.Z2_BASE_CAPPED_40M.name
            engLoad = 38.0
            chaLoad = 38.0
        }

        val updated = workout.copy(
            title = newTitle,
            targetBucket = WorkoutTargetBucket.LOW_AER.name,
            stepsJson = newPlan.toStepsJson(),
            expectedEngineLoad = engLoad,
            expectedChassisLoad = chaLoad,
            status = PlannedWorkoutStatus.PIVOTED,
            pivotedFromId = workout.id,
            pivotReasonCode = reasonCode,
        )

        viewModelScope.launch {
            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(updated))
            _events.emit(
                TodayEvent.ShowUndoSnackbar(
                    message = "Pivoted to $newTitle",
                    undoAction = {
                        viewModelScope.launch {
                            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(previous))
                        }
                    },
                ),
            )
        }
    }

    fun skipTodaySession() {
        val workout = uiState.value.todaySession ?: return
        val previous = workout.copy()
        val skipped = workout.copy(status = PlannedWorkoutStatus.SKIPPED)
        viewModelScope.launch {
            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(skipped))
            _events.emit(
                TodayEvent.ShowUndoSnackbar(
                    message = "Skipped '${workout.title}'",
                    undoAction = {
                        viewModelScope.launch {
                            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(previous))
                        }
                    },
                ),
            )
        }
    }

    fun moveQueueSession(workoutId: String, direction: Int) {
        val queue = uiState.value.upcomingQueue
        val idx = queue.indexOfFirst { it.id == workoutId }
        val targetIdx = idx + direction
        if (idx < 0 || targetIdx !in queue.indices) return
        val a = queue[idx]
        val b = queue[targetIdx]
        if (a.rationaleCode.startsWith("PINNED") || b.rationaleCode.startsWith("PINNED")) {
            viewModelScope.launch {
                _events.emit(TodayEvent.ShowMessage("Pinned rest/cross-train slots stay locked."))
            }
            return
        }
        val updatedA = a.copy(
            scheduledLocalDate = b.scheduledLocalDate,
            sequenceOrder = b.sequenceOrder,
        )
        val updatedB = b.copy(
            scheduledLocalDate = a.scheduledLocalDate,
            sequenceOrder = a.sequenceOrder,
        )
        viewModelScope.launch {
            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(updatedA, updatedB))
        }
    }

    fun dismissFlashcard(card: InsightFlashcardEntity) {
        viewModelScope.launch {
            container.database.planningAndEventsDao().setFlashcardDismissed(card.id, true)
            _events.emit(
                TodayEvent.ShowUndoSnackbar(
                    message = "Dismissed '${card.templateHeadline}'",
                    undoAction = {
                        viewModelScope.launch {
                            container.database.planningAndEventsDao().setFlashcardDismissed(card.id, false)
                        }
                    },
                ),
            )
        }
    }

    private fun buildUiState(
        profile: AthleteProfileEntity?,
        loadSeries: List<DailyLoadSeriesEntity>,
        activities: List<ActivityEntity>,
        wellnessList: List<DailyWellnessEntity>,
        planCycleDays: Int,
        planStartDate: String?,
        allWorkouts: List<PlannedWorkoutEntity>,
        flashcards: List<InsightFlashcardEntity>,
        races: List<RaceEventEntity>,
        todayIso: String,
    ): TodayUiState {
        val track = profile?.personaTrack ?: PersonaTrack.ENGINE_BUILDER
        val units = profile?.unitSystem ?: UnitSystem.METRIC
        val todayDate = LocalDate.parse(todayIso)
        val nowEpoch = System.currentTimeMillis() / 1000L

        val cycleLen = planCycleDays.coerceIn(7, 14)
        val startDate = planStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: todayDate
        val elapsed = ChronoUnit.DAYS.between(startDate, todayDate).coerceAtLeast(0L).toInt()
        val cycleNum = (elapsed / cycleLen) + 1
        val dayInCycle = (elapsed % cycleLen) + 1
        val cycleLabel = "Cycle $cycleNum · Day $dayInCycle/$cycleLen"

        val latestSeries = loadSeries.lastOrNull()
        val todayWellness = wellnessList.firstOrNull { it.localDate == todayIso }
        val illnessFlag = todayWellness?.illnessInjuryManual ?: false

        val mismatch = latestSeries?.mismatchState?.let {
            runCatching { MismatchState.valueOf(it) }.getOrNull()
        } ?: MismatchState.GREEN_BOTH

        val baselineConf = latestSeries?.baselineConfidence ?: BaselineConfidence.LOW
        val engCtl = latestSeries?.engineCtl ?: (profile?.seededCtlEstimate ?: 0.0)
        val chaCtl = latestSeries?.chassisCtl ?: 0.0
        val engTsb = latestSeries?.engineTsbEntering ?: 0.0
        val chaTsb = latestSeries?.chassisTsbEntering ?: 0.0
        val acwrEng = if (engCtl < 15.0) null else latestSeries?.acwrEngine
        val acwrCha = if (chaCtl < 15.0) null else latestSeries?.acwrChassis

        val mafCeiling = CoachingMethodRouter.mafCeilingBpm(
            ageYears = profile?.ageYears ?: 34,
            modifier = MafModifier.entries.minByOrNull {
                kotlin.math.abs(it.bpmOffset - (profile?.mafModifier ?: 0))
            } ?: MafModifier.STEADY_HEALTHY,
        )

        val hrRes = HrZoneResolver.resolve(
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            restingHrBpm = profile?.restingHrBaseline,
        )
        val z2Band = hrRes.zones.getOrNull(1)
        val easyUpper = z2Band?.maxBpmInclusive ?: mafCeiling
        val easyLower = z2Band?.minBpmInclusive ?: (easyUpper - 14)

        val latestActivity = activities.firstOrNull()
        val recentActivity = latestActivity?.takeIf { act ->
            val endedAt = act.startEpochUtc + act.durationElapsedS
            val ageSec = nowEpoch - endedAt
            ageSec in 0..(6 * 3600)
        }

        // Traffic verdict & readiness
        val (trafficVerdict, trafficHeadline, trackASentence) = when {
            illnessFlag || mismatch == MismatchState.BOTH_OVERREACHED -> Triple(
                TrafficVerdict.REST,
                "Rest or easy walk today",
                "Recovery signals are strained. Take a full rest day or a gentle 20-minute walk.",
            )
            mismatch == MismatchState.CHASSIS_BOTTLENECK -> Triple(
                TrafficVerdict.EASY,
                "Easy flat or cross-train",
                "Your legs are carrying extra impact. Keep effort flat below $easyUpper bpm or cross-train.",
            )
            mismatch == MismatchState.ENGINE_BOTTLENECK -> Triple(
                TrafficVerdict.EASY,
                "Keep it short & easy",
                "Cardio fatigue is elevated. Cap today at 40 minutes below $easyUpper bpm.",
            )
            engTsb >= 2.0 && chaTsb >= -5.0 -> Triple(
                TrafficVerdict.GO,
                "Green light to run",
                "Fresh legs and steady heart rate. Enjoy your planned session under $easyUpper bpm.",
            )
            else -> Triple(
                TrafficVerdict.STEADY,
                "Steady aerobic build",
                "Stay relaxed and conversational — hold effort at or below $easyUpper bpm.",
            )
        }

        val readinessBand = when {
            illnessFlag || mismatch == MismatchState.BOTH_OVERREACHED -> WellnessReadinessBand.REST
            mismatch == MismatchState.CHASSIS_BOTTLENECK || mismatch == MismatchState.ENGINE_BOTTLENECK ->
                WellnessReadinessBand.CAUTION
            else -> todayWellness?.readinessBand ?: WellnessReadinessBand.READY
        }

        val trackBSentence = when {
            illnessFlag -> "Illness/injury flag active — deferring quality and protecting recovery."
            mismatch == MismatchState.BOTH_OVERREACHED ->
                "Both Engine (${UnitFormatter.formatSignedDelta(engTsb, decimals = 1)}) and Chassis (${UnitFormatter.formatSignedDelta(chaTsb, decimals = 1)}) overreached — rest or walk only."
            mismatch == MismatchState.CHASSIS_BOTTLENECK ->
                "Chassis strain (${UnitFormatter.formatSignedDelta(chaTsb, decimals = 1)}) outpacing Engine (${UnitFormatter.formatSignedDelta(engTsb, decimals = 1)}) — protect tendons with low-impact or flat Z1-Z2."
            mismatch == MismatchState.ENGINE_BOTTLENECK ->
                "Engine fatigued (${UnitFormatter.formatSignedDelta(engTsb, decimals = 1)}) while Chassis is sound — cap session to Z2 base."
            else -> "Dual systems balanced. Execute planned ${profile?.activeMethodId ?: "PYRAMIDAL"} progression."
        }

        // Active today session & queue
        val activeWorkouts = allWorkouts.filter {
            it.status == PlannedWorkoutStatus.QUEUED ||
                it.status == PlannedWorkoutStatus.PUSHED ||
                it.status == PlannedWorkoutStatus.PIVOTED
        }
        val todayCompletedWorkout = allWorkouts.firstOrNull {
            it.scheduledLocalDate == todayIso && it.status == PlannedWorkoutStatus.COMPLETED
        }
        val todaySkippedWorkout = allWorkouts.firstOrNull {
            it.scheduledLocalDate == todayIso && it.status == PlannedWorkoutStatus.SKIPPED
        }
        val todaySession = activeWorkouts.firstOrNull { it.scheduledLocalDate == todayIso }
            ?: if (todayCompletedWorkout == null && todaySkippedWorkout == null) {
                activeWorkouts.firstOrNull { it.scheduledLocalDate == null }
            } else null

        val parsedPlan = todaySession?.let {
            runCatching { CanonicalWorkoutPlan.fromStepsJson(it.stepsJson) }.getOrNull()
        }
        val stepPills = parsedPlan?.let { buildStepPills(it) }.orEmpty()

        val upcomingQueue = activeWorkouts
            .filter {
                val scheduled = it.scheduledLocalDate
                it.id != todaySession?.id && (scheduled == null || scheduled >= todayIso)
            }
            .take(5)
        val next7dChassisLoad = upcomingQueue.take(4).sumOf { it.expectedChassisLoad }
        val projected7dRamp = (next7dChassisLoad / 7.0 - chaCtl) * (7.0 / 28.0)

        // Race Countdown
        val nextRace = races.firstOrNull()
        val countdown = nextRace?.let { UnitFormatter.formatCountdown(it.eventDateLocal, todayDate) } ?: ""
        val racePhase = nextRace?.let { race ->
            val daysToRace = ChronoUnit.DAYS.between(todayDate, LocalDate.parse(race.eventDateLocal)).toInt()
            val taperDays = race.taperDaysOverride ?: race.taperDaysComputed
            when {
                daysToRace <= 0 -> "RACE DAY"
                daysToRace <= taperDays -> "TAPER"
                daysToRace <= taperDays + 21 -> "PEAK"
                daysToRace <= taperDays + 49 -> "BUILD"
                else -> "BASE"
            }
        } ?: (todaySession?.phase?.name ?: "BASE")

        val taperBand = nextRace?.let { race ->
            val distCat = RaceDistanceCategory.entries.minByOrNull {
                kotlin.math.abs(it.distanceMeters - race.distanceM)
            } ?: RaceDistanceCategory.HALF_MARATHON
            val band = TaperEngine.raceMorningTargetBand(
                distance = distCat,
                engineCtl = engCtl,
            )
            val engRange = band.engineTsbRange
            if (engRange != null && !band.suppressTsbChase && race.priority == "PRIMARY_A") {
                "Race TSB +${engRange.start.roundToInt()}..+${engRange.endInclusive.roundToInt()}"
            } else {
                "Feel priority · steady taper"
            }
        } ?: "General Fitness"

        // MAF Free Speed Sparkline caption
        val mafPoints = loadSeries.mapNotNull { it.mafPaceSecPerKm }
        val mafCaption = if (mafPoints.size >= 2) {
            val deltaSec = mafPoints.first() - mafPoints.last()
            val absSec = kotlin.math.abs(deltaSec).roundToInt()
            if (deltaSec >= 1.0) {
                "$absSec s/km faster at $mafCeiling bpm"
            } else if (deltaSec <= -1.0) {
                "$absSec s/km slower at $mafCeiling bpm"
            } else {
                "Holding steady at $mafCeiling bpm"
            }
        } else {
            "Log >= 2 steady easy runs to unlock Free Speed trend"
        }

        // Persona-ordered flashcards (Track A leads MYTH/MAF/PIVOT; Track B leads MISMATCH/DECOUPLING/DYNAMICS)
        val priorityOrder = if (track == PersonaTrack.ENGINE_BUILDER) {
            listOf(
                InsightCategory.MYTH,
                InsightCategory.MAF,
                InsightCategory.PIVOT,
                InsightCategory.DECOUPLING,
                InsightCategory.MISMATCH,
                InsightCategory.DYNAMICS,
            )
        } else {
            listOf(
                InsightCategory.MISMATCH,
                InsightCategory.DECOUPLING,
                InsightCategory.DYNAMICS,
                InsightCategory.PIVOT,
                InsightCategory.MAF,
                InsightCategory.MYTH,
            )
        }
        val orderedFlashcards = flashcards
            .filter { !it.dismissed }
            .sortedBy { card ->
                val idx = priorityOrder.indexOf(card.category)
                if (idx >= 0) idx else Int.MAX_VALUE
            }

        return TodayUiState(
            isLoading = false,
            profile = profile,
            personaTrack = track,
            unitSystem = units,
            todayLocalDate = todayIso,
            cycleLabel = cycleLabel,
            pendingMaxHrBpm = profile?.pendingMaxHrBpm,
            currentMaxHrBpm = profile?.maxHrBpm,
            mismatchState = mismatch,
            illnessInjuryManual = illnessFlag,
            baselineConfidence = baselineConf,
            latestRecentActivity = recentActivity,
            trafficVerdict = trafficVerdict,
            trafficHeadline = trafficHeadline,
            trackAVerdictSentence = trackASentence,
            readinessBand = readinessBand,
            readinessScore = todayWellness?.readinessComposite ?: todayWellness?.garminReadiness,
            trackBVerdictSentence = trackBSentence,
            engineCtl = engCtl,
            chassisCtl = chaCtl,
            engineTsb = engTsb,
            chassisTsb = chaTsb,
            acwrEngine = acwrEng,
            acwrChassis = acwrCha,
            todaySession = todaySession,
            todayCompletedWorkout = todayCompletedWorkout,
            todayPlan = parsedPlan,
            hasAnyActivities = activities.isNotEmpty(),
            singleHrCeilingBpm = easyUpper,
            hrZoneTargetLabel = "$easyLower–$easyUpper bpm",
            stepPills = stepPills,
            nextRace = nextRace,
            raceCountdownText = countdown,
            racePhaseLabel = racePhase,
            raceTaperTsbTarget = taperBand,
            loadSeries42d = loadSeries.takeLast(42),
            mafPaceDeltaCaption = mafCaption,
            lowAer28d = latestSeries?.lowAer28d ?: 0.0,
            highAer28d = latestSeries?.highAer28d ?: 0.0,
            anaer28d = latestSeries?.anaer28d ?: 0.0,
            orderedFlashcards = orderedFlashcards,
            upcomingQueue = upcomingQueue,
            projected7dChassisRamp = projected7dRamp.coerceIn(-10.0, 12.0),
        )
    }

    private fun buildStepPills(plan: CanonicalWorkoutPlan): List<String> {
        return plan.steps.map { step ->
            when (step.type) {
                WorkoutStepType.WARMUP -> "WU ${(step.endValue ?: 600) / 60}m"
                WorkoutStepType.COOLDOWN -> "CD ${(step.endValue ?: 300) / 60}m"
                WorkoutStepType.REPEAT -> {
                    val main = step.children.firstOrNull()
                    val durLabel = if (main?.endCondition?.name == "DISTANCE_M") {
                        "${main.endValue ?: 200}m"
                    } else {
                        "${((main?.endValue ?: 180) / 60)}m"
                    }
                    val targetLabel = if (main?.lowPct != null && main.highPct != null) {
                        "@ ${main.lowPct}–${main.highPct}%"
                    } else {
                        main?.targetType?.name?.removePrefix("PACE_") ?: ""
                    }
                    "${step.iterations ?: 1}×$durLabel $targetLabel".trim()
                }
                else -> {
                    val min = ((step.endValue ?: 1800) / 60)
                    val target = if (step.lowPct != null && step.highPct != null) {
                        "@ ${step.lowPct}–${step.highPct}% LTHR"
                    } else {
                        ""
                    }
                    "Main ${min}m $target".trim()
                }
            }
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TodayViewModel(container) as T
                }
            }
    }
}
