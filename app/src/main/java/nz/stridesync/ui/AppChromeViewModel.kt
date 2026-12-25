package nz.stridesync.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import nz.stridesync.AppContainer
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.sync.SyncWorker
import nz.stridesync.ui.preferences.AppThemeMode
import nz.stridesync.ui.preferences.UiPreferences
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class TopBarSyncStatus {
    SYNCED,
    PULLING,
    UNACKED_OR_STALE,
    OFFLINE,
}

data class AppChromeUiState(
    val isLoading: Boolean = true,
    val profile: AthleteProfileEntity? = null,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val cycleLabel: String = "Cycle 1 · Day 1/7",
    val syncStatus: TopBarSyncStatus = TopBarSyncStatus.OFFLINE,
    val syncStatusLabel: String = "Offline",
    val uiPreferences: UiPreferences = UiPreferences(),
)

class AppChromeViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val credentialsStateFlow = container.secretsStore.observeCredentials()

    @Volatile
    private var hasAutoSyncedThisSession = false

    init {
        refreshConnectionState()
    }

    private val syncWorkFlow = container.workManager
        .getWorkInfosForUniqueWorkFlow(UNIQUE_SYNC_WORK)

    val uiState: StateFlow<AppChromeUiState> = combine(
        container.database.athleteAndSyncDao().observeProfile(),
        container.database.athleteAndSyncDao().observeSyncState(),
        container.database.planningAndEventsDao().observeActiveTrainingPlan(),
        container.uiPreferencesStore.preferencesFlow,
        combine(credentialsStateFlow, syncWorkFlow) { creds, workInfos -> creds to workInfos },
    ) { profile, syncState, activePlan, prefs, (creds, workInfos) ->
        val cycleBadge = computeCycleBadge(
            profile = profile,
            planStartLocalDate = activePlan?.startLocalDate,
            planCycleDays = activePlan?.microcycleLengthDays,
        )

        val isPulling = workInfos.any {
            it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
        }
        val isOnline = isNetworkOnline(container.appContext)
        val nowEpoch = System.currentTimeMillis() / 1000L
        val lastPull = syncState?.lastPullUtc
        val staleHours48 = 48L * 3600L

        val (syncStatus, syncLabel) = when {
            isPulling -> TopBarSyncStatus.PULLING to "Pulling"
            creds is RelayCredentialsState.RequiresReconnect ->
                TopBarSyncStatus.UNACKED_OR_STALE to "Reconnect"
            syncState?.earliestDirtyDate != null ->
                TopBarSyncStatus.UNACKED_OR_STALE to "Pending"
            !isOnline && creds !is RelayCredentialsState.Connected ->
                TopBarSyncStatus.OFFLINE to "Offline"
            !isOnline ->
                TopBarSyncStatus.OFFLINE to "Offline"
            creds is RelayCredentialsState.Connected && lastPull != null && (nowEpoch - lastPull) > staleHours48 ->
                TopBarSyncStatus.UNACKED_OR_STALE to "Stale"
            creds is RelayCredentialsState.Connected || (syncState?.importedFitCount ?: 0) > 0 ->
                TopBarSyncStatus.SYNCED to "Synced"
            else -> TopBarSyncStatus.OFFLINE to "Offline"
        }

        AppChromeUiState(
            isLoading = false,
            profile = profile,
            themeMode = prefs.themeMode,
            cycleLabel = cycleBadge,
            syncStatus = syncStatus,
            syncStatusLabel = syncLabel,
            uiPreferences = prefs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppChromeUiState(isLoading = true),
    )

    fun refreshConnectionState() {
        viewModelScope.launch {
            val creds = container.secretsStore.readCredentials()
            if (!hasAutoSyncedThisSession &&
                creds is RelayCredentialsState.Connected &&
                container.database.athleteAndSyncDao().getProfile() != null
            ) {
                hasAutoSyncedThisSession = true
                runCatching { triggerSyncNow() }
            }
        }
    }

    fun togglePersonaTrack() {
        val current = uiState.value.profile ?: return
        val nextTrack = if (current.personaTrack == PersonaTrack.ENGINE_BUILDER) {
            PersonaTrack.TIME_GOAL
        } else {
            PersonaTrack.ENGINE_BUILDER
        }
        viewModelScope.launch {
            container.database.athleteAndSyncDao().upsertProfile(
                current.copy(
                    personaTrack = nextTrack,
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

    fun triggerSyncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag(TAG_SYNC_PULL)
            .build()
        container.workManager.enqueueUniqueWork(
            UNIQUE_SYNC_WORK,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    private fun computeCycleBadge(
        profile: AthleteProfileEntity?,
        planStartLocalDate: String?,
        planCycleDays: Int?,
    ): String {
        val cycleLen = (planCycleDays ?: profile?.microcycleLengthDays ?: 7).coerceIn(7, 14)
        val startDate = planStartLocalDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now()
        val daysElapsed = ChronoUnit.DAYS.between(startDate, LocalDate.now()).coerceAtLeast(0L).toInt()
        val cycleNumber = (daysElapsed / cycleLen) + 1
        val dayInCycle = (daysElapsed % cycleLen) + 1
        return "Cycle $cycleNumber · Day $dayInCycle/$cycleLen"
    }

    private fun isNetworkOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val UNIQUE_SYNC_WORK = "stridesync_relay_sync"
        const val TAG_SYNC_PULL = "sync_pull"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AppChromeViewModel(container) as T
                }
            }
    }
}
