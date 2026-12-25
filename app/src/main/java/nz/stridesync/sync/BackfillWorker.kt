package nz.stridesync.sync

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.yield
import nz.stridesync.StrideSyncApplication
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.data.ActivityRepository
import nz.stridesync.data.DirtyDateRecomputeCoordinator
import nz.stridesync.data.RecomputeSummary
import nz.stridesync.fit.FitActivityImporter
import nz.stridesync.fit.FitImportConfig
import nz.stridesync.fit.FitParseResult
import nz.stridesync.fit.ImportedFitActivity
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.TimeZone
import java.util.zip.ZipInputStream

data class BackfillSummary(
    val filesScanned: Int,
    val importedCount: Int,
    val mergedCount: Int,
    val failedOrIgnoredCount: Int,
    val recomputeSummary: RecomputeSummary,
)

/**
 * Streamed bulk backfill processor handling single .FIT files or .zip archives:
 * - Decodes entries one-by-one without holding whole archives in memory
 * - Yields every 25 files (YIELD_EVERY_FILES)
 * - Commits Room writes in batches of 20 (BATCH_SIZE)
 * - Runs ONE dirty-date recompute after all batches complete
 */
class BackfillProcessor(
    private val database: StrideSyncDatabase,
    private val importer: FitActivityImporter = FitActivityImporter(),
    private val repository: ActivityRepository = ActivityRepository(database),
    private val recomputeCoordinator: DirtyDateRecomputeCoordinator = DirtyDateRecomputeCoordinator(database),
) {
    suspend fun processStream(
        inputStream: InputStream,
        isZip: Boolean,
        baseConfig: FitImportConfig = FitImportConfig(
            defaultUtcOffsetMinutes = TimeZone.getDefault().rawOffset / 60000,
        ),
        onProgress: suspend (filesScanned: Int, importedCount: Int) -> Unit = { _, _ -> },
    ): BackfillSummary = processMultipleStreams(
        sources = listOf(inputStream to isZip),
        baseConfig = baseConfig,
        onProgress = onProgress,
    )

    suspend fun processMultipleStreams(
        sources: List<Pair<InputStream, Boolean>>,
        baseConfig: FitImportConfig = FitImportConfig(
            defaultUtcOffsetMinutes = TimeZone.getDefault().rawOffset / 60000,
        ),
        onProgress: suspend (filesScanned: Int, importedCount: Int) -> Unit = { _, _ -> },
    ): BackfillSummary {
        val batch = ArrayList<ImportedFitActivity>(BATCH_SIZE)
        var filesScanned = 0
        var importedCount = 0
        var mergedCount = 0
        var failedOrIgnored = 0

        suspend fun flushBatch() {
            if (batch.isEmpty()) return
            val results = database.withTransaction {
                repository.upsertBatchInTransaction(batch)
            }
            importedCount += results.size
            mergedCount += results.count { it.mergedWithExisting }
            batch.clear()
        }

        for ((inputStream, isZip) in sources) {
            if (isZip) {
                ZipInputStream(BufferedInputStream(inputStream)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (entry.isDirectory ||
                            name.startsWith("__MACOSX/") ||
                            !name.endsWith(".fit", ignoreCase = true)
                        ) {
                            zip.closeEntry()
                            continue
                        }

                        filesScanned++
                        val bytes = readCurrentZipEntry(zip)
                        zip.closeEntry()

                        when (val parsed = importer.parse(bytes, baseConfig)) {
                            is FitParseResult.Success -> {
                                batch += parsed.payload
                                if (batch.size >= BATCH_SIZE) {
                                    flushBatch()
                                }
                            }
                            is FitParseResult.IgnoredNonActivity,
                            is FitParseResult.Failure,
                            -> failedOrIgnored++
                        }

                        if (filesScanned % YIELD_EVERY_FILES == 0) {
                            onProgress(filesScanned, importedCount)
                            yield()
                        }
                    }
                }
            } else {
                filesScanned++
                val bytes = inputStream.use { it.readBytes() }
                when (val parsed = importer.parse(bytes, baseConfig)) {
                    is FitParseResult.Success -> {
                        batch += parsed.payload
                        if (batch.size >= BATCH_SIZE) {
                            flushBatch()
                        }
                    }
                    is FitParseResult.IgnoredNonActivity,
                    is FitParseResult.Failure,
                    -> failedOrIgnored++
                }
                if (filesScanned % YIELD_EVERY_FILES == 0) {
                    onProgress(filesScanned, importedCount)
                    yield()
                }
            }
        }

        flushBatch()
        onProgress(filesScanned, importedCount)

        val recompute = recomputeCoordinator.recomputeIfDirty(
            importedFitDelta = (importedCount - mergedCount).coerceAtLeast(0),
            lastPullUtc = System.currentTimeMillis() / 1000L,
        )

        return BackfillSummary(
            filesScanned = filesScanned,
            importedCount = importedCount,
            mergedCount = mergedCount,
            failedOrIgnoredCount = failedOrIgnored,
            recomputeSummary = recompute,
        )
    }

    private fun readCurrentZipEntry(zip: ZipInputStream): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (true) {
            val read = zip.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val BATCH_SIZE = 20
        const val YIELD_EVERY_FILES = 25
    }
}

