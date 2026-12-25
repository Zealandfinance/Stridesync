package nz.stridesync

import android.app.Application
import android.content.Context
import androidx.work.WorkManager
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.backup.PortableBackupManager
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.data.ActivityRepository
import nz.stridesync.data.DirtyDateRecomputeCoordinator
import nz.stridesync.sync.GarminOAuthCoordinator
import nz.stridesync.sync.RelayApiClient
import nz.stridesync.sync.RelayCoachNarrator
import nz.stridesync.sync.WorkoutPushCoordinator
import nz.stridesync.ui.preferences.UiPreferencesStore

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    private val defaultDatabase: StrideSyncDatabase by lazy {
        StrideSyncDatabase.create(appContext)
    }

    @Volatile
    private var overriddenDatabase: StrideSyncDatabase? = null

    val database: StrideSyncDatabase
        get() = overriddenDatabase ?: defaultDatabase

    val secretsStore: RelaySecretsStore by lazy { RelaySecretsStore(appContext) }
    val apiClient: RelayApiClient by lazy { RelayApiClient() }
    val uiPreferencesStore: UiPreferencesStore by lazy { UiPreferencesStore(appContext) }

    @Volatile
    private var cachedActivityRepository: ActivityRepository? = null
    val activityRepository: ActivityRepository
        get() = cachedActivityRepository ?: ActivityRepository(database).also { cachedActivityRepository = it }

    @Volatile
    private var cachedRecomputeCoordinator: DirtyDateRecomputeCoordinator? = null
    val recomputeCoordinator: DirtyDateRecomputeCoordinator
        get() = cachedRecomputeCoordinator ?: DirtyDateRecomputeCoordinator(database).also {
            cachedRecomputeCoordinator = it
        }

    val oauthCoordinator: GarminOAuthCoordinator by lazy {
        GarminOAuthCoordinator(secretsStore, apiClient)
    }

    val coachNarrator: RelayCoachNarrator by lazy {
        RelayCoachNarrator(
            apiClient = apiClient,
            bearerTokenProvider = {
                val raw = (secretsStore.readCredentials() as? RelayCredentialsState.Connected)?.relayBearerToken
                raw?.let { GarminOAuthCoordinator.extractRawDirectBearer(it) ?: it }
            },
            isEnabled = false,
            userIdProvider = {
                (secretsStore.readCredentials() as? RelayCredentialsState.Connected)?.athleteKey
            },
        )
    }

    @Volatile
    private var cachedWorkoutPushCoordinator: WorkoutPushCoordinator? = null
    val workoutPushCoordinator: WorkoutPushCoordinator
        get() = cachedWorkoutPushCoordinator ?: WorkoutPushCoordinator(
            secretsStore = secretsStore,
            apiClient = apiClient,
            database = database,
        ).also { cachedWorkoutPushCoordinator = it }

    val backupManager: PortableBackupManager by lazy { PortableBackupManager(appContext) }
    val workManager: WorkManager by lazy { WorkManager.getInstance(appContext) }

    fun replaceRestoredDatabase(newDatabase: StrideSyncDatabase) {
        overriddenDatabase = newDatabase
        cachedActivityRepository = ActivityRepository(newDatabase)
        cachedRecomputeCoordinator = DirtyDateRecomputeCoordinator(newDatabase)
        cachedWorkoutPushCoordinator = WorkoutPushCoordinator(
            secretsStore = secretsStore,
            apiClient = apiClient,
            database = newDatabase,
        )
    }
}

class StrideSyncApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
