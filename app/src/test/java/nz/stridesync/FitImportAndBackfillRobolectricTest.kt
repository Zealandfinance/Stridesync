package nz.stridesync

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.garmin.fit.Activity
import com.garmin.fit.ActivityMesg
import com.garmin.fit.DateTime
import com.garmin.fit.File as FitFileType
import com.garmin.fit.FileEncoder
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Fit
import com.garmin.fit.Manufacturer
import com.garmin.fit.RecordMesg
import com.garmin.fit.SessionMesg
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import com.garmin.fit.ZonesTargetMesg
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.FormCollapseConf
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.data.ActivityRepository
import nz.stridesync.data.DirtyDateRecomputeCoordinator
import nz.stridesync.fit.FitActivityImporter
import nz.stridesync.fit.FitImportConfig
import nz.stridesync.fit.FitParseResult
import nz.stridesync.sync.BackfillProcessor
import nz.stridesync.ui.components.copyFitToAppStorage
import nz.stridesync.ui.components.stageInputUrisToAppStorage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FitImportAndBackfillRobolectricTest {

    private lateinit var db: StrideSyncDatabase
    private lateinit var importer: FitActivityImporter
    private lateinit var repository: ActivityRepository
    private lateinit var recompute: DirtyDateRecomputeCoordinator

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = StrideSyncDatabase.createInMemory(context)
        importer = FitActivityImporter()
        repository = ActivityRepository(db)
        recompute = DirtyDateRecomputeCoordinator(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `FitActivityImporter decodes full-dynamics FIT, flags +8 bpm Max HR spike, preserves CONFIRMED PB, and handles wrist-only nulls`() = runBlocking {
        db.athleteAndSyncDao().upsertProfile(
            AthleteProfileEntity(
                personaTrack = PersonaTrack.TIME_GOAL,
                sexCoefficientBand = SexCoefficientBand.MALE,
                lthrBpm = 162,
                maxHrBpm = 178,
                restingHrBaseline = 50,
                easyPaceSecPerKm = 330.0,
                updatedUtc = 1797950000L,
            ),
        )
        db.testsAndRecordsDao().upsertPersonalRecord(
            PersonalRecordEntity(
                id = "pb-1k-confirmed",
                recordKey = PersonalRecordKey.D_1K,
                valueNumeric = 260.0,
                datePrecision = DbDatePrecision.EXACT,
                dateLabel = "2026-05-01",
                sortEpochUtc = 1777593600L,
                entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
                status = PersonalRecordStatus.CONFIRMED,
            ),
        )

        // Full dynamics FIT starting 2026-12-22T17:00:00Z with NZDT (+780 min) -> local_date 2026-12-23
        val startEpochUtc = 1797958800L
        val fullFit = buildSampleFitBytes(
            startEpochUtc = startEpochUtc,
            utcOffsetMinutes = 780,
            durationS = 1800,
            speedMps = 4.2f, // ~238 s per 1 km -> faster than 260 s confirmed!
            includeDynamics = true,
            includeElevAndTemp = true,
            zonesMaxHr = 186, // +8 bpm spike above 178!
        )

        val parsed = importer.parse(
            fitBytes = fullFit,
            config = FitImportConfig(
                sourcePriority = 1,
                lthrBpm = 162,
                maxHrBpm = 178,
                restingHrBpm = 50,
                sexBand = SexCoefficientBand.MALE,
                easyPaceSecPerKm = 330.0,
            ),
        )
        assertTrue(parsed is FitParseResult.Success)
        val payload = (parsed as FitParseResult.Success).payload
        assertEquals("2026-12-23", payload.activity.localDate)
        assertEquals(780, payload.activity.utcOffsetMinutes)
        assertTrue(payload.activity.hasStreams)
        assertTrue(payload.activity.hasRunningDynamics)
        assertEquals(4, payload.quarters.size)
        assertNotNull(payload.streamBlob)

        val decodedStream = StreamBlobCodec.decode(payload.streamBlob!!.blob)
        assertEquals(1800, decodedStream.size)

        val upsertResult = repository.upsertFitActivityWithRecompute(payload, recompute)
        assertEquals(186, upsertResult.pendingMaxHrBpm)

        val profileAfter = db.athleteAndSyncDao().getProfile()!!
        assertEquals(178, profileAfter.maxHrBpm)
        assertEquals(186, profileAfter.pendingMaxHrBpm)

        // CONFIRMED 1k PB remains untouched while faster CANDIDATE is staged
        val confirmed = db.testsAndRecordsDao().getConfirmedByRecordKey(PersonalRecordKey.D_1K).single()
        assertEquals(260.0, confirmed.valueNumeric, 1e-6)
        val candidates = db.testsAndRecordsDao().getRecordsByStatus(PersonalRecordStatus.CANDIDATE)
        assertTrue(candidates.any { it.recordKey == PersonalRecordKey.D_1K && it.valueNumeric < 260.0 })

        // Wrist-only FIT lacking GCT, VO, elevation, and temperature must parse safely without NPE
        val wristFit = buildSampleFitBytes(
            startEpochUtc = startEpochUtc + 86400L,
            utcOffsetMinutes = 780,
            durationS = 1800,
            speedMps = 3.2f,
            includeDynamics = false,
            includeElevAndTemp = false,
            zonesMaxHr = null,
        )
        val wristParsed = importer.parse(wristFit) as FitParseResult.Success
        val wristAct = wristParsed.payload.activity
        assertFalse(wristAct.hasRunningDynamics)
        assertNull(wristAct.avgGctMs)
        assertNull(wristAct.avgVoMm)
        assertNull(wristAct.avgTempC)
        assertNull(wristAct.elevationGainM)
        assertEquals(FormCollapseConf.BASIC_WRIST, wristAct.formCollapseConf)
    }

    @Test
    fun `ActivityRepository priority 1 FIT merges with priority 3 webhook while keeping nullable fields`() = runBlocking {
        val startEpochUtc = 1797958800L
        repository.upsertSummaryOrManual(
            ActivityEntity(
                id = "act-wh-1",
                garminActivityId = "garmin-555",
                garminSummaryId = "sum-555",
                sourcePriority = 3,
                sportKey = "ROAD_RUN",
                startEpochUtc = startEpochUtc,
                utcOffsetMinutes = 780,
                localDate = "2026-12-23",
                durationActiveS = 2460,
                durationElapsedS = 2500,
                distanceM = 10020.0,
                avgTempC = 19.5,
                hasStreams = false,
                loadQuality = LoadQuality.SUMMARY_EST,
            ),
        )

        val fitBytes = buildSampleFitBytes(
            startEpochUtc = startEpochUtc + 12L,
            utcOffsetMinutes = 780,
            durationS = 2470,
            speedMps = 10000f / 2470f,
            includeDynamics = true,
            includeElevAndTemp = false,
            zonesMaxHr = null,
        )
        val parsed = (importer.parse(fitBytes) as FitParseResult.Success).payload
        val mergeResult = repository.upsertFitActivityWithRecompute(parsed, recompute)
        assertTrue(mergeResult.mergedWithExisting)
        assertEquals("act-wh-1", mergeResult.canonicalActivityId)

        val merged = db.activityDao().findById("act-wh-1")!!
        assertEquals(1, merged.sourcePriority)
        assertTrue(merged.hasStreams)
        assertEquals("garmin-555", merged.garminActivityId)
        assertEquals("sum-555", merged.garminSummaryId)
        assertEquals(19.5, merged.avgTempC!!, 1e-4)
        assertEquals(10000.0, merged.distanceM, 50.0)

        // Separate run 45 s later does NOT merge
        val sepBytes = buildSampleFitBytes(
            startEpochUtc = startEpochUtc + 45L,
            utcOffsetMinutes = 780,
            durationS = 1800,
            speedMps = 3.5f,
            includeDynamics = false,
            includeElevAndTemp = false,
            zonesMaxHr = null,
        )
        val sepParsed = (importer.parse(sepBytes) as FitParseResult.Success).payload
        val sepResult = repository.upsertFitActivityWithRecompute(sepParsed, recompute)
        assertFalse(sepResult.mergedWithExisting)
        assertEquals(2, db.activityDao().getAllActivitiesOrdered().size)
    }

    @Test
    fun `BackfillProcessor streams 28-file zip in batches of 20 and executes ONE dirty-date recompute`() = runBlocking {
        val baseEpoch = 1796000000L // ~2026-11-30
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zip ->
                for (day in 0 until 28) {
                    val fit = buildSampleFitBytes(
                        startEpochUtc = baseEpoch + day * 86400L,
                        utcOffsetMinutes = 780,
                        durationS = 600,
                        speedMps = 3.3f,
                        includeDynamics = false,
                        includeElevAndTemp = false,
                        zonesMaxHr = null,
                    )
                    zip.putNextEntry(ZipEntry("runs/run_$day.fit"))
                    zip.write(fit)
                    zip.closeEntry()
                }
            }
            baos.toByteArray()
        }

        val processor = BackfillProcessor(db, importer, repository, recompute)
        val progressCallbacks = mutableListOf<Pair<Int, Int>>()
        val summary = processor.processStream(
            inputStream = ByteArrayInputStream(zipBytes),
            isZip = true,
            baseConfig = FitImportConfig(
                sourcePriority = 1,
                lthrBpm = 170,
                maxHrBpm = 190,
                restingHrBpm = 50,
            ),
            onProgress = { scanned, imported -> progressCallbacks += scanned to imported },
        )

        assertEquals(28, summary.filesScanned)
        assertEquals(28, summary.importedCount)
        assertEquals(0, summary.failedOrIgnoredCount)
        assertEquals(28, summary.recomputeSummary.recomputedDays)
        // Progress callback invoked at 25-file yield + final completion
        assertTrue(progressCallbacks.any { it.first == 25 })
        assertEquals(28, db.activityDao().getAllActivitiesOrdered().size)

        val series = db.wellnessAndLoadDao().getAllLoadSeries()
        assertEquals(28, series.size)
        assertTrue(series.last().engineCtl > 0.0)
        assertNull(db.athleteAndSyncDao().getSyncState()?.earliestDirtyDate)
        assertEquals(28, db.athleteAndSyncDao().getSyncState()?.importedFitCount)
    }

    @Test
    fun `copyFitToAppStorage stages fit and zip files into filesDir fits and ignores empty files`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fitsDir = File(context.filesDir, "fits")
        fitsDir.deleteRecursively()

        val fitBytes = buildSampleFitBytes(
            startEpochUtc = 1797958800L,
            utcOffsetMinutes = 780,
            durationS = 600,
            speedMps = 3.5f,
            includeDynamics = false,
            includeElevAndTemp = false,
            zonesMaxHr = null,
        )
        val rawFit = File.createTempFile("source-run-", ".fit", context.cacheDir).apply {
            writeBytes(fitBytes)
        }
        val emptyFile = File.createTempFile("empty-run-", ".fit", context.cacheDir).apply {
            writeBytes(ByteArray(0))
        }
        val zipWithoutExt = File.createTempFile("garmin-export-", ".dat", context.cacheDir)
        ZipOutputStream(zipWithoutExt.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("run.fit"))
            zip.write(fitBytes)
            zip.closeEntry()
        }

        val emptyZip = File.createTempFile("no-fit-", ".zip", context.cacheDir)
        ZipOutputStream(emptyZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("readme.txt"))
            zip.write("hello".toByteArray())
            zip.closeEntry()
        }

        try {
            val copiedFit = copyFitToAppStorage(context, Uri.fromFile(rawFit))
            assertNotNull(copiedFit)
            assertEquals(fitsDir.canonicalPath, copiedFit!!.parentFile?.canonicalPath)
            assertTrue(copiedFit.name.endsWith(".fit"))
            assertEquals(fitBytes.size.toLong(), copiedFit.length())

            val copiedZip = copyFitToAppStorage(context, Uri.fromFile(zipWithoutExt))
            assertNotNull(copiedZip)
            assertTrue(copiedZip!!.name.endsWith(".zip"))

            val invalidZipResult = copyFitToAppStorage(context, Uri.fromFile(emptyZip))
            assertNull(invalidZipResult)

            val emptyResult = copyFitToAppStorage(context, Uri.fromFile(emptyFile))
            assertNull(emptyResult)
            assertFalse(fitsDir.listFiles().orEmpty().any { it.length() == 0L })

            val staged = stageInputUrisToAppStorage(
                context,
                listOf(Uri.fromFile(copiedFit), Uri.fromFile(emptyFile)),
            )
            assertEquals(listOf(Uri.fromFile(copiedFit)), staged)

            val summary = BackfillProcessor(db, importer, repository, recompute).processStream(
                inputStream = copiedFit.inputStream(),
                isZip = false,
            )
            assertEquals(1, summary.importedCount)
            assertEquals(1, db.activityDao().getAllActivitiesOrdered().size)
        } finally {
            rawFit.delete()
            emptyFile.delete()
            zipWithoutExt.delete()
            emptyZip.delete()
            fitsDir.deleteRecursively()
        }
    }

    private fun buildSampleFitBytes(
        startEpochUtc: Long,
        utcOffsetMinutes: Int,
        durationS: Int,
        speedMps: Float,
        includeDynamics: Boolean,
        includeElevAndTemp: Boolean,
        zonesMaxHr: Int?,
    ): ByteArray {
        val tempFile = File.createTempFile("stridesync-test-", ".fit")
        try {
            val encoder = FileEncoder(tempFile, Fit.ProtocolVersion.V2_0)
            val startDateTime = DateTime(Date(startEpochUtc * 1000L))
            val endDateTime = DateTime(Date((startEpochUtc + durationS) * 1000L))

            val fileId = FileIdMesg().apply {
                type = FitFileType.ACTIVITY
                manufacturer = Manufacturer.GARMIN
                product = 1
                timeCreated = startDateTime
            }
            encoder.write(fileId)

            if (zonesMaxHr != null) {
                val zt = ZonesTargetMesg().apply {
                    maxHeartRate = zonesMaxHr.toShort()
                    thresholdHeartRate = 162.toShort()
                }
                encoder.write(zt)
            }

            var distAcc = 0f
            for (s in 0 until durationS) {
                val rec = RecordMesg().apply {
                    timestamp = DateTime(Date((startEpochUtc + s) * 1000L))
                    heartRate = (145 + (s % 10)).toShort()
                    enhancedSpeed = speedMps
                    cadence = 86.toShort()
                    fractionalCadence = 0.5f
                    distAcc += speedMps
                    distance = distAcc
                    if (includeDynamics) {
                        stanceTime = 235f + (s / durationS.toFloat()) * 10f
                        verticalOscillation = 85f
                    }
                    if (includeElevAndTemp) {
                        enhancedAltitude = 50f + (s * 0.01f)
                        temperature = 18.toByte()
                    }
                }
                encoder.write(rec)
            }

            val totalDistance = speedMps * durationS
            val session = SessionMesg().apply {
                timestamp = endDateTime
                startTime = startDateTime
                sport = Sport.RUNNING
                subSport = SubSport.GENERIC
                totalTimerTime = durationS.toFloat()
                totalElapsedTime = durationS.toFloat()
                this.totalDistance = totalDistance
                avgHeartRate = 150.toShort()
                maxHeartRate = 165.toShort()
                enhancedAvgSpeed = speedMps
                avgRunningCadence = 86.toShort()
                if (includeDynamics) {
                    avgStanceTime = 240f
                    avgVerticalOscillation = 85f
                }
                if (includeElevAndTemp) {
                    totalAscent = (durationS * 0.01f).toInt()
                    totalDescent = 0
                    avgTemperature = 18.toByte()
                }
            }
            encoder.write(session)

            val activity = ActivityMesg().apply {
                timestamp = endDateTime
                totalTimerTime = durationS.toFloat()
                type = Activity.MANUAL
                localTimestamp = endDateTime.timestamp + utcOffsetMinutes * 60L
            }
            encoder.write(activity)
            encoder.close()
            return tempFile.readBytes()
        } finally {
            tempFile.delete()
        }
    }
}
