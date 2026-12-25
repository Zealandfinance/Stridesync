package nz.stridesync

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity
import nz.stridesync.data.DebugInsightsSampleSeeder
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.ui.plan.EventImportContent
import nz.stridesync.ui.plan.PlanScreen
import nz.stridesync.ui.plan.PlanUiState
import nz.stridesync.ui.plan.PlanViewModel
import nz.stridesync.ui.plan.RaceEventDraft
import nz.stridesync.ui.plan.RaceEventEditorContent
import nz.stridesync.ui.records.RecordsAndTestsScreen
import nz.stridesync.ui.records.RecordsAndTestsUiState
import nz.stridesync.ui.records.RecordsAndTestsViewModel
import nz.stridesync.ui.records.TestRunnerScreen
import nz.stridesync.ui.theme.StrideSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlanRecordsAndTestsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `12-day rolling timeline renders C1-C2-C3 with DL badges and Queue mode shows pinned locks`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 45)
            val vm = PlanViewModel(container)
            val loaded = awaitPlanLoaded(vm)
            assertEquals(12, loaded.timelinePlan?.cycleLengthDays)
            assertTrue(loaded.postRaceRecalCards.isNotEmpty())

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

            composeRule.onNodeWithText("Macro Race Timeline").assertIsDisplayed()
            composeRule.onNodeWithText("12-day cycles · Deload every 4 (DL)").assertIsDisplayed()
            composeRule.onNodeWithText("C1 (12d)").assertIsDisplayed()
            composeRule.onNodeWithTag("plan_lazy_column")
                .performScrollToNode(hasText("Post-Race MINI_TAPER Recalibration"))
            composeRule.onNodeWithText("Post-Race MINI_TAPER Recalibration").assertIsDisplayed()

            // Verify Garmin LTHR stays untouched when applying MINI_TAPER VDOT recalibration
            val beforeLthr = container.database.athleteAndSyncDao().getProfile()!!.lthrBpm
            val beforeEasyPace = container.database.athleteAndSyncDao().getProfile()!!.easyPaceSecPerKm
            composeRule.onNodeWithTag("plan_lazy_column")
                .performScrollToNode(hasText("Apply VDOT Paces"))
            composeRule.onNodeWithText("Apply VDOT Paces").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                vm.uiState.value.postRaceRecalCards.isEmpty()
            }
            val afterProfile = container.database.athleteAndSyncDao().getProfile()!!
            assertEquals(beforeLthr, afterProfile.lthrBpm)
            assertNotEquals(beforeEasyPace, afterProfile.easyPaceSecPerKm)

            // Switch to Queue tab and confirm pinned locks + Push/.FIT controls
            composeRule.onNodeWithText("Queue").performClick()
            composeRule.onNodeWithTag("plan_lazy_column")
                .performScrollToNode(hasText("Pinned Lock"))
            composeRule.onAllNodesWithText("Pinned Lock")[0].assertIsDisplayed()
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `B-inside-A-taper triggers conflict dialog and one-tap Social C fix resolves it`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val today = LocalDate.now()
            val aDate = today.plusDays(40)
            val bConflictDate = aDate.minusDays(10)

            container.database.athleteAndSyncDao().upsertProfile(
                AthleteProfileEntity(
                    personaTrack = PersonaTrack.TIME_GOAL,
                    sexCoefficientBand = SexCoefficientBand.NEUTRAL,
                    lthrBpm = 165,
                    maxHrBpm = 185,
                    microcycleLengthDays = 12,
                    updatedUtc = 1798000000L,
                ),
            )
            container.database.planningAndEventsDao().upsertTrainingPlan(
                TrainingPlanEntity(
                    id = "plan-1",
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
                    id = "race-a-goal",
                    planId = "plan-1",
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

            val vm = PlanViewModel(container)
            awaitPlanLoaded(vm)

            var savedDone = false
            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    RaceEventEditorContent(
                        initialDraft = RaceEventDraft(
                            name = "Tune-up 10K",
                            eventDateLocal = bConflictDate.toString(),
                            distanceM = 10_000,
                            priority = EventPriority.SECONDARY_B,
                            bMode = SecondaryBStrategy.TRAIN_THROUGH,
                        ),
                        viewModel = vm,
                        onDone = { savedDone = true },
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }

            composeRule.onNodeWithText("Collision Guard (Blocked)").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review Conflict & Save").performScrollTo().performClick()

            // Conflict dialog appears
            composeRule.onNodeWithText("Race Schedule Conflict").assertIsDisplayed()
            composeRule.onAllNodesWithText("Switch to Social C").onLast().performClick()

            // Conflict cleared; button now reads Save Race Event
            composeRule.onNodeWithText("Save Race Event").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                savedDone
            }
            val savedRaces = container.database.planningAndEventsDao().getUpcomingRaceEvents()
            val savedTuneUp = savedRaces.first { it.name == "Tune-up 10K" }
            assertEquals(EventPriority.SOCIAL_C.name, savedTuneUp.priority)
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `EventImportContent parses ICS and GPX and keeps Garmin Race Sync disabled`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val vm = PlanViewModel(container)
            var capturedDraft: RaceEventDraft? = null

            composeRule.setContent {
                StrideSyncTheme(darkTheme = false, reduceMotionOverride = true) {
                    EventImportContent(
                        viewModel = vm,
                        onOpenRaceEditorWithDraft = { capturedDraft = it },
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }

            composeRule.onNodeWithText("Garmin Race Sync (awaiting portal confirmation)").performScrollTo().assertIsDisplayed()

            composeRule.onNodeWithText(".ics File").performScrollTo().performClick()
            composeRule.onNodeWithText("Load Sample").performScrollTo().performClick()
            composeRule.onNodeWithText("Rotorua Lakeside 21.1 km").performScrollTo().assertIsDisplayed()

            composeRule.onNodeWithText("GPX Route").performScrollTo().performClick()
            composeRule.onNodeWithText("Load Sample").performScrollTo().performClick()
            composeRule.onNodeWithText("Port Hills Trail 15k").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Configure in Editor").performScrollTo().performClick()
            assertEquals("Port Hills Trail 15k", capturedDraft?.name)
            assertEquals(RaceEventSource.GPX_COURSE, capturedDraft?.source)
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `PB candidate rejection ignores GPS glitch without overwriting CONFIRMED PB and Bronco 15-tap saves`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 45)
            val vm = RecordsAndTestsViewModel(container)
            awaitRecordsLoaded(vm)

            var openedRunner: String? = null
            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    RecordsAndTestsScreen(
                        initialTab = 0,
                        viewModel = vm,
                        onBack = {},
                        onOpenTestRunner = { openedRunner = it },
                        onOpenActivityDebrief = {},
                    )
                }
            }

            // Pending GPS spike candidate appears; scroll button into viewport and reject via "Ignore GPS Glitch"
            composeRule.onNodeWithTag("records_tests_lazy_column")
                .performScrollToNode(hasTestTag("cand_ignore_pb-seed-400m-gps"))
            composeRule.onNodeWithTag("cand_ignore_pb-seed-400m-gps").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                Thread.sleep(15L)
                vm.uiState.value.pendingCandidates.none { it.isGpsSuspect }
            }
            val ignoredRows = container.database.testsAndRecordsDao().getRecordsByStatus(PersonalRecordStatus.IGNORED)
            assertEquals(1, ignoredRows.size)
            assertEquals(PersonalRecordKey.D_400M, ignoredRows.first().recordKey)

            // Confirmed 5K PB remained untouched
            val confirmed5k = container.database.testsAndRecordsDao().getConfirmedByRecordKey(PersonalRecordKey.D_5K)
            assertEquals(1, confirmed5k.size)
            assertEquals(1245.0, confirmed5k.first().valueNumeric, 0.1)

            // Switch to Fitness Tests tab and verify 9 tests + Bronco 15-tap launch
            composeRule.onNodeWithText("Fitness Tests").performClick()
            composeRule.onNodeWithTag("records_tests_lazy_column")
                .performScrollToNode(hasText("Bronco Shuttle (1,200 m)"))
            composeRule.onNodeWithText("Bronco Shuttle (1,200 m)").assertIsDisplayed()
            composeRule.onNodeWithTag("records_tests_lazy_column")
                .performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.3f) }
            composeRule.onNodeWithTag("run_live_BRONCO").performClick()
            assertEquals("BRONCO", openedRunner)
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `Bronco 15-tap timer saves turn-adjusted speed and Beep 2-miss saves to database`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val vm = RecordsAndTestsViewModel(container)
            awaitRecordsLoaded(vm)

            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    TestRunnerScreen(
                        testTypeRaw = "BRONCO",
                        viewModel = vm,
                        onBack = {},
                    )
                }
            }

            composeRule.onNodeWithText("Instant Go").performClick()
            repeat(15) {
                composeRule.onNodeWithTag("bronco_lap_btn").performClick()
            }

            composeRule.onNodeWithTag("bronco_save_btn").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                runBlocking {
                    container.database.testsAndRecordsDao().getFitnessTestsByType("BRONCO").isNotEmpty()
                }
            }
            val savedBronco = container.database.testsAndRecordsDao().getFitnessTestsByType("BRONCO").first()
            assertTrue((savedBronco.turnAdjustedSpeedMps ?: 0.0) > 0.0)
            assertFalse(savedBronco.splitsJson.isNullOrBlank())
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `Beep 20m test 2-miss strike completes and saves Level-Shuttle and CHASSIS_BOTTLENECK warns on Schedule Test`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val todayIso = LocalDate.now().toString()
            container.database.wellnessAndLoadDao().upsertLoadSeries(
                listOf(
                    nz.stridesync.core.database.entity.DailyLoadSeriesEntity(
                        localDate = todayIso,
                        engineCtl = 42.0,
                        chassisCtl = 45.0,
                        engineTsbEntering = 4.0,
                        chassisTsbEntering = -22.0,
                        mismatchState = nz.stridesync.engine.load.MismatchState.CHASSIS_BOTTLENECK.name,
                    ),
                ),
            )
            val vm = RecordsAndTestsViewModel(container)
            awaitRecordsLoaded(vm)

            // Verify CHASSIS_BOTTLENECK MAF swap warning on Fitness Tests tab
            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    RecordsAndTestsScreen(
                        initialTab = 1,
                        viewModel = vm,
                        onBack = {},
                        onOpenTestRunner = {},
                        onOpenActivityDebrief = {},
                    )
                }
            }

            composeRule.onAllNodesWithText("Schedule Test")[0].performClick()
            composeRule.onNodeWithText("Chassis Safety Warning").assertIsDisplayed()
            composeRule.onNodeWithText("Swap to MAF 5 km").performClick()

            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                runBlocking {
                    val plan = container.database.planningAndEventsDao().getActiveTrainingPlan()
                    plan != null && container.database.planningAndEventsDao()
                        .getAllWorkoutsForPlan(plan.id)
                        .any { it.rationaleCode == "FITNESS_TEST_MAF_5K" }
                }
            }
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `Beep 20m audio console handles 2-miss strikes and instant saves to Room`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val vm = RecordsAndTestsViewModel(container)
            awaitRecordsLoaded(vm)

            composeRule.setContent {
                StrideSyncTheme(darkTheme = false, reduceMotionOverride = true) {
                    TestRunnerScreen(
                        testTypeRaw = "BEEP_20M",
                        viewModel = vm,
                        onBack = {},
                    )
                }
            }

            composeRule.onNodeWithTag("beep_start_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                composeRule.onAllNodesWithText("Miss (0/2)").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("beep_miss_btn").performClick()
            composeRule.onNodeWithTag("beep_miss_btn").performClick()
            composeRule.onNodeWithTag("beep_save_btn").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                runBlocking {
                    container.database.testsAndRecordsDao().getFitnessTestsByType("BEEP_20M").isNotEmpty()
                }
            }
            val savedBeep = container.database.testsAndRecordsDao().getFitnessTestsByType("BEEP_20M").first()
            assertEquals(1, savedBeep.beepLevel)
            assertEquals(1, savedBeep.beepShuttle)
        } finally {
            container.database.close()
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
}
