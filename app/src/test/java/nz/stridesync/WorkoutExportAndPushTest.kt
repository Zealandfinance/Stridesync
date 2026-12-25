package nz.stridesync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.garmin.fit.File as FitFileType
import com.garmin.fit.FitDecoder
import com.garmin.fit.Intensity
import com.garmin.fit.Manufacturer
import com.garmin.fit.Sport
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WktStepTarget
import com.garmin.fit.WorkoutHr
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.security.RelayKeyProvider
import nz.stridesync.core.security.RelaySecretCipher
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.fit.FitWorkoutExporter
import nz.stridesync.sync.GarminOAuthCoordinator
import nz.stridesync.sync.RelayApiClient
import nz.stridesync.sync.WorkoutPushCoordinator
import nz.stridesync.sync.WorkoutPushOutcome
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkoutExportAndPushTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var secretsStore: RelaySecretsStore
    private lateinit var apiClient: RelayApiClient

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        val keyProvider = object : RelayKeyProvider {
            private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            override fun getOrCreateSecretKey(): SecretKey = key
            override fun deleteKey() {}
        }
        val ds = PreferenceDataStoreFactory.create(
            produceFile = { File(tempFolder.root, "relay_secrets.preferences_pb") },
        )
        val cipherCtor = RelaySecretCipher::class.java.getDeclaredConstructor(RelayKeyProvider::class.java)
        cipherCtor.isAccessible = true
        val cipher = cipherCtor.newInstance(keyProvider)

        val storeCtor = RelaySecretsStore::class.java.getDeclaredConstructor(
            androidx.datastore.core.DataStore::class.java,
            RelaySecretCipher::class.java,
        )
        storeCtor.isAccessible = true
        secretsStore = storeCtor.newInstance(ds, cipher)
        apiClient = RelayApiClient(baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `WorkoutPushCoordinator stays gated while GarminPortalConstants is symbolic and pushes when verified`() = runBlocking {
        val plan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val gatedCoordinator = WorkoutPushCoordinator(secretsStore, apiClient)
        assertFalse(gatedCoordinator.portalConstantsVerified)

        val gatedOutcome = gatedCoordinator.pushWorkout(
            clientWorkoutId = "cwo-100",
            scheduledLocalDate = "2026-12-24",
            plan = plan,
            lthrBpm = 170,
            maxHrBpm = 190,
        )
        assertTrue(gatedOutcome is WorkoutPushOutcome.PortalUnverifiedNotice)
        gatedOutcome as WorkoutPushOutcome.PortalUnverifiedNotice
        assertTrue(gatedOutcome.message.contains("Export .FIT"))
        assertEquals(0, server.requestCount)

        // When portal constants are verified and athlete is connected, push executes POST /v1/workouts/push
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        secretsStore.saveRelayBearerToken(athleteKey, "tok-verified", "2026-12-v1")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"client_workout_id":"cwo-100","garmin_workout_id":"g-wkt-55","status":"PUSHED"}"""),
        )
        val liveCoordinator = WorkoutPushCoordinator(
            secretsStore = secretsStore,
            apiClient = apiClient,
            portalConstantsVerifiedOverride = true,
        )
        val liveOutcome = liveCoordinator.pushWorkout(
            clientWorkoutId = "cwo-100",
            scheduledLocalDate = "2026-12-24",
            plan = plan,
            lthrBpm = 170,
            maxHrBpm = 190,
        )
        assertTrue(liveOutcome is WorkoutPushOutcome.Pushed)
        liveOutcome as WorkoutPushOutcome.Pushed
        assertEquals("g-wkt-55", liveOutcome.garminWorkoutId)
        val req = server.takeRequest()
        assertEquals("/v1/workouts/push", req.path)
    }

    @Test
    fun `Direct OAuth session pushes Garmin OpenAPI Workout JSON to workouts push with userId`() = runBlocking {
        val plan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        secretsStore.saveRelayBearerToken(
            athleteKey = athleteKey,
            relayBearerToken = GarminOAuthCoordinator.DIRECT_RELAY_TOKEN_MARKER,
            consentVersion = GarminOAuthCoordinator.DEFAULT_CONSENT_VERSION,
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"client_workout_id":"cwo-direct-1","garmin_workout_id":"776655","garmin_schedule_id":"112233","status":"PUSHED"}"""),
        )

        val coordinator = WorkoutPushCoordinator(secretsStore, apiClient)
        val outcome = coordinator.pushWorkout(
            clientWorkoutId = "cwo-direct-1",
            scheduledLocalDate = "2026-12-25",
            plan = plan,
            lthrBpm = 170,
            maxHrBpm = 190,
        )
        assertTrue(outcome is WorkoutPushOutcome.Pushed)
        outcome as WorkoutPushOutcome.Pushed
        assertEquals("776655", outcome.garminWorkoutId)

        val req = server.takeRequest()
        assertEquals("/v1/workouts/push?userId=$athleteKey", req.path)
        val bodyStr = req.body.readUtf8()
        assertTrue(bodyStr.contains("LTHR Cruise Intervals 3x8 min"))
        assertTrue(bodyStr.contains("WorkoutRepeatStep"))
        assertTrue(bodyStr.contains("REPEAT_UNTIL_STEPS_CMPLT"))
    }

    @Test
    fun `Direct OAuth push falls back to Export FIT notice when Garmin returns 405 or 403`() = runBlocking {
        val plan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        secretsStore.saveRelayBearerToken(
            athleteKey = athleteKey,
            relayBearerToken = GarminOAuthCoordinator.DIRECT_RELAY_TOKEN_MARKER,
            consentVersion = GarminOAuthCoordinator.DEFAULT_CONSENT_VERSION,
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(502)
                .setBody("""{"error":"GARMIN_WORKOUT_PUSH_FAILED","status":405,"detail":"Method Not Allowed"}"""),
        )

        val coordinator = WorkoutPushCoordinator(secretsStore, apiClient)
        val outcome = coordinator.pushWorkout(
            clientWorkoutId = "cwo-direct-405",
            scheduledLocalDate = "2026-12-26",
            plan = plan,
            lthrBpm = 170,
            maxHrBpm = 190,
        )
        assertTrue(outcome is WorkoutPushOutcome.PortalUnverifiedNotice)
        outcome as WorkoutPushOutcome.PortalUnverifiedNotice
        assertTrue(outcome.message.contains("Export .FIT"))
    }

    @Test
    fun `FitWorkoutExporter encodes valid FIT file decoded back via FitDecoder with bpm+100 and F10 repeat back-refs`() {
        val exporter = FitWorkoutExporter()
        val plan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val fitBytes = exporter.exportToFitBytes(plan = plan, lthrBpm = 170, maxHrBpm = 190)

        val decoded = FitDecoder().decode(ByteArrayInputStream(fitBytes))
        assertEquals(1, decoded.fileIdMesgs.size)
        assertEquals(FitFileType.WORKOUT, decoded.fileIdMesgs.single().type)
        assertEquals(Manufacturer.DEVELOPMENT, decoded.fileIdMesgs.single().manufacturer)

        assertEquals(1, decoded.workoutMesgs.size)
        val workoutMesg = decoded.workoutMesgs.single()
        assertEquals(Sport.RUNNING, workoutMesg.sport)
        assertEquals("LTHR Cruise Intervals 3x8 min", workoutMesg.wktName)
        assertEquals(5, workoutMesg.numValidSteps)

        val steps = decoded.workoutStepMesgs
        assertEquals(5, steps.size)

        // [0] Warmup: 600s @ 72..84% of 170 -> (122, 143) + WorkoutHr.BPM_OFFSET(100)
        assertEquals(0, steps[0].messageIndex)
        assertEquals(Intensity.WARMUP, steps[0].intensity)
        assertEquals(WktStepDuration.TIME, steps[0].durationType)
        assertEquals(600f, steps[0].durationTime, 0.01f)
        assertEquals(WktStepTarget.HEART_RATE, steps[0].targetType)
        assertEquals(122L + WorkoutHr.BPM_OFFSET, steps[0].customTargetHeartRateLow)
        assertEquals(143L + WorkoutHr.BPM_OFFSET, steps[0].customTargetHeartRateHigh)

        // [1] Interval: 480s @ 93..98% of 170 -> (158, 167) + 100 = (258, 267)
        assertEquals(1, steps[1].messageIndex)
        assertEquals(Intensity.ACTIVE, steps[1].intensity)
        assertEquals(WktStepDuration.TIME, steps[1].durationType)
        assertEquals(480f, steps[1].durationTime, 0.01f)
        assertEquals(258L, steps[1].customTargetHeartRateLow)
        assertEquals(267L, steps[1].customTargetHeartRateHigh)

        // [2] Recovery: 120s @ 65..79% of 170 -> (111, 134) + 100 = (211, 234)
        assertEquals(2, steps[2].messageIndex)
        assertEquals(Intensity.RECOVERY, steps[2].intensity)
        assertEquals(120f, steps[2].durationTime, 0.01f)
        assertEquals(211L, steps[2].customTargetHeartRateLow)
        assertEquals(234L, steps[2].customTargetHeartRateHigh)

        // [3] Repeat block: back-ref durationStep = 1L, repeatSteps = 3L
        assertEquals(3, steps[3].messageIndex)
        assertEquals(WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT, steps[3].durationType)
        assertEquals(1L, steps[3].durationStep)
        assertEquals(3L, steps[3].repeatSteps)

        // [4] Cooldown: 480s @ 65..80% of 170 -> (111, 136) + 100 = (211, 236)
        assertEquals(4, steps[4].messageIndex)
        assertEquals(Intensity.COOLDOWN, steps[4].intensity)
        assertEquals(480f, steps[4].durationTime, 0.01f)
        assertEquals(211L, steps[4].customTargetHeartRateLow)
        assertEquals(236L, steps[4].customTargetHeartRateHigh)

        // FileProvider manifest + XML config + share intent check
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shareFile = exporter.writeShareableFitFile(context, plan, 170, 190)
        assertTrue(shareFile.exists())
        assertEquals("fit_exports", shareFile.parentFile?.name)

        val authority = "${context.packageName}.fileprovider"
        val providerInfo = context.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        assertNotNull(providerInfo)
        assertFalse(providerInfo!!.exported)
        assertTrue(providerInfo.grantUriPermissions)
        val xmlParser = providerInfo.loadXmlMetaData(
            context.packageManager,
            "android.support.FILE_PROVIDER_PATHS",
        )
        assertNotNull(xmlParser)
        var foundFitExportsRoot = false
        while (xmlParser.next() != XmlPullParser.END_DOCUMENT) {
            if (xmlParser.eventType == XmlPullParser.START_TAG && xmlParser.name == "cache-path") {
                val name = xmlParser.getAttributeValue(null, "name")
                val path = xmlParser.getAttributeValue(null, "path")
                if (name == "fit_exports" && path == "fit_exports/") {
                    foundFitExportsRoot = true
                }
            }
        }
        xmlParser.close()
        assertTrue(foundFitExportsRoot)

        // Note: androidx.core:core:1.16.0 FileProvider$SimplePathStrategy.belongsToRoot hardcodes
        // `rootPath + '/'`, which only matches POSIX paths (real Android devices / Linux CI).
        val shareExporter = if (File.separatorChar == '/') {
            exporter
        } else {
            FitWorkoutExporter { _, passedAuthority, passedFile ->
                assertEquals(authority, passedAuthority)
                assertEquals(shareFile.canonicalPath, passedFile.canonicalPath)
                Uri.parse("content://$passedAuthority/fit_exports/${passedFile.name}")
            }
        }
        val chooserIntent = shareExporter.buildShareIntent(context, shareFile, plan.title)
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        val innerIntent = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(innerIntent)
        assertEquals(Intent.ACTION_SEND, innerIntent!!.action)
        assertEquals(FitWorkoutExporter.MIME_OCTET_STREAM, innerIntent.type)
        assertTrue(innerIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val streamUri = innerIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertEquals("content://$authority/fit_exports/lthr_cruise_intervals_3x8_min.fit", streamUri?.toString())
    }
}
