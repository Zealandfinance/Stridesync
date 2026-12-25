package nz.stridesync.ui

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import nz.stridesync.AppContainer
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.ui.components.StrideSyncTopBar
import nz.stridesync.ui.navigation.ActivityDebriefRoute
import nz.stridesync.ui.navigation.ChartFullscreenRoute
import nz.stridesync.ui.navigation.DynamicsLegendRoute
import nz.stridesync.ui.navigation.EventImportRoute
import nz.stridesync.ui.navigation.FitImportRoute
import nz.stridesync.ui.navigation.FlashcardDeckRoute
import nz.stridesync.ui.navigation.GarminConnectRoute
import nz.stridesync.ui.navigation.HrZonesRoute
import nz.stridesync.ui.navigation.InsightsRoute
import nz.stridesync.ui.navigation.MethodRouterRoute
import nz.stridesync.ui.navigation.MetricGlossaryRoute
import nz.stridesync.ui.navigation.OnboardingGraph
import nz.stridesync.ui.navigation.PivotDecisionRoute
import nz.stridesync.ui.navigation.PlanRoute
import nz.stridesync.ui.navigation.PrivacyAndAiRoute
import nz.stridesync.ui.navigation.ProfileRoute
import nz.stridesync.ui.navigation.RaceEventDetailRoute
import nz.stridesync.ui.navigation.RaceEventEditorRoute
import nz.stridesync.ui.navigation.RecordHistoryRoute
import nz.stridesync.ui.navigation.RecordsAndTestsRoute
import nz.stridesync.ui.navigation.SportMultipliersRoute
import nz.stridesync.ui.navigation.SyncAndBackupRoute
import nz.stridesync.ui.navigation.TestRunnerRoute
import nz.stridesync.ui.navigation.TodayRoute
import nz.stridesync.ui.navigation.WorkoutDetailRoute
import nz.stridesync.ui.insights.ChartFullscreenScreen
import nz.stridesync.ui.insights.DynamicsLegendScreen
import nz.stridesync.ui.insights.InsightsChartType
import nz.stridesync.ui.insights.InsightsScreen
import nz.stridesync.ui.insights.InsightsViewModel
import nz.stridesync.ui.insights.MetricGlossaryScreen
import nz.stridesync.ui.onboarding.onboardingGraph
import nz.stridesync.ui.placeholders.RaceEventDetailScreen
import nz.stridesync.ui.plan.EventImportRouteScreen
import nz.stridesync.ui.plan.MethodRouterScreen
import nz.stridesync.ui.plan.PlanScreen
import nz.stridesync.ui.plan.PlanViewModel
import nz.stridesync.ui.plan.RaceEventEditorRouteScreen
import nz.stridesync.ui.preferences.AppThemeMode
import nz.stridesync.ui.profile.FitImportScreen
import nz.stridesync.ui.profile.GarminConnectScreen
import nz.stridesync.ui.profile.HrZonesScreen
import nz.stridesync.ui.profile.PrivacyAndAiScreen
import nz.stridesync.ui.profile.ProfileScreen
import nz.stridesync.ui.profile.ProfileViewModel
import nz.stridesync.ui.profile.SportMultipliersScreen
import nz.stridesync.ui.profile.SyncAndBackupScreen
import nz.stridesync.ui.records.RecordHistoryRouteScreen
import nz.stridesync.ui.records.RecordsAndTestsScreen
import nz.stridesync.ui.records.RecordsAndTestsViewModel
import nz.stridesync.ui.records.TestRunnerScreen
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.today.ActivityDebriefScreen
import nz.stridesync.ui.today.FlashcardDeckModalScreen
import nz.stridesync.ui.today.PivotDecisionScreen
import nz.stridesync.ui.today.TodayScreen
import nz.stridesync.ui.today.TodayViewModel
import nz.stridesync.ui.today.WorkoutDetailScreen

private data class TopTabItem(
    val route: Any,
    val label: String,
    val icon: ImageVector,
)

