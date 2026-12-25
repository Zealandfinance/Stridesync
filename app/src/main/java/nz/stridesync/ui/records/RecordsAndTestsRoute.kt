package nz.stridesync.ui.records

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.ui.components.FitWorkoutExportSheet
import nz.stridesync.ui.components.SectionHeader
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.plan.PlanViewModel
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecordsAndTestsScreen(
    initialTab: Int,
    viewModel: RecordsAndTestsViewModel,
    onBack: () -> Unit,
    onOpenTestRunner: (String) -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var historySelection by remember { mutableStateOf<Pair<PersonalRecordKey, Double?>?>(null) }
    var showManualPbSheet by remember { mutableStateOf(false) }
    var logTestTarget by remember { mutableStateOf<FitnessTestType?>(null) }
    var safetyWarningTest by remember { mutableStateOf<FitnessTestCardUi?>(null) }
    var exportPlan by remember { mutableStateOf<CanonicalWorkoutPlan?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is RecordsEvent.ShowMessage -> snackbarHostState.showSnackbar(ev.message)
                is RecordsEvent.OpenFitExportSheet -> exportPlan = ev.plan
            }
        }
    }

    historySelection?.let { (key, customDist) ->
        RecordHistoryModalSheet(
            recordKey = key,
            customDistanceM = customDist,
            viewModel = viewModel,
            onOpenActivityDebrief = onOpenActivityDebrief,
            onDismiss = { historySelection = null },
        )
    }

    if (showManualPbSheet) {
        ManualPbModalSheet(
            onSave = { key, customDist, valNum, prec, yr, mo, dy, kind, surf, evName, notes ->
                viewModel.saveManualPb(
                    key = key,
                    customDistanceM = customDist,
                    valueNumeric = valNum,
                    precision = prec,
                    year = yr,
                    month = mo,
                    day = dy,
                    entryKind = kind,
                    surface = surf,
                    eventName = evName,
                    notes = notes,
                )
                showManualPbSheet = false
            },
            onDismiss = { showManualPbSheet = false },
        )
    }

    logTestTarget?.let { testType ->
        LogOrImportTestModalSheet(
            testType = testType,
            recentActivities = state.recentActivities,
            unitSystem = state.unitSystem,
            onSave = { dateIso, finishS, distM, lvl, sh, hr, surf, notes, actId ->
                viewModel.saveScoredFitnessTest(
                    testType = testType,
                    performedDate = dateIso,
                    finishTimeS = finishS,
                    distanceM = distM,
                    beepLevel = lvl,
                    beepShuttle = sh,
                    avgHrBpm = hr,
                    surface = surf,
                    notes = notes,
                    linkedActivityId = actId,
                )
                logTestTarget = null
            },
            onDismiss = { logTestTarget = null },
        )
    }

    safetyWarningTest?.let { card ->
        AlertDialog(
            onDismissRequest = { safetyWarningTest = null },
            title = { Text("Chassis Safety Warning") },
            text = {
                Text(
                    card.safetyGate.warningMessage
                        ?: "High-impact test flagged during ${state.mismatchState.name}. Swap to low-impact MAF 5 km or shift +4 days.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.scheduleFitnessTest(FitnessTestType.MAF_5K)
                        safetyWarningTest = null
                    },
                ) { Text("Swap to MAF 5 km") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            viewModel.scheduleFitnessTest(card.testType, LocalDate.now().plusDays(4))
                            safetyWarningTest = null
                        },
                    ) { Text("Shift +4d") }
                    TextButton(
                        onClick = {
                            viewModel.scheduleFitnessTest(card.testType)
                            safetyWarningTest = null
                        },
                    ) { Text("Schedule Anyway") }
                }
            },
        )
    }

    exportPlan?.let { plan ->
        FitWorkoutExportSheet(
            plan = plan,
            lthrBpm = state.profile?.lthrBpm,
            maxHrBpm = state.profile?.maxHrBpm,
            onDismiss = { exportPlan = null },
        )
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Personal Bests & Tests") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (selectedTab == 0) {
                        TextButton(
                            onClick = { showManualPbSheet = true },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Log PB")
                        }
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
                .padding(innerPadding),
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
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    colors = segColors,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Personal Bests", style = MaterialTheme.typography.labelLarge) }
                SegmentedButton(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    colors = segColors,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Fitness Tests", style = MaterialTheme.typography.labelLarge) }
            }

            val pbListState = androidx.compose.foundation.lazy.rememberLazyListState()
            val testsListState = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyColumn(
                state = if (selectedTab == 0) pbListState else testsListState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("records_tests_lazy_column"),
                contentPadding = PaddingValues(
                    horizontal = StrideSyncDimens.screenHorizontalPadding,
                    vertical = StrideSyncDimens.spaceSm,
                ),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
            ) {
                if (selectedTab == 0) {
                if (state.pendingCandidates.isNotEmpty()) {
                    items(state.pendingCandidates, key = { "cand-${it.id}" }) { cand ->
                        PendingPbCandidateBanner(
                            candidate = cand,
                            unitSystem = state.unitSystem,
                            onAccept = { viewModel.acceptCandidatePb(cand) },
                            onIgnore = { viewModel.ignoreCandidatePb(cand) },
                            onKeepTrainingOnly = { viewModel.keepCandidateAsTrainingBest(cand) },
                        )
                    }
                }

                item(key = "lifetime_heroes_header") {
                    SectionHeader(title = "Lifetime Milestones")
                }

                item(key = "lifetime_heroes_grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm)) {
                        state.lifetimeHeroes.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                            ) {
                                pair.forEach { hero ->
                                    LifetimeHeroCard(
                                        hero = hero,
                                        onClick = { historySelection = hero.key to null },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                item(key = "distance_pbs_header") {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Distance PBs (400m–Marathon)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        TextButton(
                            onClick = { showManualPbSheet = true },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("+ Custom / Legacy") }
                    }
                }

                items(
                    state.distancePbs,
                    key = { "${it.key.name}-${it.customDistanceM?.roundToInt() ?: 0}" },
                ) { card ->
                    DistancePbCard(
                        card = card,
                        unitSystem = state.unitSystem,
                        onClick = { historySelection = card.key to card.customDistanceM },
                    )
                }
            } else {
                item(key = "tests_header") {
                    SectionHeader(title = "9-Test Fitness Battery")
                }

                items(state.fitnessTests, key = { it.testType.name }) { card ->
                    FitnessTestCard(
                        card = card,
                        allResultsForType = state.allTestResults.filter { it.testType == card.testType.name },
                        unitSystem = state.unitSystem,
                        onRunLive = { onOpenTestRunner(card.testType.name) },
                        onSchedule = {
                            if (!card.safetyGate.allowedWithoutWarning) {
                                safetyWarningTest = card
                            } else {
                                viewModel.scheduleFitnessTest(card.testType)
                            }
                        },
                        onPush = { viewModel.pushTestWorkout(card.testType) },
                        onLogOrImport = { logTestTarget = card.testType },
                        onDeleteResult = viewModel::deleteTestResult,
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingPbCandidateBanner(
    candidate: PersonalRecordEntity,
    unitSystem: UnitSystem,
    onAccept: () -> Unit,
    onIgnore: () -> Unit,
    onKeepTrainingOnly: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val valueFormatted = RecordsAndTestsViewModel.formatRecordValue(
        key = candidate.recordKey,
        valueNumeric = candidate.valueNumeric,
        unitSystem = unitSystem,
    )
    StrideSyncCard(
        containerColor = colors.subtleTint(colors.statusCaution),
        borderColor = colors.statusCaution,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StrideSyncPill(
                    text = "NEW PB?",
                    accentColor = colors.statusCaution,
                    leadingIcon = { Icon(Icons.Rounded.EmojiEvents, contentDescription = null, tint = colors.statusCaution, modifier = Modifier.size(14.dp)) },
                )
                if (candidate.isGpsSuspect) {
                    StrideSyncPill(
                        text = "GPS Glitch Suspect",
                        accentColor = colors.statusAlert,
                        leadingIcon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = colors.statusAlert, modifier = Modifier.size(14.dp)) },
                    )
                }
            }
            Text(candidate.dateLabel, style = MaterialTheme.typography.labelSmall.tnum(), color = colors.textSecondary)
        }

        Text(
            text = "${RecordsAndTestsViewModel.recordKeyDisplayName(candidate.recordKey)}: $valueFormatted",
            style = MaterialTheme.typography.titleLarge.tnum(),
            color = colors.textPrimary,
        )
        Text(
            text = if (candidate.isGpsSuspect) {
                "Pace spike exceeds plausible human threshold; verify before confirming."
            } else {
                "Detected from synced .FIT segment. Confirmed PBs are never overwritten silently."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Button(
                onClick = onAccept,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.statusCaution,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Accept PB") }

            OutlinedButton(
                onClick = onIgnore,
                modifier = Modifier
                    .heightIn(min = StrideSyncDimens.minTouchTarget)
                    .testTag("cand_ignore_${candidate.id}"),
            ) { Text("Ignore GPS Glitch") }

            OutlinedButton(
                onClick = onKeepTrainingOnly,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Keep as Training Best Only") }
        }
    }
}

@Composable
private fun LifetimeHeroCard(
    hero: LifetimeHeroUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    StrideSyncCard(
        modifier = modifier.heightIn(min = 124.dp),
        onClick = onClick,
        containerColor = colors.surfaceElevated,
    ) {
        Text(hero.title, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        Text(
            text = hero.formattedValue,
            style = MaterialTheme.typography.headlineSmall.tnum(),
            fontWeight = FontWeight.Bold,
            color = if (hero.best != null) colors.enginePrimary else colors.textMuted,
        )
        Text(
            text = hero.best?.let { "${it.dateLabel} · ${it.surface}" } ?: "No record yet",
            style = MaterialTheme.typography.labelSmall.tnum(),
            color = colors.textMuted,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DistancePbCard(
    card: DistancePbCardUi,
    unitSystem: UnitSystem,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val best = card.allTimeBest

    StrideSyncCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(card.label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            if (best != null) {
                val paceSec = if (card.distanceMeters > 0.0) best.valueNumeric / (card.distanceMeters / 1000.0) else 0.0
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = UnitFormatter.formatDuration(best.valueNumeric.roundToInt()),
                        style = MaterialTheme.typography.headlineSmall.tnum(),
                        color = colors.enginePrimary,
                    )
                    if (paceSec > 0.0) {
                        Text(
                            text = UnitFormatter.formatPace(paceSec, unitSystem),
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                Text("--:--", style = MaterialTheme.typography.titleMedium.tnum(), color = colors.textMuted)
            }
        }

        if (best != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val kindLabel = when (best.entryKind) {
                    PersonalRecordEntryKind.OFFICIAL_RACE -> "Official Race" to colors.statusCaution
                    PersonalRecordEntryKind.TRAINING_SEGMENT -> "Training Segment" to colors.enginePrimary
                    PersonalRecordEntryKind.TEST_RESULT -> "Fitness Test" to colors.bucketHighAer
                    PersonalRecordEntryKind.MANUAL -> "Manual" to colors.textSecondary
                }
                StrideSyncPill(text = kindLabel.first, accentColor = kindLabel.second)
                StrideSyncPill(text = best.surface, accentColor = colors.textSecondary)
                StrideSyncPill(
                    text = "${best.dateLabel} (${best.datePrecision.name})",
                    accentColor = colors.textMuted,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val last12Text = card.last12MoBest?.let { b12 ->
                    "Last 12 mo Best: ${UnitFormatter.formatDuration(b12.valueNumeric.roundToInt())} (${b12.dateLabel})"
                } ?: "Last 12 mo Best: --"
                Text(last12Text, style = MaterialTheme.typography.bodySmall.tnum(), color = colors.textSecondary)
                Text(
                    text = "${card.confirmedCount} logged",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = colors.textMuted,
                )
            }

            if (card.officialBest != null && card.trainingBest != null && card.officialBest.id != card.trainingBest.id) {
                Text(
                    text = "Official: ${UnitFormatter.formatDuration(card.officialBest.valueNumeric.roundToInt())} · " +
                        "Training: ${UnitFormatter.formatDuration(card.trainingBest.valueNumeric.roundToInt())}",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = colors.textMuted,
                )
            }
        } else {
            Text(
                text = "Tap to log a historical PB or inspect splits.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FitnessTestCard(
    card: FitnessTestCardUi,
    allResultsForType: List<FitnessTestResultEntity>,
    unitSystem: UnitSystem,
    onRunLive: () -> Unit,
    onSchedule: () -> Unit,
    onPush: () -> Unit,
    onLogOrImport: () -> Unit,
    onDeleteResult: (String) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val latest = card.latestResult
    val hasLiveRunner = card.testType == FitnessTestType.BRONCO || card.testType == FitnessTestType.BEEP_20M

    StrideSyncCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(card.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    if (card.isTrackAHero) {
                        StrideSyncPill(text = "Track A Hero", accentColor = colors.statusReady)
                    }
                }
                Text(
                    text = "Retest every ${card.testType.retestIntervalWeeks.first}–${card.testType.retestIntervalWeeks.last} wks · " +
                        "Chassis ${String.format(Locale.US, "%.2fx", card.testType.chassisMultiplier)}",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = colors.textMuted,
                )
            }
        }

        Text(card.protocolSummary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)

        if (latest != null) {
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.surfaceElevated,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatTestHeadlineScore(card.testType, latest, unitSystem),
                            style = MaterialTheme.typography.titleMedium.tnum(),
                            color = colors.enginePrimary,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = latest.performedLocalDate,
                                style = MaterialTheme.typography.labelSmall.tnum(),
                                color = colors.textMuted,
                            )
                            IconButton(
                                onClick = { onDeleteResult(latest.id) },
                                modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete latest test", tint = colors.textMuted)
                            }
                        }
                    }

                    latest.turnAdjustedSpeedMps?.let { spd ->
                        val adjPace = 1000.0 / spd
                        Text(
                            text = String.format(
                                Locale.US,
                                "Turn-adjusted speed: %.2f m/s (%s)",
                                spd,
                                UnitFormatter.formatPace(adjPace, unitSystem),
                            ),
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.textPrimary,
                        )
                    }
                    latest.estimatedVdot?.let { vdot ->
                        Text(
                            text = String.format(Locale.US, "Estimated VDOT: %.1f", vdot),
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.statusReady,
                        )
                    } ?: latest.estimatedVo2max?.let { vo2 ->
                        Text(
                            text = String.format(Locale.US, "Estimated VO2max: %.1f mL/kg/min", vo2),
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.statusReady,
                        )
                    }
                    card.deltaSummary?.let { d ->
                        Text(d, style = MaterialTheme.typography.labelSmall.tnum(), color = colors.textSecondary)
                    }

                    if (card.testType == FitnessTestType.BRONCO) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (latest.noiseFlag) {
                                StrideSyncPill(text = "Noise Flag (< 2.4% change)", accentColor = colors.statusCaution)
                            } else if (allResultsForType.size >= 2) {
                                StrideSyncPill(text = "Meaningful Change (>= 2.4%)", accentColor = colors.statusReady)
                            }
                        }
                    }
                }
            }
        } else {
            Text("No attempts logged yet.", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }

        if (!card.safetyGate.allowedWithoutWarning) {
            StrideSyncPill(
                text = "Chassis Gate: swap to MAF 5 km or +4d",
                accentColor = colors.chassisSecondary,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (hasLiveRunner) {
                Button(
                    onClick = onRunLive,
                    modifier = Modifier
                        .heightIn(min = StrideSyncDimens.minTouchTarget)
                        .testTag("run_live_${card.testType.name}"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (card.testType == FitnessTestType.BRONCO) "15-Tap Timer" else "Audio Console")
                }
            }

            OutlinedButton(
                onClick = onSchedule,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Schedule Test")
            }

            OutlinedButton(
                onClick = onPush,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Push / .FIT") }

            OutlinedButton(
                onClick = onLogOrImport,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Log / Import")
            }
        }
    }
}

private fun formatTestHeadlineScore(
    type: FitnessTestType,
    res: FitnessTestResultEntity,
    units: UnitSystem,
): String = when (type) {
    FitnessTestType.BRONCO -> res.finishTimeS?.let { UnitFormatter.formatDuration(it.roundToInt()) } ?: "--"
    FitnessTestType.COOPER_12M -> res.distanceM?.let { UnitFormatter.formatDistance(it, units) } ?: "--"
    FitnessTestType.BEEP_20M -> "Level ${res.beepLevel ?: 1}.${res.beepShuttle ?: 1} (${(res.distanceM ?: 0.0).roundToInt()} m)"
    FitnessTestType.MAF_5K -> {
        val t = res.finishTimeS
        val hr = res.avgHrBpm?.roundToInt()
        if (t != null) "${UnitFormatter.formatDuration(t.roundToInt())}${hr?.let { " @ $it bpm" } ?: ""}" else "--"
    }
    else -> res.finishTimeS?.let { UnitFormatter.formatDuration(it.roundToInt()) } ?: "--"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ManualPbModalSheet(
    onSave: (
        key: PersonalRecordKey,
        customDistanceM: Double?,
        valueNumeric: Double,
        precision: DbDatePrecision,
        year: Int,
        month: Int?,
        day: Int?,
        entryKind: PersonalRecordEntryKind,
        surface: String,
        eventName: String?,
        notes: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    var selectedKey by remember { mutableStateOf(PersonalRecordKey.D_5K) }
    var customDistKmText by remember { mutableStateOf("8.0") }
    var valueText by remember { mutableStateOf("21:30") }
    var precision by remember { mutableStateOf(DbDatePrecision.EXACT) }
    val today = remember { LocalDate.now() }
    var yearText by remember { mutableStateOf(today.year.toString()) }
    var monthText by remember { mutableStateOf(today.monthValue.toString()) }
    var dayText by remember { mutableStateOf(today.dayOfMonth.toString()) }
    var entryKind by remember { mutableStateOf(PersonalRecordEntryKind.OFFICIAL_RACE) }
    var surface by remember { mutableStateOf("ROAD") }
    var eventName by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val isLifetime = RecordsAndTestsViewModel.isLifetimeKey(selectedKey)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Log Personal Best / Milestone", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                (RecordsAndTestsViewModel.STANDARD_DISTANCE_KEYS + PersonalRecordKey.CUSTOM + RecordsAndTestsViewModel.LIFETIME_KEYS).forEach { key ->
                    FilterChip(
                        selected = selectedKey == key,
                        onClick = {
                            selectedKey = key
                            valueText = when (key) {
                                PersonalRecordKey.MAX_DIST_M -> "25.0"
                                PersonalRecordKey.MAX_DUR_S -> "2:10:00"
                                PersonalRecordKey.MAX_ELEV_M -> "1200"
                                PersonalRecordKey.MAX_7D_KM -> "75.0"
                                else -> "21:30"
                            }
                        },
                        label = { Text(RecordsAndTestsViewModel.recordKeyDisplayName(key)) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            if (selectedKey == PersonalRecordKey.CUSTOM) {
                OutlinedTextField(
                    value = customDistKmText,
                    onValueChange = { customDistKmText = it },
                    label = { Text("Custom Distance (km)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val valueLabel = when (selectedKey) {
                PersonalRecordKey.MAX_DIST_M -> "Distance (km)"
                PersonalRecordKey.MAX_ELEV_M -> "Elevation Gain (m)"
                PersonalRecordKey.MAX_7D_KM -> "7-Day Volume (km)"
                else -> "Time (mm:ss or h:mm:ss)"
            }
            OutlinedTextField(
                value = valueText,
                onValueChange = { valueText = it },
                label = { Text(valueLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Partial Date Picker (EXACT / MONTH / YEAR)
            Text("Date Precision", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                DbDatePrecision.entries.forEachIndexed { idx, prec ->
                    SegmentedButton(
                        selected = precision == prec,
                        onClick = { precision = prec },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = DbDatePrecision.entries.size),
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text(prec.name) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = yearText,
                    onValueChange = { yearText = it },
                    label = { Text("Year") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                if (precision != DbDatePrecision.YEAR) {
                    OutlinedTextField(
                        value = monthText,
                        onValueChange = { monthText = it },
                        label = { Text("Month") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (precision == DbDatePrecision.EXACT) {
                    OutlinedTextField(
                        value = dayText,
                        onValueChange = { dayText = it },
                        label = { Text("Day") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Text(
                text = if (precision == DbDatePrecision.YEAR) {
                    "YEAR precision entries appear in All-Time Best only and never count toward Last 12 mo Best."
                } else {
                    "Eligible for Last 12 mo Best if within 365 days."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    PersonalRecordEntryKind.OFFICIAL_RACE to "Official Race",
                    PersonalRecordEntryKind.TRAINING_SEGMENT to "Training Segment",
                    PersonalRecordEntryKind.MANUAL to "Manual",
                ).forEach { (k, label) ->
                    FilterChip(
                        selected = entryKind == k,
                        onClick = { entryKind = k },
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf("ROAD", "TRACK", "TRAIL", "TREADMILL").forEach { s ->
                    FilterChip(
                        selected = surface == s,
                        onClick = { surface = s },
                        label = { Text(s) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            OutlinedTextField(
                value = eventName,
                onValueChange = { eventName = it },
                label = { Text("Event or Route Name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            errorMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert) }

            Button(
                onClick = {
                    val yr = yearText.toIntOrNull()?.takeIf { it in 1950..2100 }
                    if (yr == null) {
                        errorMsg = "Enter a valid year."
                        return@Button
                    }
                    val mo = if (precision == DbDatePrecision.YEAR) null else monthText.toIntOrNull()?.coerceIn(1, 12)
                    val dy = if (precision == DbDatePrecision.EXACT) dayText.toIntOrNull()?.coerceIn(1, 31) else null

                    val numericVal = when (selectedKey) {
                        PersonalRecordKey.MAX_DIST_M -> valueText.toDoubleOrNull()?.let { it * 1000.0 }
                        PersonalRecordKey.MAX_ELEV_M, PersonalRecordKey.MAX_7D_KM -> valueText.toDoubleOrNull()
                        else -> parseDurationOrSeconds(valueText)
                    }
                    if (numericVal == null || numericVal <= 0.0) {
                        errorMsg = if (isLifetime) "Enter a positive numeric value." else "Enter time as mm:ss, h:mm:ss, or seconds."
                        return@Button
                    }
                    val customDistM = if (selectedKey == PersonalRecordKey.CUSTOM) {
                        (customDistKmText.toDoubleOrNull() ?: 0.0) * 1000.0
                    } else null
                    if (selectedKey == PersonalRecordKey.CUSTOM && (customDistM == null || customDistM < 100.0)) {
                        errorMsg = "Enter custom distance in km."
                        return@Button
                    }

                    onSave(selectedKey, customDistM, numericVal, precision, yr, mo, dy, entryKind, surface, eventName, null)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Save Confirmed PB") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LogOrImportTestModalSheet(
    testType: FitnessTestType,
    recentActivities: List<ActivityEntity>,
    unitSystem: UnitSystem,
    onSave: (
        dateIso: String,
        finishTimeS: Double?,
        distanceM: Double?,
        beepLevel: Int?,
        beepShuttle: Int?,
        avgHrBpm: Double?,
        surface: String,
        notes: String?,
        linkedActivityId: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    var dateIso by remember { mutableStateOf(LocalDate.now().toString()) }
    var timeText by remember { mutableStateOf(if (testType == FitnessTestType.BRONCO) "5:00" else "21:30") }
    var distanceText by remember { mutableStateOf("2450") }
    var levelText by remember { mutableStateOf("10") }
    var shuttleText by remember { mutableStateOf("4") }
    var avgHrText by remember { mutableStateOf("") }
    var surface by remember { mutableStateOf("TRACK") }
    var notes by remember { mutableStateOf("") }
    var linkedActId by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Log / Import ${PlanViewModel.testDisplayName(testType)}", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)

            if (recentActivities.isNotEmpty()) {
                Text("Import from Recent .FIT Activity (optional)", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    recentActivities.take(4).forEach { act ->
                        val selected = linkedActId == act.id
                        FilterChip(
                            selected = selected,
                            onClick = {
                                linkedActId = act.id
                                dateIso = act.localDate
                                timeText = UnitFormatter.formatDuration(act.durationActiveS)
                                distanceText = act.distanceM.roundToInt().toString()
                                avgHrText = act.avgHr?.roundToInt()?.toString().orEmpty()
                            },
                            label = { Text("${act.localDate} · ${UnitFormatter.formatDistance(act.distanceM, unitSystem)}") },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        )
                    }
                }
            }

            OutlinedTextField(
                value = dateIso,
                onValueChange = { dateIso = it },
                label = { Text("Date (YYYY-MM-DD)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            when (testType) {
                FitnessTestType.COOPER_12M -> {
                    OutlinedTextField(
                        value = distanceText,
                        onValueChange = { distanceText = it },
                        label = { Text("Distance in 12:00 (meters)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FitnessTestType.BEEP_20M -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = levelText,
                            onValueChange = { levelText = it },
                            label = { Text("Level (1–21)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = shuttleText,
                            onValueChange = { shuttleText = it },
                            label = { Text("Shuttle") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                else -> {
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = { timeText = it },
                        label = { Text("Finish Time (mm:ss or seconds)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            OutlinedTextField(
                value = avgHrText,
                onValueChange = { avgHrText = it },
                label = { Text("Avg HR (bpm, optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf("TRACK", "ROAD", "TURF", "TREADMILL").forEach { s ->
                    FilterChip(
                        selected = surface == s,
                        onClick = { surface = s },
                        label = { Text(s) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            errorMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert) }

            Button(
                onClick = {
                    val finishS = if (testType != FitnessTestType.COOPER_12M && testType != FitnessTestType.BEEP_20M) {
                        parseDurationOrSeconds(timeText)
                    } else null
                    val distM = if (testType == FitnessTestType.COOPER_12M) {
                        distanceText.toDoubleOrNull()
                    } else null
                    val lvl = if (testType == FitnessTestType.BEEP_20M) levelText.toIntOrNull()?.coerceIn(1, 21) else null
                    val sh = if (testType == FitnessTestType.BEEP_20M) shuttleText.toIntOrNull()?.coerceAtLeast(1) else null

                    if (testType == FitnessTestType.COOPER_12M && (distM == null || distM < 500.0)) {
                        errorMsg = "Enter valid Cooper distance in meters."
                        return@Button
                    }
                    if (testType != FitnessTestType.COOPER_12M && testType != FitnessTestType.BEEP_20M && (finishS == null || finishS <= 5.0)) {
                        errorMsg = "Enter valid time (mm:ss or seconds)."
                        return@Button
                    }
                    onSave(dateIso, finishS, distM, lvl, sh, avgHrText.toDoubleOrNull(), surface, notes, linkedActId)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Test Result")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun parseDurationOrSeconds(raw: String): Double? {
    val trimmed = raw.trim()
    val plain = trimmed.toDoubleOrNull()
    if (plain != null) return plain
    val parts = trimmed.split(":").mapNotNull { it.toDoubleOrNull() }
    return when (parts.size) {
        2 -> parts[0] * 60.0 + parts[1]
        3 -> parts[0] * 3600.0 + parts[1] * 60.0 + parts[2]
        else -> null
    }
}
