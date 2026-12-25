package nz.stridesync.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import nz.stridesync.AppContainer
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.tests.DatePrecision
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.engine.tests.PbDistanceBucket
import nz.stridesync.engine.tests.PbStatus
import nz.stridesync.engine.tests.PersonalRecordEntry
import nz.stridesync.engine.tests.PersonalRecordGate
import nz.stridesync.engine.tests.SafetyGateDecision
import nz.stridesync.sync.WorkoutPushOutcome
import nz.stridesync.ui.plan.PlanViewModel
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

data class LifetimeHeroUi(
    val key: PersonalRecordKey,
    val title: String,
    val best: PersonalRecordEntity?,
    val formattedValue: String,
    val entryCount: Int,
)

data class DistancePbCardUi(
    val key: PersonalRecordKey,
    val customDistanceM: Double? = null,
    val label: String,
    val distanceMeters: Double,
    val allTimeBest: PersonalRecordEntity?,
    val officialBest: PersonalRecordEntity?,
    val trainingBest: PersonalRecordEntity?,
    val last12MoBest: PersonalRecordEntity?,
    val confirmedCount: Int,
)

data class FitnessTestCardUi(
    val testType: FitnessTestType,
    val title: String,
    val protocolSummary: String,
    val latestResult: FitnessTestResultEntity?,
    val priorResult: FitnessTestResultEntity?,
    val deltaSummary: String?,
    val schedule: TestScheduleEntity?,
    val safetyGate: SafetyGateDecision,
    val isTrackAHero: Boolean = false,
)

sealed interface RecordsEvent {
    data class ShowMessage(val message: String) : RecordsEvent
    data class OpenFitExportSheet(val plan: CanonicalWorkoutPlan) : RecordsEvent
}

data class RecordsAndTestsUiState(
    val isLoading: Boolean = true,
    val profile: AthleteProfileEntity? = null,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val mismatchState: MismatchState = MismatchState.GREEN_BOTH,
    val isRestBand: Boolean = false,
    val pendingCandidates: List<PersonalRecordEntity> = emptyList(),
    val lifetimeHeroes: List<LifetimeHeroUi> = emptyList(),
    val distancePbs: List<DistancePbCardUi> = emptyList(),
    val allConfirmedRecords: List<PersonalRecordEntity> = emptyList(),
    val fitnessTests: List<FitnessTestCardUi> = emptyList(),
    val allTestResults: List<FitnessTestResultEntity> = emptyList(),
    val recentActivities: List<ActivityEntity> = emptyList(),
)

class RecordsAndTestsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val db = container.database
    private val testsDao = db.testsAndRecordsDao()
    private val athleteDao = db.athleteAndSyncDao()
    private val activityDao = db.activityDao()
    private val wellnessDao = db.wellnessAndLoadDao()
    private val planningDao = db.planningAndEventsDao()

    private val _events = MutableSharedFlow<RecordsEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<RecordsEvent> = _events.asSharedFlow()

    private val coreFlow = combine(
        athleteDao.observeProfile(),
        testsDao.observeAllPersonalRecords(),
        testsDao.observeAllFitnessTests(),
        testsDao.observeAllTestSchedules(),
    ) { profile, records, tests, schedules ->
        RecordsCoreInputs(profile, records, tests, schedules)
    }

    private val auxFlow = combine(
        activityDao.observeActivities(),
        wellnessDao.observeAllLoadSeries(),
        wellnessDao.observeWellnessForDate(LocalDate.now().toString()),
    ) { activities, loadSeries, todayWellness ->
        RecordsAuxInputs(activities, loadSeries, todayWellness)
    }

    val uiState: StateFlow<RecordsAndTestsUiState> = combine(
        coreFlow,
        auxFlow,
    ) { core, aux ->
        buildUiState(core, aux)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RecordsAndTestsUiState(isLoading = true),
    )

    private fun buildUiState(core: RecordsCoreInputs, aux: RecordsAuxInputs): RecordsAndTestsUiState {
        val units = core.profile?.unitSystem ?: UnitSystem.METRIC
        val today = LocalDate.now()
        val refEpochDay = today.toEpochDay()
        val latestSeries = aux.loadSeries.lastOrNull()
        val mismatch = latestSeries?.mismatchState?.let {
            runCatching { MismatchState.valueOf(it) }.getOrNull()
        } ?: MismatchState.GREEN_BOTH
        val todayWellness = aux.todayWellness
        val isRestBand = todayWellness?.readinessBand?.name == "REST" ||
            (todayWellness?.illnessInjuryManual == true)

        val candidates = core.records
            .filter { it.status == PersonalRecordStatus.CANDIDATE }
            .sortedByDescending { it.sortEpochUtc }

        val confirmed = core.records.filter {
            it.status == PersonalRecordStatus.CONFIRMED && !it.isGpsSuspect
        }

        val heroes = LIFETIME_KEYS.map { key ->
            val matching = confirmed.filter { it.recordKey == key }
            val best = matching.maxByOrNull { it.valueNumeric }
            LifetimeHeroUi(
                key = key,
                title = recordKeyDisplayName(key),
                best = best,
                formattedValue = best?.let { formatRecordValue(key, it.valueNumeric, units) } ?: "--",
                entryCount = matching.size,
            )
        }

        val distanceCards = mutableListOf<DistancePbCardUi>()
        for (key in STANDARD_DISTANCE_KEYS) {
            val matching = confirmed.filter { it.recordKey == key }
            distanceCards += buildDistanceCard(
                key = key,
                customDistanceM = null,
                label = recordKeyDisplayName(key),
                distanceMeters = distanceMetersForKey(key) ?: 0.0,
                matching = matching,
                refEpochDay = refEpochDay,
            )
        }

        // Group any CUSTOM distance records by rounded customDistanceM
        val customGroups = confirmed
            .filter { it.recordKey == PersonalRecordKey.CUSTOM && (it.customDistanceM ?: 0.0) > 0.0 }
            .groupBy { ((it.customDistanceM ?: 0.0)).roundToInt() }
        for ((distInt, rows) in customGroups.entries.sortedBy { it.key }) {
            distanceCards += buildDistanceCard(
                key = PersonalRecordKey.CUSTOM,
                customDistanceM = distInt.toDouble(),
                label = UnitFormatter.formatDistance(distInt.toDouble(), units),
                distanceMeters = distInt.toDouble(),
                matching = rows,
                refEpochDay = refEpochDay,
            )
        }

        val testCards = FitnessTestType.entries.map { testType ->
            val byType = core.tests.filter { it.testType == testType.name }
                .sortedByDescending { it.performedLocalDate }
            val latest = byType.getOrNull(0)
            val prior = byType.getOrNull(1)
            val delta = computeTestDelta(testType, latest, prior)
            val schedule = core.schedules.firstOrNull { it.testType == testType.name }
            val safety = FitnessTestsCalculator.evaluateSafetyGate(
                testType = testType,
                mismatchState = mismatch,
                isRestReadinessBand = isRestBand,
            )
            FitnessTestCardUi(
                testType = testType,
                title = PlanViewModel.testDisplayName(testType),
                protocolSummary = testProtocolSummary(testType),
                latestResult = latest,
                priorResult = prior,
                deltaSummary = delta,
                schedule = schedule,
                safetyGate = safety,
                isTrackAHero = testType == FitnessTestType.MAF_5K,
            )
        }

        return RecordsAndTestsUiState(
            isLoading = false,
            profile = core.profile,
            unitSystem = units,
            mismatchState = mismatch,
            isRestBand = isRestBand,
            pendingCandidates = candidates,
            lifetimeHeroes = heroes,
            distancePbs = distanceCards,
            allConfirmedRecords = confirmed,
            fitnessTests = testCards,
            allTestResults = core.tests,
            recentActivities = aux.activities.take(15),
        )
    }

    private fun buildDistanceCard(
        key: PersonalRecordKey,
        customDistanceM: Double?,
        label: String,
        distanceMeters: Double,
        matching: List<PersonalRecordEntity>,
        refEpochDay: Long,
    ): DistancePbCardUi {
        val allTimeBest = matching.minByOrNull { it.valueNumeric }
        val officialBest = matching
            .filter { it.entryKind == PersonalRecordEntryKind.OFFICIAL_RACE }
            .minByOrNull { it.valueNumeric }
        val trainingBest = matching
            .filter { it.entryKind == PersonalRecordEntryKind.TRAINING_SEGMENT }
            .minByOrNull { it.valueNumeric }

        val gateEntries = matching.map { it.toEngineRecordEntry(distanceMeters) }
        val eligible12mIds = PersonalRecordGate.filterLast12MonthsBest(
            records = gateEntries,
            referenceEpochDay = refEpochDay,
        ).map { it.id }.toSet()
        val last12MoBest = matching
            .filter { it.id in eligible12mIds }
            .minByOrNull { it.valueNumeric }

        return DistancePbCardUi(
            key = key,
            customDistanceM = customDistanceM,
            label = label,
            distanceMeters = distanceMeters,
            allTimeBest = allTimeBest,
            officialBest = officialBest,
            trainingBest = trainingBest,
            last12MoBest = last12MoBest,
            confirmedCount = matching.size,
        )
    }

    fun acceptCandidatePb(record: PersonalRecordEntity) {
        viewModelScope.launch {
            db.withTransaction {
                testsDao.clearAnchorForRecordKey(record.recordKey)
                testsDao.upsertPersonalRecord(
                    record.copy(
                        status = PersonalRecordStatus.CONFIRMED,
                        isGpsSuspect = false,
                        isCurrentAnchor = true,
                    ),
                )
            }
            _events.emit(RecordsEvent.ShowMessage("Confirmed ${recordKeyDisplayName(record.recordKey)} PB."))
        }
    }

    fun keepCandidateAsTrainingBest(record: PersonalRecordEntity) {
        viewModelScope.launch {
            testsDao.upsertPersonalRecord(
                record.copy(
                    status = PersonalRecordStatus.CONFIRMED,
                    entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                    isGpsSuspect = false,
                    isCurrentAnchor = false,
                ),
            )
            _events.emit(RecordsEvent.ShowMessage("Saved as Training Segment Best only."))
        }
    }

    fun ignoreCandidatePb(record: PersonalRecordEntity) {
        viewModelScope.launch {
            testsDao.upsertPersonalRecord(
                record.copy(
                    status = PersonalRecordStatus.IGNORED,
                    isCurrentAnchor = false,
                ),
            )
            _events.emit(RecordsEvent.ShowMessage("Ignored candidate GPS glitch."))
        }
    }

    fun saveManualPb(
        key: PersonalRecordKey,
        customDistanceM: Double?,
        valueNumeric: Double,
        precision: DbDatePrecision,
        year: Int,
        month: Int?,
        day: Int?,
        entryKind: PersonalRecordEntryKind,
        surface: String,
        eventName: String?,
        notes: String?,
    ) {
        viewModelScope.launch {
            val safeMonth = (month ?: 1).coerceIn(1, 12)
            val maxDay = LocalDate.of(year.coerceIn(1950, 2100), safeMonth, 1).lengthOfMonth()
            val safeDay = (day ?: 1).coerceIn(1, maxDay)
            val dateLabel = when (precision) {
                DbDatePrecision.YEAR -> year.toString()
                DbDatePrecision.MONTH -> String.format(Locale.US, "%04d-%02d", year, safeMonth)
                DbDatePrecision.EXACT -> String.format(Locale.US, "%04d-%02d-%02d", year, safeMonth, safeDay)
            }
            val sortEpoch = LocalDate.of(year.coerceIn(1950, 2100), safeMonth, safeDay)
                .atStartOfDay(ZoneOffset.UTC)
                .toEpochSecond()

            val entity = PersonalRecordEntity(
                id = "pb-manual-${key.name.lowercase(Locale.US)}-${UUID.randomUUID().toString().take(8)}",
                recordKey = key,
                customDistanceM = customDistanceM,
                valueNumeric = valueNumeric,
                datePrecision = precision,
                dateLabel = dateLabel,
                sortEpochUtc = sortEpoch,
                entryKind = entryKind,
                surface = surface,
                eventOrRouteName = eventName?.takeIf { it.isNotBlank() },
                status = PersonalRecordStatus.CONFIRMED,
                isGpsSuspect = false,
                isCurrentAnchor = false,
                notes = notes?.takeIf { it.isNotBlank() },
            )
            testsDao.upsertPersonalRecord(entity)
            _events.emit(RecordsEvent.ShowMessage("Saved ${recordKeyDisplayName(key)} entry ($dateLabel)."))
        }
    }

    fun deletePersonalRecord(id: String) {
        viewModelScope.launch {
            testsDao.deletePersonalRecordById(id)
            _events.emit(RecordsEvent.ShowMessage("Removed record entry."))
        }
    }

    fun scheduleFitnessTest(testType: FitnessTestType, targetDate: LocalDate = LocalDate.now().plusDays(1)) {
        viewModelScope.launch {
            val activePlan = planningDao.getActiveTrainingPlan()
            val planId = activePlan?.id ?: run {
                val p = nz.stridesync.core.database.entity.TrainingPlanEntity(
                    id = "plan-${UUID.randomUUID().toString().take(8)}",
                    methodId = "PYRAMIDAL",
                    phaseJson = "{}",
                    startLocalDate = LocalDate.now().toString(),
                    endLocalDate = LocalDate.now().plusWeeks(12).toString(),
                    microcycleLengthDays = uiState.value.profile?.microcycleLengthDays ?: 7,
                    isActive = true,
                )
                planningDao.upsertTrainingPlan(p)
                p.id
            }
            val testPlan = PlanViewModel.buildTestWorkoutPlan(testType)
            planningDao.upsertPlannedWorkouts(
                listOf(
                    PlannedWorkoutEntity(
                        id = "pw-test-${testType.name.lowercase(Locale.US)}-${UUID.randomUUID().toString().take(6)}",
                        planId = planId,
                        microcycleIndex = 1,
                        sequenceOrder = 95,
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
                    ),
                ),
            )
            testsDao.upsertTestSchedule(
                TestScheduleEntity(
                    testType = testType.name,
                    enabled = true,
                    retestIntervalDays = testType.retestIntervalWeeks.first * 7,
                    lastRemindedDate = LocalDate.now().toString(),
                ),
            )
            _events.emit(RecordsEvent.ShowMessage("Scheduled ${PlanViewModel.testDisplayName(testType)} for $targetDate."))
        }
    }

    fun pushTestWorkout(testType: FitnessTestType) {
        val plan = PlanViewModel.buildTestWorkoutPlan(testType)
        val profile = uiState.value.profile
        viewModelScope.launch {
            when (
                val outcome = container.workoutPushCoordinator.pushWorkout(
                    clientWorkoutId = "test-${testType.name.lowercase(Locale.US)}",
                    scheduledLocalDate = LocalDate.now().toString(),
                    plan = plan,
                    lthrBpm = profile?.lthrBpm,
                    maxHrBpm = profile?.maxHrBpm,
                )
            ) {
                is WorkoutPushOutcome.Pushed ->
                    _events.emit(RecordsEvent.ShowMessage("Pushed ${plan.title} to Garmin Connect."))
                is WorkoutPushOutcome.PortalUnverifiedNotice ->
                    _events.emit(RecordsEvent.OpenFitExportSheet(plan))
                is WorkoutPushOutcome.AuthRequired -> {
                    _events.emit(RecordsEvent.ShowMessage("Garmin connection required (${outcome.reason}). Opening .FIT export."))
                    _events.emit(RecordsEvent.OpenFitExportSheet(plan))
                }
                is WorkoutPushOutcome.Failed ->
                    _events.emit(RecordsEvent.ShowMessage("Push failed: ${outcome.reason}"))
            }
        }
    }

    fun saveScoredFitnessTest(
        testType: FitnessTestType,
        performedDate: String,
        finishTimeS: Double?,
        distanceM: Double?,
        beepLevel: Int?,
        beepShuttle: Int?,
        avgHrBpm: Double?,
        surface: String,
        notes: String?,
        linkedActivityId: String? = null,
        splitsJson: String? = null,
    ) {
        viewModelScope.launch {
            val priorBronco = if (testType == FitnessTestType.BRONCO) {
                testsDao.getFitnessTestsByType(FitnessTestType.BRONCO.name).firstOrNull()?.finishTimeS
            } else null

            var estVo2: Double? = null
            var estVdot: Double? = null
            var turnSpeed: Double? = null
            var noiseFlag = false
            var resolvedDist = distanceM
            var resolvedTime = finishTimeS

            when (testType) {
                FitnessTestType.BRONCO -> {
                    val t = finishTimeS ?: return@launch
                    val res = FitnessTestsCalculator.evaluateBronco(t, priorBronco)
                    turnSpeed = res.turnAdjustedSpeedMps
                    noiseFlag = res.noiseFlag == 1
                    resolvedDist = FitnessTestsCalculator.BRONCO_DISTANCE_M
                }
                FitnessTestType.TT_5K -> {
                    val t = finishTimeS ?: return@launch
                    val res = FitnessTestsCalculator.evaluateTimeTrialVdot(5000.0, t)
                    estVdot = res.vdot
                    estVo2 = res.vdot
                    resolvedDist = 5000.0
                }
                FitnessTestType.RUN_2_4K -> {
                    val t = finishTimeS ?: return@launch
                    estVo2 = FitnessTestsCalculator.evaluateRun24Km(t / 60.0)
                    resolvedDist = 2400.0
                }
                FitnessTestType.COOPER_12M -> {
                    val d = distanceM ?: return@launch
                    estVo2 = FitnessTestsCalculator.evaluateCooper12Min(d)
                    resolvedTime = 720.0
                }
                FitnessTestType.BEEP_20M -> {
                    val lvl = (beepLevel ?: 1).coerceIn(1, 21)
                    val sh = beepShuttle ?: 1
                    val res = FitnessTestsCalculator.evaluateBeep20m(lvl, sh)
                    estVo2 = res.roughVo2Max
                    resolvedDist = res.totalDistanceMeters.toDouble()
                }
                FitnessTestType.MAF_5K -> {
                    resolvedDist = distanceM ?: 5000.0
                }
                FitnessTestType.MAGIC_MILE -> {
                    val t = finishTimeS ?: return@launch
                    val res = FitnessTestsCalculator.evaluateTimeTrialVdot(1609.344, t)
                    estVdot = res.vdot
                    resolvedDist = 1609.344
                }
                FitnessTestType.SPRINT_400M -> {
                    resolvedDist = 400.0
                }
                FitnessTestType.TT_1K -> {
                    val t = finishTimeS ?: return@launch
                    val res = FitnessTestsCalculator.evaluateTimeTrialVdot(1000.0, t)
                    estVdot = res.vdot
                    resolvedDist = 1000.0
                }
            }

            val result = FitnessTestResultEntity(
                id = "test-${testType.name.lowercase(Locale.US)}-${UUID.randomUUID().toString().take(8)}",
                testType = testType.name,
                performedLocalDate = performedDate,
                linkedActivityId = linkedActivityId,
                finishTimeS = resolvedTime,
                distanceM = resolvedDist,
                beepLevel = beepLevel,
                beepShuttle = beepShuttle,
                avgHrBpm = avgHrBpm,
                splitsJson = splitsJson,
                estimatedVo2max = estVo2,
                estimatedVdot = estVdot,
                turnAdjustedSpeedMps = turnSpeed,
                noiseFlag = noiseFlag,
                surface = surface,
                notes = notes?.takeIf { it.isNotBlank() },
            )
            testsDao.upsertFitnessTestResult(result)
            _events.emit(RecordsEvent.ShowMessage("Saved ${PlanViewModel.testDisplayName(testType)} result."))
        }
    }

    fun deleteTestResult(id: String) {
        viewModelScope.launch {
            testsDao.deleteFitnessTestResultById(id)
            _events.emit(RecordsEvent.ShowMessage("Deleted test result."))
        }
    }

    private fun computeTestDelta(
        type: FitnessTestType,
        latest: FitnessTestResultEntity?,
        prior: FitnessTestResultEntity?,
    ): String? {
        if (latest == null || prior == null) return null
        return when (type) {
            FitnessTestType.COOPER_12M -> {
                val d1 = latest.distanceM ?: return null
                val d0 = prior.distanceM ?: return null
                val diff = d1 - d0
                "vs prior: ${UnitFormatter.formatSignedDelta(diff, 0)} m"
            }
            FitnessTestType.BEEP_20M -> {
                val d1 = latest.distanceM ?: return null
                val d0 = prior.distanceM ?: return null
                "vs prior: ${UnitFormatter.formatSignedDelta(d1 - d0, 0)} m"
            }
            else -> {
                val t1 = latest.finishTimeS ?: return null
                val t0 = prior.finishTimeS ?: return null
                val diff = t1 - t0
                val pct = if (t0 > 0.0) (diff / t0) * 100.0 else 0.0
                String.format(Locale.US, "vs prior: %+.1fs (%+.1f%%)", diff, pct)
            }
        }
    }

    companion object {
        val LIFETIME_KEYS = listOf(
            PersonalRecordKey.MAX_DIST_M,
            PersonalRecordKey.MAX_DUR_S,
            PersonalRecordKey.MAX_ELEV_M,
            PersonalRecordKey.MAX_7D_KM,
        )

        val STANDARD_DISTANCE_KEYS = listOf(
            PersonalRecordKey.D_400M,
            PersonalRecordKey.D_1K,
            PersonalRecordKey.D_1MI,
            PersonalRecordKey.D_2_4K,
            PersonalRecordKey.D_5K,
            PersonalRecordKey.D_10K,
            PersonalRecordKey.D_15K,
            PersonalRecordKey.D_HM,
            PersonalRecordKey.D_30K,
            PersonalRecordKey.D_MARATHON,
        )

        fun isLifetimeKey(key: PersonalRecordKey): Boolean = key in LIFETIME_KEYS

        fun recordKeyDisplayName(key: PersonalRecordKey): String = when (key) {
            PersonalRecordKey.D_400M -> "400 m"
            PersonalRecordKey.D_1K -> "1 km"
            PersonalRecordKey.D_1MI -> "1 Mile"
            PersonalRecordKey.D_2_4K -> "2.4 km"
            PersonalRecordKey.D_5K -> "5 km"
            PersonalRecordKey.D_10K -> "10 km"
            PersonalRecordKey.D_15K -> "15 km"
            PersonalRecordKey.D_HM -> "Half Marathon"
            PersonalRecordKey.D_30K -> "30 km"
            PersonalRecordKey.D_MARATHON -> "Marathon"
            PersonalRecordKey.CUSTOM -> "Custom Distance"
            PersonalRecordKey.MAX_DIST_M -> "Longest Single Run"
            PersonalRecordKey.MAX_DUR_S -> "Longest Duration"
            PersonalRecordKey.MAX_ELEV_M -> "Biggest Elev Gain"
            PersonalRecordKey.MAX_7D_KM -> "Biggest 7d Volume"
        }

        fun distanceMetersForKey(key: PersonalRecordKey): Double? = when (key) {
            PersonalRecordKey.D_400M -> 400.0
            PersonalRecordKey.D_1K -> 1000.0
            PersonalRecordKey.D_1MI -> 1609.344
            PersonalRecordKey.D_2_4K -> 2400.0
            PersonalRecordKey.D_5K -> 5000.0
            PersonalRecordKey.D_10K -> 10000.0
            PersonalRecordKey.D_15K -> 15000.0
            PersonalRecordKey.D_HM -> 21097.5
            PersonalRecordKey.D_30K -> 30000.0
            PersonalRecordKey.D_MARATHON -> 42195.0
            else -> null
        }

        fun formatRecordValue(key: PersonalRecordKey, valueNumeric: Double, unitSystem: UnitSystem): String {
            return when (key) {
                PersonalRecordKey.MAX_DIST_M -> UnitFormatter.formatDistance(valueNumeric, unitSystem)
                PersonalRecordKey.MAX_DUR_S -> UnitFormatter.formatDuration(valueNumeric.roundToInt())
                PersonalRecordKey.MAX_ELEV_M -> UnitFormatter.formatElevation(valueNumeric, unitSystem)
                PersonalRecordKey.MAX_7D_KM -> UnitFormatter.formatDistance(valueNumeric * 1000.0, unitSystem)
                else -> UnitFormatter.formatDuration(valueNumeric.roundToInt())
            }
        }

        fun testProtocolSummary(type: FitnessTestType): String = when (type) {
            FitnessTestType.BRONCO -> "Cones 0, 20, 40, 60 m · 5 rounds (1,200 m, 29 turns). Typical error 2.4% (< 2.4% flagged noise)."
            FitnessTestType.TT_5K -> "Flat 5 km max effort after warmup -> VDOT & Riegel predictions."
            FitnessTestType.RUN_2_4K -> "Flat 2.4 km (6×400 m) -> VO2max = (483 / min) + 3.5."
            FitnessTestType.COOPER_12M -> "Max distance in 12:00 -> VO2max = (m - 504.9) / 44.73."
            FitnessTestType.BEEP_20M -> "20 m shuttles starting 8.5 km/h (+0.5 km/h/level), 2-miss limit."
            FitnessTestType.MAF_5K -> "Track A Hero: Non-maximal 5 km at exact MAF HR + km 1–5 drift."
            FitnessTestType.MAGIC_MILE -> "1,609 m strong even effort -> 5k/10k/HM/M projections."
            FitnessTestType.SPRINT_400M -> "1 lap max after warmup + strides (neuromuscular speed, no VO2)."
            FitnessTestType.TT_1K -> "1 km (2.5 laps) speed-to-5k bridge effort."
        }

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return RecordsAndTestsViewModel(container) as T
                }
            }
    }

    private data class RecordsCoreInputs(
        val profile: AthleteProfileEntity?,
        val records: List<PersonalRecordEntity>,
        val tests: List<FitnessTestResultEntity>,
        val schedules: List<TestScheduleEntity>,
    )

    private data class RecordsAuxInputs(
        val activities: List<ActivityEntity>,
        val loadSeries: List<DailyLoadSeriesEntity>,
        val todayWellness: DailyWellnessEntity?,
    )
}

