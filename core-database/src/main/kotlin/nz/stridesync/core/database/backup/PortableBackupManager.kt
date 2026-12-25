package nz.stridesync.core.database.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nz.stridesync.core.database.StrideSyncDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class PortableBackupManifest(
    val formatVersion: Int = PortableBackupManager.FORMAT_VERSION,
    val roomSchemaVersion: Int = PortableBackupManager.CURRENT_ROOM_SCHEMA_VERSION,
    val appVersionName: String,
    val createdUtc: Long,
    val kdf: String = PortableBackupManager.KDF_NAME,
    val iterations: Int = PortableBackupManager.PBKDF2_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val activityCount: Int,
    val eventCount: Int,
    val plaintextSha256: String,
)

sealed interface PortableExportOutcome {
    data class Success(val manifest: PortableBackupManifest, val bytesWritten: Long) : PortableExportOutcome
    data class Failure(val reason: String, val cause: Throwable? = null) : PortableExportOutcome
}

sealed interface PortableRestoreOutcome {
    data class Success(
        val database: StrideSyncDatabase,
        val manifest: PortableBackupManifest,
        val promptGarminReconnect: Boolean = true,
    ) : PortableRestoreOutcome

    data class Failure(val reason: String, val cause: Throwable? = null) : PortableRestoreOutcome
}

/**
 * Passphrase-encrypted portable Room backup/restore (.ssbackup v1):
 * - Header: "STRIDESYNC\x01\x00" (12 B) + uint32 BE manifest length (<= 64 KB) + Manifest UTF-8 JSON (AAD) + AES-256-GCM(GZIP(VACUUM INTO snapshot))
 * - KDF: PBKDF2WithHmacSHA256, 310,000 iterations, minimum 10-char passphrase
 * - Zero OAuth/Keystore tokens included; staging plaintext .db always deleted in finally
 */
