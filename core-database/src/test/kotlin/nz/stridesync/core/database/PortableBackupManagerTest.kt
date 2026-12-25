package nz.stridesync.core.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.backup.PortableBackupManager
import nz.stridesync.core.database.backup.PortableExportOutcome
import nz.stridesync.core.database.backup.PortableRestoreOutcome
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PortableBackupManagerTest {

    private lateinit var context: Context
    private lateinit var db: StrideSyncDatabase
    private lateinit var backupManager: PortableBackupManager
    private val dbName = "stridesync-backup-test.db"

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
        db = openFileDb(context)
        backupManager = PortableBackupManager(context, databaseName = dbName, appVersionName = "1.0-test")
    }

    @After
    fun tearDown() {
        if (db.isOpen) db.close()
        context.deleteDatabase(dbName)
    }

    private fun openFileDb(ctx: Context): StrideSyncDatabase {
        ctx.getDatabasePath(dbName).parentFile?.mkdirs()
        return Room.databaseBuilder(ctx, StrideSyncDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .addCallback(
                object : androidx.room.RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        SportMultiplierSeeds.seedSynchronously(db)
                    }
                },
            )
            .build()
    }

    @Test
    fun qa6BackupRestoreAndTamperRejection() = runBlocking {
        seedAll16Tables(db)

        // Minimum 10-char passphrase check
        val shortRes = backupManager.exportBackup(db, ByteArrayOutputStream(), "short123")
        assertTrue(shortRes is PortableExportOutcome.Failure)

        val baos = ByteArrayOutputStream()
        val exportRes = backupManager.exportBackup(db, baos, "correct-horse-battery-99")
        assertTrue(exportRes is PortableExportOutcome.Success)
        exportRes as PortableExportOutcome.Success
        val backupBytes = baos.toByteArray()

        // Header starts with STRIDESYNC\x01\x00 and no plaintext staging .db remains
        assertTrue(backupBytes.copyOfRange(0, 12).contentEquals(PortableBackupManager.MAGIC_HEADER))
        val stagingFilesAfterExport = File(context.cacheDir, "ssbackup_staging").listFiles().orEmpty()
        assertTrue(stagingFilesAfterExport.isEmpty())

        // Wrong passphrase must fail and preserve existing DB intact
        val wrongPass = backupManager.restoreBackup(
            currentDatabase = db,
            inputStream = ByteArrayInputStream(backupBytes),
            passphrase = "wrong-passphrase-999",
            reopenDatabase = ::openFileDb,
        )
        assertTrue(wrongPass is PortableRestoreOutcome.Failure)
        assertEquals(1, db.activityDao().getAllActivitiesOrdered().size)

        // 1-byte manifest tamper must fail GCM+AAD check and preserve DB intact
        val manifestTampered = backupBytes.copyOf()
        val manifestLen = ByteBuffer.wrap(manifestTampered, 12, 4).int
        assertTrue(manifestLen in 10..65536)
        val manifestTargetIndex = 16 + (manifestLen / 2)
        manifestTampered[manifestTargetIndex] = (manifestTampered[manifestTargetIndex].toInt() xor 0x01).toByte()
        val tamperRes = backupManager.restoreBackup(
            currentDatabase = db,
            inputStream = ByteArrayInputStream(manifestTampered),
            passphrase = "correct-horse-battery-99",
            reopenDatabase = ::openFileDb,
        )
        assertTrue(tamperRes is PortableRestoreOutcome.Failure)
        assertEquals(1, db.activityDao().getAllActivitiesOrdered().size)

        // 1-byte ciphertext tamper must also fail
        val ctTampered = backupBytes.copyOf()
        ctTampered[ctTampered.lastIndex] = (ctTampered[ctTampered.lastIndex].toInt() xor 0x01).toByte()
        val ctTamperRes = backupManager.restoreBackup(
            currentDatabase = db,
            inputStream = ByteArrayInputStream(ctTampered),
            passphrase = "correct-horse-battery-99",
            reopenDatabase = ::openFileDb,
        )
        assertTrue(ctTamperRes is PortableRestoreOutcome.Failure)

        // Wipe active DB to simulate fresh install before restoring
        db.close()
        context.deleteDatabase(dbName)
        val freshDb = openFileDb(context)
        assertEquals(0, freshDb.activityDao().getAllActivitiesOrdered().size)

        val restoreRes = backupManager.restoreBackup(
            currentDatabase = freshDb,
            inputStream = ByteArrayInputStream(backupBytes),
            passphrase = "correct-horse-battery-99",
            reopenDatabase = ::openFileDb,
        )
        assertTrue(restoreRes is PortableRestoreOutcome.Success)
        restoreRes as PortableRestoreOutcome.Success
        assertTrue(restoreRes.promptGarminReconnect)
        db = restoreRes.database

        // .bak and staging plaintext .db must be cleaned up
        val dbFile = context.getDatabasePath(dbName)
        assertFalse(File("${dbFile.path}.bak").exists())
        assertTrue(File(context.cacheDir, "ssbackup_staging").listFiles().orEmpty().isEmpty())

        // Verify all 16 tables restored intact
        assertEquals("TIME_GOAL", db.athleteAndSyncDao().getProfile()!!.personaTrack.name)
        assertEquals(1, db.athleteAndSyncDao().getAllHrZoneHistory().size)
        assertEquals(9, db.athleteAndSyncDao().getAllSportMultipliers().size)
        assertEquals(1, db.activityDao().getAllActivitiesOrdered().size)
        assertEquals(4, db.activityDao().getQuartersForActivity("act-backup-1").size)
        assertEquals(StreamBlobCodec.CODEC_NAME, db.activityDao().getStreamBlob("act-backup-1")!!.codec)
        assertEquals(84, db.wellnessAndLoadDao().getWellnessForDate("2026-12-23")!!.sleepScore)
        assertEquals(42.5, db.wellnessAndLoadDao().getLoadSeriesDay("2026-12-23")!!.engineCtl, 1e-6)
        assertEquals("PYRAMIDAL", db.planningAndEventsDao().getActiveTrainingPlan()!!.methodId)
        assertEquals(1, db.planningAndEventsDao().getPlannedWorkoutsFrom("plan-b-1", "2026-12-01").size)
        assertEquals(1, db.planningAndEventsDao().getInsightFlashcards().size)
        assertEquals(12, db.athleteAndSyncDao().getSyncState()!!.importedFitCount)
        assertEquals(1, db.planningAndEventsDao().getUpcomingRaceEvents().size)
        assertEquals(1, db.testsAndRecordsDao().getFitnessTestsByType("BRONCO").size)
        assertEquals(1, db.testsAndRecordsDao().getConfirmedByRecordKey(PersonalRecordKey.D_5K).size)
        assertEquals(1, db.testsAndRecordsDao().getAllTestSchedules().size)
    }

    private suspend fun seedAll16Tables(target: StrideSyncDatabase) {
        target.athleteAndSyncDao().upsertProfile(
            AthleteProfileEntity(
                personaTrack = PersonaTrack.TIME_GOAL,
                lthrBpm = 170,
                maxHrBpm = 190,
                restingHrBaseline = 50,
                updatedUtc = 1798000000L,
            ),
        )
        target.athleteAndSyncDao().insertHrZoneHistory(
            HrZoneHistoryEntity(effectiveFromLocal = "2026-12-01", lthrBpm = 170, maxHrBpm = 190, source = "MANUAL"),
        )
        target.athleteAndSyncDao().ensureSyncStateRow()
        target.athleteAndSyncDao().markRecomputed("2026-12-23", importedDelta = 12, lastPullUtc = 1798000000L)

        target.activityDao().upsertActivity(
            ActivityEntity(
                id = "act-backup-1",
                garminActivityId = "garmin-b-1",
                fitSha256 = "sha-backup-1",
                sourcePriority = 1,
                sportKey = "ROAD_RUN",
                startEpochUtc = 1797958800L,
                utcOffsetMinutes = 780,
                localDate = "2026-12-23",
                durationActiveS = 2400,
                durationElapsedS = 2400,
                distanceM = 10000.0,
                hasStreams = true,
                loadQuality = LoadQuality.STREAM_EXACT,
                engineLoadRaw = 80.0,
                chassisLoad = 60.0,
            ),
        )
        target.activityDao().upsertQuarters(
            (1..4).map { ActivityQuarterEntity("act-backup-1", it, avgHr = 150.0 + it) },
        )
        target.activityDao().upsertStreamBlob(
            ActivityStreamBlobEntity("act-backup-1", 1, StreamBlobCodec.CODEC_NAME, byteArrayOf(1, 2, 3, 4)),
        )
        target.wellnessAndLoadDao().upsertWellness(
            DailyWellnessEntity(localDate = "2026-12-23", sleepScore = 84, restingHr = 49),
        )
        target.wellnessAndLoadDao().upsertLoadSeries(
            listOf(DailyLoadSeriesEntity(localDate = "2026-12-23", engineCtl = 42.5, chassisCtl = 38.0)),
        )
        target.planningAndEventsDao().upsertTrainingPlan(
            TrainingPlanEntity("plan-b-1", "PYRAMIDAL", "{}", "2026-12-01", "2027-03-21", 7),
        )
        target.planningAndEventsDao().upsertRaceEvent(
            RaceEventEntity(
                id = "evt-b-1",
                planId = "plan-b-1",
                name = "Wellington Half",
                eventDateLocal = "2027-03-21",
                distanceM = 21098,
                priority = "PRIMARY_A",
                taperDaysComputed = 14,
                recoveryDaysComputed = 10,
            ),
        )
        target.planningAndEventsDao().upsertPlannedWorkouts(
            listOf(
                PlannedWorkoutEntity(
                    id = "wo-b-1",
                    planId = "plan-b-1",
                    microcycleIndex = 1,
                    sequenceOrder = 1,
                    phase = WorkoutPhase.BUILD,
                    scheduledLocalDate = "2026-12-24",
                    title = "LTHR Cruise Intervals",
                    rationaleCode = "HIGH_AER_BUILD",
                    targetBucket = "HIGH_AER",
                    targetSystem = "HR_LTHR",
                    stepsJson = "{}",
                    expectedEngineLoad = 75.0,
                    expectedChassisLoad = 55.0,
                    status = PlannedWorkoutStatus.QUEUED,
                    linkedEventId = "evt-b-1",
                ),
            ),
        )
        target.planningAndEventsDao().upsertInsightFlashcards(
            listOf(
                InsightFlashcardEntity(
                    id = "fc-b-1",
                    createdLocalDate = "2026-12-23",
                    personaTrack = "TIME_GOAL",
                    category = InsightCategory.MAF,
                    severity = InsightSeverity.INFO,
                    metricSnapshotJson = "{}",
                    templateHeadline = "Solid Baseline",
                    templateBody = "Both systems green.",
                ),
            ),
        )
        target.testsAndRecordsDao().upsertFitnessTestResult(
            FitnessTestResultEntity(
                id = "test-b-1",
                testType = "BRONCO",
                performedLocalDate = "2026-12-23",
                linkedActivityId = "act-backup-1",
                finishTimeS = 300.0,
                turnAdjustedSpeedMps = 4.2903,
            ),
        )
        target.testsAndRecordsDao().upsertPersonalRecord(
            PersonalRecordEntity(
                id = "pb-b-5k",
                recordKey = PersonalRecordKey.D_5K,
                valueNumeric = 1140.0,
                datePrecision = DbDatePrecision.EXACT,
                dateLabel = "2026-12-23",
                sortEpochUtc = 1797958800L,
                entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
                status = PersonalRecordStatus.CONFIRMED,
            ),
        )
        target.testsAndRecordsDao().upsertTestSchedule(
            TestScheduleEntity(testType = "BRONCO", enabled = true, retestIntervalDays = 42),
        )
    }
}