@Composable
fun StrideSyncApp(
    container: AppContainer,
    pendingDeepLinkIntent: Intent?,
    onDeepLinkConsumed: () -> Unit,
) {
    val chromeViewModel: AppChromeViewModel = viewModel(
        factory = AppChromeViewModel.factory(container),
    )
    val chromeState by chromeViewModel.uiState.collectAsStateWithLifecycle()

    val darkTheme = chromeState.themeMode == AppThemeMode.DARK

    StrideSyncTheme(darkTheme = darkTheme) {
        if (chromeState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StrideSyncTheme.colors.background),
            )
            return@StrideSyncTheme
        }

        val navController = rememberNavController()
        val snackbarHostState = remember { SnackbarHostState() }
        val todayViewModel: TodayViewModel = viewModel(factory = TodayViewModel.factory(container))
        val insightsViewModel: InsightsViewModel = viewModel(factory = InsightsViewModel.factory(container))
        val planViewModel: PlanViewModel = viewModel(factory = PlanViewModel.factory(container))
        val recordsViewModel: RecordsAndTestsViewModel = viewModel(factory = RecordsAndTestsViewModel.factory(container))
        val profileViewModel: ProfileViewModel = viewModel(factory = ProfileViewModel.factory(container))

        LaunchedEffect(pendingDeepLinkIntent, chromeState.profile) {
            val intent = pendingDeepLinkIntent ?: return@LaunchedEffect
            val data = intent.data
            if (data != null && data.scheme == "stridesync") {
                val isOAuthCallback = (data.host == "oauth" && data.path == "/success") ||
                    (data.host == "auth" && data.path == "/done")
                if (isOAuthCallback) {
                    chromeViewModel.refreshConnectionState()
                    profileViewModel.refreshCredentials()
                    snackbarHostState.showSnackbar("Garmin Connect linked — syncing activities...")
                    onDeepLinkConsumed()
                } else {
                    if (chromeState.profile != null) {
                        navController.handleDeepLink(intent)
                    }
                    onDeepLinkConsumed()
                }
            }
        }

        val topTabs = remember {
            listOf(
                TopTabItem(TodayRoute, "Today", Icons.Rounded.Today),
                TopTabItem(InsightsRoute, "Insights", Icons.Rounded.Insights),
                TopTabItem(PlanRoute, "Plan", Icons.Rounded.CalendarMonth),
                TopTabItem(ProfileRoute, "Profile", Icons.Rounded.Person),
            )
        }

        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        val isTopLevelTab = currentDestination?.let { dest ->
            dest.hasRoute<TodayRoute>() ||
                dest.hasRoute<InsightsRoute>() ||
                dest.hasRoute<PlanRoute>() ||
                dest.hasRoute<ProfileRoute>()
        } == true

        val startDestination: Any = if (chromeState.profile == null) OnboardingGraph else TodayRoute

        Scaffold(
            containerColor = StrideSyncTheme.colors.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (isTopLevelTab) {
                    StrideSyncTopBar(
                        cycleLabel = chromeState.cycleLabel,
                        syncStatus = chromeState.syncStatus,
                        syncStatusLabel = chromeState.syncStatusLabel,
                        personaTrack = chromeState.profile?.personaTrack ?: PersonaTrack.ENGINE_BUILDER,
                        onSyncClick = {
                            navController.navigate(SyncAndBackupRoute) { launchSingleTop = true }
                        },
                        onTogglePersona = chromeViewModel::togglePersonaTrack,
                    )
                }
            },
            bottomBar = {
                if (isTopLevelTab) {
                    StrideSyncBottomBar(
                        tabs = topTabs,
                        navController = navController,
                        currentDestination = currentDestination,
                    )
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                onboardingGraph(
                    navController = navController,
                    container = container,
                )

                composable<TodayRoute> {
                    TodayScreen(
                        viewModel = todayViewModel,
                        snackbarHostState = snackbarHostState,
                        onOpenPlan = {
                            navigateToTopTab(navController, PlanRoute)
                        },
                        onOpenInsights = {
                            navigateToTopTab(navController, InsightsRoute)
                        },
                        onOpenWorkoutDetail = { id ->
                            navController.navigate(WorkoutDetailRoute(id))
                        },
                        onOpenPivotSheet = { id ->
                            navController.navigate(PivotDecisionRoute(id))
                        },
                        onOpenActivityDebrief = { id ->
                            navController.navigate(ActivityDebriefRoute(id))
                        },
                        onOpenFlashcardModal = { cardId ->
                            navController.navigate(FlashcardDeckRoute(cardId))
                        },
                    )
                }

                composable<InsightsRoute> {
                    InsightsScreen(
                        viewModel = insightsViewModel,
                        onExpandChart = { chartType: InsightsChartType ->
                            navController.navigate(ChartFullscreenRoute(chartType.routeKey))
                        },
                        onOpenGlossary = { topic ->
                            navController.navigate(MetricGlossaryRoute(topic))
                        },
                        onOpenDynamicsLegend = {
                            navController.navigate(DynamicsLegendRoute)
                        },
                        onOpenActivityDebrief = { id ->
                            navController.navigate(ActivityDebriefRoute(id))
                        },
                        onOpenRecordsAndTests = {
                            navController.navigate(RecordsAndTestsRoute(0))
                        },
                        onOpenWorkoutDetail = { id ->
                            navController.navigate(WorkoutDetailRoute(id))
                        },
                    )
                }

                composable<PlanRoute> {
                    PlanScreen(
                        viewModel = planViewModel,
                        snackbarHostState = snackbarHostState,
                        onOpenWorkoutDetail = { id ->
                            navController.navigate(WorkoutDetailRoute(id))
                        },
                        onOpenRaceDetail = { id ->
                            navController.navigate(RaceEventDetailRoute(id))
                        },
                        onOpenMethodRouter = {
                            navController.navigate(MethodRouterRoute)
                        },
                    )
                }

                composable<ProfileRoute> {
                    ProfileScreen(
                        viewModel = profileViewModel,
                        onOpenRecordsAndTests = { navController.navigate(RecordsAndTestsRoute(0)) },
                        onOpenHrZones = { navController.navigate(HrZonesRoute) },
                        onOpenSportMultipliers = { navController.navigate(SportMultipliersRoute) },
                        onOpenSyncAndBackup = { navController.navigate(SyncAndBackupRoute) },
                        onOpenGarminConnect = { navController.navigate(GarminConnectRoute) },
                        onOpenFitImport = { navController.navigate(FitImportRoute) },
                        onOpenPrivacyAndAi = { navController.navigate(PrivacyAndAiRoute) },
                        onOpenMethodRouter = { navController.navigate(MethodRouterRoute) },
                    )
                }

                // Today Children & Deep Links
                composable<WorkoutDetailRoute>(
                    deepLinks = listOf(
                        navDeepLink<WorkoutDetailRoute>(basePath = "stridesync://workout"),
                    ),
                ) { backStackEntry ->
                    val route = backStackEntry.toRoute<WorkoutDetailRoute>()
                    WorkoutDetailScreen(
                        workoutId = route.id,
                        container = container,
                        todayViewModel = todayViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable<PivotDecisionRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PivotDecisionRoute>()
                    PivotDecisionScreen(
                        workoutId = route.workoutId,
                        todayViewModel = todayViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable<FlashcardDeckRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<FlashcardDeckRoute>()
                    FlashcardDeckModalScreen(
                        cardId = route.cardId,
                        todayViewModel = todayViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable<ActivityDebriefRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<ActivityDebriefRoute>()
                    ActivityDebriefScreen(
                        activityId = route.activityId,
                        container = container,
                        onBack = { navController.popBackStack() },
                    )
                }

                // Insights Children
                composable<ChartFullscreenRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<ChartFullscreenRoute>()
                    ChartFullscreenScreen(
                        chartTypeKey = route.chartType,
                        viewModel = insightsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenGlossary = { topic ->
                            navController.navigate(MetricGlossaryRoute(topic))
                        },
                        onOpenDynamicsLegend = {
                            navController.navigate(DynamicsLegendRoute)
                        },
                        onOpenActivityDebrief = { id ->
                            navController.navigate(ActivityDebriefRoute(id))
                        },
                        onOpenWorkoutDetail = { id ->
                            navController.navigate(WorkoutDetailRoute(id))
                        },
                    )
                }
                composable<MetricGlossaryRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<MetricGlossaryRoute>()
                    MetricGlossaryScreen(
                        topic = route.topic,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<DynamicsLegendRoute> {
                    DynamicsLegendScreen(
                        onBack = { navController.popBackStack() },
                    )
                }

                // Plan Child Routes & Deep Links
                composable<RaceEventDetailRoute>(
                    deepLinks = listOf(
                        navDeepLink<RaceEventDetailRoute>(basePath = "stridesync://event"),
                    ),
                ) { backStackEntry ->
                    val route = backStackEntry.toRoute<RaceEventDetailRoute>()
                    RaceEventDetailScreen(
                        eventId = route.id,
                        container = container,
                        onBack = { navController.popBackStack() },
                        onEditRace = { id ->
                            navController.navigate(RaceEventEditorRoute(id))
                        },
                    )
                }
                composable<RaceEventEditorRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RaceEventEditorRoute>()
                    RaceEventEditorRouteScreen(
                        eventId = route.eventId,
                        viewModel = planViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<EventImportRoute> {
                    EventImportRouteScreen(
                        viewModel = planViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenRaceEditorWithDraft = {},
                    )
                }
                composable<MethodRouterRoute> {
                    MethodRouterScreen(
                        viewModel = planViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }

                // Profile Sub-Routes
                composable<RecordsAndTestsRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RecordsAndTestsRoute>()
                    RecordsAndTestsScreen(
                        initialTab = route.initialTab,
                        viewModel = recordsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenTestRunner = { testType ->
                            navController.navigate(TestRunnerRoute(testType))
                        },
                        onOpenActivityDebrief = { activityId ->
                            navController.navigate(ActivityDebriefRoute(activityId))
                        },
                    )
                }
                composable<TestRunnerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<TestRunnerRoute>()
                    TestRunnerScreen(
                        testTypeRaw = route.testType,
                        viewModel = recordsViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<RecordHistoryRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RecordHistoryRoute>()
                    RecordHistoryRouteScreen(
                        recordKeyRaw = route.recordKey,
                        viewModel = recordsViewModel,
                        onOpenActivityDebrief = { activityId ->
                            navController.navigate(ActivityDebriefRoute(activityId))
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<HrZonesRoute> {
                    HrZonesScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<SportMultipliersRoute> {
                    SportMultipliersScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<SyncAndBackupRoute>(
                    deepLinks = listOf(
                        navDeepLink { uriPattern = "stridesync://sync" },
                    ),
                ) {
                    SyncAndBackupScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenGarminConnect = { navController.navigate(GarminConnectRoute) },
                        onOpenFitImport = { navController.navigate(FitImportRoute) },
                    )
                }
                composable<GarminConnectRoute> {
                    GarminConnectScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<FitImportRoute> {
                    FitImportScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<PrivacyAndAiRoute> {
                    PrivacyAndAiScreen(
                        viewModel = profileViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}

@Composable
private fun StrideSyncBottomBar(
    tabs: List<TopTabItem>,
    navController: NavHostController,
    currentDestination: androidx.navigation.NavDestination?,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        color = colors.surface,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        NavigationBar(
            containerColor = colors.surface,
            tonalElevation = 0.dp,
        ) {
            tabs.forEach { tab ->
                val selected = currentDestination?.hasRoute(tab.route::class) == true
                NavigationBarItem(
                    selected = selected,
                    onClick = { navigateToTopTab(navController, tab.route) },
                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                    label = { Text(tab.label) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.enginePrimary,
                        selectedTextColor = colors.enginePrimary,
                        unselectedIconColor = colors.textMuted,
                        unselectedTextColor = colors.textMuted,
                        indicatorColor = colors.subtleTint(colors.enginePrimary),
                    ),
                )
            }
        }
    }
}

private fun navigateToTopTab(navController: NavHostController, route: Any) {
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
