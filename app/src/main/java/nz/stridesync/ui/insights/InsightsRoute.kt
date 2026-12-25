package nz.stridesync.ui.insights

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.ScreenLockLandscape
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum

@Composable
fun InsightsScreen(
    viewModel: InsightsViewModel,
    onExpandChart: (InsightsChartType) -> Unit,
    onOpenGlossary: (String) -> Unit,
    onOpenDynamicsLegend: () -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
    onOpenRecordsAndTests: () -> Unit,
    onOpenWorkoutDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("insights_lazy_column")
            .background(colors.background),
        contentPadding = PaddingValues(
            horizontal = StrideSyncDimens.screenHorizontalPadding,
            vertical = StrideSyncDimens.spaceMd,
        ),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
    ) {
        item(key = "chart_dual_load") {
            DualLoadChartCard(
                state = state.dualLoad,
                timeframe = state.timeframe,
                viewport = state.viewports[InsightsChartType.DUAL_LOAD] ?: ChartViewportState(),
                isFullscreen = false,
                onSelectTimeframe = viewModel::setTimeframe,
                onToggleShowAtlEff = viewModel::toggleShowAtlEff,
                onTogglePan = { viewModel.togglePanMode(InsightsChartType.DUAL_LOAD) },
                onVisibleDatesChanged = { s, e ->
                    viewModel.updateVisibleDateRange(InsightsChartType.DUAL_LOAD, s, e)
                },
                onInspectDate = { date -> viewModel.setInspectedDate(InsightsChartType.DUAL_LOAD, date) },
                onExpand = { onExpandChart(InsightsChartType.DUAL_LOAD) },
                onOpenGlossary = { onOpenGlossary(InsightsChartType.DUAL_LOAD.glossaryTopic) },
            )
        }

        item(key = "chart_load_focus") {
            LoadFocusChartCard(
                state = state.loadFocus,
                baselineConfidence = state.baselineConfidence,
                isFullscreen = false,
                onSelectDisplayMode = viewModel::setLoadFocusDisplayMode,
                onClickBucket = viewModel::openLoadFocusBucketSheet,
                onExpand = { onExpandChart(InsightsChartType.LOAD_FOCUS) },
                onOpenGlossary = { onOpenGlossary(InsightsChartType.LOAD_FOCUS.glossaryTopic) },
            )
        }

        item(key = "chart_ef_decoupling") {
            EfDecouplingChartCard(
                state = state.efDecoupling,
                unitSystem = state.unitSystem,
                timeframe = state.timeframe,
                baselineConfidence = state.baselineConfidence,
                trackedDays = state.trackedDays,
                viewport = state.viewports[InsightsChartType.EFFICIENCY_DECOUPLING] ?: ChartViewportState(),
                isFullscreen = false,
                onSelectTimeframe = viewModel::setTimeframe,
                onSelectTab = viewModel::setEfTab,
                onSelectDurationFilter = viewModel::setEfDurationFilter,
                onToggleExcludeHeat = viewModel::toggleExcludeHeat,
                onTogglePan = { viewModel.togglePanMode(InsightsChartType.EFFICIENCY_DECOUPLING) },
                onVisibleDatesChanged = { s, e ->
                    viewModel.updateVisibleDateRange(InsightsChartType.EFFICIENCY_DECOUPLING, s, e)
                },
                onInspectPoint = viewModel::setInspectedEfActivity,
                onOpenActivityDebrief = onOpenActivityDebrief,
                onExpand = { onExpandChart(InsightsChartType.EFFICIENCY_DECOUPLING) },
                onOpenGlossary = { onOpenGlossary(InsightsChartType.EFFICIENCY_DECOUPLING.glossaryTopic) },
            )
        }

        item(key = "chart_biomech_fatigue") {
            BiomechHeatmapChartCard(
                state = state.biomech,
                unitSystem = state.unitSystem,
                baselineConfidence = state.baselineConfidence,
                trackedDays = state.trackedDays,
                isFullscreen = false,
                onToggleRowExpanded = viewModel::toggleBiomechRowExpanded,
                onOpenActivityDebrief = onOpenActivityDebrief,
                onOpenDynamicsLegend = onOpenDynamicsLegend,
                onExpand = { onExpandChart(InsightsChartType.BIOMECH_FATIGUE) },
                onOpenGlossary = { onOpenGlossary(InsightsChartType.BIOMECH_FATIGUE.glossaryTopic) },
            )
        }

        item(key = "card_baseline_tests_pbs") {
            StrideSyncCard(
                onClick = onOpenRecordsAndTests,
                containerColor = colors.surfaceElevated,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EmojiEvents,
                            contentDescription = null,
                            tint = colors.statusCaution,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Baseline Tests & PBs",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "Personal bests (400m–Marathon), Bronco, Beep 20m, Cooper 12-min, and 30-min LTHR tests",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Open Baseline Tests and PBs",
                        tint = colors.textMuted,
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    val selectedBucket = state.selectedLoadFocusBucketKey?.let { key ->
        state.loadFocus.buckets.firstOrNull { it.bucketKey == key }
    }
    if (selectedBucket != null) {
        LoadFocusContributorsSheet(
            bucket = selectedBucket,
            suggestedWorkout = state.suggestedWorkout,
            unitSystem = state.unitSystem,
            onDismiss = viewModel::dismissLoadFocusBucketSheet,
            onSuggestWorkout = viewModel::suggestWorkoutForSelectedBucket,
            onScheduleSuggestedWorkout = {
                viewModel.scheduleSuggestedWorkoutToToday { workoutId ->
                    scope.launch {
                        snackbarHostState.showSnackbar("Added suggested workout to Today's queue.")
                    }
                    onOpenWorkoutDetail(workoutId)
                }
            },
            onOpenActivityDebrief = onOpenActivityDebrief,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartFullscreenScreen(
    chartTypeKey: String,
    viewModel: InsightsViewModel,
    onBack: () -> Unit,
    onOpenGlossary: (String) -> Unit,
    onOpenDynamicsLegend: () -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
    onOpenWorkoutDetail: (String) -> Unit,
) {
    val chartType = remember(chartTypeKey) { InsightsChartType.fromRouteKey(chartTypeKey) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var landscapeLocked by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(activity) {
        onDispose {
            if (activity != null && !activity.isChangingConfigurations) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = chartType.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            onBack()
                        },
                        modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val next = !landscapeLocked
                            landscapeLocked = next
                            activity?.requestedOrientation = if (next) {
                                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        },
                        modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = if (landscapeLocked) {
                                Icons.Rounded.ScreenLockLandscape
                            } else {
                                Icons.Rounded.ScreenRotation
                            },
                            contentDescription = if (landscapeLocked) "Unlock orientation" else "Lock landscape orientation",
                            tint = if (landscapeLocked) colors.enginePrimary else colors.textSecondary,
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StrideSyncDimens.screenHorizontalPadding, vertical = StrideSyncDimens.spaceMd),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            when (chartType) {
                InsightsChartType.DUAL_LOAD -> {
                    DualLoadChartCard(
                        state = state.dualLoad,
                        timeframe = state.timeframe,
                        viewport = state.viewports[InsightsChartType.DUAL_LOAD] ?: ChartViewportState(),
                        isFullscreen = true,
                        onSelectTimeframe = viewModel::setTimeframe,
                        onToggleShowAtlEff = viewModel::toggleShowAtlEff,
                        onTogglePan = { viewModel.togglePanMode(InsightsChartType.DUAL_LOAD) },
                        onVisibleDatesChanged = { s, e ->
                            viewModel.updateVisibleDateRange(InsightsChartType.DUAL_LOAD, s, e)
                        },
                        onInspectDate = { date -> viewModel.setInspectedDate(InsightsChartType.DUAL_LOAD, date) },
                        onExpand = {},
                        onOpenGlossary = { onOpenGlossary(chartType.glossaryTopic) },
                    )
                }
                InsightsChartType.LOAD_FOCUS -> {
                    LoadFocusChartCard(
                        state = state.loadFocus,
                        baselineConfidence = state.baselineConfidence,
                        isFullscreen = true,
                        onSelectDisplayMode = viewModel::setLoadFocusDisplayMode,
                        onClickBucket = viewModel::openLoadFocusBucketSheet,
                        onExpand = {},
                        onOpenGlossary = { onOpenGlossary(chartType.glossaryTopic) },
                    )
                }
                InsightsChartType.EFFICIENCY_DECOUPLING -> {
                    EfDecouplingChartCard(
                        state = state.efDecoupling,
                        unitSystem = state.unitSystem,
                        timeframe = state.timeframe,
                        baselineConfidence = state.baselineConfidence,
                        trackedDays = state.trackedDays,
                        viewport = state.viewports[InsightsChartType.EFFICIENCY_DECOUPLING] ?: ChartViewportState(),
                        isFullscreen = true,
                        onSelectTimeframe = viewModel::setTimeframe,
                        onSelectTab = viewModel::setEfTab,
                        onSelectDurationFilter = viewModel::setEfDurationFilter,
                        onToggleExcludeHeat = viewModel::toggleExcludeHeat,
                        onTogglePan = { viewModel.togglePanMode(InsightsChartType.EFFICIENCY_DECOUPLING) },
                        onVisibleDatesChanged = { s, e ->
                            viewModel.updateVisibleDateRange(InsightsChartType.EFFICIENCY_DECOUPLING, s, e)
                        },
                        onInspectPoint = viewModel::setInspectedEfActivity,
                        onOpenActivityDebrief = onOpenActivityDebrief,
                        onExpand = {},
                        onOpenGlossary = { onOpenGlossary(chartType.glossaryTopic) },
                    )
                }
                InsightsChartType.BIOMECH_FATIGUE -> {
                    BiomechHeatmapChartCard(
                        state = state.biomech,
                        unitSystem = state.unitSystem,
                        baselineConfidence = state.baselineConfidence,
                        trackedDays = state.trackedDays,
                        isFullscreen = true,
                        onToggleRowExpanded = viewModel::toggleBiomechRowExpanded,
                        onOpenActivityDebrief = onOpenActivityDebrief,
                        onOpenDynamicsLegend = onOpenDynamicsLegend,
                        onExpand = {},
                        onOpenGlossary = { onOpenGlossary(chartType.glossaryTopic) },
                    )
                }
            }
        }
    }

    val selectedBucket = state.selectedLoadFocusBucketKey?.let { key ->
        state.loadFocus.buckets.firstOrNull { it.bucketKey == key }
    }
    if (selectedBucket != null) {
        LoadFocusContributorsSheet(
            bucket = selectedBucket,
            suggestedWorkout = state.suggestedWorkout,
            unitSystem = state.unitSystem,
            onDismiss = viewModel::dismissLoadFocusBucketSheet,
            onSuggestWorkout = viewModel::suggestWorkoutForSelectedBucket,
            onScheduleSuggestedWorkout = {
                viewModel.scheduleSuggestedWorkoutToToday { workoutId ->
                    onOpenWorkoutDetail(workoutId)
                }
            },
            onOpenActivityDebrief = onOpenActivityDebrief,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetricGlossaryScreen(
    topic: String,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val entries = remember {
        listOf(
            GlossaryEntry(
                topic = "dual-load",
                title = "Dual Engine vs. Chassis Load",
                badge = "CTL / ATL / TSB",
                summary = "Engine tracks cardiorespiratory TRIMP (42d fitness / 7d fatigue), normalised so 60 min at LTHR equals 100.0. Chassis tracks mechanical tissue impact (28d / 7d) scaled by sport impact, surface, speed relative to easy pace, and downhill eccentric load.",
                bullets = listOf(
                    "Engine TSB = Engine CTL − Engine ATL_eff (readiness factor bounded in [0.90, 1.15]).",
                    "Chassis Bottleneck (amber fill): legs absorb impact faster than adaptation (Chassis TSB <= −20 or ACWR >= 1.35 while Engine is steady).",
                    "Engine Bottleneck (blue-violet fill): systemic fatigue, depressed HRV, or elevated RHR while legs are unstrained.",
                    "ACWR is suppressed whenever CTL < 15.0 or baseline confidence is LOW (< 14 days).",
                    "Hollow-ring stems denote SUMMARY_EST or GARMIN_PROXY runs without 1 Hz HR streams.",
                ),
            ),
            GlossaryEntry(
                topic = "load-focus",
                title = "3-Bucket Load Focus (28d)",
                badge = "Low / High / Anaer",
                summary = "Buckets daily engine load into Low Aerobic (< 90% LTHR), High Aerobic (90–100% LTHR), and Anaerobic (>= 100% LTHR or speed bursts).",
                bullets = listOf(
                    "Because exponential TRIMP gives steeper weight to high HR, an 80/20 time split typically equates to ~55–68% Low Aerobic load.",
                    "HR-lag burst override: >= 10 s at >= 120% threshold speed moves those seconds into Anaerobic even before HR rises ('incl. X burst min').",
                    "MAF mode sets Anaerobic target cleanly to 0%.",
                ),
            ),
            GlossaryEntry(
                topic = "ef-decoupling",
                title = "Aerobic Efficiency (EF) & Decoupling",
                badge = "Pa:HR Drift",
                summary = "Efficiency Factor measures speed per heartbeat (m/min ÷ avg HR) on qualifying steady runs >= 25 min after discarding the first 10 min warm-up.",
                bullets = listOf(
                    "Decoupling <= 5.0% indicates strong aerobic durability; 5.0–8.0% moderate drift; > 8.0% high cardiac drift.",
                    "Heat >= 22.0°C flags runs with a hollow amber ring and sun badge so heat drift isn't mistaken for lost fitness.",
                    "30d and 90d MAF trend tracks pace changes at your reference Z2 heart rate (±3 bpm).",
                ),
            ),
            GlossaryEntry(
                topic = "biomech-fatigue",
                title = "Biomechanical Fatigue (Q1–Q4)",
                badge = "Form Collapse",
                summary = "Compares Quarter 4 against Quarter 2 on runs >= 30 min across HR drift, cadence drop, ground contact time (GCT), and vertical oscillation (VO).",
                bullets = listOf(
                    "Form Collapse triggers when >= 2 concurrent fatigue signals fire on non-downhill terrain.",
                    "Q4 grade < −3.0% is masked as 'Q4 downhill — skipped' because downhill cadence and GCT naturally shift.",
                    "BASIC_WRIST watches without a dynamics pod merge GCT/VO into a clean placeholder.",
                ),
            ),
        )
    }

    val ordered = remember(topic, entries) {
        entries.sortedByDescending { it.topic.equals(topic, ignoreCase = true) }
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Metric Glossary", color = colors.textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StrideSyncDimens.screenHorizontalPadding, vertical = StrideSyncDimens.spaceMd),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            ordered.forEach { entry ->
                val isFocused = entry.topic.equals(topic, ignoreCase = true)
                StrideSyncCard(
                    borderColor = if (isFocused) colors.enginePrimary else colors.outlineSubtle,
                ) {
                    StrideSyncPill(text = entry.badge, accentColor = colors.enginePrimary)
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(entry.summary, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    HorizontalDivider(color = colors.outlineSubtle)
                    entry.bullets.forEach { b ->
                        Text("• $b", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DynamicsLegendScreen(
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Running Dynamics Legend", color = colors.textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StrideSyncDimens.screenHorizontalPadding, vertical = StrideSyncDimens.spaceMd),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            StrideSyncCard {
                StrideSyncPill(text = "Q4 vs Q2 Thresholds", accentColor = colors.statusAlert)
                Text("Form Collapse Signals (>= 2 concurrent)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text("• HR Drift: +4 bpm or +3.0% while pace is steady or slower (!).", style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.textSecondary)
                Text("• Cadence Drop: −3.5% or more steps/min from Q2 to Q4 (!).", style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.textSecondary)
                Text("• GCT Lengthening: +5.0% or more ground contact ms (Pod / Dynamics watch).", style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.textSecondary)
                Text("• VO Climb: +6.0% or more vertical oscillation mm while slowing.", style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.textSecondary)
            }
            StrideSyncCard {
                StrideSyncPill(text = "Sensor Tiers & Masks", accentColor = colors.enginePrimary)
                Text("FULL_DYNAMICS vs BASIC_WRIST", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text("Wrist-only watches without GCT/VO still evaluate HR Drift and Cadence Drop cleanly while displaying a 'Pod or compatible watch' placeholder.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                Text("Downhill Q4 runs (< −3.0% grade) display a diagonal grey hatch mask and are excluded from Form Collapse triggers.", style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.textSecondary)
            }
        }
    }
}

private data class GlossaryEntry(
    val topic: String,
    val title: String,
    val badge: String,
    val summary: String,
    val bullets: List<String>,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
