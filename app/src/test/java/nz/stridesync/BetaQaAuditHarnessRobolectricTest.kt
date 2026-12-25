package nz.stridesync

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.garmin.fit.Activity as FitActivityType
import com.garmin.fit.ActivityMesg
import com.garmin.fit.DateTime
import com.garmin.fit.File as FitFileType
import com.garmin.fit.FileEncoder
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Fit
import com.garmin.fit.FitDecoder
import com.garmin.fit.Manufacturer
import com.garmin.fit.RecordMesg
import com.garmin.fit.SessionMesg
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WktStepTarget
import com.garmin.fit.WorkoutHr
import com.garmin.fit.ZonesTargetMesg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.FormCollapseConf
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.WorkoutPhase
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
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.core.security.RelayKeyProvider
import nz.stridesync.core.security.RelaySecretCipher
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.data.ActivityRepository
import nz.stridesync.data.DirtyDateRecomputeCoordinator
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.PivotAction
import nz.stridesync.engine.coach.SmartQueueContext
import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.engine.metrics.BiomechanicsFatigueDetector
import nz.stridesync.engine.metrics.QuarterMetrics
import nz.stridesync.engine.narrator.AnonymisedCoachSnapshot
import nz.stridesync.engine.narrator.CoachNarrator
import nz.stridesync.engine.narrator.NarratorRejectionReason
import nz.stridesync.engine.narrator.NarratorVerdict
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.MacroPhaseKind
import nz.stridesync.engine.taper.MacroTimelinePlanner
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.RaceEventSpec
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.engine.taper.TaperEngine
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.fit.FitActivityImporter
import nz.stridesync.fit.FitImportConfig
import nz.stridesync.fit.FitWorkoutExporter
import nz.stridesync.sync.BackfillProcessor
import nz.stridesync.sync.RelayApiClient
import nz.stridesync.sync.RelayCoachNarrator
import nz.stridesync.sync.RelaySyncCoordinator
import nz.stridesync.sync.SyncRunOutcome
import nz.stridesync.ui.insights.BiomechHeatmapChartCard
import nz.stridesync.ui.insights.EfChartTab
import nz.stridesync.ui.insights.EfDecouplingChartCard
import nz.stridesync.ui.insights.InsightsChartType
import nz.stridesync.ui.insights.InsightsUiState
import nz.stridesync.ui.insights.InsightsViewModel
import nz.stridesync.ui.plan.PlanScreen
import nz.stridesync.ui.plan.PlanUiState
import nz.stridesync.ui.plan.PlanViewModel
import nz.stridesync.ui.plan.RaceEventDraft
import nz.stridesync.ui.plan.RaceEventEditorContent
import nz.stridesync.ui.records.RecordsAndTestsUiState
import nz.stridesync.ui.records.RecordsAndTestsViewModel
import nz.stridesync.ui.records.TestRunnerScreen
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.today.TodayEvent
import nz.stridesync.ui.today.TodayScreen
import nz.stridesync.ui.today.TodayUiState
import nz.stridesync.ui.today.TodayViewModel
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.Date
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BetaQaAuditHarnessRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `QA-1 120-file zip import resumes cleanly, dedupes webhook duplicate, and ACKs strictly after Room commit`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = StrideSyncDatabase.createInMemory(context)
        val server = MockWebServer()
        server.start()
        try {
            db.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.TIME_GOAL,
                    sexCoefficientBand = SexCoefficientBand.MALE,
                    lthrBpm = 165,
                    maxHrBpm = 188,
                    restingHrBaseline = 48,
                    easyPaceSecPerKm = 330.0,
                    updatedUtc = 1798000000L,
                ),
            )

            // Build 120 unique daily .FIT runs across 120 consecutive days
            val baseStartEpoch = 1787680800L // ~120 days before 2026-12-23
            val fitEntries = (0 until 120).map { dayOffset ->
                val epoch = baseStartEpoch + dayOffset * 86_400L
                val bytes = buildActivityFitBytes(
                    startEpochUtc = epoch,
                    utcOffsetMinutes = 780,
                    durationS = 1800,
                    hrBpmFn = { 142 },
                    speedMpsFn = { 3.2f + (dayOffset % 5) * 0.05f },
                    includeDynamics = false,
                    includeElevAndTemp = true,
                    tempC = 15,
                )
                "run_${String.format("%03d", dayOffset)}.fit" to bytes
            }

            fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
                val baos = ByteArrayOutputStream()
                ZipOutputStream(baos).use { zip ->
                    entries.forEach { (name, bytes) ->
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
                return baos.toByteArray()
            }

            val processor = BackfillProcessor(db)
            val config = FitImportConfig(
                sourcePriority = 1,
                defaultUtcOffsetMinutes = 780,
                restingHrBpm = 48,
                lthrBpm = 165,
                maxHrBpm = 188,
                easyPaceSecPerKm = 330.0,
                thresholdSpeedMps = (1000.0 / 330.0) * 1.25,
            )

            // Pass 1 (interrupted after 60 files)
            val firstHalf = processor.processStream(
                inputStream = ByteArrayInputStream(buildZip(fitEntries.take(60))),
                isZip = true,
                baseConfig = config,
            )
            assertEquals(60, firstHalf.filesScanned)
            assertEquals(60, firstHalf.importedCount)
            assertEquals(60, db.activityDao().getAllActivitiesOrdered().size)

            // Pass 2 (resume full 120-file archive -> 60 overlapping deduped, 60 new = 120 canonical rows)
            val progressSeen = mutableListOf<Int>()
            val fullResume = processor.processStream(
                inputStream = ByteArrayInputStream(buildZip(fitEntries)),
                isZip = true,
                baseConfig = config,
                onProgress = { scanned, _ -> progressSeen += scanned },
            )
            assertEquals(120, fullResume.filesScanned)
            assertEquals(60, fullResume.mergedCount)
            assertTrue(progressSeen.contains(25) && progressSeen.contains(100))
            assertEquals(120, db.activityDao().getAllActivitiesOrdered().size)
            assertEquals(120, db.athleteAndSyncDao().getSyncState()?.importedFitCount)
            assertEquals(BaselineConfidence.HIGH, db.wellnessAndLoadDao().getAllLoadSeries().last().baselineConfidence)

            // Webhook duplicate matching run #119 + R2 failure safety check
            val secretsStore = createTestSecretsStore(tempFolder.root, "qa1_secrets.preferences_pb")
            val athleteKey = secretsStore.getOrCreateAthleteKey()
            secretsStore.saveRelayBearerToken(athleteKey, "qa1-tok", "2026-12-v1")
            val apiClient = RelayApiClient(baseUrl = server.url("/").toString())
            val coordinator = RelaySyncCoordinator(db, secretsStore, apiClient)

            // First simulate R2 download error mid-pull -> zero ACKs may be emitted
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"events":[{"event_id":"ev-fail","event_type":"ACTIVITY_FIT","garmin_ref_id":"g-fail","received_utc":1798000100}]}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"R2_DOWN"}"""))
            val failedOutcome = coordinator.runSync()
            assertTrue(failedOutcome is SyncRunOutcome.Failed)
            assertEquals(2, server.requestCount)
            assertEquals("/v1/relay/events?limit=50", server.takeRequest().path)
            assertEquals("/v1/relay/fit/ev-fail", server.takeRequest().path)

            // Now enqueue valid duplicate webhook matching day 119 -> Room dedupes to 120 rows, then ACK executes last
            val dupFitBytes = fitEntries.last().second
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"events":[{"event_id":"ev-dup-119","event_type":"ACTIVITY_FIT","garmin_ref_id":"g-119","received_utc":1798000200}]}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(dupFitBytes)))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acked":1,"deleted_r2":1}"""))

            val synced = coordinator.runSync()
            assertTrue(synced is SyncRunOutcome.Synced)
            assertEquals(120, db.activityDao().getAllActivitiesOrdered().size)
            assertEquals(120, db.athleteAndSyncDao().getSyncState()?.importedFitCount)
            assertEquals("/v1/relay/events?limit=50", server.takeRequest().path)
            assertEquals("/v1/relay/fit/ev-dup-119", server.takeRequest().path)
            assertEquals("/v1/relay/ack", server.takeRequest().path)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun `QA-2 Engine +4_2 and Chassis -22_5 mismatch renders across Track A & B, supports Pivot-Undo, and preserves Chart 1 range`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val today = LocalDate.now()
            val todayIso = today.toString()

            container.database.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.ENGINE_BUILDER,
                    lthrBpm = 165,
                    maxHrBpm = 185,
                    restingHrBaseline = 50,
                    updatedUtc = 1798000000L,
                ),
            )
            val loadRows = (29 downTo 0).map { d ->
                val isToday = d == 0
                DailyLoadSeriesEntity(
                    localDate = today.minusDays(d.toLong()).toString(),
                    engineCtl = 48.0,
                    engineAtl = 43.8,
                    chassisCtl = 46.0,
                    chassisAtl = 68.5,
                    engineTsbEntering = if (isToday) 4.2 else 1.5,
                    chassisTsbEntering = if (isToday) -22.5 else -6.0,
                    mismatchState = if (isToday) MismatchState.CHASSIS_BOTTLENECK.name else MismatchState.GREEN_BOTH.name,
                    baselineConfidence = BaselineConfidence.HIGH,
                )
            }
            container.database.wellnessAndLoadDao().upsertLoadSeries(loadRows)
            container.database.planningAndEventsDao().upsertTrainingPlan(
                TrainingPlanEntity(
                    id = "plan-qa2",
                    methodId = "PYRAMIDAL",
                    phaseJson = "{}",
                    startLocalDate = today.minusDays(14).toString(),
                    endLocalDate = today.plusWeeks(8).toString(),
                    microcycleLengthDays = 7,
                    isActive = true,
                ),
            )
            val originalWorkout = PlannedWorkoutEntity(
                id = "wo-qa2-today",
                planId = "plan-qa2",
                microcycleIndex = 3,
                sequenceOrder = 1,
                phase = WorkoutPhase.BUILD,
                scheduledLocalDate = todayIso,
                title = "LTHR Cruise Intervals 3x8m",
                rationaleCode = "HIGH_AER_BUILD",
                targetBucket = "HIGH_AER",
                targetSystem = "HR_LTHR",
                stepsJson = StarterWorkoutLibrary.lthrCruiseIntervals3x8m().toStepsJson(),
                expectedEngineLoad = 72.0,
                expectedChassisLoad = 68.0,
                status = PlannedWorkoutStatus.QUEUED,
            )
            container.database.planningAndEventsDao().upsertPlannedWorkouts(listOf(originalWorkout))

            val todayVm = TodayViewModel(container)
            val trackAState = awaitTodayLoaded(todayVm) { it.personaTrack == PersonaTrack.ENGINE_BUILDER && it.todaySession != null }
            assertEquals(MismatchState.CHASSIS_BOTTLENECK, trackAState.mismatchState)
            assertFalse(trackAState.trafficHeadline.contains("CTL"))
            assertFalse(trackAState.trackAVerdictSentence.contains("TSB"))
            assertTrue(trackAState.trackAVerdictSentence.contains("impact", ignoreCase = true) || trackAState.trackAVerdictSentence.contains("flat", ignoreCase = true))

            // Switch to Track B and verify Form values + Pivot / Undo + Chart 1 range preservation
            container.database.athleteAndSyncDao().upsertProfile(
                trackAState.profile!!.copy(personaTrack = PersonaTrack.TIME_GOAL),
            )
            val trackBState = awaitTodayLoaded(todayVm) { it.personaTrack == PersonaTrack.TIME_GOAL }
            assertEquals(4.2, trackBState.engineTsb, 1e-6)
            assertEquals(-22.5, trackBState.chassisTsb, 1e-6)
            assertTrue(trackBState.trackBVerdictSentence.contains("-22.5"))
            assertTrue(trackBState.trackBVerdictSentence.contains("+4.2"))

            val insightsVm = InsightsViewModel(container)
            awaitInsightsLoaded(insightsVm) { it.dualLoad.points.isNotEmpty() }
            val expectedStart = today.minusDays(20).toString()
            val expectedEnd = today.minusDays(5).toString()
            insightsVm.updateVisibleDateRange(InsightsChartType.DUAL_LOAD, expectedStart, expectedEnd)
            val rangeState = awaitInsightsLoaded(insightsVm) {
                it.viewports[InsightsChartType.DUAL_LOAD]?.visibleStartDate == expectedStart
            }
            assertEquals(expectedEnd, rangeState.viewports[InsightsChartType.DUAL_LOAD]?.visibleEndDate)

            // Capture Pivot Undo action and test full Pivot -> Undo round-trip on Track B UI
            var capturedUndo: (() -> Unit)? = null
            val eventsJob = CoroutineScope(Dispatchers.Default).launch {
                todayVm.events.collect { ev ->
                    if (ev is TodayEvent.ShowUndoSnackbar) capturedUndo = ev.undoAction
                }
            }
            try {
                composeRule.setContent {
                    StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                        val snack = remember { SnackbarHostState() }
                        TodayScreen(
                            viewModel = todayVm,
                            snackbarHostState = snack,
                            onOpenPlan = {},
                            onOpenInsights = {},
                            onOpenWorkoutDetail = {},
                            onOpenPivotSheet = {},
                            onOpenActivityDebrief = {},
                            onOpenFlashcardModal = {},
                        )
                    }
                }
                composeRule.onAllNodesWithText("Pivot")[0].performClick()
                composeRule.waitUntil(timeoutMillis = 3_000) {
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    todayVm.uiState.value.todaySession?.status == PlannedWorkoutStatus.PIVOTED && capturedUndo != null
                }
                assertEquals(PlannedWorkoutStatus.PIVOTED, todayVm.uiState.value.todaySession?.status)

                capturedUndo!!.invoke()
                composeRule.waitUntil(timeoutMillis = 3_000) {
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    todayVm.uiState.value.todaySession?.status == PlannedWorkoutStatus.QUEUED
                }
                assertEquals("LTHR Cruise Intervals 3x8m", todayVm.uiState.value.todaySession?.title)
            } finally {
                eventsJob.cancel()
            }
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `QA-3 Steady runs 14C vs 24_5C vs null temp flag heat confounder and Exclude Heat hides without DB deletion`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val today = LocalDate.now()
            val dao = container.database.activityDao()
            dao.upsertActivity(
                ActivityEntity(
                    id = "ef-cool-14c",
                    sourcePriority = 1,
                    sportKey = "ROAD_RUN",
                    startEpochUtc = 1797000000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(4).toString(),
                    durationActiveS = 2400,
                    durationElapsedS = 2400,
                    distanceM = 8000.0,
                    avgHr = 142.0,
                    avgPaceSecPerKm = 300.0,
                    avgTempC = 14.0,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    engineLoadRaw = 60.0,
                    chassisLoad = 55.0,
                    isSteadyState = true,
                    efficiencyFactor = 1.64,
                    decouplingPct = 2.8,
                    heatConfounder = false,
                ),
            )
            dao.upsertActivity(
                ActivityEntity(
                    id = "ef-hot-24c",
                    sourcePriority = 1,
                    sportKey = "ROAD_RUN",
                    startEpochUtc = 1797200000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(2).toString(),
                    durationActiveS = 2400,
                    durationElapsedS = 2400,
                    distanceM = 7800.0,
                    avgHr = 152.0,
                    avgPaceSecPerKm = 315.0,
                    avgTempC = 24.5,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    engineLoadRaw = 70.0,
                    chassisLoad = 56.0,
                    isSteadyState = true,
                    efficiencyFactor = 1.44,
                    decouplingPct = 7.5,
                    heatConfounder = true,
                ),
            )
            dao.upsertActivity(
                ActivityEntity(
                    id = "ef-null-temp",
                    sourcePriority = 1,
                    sportKey = "ROAD_RUN",
                    startEpochUtc = 1797400000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(1).toString(),
                    durationActiveS = 2400,
                    durationElapsedS = 2400,
                    distanceM = 8000.0,
                    avgHr = 144.0,
                    avgPaceSecPerKm = 305.0,
                    avgTempC = null,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    engineLoadRaw = 62.0,
                    chassisLoad = 55.0,
                    isSteadyState = true,
                    efficiencyFactor = 1.57,
                    decouplingPct = 3.9,
                    heatConfounder = false,
                ),
            )

            val vm = InsightsViewModel(container)
            val initial = awaitInsightsLoaded(vm) { it.efDecoupling.points.size == 3 }
            assertEquals(true, initial.efDecoupling.hasAnyTempMissing)
            assertTrue(initial.efDecoupling.points.first { it.activityId == "ef-hot-24c" }.heatConfounder)
            assertFalse(initial.efDecoupling.points.first { it.activityId == "ef-cool-14c" }.heatConfounder)
            assertFalse(initial.efDecoupling.points.first { it.activityId == "ef-null-temp" }.heatConfounder)

            composeRule.setContent {
                val uiState = vm.uiState
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        EfDecouplingChartCard(
                            state = uiState.value.efDecoupling,
                            unitSystem = UnitSystem.METRIC,
                            timeframe = uiState.value.timeframe,
                            baselineConfidence = BaselineConfidence.HIGH,
                            trackedDays = 30,
                            viewport = uiState.value.viewports[InsightsChartType.EFFICIENCY_DECOUPLING]!!,
                            isFullscreen = false,
                            onSelectTimeframe = vm::setTimeframe,
                            onSelectTab = vm::setEfTab,
                            onSelectDurationFilter = vm::setEfDurationFilter,
                            onToggleExcludeHeat = vm::toggleExcludeHeat,
                            onTogglePan = {},
                            onVisibleDatesChanged = { _, _ -> },
                            onInspectPoint = { _, _ -> },
                            onOpenActivityDebrief = {},
                            onExpand = {},
                            onOpenGlossary = {},
                        )
                    }
                }
            }

            composeRule.onNodeWithText("Exclude Heat").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Temperature unavailable on some runs — heat confounder check skipped where missing.").performScrollTo().assertIsDisplayed()

            vm.toggleExcludeHeat()
            val filtered = awaitInsightsLoaded(vm) { it.efDecoupling.excludeHeat && it.efDecoupling.points.size == 2 }
            assertFalse(filtered.efDecoupling.points.any { it.activityId == "ef-hot-24c" })
            assertEquals(3, container.database.activityDao().getAllActivitiesOrdered().size)
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `QA-4 Biomech FULL_DYNAMICS vs BASIC_WRIST vs -3_5pct downhill Q4 masks without holding long run flat`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val today = LocalDate.now()
            val dao = container.database.activityDao()

            // Verify -3.5% downhill Q4 masks collapse cleanly and Smart Queue does NOT hold long run flat
            val downhillEval = BiomechanicsFatigueDetector.evaluateFromQuarters(
                durationSeconds = 3600,
                q2 = QuarterMetrics(avgHrBpm = 148.0, avgSpeedMps = 3.2, avgCadenceSpm = 176.0, avgGradePct = 0.2),
                q4 = QuarterMetrics(avgHrBpm = 158.0, avgSpeedMps = 3.2, avgCadenceSpm = 166.0, avgGradePct = -3.5),
            )
            assertEquals(BiomechanicalMaskReason.DOWNHILL_Q4, downhillEval.maskReason)
            assertFalse(downhillEval.formCollapseFlag)

            val queueDecision = CoachingMethodRouter.evaluateSmartQueuePivot(
                SmartQueueContext(
                    plannedSessionTitle = "Long Aerobic Run",
                    plannedIsQuality = false,
                    plannedIsLongRun = true,
                    plannedDurationMinutes = 90,
                    priorLongRunFormCollapse = downhillEval.formCollapseFlag,
                    mismatchState = MismatchState.GREEN_BOTH,
                ),
            )
            assertEquals(PivotAction.EXECUTE_PLANNED, queueDecision.action)

            // Seed 1 FULL_DYNAMICS collapse + 1 BASIC_WRIST + 1 DOWNHILL_Q4 (-3.5%)
            dao.upsertActivity(
                ActivityEntity(
                    id = "bio-full",
                    sourcePriority = 1,
                    sportKey = "ROAD_RUN",
                    startEpochUtc = 1797100000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(6).toString(),
                    durationActiveS = 3600,
                    durationElapsedS = 3600,
                    distanceM = 12000.0,
                    hasRunningDynamics = true,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    formCollapseFlag = true,
                    formCollapseConf = FormCollapseConf.FULL_DYNAMICS,
                ),
            )
            dao.upsertQuarters(
                listOf(
                    ActivityQuarterEntity("bio-full", 1, avgHr = 144.0, avgPaceSecPerKm = 300.0, avgCadenceSpm = 179.0, avgGctMs = 230.0, avgVoMm = 81.5, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-full", 2, avgHr = 148.0, avgPaceSecPerKm = 300.0, avgCadenceSpm = 178.0, avgGctMs = 232.0, avgVoMm = 82.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-full", 3, avgHr = 153.0, avgPaceSecPerKm = 302.0, avgCadenceSpm = 173.0, avgGctMs = 240.0, avgVoMm = 86.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-full", 4, avgHr = 158.0, avgPaceSecPerKm = 304.0, avgCadenceSpm = 168.0, avgGctMs = 248.0, avgVoMm = 89.5, avgGradePct = 0.0),
                ),
            )

            dao.upsertActivity(
                ActivityEntity(
                    id = "bio-basic",
                    sourcePriority = 1,
                    sportKey = "ROAD_RUN",
                    startEpochUtc = 1797200000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(3).toString(),
                    durationActiveS = 3000,
                    durationElapsedS = 3000,
                    distanceM = 10000.0,
                    hasRunningDynamics = false,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    formCollapseFlag = false,
                    formCollapseConf = FormCollapseConf.BASIC_WRIST,
                ),
            )
            dao.upsertQuarters(
                listOf(
                    ActivityQuarterEntity("bio-basic", 1, avgHr = 142.0, avgPaceSecPerKm = 300.0, avgCadenceSpm = 175.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-basic", 2, avgHr = 144.0, avgPaceSecPerKm = 300.0, avgCadenceSpm = 174.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-basic", 3, avgHr = 145.0, avgPaceSecPerKm = 301.0, avgCadenceSpm = 174.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-basic", 4, avgHr = 146.0, avgPaceSecPerKm = 301.0, avgCadenceSpm = 173.0, avgGradePct = 0.1),
                ),
            )

            dao.upsertActivity(
                ActivityEntity(
                    id = "bio-downhill",
                    sourcePriority = 1,
                    sportKey = "TRAIL_RUN",
                    startEpochUtc = 1797300000L,
                    utcOffsetMinutes = 780,
                    localDate = today.minusDays(1).toString(),
                    durationActiveS = 3600,
                    durationElapsedS = 3600,
                    distanceM = 11500.0,
                    hasRunningDynamics = false,
                    loadQuality = LoadQuality.STREAM_EXACT,
                    formCollapseFlag = false,
                    formCollapseConf = FormCollapseConf.BASIC_WRIST,
                ),
            )
            dao.upsertQuarters(
                listOf(
                    ActivityQuarterEntity("bio-downhill", 1, avgHr = 144.0, avgPaceSecPerKm = 305.0, avgCadenceSpm = 177.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-downhill", 2, avgHr = 146.0, avgPaceSecPerKm = 305.0, avgCadenceSpm = 176.0, avgGradePct = 0.0),
                    ActivityQuarterEntity("bio-downhill", 3, avgHr = 150.0, avgPaceSecPerKm = 300.0, avgCadenceSpm = 172.0, avgGradePct = -1.2),
                    ActivityQuarterEntity("bio-downhill", 4, avgHr = 156.0, avgPaceSecPerKm = 290.0, avgCadenceSpm = 165.0, avgGradePct = -3.5),
                ),
            )

            val vm = InsightsViewModel(container)
            val loaded = awaitInsightsLoaded(vm) { it.biomech.rows.size == 3 }
            val fullRow = loaded.biomech.rows.first { it.activityId == "bio-full" }
            val basicRow = loaded.biomech.rows.first { it.activityId == "bio-basic" }
            val dhRow = loaded.biomech.rows.first { it.activityId == "bio-downhill" }

            assertEquals(BiomechanicalConfidence.FULL_DYNAMICS, fullRow.confidence)
            assertTrue(fullRow.formCollapseFlag)
            assertEquals(BiomechanicalConfidence.BASIC_WRIST, basicRow.confidence)
            assertEquals(BiomechanicalMaskReason.DOWNHILL_Q4, dhRow.maskReason)
            assertFalse(dhRow.formCollapseFlag)

            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        BiomechHeatmapChartCard(
                            state = loaded.biomech,
                            unitSystem = UnitSystem.METRIC,
                            baselineConfidence = BaselineConfidence.HIGH,
                            trackedDays = 30,
                            isFullscreen = false,
                            onToggleRowExpanded = {},
                            onOpenActivityDebrief = {},
                            onOpenDynamicsLegend = {},
                            onExpand = {},
                            onOpenGlossary = {},
                        )
                    }
                }
            }
            composeRule.onNodeWithText("Pod or compatible watch").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Q4 downhill — skipped (-3.5%)").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("FORM COLLAPSE · 4 concurrent Q4 signals").performScrollTo().assertIsDisplayed()
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `QA-5 12-day cycle blocks B-inside-A silent save, renders clamped B_BIG_WEEK 1_00x under CHASSIS_BOTTLENECK, and reaches T-1 shakeout`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val today = LocalDate.now()
            val aDate = today.plusDays(65)
            val validBDate = today.plusDays(28)

            container.database.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.TIME_GOAL,
                    sexCoefficientBand = SexCoefficientBand.NEUTRAL,
                    ageYears = 34,
                    lthrBpm = 165,
                    maxHrBpm = 185,
                    microcycleLengthDays = 12,
                    updatedUtc = 1798000000L,
                ),
            )
            container.database.wellnessAndLoadDao().upsertLoadSeries(
                listOf(
                    DailyLoadSeriesEntity(
                        localDate = today.toString(),
                        engineCtl = 44.0,
                        chassisCtl = 42.0,
                        engineTsbEntering = 4.2,
                        chassisTsbEntering = -22.5,
                        mismatchState = MismatchState.CHASSIS_BOTTLENECK.name,
                        baselineConfidence = BaselineConfidence.HIGH,
                    ),
                ),
            )
            container.database.planningAndEventsDao().upsertTrainingPlan(
                TrainingPlanEntity(
                    id = "plan-qa5",
                    methodId = "PYRAMIDAL",
                    phaseJson = "{}",
                    startLocalDate = today.toString(),
                    endLocalDate = aDate.plusWeeks(4).toString(),
                    microcycleLengthDays = 12,
                    isActive = true,
                ),
            )
            container.database.planningAndEventsDao().upsertRaceEvent(
                RaceEventEntity(
                    id = "race-a",
                    planId = "plan-qa5",
                    name = "Target Half Marathon",
                    eventDateLocal = aDate.toString(),
                    distanceM = 21_098,
                    priority = EventPriority.PRIMARY_A.name,
                    source = RaceEventSource.MANUAL,
                    taperDaysComputed = 14,
                    recoveryDaysComputed = 10,
                    status = RaceEventStatus.UPCOMING,
                ),
            )
            container.database.planningAndEventsDao().upsertRaceEvent(
                RaceEventEntity(
                    id = "race-b",
                    planId = "plan-qa5",
                    name = "Mid-Build 10K",
                    eventDateLocal = validBDate.toString(),
                    distanceM = 10_000,
                    priority = EventPriority.SECONDARY_B.name,
                    bMode = SecondaryBStrategy.TRAIN_THROUGH.name,
                    source = RaceEventSource.MANUAL,
                    taperDaysComputed = 7,
                    recoveryDaysComputed = 5,
                    status = RaceEventStatus.UPCOMING,
                ),
            )

            val vm = PlanViewModel(container)
            val state = awaitPlanLoaded(vm)
            val timeline = requireNotNull(state.timelinePlan)

            // Verify B-inside-A collision guard blocks silent save
            val conflictWarnings = vm.previewCollisions(
                RaceEventDraft(
                    name = "Blocked Tune-up B",
                    eventDateLocal = aDate.minusDays(8).toString(),
                    distanceM = 10_000,
                    priority = EventPriority.SECONDARY_B,
                    bMode = SecondaryBStrategy.TRAIN_THROUGH,
                ),
            )
            assertTrue(conflictWarnings.any { it.blocksSilentSave })

            // Verify 12-day rolling cycle + clamped B_BIG_WEEK + T-1 shakeout
            assertEquals(12, timeline.cycleLengthDays)
            val bigWeekDays = timeline.days.filter { it.phase == MacroPhaseKind.B_BIG_WEEK }
            assertTrue(bigWeekDays.isNotEmpty())
            assertTrue(bigWeekDays.all { it.isVolumeClamped && it.volumeMultiplier == 1.0 })

            val tMinus1 = timeline.days.first { it.date == aDate.minusDays(1) }
            assertEquals(MacroPhaseKind.TAPER, tMinus1.phase)
            assertEquals(0.30, tMinus1.volumeMultiplier, 0.01)

            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    val snack = remember { SnackbarHostState() }
                    PlanScreen(
                        viewModel = vm,
                        snackbarHostState = snack,
                        onOpenWorkoutDetail = {},
                        onOpenRaceDetail = {},
                        onOpenMethodRouter = {},
                    )
                }
            }
            composeRule.onNodeWithText("C1 (12d)").assertIsDisplayed()
            composeRule.onNodeWithText("B_BIG_WEEK clamped 1.00x (chassis guard)").assertIsDisplayed()
            composeRule.onNodeWithTag("macro_timeline_lazy_row").performScrollToNode(hasText("DL"))
            composeRule.onNodeWithText("DL").assertIsDisplayed()
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `QA6 ssbackup tamper reject and 16 table restore`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "qa6-backup.db"
        context.deleteDatabase(dbName)
        context.getDatabasePath(dbName).parentFile?.mkdirs()

        var db = Room.databaseBuilder(context, StrideSyncDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val manager = PortableBackupManager(context, databaseName = dbName, appVersionName = "1.0-qa6")

        try {
            // Seed sealed relay token on source device (must NOT enter .ssbackup)
            val sourceSecrets = createTestSecretsStore(tempFolder.root, "qa6_source_secrets.preferences_pb")
            val athleteKey = sourceSecrets.getOrCreateAthleteKey()
            sourceSecrets.saveRelayBearerToken(athleteKey, "secret-relay-token-qa6", "2026-12-v1")

            seedAll16RoomTables(db)

            val out = ByteArrayOutputStream()
            val exp = manager.exportBackup(db, out, "nz-mountain-goat-42")
            assertTrue("exportBackup failed: ${(exp as? PortableExportOutcome.Failure)?.reason}", exp is PortableExportOutcome.Success)
            val backupBytes = out.toByteArray()

            // Wipe DB simulating fresh install
            db.close()
            context.deleteDatabase(dbName)
            db = Room.databaseBuilder(context, StrideSyncDatabase::class.java, dbName)
                .allowMainThreadQueries()
                .build()

            // 1. Wrong passphrase rejected without restoring rows
            val wrongPass = manager.restoreBackup(db, ByteArrayInputStream(backupBytes), "wrong-passphrase-123")
            assertTrue(wrongPass is PortableRestoreOutcome.Failure)
            assertEquals(0, db.activityDao().getAllActivitiesOrdered().size)

            // 2. 1-byte tamper in payload rejected without restoring rows
            val tampered = backupBytes.copyOf()
            tampered[tampered.size - 10] = (tampered[tampered.size - 10].toInt() xor 0xFF).toByte()
            val tamperRes = manager.restoreBackup(db, ByteArrayInputStream(tampered), "nz-mountain-goat-42")
            assertTrue(tamperRes is PortableRestoreOutcome.Failure)
            assertEquals(0, db.activityDao().getAllActivitiesOrdered().size)

            // 3. Valid passphrase restores ALL 16 tables on fresh DB while leaving RelaySecretsStore Disconnected
            val restoreRes = manager.restoreBackup(db, ByteArrayInputStream(backupBytes), "nz-mountain-goat-42")
            assertTrue(restoreRes is PortableRestoreOutcome.Success)
            assertTrue((restoreRes as PortableRestoreOutcome.Success).promptGarminReconnect)

            val expectedTables = listOf(
                "athlete_profile",
                "hr_zone_history",
                "sport_multipliers",
                "sync_state",
                "activities",
                "activity_quarters",
                "activity_stream_blobs",
                "daily_wellness",
                "daily_load_series",
                "training_plans",
                "planned_workouts",
                "race_events",
                "insight_flashcards",
                "fitness_test_results",
                "personal_records",
                "test_schedules",
            )
            assertEquals(16, expectedTables.size)
            // Verify the 16 seeded domain tables all contain >= 1 restored row (push log covered too)
            val sqlite = db.openHelper.readableDatabase
            expectedTables.forEach { table ->
                sqlite.query("SELECT COUNT(*) FROM $table").use { cursor ->
                    assertTrue("Expected row in restored table $table", cursor.moveToFirst() && cursor.getInt(0) >= 1)
                }
            }

            // Fresh-install RelaySecretsStore contains NO restored OAuth/bearer token
            val freshInstallSecrets = createTestSecretsStore(tempFolder.root, "qa6_fresh_secrets.preferences_pb")
            assertTrue(freshInstallSecrets.readCredentials() is RelayCredentialsState.Disconnected)
        } finally {
            if (db.isOpen) db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `QA-7 CoachNarrator defaults OFF with zero HTTP calls and falls back on -30_0 hallucination, 429 limit, and 4s timeout`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val apiClient = RelayApiClient(baseUrl = server.url("/").toString())
            val snapshot = AnonymisedCoachSnapshot(
                engineTsbEntering = 4.2,
                chassisTsbEntering = -22.5,
                chassisCtl7dDelta = 6.4,
                daysToNextEvent = 44,
            )
            val fallback = "Engine +4.2, Chassis -22.5. Swap to low-impact cross-train."

            // 1. OFF default -> 0 HTTP requests
            val offNarrator = RelayCoachNarrator(apiClient = apiClient, bearerTokenProvider = { "tok" })
            assertFalse(offNarrator.isEnabled)
            assertTrue(offNarrator.timeoutMillis <= CoachNarrator.MAX_TIMEOUT_MILLIS)
            val offRes = offNarrator.generateSummary(snapshot, fallback)
            assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, offRes.verdict)
            assertEquals(NarratorRejectionReason.DISABLED_BY_DEFAULT, offRes.reason)
            assertEquals(0, server.requestCount)

            val enabledNarrator = RelayCoachNarrator(
                apiClient = apiClient,
                bearerTokenProvider = { "tok" },
                isEnabled = true,
                requestedTimeoutMillis = 6_000L, // clamps down to <= 4000 ms
            )
            assertEquals(4000L, enabledNarrator.timeoutMillis)

            // 2. -30.0 hallucination -> on-device verifier fallback + verify zero PII sent in JSON
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"status":"ACCEPT","headline":"Take extra rest","body":"Chassis dropped to -30.0 today."}""",
                ),
            )
            val hallucinationOutcome = enabledNarrator.generateFlashcardSummary(snapshot, fallback)
            assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, hallucinationOutcome.verification.verdict)
            assertEquals(NarratorRejectionReason.UNVERIFIED_NUMBER, hallucinationOutcome.verification.reason)
            assertEquals(fallback, hallucinationOutcome.verification.finalText)
            assertFalse(hallucinationOutcome.verification.isAiWorded)

            val recordedReq = server.takeRequest()
            val bodyJson = recordedReq.body.readUtf8()
            assertEquals("/v1/narrate", recordedReq.path)
            assertFalse(bodyJson.contains("name", ignoreCase = true))
            assertFalse(bodyJson.contains("lat", ignoreCase = true))
            assertFalse(bodyJson.contains("title", ignoreCase = true))

            // 3. HTTP 429 daily limit -> deterministic fallback with rateLimited flag
            server.enqueue(
                MockResponse().setResponseCode(429).setBody(
                    """{"status":"FALLBACK_DETERMINISTIC","reason":"RATE_LIMITED"}""",
                ),
            )
            val limitedOutcome = enabledNarrator.generateFlashcardSummary(snapshot, fallback)
            assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, limitedOutcome.verification.verdict)
            assertTrue(limitedOutcome.rateLimited)
            assertEquals(fallback, limitedOutcome.verification.finalText)
            assertFalse(limitedOutcome.verification.isAiWorded)
            server.takeRequest()

            // 4. 5s slow server -> cleanly times out at <= 4 s and falls back deterministically
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBodyDelay(5, TimeUnit.SECONDS)
                    .setBody("""{"status":"ACCEPT","headline":"Delayed","body":"Engine +4.2"}"""),
            )
            val t0 = System.currentTimeMillis()
            val timeoutOutcome = enabledNarrator.generateFlashcardSummary(snapshot, fallback)
            val elapsedMs = System.currentTimeMillis() - t0
            assertEquals(NarratorVerdict.FALLBACK_DETERMINISTIC, timeoutOutcome.verification.verdict)
            assertEquals(NarratorRejectionReason.TIMEOUT, timeoutOutcome.verification.reason)
            assertEquals(fallback, timeoutOutcome.verification.finalText)
            assertTrue("Expected <= 4600 ms timeout, took $elapsedMs ms", elapsedMs <= 4600L)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `QA-8 NZDT 06_00 anchors local_date, 15s HR-lag burst overrides to anaerLoad, +8 bpm Max HR triggers guardrail, and FIT workout round-trips`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = StrideSyncDatabase.createInMemory(context)
        try {
            // 2026-12-22T17:00:00Z + 780m (NZDT UTC+13) == 2026-12-23 06:00 local time
            val nzdtEpochUtc = 1797958800L
            db.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.TIME_GOAL,
                    sexCoefficientBand = SexCoefficientBand.MALE,
                    lthrBpm = 165,
                    maxHrBpm = 178,
                    restingHrBaseline = 50,
                    easyPaceSecPerKm = 345.0, // threshold ~ 3.62 m/s; >=120% = 4.35 m/s
                    updatedUtc = nzdtEpochUtc - 1000L,
                ),
            )

            // 600 s run with seconds 200..214 (15 s) at 5.0 m/s while HR stays lagged at 145 bpm
            val fitBytes = buildActivityFitBytes(
                startEpochUtc = nzdtEpochUtc,
                utcOffsetMinutes = 780,
                durationS = 600,
                hrBpmFn = { 145 },
                speedMpsFn = { s -> if (s in 200..214) 5.0f else 2.9f },
                includeDynamics = true,
                includeElevAndTemp = true,
                tempC = 14,
                zonesMaxHr = 186, // +8 bpm above 178 bpm baseline
            )

            val importer = FitActivityImporter()
            val config = FitImportConfig(
                sourcePriority = 1,
                defaultUtcOffsetMinutes = 780,
                restingHrBpm = 50,
                lthrBpm = 165,
                maxHrBpm = 178,
                easyPaceSecPerKm = 345.0,
                // Leave thresholdSpeedMps null to verify FitActivityImporter fallback from easyPaceSecPerKm
            )
            val parsed = importer.parse(fitBytes, config)
            assertTrue(parsed is nz.stridesync.fit.FitParseResult.Success)
            val payload = (parsed as nz.stridesync.fit.FitParseResult.Success).payload

            assertEquals("2026-12-23", payload.activity.localDate)
            assertTrue("Expected anaerLoad > 0 from 15s burst override", payload.activity.anaerLoad > 0.0)
            val bucketSum = payload.activity.lowAerLoad + payload.activity.highAerLoad + payload.activity.anaerLoad
            assertEquals(payload.activity.engineLoadRaw, bucketSum, 1e-6)

            // Persist via Repository & verify +8 bpm Max HR spike stays pending without silent overwrite
            val repo = ActivityRepository(db)
            val upsert = db.runInTransaction<nz.stridesync.data.UpsertedActivityResult> {
                runBlocking { repo.upsertFitActivityInTransaction(payload) }
            }
            assertEquals(186, upsert.pendingMaxHrBpm)
            val storedProfile = db.athleteAndSyncDao().getProfile()!!
            assertEquals(178, storedProfile.maxHrBpm)
            assertEquals(186, storedProfile.pendingMaxHrBpm)

            // Export 3x structured workout .FIT and decode back via Garmin SDK
            val exporter = FitWorkoutExporter()
            val intervalPlan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
            val workoutFit = exporter.exportToFitBytes(plan = intervalPlan, lthrBpm = 165, maxHrBpm = 178)
            val decodedWorkout = FitDecoder().decode(ByteArrayInputStream(workoutFit))
            val steps = decodedWorkout.workoutStepMesgs
            assertEquals(5, steps.size)
            assertEquals(WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT, steps[3].durationType)
            assertEquals(3L, steps[3].repeatSteps)
            assertEquals(WktStepTarget.HEART_RATE, steps[1].targetType)
            assertEquals(153L + WorkoutHr.BPM_OFFSET, steps[1].customTargetHeartRateLow) // round(165 * 0.93) + 100
        } finally {
            db.close()
        }
    }

    @Test
    fun `QA-9 Bronco 5_22 turn speed, CHASSIS_BOTTLENECK warning, screen-awake runner, and fake 2_15 1km GPS-teleport quarantine`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            // Confirm Bronco 5:22 (322.0 s) turn-adjusted speed & CHASSIS_BOTTLENECK safety gate
            val broncoRes = FitnessTestsCalculator.evaluateBronco(322.0)
            assertEquals(3.977, broncoRes.turnAdjustedSpeedMps, 0.01)

            val safety = FitnessTestsCalculator.evaluateSafetyGate(
                testType = FitnessTestType.BRONCO,
                mismatchState = MismatchState.CHASSIS_BOTTLENECK,
                isRestReadinessBand = false,
            )
            assertFalse(safety.allowedWithoutWarning)
            assertEquals(FitnessTestType.MAF_5K, safety.recommendedSwap)

            // Seed CONFIRMED 1 km PB (260 s) + CHASSIS_BOTTLENECK day
            val todayIso = LocalDate.now().toString()
            container.database.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.TIME_GOAL,
                    sexCoefficientBand = SexCoefficientBand.MALE,
                    lthrBpm = 165,
                    maxHrBpm = 188,
                    restingHrBaseline = 50,
                    updatedUtc = 1798000000L,
                ),
            )
            container.database.wellnessAndLoadDao().upsertLoadSeries(
                listOf(
                    DailyLoadSeriesEntity(
                        localDate = todayIso,
                        engineCtl = 45.0,
                        chassisCtl = 45.0,
                        engineTsbEntering = 4.0,
                        chassisTsbEntering = -22.5,
                        mismatchState = MismatchState.CHASSIS_BOTTLENECK.name,
                    ),
                ),
            )
            container.database.testsAndRecordsDao().upsertPersonalRecord(
                PersonalRecordEntity(
                    id = "confirmed-1k",
                    recordKey = PersonalRecordKey.D_1K,
                    valueNumeric = 260.0,
                    datePrecision = DbDatePrecision.EXACT,
                    dateLabel = "2026-08-01",
                    sortEpochUtc = 1785542400L,
                    entryKind = PersonalRecordEntryKind.OFFICIAL_RACE,
                    status = PersonalRecordStatus.CONFIRMED,
                    isGpsSuspect = false,
                ),
            )

            // Import .FIT with fake 2:15 (135 s) 1 km GPS-teleport segment -> must stage as CANDIDATE + isGpsSuspect
            val glitchFit = buildActivityFitBytes(
                startEpochUtc = 1797958800L,
                utcOffsetMinutes = 780,
                durationS = 200,
                hrBpmFn = { 155 },
                speedMpsFn = { s -> if (s in 30..166) 7.46f else 3.2f }, // 135s (~2:15) 1km GPS glitch (<140s gate)
                includeDynamics = false,
                includeElevAndTemp = false,
            )
            val parsedGlitch = FitActivityImporter().parse(
                glitchFit,
                FitImportConfig(sourcePriority = 1, restingHrBpm = 50, lthrBpm = 165, maxHrBpm = 188),
            ) as nz.stridesync.fit.FitParseResult.Success
            val repo = ActivityRepository(container.database)
            container.database.withTransaction {
                repo.upsertFitActivityInTransaction(parsedGlitch.payload)
            }

            val confirmed1k = container.database.testsAndRecordsDao().getConfirmedByRecordKey(PersonalRecordKey.D_1K)
            assertEquals(1, confirmed1k.size)
            assertEquals(260.0, confirmed1k.single().valueNumeric, 1e-6)

            val candidate1k = container.database.testsAndRecordsDao()
                .getRecordsByStatus(PersonalRecordStatus.CANDIDATE)
                .firstOrNull { it.recordKey == PersonalRecordKey.D_1K }
            assertNotNull("Expected 2:15 1km candidate staged in quarantine", candidate1k)
            assertTrue(candidate1k!!.isGpsSuspect)
            assertTrue(candidate1k.valueNumeric <= 136.0)

            // Save 5:22 Bronco via RecordsAndTestsViewModel and verify persisted speed & TestRunner FLAG_KEEP_SCREEN_ON
            val recordsVm = RecordsAndTestsViewModel(container)
            awaitRecordsLoaded(recordsVm)
            recordsVm.saveScoredFitnessTest(
                testType = FitnessTestType.BRONCO,
                performedDate = todayIso,
                finishTimeS = 322.0,
                distanceM = FitnessTestsCalculator.BRONCO_DISTANCE_M,
                beepLevel = null,
                beepShuttle = null,
                avgHrBpm = 179.0,
                surface = "GRASS",
                notes = "QA-9 5:22 Bronco",
            )
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                runBlocking {
                    container.database.testsAndRecordsDao().getFitnessTestsByType("BRONCO").isNotEmpty()
                }
            }
            val savedBronco = container.database.testsAndRecordsDao().getFitnessTestsByType("BRONCO").first()
            assertEquals(322.0, savedBronco.finishTimeS!!, 1e-6)
            assertEquals(3.977, savedBronco.turnAdjustedSpeedMps!!, 0.01)

            var runnerActivity: Activity? = null
            composeRule.setContent {
                runnerActivity = LocalContext.current.findHostActivity()
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    TestRunnerScreen(
                        testTypeRaw = "BRONCO",
                        viewModel = recordsVm,
                        onBack = {},
                    )
                }
            }
            composeRule.onNodeWithText("Instant Go").performClick()
            assertTrue(
                "Expected FLAG_KEEP_SCREEN_ON while TestRunnerScreen is active",
                ((runnerActivity?.window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0,
            )
            repeat(15) {
                composeRule.onNodeWithTag("bronco_lap_btn").performClick()
            }
            composeRule.onNodeWithTag("bronco_save_btn").performScrollTo().assertIsDisplayed()
        } finally {
            container.database.close()
        }
    }

    private suspend fun seedAll16RoomTables(target: StrideSyncDatabase) {
        target.athleteAndSyncDao().upsertSportMultipliers(SportMultiplierSeeds.DEFAULTS)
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
                id = "act-qa6-1",
                garminActivityId = "g-qa6-1",
                fitSha256 = "sha-qa6-1",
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
            (1..4).map { ActivityQuarterEntity("act-qa6-1", it, avgHr = 150.0 + it) },
        )
        target.activityDao().upsertStreamBlob(
            ActivityStreamBlobEntity("act-qa6-1", 1, StreamBlobCodec.CODEC_NAME, byteArrayOf(1, 2, 3, 4)),
        )
        target.wellnessAndLoadDao().upsertWellness(
            DailyWellnessEntity(localDate = "2026-12-23", sleepScore = 84, restingHr = 49, readinessBand = WellnessReadinessBand.READY),
        )
        target.wellnessAndLoadDao().upsertLoadSeries(
            listOf(DailyLoadSeriesEntity(localDate = "2026-12-23", engineCtl = 42.5, chassisCtl = 38.0)),
        )
        target.planningAndEventsDao().upsertTrainingPlan(
            TrainingPlanEntity("plan-qa6-1", "PYRAMIDAL", "{}", "2026-12-01", "2027-03-21", 7),
        )
        target.planningAndEventsDao().upsertRaceEvent(
            RaceEventEntity(
                id = "evt-qa6-1",
                planId = "plan-qa6-1",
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
                    id = "wo-qa6-1",
                    planId = "plan-qa6-1",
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
                    linkedEventId = "evt-qa6-1",
                ),
            ),
        )
        target.planningAndEventsDao().upsertInsightFlashcards(
            listOf(
                InsightFlashcardEntity(
                    id = "fc-qa6-1",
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
                id = "test-qa6-1",
                testType = "BRONCO",
                performedLocalDate = "2026-12-23",
                linkedActivityId = "act-qa6-1",
                finishTimeS = 322.0,
                turnAdjustedSpeedMps = 3.977,
            ),
        )
        target.testsAndRecordsDao().upsertPersonalRecord(
            PersonalRecordEntity(
                id = "pb-qa6-5k",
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

    private fun createTestSecretsStore(root: File, fileName: String): RelaySecretsStore {
        val keyProvider = object : RelayKeyProvider {
            private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            override fun getOrCreateSecretKey(): SecretKey = key
            override fun deleteKey() {}
        }
        val ds = PreferenceDataStoreFactory.create(
            produceFile = { File(root, fileName) },
        )
        val cipherCtor = RelaySecretCipher::class.java.getDeclaredConstructor(RelayKeyProvider::class.java)
        cipherCtor.isAccessible = true
        val cipher = cipherCtor.newInstance(keyProvider)

        val storeCtor = RelaySecretsStore::class.java.getDeclaredConstructor(
            androidx.datastore.core.DataStore::class.java,
            RelaySecretCipher::class.java,
        )
        storeCtor.isAccessible = true
        return storeCtor.newInstance(ds, cipher)
    }

    private fun buildActivityFitBytes(
        startEpochUtc: Long,
        utcOffsetMinutes: Int,
        durationS: Int,
        hrBpmFn: (Int) -> Int,
        speedMpsFn: (Int) -> Float,
        includeDynamics: Boolean,
        includeElevAndTemp: Boolean,
        tempC: Int = 18,
        zonesMaxHr: Int? = null,
    ): ByteArray {
        val tempFile = File.createTempFile("stridesync-qa-", ".fit")
        try {
            val encoder = FileEncoder(tempFile, Fit.ProtocolVersion.V2_0)
            val startDateTime = DateTime(Date(startEpochUtc * 1000L))
            val endDateTime = DateTime(Date((startEpochUtc + durationS) * 1000L))

            encoder.write(
                FileIdMesg().apply {
                    type = FitFileType.ACTIVITY
                    manufacturer = Manufacturer.GARMIN
                    product = 1
                    timeCreated = startDateTime
                },
            )
            if (zonesMaxHr != null) {
                encoder.write(
                    ZonesTargetMesg().apply {
                        maxHeartRate = zonesMaxHr.toShort()
                        thresholdHeartRate = 165.toShort()
                    },
                )
            }
            var distAcc = 0f
            var hrSum = 0L
            var hrMax = 0
            for (s in 0 until durationS) {
                val hr = hrBpmFn(s)
                val spd = speedMpsFn(s)
                hrSum += hr
                if (hr > hrMax) hrMax = hr
                distAcc += spd
                encoder.write(
                    RecordMesg().apply {
                        timestamp = DateTime(Date((startEpochUtc + s) * 1000L))
                        heartRate = hr.toShort()
                        enhancedSpeed = spd
                        cadence = 86.toShort()
                        distance = distAcc
                        if (includeDynamics) {
                            stanceTime = 235f
                            verticalOscillation = 84f
                        }
                        if (includeElevAndTemp) {
                            enhancedAltitude = 45f
                            temperature = tempC.toByte()
                        }
                    },
                )
            }
            encoder.write(
                SessionMesg().apply {
                    timestamp = endDateTime
                    startTime = startDateTime
                    sport = Sport.RUNNING
                    subSport = SubSport.GENERIC
                    totalTimerTime = durationS.toFloat()
                    totalElapsedTime = durationS.toFloat()
                    totalDistance = distAcc
                    avgHeartRate = (hrSum / durationS.coerceAtLeast(1)).toInt().toShort()
                    maxHeartRate = hrMax.toShort()
                    enhancedAvgSpeed = distAcc / durationS.coerceAtLeast(1)
                    avgRunningCadence = 86.toShort()
                    if (includeDynamics) {
                        avgStanceTime = 235f
                        avgVerticalOscillation = 84f
                    }
                    if (includeElevAndTemp) {
                        totalAscent = 0
                        totalDescent = 0
                        avgTemperature = tempC.toByte()
                    }
                },
            )
            encoder.write(
                ActivityMesg().apply {
                    timestamp = endDateTime
                    totalTimerTime = durationS.toFloat()
                    type = FitActivityType.MANUAL
                    localTimestamp = endDateTime.timestamp + utcOffsetMinutes * 60L
                },
            )
            encoder.close()
            return tempFile.readBytes()
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun awaitTodayLoaded(
        vm: TodayViewModel,
        predicate: (TodayUiState) -> Boolean = { true },
    ): TodayUiState {
        val job = CoroutineScope(Dispatchers.Default).launch { vm.uiState.collect {} }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val latest = vm.uiState.value
                if (!latest.isLoading && predicate(latest)) return latest
                delay(25L)
            }
            return vm.uiState.value
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitInsightsLoaded(
        vm: InsightsViewModel,
        predicate: (InsightsUiState) -> Boolean = { true },
    ): InsightsUiState {
        val job = CoroutineScope(Dispatchers.Default).launch { vm.uiState.collect {} }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val latest = vm.uiState.value
                if (!latest.isLoading && predicate(latest)) return latest
                delay(25L)
            }
            return vm.uiState.value
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitPlanLoaded(vm: PlanViewModel): PlanUiState {
        val job = CoroutineScope(Dispatchers.Default).launch { vm.uiState.collect {} }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val latest = vm.uiState.value
                if (!latest.isLoading && latest.timelinePlan != null) return latest
                delay(25L)
            }
            return vm.uiState.value
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitRecordsLoaded(vm: RecordsAndTestsViewModel): RecordsAndTestsUiState {
        val job = CoroutineScope(Dispatchers.Default).launch { vm.uiState.collect {} }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val latest = vm.uiState.value
                if (!latest.isLoading && latest.fitnessTests.size == 9) return latest
                delay(25L)
            }
            return vm.uiState.value
        } finally {
            job.cancel()
        }
    }

    private tailrec fun Context.findHostActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostActivity()
        else -> null
    }
}
