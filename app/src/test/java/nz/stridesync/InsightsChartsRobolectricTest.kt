package nz.stridesync

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.data.DebugInsightsSampleSeeder
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.ui.insights.ChartFullscreenScreen
import nz.stridesync.ui.insights.EfChartTab
import nz.stridesync.ui.insights.InsightsChartType
import nz.stridesync.ui.insights.InsightsScreen
import nz.stridesync.ui.insights.InsightsUiState
import nz.stridesync.ui.insights.InsightsViewModel
import nz.stridesync.ui.theme.StrideSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InsightsChartsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `DebugInsightsSampleSeeder produces LOW and HIGH confidence, mismatches, burst override, heat runs, dynamics, and downhill Q4`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            // 1. 9-day LOW baseline check (ACWR suppressed)
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 9)
            val vmLow = InsightsViewModel(container)
            val lowState = awaitLoadedState(vmLow)
            assertEquals(BaselineConfidence.LOW, lowState.baselineConfidence)
            assertTrue(lowState.loadFocus.isLowWindow)
            assertTrue(lowState.dualLoad.points.all { it.acwrEngine == null })

            // 2. 45-day HIGH baseline check
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 45)
            val vmHigh = InsightsViewModel(container)
            val highState = awaitLoadedState(vmHigh) { it.loadFocus.burstOverrideMinutes > 0 }

            assertEquals(BaselineConfidence.HIGH, highState.baselineConfidence)
            assertTrue(
                "Expected CHASSIS_BOTTLENECK in points: " + highState.dualLoad.points.joinToString { "${it.localDate}:${it.mismatchState}(E=${it.engineTsb.toInt()},C=${it.chassisTsb.toInt()})" },
                highState.dualLoad.points.any { it.mismatchState == MismatchState.CHASSIS_BOTTLENECK.name },
            )
            assertTrue(
                "Expected ENGINE_BOTTLENECK in points: " + highState.dualLoad.points.joinToString { "${it.localDate}:${it.mismatchState}(E=${it.engineTsb.toInt()},C=${it.chassisTsb.toInt()})" },
                highState.dualLoad.points.any { it.mismatchState == MismatchState.ENGINE_BOTTLENECK.name },
            )
            assertTrue(highState.dualLoad.points.any { it.engineCtl < 15.0 && it.acwrEngine == null })
            assertTrue(highState.dualLoad.points.any { it.engineCtl >= 15.0 && it.acwrEngine != null })
            assertTrue(highState.dualLoad.racePins.isNotEmpty())

            // Burst override minutes decoded from columnar stream
            assertTrue("Expected burst override > 0 min", highState.loadFocus.burstOverrideMinutes > 0)

            // EF & Decoupling: heat confounder + missing temp
            assertTrue(highState.efDecoupling.points.any { it.heatConfounder })
            assertTrue(highState.efDecoupling.hasAnyTempMissing)

            // Biomechanical Q1-Q4: FULL_DYNAMICS + FORM COLLAPSE + BASIC_WRIST + DOWNHILL_Q4
            val bioRows = highState.biomech.rows
            assertTrue(bioRows.any { it.confidence == BiomechanicalConfidence.FULL_DYNAMICS })
            assertTrue(bioRows.any { it.confidence == BiomechanicalConfidence.BASIC_WRIST })
            assertTrue(bioRows.any { it.formCollapseFlag })
            assertTrue(bioRows.any { it.maskReason == BiomechanicalMaskReason.DOWNHILL_Q4 })
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `InsightsScreen renders all 4 charts, toggles modes, opens contributors sheet, and navigates to Baseline Tests & PBs`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 45)
            val viewModel = InsightsViewModel(container)
            awaitLoadedState(viewModel)

            var openedRecords = false
            var expandedChart: InsightsChartType? = null

            composeRule.setContent {
                StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                    InsightsScreen(
                        viewModel = viewModel,
                        onExpandChart = { expandedChart = it },
                        onOpenGlossary = {},
                        onOpenDynamicsLegend = {},
                        onOpenActivityDebrief = {},
                        onOpenRecordsAndTests = { openedRecords = true },
                        onOpenWorkoutDetail = {},
                    )
                }
            }

            composeRule.onNodeWithText("Dual Engine vs. Chassis").assertIsDisplayed()

            composeRule.onNodeWithTag("insights_lazy_column").performScrollToNode(hasText("Low Aerobic"))
            composeRule.onNodeWithText("Time %").performClick()
            composeRule.onNodeWithText("Low Aerobic").performClick()

            // Wait for Dispatchers.Default uiState emission and ModalBottomSheet composition
            composeRule.waitUntil(timeoutMillis = 5_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                composeRule.onAllNodesWithText("Suggest workout").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Suggest workout").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                composeRule.onAllNodesWithText("Add to Today's Plan").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Add to Today's Plan").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Close").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                viewModel.uiState.value.selectedLoadFocusBucketKey == null &&
                    composeRule.onAllNodesWithText("Close").fetchSemanticsNodes().isEmpty()
            }

            // Scroll to Chart 3 and toggle Decoupling %
            composeRule.onNodeWithTag("insights_lazy_column").performScrollToNode(hasText("Decoupling %"))
            composeRule.onNodeWithText("Aerobic Efficiency & Decoupling").assertIsDisplayed()
            composeRule.onNodeWithText("Decoupling %").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                viewModel.uiState.value.efDecoupling.activeTab == EfChartTab.DECOUPLING_PCT
            }
            assertEquals(EfChartTab.DECOUPLING_PCT, viewModel.uiState.value.efDecoupling.activeTab)

            // Scroll to Chart 4 and bottom Baseline Tests & PBs link card
            composeRule.onNodeWithTag("insights_lazy_column").performScrollToNode(hasText("Biomechanical Fatigue (Q1–Q4)"))
            composeRule.onNodeWithText("Biomechanical Fatigue (Q1–Q4)").assertIsDisplayed()

            composeRule.onNodeWithTag("insights_lazy_column").performScrollToNode(hasText("Baseline Tests & PBs"))
            composeRule.onNodeWithText("Baseline Tests & PBs").performClick()
            assertTrue(openedRecords)
            assertNull(expandedChart)
        } finally {
            container.database.close()
        }
    }

    @Test
    fun `ChartFullscreenScreen renders in Light theme without errors`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            DebugInsightsSampleSeeder.seedFullSampleDataset(container, days = 45)
            val viewModel = InsightsViewModel(container)
            awaitLoadedState(viewModel)

            composeRule.setContent {
                StrideSyncTheme(darkTheme = false, reduceMotionOverride = true) {
                    ChartFullscreenScreen(
                        chartTypeKey = InsightsChartType.DUAL_LOAD.routeKey,
                        viewModel = viewModel,
                        onBack = {},
                        onOpenGlossary = {},
                        onOpenDynamicsLegend = {},
                        onOpenActivityDebrief = {},
                        onOpenWorkoutDetail = {},
                    )
                }
            }

            composeRule.onNodeWithText("Dual Engine vs. Chassis").assertIsDisplayed()
            composeRule.onNodeWithText("Cardiorespiratory fitness (42d) vs musculoskeletal load (28d)").assertIsDisplayed()
        } finally {
            container.database.close()
        }
    }

    private suspend fun awaitLoadedState(
        vm: InsightsViewModel,
        extraPredicate: (InsightsUiState) -> Boolean = { true },
    ): InsightsUiState {
        val job = CoroutineScope(Dispatchers.Default).launch {
            vm.uiState.collect {}
        }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val latest = vm.uiState.value
                if (!latest.isLoading && latest.trackedDays > 0 && extraPredicate(latest)) {
                    return latest
                }
                delay(25L)
            }
            return vm.uiState.value
        } finally {
            job.cancel()
        }
    }
}
