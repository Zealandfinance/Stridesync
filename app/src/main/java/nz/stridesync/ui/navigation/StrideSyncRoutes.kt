package nz.stridesync.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe @Serializable routes matching docs/03_ux_and_charts.md §3.1.
 */
@Serializable
data object OnboardingGraph

@Serializable
data object OnboardingWelcomeRoute

@Serializable
data object OnboardingPersonaRoute

@Serializable
data object OnboardingImportRoute

@Serializable
data object OnboardingHrRoute

@Serializable
data object OnboardingMicrocycleRoute

@Serializable
data object OnboardingGoalRoute

// 4 Top-Level Bottom Tabs
@Serializable
data object TodayRoute

@Serializable
data object InsightsRoute

@Serializable
data object PlanRoute

@Serializable
data object ProfileRoute

// Today Children & Sheets
@Serializable
data class WorkoutDetailRoute(val id: String)

@Serializable
data class PivotDecisionRoute(val workoutId: String)

@Serializable
data class FlashcardDeckRoute(val cardId: String? = null)

@Serializable
data class ActivityDebriefRoute(val activityId: String)

// Insights Children & Sheets
@Serializable
data class ChartFullscreenRoute(val chartType: String)

@Serializable
data class MetricGlossaryRoute(val topic: String)

@Serializable
data object DynamicsLegendRoute

// Plan Children & Sheets
@Serializable
data class RaceEventDetailRoute(val id: String)

@Serializable
data class RaceEventEditorRoute(val eventId: String? = null)

@Serializable
data object EventImportRoute

@Serializable
data object MethodRouterRoute

// Profile Children & Sheets
@Serializable
data class RecordsAndTestsRoute(val initialTab: Int = 0)

@Serializable
data class TestRunnerRoute(val testType: String)

@Serializable
data class RecordHistoryRoute(val recordKey: String)

@Serializable
data object HrZonesRoute

@Serializable
data object SportMultipliersRoute

@Serializable
data object SyncAndBackupRoute

@Serializable
data object GarminConnectRoute

@Serializable
data object FitImportRoute

@Serializable
data object PrivacyAndAiRoute
