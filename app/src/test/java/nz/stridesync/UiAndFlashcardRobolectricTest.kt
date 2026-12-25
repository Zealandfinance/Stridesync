package nz.stridesync

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.ui.components.FlashcardCarousel
import nz.stridesync.ui.components.parseEvidenceSummary
import nz.stridesync.ui.onboarding.OnboardingViewModel
import nz.stridesync.ui.theme.DarkStrideSyncColors
import nz.stridesync.ui.theme.LightStrideSyncColors
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.today.TodayViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiAndFlashcardRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `StrideSyncTheme uses exact Dark #0E1116 and Daylight Light #F7F9FC tokens`() {
        assertEquals(Color(0xFF0E1116), DarkStrideSyncColors.background)
        assertEquals(Color(0xFF161B22), DarkStrideSyncColors.surface)
        assertEquals(Color(0xFFF7F9FC), LightStrideSyncColors.background)
        assertEquals(Color(0xFFFFFFFF), LightStrideSyncColors.surface)
    }

    @Test
    fun `FlashcardCarousel flips to evidence table and toggles deterministic text for AI Summary card`() {
        val todayIso = LocalDate.now().toString()
        val aiCard = InsightFlashcardEntity(
            id = "ai-mismatch-1",
            createdLocalDate = todayIso,
            personaTrack = PersonaTrack.TIME_GOAL.name,
            category = InsightCategory.MISMATCH,
            severity = InsightSeverity.CAUTION,
            metricSnapshotJson = """{"engine_tsb_entering":4.0,"chassis_tsb_entering":-22.0,"heat_c":24.5,"confidence":"HIGH"}""",
            templateHeadline = "Chassis strain detected",
            templateBody = "Engine Form +4.0, Chassis Form -22.0. Swap impact for easy cross-training.",
            narratorOverrideBody = "Your aerobic engine (+4.0) is ready, while legs (-22.0) need low-impact recovery.",
            narratorModelTag = "test-model",
        )

        composeRule.setContent {
            StrideSyncTheme(darkTheme = true, reduceMotionOverride = true) {
                FlashcardCarousel(
                    cards = listOf(aiCard),
                    onPrimaryAction = {},
                    onDismiss = {},
                )
            }
        }

        // Front shows AI Summary badge and AI copy initially
        composeRule.onNodeWithText("AI Summary").assertIsDisplayed()
        composeRule.onNodeWithText("Chassis strain detected").assertIsDisplayed()
        composeRule.onNodeWithText(aiCard.narratorOverrideBody!!).assertIsDisplayed()

        // Tap "Why?" to flip to back evidence sheet
        composeRule.onNodeWithText("Why?").performClick()

        // Back shows Evidence header, heat chip, confidence chip, and Show deterministic text toggle
        composeRule.onNodeWithText("MISMATCH EVIDENCE").assertIsDisplayed()
        composeRule.onNodeWithText("HIGH").assertIsDisplayed()
        composeRule.onNodeWithText("Heat 24.5°C").assertIsDisplayed()
        composeRule.onNodeWithText("Show deterministic text").assertIsDisplayed()

        // Toggle back to deterministic text and flip to front
        composeRule.onNodeWithText("Show deterministic text").performClick()
        composeRule.onNodeWithText("Front").performClick()

        composeRule.onNodeWithText("Deterministic").assertIsDisplayed()
        composeRule.onNodeWithText(aiCard.templateBody).assertIsDisplayed()
    }

    @Test
    fun `parseEvidenceSummary parses numeric metrics and heat confounder cleanly`() {
        val summary = parseEvidenceSummary("""{"engine_tsb_entering":-4.2,"decoupling_pct":6.8,"heat_c":25.0,"confidence":"MED"}""")
        assertEquals("MED", summary.confidenceChip)
        assertEquals("Heat 25.0°C", summary.heatChip)
        assertTrue(summary.rows.any { it.metric == "Engine Form" && it.today == "-4.2" })
        assertTrue(summary.rows.any { it.metric == "Decoupling %" && it.today == "6.8%" })
    }

    @Test
    fun `Onboarding builds profile with CoachNarrator OFF by default and TodayViewModel resolves Track A and Track B`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.deleteDatabase("stridesync.db")
        val container = AppContainer(context)

        try {
            val onboardingVm = OnboardingViewModel(container)
            onboardingVm.setPrivacyAccepted(true)
            onboardingVm.setPersonaTrack(PersonaTrack.ENGINE_BUILDER)
            onboardingVm.updateHrFields(lthr = "164", maxHr = "184", restingHr = "52", ageYears = "35")
            onboardingVm.setAddGoalRace(true)

            var finished = false
            onboardingVm.buildPlanAndFinish { finished = true }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                finished || onboardingVm.uiState.value.buildError != null
            }
            assertEquals(null, onboardingVm.uiState.value.buildError)
            assertTrue(finished)

            val savedProfile = container.database.athleteAndSyncDao().getProfile()!!
            assertFalse(savedProfile.coachNarratorEnabled)
            assertEquals(PersonaTrack.ENGINE_BUILDER, savedProfile.personaTrack)
            assertEquals(164, savedProfile.lthrBpm)

            val todayVm = TodayViewModel(container)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            // Verify plan and workouts were persisted
            val plan = container.database.planningAndEventsDao().getActiveTrainingPlan()!!
            val workouts = container.database.planningAndEventsDao().getPlannedWorkoutsFrom(
                plan.id,
                LocalDate.now().toString(),
            )
            assertTrue(workouts.isNotEmpty())
            assertTrue(container.database.planningAndEventsDao().getUpcomingRaceEvents().isNotEmpty())
            assertEquals(PersonaTrack.ENGINE_BUILDER, todayVm.uiState.value.personaTrack)
        } finally {
            container.database.close()
        }
    }
}