/**
 * WorkManager CoroutineWorker executing single .FIT, multiple .FIT, or streamed .zip backfills off the main thread.
 */
class BackfillWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val multiUris = inputData.getStringArray(KEY_INPUT_URIS)?.toList().orEmpty()
        val singleUri = inputData.getString(KEY_INPUT_URI)
        val uriStrings = when {
            multiUris.isNotEmpty() -> multiUris
            singleUri != null -> listOf(singleUri)
            else -> return Result.failure(workDataOf(KEY_ERROR to "Missing input URI"))
        }

        val appContainer = (applicationContext as? StrideSyncApplication)?.container
        val ownsDatabase = appContainer == null
        val db = appContainer?.database ?: StrideSyncDatabase.create(applicationContext)
        val processor = if (appContainer != null) {
            BackfillProcessor(
                database = db,
                repository = appContainer.activityRepository,
                recomputeCoordinator = appContainer.recomputeCoordinator,
            )
        } else {
            BackfillProcessor(db)
        }

        val profile = db.athleteAndSyncDao().getProfile()
        val multipliers = db.athleteAndSyncDao().getAllSportMultipliers().associateBy { it.sportKey }
        val thresholdSpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }
            ?.let { (1000.0 / it) * 1.25 } ?: 4.0
        val config = FitImportConfig(
            sourcePriority = 1,
            defaultUtcOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000,
            restingHrBpm = profile?.restingHrBaseline ?: 55,
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            easyPaceSecPerKm = profile?.easyPaceSecPerKm,
            thresholdSpeedMps = thresholdSpeedMps,
            sportMultipliersByKey = multipliers,
        )

        val openedStreams = mutableListOf<Pair<InputStream, Boolean>>()
        return try {
            for (uriString in uriStrings) {
                val uri = Uri.parse(uriString)
                val isZip = detectZip(uri)
                val stream = openUriStream(uri)
                    ?: continue
                openedStreams += stream to isZip
            }
            if (openedStreams.isEmpty()) {
                return Result.failure(workDataOf(KEY_ERROR to "Unable to open selected file(s)"))
            }

            val summary = processor.processMultipleStreams(
                sources = openedStreams,
                baseConfig = config,
            ) { scanned, imported ->
                setProgress(
                    workDataOf(
                        KEY_FILES_SCANNED to scanned,
                        KEY_IMPORTED_COUNT to imported,
                    ),
                )
            }

            Result.success(
                workDataOf(
                    KEY_FILES_SCANNED to summary.filesScanned,
                    KEY_IMPORTED_COUNT to summary.importedCount,
                    KEY_MERGED_COUNT to summary.mergedCount,
                    KEY_RECOMPUTED_DAYS to summary.recomputeSummary.recomputedDays,
                    KEY_FAILED_COUNT to summary.failedOrIgnoredCount,
                ),
            )
        } catch (e: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (e.message ?: "Backfill failed")))
        } finally {
            openedStreams.forEach { (stream, _) -> runCatching { stream.close() } }
            if (ownsDatabase) {
                db.close()
            }
        }
    }

    private fun openUriStream(uri: Uri): InputStream? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let(::File)
            if (file != null && file.exists()) {
                return FileInputStream(file)
            }
        }
        return applicationContext.contentResolver.openInputStream(uri)
    }

    private fun detectZip(uri: Uri): Boolean {
        if (inputData.keyValueMap.containsKey(KEY_IS_ZIP)) {
            return inputData.getBoolean(KEY_IS_ZIP, false)
        }
        val path = uri.toString()
        if (path.endsWith(".zip", ignoreCase = true)) return true
        val header = openUriStream(uri)?.use { stream ->
            val buf = ByteArray(4)
            val read = stream.read(buf)
            read >= 2 && buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte()
        } ?: false
        return header
    }

    companion object {
        const val KEY_INPUT_URI = "input_uri"
        const val KEY_INPUT_URIS = "input_uris"
        const val KEY_IS_ZIP = "is_zip"
        const val KEY_FILES_SCANNED = "files_scanned"
        const val KEY_IMPORTED_COUNT = "imported_count"
        const val KEY_MERGED_COUNT = "merged_count"
        const val KEY_RECOMPUTED_DAYS = "recomputed_days"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_ERROR = "error"
    }
}
