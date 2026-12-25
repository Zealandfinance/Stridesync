package nz.stridesync.ui.onboarding

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nz.stridesync.AppContainer
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.backup.PortableRestoreOutcome
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.engine.coach.AthleteCoachingProfile
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.CoachingMethodDecision
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.hr.HrAnchorResolution
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.TaperEngine
import nz.stridesync.sync.BackfillWorker
import nz.stridesync.sync.OAuthClaimResult
import nz.stridesync.sync.SyncWorker
import nz.stridesync.sync.WorkoutPushCoordinator
import nz.stridesync.ui.AppChromeViewModel
import nz.stridesync.ui.components.stageInputUrisToAppStorage
import nz.stridesync.ui.preferences.AppThemeMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt

enum class PinnedDayRole {
    RUN_FLEX,
    CROSS_TRAIN,
    REST,
}

@Serializable
data class PinnedDayRule(
    val dayIndex: Int,
    val role: String,
)

data class OnboardingUiState(
    // Step 1
    val privacyAccepted: Boolean = false,
    val isRestoringBackup: Boolean = false,
    val restoreError: String? = null,
    // Step 2
    val personaTrack: PersonaTrack = PersonaTrack.ENGINE_BUILDER,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    // Step 3
    val portalVerified: Boolean = WorkoutPushCoordinator.isPortalConstantsVerified(),
    val garminConnected: Boolean = false,
    val garminAwaitingBrowser: Boolean = false,
    val garminBannerNote: String? = null,
    val isImporting: Boolean = false,
    val importFilesScanned: Int = 0,
    val importSucceededCount: Int = 0,
    val importMergedCount: Int = 0,
    val importRecomputedDays: Int = 0,
    val importFailedCount: Int = 0,
    val importError: String? = null,
    val importCompleted: Boolean = false,
    val useWeeklyHoursFallback: Boolean = false,
    val weeklyHoursEstimate: Float = 3.5f,
    // Step 4
    val lthrText: String = "",
    val maxHrText: String = "",
    val restingHrText: String = "54",
    val ageYearsText: String = "34",
    val mafModifier: MafModifier = MafModifier.STEADY_HEALTHY,
    val sexBand: SexCoefficientBand = SexCoefficientBand.NEUTRAL,
    val zonesDetectedFromFit: Boolean = false,
    val detectedEasyPaceSecPerKm: Double? = null,
    val hrValidationError: String? = null,
    // Step 5
    val microcycleLengthDays: Int = 7,
    val runDaysPerCycle: Int = 4,
    val pinnedDayRoles: Map<Int, PinnedDayRole> = defaultPinnedRoles(7),
    val sportMultipliers: List<SportMultiplierEntity> = SportMultiplierSeeds.DEFAULTS,
    val sportMultipliersExpanded: Boolean = false,
    // Step 6
    val addGoalRace: Boolean = false,
    val raceName: String = "City Half Marathon",
    val raceDateIso: String = LocalDate.now().plusWeeks(12).toString(),
    val raceDistancePreset: RaceDistanceCategory? = RaceDistanceCategory.HALF_MARATHON,
    val customDistanceKmText: String = "21.1",
    val raceSportKey: String = "ROAD_RUN",
    val norwegianOptIn: Boolean = false,
    val isBuildingPlan: Boolean = false,
    val buildError: String? = null,
) {
    val lthrBpm: Int? get() = lthrText.trim().toIntOrNull()?.takeIf { it > 0 }
    val maxHrBpm: Int? get() = maxHrText.trim().toIntOrNull()?.takeIf { it > 0 }
    val restingHrBpm: Int? get() = restingHrText.trim().toIntOrNull()?.takeIf { it > 0 }
    val ageYears: Int get() = (ageYearsText.trim().toIntOrNull() ?: 34).coerceIn(14, 95)

    val mafCeilingBpm: Int
        get() = CoachingMethodRouter.mafCeilingBpm(ageYears, mafModifier)

    val hrZoneResolution: HrAnchorResolution
        get() = HrZoneResolver.resolve(
            lthrBpm = lthrBpm,
            maxHrBpm = maxHrBpm,
            restingHrBpm = restingHrBpm,
        )

    fun methodDecisionPreview(): CoachingMethodDecision {
        val totalWeeks = if (addGoalRace) {
            val targetDate = runCatching { LocalDate.parse(raceDateIso) }.getOrNull()
            if (targetDate != null) {
                (ChronoUnit.DAYS.between(LocalDate.now(), targetDate) / 7L)
                    .toInt()
                    .coerceIn(4, 36)
            } else {
                12
            }
        } else {
            12
        }
        val estWeeklyHours = weeklyHoursEstimate.toDouble()
        val estWeeklyKm = (estWeeklyHours * 10.0).coerceAtLeast(10.0)
        val runsPerWeek = ((runDaysPerCycle.toDouble() / microcycleLengthDays.toDouble()) * 7.0)
            .roundToInt()
            .coerceIn(1, 7)

        return CoachingMethodRouter.route(
            AthleteCoachingProfile(
                track = if (personaTrack == PersonaTrack.ENGINE_BUILDER) AthleteTrack.TRACK_A else AthleteTrack.TRACK_B,
                ageYears = ageYears,
                weeklyKm = estWeeklyKm,
                weeklyHours = estWeeklyHours,
                runsPerWeek = runsPerWeek,
                baseMonths = if (importSucceededCount >= 12) 6 else 2,
                planWeeks = totalWeeks,
                isReturningFromBreak = useWeeklyHoursFallback && weeklyHoursEstimate < 2.0f,
                hasRecentRaceOrTtProxy = importSucceededCount >= 3 || addGoalRace,
                pbFocused = personaTrack == PersonaTrack.TIME_GOAL && addGoalRace,
                prefersPolarized = personaTrack == PersonaTrack.TIME_GOAL && estWeeklyKm >= 40.0 && !addGoalRace,
                norwegianOptIn = norwegianOptIn,
                mafModifier = mafModifier,
            ),
        )
    }

    companion object {
        fun defaultPinnedRoles(cycleLength: Int): Map<Int, PinnedDayRole> {
            return (1..cycleLength).associateWith { day ->
                when {
                    day == cycleLength -> PinnedDayRole.REST
                    cycleLength >= 10 && day == cycleLength / 2 -> PinnedDayRole.CROSS_TRAIN
                    else -> PinnedDayRole.RUN_FLEX
                }
            }
        }
    }
}

class OnboardingViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    init {
        loadInitialData()
        observeCredentials()
    }

    private fun observeCredentials() {
        viewModelScope.launch {
            container.secretsStore.observeCredentials().collect { creds ->
                _uiState.update { state ->
                    val connected = creds is RelayCredentialsState.Connected
                    state.copy(
                        garminConnected = connected,
                        garminAwaitingBrowser = if (connected) false else state.garminAwaitingBrowser,
                        garminBannerNote = if (connected) {
                            "Garmin Connect linked via Cloudflare relay."
                        } else {
                            state.garminBannerNote
                        },
                    )
                }
            }
        }
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            val creds = container.secretsStore.readCredentials()
            val multipliers = container.database.athleteAndSyncDao().getAllSportMultipliers()
                .ifEmpty { SportMultiplierSeeds.DEFAULTS }
            val latestZones = container.database.athleteAndSyncDao().getAllHrZoneHistory().firstOrNull()
            val existingSync = container.database.athleteAndSyncDao().getSyncState()
            val existingActs = container.database.activityDao().getAllActivitiesOrdered()
            val medianEasyPace = deriveEasyPaceSecPerKm(existingActs)

            _uiState.update { state ->
                state.copy(
                    garminConnected = creds is RelayCredentialsState.Connected,
                    sportMultipliers = multipliers,
                    lthrText = latestZones?.lthrBpm?.toString() ?: state.lthrText,
                    maxHrText = latestZones?.maxHrBpm?.toString() ?: state.maxHrText,
                    zonesDetectedFromFit = latestZones != null &&
                        (latestZones.lthrBpm != null || latestZones.maxHrBpm != null),
                    detectedEasyPaceSecPerKm = medianEasyPace ?: state.detectedEasyPaceSecPerKm,
                    importSucceededCount = existingActs.size.coerceAtLeast(existingSync?.importedFitCount ?: 0),
                )
            }
        }
    }

    fun setPrivacyAccepted(accepted: Boolean) {
        _uiState.update { it.copy(privacyAccepted = accepted) }
    }

    fun restoreBackupFromUri(uri: Uri, passphrase: String, onRestored: () -> Unit) {
        if (passphrase.length < 10) {
            _uiState.update { it.copy(restoreError = "Passphrase must be at least 10 characters.") }
            return
        }
        _uiState.update { it.copy(isRestoringBackup = true, restoreError = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val stream = container.appContext.contentResolver.openInputStream(uri)
                    ?: return@withContext PortableRestoreOutcome.Failure("Unable to open selected .ssbackup file.")
                stream.use { input ->
                    container.backupManager.restoreBackup(
                        currentDatabase = container.database,
                        inputStream = input,
                        passphrase = passphrase,
                    )
                }
            }
            when (outcome) {
                is PortableRestoreOutcome.Success -> {
                    container.replaceRestoredDatabase(outcome.database)
                    _uiState.update { it.copy(isRestoringBackup = false, restoreError = null) }
                    onRestored()
                }
                is PortableRestoreOutcome.Failure -> {
                    _uiState.update {
                        it.copy(isRestoringBackup = false, restoreError = outcome.reason)
                    }
                }
            }
        }
    }

    fun clearRestoreError() {
        _uiState.update { it.copy(restoreError = null) }
    }

    fun setPersonaTrack(track: PersonaTrack) {
        _uiState.update { it.copy(personaTrack = track) }
    }

    fun setUnitSystem(unitSystem: UnitSystem) {
        _uiState.update { it.copy(unitSystem = unitSystem) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
        viewModelScope.launch {
            container.uiPreferencesStore.setThemeMode(mode)
        }
    }

    fun connectGarmin(activityContext: Context) {
        viewModelScope.launch {
            when (val res = container.oauthCoordinator.prepareAndLaunchCustomTab(activityContext)) {
                is OAuthClaimResult.BrowserLaunched -> {
                    _uiState.update {
                        it.copy(
                            garminAwaitingBrowser = true,
                            garminBannerNote = "Authorise StrideSync in Chrome, then return here or tap Verify Connection.",
                        )
                    }
                }
                is OAuthClaimResult.Connected -> {
                    _uiState.update {
                        it.copy(
                            garminConnected = true,
                            garminAwaitingBrowser = false,
                            garminBannerNote = "Garmin Connect linked via relay.",
                        )
                    }
                }
                is OAuthClaimResult.PortalUnverified -> {
                    _uiState.update {
                        it.copy(
                            garminAwaitingBrowser = false,
                            garminBannerNote = "Relay origin unverified (${res.authorizeUrl}). Import .FIT/.zip files below to start right away.",
                        )
                    }
                }
                is OAuthClaimResult.Failed -> {
                    _uiState.update {
                        it.copy(
                            garminAwaitingBrowser = false,
                            garminBannerNote = res.reason,
                        )
                    }
                }
            }
        }
    }

    fun verifyGarminConnection() {
        viewModelScope.launch {
            when (val res = container.oauthCoordinator.handleOAuthSuccessCallback()) {
                is OAuthClaimResult.Connected -> {
                    _uiState.update {
                        it.copy(
                            garminConnected = true,
                            garminAwaitingBrowser = false,
                            garminBannerNote = "Garmin Connect confirmed! Ready to sync.",
                        )
                    }
                }
                is OAuthClaimResult.Failed -> {
                    _uiState.update {
                        it.copy(
                            garminBannerNote = "Waiting for confirmation (${res.reason}). Finish Chrome sign-in or continue with .FIT import.",
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    fun reportImportError(message: String) {
        _uiState.update {
            it.copy(isImporting = false, importError = message)
        }
    }

    fun importSelectedDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uiState.update {
            it.copy(
                isImporting = true,
                importError = null,
                importCompleted = false,
                importFilesScanned = 0,
            )
        }

        viewModelScope.launch {
            val stagedUris = withContext(Dispatchers.IO) {
                stageInputUrisToAppStorage(container.appContext, uris)
            }
            if (stagedUris.isEmpty()) {
                _uiState.update {
                    it.copy(isImporting = false, importError = "Selected file was empty or unreadable.")
                }
                return@launch
            }

            val inputData = Data.Builder()
                .putStringArray(BackfillWorker.KEY_INPUT_URIS, stagedUris.map { it.toString() }.toTypedArray())
                .build()

            val request = OneTimeWorkRequestBuilder<BackfillWorker>()
                .setInputData(inputData)
                .addTag(TAG_ONBOARDING_IMPORT)
                .build()

            container.workManager.enqueue(request)

            container.workManager.getWorkInfoByIdFlow(request.id).collect { info ->
                if (info == null) return@collect
                val scanned = info.progress.getInt(BackfillWorker.KEY_FILES_SCANNED, 0)
                val imported = info.progress.getInt(BackfillWorker.KEY_IMPORTED_COUNT, 0)
                when (info.state) {
                    WorkInfo.State.RUNNING,
                    WorkInfo.State.ENQUEUED,
                    -> {
                        _uiState.update {
                            it.copy(
                                isImporting = true,
                                importFilesScanned = maxOf(it.importFilesScanned, scanned),
                                importSucceededCount = maxOf(it.importSucceededCount, imported),
                            )
                        }
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        val finalScanned = info.outputData.getInt(BackfillWorker.KEY_FILES_SCANNED, scanned)
                        val finalImported = info.outputData.getInt(BackfillWorker.KEY_IMPORTED_COUNT, imported)
                        val finalMerged = info.outputData.getInt(BackfillWorker.KEY_MERGED_COUNT, 0)
                        val recomputedDays = info.outputData.getInt(BackfillWorker.KEY_RECOMPUTED_DAYS, 0)
                        val failedCount = info.outputData.getInt(BackfillWorker.KEY_FAILED_COUNT, 0)
                        val latestZones = container.database.athleteAndSyncDao().getAllHrZoneHistory().firstOrNull()
                        val medianEasyPace = deriveEasyPaceSecPerKm(
                            container.database.activityDao().getAllActivitiesOrdered(),
                        )

                        _uiState.update { state ->
                            state.copy(
                                isImporting = false,
                                importCompleted = true,
                                importFilesScanned = finalScanned,
                                importSucceededCount = finalImported,
                                importMergedCount = finalMerged,
                                importRecomputedDays = recomputedDays,
                                importFailedCount = failedCount,
                                lthrText = state.lthrText.ifBlank { latestZones?.lthrBpm?.toString().orEmpty() },
                                maxHrText = state.maxHrText.ifBlank { latestZones?.maxHrBpm?.toString().orEmpty() },
                                zonesDetectedFromFit = latestZones != null &&
                                    (latestZones.lthrBpm != null || latestZones.maxHrBpm != null),
                                detectedEasyPaceSecPerKm = medianEasyPace ?: state.detectedEasyPaceSecPerKm,
                            )
                        }
                    }
                    WorkInfo.State.FAILED,
                    WorkInfo.State.CANCELLED,
                    -> {
                        val err = info.outputData.getString(BackfillWorker.KEY_ERROR) ?: "Import failed"
                        _uiState.update {
                            it.copy(isImporting = false, importError = err)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    fun setWeeklyHoursFallback(enabled: Boolean) {
        _uiState.update { it.copy(useWeeklyHoursFallback = enabled) }
    }

    fun setWeeklyHoursEstimate(hours: Float) {
        _uiState.update { it.copy(weeklyHoursEstimate = hours.coerceIn(0.5f, 20f)) }
    }

    fun updateHrFields(
        lthr: String? = null,
        maxHr: String? = null,
        restingHr: String? = null,
        ageYears: String? = null,
    ) {
        _uiState.update {
            it.copy(
                lthrText = lthr ?: it.lthrText,
                maxHrText = maxHr ?: it.maxHrText,
                restingHrText = restingHr ?: it.restingHrText,
                ageYearsText = ageYears ?: it.ageYearsText,
                hrValidationError = null,
            )
        }
    }

    fun estimateHrFromAge() {
        _uiState.update { state ->
            val estMax = (208.0 - 0.7 * state.ageYears).roundToInt().coerceIn(135, 220)
            state.copy(
                maxHrText = estMax.toString(),
                hrValidationError = null,
            )
        }
    }

    fun setMafModifier(modifier: MafModifier) {
        _uiState.update { it.copy(mafModifier = modifier) }
    }

    fun setSexBand(band: SexCoefficientBand) {
        _uiState.update { it.copy(sexBand = band) }
    }

    fun applyMicrocyclePreset(cycleLength: Int, runDays: Int) {
        if (cycleLength !in setOf(7, 10, 12, 14)) return
        _uiState.update { state ->
            state.copy(
                microcycleLengthDays = cycleLength,
                runDaysPerCycle = runDays.coerceIn(1, cycleLength),
                pinnedDayRoles = OnboardingUiState.defaultPinnedRoles(cycleLength),
            )
        }
    }

    fun validateHrStep(): Boolean {
        val state = _uiState.value
        val lthr = state.lthrText.trim().toIntOrNull()
        val maxHr = state.maxHrText.trim().toIntOrNull()
        val rhr = state.restingHrText.trim().toIntOrNull()
        val age = state.ageYearsText.trim().toIntOrNull()

        val err = when {
            age == null || age !in 14..95 -> "Enter age between 14 and 95 years."
            lthr == null && maxHr == null -> "Enter either LTHR (120–210 bpm) or Max HR (130–225 bpm)."
            lthr != null && lthr !in 120..210 -> "LTHR must be between 120 and 210 bpm."
            maxHr != null && maxHr !in 130..225 -> "Max HR must be between 130 and 225 bpm."
            lthr != null && maxHr != null && lthr >= maxHr -> "LTHR must be lower than Max HR."
            rhr != null && rhr !in 30..110 -> "Resting HR must be between 30 and 110 bpm."
            else -> null
        }
        _uiState.update { it.copy(hrValidationError = err) }
        return err == null
    }

    fun setMicrocycleLength(days: Int) {
        if (days !in setOf(7, 10, 12, 14)) return
        _uiState.update { state ->
            val scaledRuns = ((state.runDaysPerCycle.toDouble() / state.microcycleLengthDays.toDouble()) * days)
                .roundToInt()
                .coerceIn(2, days - 1)
            state.copy(
                microcycleLengthDays = days,
                runDaysPerCycle = scaledRuns,
                pinnedDayRoles = OnboardingUiState.defaultPinnedRoles(days),
            )
        }
    }

    fun adjustRunDaysPerCycle(delta: Int) {
        _uiState.update { state ->
            val next = (state.runDaysPerCycle + delta).coerceIn(1, state.microcycleLengthDays)
            state.copy(runDaysPerCycle = next)
        }
    }

    fun cyclePinnedDayRole(dayIndex: Int) {
        _uiState.update { state ->
            val current = state.pinnedDayRoles[dayIndex] ?: PinnedDayRole.RUN_FLEX
            val next = when (current) {
                PinnedDayRole.RUN_FLEX -> PinnedDayRole.CROSS_TRAIN
                PinnedDayRole.CROSS_TRAIN -> PinnedDayRole.REST
                PinnedDayRole.REST -> PinnedDayRole.RUN_FLEX
            }
            state.copy(pinnedDayRoles = state.pinnedDayRoles + (dayIndex to next))
        }
    }

    fun toggleSportMultipliersExpanded() {
        _uiState.update { it.copy(sportMultipliersExpanded = !it.sportMultipliersExpanded) }
    }

    fun updateSportMultiplierWeight(
        sportKey: String,
        engineWeight: Double? = null,
        chassisWeight: Double? = null,
    ) {
        _uiState.update { state ->
            state.copy(
                sportMultipliers = state.sportMultipliers.map { item ->
                    if (item.sportKey == sportKey) {
                        item.copy(
                            engineWeight = engineWeight ?: item.engineWeight,
                            chassisWeight = chassisWeight ?: item.chassisWeight,
                        )
                    } else {
                        item
                    }
                },
            )
        }
    }

    fun setAddGoalRace(enabled: Boolean) {
        _uiState.update { it.copy(addGoalRace = enabled) }
    }

    fun updateGoalRace(
        name: String? = null,
        dateIso: String? = null,
        distancePreset: RaceDistanceCategory? = null,
        clearPresetToCustom: Boolean = false,
        customDistanceKm: String? = null,
        sportKey: String? = null,
        norwegianOptIn: Boolean? = null,
    ) {
        _uiState.update { state ->
            state.copy(
                raceName = name ?: state.raceName,
                raceDateIso = dateIso ?: state.raceDateIso,
                raceDistancePreset = if (clearPresetToCustom) null else (distancePreset ?: state.raceDistancePreset),
                customDistanceKmText = customDistanceKm ?: state.customDistanceKmText,
                raceSportKey = sportKey ?: state.raceSportKey,
                norwegianOptIn = norwegianOptIn ?: state.norwegianOptIn,
            )
        }
    }

    fun buildPlanAndFinish(onCompleted: () -> Unit) {
        val state = _uiState.value
        if (state.isBuildingPlan) return
        _uiState.update { it.copy(isBuildingPlan = true, buildError = null) }

        viewModelScope.launch {
            try {
                val nowUtc = System.currentTimeMillis() / 1000L
                val today = LocalDate.now()
                val todayIso = today.toString()
                val decision = state.methodDecisionPreview()
                val pinnedRules = state.pinnedDayRoles
                    .filterValues { it != PinnedDayRole.RUN_FLEX }
                    .entries
                    .sortedBy { it.key }
                    .map { PinnedDayRule(dayIndex = it.key, role = it.value.name) }
                val pinnedJson = Json.encodeToString(pinnedRules)

                val seededCtl = if (state.useWeeklyHoursFallback || state.importSucceededCount == 0) {
                    (state.weeklyHoursEstimate * 10.0).coerceIn(8.0, 85.0)
                } else {
                    null
                }

                val profile = AthleteProfileEntity(
                    id = 1,
                    personaTrack = state.personaTrack,
                    sexCoefficientBand = state.sexBand,
                    ageYears = state.ageYears,
                    mafModifier = state.mafModifier.bpmOffset,
                    unitSystem = state.unitSystem,
                    lthrBpm = state.lthrBpm,
                    maxHrBpm = state.maxHrBpm,
                    restingHrBaseline = state.restingHrBpm ?: 54,
                    easyPaceSecPerKm = state.detectedEasyPaceSecPerKm ?: 345.0,
                    hrAnchorSource = if (state.zonesDetectedFromFit) "GARMIN" else "MANUAL",
                    microcycleLengthDays = state.microcycleLengthDays,
                    runDaysPerCycle = state.runDaysPerCycle,
                    pinnedDayRulesJson = pinnedJson,
                    activeMethodId = decision.method.name,
                    norwegianOptIn = state.norwegianOptIn,
                    coachNarratorEnabled = false, // Strictly OFF by default per AGENTS.md
                    seededCtlEstimate = seededCtl,
                    updatedUtc = nowUtc,
                )

                val planId = "plan-${UUID.randomUUID()}"
                val endDate = if (state.addGoalRace) {
                    runCatching { LocalDate.parse(state.raceDateIso) }.getOrNull() ?: today.plusWeeks(12)
                } else {
                    today.plusWeeks(12)
                }
                val totalWeeks = ChronoUnit.DAYS.between(today, endDate).div(7L).toInt().coerceIn(4, 36)
                val phaseSplit = CoachingMethodRouter.planPhaseSplit(totalWeeks)
                val phaseSummaryJson = """{"method":"${decision.method.name}","baseWeeks":${phaseSplit.baseWeeks},"buildWeeks":${phaseSplit.buildWeeks},"peakAndTaperWeeks":${phaseSplit.peakAndTaperWeeks}}"""

                val trainingPlan = TrainingPlanEntity(
                    id = planId,
                    methodId = decision.method.name,
                    phaseJson = phaseSummaryJson,
                    startLocalDate = todayIso,
                    endLocalDate = endDate.toString(),
                    microcycleLengthDays = state.microcycleLengthDays,
                    isActive = true,
                )

                val raceEvent = if (state.addGoalRace) {
                    val distCat = state.raceDistancePreset ?: RaceDistanceCategory.HALF_MARATHON
                    val distM = if (state.raceDistancePreset != null) {
                        distCat.distanceMeters.roundToInt()
                    } else {
                        ((state.customDistanceKmText.toDoubleOrNull() ?: 10.0) * 1000.0)
                            .roundToInt()
                            .coerceAtLeast(400)
                    }
                    val raceSpec = nz.stridesync.engine.taper.RaceEventSpec(
                        id = "temp",
                        name = state.raceName.trim().ifBlank { "Goal Race" },
                        date = endDate,
                        distance = distCat,
                        priority = nz.stridesync.engine.taper.EventPriority.PRIMARY_A,
                        isTrailOrHilly = state.raceSportKey == "TRAIL_RUN",
                    )
                    val (taperDays, recoveryDays) = TaperEngine.resolveTaperAndRecoveryDays(
                        event = raceSpec,
                        highVolumeAthlete = state.weeklyHoursEstimate >= 7.0f,
                    )
                    RaceEventEntity(
                        id = "race-${UUID.randomUUID()}",
                        planId = planId,
                        name = state.raceName.trim().ifBlank { "Goal Race" },
                        eventDateLocal = endDate.toString(),
                        distanceM = distM,
                        sportKey = state.raceSportKey,
                        priority = "PRIMARY_A",
                        source = RaceEventSource.MANUAL,
                        taperDaysComputed = taperDays,
                        recoveryDaysComputed = recoveryDays,
                        status = RaceEventStatus.UPCOMING,
                    )
                } else {
                    null
                }

                val initialWorkouts = buildInitialCycleWorkouts(
                    planId = planId,
                    startDate = today,
                    cycleLengthDays = state.microcycleLengthDays,
                    runDaysPerCycle = state.runDaysPerCycle,
                    pinnedDayRoles = state.pinnedDayRoles,
                    decision = decision,
                    linkedEventId = raceEvent?.id,
                    phase = if (phaseSplit.baseWeeks > 0) WorkoutPhase.BASE else WorkoutPhase.BUILD,
                )

                val starterFlashcards = buildStarterFlashcards(
                    todayIso = todayIso,
                    track = state.personaTrack,
                    decision = decision,
                )

                container.database.withTransaction {
                    val athleteDao = container.database.athleteAndSyncDao()
                    val planningDao = container.database.planningAndEventsDao()

                    athleteDao.upsertProfile(profile)
                    athleteDao.upsertSportMultipliers(state.sportMultipliers)
                    athleteDao.insertHrZoneHistory(
                        HrZoneHistoryEntity(
                            effectiveFromLocal = todayIso,
                            lthrBpm = state.lthrBpm,
                            maxHrBpm = state.maxHrBpm,
                            restingHrBpm = state.restingHrBpm ?: 54,
                            source = if (state.zonesDetectedFromFit) "GARMIN_FIT" else "ONBOARDING_MANUAL",
                        ),
                    )
                    if (seededCtl != null) {
                        athleteDao.ensureSyncStateRow()
                        athleteDao.markDirtyDate(todayIso)
                    }
                    planningDao.deactivateOtherPlans(planId)
                    planningDao.upsertTrainingPlan(trainingPlan)
                    if (raceEvent != null) {
                        planningDao.upsertRaceEvent(raceEvent)
                    }
                    planningDao.upsertPlannedWorkouts(initialWorkouts)
                    if (planningDao.getInsightFlashcards().isEmpty()) {
                        planningDao.upsertInsightFlashcards(starterFlashcards)
                    }
                }

                if (state.importSucceededCount > 0) {
                    container.activityRepository.rescoreInitialActivitiesIfNeeded(profile)
                }
                container.recomputeCoordinator.recomputeIfDirty()

                if (state.garminConnected) {
                    runCatching {
                        val syncReq = OneTimeWorkRequestBuilder<SyncWorker>()
                            .addTag(AppChromeViewModel.TAG_SYNC_PULL)
                            .build()
                        container.workManager.enqueueUniqueWork(
                            AppChromeViewModel.UNIQUE_SYNC_WORK,
                            ExistingWorkPolicy.KEEP,
                            syncReq,
                        )
                    }
                }

                _uiState.update { it.copy(isBuildingPlan = false) }
                onCompleted()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBuildingPlan = false,
                        buildError = e.message ?: "Failed to save plan",
                    )
                }
            }
        }
    }

    private fun buildInitialCycleWorkouts(
        planId: String,
        startDate: LocalDate,
        cycleLengthDays: Int,
        runDaysPerCycle: Int,
        pinnedDayRoles: Map<Int, PinnedDayRole>,
        decision: CoachingMethodDecision,
        linkedEventId: String?,
        phase: WorkoutPhase,
    ): List<PlannedWorkoutEntity> {
        val basePlan = StarterWorkoutLibrary.mafSteadyAerobicBase45m()
        val qualityPlan = StarterWorkoutLibrary.workoutsForMethod(decision.method)
            .firstOrNull { it.targetBucket.name != "LOW_AER" }
            ?: StarterWorkoutLibrary.lthrCruiseIntervals3x8m()

        val workouts = mutableListOf<PlannedWorkoutEntity>()
        var runsAssigned = 0
        var qualityAssigned = 0
        val maxQualitySlots = if (decision.method == CoachingMethod.MAF) 0 else 2

        for (dayOffset in 0 until cycleLengthDays) {
            val dayIndex = dayOffset + 1
            val role = pinnedDayRoles[dayIndex] ?: PinnedDayRole.RUN_FLEX
            if (role == PinnedDayRole.REST) continue

            val dateIso = startDate.plusDays(dayOffset.toLong()).toString()
            if (role == PinnedDayRole.CROSS_TRAIN) {
                val xtPlan = basePlan.copy(
                    sport = "CYCLING",
                    title = "Low-Impact Cross-Train 40 min",
                )
                workouts += PlannedWorkoutEntity(
                    id = "$planId-d$dayIndex",
                    planId = planId,
                    microcycleIndex = 1,
                    sequenceOrder = dayIndex,
                    isDeloadCycle = false,
                    phase = phase,
                    scheduledLocalDate = dateIso,
                    title = xtPlan.title,
                    rationaleCode = "PINNED_CROSS_TRAIN",
                    targetBucket = "LOW_AER",
                    targetSystem = "ENGINE_LOW_IMPACT",
                    stepsJson = xtPlan.toStepsJson(),
                    expectedEngineLoad = 48.0,
                    expectedChassisLoad = 16.0,
                    status = PlannedWorkoutStatus.QUEUED,
                    linkedEventId = linkedEventId,
                )
                continue
            }

            if (runsAssigned >= runDaysPerCycle) continue
            runsAssigned++

            val useQuality = dayOffset >= 1 &&
                dayOffset % 3 == 1 &&
                qualityAssigned < maxQualitySlots

            val chosenPlan = if (useQuality) {
                qualityAssigned++
                qualityPlan
            } else if (dayOffset == cycleLengthDays - 2) {
                basePlan.copy(title = "Steady Aerobic Long Run 60 min")
            } else {
                basePlan
            }

            val isLong = dayOffset == cycleLengthDays - 2
            val engLoad = when {
                useQuality -> 68.0
                isLong -> 76.0
                else -> 48.0
            }
            val chaLoad = when {
                useQuality -> 64.0
                isLong -> 82.0
                else -> 50.0
            }

            workouts += PlannedWorkoutEntity(
                id = "$planId-d$dayIndex",
                planId = planId,
                microcycleIndex = 1,
                sequenceOrder = dayIndex,
                isDeloadCycle = false,
                phase = phase,
                scheduledLocalDate = dateIso,
                title = chosenPlan.title,
                rationaleCode = if (useQuality) "${decision.method.name}_KEY_SESSION" else "AEROBIC_BASE",
                targetBucket = chosenPlan.targetBucket.name,
                targetSystem = if (useQuality) "DUAL_THRESHOLD" else "ENGINE_CHASSIS_BALANCED",
                stepsJson = chosenPlan.toStepsJson(),
                expectedEngineLoad = engLoad,
                expectedChassisLoad = chaLoad,
                status = PlannedWorkoutStatus.QUEUED,
                linkedEventId = linkedEventId,
            )
        }
        return workouts
    }

    private fun buildStarterFlashcards(
        todayIso: String,
        track: PersonaTrack,
        decision: CoachingMethodDecision,
    ): List<InsightFlashcardEntity> {
        val ceiling = decision.mafCeilingBpm ?: 146
        return listOf(
            InsightFlashcardEntity(
                id = "starter-maf-$todayIso",
                createdLocalDate = todayIso,
                personaTrack = track.name,
                category = InsightCategory.MAF,
                severity = InsightSeverity.TIP,
                metricSnapshotJson = """{"maf_ceiling_bpm":$ceiling,"low_aer_pct":62.0,"confidence":"MED"}""",
                templateHeadline = "Easy aerobic days build your engine",
                templateBody = "Keep easy runs under $ceiling bpm. Slower paces early build capillary density safely.",
            ),
            InsightFlashcardEntity(
                id = "starter-mismatch-$todayIso",
                createdLocalDate = todayIso,
                personaTrack = track.name,
                category = InsightCategory.MISMATCH,
                severity = InsightSeverity.INFO,
                metricSnapshotJson = """{"engine_tsb_entering":2.5,"chassis_tsb_entering":-4.0,"confidence":"MED"}""",
                templateHeadline = "Engine & Chassis tracked separately",
                templateBody = "Heart fitness takes 42 days to shift; leg resilience adapts faster over 28 days.",
            ),
            InsightFlashcardEntity(
                id = "starter-myth-$todayIso",
                createdLocalDate = todayIso,
                personaTrack = track.name,
                category = InsightCategory.MYTH,
                severity = InsightSeverity.INFO,
                metricSnapshotJson = """{"low_aer_pct":65.0,"confidence":"HIGH"}""",
                templateHeadline = "80% easy time ≠ 80% TRIMP load",
                templateBody = "Running 80% of minutes easy yields about 58–68% of total heart-rate load.",
            ),
        )
    }

    private fun deriveEasyPaceSecPerKm(activities: List<ActivityEntity>): Double? {
        val runPaces = activities
            .filter { act ->
                act.sportKey in setOf("RUNNING", "ROAD_RUN", "TRAIL_RUN", "TRACK_RUN") &&
                    (act.avgPaceSecPerKm ?: 0.0) in 180.0..600.0 &&
                    act.durationActiveS >= 1200
            }
            .mapNotNull { it.avgPaceSecPerKm }
            .sorted()
        return runPaces.getOrNull(runPaces.size / 2)
    }

    companion object {
        const val TAG_ONBOARDING_IMPORT = "onboarding_fit_import"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return OnboardingViewModel(container) as T
                }
            }
    }
}
