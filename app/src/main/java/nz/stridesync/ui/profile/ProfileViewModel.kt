package nz.stridesync.ui.profile

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.stridesync.AppContainer
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.backup.PortableExportOutcome
import nz.stridesync.core.database.backup.PortableRestoreOutcome
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.core.database.entity.SyncStateEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.data.DebugInsightsSampleSeeder
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.sync.BackfillWorker
import nz.stridesync.sync.OAuthClaimResult
import nz.stridesync.sync.SyncWorker
import nz.stridesync.sync.WorkoutPushCoordinator
import nz.stridesync.ui.AppChromeViewModel
import nz.stridesync.ui.components.stageInputUrisToAppStorage
import nz.stridesync.ui.preferences.AppThemeMode
import nz.stridesync.ui.preferences.UiPreferences
import java.time.LocalDate

data class BackupFeedback(
    val isBusy: Boolean = false,
    val successMessage: String? = null,
    val errorMessage: String? = null,
    val requiresReloadAfterRestore: Boolean = false,
    val promptGarminReconnect: Boolean = false,
)

data class FitImportFeedback(
    val isImporting: Boolean = false,
    val scanned: Int = 0,
    val imported: Int = 0,
    val merged: Int = 0,
    val recomputedDays: Int = 0,
    val message: String? = null,
    val error: String? = null,
)

data class ProfileUiState(
    val profile: AthleteProfileEntity? = null,
    val syncState: SyncStateEntity? = null,
    val sportMultipliers: List<SportMultiplierEntity> = SportMultiplierSeeds.DEFAULTS,
    val hrHistory: List<HrZoneHistoryEntity> = emptyList(),
    val uiPreferences: UiPreferences = UiPreferences(),
    val credentialsState: RelayCredentialsState = RelayCredentialsState.Disconnected(null, null),
    val garminAwaitingBrowser: Boolean = false,
    val portalVerified: Boolean = WorkoutPushCoordinator.isPortalConstantsVerified(),
    val isSyncRunning: Boolean = false,
    val syncMessage: String? = null,
    val garminActionMessage: String? = null,
    val backupFeedback: BackupFeedback = BackupFeedback(),
    val fitImportFeedback: FitImportFeedback = FitImportFeedback(),
    val debugSeedMessage: String? = null,
)

class ProfileViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val credentialsFlow = MutableStateFlow<RelayCredentialsState>(
        RelayCredentialsState.Disconnected(null, null),
    )
    private val garminAwaitingBrowserFlow = MutableStateFlow(false)
    private val syncMessageFlow = MutableStateFlow<String?>(null)
    private val garminMessageFlow = MutableStateFlow<String?>(null)
    private val backupFeedbackFlow = MutableStateFlow(BackupFeedback())
    private val fitImportFeedbackFlow = MutableStateFlow(FitImportFeedback())
    private val debugSeedMessageFlow = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            container.secretsStore.observeCredentials().collect { creds ->
                credentialsFlow.value = creds
                if (creds is RelayCredentialsState.Connected) {
                    garminAwaitingBrowserFlow.value = false
                }
            }
        }
    }

    private val syncWorkFlow = container.workManager
        .getWorkInfosForUniqueWorkFlow(AppChromeViewModel.UNIQUE_SYNC_WORK)

    private val dbCombinedFlow = combine(
        container.database.athleteAndSyncDao().observeProfile(),
        container.database.athleteAndSyncDao().observeSyncState(),
        container.database.athleteAndSyncDao().observeAllSportMultipliers(),
        container.database.athleteAndSyncDao().observeAllHrZoneHistory(),
        container.uiPreferencesStore.preferencesFlow,
    ) { profile, syncState, multipliers, hrHistory, prefs ->
        DbBundle(profile, syncState, multipliers, hrHistory, prefs)
    }

    private val msgBundleFlow = combine(
        garminAwaitingBrowserFlow,
        syncMessageFlow,
        garminMessageFlow,
    ) { awaiting, syncMsg, garminMsg ->
        Triple(awaiting, syncMsg, garminMsg)
    }

    private val statusCombinedFlow = combine(
        credentialsFlow,
        syncWorkFlow,
        msgBundleFlow,
        combine(backupFeedbackFlow, fitImportFeedbackFlow, debugSeedMessageFlow) { b, f, d -> Triple(b, f, d) },
    ) { creds, syncWorks, (awaiting, syncMsg, garminMsg), (backup, fitImport, debugMsg) ->
        StatusBundle(creds, awaiting, syncWorks, syncMsg, garminMsg, backup, fitImport, debugMsg)
    }

    val uiState: StateFlow<ProfileUiState> = combine(dbCombinedFlow, statusCombinedFlow) { db, st ->
        val running = st.syncWorks.any {
            it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
        }
        ProfileUiState(
            profile = db.profile,
            syncState = db.syncState,
            sportMultipliers = db.multipliers.ifEmpty { SportMultiplierSeeds.DEFAULTS },
            hrHistory = db.hrHistory,
            uiPreferences = db.prefs,
            credentialsState = st.creds,
            garminAwaitingBrowser = st.garminAwaitingBrowser,
            portalVerified = WorkoutPushCoordinator.isPortalConstantsVerified(),
            isSyncRunning = running,
            syncMessage = st.syncMsg,
            garminActionMessage = st.garminMsg,
            backupFeedback = st.backup,
            fitImportFeedback = st.fitImport,
            debugSeedMessage = st.debugMsg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileUiState(),
    )

    fun seedDebugInsightsSample(days: Int) {
        viewModelScope.launch {
            debugSeedMessageFlow.value = "Seeding $days-day sample dataset..."
            runCatching {
                DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = days)
            }.onSuccess {
                debugSeedMessageFlow.value = "Seeded $days-day sample dataset (HIGH/LOW, mismatch, heat, dynamics, downhill Q4)."
            }.onFailure { err ->
                debugSeedMessageFlow.value = "Seed failed: ${err.message}"
            }
        }
    }

    fun refreshCredentials() {
        viewModelScope.launch {
            credentialsFlow.value = container.secretsStore.readCredentials()
        }
    }

    fun setUnitSystem(unitSystem: UnitSystem) {
        val current = uiState.value.profile ?: return
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertProfile(
                current.copy(
                    unitSystem = unitSystem,
                    updatedUtc = System.currentTimeMillis() / 1000L,
                ),
            )
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            container.uiPreferencesStore.setThemeMode(mode)
        }
    }

    fun setCoachNarratorEnabled(enabled: Boolean) {
        val current = uiState.value.profile ?: return
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertProfile(
                current.copy(
                    coachNarratorEnabled = enabled,
                    updatedUtc = System.currentTimeMillis() / 1000L,
                ),
            )
        }
    }

    fun saveHrAnchors(
        lthrBpm: Int?,
        maxHrBpm: Int?,
        restingHrBpm: Int?,
        ageYears: Int?,
        mafModifier: MafModifier,
        sexBand: SexCoefficientBand,
        onSaved: () -> Unit,
    ) {
        val current = uiState.value.profile ?: return
        val todayIso = LocalDate.now().toString()
        val nowUtc = System.currentTimeMillis() / 1000L
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertProfile(
                current.copy(
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                    restingHrBaseline = restingHrBpm,
                    ageYears = ageYears,
                    mafModifier = mafModifier.bpmOffset,
                    sexCoefficientBand = sexBand,
                    hrAnchorSource = "MANUAL",
                    updatedUtc = nowUtc,
                ),
            )
            container.database.athleteAndSyncDao().insertHrZoneHistory(
                HrZoneHistoryEntity(
                    effectiveFromLocal = todayIso,
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                    restingHrBpm = restingHrBpm,
                    source = "MANUAL",
                ),
            )
            container.database.athleteAndSyncDao().ensureSyncStateRow()
            container.database.athleteAndSyncDao().markDirtyDate(todayIso)
            container.recomputeCoordinator.recomputeIfDirty()
            onSaved()
        }
    }

    fun resolvePendingMaxHr(acceptNew: Boolean) {
        val current = uiState.value.profile ?: return
        val pending = current.pendingMaxHrBpm ?: return
        val todayIso = LocalDate.now().toString()
        val nowUtc = System.currentTimeMillis() / 1000L
        viewModelScope.launch {
            if (acceptNew) {
                container.database.athleteAndSyncDao().upsertProfile(
                    current.copy(
                        maxHrBpm = pending,
                        pendingMaxHrBpm = null,
                        pendingMaxHrActId = null,
                        updatedUtc = nowUtc,
                    ),
                )
                container.database.athleteAndSyncDao().insertHrZoneHistory(
                    HrZoneHistoryEntity(
                        effectiveFromLocal = todayIso,
                        lthrBpm = current.lthrBpm,
                        maxHrBpm = pending,
                        restingHrBpm = current.restingHrBaseline,
                        source = "ATHLETE_CONFIRMED",
                    ),
                )
                container.database.athleteAndSyncDao().markDirtyDate(todayIso)
                container.recomputeCoordinator.recomputeIfDirty()
            } else {
                container.database.athleteAndSyncDao().upsertProfile(
                    current.copy(
                        pendingMaxHrBpm = null,
                        pendingMaxHrActId = null,
                        updatedUtc = nowUtc,
                    ),
                )
            }
        }
    }

    fun saveSportMultipliers(items: List<SportMultiplierEntity>, onSaved: () -> Unit) {
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertSportMultipliers(items)
            onSaved()
        }
    }

    fun resetSportMultipliers() {
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertSportMultipliers(SportMultiplierSeeds.DEFAULTS)
        }
    }

    fun triggerRelaySync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag(AppChromeViewModel.TAG_SYNC_PULL)
            .build()
        container.workManager.enqueueUniqueWork(
            AppChromeViewModel.UNIQUE_SYNC_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
        syncMessageFlow.value = "Sync queued with Cloudflare relay..."
        viewModelScope.launch {
            container.workManager.getWorkInfoByIdFlow(request.id).collect { info ->
                if (info == null) return@collect
                when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        val pulled = info.outputData.getInt(SyncWorker.KEY_PULLED_EVENTS, 0)
                        val acked = info.outputData.getInt(SyncWorker.KEY_ACKED_EVENTS, 0)
                        syncMessageFlow.value = "Synced $pulled events ($acked acked)."
                    }
                    WorkInfo.State.FAILED -> {
                        val err = info.outputData.getString(SyncWorker.KEY_ERROR) ?: "Sync failed"
                        syncMessageFlow.value = "Sync requires attention: $err"
                    }
                    else -> Unit
                }
            }
        }
    }

    fun exportBackupToUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            backupFeedbackFlow.value = BackupFeedback(isBusy = true)
            val outcome = withContext(Dispatchers.IO) {
                val stream = container.appContext.contentResolver.openOutputStream(uri)
                    ?: return@withContext PortableExportOutcome.Failure("Unable to open destination file.")
                stream.use { out ->
                    container.backupManager.exportBackup(
                        database = container.database,
                        outputStream = out,
                        passphrase = passphrase,
                    )
                }
            }
            when (outcome) {
                is PortableExportOutcome.Success -> {
                    container.uiPreferencesStore.recordBackupExported()
                    backupFeedbackFlow.value = BackupFeedback(
                        isBusy = false,
                        successMessage = "Exported ${outcome.manifest.activityCount} activities & ${outcome.manifest.eventCount} events (${outcome.bytesWritten / 1024} KB). OAuth/Keystore secrets excluded.",
                    )
                }
                is PortableExportOutcome.Failure -> {
                    backupFeedbackFlow.value = BackupFeedback(
                        isBusy = false,
                        errorMessage = outcome.reason,
                    )
                }
            }
        }
    }

    fun restoreBackupFromUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            backupFeedbackFlow.value = BackupFeedback(isBusy = true)
            val outcome = withContext(Dispatchers.IO) {
                val stream = container.appContext.contentResolver.openInputStream(uri)
                    ?: return@withContext PortableRestoreOutcome.Failure("Unable to open .ssbackup file.")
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
                    backupFeedbackFlow.value = BackupFeedback(
                        isBusy = false,
                        successMessage = "Restored ${outcome.manifest.activityCount} activities & ${outcome.manifest.eventCount} events.",
                        requiresReloadAfterRestore = true,
                        promptGarminReconnect = outcome.promptGarminReconnect,
                    )
                }
                is PortableRestoreOutcome.Failure -> {
                    backupFeedbackFlow.value = BackupFeedback(
                        isBusy = false,
                        errorMessage = outcome.reason,
                    )
                }
            }
        }
    }

    fun connectGarmin(activityContext: Context) {
        viewModelScope.launch {
            when (val res = container.oauthCoordinator.prepareAndLaunchCustomTab(activityContext)) {
                is OAuthClaimResult.BrowserLaunched -> {
                    garminAwaitingBrowserFlow.value = true
                    garminMessageFlow.value = "Finish Garmin authorisation in Chrome, then return here or tap Verify Connection."
                }
                is OAuthClaimResult.Connected -> {
                    garminAwaitingBrowserFlow.value = false
                    garminMessageFlow.value = "Garmin Connect linked via relay."
                    refreshCredentials()
                }
                is OAuthClaimResult.PortalUnverified -> {
                    garminAwaitingBrowserFlow.value = false
                    garminMessageFlow.value = "Relay URL unverified (${res.authorizeUrl})."
                }
                is OAuthClaimResult.Failed -> {
                    garminAwaitingBrowserFlow.value = false
                    garminMessageFlow.value = res.reason
                }
            }
        }
    }

    fun verifyGarminConnection() {
        viewModelScope.launch {
            when (val res = container.oauthCoordinator.handleOAuthSuccessCallback()) {
                is OAuthClaimResult.Connected -> {
                    garminAwaitingBrowserFlow.value = false
                    garminMessageFlow.value = "Garmin Connect confirmed! Ready to sync."
                    refreshCredentials()
                    triggerRelaySync()
                }
                is OAuthClaimResult.Failed -> {
                    garminMessageFlow.value = "Not confirmed yet (${res.reason}). Complete Garmin login in Chrome first."
                }
                else -> Unit
            }
        }
    }

    fun disconnectGarmin() {
        viewModelScope.launch {
            val creds = container.secretsStore.readCredentials()
            if (creds is RelayCredentialsState.Connected) {
                runCatching {
                    if (nz.stridesync.sync.GarminOAuthCoordinator.isDirectToken(creds.relayBearerToken)) {
                        container.apiClient.deleteDirectConnection(
                            userId = creds.athleteKey,
                            bearerToken = nz.stridesync.sync.GarminOAuthCoordinator.extractRawDirectBearer(
                                creds.relayBearerToken,
                            ),
                        )
                    } else {
                        container.apiClient.disconnect(creds.relayBearerToken)
                    }
                }
            }
            container.secretsStore.clearRelayBearerTokenOnly()
            refreshCredentials()
            garminMessageFlow.value = "Disconnected Garmin relay token on-device. Local Room history remains intact."
        }
    }

    fun reportFitImportError(message: String) {
        fitImportFeedbackFlow.value = FitImportFeedback(isImporting = false, error = message)
    }

    fun importFitDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        fitImportFeedbackFlow.value = FitImportFeedback(isImporting = true)

        viewModelScope.launch {
            val stagedUris = withContext(Dispatchers.IO) {
                stageInputUrisToAppStorage(container.appContext, uris)
            }
            if (stagedUris.isEmpty()) {
                fitImportFeedbackFlow.value = FitImportFeedback(
                    isImporting = false,
                    error = "Selected file was empty or unreadable.",
                )
                return@launch
            }

            val inputData = Data.Builder()
                .putStringArray(BackfillWorker.KEY_INPUT_URIS, stagedUris.map { it.toString() }.toTypedArray())
                .build()
            val request = OneTimeWorkRequestBuilder<BackfillWorker>()
                .setInputData(inputData)
                .addTag("profile_fit_import")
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
                        fitImportFeedbackFlow.update {
                            it.copy(
                                isImporting = true,
                                scanned = maxOf(it.scanned, scanned),
                                imported = maxOf(it.imported, imported),
                            )
                        }
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        val finalScanned = info.outputData.getInt(BackfillWorker.KEY_FILES_SCANNED, scanned)
                        val finalImported = info.outputData.getInt(BackfillWorker.KEY_IMPORTED_COUNT, imported)
                        val merged = info.outputData.getInt(BackfillWorker.KEY_MERGED_COUNT, 0)
                        val days = info.outputData.getInt(BackfillWorker.KEY_RECOMPUTED_DAYS, 0)
                        fitImportFeedbackFlow.value = FitImportFeedback(
                            isImporting = false,
                            scanned = finalScanned,
                            imported = finalImported,
                            merged = merged,
                            recomputedDays = days,
                            message = "Imported $finalImported activities ($merged merged), recomputed $days days.",
                        )
                    }
                    WorkInfo.State.FAILED,
                    WorkInfo.State.CANCELLED,
                    -> {
                        val err = info.outputData.getString(BackfillWorker.KEY_ERROR) ?: "Import failed"
                        fitImportFeedbackFlow.value = FitImportFeedback(isImporting = false, error = err)
                    }
                    else -> Unit
                }
            }
        }
    }

    private data class DbBundle(
        val profile: AthleteProfileEntity?,
        val syncState: SyncStateEntity?,
        val multipliers: List<SportMultiplierEntity>,
        val hrHistory: List<HrZoneHistoryEntity>,
        val prefs: UiPreferences,
    )

    private data class StatusBundle(
        val creds: RelayCredentialsState,
        val garminAwaitingBrowser: Boolean,
        val syncWorks: List<WorkInfo>,
        val syncMsg: String?,
        val garminMsg: String?,
        val backup: BackupFeedback,
        val fitImport: FitImportFeedback,
        val debugMsg: String?,
    )

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ProfileViewModel(container) as T
                }
            }
    }
}
