package nz.stridesync.ui.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.RaceEventStatus
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WorkoutPhase
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.MacroCycleSlice
import nz.stridesync.engine.taper.MacroEventPin
import nz.stridesync.engine.taper.MacroPhaseKind
import nz.stridesync.engine.taper.MacroTimelineDay
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.ui.components.FitWorkoutExportSheet
import nz.stridesync.ui.components.SectionHeader
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private val ShortDateFmt = DateTimeFormatter.ofPattern("d MMM")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(
    viewModel: PlanViewModel,
    snackbarHostState: SnackbarHostState,
    onOpenWorkoutDetail: (String) -> Unit,
    onOpenRaceDetail: (String) -> Unit,
    onOpenMethodRouter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors

    var selectedTab by rememberSaveable { mutableStateOf(PlanTab.TIMELINE) }
    var editorDraft by remember { mutableStateOf<RaceEventDraft?>(null) }
    var showImportSheet by remember { mutableStateOf(false) }
    var exportSheetPlan by remember { mutableStateOf<CanonicalWorkoutPlan?>(null) }
    var linkingRace by remember { mutableStateOf<RaceEventEntity?>(null) }
    var retestSafetyWarning by remember { mutableStateOf<Pair<FitnessTestType, String>?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is PlanEvent.ShowMessage -> snackbarHostState.showSnackbar(ev.message)
                is PlanEvent.OpenFitExportSheet -> exportSheetPlan = ev.plan
                is PlanEvent.RaceSaved -> Unit
            }
        }
    }

    editorDraft?.let { draft ->
        RaceEventEditorModalSheet(
            initialDraft = draft,
            viewModel = viewModel,
            onDismiss = { editorDraft = null },
        )
    }

    if (showImportSheet) {
        EventImportModalSheet(
            viewModel = viewModel,
            onDismiss = { showImportSheet = false },
            onOpenRaceEditorWithDraft = { draft -> editorDraft = draft },
        )
    }

    exportSheetPlan?.let { plan ->
        FitWorkoutExportSheet(
            plan = plan,
            lthrBpm = state.profile?.lthrBpm,
            maxHrBpm = state.profile?.maxHrBpm,
            onDismiss = { exportSheetPlan = null },
        )
    }

    linkingRace?.let { race ->
        LinkActivityToRaceDialog(
            race = race,
            activities = state.recentActivities,
            unitSystem = state.unitSystem,
            onSelectActivity = { actId ->
                viewModel.linkActivityToRace(race.id, actId)
                linkingRace = null
            },
            onDismiss = { linkingRace = null },
        )
    }

    retestSafetyWarning?.let { (testType, warnMsg) ->
        AlertDialog(
            onDismissRequest = { retestSafetyWarning = null },
            title = { Text("Chassis Safety Warning") },
            text = { Text(warnMsg) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.scheduleRetestInQueue(FitnessTestType.MAF_5K)
                        retestSafetyWarning = null
                    },
                ) { Text("Swap to MAF 5 km") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            viewModel.scheduleRetestInQueue(testType, LocalDate.now().plusDays(4))
                            retestSafetyWarning = null
                        },
                    ) { Text("Shift +4d") }
                    TextButton(
                        onClick = {
                            viewModel.scheduleRetestInQueue(testType)
                            retestSafetyWarning = null
                        },
                    ) { Text("Schedule Anyway") }
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        val segColors = SegmentedButtonDefaults.colors(
            activeContainerColor = colors.subtleTint(colors.enginePrimary),
            activeContentColor = colors.enginePrimary,
            activeBorderColor = colors.enginePrimary.copy(alpha = 0.7f),
            inactiveContainerColor = colors.surfaceElevated,
            inactiveContentColor = colors.textSecondary,
            inactiveBorderColor = colors.outlineSubtle,
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = StrideSyncDimens.screenHorizontalPadding,
                    vertical = StrideSyncDimens.spaceSm,
                )
                .heightIn(min = StrideSyncDimens.minTouchTarget),
        ) {
            SegmentedButton(
                selected = selectedTab == PlanTab.TIMELINE,
                onClick = { selectedTab = PlanTab.TIMELINE },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                colors = segColors,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Timeline", style = MaterialTheme.typography.labelLarge) }
            SegmentedButton(
                selected = selectedTab == PlanTab.QUEUE,
                onClick = { selectedTab = PlanTab.QUEUE },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                colors = segColors,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Queue", style = MaterialTheme.typography.labelLarge) }
        }

        val timelineListState = androidx.compose.foundation.lazy.rememberLazyListState()
        val queueListState = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyColumn(
            state = if (selectedTab == PlanTab.TIMELINE) timelineListState else queueListState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("plan_lazy_column"),
            contentPadding = PaddingValues(
                horizontal = StrideSyncDimens.screenHorizontalPadding,
                vertical = StrideSyncDimens.spaceSm,
            ),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            if (!state.dismissedDualTaperAdvisory) {
            item(key = "dual_taper_advisory") {
                DualTaperAdvisoryBanner(onDismiss = viewModel::dismissDualTaperAdvisory)
            }
        }

        if (selectedTab == PlanTab.TIMELINE) {
            item(key = "macro_timeline_card") {
                MacroTimelineCard(
                    state = state,
                    onOpenMethodRouter = onOpenMethodRouter,
                    onOpenAddRace = { editorDraft = RaceEventDraft() },
                    onOpenImport = { showImportSheet = true },
                    onClickRacePin = { evId ->
                        val ev = state.raceEvents.firstOrNull { it.id == evId }
                        if (ev != null) editorDraft = ev.toDraft()
                    },
                )
            }

            if (state.postRaceRecalCards.isNotEmpty()) {
                items(state.postRaceRecalCards, key = { "recal-${it.event.id}" }) { recalCard ->
                    PostRaceRecalibrationCard(
                        card = recalCard,
                        lthrBpm = state.profile?.lthrBpm,
                        unitSystem = state.unitSystem,
                        onApply = { viewModel.applyPostRaceMiniTaperRecalibration(recalCard) },
                        onDismiss = { viewModel.dismissPostRaceRecalibration(recalCard.event) },
                    )
                }
            }

            val collisions = state.timelinePlan?.collisions.orEmpty()
            if (collisions.isNotEmpty()) {
                item(key = "timeline_collisions") {
                    StrideSyncCard(
                        containerColor = colors.subtleTint(colors.statusCaution),
                        borderColor = colors.statusCaution,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = colors.statusCaution)
                            Text("Race Schedule Advisories", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        }
                        collisions.forEach { warn ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "• ${warn.message}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                warn.involvedEventIds.firstOrNull()?.let { id ->
                                    TextButton(
                                        onClick = {
                                            state.raceEvents.firstOrNull { it.id == id }?.let { ev ->
                                                editorDraft = ev.toDraft()
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                                    ) { Text("Fix") }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "race_calendar_header") {
                SectionHeader(
                    title = "Race Calendar (${state.raceEvents.size})",
                    trailing = {
                        OutlinedButton(
                            onClick = { showImportSheet = true },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                        Button(
                            onClick = { editorDraft = RaceEventDraft() },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Race")
                        }
                    },
                )
            }

            if (state.raceEvents.isEmpty()) {
                item(key = "empty_races") {
                    StrideSyncCard {
                        Text("No races scheduled yet", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Text(
                            text = "Add a Primary A goal race, a Secondary B tune-up (Train Through or Mini-Taper), or import an .ics / GPX event.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                items(state.raceEvents, key = { it.id }) { event ->
                    RaceEventListCard(
                        event = event,
                        unitSystem = state.unitSystem,
                        onEdit = { editorDraft = event.toDraft() },
                        onOpenDetail = { onOpenRaceDetail(event.id) },
                        onLinkRun = { linkingRace = event },
                    )
                }
            }
        } else {
            // Queue Mode
            state.retestNudge?.let { nudge ->
                item(key = "retest_nudge_card") {
                    RetestCadenceNudgeCard(
                        nudge = nudge,
                        onSchedule = {
                            val gate = FitnessTestsCalculator.evaluateSafetyGate(
                                testType = nudge.testType,
                                mismatchState = state.mismatchState,
                                isRestReadinessBand = state.isRestReadiness,
                            )
                            if (!gate.allowedWithoutWarning && gate.warningMessage != null) {
                                retestSafetyWarning = nudge.testType to gate.warningMessage!!
                            } else {
                                viewModel.scheduleRetestInQueue(nudge.testType)
                            }
                        },
                        onDismiss = { viewModel.dismissRetestNudge(nudge.testType) },
                    )
                }
            }

            item(key = "queue_header") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Rolling Smart Queue (${state.queuedWorkouts.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    OutlinedButton(
                        onClick = viewModel::regenerateRollingQueue,
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Regenerate", maxLines = 1)
                    }
                }
            }

            if (state.queuedWorkouts.isEmpty()) {
                item(key = "queue_empty") {
                    StrideSyncCard {
                        Text("Queue is clear", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Text(
                            text = "Tap Regenerate to build back-anchored rolling cycle workouts around your upcoming races and pinned days.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                items(state.queuedWorkouts.size, key = { idx -> state.queuedWorkouts[idx].id }) { idx ->
                    val workout = state.queuedWorkouts[idx]
                    QueueWorkoutCard(
                        workout = workout,
                        todayIso = state.todayLocalDate,
                        canMoveEarlier = idx > 0 && !PlanViewModel.isWorkoutPinned(workout),
                        canMoveLater = idx < state.queuedWorkouts.lastIndex && !PlanViewModel.isWorkoutPinned(workout),
                        onMoveEarlier = { viewModel.moveQueueWorkout(workout.id, -1) },
                        onMoveLater = { viewModel.moveQueueWorkout(workout.id, +1) },
                        onTogglePin = { viewModel.togglePinWorkoutLock(workout) },
                        onOpenDetail = { onOpenWorkoutDetail(workout.id) },
                        onPush = { viewModel.pushWorkout(workout) },
                        onExportFit = { viewModel.openExportSheet(workout) },
                        onSkip = { viewModel.skipWorkout(workout) },
                    )
                }
            }
        }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun DualTaperAdvisoryBanner(onDismiss: () -> Unit) {
    val colors = StrideSyncTheme.colors
    Surface(
        shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
        color = colors.subtleTint(colors.enginePrimary),
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.enginePrimary.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.AutoMirrored.Rounded.DirectionsRun, contentDescription = null, tint = colors.enginePrimary)
            Column(modifier = Modifier.weight(1f)) {
                Text("Dual-Taper Guard", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(
                    text = "Keep Garmin Connect's Race Calendar taper off so it doesn't stack on top of StrideSync's taper.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss dual-taper advisory", tint = colors.textMuted)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacroTimelineCard(
    state: PlanUiState,
    onOpenMethodRouter: () -> Unit,
    onOpenAddRace: () -> Unit,
    onOpenImport: () -> Unit,
    onClickRacePin: (String) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val timeline = state.timelinePlan
    val dayWidthDp = 18.dp

    val hasClampedBigWeek = remember(timeline) {
        timeline?.days?.any { it.phase == MacroPhaseKind.B_BIG_WEEK && it.isVolumeClamped } == true
    }

    val talkBackDesc = remember(timeline, hasClampedBigWeek) {
        if (timeline == null) "Macro race timeline loading"
        else buildString {
            append("Macro race timeline with ${timeline.cycleLengthDays}-day rolling cycles, ")
            append("${timeline.cycles.size} cycles, and ${timeline.pins.size} scheduled events.")
            if (hasClampedBigWeek) {
                append(" B_BIG_WEEK clamped to 1.00x due to chassis bottleneck.")
            }
        }
    }

    StrideSyncCard(
        modifier = Modifier.semantics(mergeDescendants = false) {
            contentDescription = talkBackDesc
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Macro Race Timeline", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                if (timeline != null) {
                    Text(
                        text = "${timeline.cycleLengthDays}-day cycles · Deload every ${timeline.deloadEveryNthCycle} (DL)",
                        style = MaterialTheme.typography.bodySmall.tnum(),
                        color = colors.textSecondary,
                    )
                    if (hasClampedBigWeek) {
                        Text(
                            text = "B_BIG_WEEK clamped 1.00x (chassis guard)",
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.statusCaution,
                        )
                    }
                }
            }
            Surface(
                onClick = onOpenMethodRouter,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.subtleTint(colors.bucketHighAer),
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.bucketHighAer),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = colors.bucketHighAer, modifier = Modifier.size(16.dp))
                    Text(
                        text = state.methodDecision?.method?.name ?: "PYRAMIDAL",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.bucketHighAer,
                    )
                }
            }
        }

        if (timeline != null) {
            val maxCycleLoad = remember(timeline) {
                timeline.cycles.maxOfOrNull { maxOf(it.projectedEngineLoad, it.projectedChassisLoad) }
                    ?.coerceAtLeast(100.0) ?: 350.0
            }
            val pinsByCycle = remember(timeline) {
                timeline.pins.groupBy { pin ->
                    timeline.days.getOrNull(pin.dayIndex)?.cycleIndex ?: 1
                }
            }
            val daysByCycle = remember(timeline) {
                timeline.days.groupBy { it.cycleIndex }
            }
            val todayLocal = remember(state.todayLocalDate) { LocalDate.parse(state.todayLocalDate) }

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("macro_timeline_lazy_row"),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                items(timeline.cycles, key = { it.cycleIndex }) { cycle ->
                    val cycleDays = daysByCycle[cycle.cycleIndex].orEmpty()
                    val cyclePins = pinsByCycle[cycle.cycleIndex].orEmpty()
                    val cycleWidth = dayWidthDp * cycle.lengthDays

                    MacroCycleColumn(
                        cycle = cycle,
                        cycleDays = cycleDays,
                        cyclePins = cyclePins,
                        today = todayLocal,
                        maxCycleLoad = maxCycleLoad,
                        dayWidthDp = dayWidthDp,
                        modifier = Modifier.width(cycleWidth),
                        onClickPin = onClickRacePin,
                    )
                }
            }

            // Legend (shape + hatch + colour)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TimelineLegendChip("BASE", Color(0xFF64748B))
                TimelineLegendChip("BUILD", colors.bucketHighAer)
                TimelineLegendChip("PEAK", Color(0xFFA855F7))
                TimelineLegendChip("B_BIG_WEEK (hatch)", colors.chassisSecondary)
                TimelineLegendChip("TAPER (wedge)", colors.statusReady)
                TimelineLegendChip("REVERSE_TAPER", Color(0xFF14B8A6))
                TimelineLegendChip("Engine bar", colors.enginePrimary)
                TimelineLegendChip("Chassis bar (outline)", colors.chassisSecondary)
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenImport,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Import .ics / GPX") }
            Button(
                onClick = onOpenAddRace,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Add A / B / C Race") }
        }
    }
}

@Composable
private fun MacroCycleColumn(
    cycle: MacroCycleSlice,
    cycleDays: List<MacroTimelineDay>,
    cyclePins: List<MacroEventPin>,
    today: LocalDate,
    maxCycleLoad: Double,
    dayWidthDp: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClickPin: (String) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val baseSlate = if (colors.isDark) Color(0xFF475569) else Color(0xFF64748B)
    val peakViolet = Color(0xFFA855F7)
    val revTeal = Color(0xFF14B8A6)

    Column(modifier = modifier) {
        // 1. Cycle header + DL deload badge + Event Pin Rail
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "C${cycle.cycleIndex} (${cycle.lengthDays}d)",
                style = MaterialTheme.typography.labelSmall.tnum(),
                color = colors.textMuted,
                maxLines = 1,
            )
            if (cycle.isDeload) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = colors.subtleTint(colors.statusCaution),
                    border = BorderStroke(1.dp, colors.statusCaution),
                ) {
                    Text(
                        text = "DL",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.statusCaution,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }

        // Top Pins Row
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dayPx = size.width / cycle.lengthDays.coerceAtLeast(1)
                drawLine(
                    color = colors.outlineSubtle,
                    start = Offset(0f, 0f),
                    end = Offset(0f, size.height),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                )
                cyclePins.forEach { pin ->
                    val dayObj = cycleDays.firstOrNull { it.dayIndex == pin.dayIndex }
                    val localIdx = ((dayObj?.dayInCycle ?: 1) - 1).coerceAtLeast(0)
                    val cx = (localIdx + 0.5f) * dayPx
                    val cy = size.height * 0.58f
                    drawLine(
                        color = colors.outlineSubtle,
                        start = Offset(cx, cy),
                        end = Offset(cx, size.height),
                        strokeWidth = 2f,
                    )
                    when (pin.event.priority) {
                        EventPriority.PRIMARY_A -> {
                            val r = 10f
                            val diamond = Path().apply {
                                moveTo(cx, cy - r)
                                lineTo(cx + r, cy)
                                lineTo(cx, cy + r)
                                lineTo(cx - r, cy)
                                close()
                            }
                            drawPath(diamond, color = colors.statusCaution)
                            drawPath(diamond, color = colors.textPrimary, style = Stroke(width = 2.5f))
                        }
                        EventPriority.SECONDARY_B -> {
                            val r = 9f
                            val tri = Path().apply {
                                moveTo(cx, cy - r)
                                lineTo(cx + r, cy + r * 0.8f)
                                lineTo(cx - r, cy + r * 0.8f)
                                close()
                            }
                            drawPath(tri, color = colors.chassisSecondary)
                        }
                        EventPriority.SOCIAL_C -> {
                            drawCircle(
                                color = colors.textSecondary,
                                radius = 6f,
                                center = Offset(cx, cy),
                            )
                        }
                    }
                }
            }

            val cycleHasClampedBigWeek = cycleDays.any {
                it.phase == MacroPhaseKind.B_BIG_WEEK && it.isVolumeClamped
            }
            // Clickable compact tags for pins in this cycle
            cyclePins.forEach { pin ->
                val dayObj = cycleDays.firstOrNull { it.dayIndex == pin.dayIndex }
                val localIdx = ((dayObj?.dayInCycle ?: 1) - 1).coerceAtLeast(0)
                val tagText = when (pin.event.priority) {
                    EventPriority.PRIMARY_A -> "A"
                    EventPriority.SECONDARY_B ->
                        if (pin.event.secondaryStrategy == SecondaryBStrategy.TRAIN_THROUGH) {
                            if (cycleHasClampedBigWeek) "BIG WK 1.00x" else "BIG WK"
                        } else "MINI"
                    EventPriority.SOCIAL_C -> "C"
                }
                val accent = when (pin.event.priority) {
                    EventPriority.PRIMARY_A -> colors.statusCaution
                    EventPriority.SECONDARY_B -> colors.chassisSecondary
                    EventPriority.SOCIAL_C -> colors.textSecondary
                }
                Surface(
                    onClick = { onClickPin(pin.event.id) },
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (dayWidthDp.toPx() * localIdx).roundToInt().coerceAtLeast(0),
                                y = 0,
                            )
                        }
                        .height(20.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, accent),
                ) {
                    Text(
                        text = tagText,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }

        // 2. Proportional Hatched Phase Ribbon
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
        ) {
            val dayPx = size.width / cycle.lengthDays.coerceAtLeast(1)
            cycleDays.forEachIndexed { idx, day ->
                val x0 = idx * dayPx
                val x1 = x0 + dayPx
                val fullH = size.height

                when (day.phase) {
                    MacroPhaseKind.BASE -> {
                        drawRect(baseSlate.copy(alpha = 0.72f), Offset(x0, fullH * 0.25f), Size(dayPx, fullH * 0.75f))
                    }
                    MacroPhaseKind.BUILD -> {
                        drawRect(colors.bucketHighAer.copy(alpha = 0.78f), Offset(x0, fullH * 0.16f), Size(dayPx, fullH * 0.84f))
                    }
                    MacroPhaseKind.PEAK -> {
                        drawRect(peakViolet.copy(alpha = 0.82f), Offset(x0, fullH * 0.08f), Size(dayPx, fullH * 0.92f))
                    }
                    MacroPhaseKind.B_BIG_WEEK -> {
                        drawRect(colors.chassisSecondary.copy(alpha = 0.25f), Offset(x0, fullH * 0.05f), Size(dayPx, fullH * 0.95f))
                        drawDiagonalHatch(
                            left = x0,
                            top = fullH * 0.05f,
                            width = dayPx,
                            height = fullH * 0.95f,
                            color = colors.chassisSecondary,
                        )
                    }
                    MacroPhaseKind.TAPER -> {
                        // Descending emerald taper wedge reflecting v(p)
                        val frac = day.volumeMultiplier.toFloat().coerceIn(0.25f, 1.0f)
                        val topY = fullH * (1f - frac)
                        val nextFrac = cycleDays.getOrNull(idx + 1)
                            ?.takeIf { it.phase == MacroPhaseKind.TAPER }
                            ?.volumeMultiplier?.toFloat()?.coerceIn(0.25f, 1.0f)
                            ?: (frac * 0.88f).coerceAtLeast(0.22f)
                        val nextTopY = fullH * (1f - nextFrac)
                        val wedge = Path().apply {
                            moveTo(x0, topY)
                            lineTo(x1, nextTopY)
                            lineTo(x1, fullH)
                            lineTo(x0, fullH)
                            close()
                        }
                        drawPath(wedge, color = colors.statusReady.copy(alpha = 0.75f))
                    }
                    MacroPhaseKind.RACE -> {
                        drawRect(colors.statusCaution, Offset(x0, 0f), Size(dayPx, fullH))
                    }
                    MacroPhaseKind.POST_RACE_RECOVERY,
                    MacroPhaseKind.REVERSE_TAPER,
                    -> {
                        val frac = day.volumeMultiplier.toFloat().coerceIn(0.30f, 0.90f)
                        val topY = fullH * (1f - frac)
                        drawRect(revTeal.copy(alpha = 0.28f), Offset(x0, topY), Size(dayPx, fullH - topY))
                        drawDiagonalHatch(
                            left = x0,
                            top = topY,
                            width = dayPx,
                            height = fullH - topY,
                            color = revTeal,
                        )
                    }
                }

                if (day.date == today) {
                    drawLine(
                        color = colors.textPrimary,
                        start = Offset(x0 + dayPx * 0.5f, 0f),
                        end = Offset(x0 + dayPx * 0.5f, fullH),
                        strokeWidth = 3f,
                    )
                }
            }

            // Cycle boundary dashed divider
            drawLine(
                color = colors.outlineSubtle,
                start = Offset(0f, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
            )
            drawLine(
                color = colors.outlineSubtle,
                start = Offset(0f, size.height),
                end = Offset(size.width, size.height),
                strokeWidth = 1.5f,
            )
        }

        // 3. Aligned Projected Weekly / Cycle Engine & Chassis Load Bars underneath
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(top = 4.dp),
        ) {
            drawLine(
                color = colors.outlineSubtle,
                start = Offset(0f, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
            )
            val engFrac = (cycle.projectedEngineLoad / maxCycleLoad).toFloat().coerceIn(0.08f, 1.0f)
            val chaFrac = (cycle.projectedChassisLoad / maxCycleLoad).toFloat().coerceIn(0.08f, 1.0f)

            val barW = (size.width * 0.24f).coerceIn(14f, 34f)
            val centerX = size.width * 0.5f
            val engH = size.height * engFrac
            val chaH = size.height * chaFrac

            // Engine solid fill
            drawRect(
                color = colors.enginePrimary,
                topLeft = Offset(centerX - barW - 3f, size.height - engH),
                size = Size(barW, engH),
            )
            // Chassis outline bar (non-color paired indicator)
            drawRect(
                color = colors.chassisSecondary.copy(alpha = 0.22f),
                topLeft = Offset(centerX + 3f, size.height - chaH),
                size = Size(barW, chaH),
            )
            drawRect(
                color = colors.chassisSecondary,
                topLeft = Offset(centerX + 3f, size.height - chaH),
                size = Size(barW, chaH),
                style = Stroke(
                    width = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f),
                ),
            )
        }

        Text(
            text = "E ${cycle.projectedEngineLoad.roundToInt()} · C ${cycle.projectedChassisLoad.roundToInt()}",
            style = MaterialTheme.typography.labelSmall.tnum(),
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            maxLines = 1,
        )
    }
}

private fun DrawScope.drawDiagonalHatch(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Color,
) {
    clipRect(left = left, top = top, right = left + width, bottom = top + height) {
        val step = 10f
        var x = left - height
        while (x < left + width + height) {
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = Offset(x, top + height),
                end = Offset(x + height, top),
                strokeWidth = 2f,
            )
            x += step
        }
    }
}

@Composable
private fun TimelineLegendChip(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color, RoundedCornerShape(2.dp)),
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = StrideSyncTheme.colors.textSecondary)
    }
}

@Composable
private fun PostRaceRecalibrationCard(
    card: PostRaceRecalCardUi,
    lthrBpm: Int?,
    unitSystem: UnitSystem,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    StrideSyncCard(
        containerColor = colors.subtleTint(colors.statusReady),
        borderColor = colors.statusReady,
    ) {
        StrideSyncPill(text = "Post-Race MINI_TAPER Recalibration", accentColor = colors.statusReady)
        Text(
            text = "${card.event.name} (${card.event.eventDateLocal})",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Text(
            text = String.format(
                Locale.US,
                "Estimated VDOT %.1f -> Suggested Easy Pace %s (Garmin LTHR %s bpm stays untouched).",
                card.estimatedVdot,
                UnitFormatter.formatPace(card.suggestedEasyPaceSecPerKm, unitSystem),
                lthrBpm?.toString() ?: "--",
            ),
            style = MaterialTheme.typography.bodyMedium.tnum(),
            color = colors.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Dismiss") }
            Button(
                onClick = onApply,
                modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.statusReady,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Apply VDOT Paces") }
        }
    }
}

@Composable
private fun RaceEventListCard(
    event: RaceEventEntity,
    unitSystem: UnitSystem,
    onEdit: () -> Unit,
    onOpenDetail: () -> Unit,
    onLinkRun: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val accent = when (event.priority) {
        EventPriority.PRIMARY_A.name -> colors.statusCaution
        EventPriority.SECONDARY_B.name -> colors.chassisSecondary
        else -> colors.enginePrimary
    }
    val taper = event.taperDaysOverride ?: event.taperDaysComputed
    val rec = event.recoveryDaysOverride ?: event.recoveryDaysComputed

    StrideSyncCard(onClick = onEdit) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StrideSyncPill(text = event.priority, accentColor = accent)
                event.bMode?.let { mode ->
                    StrideSyncPill(text = mode, accentColor = colors.textSecondary)
                }
            }
            Text(
                text = UnitFormatter.formatCountdown(event.eventDateLocal),
                style = MaterialTheme.typography.labelLarge.tnum(),
                color = accent,
            )
        }
        Text(event.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Text(
            text = "${event.eventDateLocal} · ${UnitFormatter.formatDistance(event.distanceM.toDouble(), unitSystem)} · " +
                "Taper ${taper}d / Rec ${rec}d" +
                (event.elevationGainM?.let { " · +${it.roundToInt()}m" } ?: ""),
            style = MaterialTheme.typography.bodySmall.tnum(),
            color = colors.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = onOpenDetail,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Details") }
            TextButton(
                onClick = onEdit,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Edit") }
            if (event.linkedActivityId == null &&
                (event.status == RaceEventStatus.COMPLETED || event.eventDateLocal <= LocalDate.now().toString())
            ) {
                TextButton(
                    onClick = onLinkRun,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Link .FIT Run") }
            }
        }
    }
}

@Composable
private fun RetestCadenceNudgeCard(
    nudge: RetestNudgeUi,
    onSchedule: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    StrideSyncCard(
        containerColor = colors.subtleTint(colors.enginePrimary),
        borderColor = colors.enginePrimary,
    ) {
        StrideSyncPill(
            text = "6–8 wk Retest Cadence Due",
            accentColor = colors.enginePrimary,
        )
        Text(nudge.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Text(
            text = if (nudge.daysSinceLastTest == null) {
                "No recent baseline logged. Recommended every ${nudge.recommendedIntervalWeeks.first}–${nudge.recommendedIntervalWeeks.last} weeks outside taper/recovery."
            } else {
                "Last completed ${nudge.daysSinceLastTest} days ago (recommended every ${nudge.recommendedIntervalWeeks.first}–${nudge.recommendedIntervalWeeks.last} weeks)."
            },
            style = MaterialTheme.typography.bodySmall.tnum(),
            color = colors.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Dismiss") }
            Button(
                onClick = onSchedule,
                modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Schedule Test") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueueWorkoutCard(
    workout: PlannedWorkoutEntity,
    todayIso: String,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenDetail: () -> Unit,
    onPush: () -> Unit,
    onExportFit: () -> Unit,
    onSkip: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val isPinned = PlanViewModel.isWorkoutPinned(workout)
    val dateLabel = workout.scheduledLocalDate?.let {
        val d = runCatching { LocalDate.parse(it) }.getOrNull()
        val today = LocalDate.parse(todayIso)
        if (d != null && ChronoUnit.DAYS.between(today, d) in 0..1) {
            UnitFormatter.formatRelativeDate(it, today)
        } else {
            d?.format(ShortDateFmt) ?: it
        }
    } ?: "Unscheduled"

    val bucketColor = when (workout.targetBucket) {
        "HIGH_AER" -> colors.bucketHighAer
        "ANAER" -> colors.bucketAnaer
        else -> colors.enginePrimary
    }

    StrideSyncCard(onClick = onOpenDetail) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StrideSyncPill(text = "$dateLabel · C${workout.microcycleIndex}", accentColor = bucketColor)
                if (workout.isDeloadCycle) {
                    StrideSyncPill(text = "DL", accentColor = colors.statusCaution)
                }
                if (workout.phase == WorkoutPhase.TAPER || workout.phase == WorkoutPhase.TEST_DAY) {
                    StrideSyncPill(text = workout.phase.name, accentColor = colors.statusReady)
                }
                if (workout.status == PlannedWorkoutStatus.PUSHED) {
                    StrideSyncPill(text = "PUSHED", accentColor = colors.statusReady)
                }
            }
            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
            ) {
                Icon(
                    imageVector = if (isPinned) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = if (isPinned) "Pinned slot locked" else "Pin slot",
                    tint = if (isPinned) colors.statusCaution else colors.textMuted,
                )
            }
        }

        Text(
            text = workout.title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Text(
            text = String.format(
                Locale.US,
                "Expected Engine +%.0f · Chassis +%.0f · %s",
                workout.expectedEngineLoad,
                workout.expectedChassisLoad,
                workout.targetBucket,
            ),
            style = MaterialTheme.typography.bodySmall.tnum(),
            color = colors.textSecondary,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!isPinned) {
                IconButton(
                    onClick = onMoveEarlier,
                    enabled = canMoveEarlier,
                    modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move earlier", tint = colors.textSecondary)
                }
                IconButton(
                    onClick = onMoveLater,
                    enabled = canMoveLater,
                    modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move later", tint = colors.textSecondary)
                }
            } else {
                StrideSyncPill(text = "Pinned Lock", accentColor = colors.textMuted)
            }

            OutlinedButton(
                onClick = onPush,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Push")
            }

            OutlinedButton(
                onClick = onExportFit,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Export .FIT") }

            IconButton(
                onClick = onSkip,
                modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Skip workout", tint = colors.textMuted)
            }
        }
    }
}

@Composable
private fun LinkActivityToRaceDialog(
    race: RaceEventEntity,
    activities: List<nz.stridesync.core.database.entity.ActivityEntity>,
    unitSystem: UnitSystem,
    onSelectActivity: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link .FIT Run to ${race.name}") },
        text = {
            if (activities.isEmpty()) {
                Text("Import or sync a .FIT activity first to link it to this race.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    activities.take(6).forEach { act ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = StrideSyncDimens.minTouchTarget)
                                .clickable { onSelectActivity(act.id) },
                            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                            color = colors.surfaceElevated,
                            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "${act.localDate} · ${act.sportKey}",
                                    style = MaterialTheme.typography.titleSmall.tnum(),
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "${UnitFormatter.formatDistance(act.distanceM, unitSystem)} · ${UnitFormatter.formatDuration(act.durationActiveS)}",
                                    style = MaterialTheme.typography.bodySmall.tnum(),
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
