package nz.stridesync

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.core.security.RelayKeyProvider
import nz.stridesync.core.security.RelaySecretCipher
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.sync.GarminOAuthCoordinator
import nz.stridesync.sync.OAuthClaimResult
import nz.stridesync.sync.RelayApiClient
import nz.stridesync.sync.RelaySyncCoordinator
import nz.stridesync.sync.SyncRunOutcome
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelaySyncIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var db: StrideSyncDatabase
    private lateinit var secretsStore: RelaySecretsStore
    private lateinit var apiClient: RelayApiClient

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = StrideSyncDatabase.createInMemory(ctx)

        val keyProvider = object : RelayKeyProvider {
            private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            override fun getOrCreateSecretKey(): SecretKey = key
            override fun deleteKey() {}
        }
        val ds = PreferenceDataStoreFactory.create(
            produceFile = { File(tempFolder.root, "relay_secrets.preferences_pb") },
        )
        val cipherClass = RelaySecretCipher::class.java
        val cipherCtor = cipherClass.getDeclaredConstructor(RelayKeyProvider::class.java)
        cipherCtor.isAccessible = true
        val cipher = cipherCtor.newInstance(keyProvider)

        val storeClass = RelaySecretsStore::class.java
        val storeCtor = storeClass.getDeclaredConstructor(
            androidx.datastore.core.DataStore::class.java,
            RelaySecretCipher::class.java,
        )
        storeCtor.isAccessible = true
        secretsStore = storeCtor.newInstance(ds, cipher)
        apiClient = RelayApiClient(baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test
    fun `OAuth claim stores sealed token and SyncWorker pulls FIT, commits Room, then ACKs`() = runBlocking {
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"relay_bearer_token":"relay-tok-xyz","garmin_connected":true,"athlete_key":"$athleteKey"}"""),
        )

        val oauth = GarminOAuthCoordinator(secretsStore, apiClient)
        val claimRes = oauth.handleAuthDoneCallback(Uri.parse("stridesync://auth/done?code=handoff-999"))
        assertTrue(claimRes is OAuthClaimResult.Connected)

        val creds = secretsStore.readCredentials()
        assertTrue(creds is RelayCredentialsState.Connected)
        assertEquals("relay-tok-xyz", (creds as RelayCredentialsState.Connected).relayBearerToken)

        // Enqueue GET /v1/relay/events -> GET /v1/relay/fit/ev-1 -> POST /v1/relay/ack
        val fitBytes = buildMinimalFitBytes(1797958800L, 600)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"events":[{"event_id":"ev-1","event_type":"ACTIVITY_FIT","garmin_ref_id":"g-act-1","r2_object_key":"fit/x/ev-1.fit","received_utc":1797959500}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(Buffer().write(fitBytes)),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"acked":1,"deleted_r2":1}"""),
        )

        val syncCoordinator = RelaySyncCoordinator(db, secretsStore, apiClient)
        val outcome = syncCoordinator.runSync()
        assertTrue(outcome is SyncRunOutcome.Synced)
        outcome as SyncRunOutcome.Synced
        assertEquals(1, outcome.pulledEvents)
        assertEquals(1, outcome.ackedEvents)

        // Verify request order: claim, events, fit download, ack strictly AFTER Room commit
        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        val req3 = server.takeRequest()
        val req4 = server.takeRequest()
        assertEquals("/v1/auth/claim", req1.path)
        assertEquals("/v1/relay/events?limit=50", req2.path)
        assertEquals("/v1/relay/fit/ev-1", req3.path)
        assertEquals("/v1/relay/ack", req4.path)

        val activities = db.activityDao().getAllActivitiesOrdered()
        assertEquals(1, activities.size)
        assertEquals("2026-12-23", activities.single().localDate)
    }

    @Test
    fun `401 GARMIN_REAUTH_REQUIRED clears bearer token without wiping Room`() = runBlocking {
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        secretsStore.saveRelayBearerToken(athleteKey, "expired-tok", "2026-12-v1")

        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":"GARMIN_REAUTH_REQUIRED"}"""),
        )

        val syncCoordinator = RelaySyncCoordinator(db, secretsStore, apiClient)
        val outcome = syncCoordinator.runSync()
        assertTrue(outcome is SyncRunOutcome.AuthRequired)
        assertTrue(secretsStore.readCredentials() is RelayCredentialsState.Disconnected)
    }

    @Test
    fun `Direct OAuth success callback verifies connection status and SyncCoordinator pulls garmin_activities into Room`() = runBlocking {
        assertTrue(GarminOAuthCoordinator.isDirectOAuthSuccessUri(Uri.parse("stridesync://oauth/success")))

        val athleteKey = secretsStore.getOrCreateAthleteKey()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"connected":true,"garmin_user_id":"g-user-55","expires_at":1799000000,"updated_at":1798000000}"""),
        )

        val oauth = GarminOAuthCoordinator(secretsStore, apiClient)
        val cbOutcome = oauth.handleOAuthSuccessCallback()
        assertTrue(cbOutcome is OAuthClaimResult.Connected)

        val creds = secretsStore.readCredentials()
        assertTrue(creds is RelayCredentialsState.Connected)
        assertEquals(
            GarminOAuthCoordinator.DIRECT_RELAY_TOKEN_MARKER,
            (creds as RelayCredentialsState.Connected).relayBearerToken,
        )

        // Enqueue GET /v1/activities + GET /v1/wellness responses
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"connected":true,"garmin_user_id":"g-user-55","activities":[{"summary_id":"sum-direct-1","garmin_user_id":"g-user-55","activity_type":"RUNNING","start_time_seconds":1797958800,"duration_seconds":2400,"distance_meters":8000.0,"avg_hr":148.0,"raw_json":"{\"summaryId\":\"sum-direct-1\",\"startTimeOffsetInSeconds\":46800}","received_at":1797962000}]}""",
                ),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"connected":true,"garmin_user_id":"g-user-55","wellness":[]}"""),
        )

        val syncCoordinator = RelaySyncCoordinator(db, secretsStore, apiClient)
        val syncOutcome = syncCoordinator.runSync()
        assertTrue(syncOutcome is SyncRunOutcome.Synced)
        syncOutcome as SyncRunOutcome.Synced
        assertEquals(1, syncOutcome.pulledEvents)
        assertEquals(1, syncOutcome.ackedEvents)

        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        assertEquals("/v1/connections/status?userId=$athleteKey", req1.path)
        assertEquals("/v1/activities?userId=$athleteKey&limit=100", req2.path)

        val activities = db.activityDao().getAllActivitiesOrdered()
        assertEquals(1, activities.size)
        assertEquals("2026-12-23", activities.single().localDate)
        assertEquals("sum-direct-1", activities.single().garminSummaryId)
        assertTrue(activities.single().engineLoadRaw > 0.0)
        assertTrue(activities.single().chassisLoad > 0.0)
    }

    @Test
    fun `Direct activities sync downloads R2 FIT when present and auto-populates 5km and Bronco tests`() = runBlocking {
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        secretsStore.saveRelayBearerToken(
            athleteKey = athleteKey,
            relayBearerToken = GarminOAuthCoordinator.DIRECT_RELAY_TOKEN_MARKER,
            consentVersion = GarminOAuthCoordinator.DEFAULT_CONSENT_VERSION,
        )

        val fitBytes = buildMinimalFitBytes(1797958800L, 1500) // ~5250m with streams
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"connected":true,"garmin_user_id":"g-user-55","activities":[
                        |{"summary_id":"sum-fit-1","garmin_user_id":"g-user-55","activity_type":"RUNNING","start_time_seconds":1797958800,"duration_seconds":1500,"distance_meters":5250.0,"avg_hr":155.0,"r2_fit_key":"fit/direct/g-user-55/sum-fit-1.fit","raw_json":"{\"summaryId\":\"sum-fit-1\",\"activityName\":\"Morning 5k\",\"startTimeOffsetInSeconds\":46800}","received_at":1797962000},
                        |{"summary_id":"sum-5k-1","garmin_user_id":"g-user-55","activity_type":"RUNNING","start_time_seconds":1798045200,"duration_seconds":1260,"distance_meters":5000.0,"avg_hr":168.0,"r2_fit_key":null,"raw_json":"{\"summaryId\":\"sum-5k-1\",\"activityName\":\"Saturday 5k Time Trial\",\"startTimeOffsetInSeconds\":46800}","received_at":1798048000},
                        |{"summary_id":"sum-bronco-1","garmin_user_id":"g-user-55","activity_type":"TRACK_RUNNING","start_time_seconds":1798131600,"duration_seconds":292,"distance_meters":1200.0,"avg_hr":176.0,"r2_fit_key":null,"raw_json":"{\"summaryId\":\"sum-bronco-1\",\"activityName\":\"Preseason Bronco Shuttle\",\"startTimeOffsetInSeconds\":46800}","received_at":1798134000}
                        |]}""".trimMargin(),
                ),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/vnd.ant.fit")
                .setBody(Buffer().write(fitBytes)),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"connected":true,"garmin_user_id":"g-user-55","wellness":[{"garmin_user_id":"g-user-55","calendar_date":"2026-12-24","resting_hr":48,"sleep_score":86,"hrv_nightly_ms":74.5}]}""",
                ),
        )

        val syncCoordinator = RelaySyncCoordinator(db, secretsStore, apiClient)
        val outcome = syncCoordinator.runSync()
        assertTrue(outcome is SyncRunOutcome.Synced)
        outcome as SyncRunOutcome.Synced
        assertEquals(3, outcome.pulledEvents)

        val reqList = server.takeRequest()
        val reqFit = server.takeRequest()
        val reqWell = server.takeRequest()
        assertEquals("/v1/activities?userId=$athleteKey&limit=100", reqList.path)
        assertEquals("/v1/activities/sum-fit-1/fit?userId=$athleteKey", reqFit.path)
        assertEquals("/v1/wellness?userId=$athleteKey&limit=30", reqWell.path)

        val acts = db.activityDao().getAllActivitiesOrdered()
        assertEquals(3, acts.size)
        val fitAct = acts.first { it.garminSummaryId == "sum-fit-1" }
        assertTrue(fitAct.hasStreams)

        val wellness = db.wellnessAndLoadDao().getWellnessForDate("2026-12-24")
        assertEquals(48, wellness?.restingHr)
        assertEquals(86, wellness?.sleepScore)
        assertEquals(74.5, wellness?.hrvNightlyMs ?: 0.0, 0.01)

        val fiveKTests = db.testsAndRecordsDao().getFitnessTestsByType("TT_5K")
        assertTrue(fiveKTests.isNotEmpty())
        assertEquals(1260.0, fiveKTests.first().finishTimeS!!, 1.0)

        val broncoTests = db.testsAndRecordsDao().getFitnessTestsByType("BRONCO")
        assertEquals(1, broncoTests.size)
        assertEquals(292.0, broncoTests.single().finishTimeS!!, 0.1)
        assertTrue((broncoTests.single().turnAdjustedSpeedMps ?: 0.0) > 0.0)

        val fiveKCandidates = db.testsAndRecordsDao().getRecordsByStatus(PersonalRecordStatus.CANDIDATE)
            .filter { it.recordKey == PersonalRecordKey.D_5K }
        assertTrue(fiveKCandidates.isNotEmpty())
    }

    private fun buildMinimalFitBytes(startEpochUtc: Long, durationS: Int): ByteArray {
        val tempFile = File.createTempFile("stridesync-sync-", ".fit")
        try {
            val encoder = FileEncoder(tempFile, Fit.ProtocolVersion.V2_0)
            val startDt = DateTime(Date(startEpochUtc * 1000L))
            val endDt = DateTime(Date((startEpochUtc + durationS) * 1000L))
            encoder.write(
                FileIdMesg().apply {
                    type = FitFileType.ACTIVITY
                    manufacturer = Manufacturer.GARMIN
                    product = 1
                    timeCreated = startDt
                },
            )
            for (s in 0 until durationS) {
                encoder.write(
                    RecordMesg().apply {
                        timestamp = DateTime(Date((startEpochUtc + s) * 1000L))
                        heartRate = 148.toShort()
                        enhancedSpeed = 3.5f
                        cadence = 86.toShort()
                    },
                )
            }
            encoder.write(
                SessionMesg().apply {
                    timestamp = endDt
                    startTime = startDt
                    sport = Sport.RUNNING
                    subSport = SubSport.GENERIC
                    totalTimerTime = durationS.toFloat()
                    totalElapsedTime = durationS.toFloat()
                    totalDistance = 3.5f * durationS
                },
            )
            encoder.write(
                ActivityMesg().apply {
                    timestamp = endDt
                    totalTimerTime = durationS.toFloat()
                    type = Activity.MANUAL
                    localTimestamp = endDt.timestamp + 780 * 60L
                },
            )
            encoder.close()
            return tempFile.readBytes()
        } finally {
            tempFile.delete()
        }
    }
}