internal fun PersonalRecordEntity.toEngineRecordEntry(fallbackDistM: Double): PersonalRecordEntry {
    val bucket = when (recordKey) {
        PersonalRecordKey.D_400M -> PbDistanceBucket.DIST_400M
        PersonalRecordKey.D_1K -> PbDistanceBucket.DIST_1K
        PersonalRecordKey.D_5K -> PbDistanceBucket.DIST_5K
        PersonalRecordKey.D_10K -> PbDistanceBucket.DIST_10K
        PersonalRecordKey.D_HM -> PbDistanceBucket.HALF_MARATHON
        PersonalRecordKey.D_MARATHON -> PbDistanceBucket.MARATHON
        PersonalRecordKey.MAX_DIST_M -> PbDistanceBucket.LONGEST_RUN
        else -> PbDistanceBucket.DIST_5K // used purely for 12-mo partial-date filtering
    }
    val prec = when (datePrecision) {
        DbDatePrecision.EXACT -> DatePrecision.EXACT
        DbDatePrecision.MONTH -> DatePrecision.MONTH
        DbDatePrecision.YEAR -> DatePrecision.YEAR
    }
    val parts = dateLabel.split("-")
    val yr = parts.getOrNull(0)?.toIntOrNull()
        ?: java.time.Instant.ofEpochSecond(sortEpochUtc).atZone(ZoneOffset.UTC).year
    val mo = parts.getOrNull(1)?.toIntOrNull()
    val dy = parts.getOrNull(2)?.toIntOrNull()
    val epDay = if (prec == DatePrecision.YEAR) null else (sortEpochUtc / 86_400L)
    val pbStat = when (status) {
        PersonalRecordStatus.CONFIRMED -> PbStatus.CONFIRMED
        PersonalRecordStatus.CANDIDATE -> PbStatus.CANDIDATE
        PersonalRecordStatus.IGNORED -> PbStatus.DISMISSED
    }
    return PersonalRecordEntry(
        id = id,
        distanceBucket = bucket,
        durationSeconds = if (RecordsAndTestsViewModel.isLifetimeKey(recordKey)) null else valueNumeric,
        distanceMeters = customDistanceM ?: fallbackDistM,
        status = pbStat,
        isGpsSuspect = isGpsSuspect,
        datePrecision = prec,
        dateLabel = dateLabel,
        year = yr,
        month = mo,
        day = dy,
        epochDay = epDay,
    )
}