class PortableBackupManager(
    private val context: Context,
    private val databaseName: String = StrideSyncDatabase.DATABASE_NAME,
    private val appVersionName: String = "1.0",
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val secureRandom = SecureRandom()

    suspend fun exportBackup(
        database: StrideSyncDatabase,
        outputStream: OutputStream,
        passphrase: String,
    ): PortableExportOutcome = withContext(Dispatchers.IO) {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            return@withContext PortableExportOutcome.Failure(
                "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters.",
            )
        }

        val stagingDir = File(context.cacheDir, "ssbackup_staging").apply { mkdirs() }
        val stagingDb = File(stagingDir, "export-${UUID.randomUUID()}.db")
        try {
            if (stagingDb.exists()) stagingDb.delete()

            val activityCount = database.activityDao().getAllActivitiesOrdered().size
            val eventCount = database.planningAndEventsDao().getUpcomingRaceEvents().size

            val escapedPath = stagingDb.absolutePath.replace("'", "''")
            database.openHelper.writableDatabase.execSQL("VACUUM INTO '$escapedPath'")

            val plaintextSha256 = sha256Hex(stagingDb)
            val gzippedBytes = gzipFile(stagingDb)

            val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
            val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
            val key = deriveAesKey(passphrase, salt, PBKDF2_ITERATIONS)

            val manifest = PortableBackupManifest(
                formatVersion = FORMAT_VERSION,
                roomSchemaVersion = CURRENT_ROOM_SCHEMA_VERSION,
                appVersionName = appVersionName,
                createdUtc = System.currentTimeMillis() / 1000L,
                kdf = KDF_NAME,
                iterations = PBKDF2_ITERATIONS,
                saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
                ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
                activityCount = activityCount,
                eventCount = eventCount,
                plaintextSha256 = plaintextSha256,
            )
            val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
            if (manifestBytes.size > MAX_MANIFEST_BYTES) {
                return@withContext PortableExportOutcome.Failure("Manifest exceeds 64 KB limit")
            }

            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(manifestBytes)
            val ciphertext = cipher.doFinal(gzippedBytes)

            val out = DataOutputStream(outputStream)
            out.write(MAGIC_HEADER)
            out.writeInt(manifestBytes.size)
            out.write(manifestBytes)
            out.write(ciphertext)
            out.flush()

            val totalBytes = MAGIC_HEADER.size.toLong() + 4L + manifestBytes.size + ciphertext.size
            PortableExportOutcome.Success(manifest = manifest, bytesWritten = totalBytes)
        } catch (e: Exception) {
            PortableExportOutcome.Failure(e.message ?: "Backup export failed", e)
        } finally {
            shredAndDelete(stagingDb)
        }
    }

    suspend fun restoreBackup(
        currentDatabase: StrideSyncDatabase?,
        inputStream: InputStream,
        passphrase: String,
        databaseFileOverride: File? = null,
        reopenDatabase: (Context) -> StrideSyncDatabase = { ctx -> StrideSyncDatabase.create(ctx) },
    ): PortableRestoreOutcome = withContext(Dispatchers.IO) {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            return@withContext PortableRestoreOutcome.Failure(
                "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters.",
            )
        }

        val stagingDir = File(context.cacheDir, "ssbackup_staging").apply { mkdirs() }
        val stagingDb = File(stagingDir, "restore-${UUID.randomUUID()}.db")

        try {
            val dataIn = DataInputStream(inputStream)
            val header = ByteArray(MAGIC_HEADER.size)
            dataIn.readFully(header)
            if (!header.contentEquals(MAGIC_HEADER)) {
                return@withContext PortableRestoreOutcome.Failure("Invalid .ssbackup magic header")
            }

            val manifestLength = dataIn.readInt()
            if (manifestLength !in 1..MAX_MANIFEST_BYTES) {
                return@withContext PortableRestoreOutcome.Failure("Invalid manifest length: $manifestLength")
            }

            val manifestBytes = ByteArray(manifestLength)
            dataIn.readFully(manifestBytes)

            val manifest = try {
                json.decodeFromString<PortableBackupManifest>(String(manifestBytes, Charsets.UTF_8))
            } catch (e: Exception) {
                return@withContext PortableRestoreOutcome.Failure("Corrupt manifest JSON", e)
            }

            if (manifest.formatVersion != FORMAT_VERSION) {
                return@withContext PortableRestoreOutcome.Failure(
                    "Unsupported backup format version: ${manifest.formatVersion}",
                )
            }
            if (manifest.roomSchemaVersion !in 1..CURRENT_ROOM_SCHEMA_VERSION) {
                return@withContext PortableRestoreOutcome.Failure(
                    "Incompatible Room schema version: ${manifest.roomSchemaVersion}",
                )
            }
            if (manifest.kdf != KDF_NAME || manifest.iterations < PBKDF2_ITERATIONS) {
                return@withContext PortableRestoreOutcome.Failure("Unsupported KDF configuration")
            }

            val salt = Base64.decode(manifest.saltBase64, Base64.NO_WRAP)
            val iv = Base64.decode(manifest.ivBase64, Base64.NO_WRAP)
            val key = deriveAesKey(passphrase, salt, manifest.iterations)

            val ciphertext = dataIn.readBytes()
            if (ciphertext.size <= 16) {
                return@withContext PortableRestoreOutcome.Failure("Truncated backup ciphertext")
            }

            val gzippedPlaintext = try {
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(manifestBytes)
                cipher.doFinal(ciphertext)
            } catch (e: AEADBadTagException) {
                return@withContext PortableRestoreOutcome.Failure(
                    "Wrong passphrase or tampered backup file",
                    e,
                )
            } catch (e: GeneralSecurityException) {
                return@withContext PortableRestoreOutcome.Failure("Decryption failed", e)
            }

            gunzipToFile(gzippedPlaintext, stagingDb)

            val actualSha = sha256Hex(stagingDb)
            if (!actualSha.equals(manifest.plaintextSha256, ignoreCase = true)) {
                return@withContext PortableRestoreOutcome.Failure("Plaintext SHA-256 mismatch")
            }

            if (!passesSqliteIntegrityCheck(stagingDb)) {
                return@withContext PortableRestoreOutcome.Failure("SQLite integrity_check failed")
            }

            val targetDbFile = databaseFileOverride ?: context.getDatabasePath(databaseName)
            targetDbFile.parentFile?.mkdirs()
            val bakFile = File("${targetDbFile.path}.bak")

            currentDatabase?.close()

            if (bakFile.exists()) bakFile.delete()
            val hadExistingDb = targetDbFile.exists()
            if (hadExistingDb && !targetDbFile.renameTo(bakFile)) {
                targetDbFile.copyTo(bakFile, overwrite = true)
                targetDbFile.delete()
            }
            deleteSidecars(targetDbFile)

            var reopened: StrideSyncDatabase? = null
            try {
                stagingDb.copyTo(targetDbFile, overwrite = true)
                deleteSidecars(targetDbFile)

                reopened = reopenDatabase(context)
                // Verify first read succeeds before removing .bak
                val multipliers = reopened.athleteAndSyncDao().getAllSportMultipliers()
                if (multipliers.isEmpty()) {
                    throw IllegalStateException("Restored database missing sport_multipliers seed rows")
                }
                reopened.athleteAndSyncDao().getSyncState()
                bakFile.delete()

                PortableRestoreOutcome.Success(
                    database = reopened,
                    manifest = manifest,
                    promptGarminReconnect = true,
                )
            } catch (e: Exception) {
                runCatching { reopened?.close() }
                if (bakFile.exists()) {
                    runCatching {
                        targetDbFile.delete()
                        deleteSidecars(targetDbFile)
                        bakFile.renameTo(targetDbFile)
                    }
                }
                PortableRestoreOutcome.Failure("Failed to activate restored database: ${e.message}", e)
            }
        } catch (e: Exception) {
            PortableRestoreOutcome.Failure(e.message ?: "Restore failed", e)
        } finally {
            shredAndDelete(stagingDb)
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKey {
        val factory = SecretKeyFactory.getInstance(SECRET_KEY_FACTORY_ALGO)
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        val secretBytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(secretBytes, "AES")
    }

    private fun gzipFile(file: File): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gzip ->
            file.inputStream().use { it.copyTo(gzip) }
        }
        return baos.toByteArray()
    }

    private fun gunzipToFile(gzipped: ByteArray, dest: File) {
        GZIPInputStream(ByteArrayInputStream(gzipped)).use { gzip ->
            dest.outputStream().use { out ->
                gzip.copyTo(out)
            }
        }
    }

    private fun passesSqliteIntegrityCheck(dbFile: File): Boolean {
        return try {
            val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            db.use { sqlite ->
                sqlite.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    if (!cursor.moveToFirst()) return false
                    cursor.getString(0).equals("ok", ignoreCase = true)
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteSidecars(dbFile: File) {
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()
        File("${dbFile.path}-journal").delete()
    }

    private fun shredAndDelete(file: File) {
        if (!file.exists()) return
        runCatching {
            val len = file.length().coerceAtMost(2 * 1024 * 1024L).toInt()
            if (len > 0) {
                file.outputStream().use { it.write(ByteArray(len)) }
            }
        }
        file.delete()
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        val MAGIC_HEADER = byteArrayOf(
            'S'.code.toByte(),
            'T'.code.toByte(),
            'R'.code.toByte(),
            'I'.code.toByte(),
            'D'.code.toByte(),
            'E'.code.toByte(),
            'S'.code.toByte(),
            'Y'.code.toByte(),
            'N'.code.toByte(),
            'C'.code.toByte(),
            0x01,
            0x00,
        )
        const val FORMAT_VERSION = 1
        const val CURRENT_ROOM_SCHEMA_VERSION = 1
        const val MAX_MANIFEST_BYTES = 64 * 1024
        const val KDF_NAME = "PBKDF2-HMAC-SHA256"
        const val SECRET_KEY_FACTORY_ALGO = "PBKDF2WithHmacSHA256"
        const val PBKDF2_ITERATIONS = 310_000
        const val MIN_PASSPHRASE_LENGTH = 10
        const val KEY_BITS = 256
        const val SALT_BYTES = 16
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
