package nz.stridesync.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface RelayKeyProvider {
    fun getOrCreateSecretKey(): SecretKey
    fun deleteKey()
}

class AndroidKeyStoreRelayKeyProvider(
    private val alias: String = RelaySecretCipher.KEY_ALIAS,
) : RelayKeyProvider {

    override fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun deleteKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(alias)) {
            keyStore.deleteEntry(alias)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

sealed interface CipherUnsealResult {
    data class Success(val plaintext: String) : CipherUnsealResult
    data class KeyInvalidated(val cause: Throwable) : CipherUnsealResult
    data class TamperedOrCorrupt(val cause: Throwable) : CipherUnsealResult
}

/**
 * AndroidKeyStore AES-256-GCM cipher sealing relay secrets with AAD ("athlete_key|token_type").
 * Never uses deprecated EncryptedSharedPreferences.
 */
class RelaySecretCipher internal constructor(
    private val keyProvider: RelayKeyProvider,
) {
    constructor() : this(AndroidKeyStoreRelayKeyProvider())

    fun seal(plaintext: String, athleteKey: String, tokenType: String): String {
        val key = keyProvider.getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(buildAad(athleteKey, tokenType))

        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "Expected 12-byte GCM IV, got ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val envelope = ByteArray(2 + iv.size + ciphertext.size)
        envelope[0] = FORMAT_VERSION
        envelope[1] = iv.size.toByte()
        iv.copyInto(envelope, destinationOffset = 2)
        ciphertext.copyInto(envelope, destinationOffset = 2 + iv.size)
        return Base64.encodeToString(envelope, Base64.NO_WRAP)
    }

    fun unseal(sealedBase64: String, athleteKey: String, tokenType: String): CipherUnsealResult {
        return try {
            val envelope = Base64.decode(sealedBase64, Base64.NO_WRAP)
            if (envelope.size < 2 + GCM_IV_BYTES + 16 || envelope[0] != FORMAT_VERSION) {
                return CipherUnsealResult.TamperedOrCorrupt(IllegalArgumentException("Invalid sealed token envelope"))
            }
            val ivLen = envelope[1].toInt() and 0xFF
            if (ivLen != GCM_IV_BYTES || envelope.size <= 2 + ivLen + 16) {
                return CipherUnsealResult.TamperedOrCorrupt(IllegalArgumentException("Invalid IV length $ivLen"))
            }
            val iv = envelope.copyOfRange(2, 2 + ivLen)
            val ciphertext = envelope.copyOfRange(2 + ivLen, envelope.size)

            val key = keyProvider.getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildAad(athleteKey, tokenType))
            val plainBytes = cipher.doFinal(ciphertext)
            CipherUnsealResult.Success(String(plainBytes, Charsets.UTF_8))
        } catch (e: KeyPermanentlyInvalidatedException) {
            runCatching { keyProvider.deleteKey() }
            CipherUnsealResult.KeyInvalidated(e)
        } catch (e: AEADBadTagException) {
            CipherUnsealResult.TamperedOrCorrupt(e)
        } catch (e: GeneralSecurityException) {
            CipherUnsealResult.TamperedOrCorrupt(e)
        } catch (e: IllegalArgumentException) {
            CipherUnsealResult.TamperedOrCorrupt(e)
        }
    }

    fun deleteKeyQuietly() {
        runCatching { keyProvider.deleteKey() }
    }

    companion object {
        const val KEY_ALIAS = "stridesync_relay_token_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val GCM_IV_BYTES = 12
        private const val FORMAT_VERSION: Byte = 1

        fun buildAad(athleteKey: String, tokenType: String): ByteArray {
            return "$athleteKey|$tokenType".toByteArray(Charsets.UTF_8)
        }
    }
}
