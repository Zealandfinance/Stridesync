package nz.stridesync.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

sealed interface RelayCredentialsState {
    data class Connected(
        val athleteKey: String,
        val relayBearerToken: String,
        val lastConsentVersion: String?,
    ) : RelayCredentialsState

    data class Disconnected(
        val athleteKey: String?,
        val lastConsentVersion: String?,
    ) : RelayCredentialsState

    data class RequiresReconnect(
        val athleteKey: String?,
        val lastConsentVersion: String?,
        val reason: String,
    ) : RelayCredentialsState
}

/**
 * Jetpack DataStore wrapper storing only sealed athlete_key, relay_bearer_token,
 * and last_consent_version under datastore/relay_secrets.preferences_pb (excluded from cloud backup).
 * Handles KeyPermanentlyInvalidatedException / AEADBadTagException by wiping only the broken
 * token blob while leaving Room intact.
 */
class RelaySecretsStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val cipher: RelaySecretCipher,
) {
    constructor(context: Context, cipher: RelaySecretCipher = RelaySecretCipher()) : this(
        dataStore = SharedStoreRegistry.get(context.applicationContext),
        cipher = cipher,
    )

    fun observeCredentials(): Flow<RelayCredentialsState> =
        dataStore.data.map { prefs -> resolveCredentials(prefs, wipeOnError = false) }

    suspend fun getOrCreateAthleteKey(): String {
        val prefs = dataStore.data.first()
        val sealedKey = prefs[KEY_SEALED_ATHLETE_KEY]
        if (sealedKey != null) {
            when (val res = cipher.unseal(sealedKey, GLOBAL_AAD_SCOPE, TOKEN_TYPE_ATHLETE_KEY)) {
                is CipherUnsealResult.Success -> return res.plaintext
                is CipherUnsealResult.KeyInvalidated,
                is CipherUnsealResult.TamperedOrCorrupt,
                -> {
                    // Wipe only broken secrets; leave Room DB intact.
                    clearAllSecrets()
                }
            }
        }
        val freshKey = UUID.randomUUID().toString()
        val encrypted = cipher.seal(freshKey, GLOBAL_AAD_SCOPE, TOKEN_TYPE_ATHLETE_KEY)
        dataStore.edit { mutable ->
            mutable[KEY_SEALED_ATHLETE_KEY] = encrypted
        }
        return freshKey
    }

    suspend fun saveRelayBearerToken(
        athleteKey: String,
        relayBearerToken: String,
        consentVersion: String,
    ) {
        val sealedAthlete = cipher.seal(athleteKey, GLOBAL_AAD_SCOPE, TOKEN_TYPE_ATHLETE_KEY)
        val sealedToken = cipher.seal(relayBearerToken, athleteKey, TOKEN_TYPE_RELAY_BEARER)
        dataStore.edit { prefs ->
            prefs[KEY_SEALED_ATHLETE_KEY] = sealedAthlete
            prefs[KEY_SEALED_RELAY_BEARER_TOKEN] = sealedToken
            prefs[KEY_LAST_CONSENT_VERSION] = consentVersion
        }
    }

    suspend fun readCredentials(): RelayCredentialsState {
        return resolveCredentials(dataStore.data.first(), wipeOnError = true)
    }

    private suspend fun resolveCredentials(
        prefs: Preferences,
        wipeOnError: Boolean,
    ): RelayCredentialsState {
        val consentVersion = prefs[KEY_LAST_CONSENT_VERSION]
        val sealedAthlete = prefs[KEY_SEALED_ATHLETE_KEY]
        val sealedBearer = prefs[KEY_SEALED_RELAY_BEARER_TOKEN]

        if (sealedAthlete == null) {
            return RelayCredentialsState.Disconnected(
                athleteKey = null,
                lastConsentVersion = consentVersion,
            )
        }

        val athleteKey = when (
            val athleteRes = cipher.unseal(sealedAthlete, GLOBAL_AAD_SCOPE, TOKEN_TYPE_ATHLETE_KEY)
        ) {
            is CipherUnsealResult.Success -> athleteRes.plaintext
            is CipherUnsealResult.KeyInvalidated -> {
                if (wipeOnError) clearBearerAndAthlete()
                return RelayCredentialsState.RequiresReconnect(
                    athleteKey = null,
                    lastConsentVersion = consentVersion,
                    reason = "KEY_PERMANENTLY_INVALIDATED",
                )
            }
            is CipherUnsealResult.TamperedOrCorrupt -> {
                if (wipeOnError) clearBearerAndAthlete()
                return RelayCredentialsState.RequiresReconnect(
                    athleteKey = null,
                    lastConsentVersion = consentVersion,
                    reason = "SECRET_TAMPERED_OR_CORRUPT",
                )
            }
        }

        if (sealedBearer == null) {
            return RelayCredentialsState.Disconnected(
                athleteKey = athleteKey,
                lastConsentVersion = consentVersion,
            )
        }

        return when (val tokenRes = cipher.unseal(sealedBearer, athleteKey, TOKEN_TYPE_RELAY_BEARER)) {
            is CipherUnsealResult.Success -> RelayCredentialsState.Connected(
                athleteKey = athleteKey,
                relayBearerToken = tokenRes.plaintext,
                lastConsentVersion = consentVersion,
            )
            is CipherUnsealResult.KeyInvalidated -> {
                if (wipeOnError) clearRelayBearerTokenOnly()
                RelayCredentialsState.RequiresReconnect(
                    athleteKey = athleteKey,
                    lastConsentVersion = consentVersion,
                    reason = "KEY_PERMANENTLY_INVALIDATED",
                )
            }
            is CipherUnsealResult.TamperedOrCorrupt -> {
                if (wipeOnError) clearRelayBearerTokenOnly()
                RelayCredentialsState.RequiresReconnect(
                    athleteKey = athleteKey,
                    lastConsentVersion = consentVersion,
                    reason = "TOKEN_TAMPERED_OR_CORRUPT",
                )
            }
        }
    }

    suspend fun clearRelayBearerTokenOnly() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SEALED_RELAY_BEARER_TOKEN)
        }
    }

    suspend fun clearAllSecrets() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SEALED_ATHLETE_KEY)
            prefs.remove(KEY_SEALED_RELAY_BEARER_TOKEN)
            prefs.remove(KEY_LAST_CONSENT_VERSION)
        }
        cipher.deleteKeyQuietly()
    }

    private suspend fun clearBearerAndAthlete() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SEALED_ATHLETE_KEY)
            prefs.remove(KEY_SEALED_RELAY_BEARER_TOKEN)
        }
    }

    private object SharedStoreRegistry {
        @Volatile
        private var instance: DataStore<Preferences>? = null

        fun get(appContext: Context): DataStore<Preferences> {
            return instance ?: synchronized(this) {
                instance ?: PreferenceDataStoreFactory.create(
                    produceFile = { appContext.preferencesDataStoreFile(DATASTORE_FILE_NAME) },
                ).also { instance = it }
            }
        }
    }

    companion object {
        const val DATASTORE_FILE_NAME = "relay_secrets"
        const val TOKEN_TYPE_ATHLETE_KEY = "athlete_key"
        const val TOKEN_TYPE_RELAY_BEARER = "relay_bearer_token"
        private const val GLOBAL_AAD_SCOPE = "stridesync_device"

        private val KEY_SEALED_ATHLETE_KEY = stringPreferencesKey("sealed_athlete_key")
        private val KEY_SEALED_RELAY_BEARER_TOKEN = stringPreferencesKey("sealed_relay_bearer_token")
        private val KEY_LAST_CONSENT_VERSION = stringPreferencesKey("last_consent_version")
    }
}
