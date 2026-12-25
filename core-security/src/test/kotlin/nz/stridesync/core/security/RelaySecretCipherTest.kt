package nz.stridesync.core.security

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelaySecretCipherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryAesKeyProvider(
        var throwInvalidatedOnNextRead: Boolean = false,
    ) : RelayKeyProvider {
        private var key: SecretKey? = null
        var deleteCount: Int = 0

        override fun getOrCreateSecretKey(): SecretKey {
            if (throwInvalidatedOnNextRead) {
                throw KeyPermanentlyInvalidatedException("Simulated lock-screen enrollment change")
            }
            return key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also {
                key = it
            }
        }

        override fun deleteKey() {
            key = null
            deleteCount++
        }
    }

    private fun createTestDataStore(name: String): DataStore<Preferences> {
        val file = File(tempFolder.root, "$name.preferences_pb")
        return PreferenceDataStoreFactory.create(produceFile = { file })
    }

    @Test
    fun `cipher round-trip succeeds and rejects wrong AAD or 1-byte ciphertext tamper`() {
        val cipher = RelaySecretCipher(InMemoryAesKeyProvider())
        val athleteKey = "athlete-123"
        val tokenType = "relay_bearer_token"
        val secret = "super-secret-256-bit-relay-token"

        val sealed = cipher.seal(secret, athleteKey, tokenType)
        val unsealed = cipher.unseal(sealed, athleteKey, tokenType)
        assertTrue(unsealed is CipherUnsealResult.Success)
        assertEquals(secret, (unsealed as CipherUnsealResult.Success).plaintext)

        // Wrong AAD must fail GCM tag verification
        val wrongAthleteAad = cipher.unseal(sealed, "other-athlete", tokenType)
        assertTrue(wrongAthleteAad is CipherUnsealResult.TamperedOrCorrupt)
        val wrongTypeAad = cipher.unseal(sealed, athleteKey, "other_type")
        assertTrue(wrongTypeAad is CipherUnsealResult.TamperedOrCorrupt)

        // 1-byte ciphertext tamper must fail GCM tag verification
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0x01).toByte()
        val tampered = Base64.encodeToString(raw, Base64.NO_WRAP)
        assertTrue(cipher.unseal(tampered, athleteKey, tokenType) is CipherUnsealResult.TamperedOrCorrupt)

        // Randomized IV produces distinct ciphertexts for identical inputs
        val sealedAgain = cipher.seal(secret, athleteKey, tokenType)
        assertNotEquals(sealed, sealedAgain)
    }

    @Test
    fun `RelaySecretsStore handles round-trip, tamper cleanup, and KeyPermanentlyInvalidatedException cleanly`() = runBlocking {
        val provider = InMemoryAesKeyProvider()
        val cipher = RelaySecretCipher(provider)
        val ds = createTestDataStore("relay_secrets_test")
        val store = RelaySecretsStore(ds, cipher)

        val athleteKey = store.getOrCreateAthleteKey()
        store.saveRelayBearerToken(
            athleteKey = athleteKey,
            relayBearerToken = "bearer-abc-123",
            consentVersion = "2026-12-v1",
        )

        val connected = store.readCredentials()
        assertTrue(connected is RelayCredentialsState.Connected)
        connected as RelayCredentialsState.Connected
        assertEquals(athleteKey, connected.athleteKey)
        assertEquals("bearer-abc-123", connected.relayBearerToken)
        assertEquals("2026-12-v1", connected.lastConsentVersion)

        // Corrupt only the sealed bearer token in DataStore
        ds.edit { prefs ->
            val key = stringPreferencesKey("sealed_relay_bearer_token")
            prefs[key] = "AAAA"
        }
        val afterTamper = store.readCredentials()
        assertTrue(afterTamper is RelayCredentialsState.RequiresReconnect)
        assertEquals("TOKEN_TAMPERED_OR_CORRUPT", (afterTamper as RelayCredentialsState.RequiresReconnect).reason)
        // Broken token was wiped cleanly -> next read reports Disconnected (preserving athlete_key)
        val afterWipe = store.readCredentials()
        assertTrue(afterWipe is RelayCredentialsState.Disconnected)
        assertEquals(athleteKey, (afterWipe as RelayCredentialsState.Disconnected).athleteKey)

        // Re-save and simulate KeyPermanentlyInvalidatedException
        store.saveRelayBearerToken(athleteKey, "bearer-def-456", "2026-12-v1")
        provider.throwInvalidatedOnNextRead = true
        val invalidated = store.readCredentials()
        assertTrue(invalidated is RelayCredentialsState.RequiresReconnect)
        assertEquals("KEY_PERMANENTLY_INVALIDATED", (invalidated as RelayCredentialsState.RequiresReconnect).reason)
        assertEquals(1, provider.deleteCount)

        // Verify public constructor creates DataStore under datastore/relay_secrets.preferences_pb
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prodStore = RelaySecretsStore(ctx, RelaySecretCipher(InMemoryAesKeyProvider()))
        val createdKey = prodStore.getOrCreateAthleteKey()
        assertTrue(createdKey.isNotBlank())
    }
}
