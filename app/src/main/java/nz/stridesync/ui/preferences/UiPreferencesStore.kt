package nz.stridesync.ui.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppThemeMode {
    DARK,
    LIGHT,
}

data class UiPreferences(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val lastBackupUtc: Long? = null,
    val dismissedDualTaperAdvisory: Boolean = false,
)

/**
 * Stores non-sensitive UI preferences (theme mode, UI dismissal flags, last backup timestamp).
 * Strictly separate from datastore/relay_secrets.preferences_pb.
 */
class UiPreferencesStore(context: Context) {
    private val dataStore: DataStore<Preferences> = SharedUiStore.get(context.applicationContext)

    val preferencesFlow: Flow<UiPreferences> = dataStore.data.map { prefs ->
        val mode = runCatching {
            prefs[KEY_THEME_MODE]?.let { AppThemeMode.valueOf(it) }
        }.getOrNull() ?: AppThemeMode.DARK
        UiPreferences(
            themeMode = mode,
            lastBackupUtc = prefs[KEY_LAST_BACKUP_UTC],
            dismissedDualTaperAdvisory = prefs[KEY_DISMISSED_DUAL_TAPER] ?: false,
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun recordBackupExported(epochUtc: Long = System.currentTimeMillis() / 1000L) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_BACKUP_UTC] = epochUtc
        }
    }

    suspend fun dismissDualTaperAdvisory(dismissed: Boolean = true) {
        dataStore.edit { prefs ->
            prefs[KEY_DISMISSED_DUAL_TAPER] = dismissed
        }
    }

    private object SharedUiStore {
        @Volatile
        private var instance: DataStore<Preferences>? = null

        fun get(appContext: Context): DataStore<Preferences> {
            return instance ?: synchronized(this) {
                instance ?: PreferenceDataStoreFactory.create(
                    produceFile = { appContext.preferencesDataStoreFile("ui_preferences") },
                ).also { instance = it }
            }
        }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_LAST_BACKUP_UTC = longPreferencesKey("last_backup_utc")
        private val KEY_DISMISSED_DUAL_TAPER = booleanPreferencesKey("dismissed_dual_taper")
    }
}
