package nz.stridesync.ui.today

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nz.stridesync.AppContainer
import nz.stridesync.sync.WorkoutPushOutcome
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.CanonicalWorkoutStep
import nz.stridesync.engine.coach.StepEndCondition
import nz.stridesync.engine.coach.StepTargetType
import nz.stridesync.engine.coach.WorkoutStepType
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.ui.components.AccessibleActionChip
import nz.stridesync.ui.components.FitWorkoutExportSheet
import nz.stridesync.ui.components.FlashcardCarousel
import nz.stridesync.ui.components.SectionHeader
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    snackbarHostState: SnackbarHostState,
    onOpenPlan: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenWorkoutDetail: (String) -> Unit,
    onOpenPivotSheet: (String) -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
    onOpenFlashcardModal: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val trackALoadExpanded by viewModel.trackALoadExpanded.collectAsStateWithLifecycle()
    var exportSheetPlan by remember { mutableStateOf<CanonicalWorkoutPlan?>(null) }
    var logDialogSession by remember { mutableStateOf<PlannedWorkoutEntity?>(null) }
    var showUnplannedLogDialog by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshTodayDate()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TodayEvent.ShowUndoSnackbar -> {
                    val res = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        event.undoAction()
                    }
                }
                is TodayEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
                is TodayEvent.OpenFitExportSheet -> {
                    exportSheetPlan = event.plan
                }
            }
        }
    }

    exportSheetPlan?.let { plan ->
        FitWorkoutExportSheet(
            plan = plan,
            lthrBpm = state.profile?.lthrBpm,
            maxHrBpm = state.profile?.maxHrBpm,
            onDismiss = { exportSheetPlan = null },
        )
    }

    if (logDialogSession != null || showUnplannedLogDialog) {
        val target = logDialogSession
        LogRunDialog(
            plannedWorkout = target,
            unitSystem = state.unitSystem,
            onSave = { title, sportKey, durationMin, distanceKm, rpe ->
                viewModel.logManualRun(
                    title = title,
                    sportKey = sportKey,
                    durationMinutes = durationMin,
                    distanceKm = distanceKm,
                    rpe1To10 = rpe,
                    plannedWorkoutId = target?.id,
                )
                logDialogSession = null
                showUnplannedLogDialog = false
            },
            onDismiss = {
                logDialogSession = null
                showUnplannedLogDialog = false
            },
        )
    }

    val isTrackA = state.personaTrack == PersonaTrack.ENGINE_BUILDER

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(StrideSyncTheme.colors.background),
        contentPadding = PaddingValues(
            horizontal = StrideSyncDimens.screenHorizontalPadding,
            vertical = StrideSyncDimens.spaceMd,
        ),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
    ) {
        // Slot 0: Conditional Guardrail Banners
        item(key = "guardrails") {
            GuardrailBannersSlot(
                state = state,
                isTrackA = isTrackA,
                onKeepMaxHr = { viewModel.resolvePendingMaxHr(acceptNew = false) },
                onAcceptMaxHr = { viewModel.resolvePendingMaxHr(acceptNew = true) },
                onApplyPivot = { viewModel.pivotTodaySession() },
                onToggleIllness = viewModel::toggleIllnessInjuryFlag,
            )
        }

        // Slot 1: Hero Verdict Card
        item(key = "hero_verdict") {
            if (isTrackA) {
                TrackAHeroVerdictCard(
                    state = state,
                    expanded = trackALoadExpanded,
                    onToggleExpanded = viewModel::toggleTrackALoadExpanded,
                    onToggleIllness = viewModel::toggleIllnessInjuryFlag,
                )
            } else {
                TrackBHeroVerdictCard(
                    state = state,
                    onToggleIllness = viewModel::toggleIllnessInjuryFlag,
                )
            }
        }

        // Post-Run Latest Run Card (if an activity landed within 6 hours)
        state.latestRecentActivity?.let { recentAct ->
            item(key = "latest_run_${recentAct.id}") {
                LatestRunDebriefCard(
                    activity = recentAct,
                    unitSystem = state.unitSystem,
                    onClick = { onOpenActivityDebrief(recentAct.id) },
                )
            }
        }

        // Slot 2: Today's Session Card
        item(key = "today_session") {
            TodaySessionCard(
                state = state,
                isTrackA = isTrackA,
                onOpenDetail = {
                    state.todaySession?.let { onOpenWorkoutDetail(it.id) }
                },
                onPush = viewModel::pushTodaySession,
                onExportFit = viewModel::exportTodaySessionFit,
                onPivot = {
                    state.todaySession?.let { onOpenPivotSheet(it.id) } ?: viewModel.pivotTodaySession()
                },
                onSkip = viewModel::skipTodaySession,
                onLogSession = {
                    val active = state.todaySession
                    if (active != null) {
                        logDialogSession = active
                    } else {
                        showUnplannedLogDialog = true
                    }
                },
                onOpenPlan = onOpenPlan,
            )
        }

        // Slot 3: Mini Race Countdown Strip
        item(key = "mini_race_countdown") {
            MiniRaceCountdownStrip(
                state = state,
                isTrackA = isTrackA,
                onClick = onOpenPlan,
            )
        }

        // Slot 4: Visual Teaser
        item(key = "visual_teaser") {
            VisualTeaserCard(
                state = state,
                isTrackA = isTrackA,
                onClick = onOpenInsights,
            )
        }

        // Slot 5: Flashcard Carousel (two-sided flip deck)
        if (state.orderedFlashcards.isNotEmpty()) {
            item(key = "flashcard_carousel") {
                FlashcardCarousel(
                    cards = state.orderedFlashcards,
                    onPrimaryAction = { card ->
                        when (card.category) {
                            nz.stridesync.core.database.InsightCategory.MISMATCH,
                            nz.stridesync.core.database.InsightCategory.PIVOT,
                            -> state.todaySession?.let { onOpenPivotSheet(it.id) } ?: viewModel.pivotTodaySession()
                            nz.stridesync.core.database.InsightCategory.MAF,
                            nz.stridesync.core.database.InsightCategory.DECOUPLING,
                            nz.stridesync.core.database.InsightCategory.DYNAMICS,
                            -> onOpenInsights()
                            nz.stridesync.core.database.InsightCategory.MYTH -> onOpenFlashcardModal(card.id)
                        }
                    },
                    onDismiss = viewModel::dismissFlashcard,
                )
            }
        }

        // Slot 6: Rolling Queue Preview
        item(key = "rolling_queue") {
            RollingQueuePreviewCard(
                state = state,
                isTrackA = isTrackA,
                onMoveUp = { id -> viewModel.moveQueueSession(id, -1) },
                onMoveDown = { id -> viewModel.moveQueueSession(id, 1) },
                onOpenWorkout = onOpenWorkoutDetail,
                onOpenPlan = onOpenPlan,
            )
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuardrailBannersSlot(
    state: TodayUiState,
    isTrackA: Boolean,
    onKeepMaxHr: () -> Unit,
    onAcceptMaxHr: () -> Unit,
    onApplyPivot: () -> Unit,
    onToggleIllness: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val hasAny = state.pendingMaxHrBpm != null ||
        state.mismatchState != MismatchState.GREEN_BOTH ||
        state.illnessInjuryManual ||
        state.baselineConfidence == BaselineConfidence.LOW

    if (!hasAny) return

    Column(verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm)) {
        // 1. Pending Max HR Spike Guardrail (+5 bpm)
        state.pendingMaxHrBpm?.let { pendingMax ->
            val currentMax = state.currentMaxHrBpm
            val delta = currentMax?.let { pendingMax - it }
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                color = colors.subtleTint(colors.statusCaution),
                border = BorderStroke(1.2.dp, colors.statusCaution.copy(alpha = 0.75f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(StrideSyncDimens.spaceMd),
                    verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = colors.statusCaution)
                        Text(
                            text = if (isTrackA) {
                                "New higher Max HR ($pendingMax bpm) detected on a recent run."
                            } else {
                                val deltaText = delta?.let { " (+$it)" } ?: ""
                                "Pending Max HR spike: ${currentMax ?: "--"} -> $pendingMax bpm$deltaText"
                            },
                            style = MaterialTheme.typography.bodyMedium.tnum(),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    ) {
                        AccessibleActionChip(
                            onClick = onKeepMaxHr,
                            accentColor = colors.textSecondary,
                        ) {
                            Text(
                                text = "Keep ${currentMax ?: "Current"}",
                                style = MaterialTheme.typography.labelLarge.tnum(),
                                color = colors.textPrimary,
                            )
                        }
                        AccessibleActionChip(
                            onClick = onAcceptMaxHr,
                            accentColor = colors.statusCaution,
                            selected = true,
                        ) {
                            Text(
                                text = "Accept $pendingMax bpm",
                                style = MaterialTheme.typography.labelLarge.tnum(),
                                color = colors.statusCaution,
                            )
                        }
                    }
                }
            }
        }

        // 2. Illness / Injury Guardrail
        if (state.illnessInjuryManual) {
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                color = colors.subtleTint(colors.statusAlert),
                border = BorderStroke(1.2.dp, colors.statusAlert.copy(alpha = 0.75f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(StrideSyncDimens.spaceMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Healing, contentDescription = null, tint = colors.statusAlert)
                        Text(
                            text = if (isTrackA) {
                                "Rest mode active while recovering."
                            } else {
                                "Illness/injury flag active — quality deferred."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                    }
                    AccessibleActionChip(
                        onClick = onToggleIllness,
                        accentColor = colors.statusAlert,
                    ) {
                        Text("Clear", style = MaterialTheme.typography.labelLarge, color = colors.statusAlert)
                    }
                }
            }
        }

        // 3. Mismatch Guardrail (CHASSIS_BOTTLENECK / ENGINE_BOTTLENECK / BOTH_OVERREACHED)
        if (state.mismatchState != MismatchState.GREEN_BOTH) {
            val accent = if (state.mismatchState == MismatchState.BOTH_OVERREACHED) {
                colors.statusAlert
            } else {
                colors.chassisSecondary
            }
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                color = colors.subtleTint(accent),
                border = BorderStroke(1.2.dp, accent.copy(alpha = 0.75f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(StrideSyncDimens.spaceMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent)
                        Text(
                            text = if (isTrackA) {
                                when (state.mismatchState) {
                                    MismatchState.CHASSIS_BOTTLENECK ->
                                        "Legs feel heavier than cardio — swap impact for flat or cross-train."
                                    MismatchState.BOTH_OVERREACHED ->
                                        "Both lungs and legs are tired — take a rest or easy walk."
                                    else -> "Cardio fatigue elevated — keep today short and easy."
                                }
                            } else {
                                "${state.mismatchState.name}: Eng ${UnitFormatter.formatSignedDelta(state.engineTsb, decimals = 1)} · Cha ${UnitFormatter.formatSignedDelta(state.chassisTsb, decimals = 1)}"
                            },
                            style = MaterialTheme.typography.bodyMedium.tnum(),
                            color = colors.textPrimary,
                        )
                    }
                    AccessibleActionChip(
                        onClick = onApplyPivot,
                        accentColor = accent,
                    ) {
                        Text("Pivot", style = MaterialTheme.typography.labelLarge, color = accent)
                    }
                }
            }
        }

        // 4. LOW Baseline Gate (< 14 days)
        if (state.baselineConfidence == BaselineConfidence.LOW) {
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.surfaceElevated,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (isTrackA) {
                            "Baseline building (< 14 days) — recommendations will sharpen as you log runs."
                        } else {
                            "LOW baseline (< 14d history) — ACWR gated until CTL >= 15.0."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackAHeroVerdictCard(
    state: TodayUiState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleIllness: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val (verdictAccent, verdictIcon) = when (state.trafficVerdict) {
        TrafficVerdict.GO -> colors.statusReady to Icons.Rounded.CheckCircle
        TrafficVerdict.STEADY -> colors.enginePrimary to Icons.Rounded.Favorite
        TrafficVerdict.EASY -> colors.statusCaution to Icons.Rounded.Warning
        TrafficVerdict.REST -> colors.statusAlert to Icons.Rounded.ErrorOutline
    }

    StrideSyncCard {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceXs),
        ) {
            Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                StrideSyncPill(
                    text = state.trafficVerdict.name,
                    accentColor = verdictAccent,
                    leadingIcon = {
                        Icon(
                            imageVector = verdictIcon,
                            contentDescription = null,
                            tint = verdictAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
            TextButton(
                onClick = onToggleIllness,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Text(
                    text = if (state.illnessInjuryManual) "Illness: On" else "Log Illness",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.illnessInjuryManual) colors.statusAlert else colors.textMuted,
                    softWrap = false,
                )
            }
        }

        Text(
            text = state.trafficHeadline,
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary,
        )
        Text(
            text = state.trackAVerdictSentence,
            style = MaterialTheme.typography.bodyMedium.tnum(),
            color = colors.textSecondary,
        )

        TextButton(
            onClick = onToggleExpanded,
            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        ) {
            Text(
                text = if (expanded) "Hide full load numbers" else "Show full load numbers",
                style = MaterialTheme.typography.labelMedium,
                color = colors.enginePrimary,
            )
        }

        if (expanded) {
            HorizontalDivider(color = colors.outlineSubtle)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                MetricMiniBlock("Engine CTL", String.format(Locale.US, "%.1f", state.engineCtl), colors.enginePrimary)
                MetricMiniBlock("Chassis CTL", String.format(Locale.US, "%.1f", state.chassisCtl), colors.chassisSecondary)
                MetricMiniBlock("Engine Form", UnitFormatter.formatSignedDelta(state.engineTsb, decimals = 1), colors.enginePrimary)
                MetricMiniBlock("Chassis Form", UnitFormatter.formatSignedDelta(state.chassisTsb, decimals = 1), colors.chassisSecondary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackBHeroVerdictCard(
    state: TodayUiState,
    onToggleIllness: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val readinessAccent = when (state.readinessBand) {
        WellnessReadinessBand.READY -> colors.statusReady
        WellnessReadinessBand.CAUTION -> colors.statusCaution
        WellnessReadinessBand.REST -> colors.statusAlert
    }

    StrideSyncCard {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceXs),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceXs),
                modifier = Modifier.align(Alignment.CenterVertically),
            ) {
                StrideSyncPill(
                    text = if (state.readinessScore != null) {
                        "READINESS ${state.readinessScore} · ${state.readinessBand.name}"
                    } else {
                        "READINESS · ${state.readinessBand.name}"
                    },
                    accentColor = readinessAccent,
                )
                if (state.acwrEngine != null) {
                    StrideSyncPill(
                        text = String.format(Locale.US, "ACWR %.2f", state.acwrEngine),
                        accentColor = if (state.acwrEngine >= 1.35) colors.statusCaution else colors.textSecondary,
                    )
                }
            }
            TextButton(
                onClick = onToggleIllness,
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Text(
                    text = if (state.illnessInjuryManual) "Illness: On" else "Illness",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.illnessInjuryManual) colors.statusAlert else colors.textMuted,
                    softWrap = false,
                )
            }
        }

        // Dual Engine (solid blue) vs Chassis (dashed orange) Form Pills
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
        ) {
            StrideSyncPill(
                text = "Engine Form: ${UnitFormatter.formatSignedDelta(state.engineTsb, decimals = 1)}",
                accentColor = colors.enginePrimary,
                dashedBorder = false,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = colors.enginePrimary,
                        modifier = Modifier.size(14.dp),
                    )
                },
            )
            StrideSyncPill(
                text = "Chassis Form: ${UnitFormatter.formatSignedDelta(state.chassisTsb, decimals = 1)}",
                accentColor = colors.chassisSecondary,
                dashedBorder = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = colors.chassisSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                },
            )
        }

        Text(
            text = state.trackBVerdictSentence,
            style = MaterialTheme.typography.bodyMedium.tnum(),
            color = colors.textPrimary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LatestRunDebriefCard(
    activity: ActivityEntity,
    unitSystem: UnitSystem,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val decoupling = activity.decouplingPct
    val decAccent = when {
        decoupling == null -> colors.textMuted
        decoupling <= 5.0 -> colors.statusReady
        decoupling <= 8.0 -> colors.statusCaution
        else -> colors.statusAlert
    }

    StrideSyncCard(
        containerColor = colors.surfaceElevated,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Latest Run Debrief (within 6h)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = colors.enginePrimary,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open run debrief",
                tint = colors.textSecondary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "${UnitFormatter.formatDuration(activity.durationActiveS)} · ${UnitFormatter.formatDistance(activity.distanceM, unitSystem)}",
                style = MaterialTheme.typography.titleMedium.tnum(),
                color = colors.textPrimary,
            )
            if (activity.efficiencyFactor != null) {
                Text(
                    text = String.format(Locale.US, "EF %.2f", activity.efficiencyFactor),
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.enginePrimary,
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
        ) {
            if (decoupling != null) {
                StrideSyncPill(
                    text = String.format(Locale.US, "Decoupling %.1f%%", decoupling),
                    accentColor = decAccent,
                )
            }
            if (activity.heatConfounder) {
                StrideSyncPill(
                    text = "Heat ${activity.avgTempC?.roundToInt() ?: 22}°C",
                    accentColor = colors.statusCaution,
                    leadingIcon = {
                        Icon(Icons.Rounded.WbSunny, contentDescription = null, tint = colors.statusCaution, modifier = Modifier.size(14.dp))
                    },
                )
            }
            if (activity.formCollapseFlag) {
                StrideSyncPill(
                    text = "Form Collapse",
                    accentColor = colors.statusAlert,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodaySessionCard(
    state: TodayUiState,
    isTrackA: Boolean,
    onOpenDetail: () -> Unit,
    onPush: () -> Unit,
    onExportFit: () -> Unit,
    onPivot: () -> Unit,
    onSkip: () -> Unit,
    onLogSession: () -> Unit,
    onOpenPlan: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val session = state.todaySession
    val completedToday = state.todayCompletedWorkout

    StrideSyncCard(onClick = if (session != null) onOpenDetail else null) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceXs),
        ) {
            Text(
                text = when {
                    session == null && completedToday != null -> "TODAY · COMPLETED"
                    isTrackA -> "TODAY'S RUN"
                    else -> "TODAY · ${session?.phase?.name ?: "RECOVERY"} · ${state.cycleLabel}"
                },
                style = MaterialTheme.typography.labelSmall.tnum(),
                fontWeight = FontWeight.Bold,
                color = if (session == null && completedToday != null) colors.statusReady else colors.enginePrimary,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            val bucketLabel = when {
                session == null && completedToday != null -> "Completed" to colors.statusReady
                session == null -> "Recovery" to colors.textMuted
                session.targetBucket == "HIGH_AER" -> "High Aerobic" to colors.bucketHighAer
                session.targetBucket == "ANAER" -> "Anaerobic" to colors.bucketAnaer
                isTrackA -> "Feeds: Easy Base" to colors.enginePrimary
                else -> "Low Aerobic" to colors.enginePrimary
            }
            StrideSyncPill(text = bucketLabel.first, accentColor = bucketLabel.second)
        }

        if (session == null) {
            if (completedToday != null) {
                Text(
                    text = completedToday.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Logged for today. Engine and Chassis fitness updated cleanly.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            } else {
                Text(
                    text = "Rest / Flexible Day",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "No queued session remaining for today. Recover well, or log an unplanned run below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                FilledTonalButton(
                    onClick = onLogSession,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.surfaceElevated,
                        contentColor = colors.textPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (completedToday != null) "Log Another Run" else "Log Unplanned Run")
                }
                TextButton(
                    onClick = onOpenPlan,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("View Queue in Plan")
                }
            }
        } else {
            Text(
                text = session.title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )

            if (isTrackA) {
                // Single HR ceiling bar + MAF cue
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.surfaceElevated,
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Target HR Ceiling", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                            Text(
                                text = "<= ${state.singleHrCeilingBpm} bpm (${state.hrZoneTargetLabel})",
                                style = MaterialTheme.typography.labelLarge.tnum(),
                                color = colors.enginePrimary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.outlineSubtle),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.72f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.enginePrimary),
                            )
                        }
                        Text(
                            text = "Take a 30 s walk break if HR drifts > ${state.singleHrCeilingBpm + 5} bpm.",
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.textMuted,
                        )
                    }
                }
            } else {
                // Track B: structured step pills + expected Engine/Chassis Load deltas
                if (state.stepPills.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    ) {
                        state.stepPills.forEach { pill ->
                            Surface(
                                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                                color = colors.surfaceElevated,
                                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                            ) {
                                Text(
                                    text = pill,
                                    style = MaterialTheme.typography.labelMedium.tnum(),
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                Text(
                    text = String.format(
                        Locale.US,
                        "Expected Load: Engine +%d · Chassis +%d",
                        session.expectedEngineLoad.roundToInt(),
                        session.expectedChassisLoad.roundToInt(),
                    ),
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.textSecondary,
                )
            }

            // Action Buttons (Push / Export .FIT / Pivot / Skip)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Button(
                    onClick = onPush,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) {
                    Icon(Icons.Rounded.Watch, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isTrackA) "Push to Watch" else "Push")
                }

                FilledTonalButton(
                    onClick = onExportFit,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.surfaceElevated,
                        contentColor = colors.textPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export .FIT")
                }

                OutlinedButton(
                    onClick = onLogSession,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Done / Log")
                }

                OutlinedButton(
                    onClick = onPivot,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                ) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Pivot")
                }

                TextButton(
                    onClick = onSkip,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("Skip", color = colors.textMuted)
                }
            }
        }
    }
}

@Composable
private fun MiniRaceCountdownStrip(
    state: TodayUiState,
    isTrackA: Boolean,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val race = state.nextRace
    StrideSyncCard(
        containerColor = colors.surfaceElevated,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Flag, contentDescription = null, tint = colors.statusReady)
                if (race != null) {
                    Column {
                        Text(
                            text = if (isTrackA) {
                                "${race.name} · ${state.raceCountdownText} · ${state.racePhaseLabel}"
                            } else {
                                "${race.name} · ${state.raceCountdownText}"
                            },
                            style = MaterialTheme.typography.titleSmall.tnum(),
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!isTrackA) {
                            Text(
                                text = "${state.racePhaseLabel} · ${state.raceTaperTsbTarget}",
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.statusReady,
                            )
                        }
                    }
                } else {
                    Text(
                        text = "General Fitness · Tap to add an A/B/C race in Plan",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open Plan",
                tint = colors.textMuted,
            )
        }
    }
}

@Composable
private fun VisualTeaserCard(
    state: TodayUiState,
    isTrackA: Boolean,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    StrideSyncCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isTrackA) "\"Free Speed\" Aerobic Trend" else "42d Engine vs Chassis & Load Focus",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open Insights",
                tint = colors.textMuted,
            )
        }

        if (!state.hasAnyActivities) {
            Text(
                text = "No activities imported yet — tap here for charts, or import .FIT history / log your first run.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        } else if (isTrackA) {
            Text(
                text = state.mafPaceDeltaCaption,
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = colors.enginePrimary,
            )
            MafSparklineCanvas(
                series = state.loadSeries42d,
                lineColor = colors.enginePrimary,
                gridColor = colors.outlineSubtle,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            )
        } else {
            DualCtlSparklineCanvas(
                series = state.loadSeries42d,
                engineColor = colors.enginePrimary,
                chassisColor = colors.chassisSecondary,
                gridColor = colors.outlineSubtle,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            )
            val total28 = (state.lowAer28d + state.highAer28d + state.anaer28d).coerceAtLeast(1e-6)
            val lowPct = ((state.lowAer28d / total28) * 100.0).roundToInt()
            val highPct = ((state.highAer28d / total28) * 100.0).roundToInt()
            val anaerPct = (100 - lowPct - highPct).coerceAtLeast(0)

            ThreeBucketMiniBar(
                lowFrac = (state.lowAer28d / total28).toFloat(),
                highFrac = (state.highAer28d / total28).toFloat(),
                anaerFrac = (state.anaer28d / total28).toFloat(),
                lowColor = colors.enginePrimary,
                highColor = colors.bucketHighAer,
                anaerColor = colors.bucketAnaer,
                trackColor = colors.surfaceElevated,
            )
            Text(
                text = "28d Focus: Low $lowPct% · High $highPct% · Anaer $anaerPct%",
                style = MaterialTheme.typography.labelMedium.tnum(),
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun MafSparklineCanvas(
    series: List<DailyLoadSeriesEntity>,
    lineColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    val points = remember(series) {
        series.mapNotNull { it.mafPaceSecPerKm }
    }
    val talkBackDesc = remember(points) {
        if (points.size >= 2) {
            "Aerobic pace trend chart with ${points.size} steady samples"
        } else {
            "Aerobic pace trend chart awaiting at least 2 steady runs"
        }
    }
    Canvas(modifier = modifier.semantics { contentDescription = talkBackDesc }) {
        drawLine(
            color = gridColor,
            start = Offset(0f, size.height * 0.5f),
            end = Offset(size.width, size.height * 0.5f),
            strokeWidth = 1.dp.toPx(),
        )
        if (points.size >= 2) {
            val minVal = points.min()
            val maxVal = points.max()
            val span = (maxVal - minVal).coerceAtLeast(5.0)
            val path = Path()
            points.forEachIndexed { idx, pace ->
                val x = (idx.toFloat() / (points.size - 1).toFloat()) * size.width
                // Lower sec/km = faster = higher on chart
                val normY = ((pace - minVal) / span).toFloat()
                val y = (normY * (size.height - 16f)) + 8f
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = lineColor,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun DualCtlSparklineCanvas(
    series: List<DailyLoadSeriesEntity>,
    engineColor: Color,
    chassisColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    val talkBackDesc = remember(series) {
        val latest = series.lastOrNull()
        if (latest != null) {
            "42-day Engine vs Chassis CTL chart: Engine CTL ${latest.engineCtl.roundToInt()}, Chassis CTL ${latest.chassisCtl.roundToInt()}"
        } else {
            "42-day Engine vs Chassis CTL chart awaiting runs"
        }
    }
    Canvas(modifier = modifier.semantics { contentDescription = talkBackDesc }) {
        drawLine(
            color = gridColor,
            start = Offset(0f, size.height - 4f),
            end = Offset(size.width, size.height - 4f),
            strokeWidth = 1.dp.toPx(),
        )
        if (series.size >= 2) {
            val maxCtl = series.maxOf { maxOf(it.engineCtl, it.chassisCtl) }.coerceAtLeast(10.0)
            val engPath = Path()
            val chaPath = Path()
            series.forEachIndexed { idx, day ->
                val x = (idx.toFloat() / (series.size - 1).toFloat()) * size.width
                val engY = size.height - ((day.engineCtl / maxCtl).toFloat() * (size.height - 12f)) - 6f
                val chaY = size.height - ((day.chassisCtl / maxCtl).toFloat() * (size.height - 12f)) - 6f
                if (idx == 0) {
                    engPath.moveTo(x, engY)
                    chaPath.moveTo(x, chaY)
                } else {
                    engPath.lineTo(x, engY)
                    chaPath.lineTo(x, chaY)
                }
            }
            drawPath(
                path = engPath,
                color = engineColor,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
            )
            drawPath(
                path = chaPath,
                color = chassisColor,
                style = Stroke(
                    width = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                ),
            )
        }
    }
}

@Composable
private fun ThreeBucketMiniBar(
    lowFrac: Float,
    highFrac: Float,
    anaerFrac: Float,
    lowColor: Color,
    highColor: Color,
    anaerColor: Color,
    trackColor: Color,
) {
    val total = lowFrac + highFrac + anaerFrac
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(trackColor),
    ) {
        if (total > 0.001f) {
            if (lowFrac > 0f) Box(Modifier.weight(lowFrac).height(10.dp).background(lowColor))
            if (highFrac > 0f) Box(Modifier.weight(highFrac).height(10.dp).background(highColor))
            if (anaerFrac > 0f) Box(Modifier.weight(anaerFrac).height(10.dp).background(anaerColor))
        }
    }
}

@Composable
private fun RollingQueuePreviewCard(
    state: TodayUiState,
    isTrackA: Boolean,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onOpenWorkout: (String) -> Unit,
    onOpenPlan: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val visibleSlots = if (isTrackA) state.upcomingQueue.take(3) else state.upcomingQueue.take(5)

    StrideSyncCard {
        SectionHeader(
            title = "Rolling Queue Preview",
            trailing = {
                if (!isTrackA) {
                    Text(
                        text = String.format(Locale.US, "7d Chassis %+.1f CTL/wk", state.projected7dChassisRamp),
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = colors.chassisSecondary,
                    )
                } else {
                    TextButton(
                        onClick = onOpenPlan,
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) {
                        Text("Full Plan", color = colors.enginePrimary)
                    }
                }
            },
        )

        if (visibleSlots.isEmpty()) {
            Text(
                text = "Upcoming sessions will appear here after building or refreshing your plan.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        } else {
            visibleSlots.forEachIndexed { idx, slot ->
                val isPinned = slot.rationaleCode.startsWith("PINNED")
                Surface(
                    onClick = { onOpenWorkout(slot.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.surfaceElevated,
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = UnitFormatter.formatRelativeDate(slot.scheduledLocalDate ?: state.todayLocalDate),
                                    style = MaterialTheme.typography.labelSmall.tnum(),
                                    color = colors.enginePrimary,
                                )
                                if (isPinned) {
                                    Icon(Icons.Rounded.Lock, contentDescription = "Pinned", tint = colors.textMuted, modifier = Modifier.size(13.dp))
                                }
                            }
                            Text(
                                text = slot.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (isTrackA && !isPinned) {
                            Row {
                                IconButton(
                                    onClick = { onMoveUp(slot.id) },
                                    enabled = idx > 0,
                                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                                ) {
                                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move earlier", tint = colors.textSecondary)
                                }
                                IconButton(
                                    onClick = { onMoveDown(slot.id) },
                                    enabled = idx < visibleSlots.lastIndex,
                                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                                ) {
                                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move later", tint = colors.textSecondary)
                                }
                            }
                        } else if (!isTrackA) {
                            Text(
                                text = "+${slot.expectedChassisLoad.roundToInt()}",
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.chassisSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricMiniBlock(label: String, value: String, accent: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = StrideSyncTheme.colors.textMuted)
        Text(value, style = MaterialTheme.typography.titleMedium.tnum(), color = accent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutDetailScreen(
    workoutId: String,
    container: AppContainer,
    todayViewModel: TodayViewModel,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val workout by produceState<PlannedWorkoutEntity?>(initialValue = null, workoutId) {
        value = container.database.planningAndEventsDao().getPlannedWorkoutById(workoutId)
    }
    val profile by container.database.athleteAndSyncDao().observeProfile().collectAsStateWithLifecycle(initialValue = null)
    var showExportSheet by remember { mutableStateOf(false) }

    val plan = remember(workout) {
        workout?.let { runCatching { CanonicalWorkoutPlan.fromStepsJson(it.stepsJson) }.getOrNull() }
    }

    if (showExportSheet && plan != null) {
        FitWorkoutExportSheet(
            plan = plan,
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            onDismiss = { showExportSheet = false },
        )
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Workout Detail") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            if (workout == null) {
                StrideSyncCard {
                    Text("Workout ID: $workoutId", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text("Session not found in active plan queue.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                val w = workout!!
                StrideSyncCard {
                    Text(w.title, style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    Text(
                        text = "${w.phase.name} · ${w.scheduledLocalDate ?: "Unscheduled"} · ${w.status.name}",
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        color = colors.enginePrimary,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Expected Engine +%.0f · Chassis +%.0f · Bucket %s",
                            w.expectedEngineLoad,
                            w.expectedChassisLoad,
                            w.targetBucket,
                        ),
                        style = MaterialTheme.typography.bodyMedium.tnum(),
                        color = colors.textSecondary,
                    )
                }

                if (plan != null) {
                    val hrResolution = remember(profile?.lthrBpm, profile?.maxHrBpm, profile?.restingHrBaseline) {
                        HrZoneResolver.resolve(
                            lthrBpm = profile?.lthrBpm,
                            maxHrBpm = profile?.maxHrBpm,
                            restingHrBpm = profile?.restingHrBaseline,
                        )
                    }
                    StrideSyncCard {
                        Text("Structured Steps", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        plan.steps.forEach { step ->
                            RenderWorkoutStepTree(
                                step = step,
                                lthrBpm = hrResolution.activeLthrBpm,
                                maxHrBpm = hrResolution.activeMaxHrBpm,
                                indentDp = 0,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    when (
                                        val outcome = container.workoutPushCoordinator.pushWorkout(
                                            clientWorkoutId = w.id,
                                            scheduledLocalDate = w.scheduledLocalDate ?: java.time.LocalDate.now().toString(),
                                            plan = plan,
                                            lthrBpm = profile?.lthrBpm,
                                            maxHrBpm = profile?.maxHrBpm,
                                            plannedWorkoutId = w.id,
                                        )
                                    ) {
                                        is WorkoutPushOutcome.Pushed ->
                                            snackbarHostState.showSnackbar("Pushed '${w.title}' to Garmin Connect.")
                                        is WorkoutPushOutcome.PortalUnverifiedNotice ->
                                            showExportSheet = true
                                        is WorkoutPushOutcome.AuthRequired -> {
                                            snackbarHostState.showSnackbar("Garmin connection required (${outcome.reason}). Opening .FIT export.")
                                            showExportSheet = true
                                        }
                                        is WorkoutPushOutcome.Failed ->
                                            snackbarHostState.showSnackbar("Push failed: ${outcome.reason}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) { Text("Push") }
                        OutlinedButton(
                            onClick = { showExportSheet = true },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Export .FIT") }
                        OutlinedButton(
                            onClick = {
                                todayViewModel.pivotTodaySession()
                                onBack()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Pivot Easy") }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PivotDecisionScreen(
    workoutId: String,
    todayViewModel: TodayViewModel,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Smart Queue Pivot") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            StrideSyncCard {
                Text("Choose Today's Adaptation ($workoutId)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "Smart Queue keeps your Engine progressing without overloading your tendons or joints.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Button(
                    onClick = {
                        todayViewModel.pivotTodaySession(manualToCrossTrain = false)
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Swap to Easy Z2 Cap (40 min)") }

                OutlinedButton(
                    onClick = {
                        todayViewModel.pivotTodaySession(manualToCrossTrain = true)
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Swap to Low-Impact Cross-Train") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityDebriefScreen(
    activityId: String,
    container: AppContainer,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val activity by produceState<ActivityEntity?>(initialValue = null, activityId) {
        value = container.database.activityDao().findById(activityId)
    }
    val profile by container.database.athleteAndSyncDao().observeProfile().collectAsStateWithLifecycle(initialValue = null)
    val units = profile?.unitSystem ?: UnitSystem.METRIC

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Activity Debrief") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            if (activity == null) {
                StrideSyncCard {
                    Text("Activity not found", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                }
            } else {
                val a = activity!!
                StrideSyncCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${a.sportKey} · ${a.localDate}", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        StrideSyncPill(text = a.loadQuality.name, accentColor = colors.enginePrimary)
                    }
                    Text(
                        text = "${UnitFormatter.formatDuration(a.durationActiveS)} · ${UnitFormatter.formatDistance(a.distanceM, units)}",
                        style = MaterialTheme.typography.headlineMedium.tnum(),
                        color = colors.enginePrimary,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Engine +%.1f (Low %.0f / High %.0f / Anaer %.0f) · Chassis +%.1f",
                            a.engineLoadRaw,
                            a.lowAerLoad,
                            a.highAerLoad,
                            a.anaerLoad,
                            a.chassisLoad,
                        ),
                        style = MaterialTheme.typography.bodyMedium.tnum(),
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MetricMiniBlock(
                            label = "Avg / Max HR",
                            value = "${a.avgHr?.roundToInt() ?: "--"} / ${a.maxHr?.roundToInt() ?: "--"} bpm",
                            accent = colors.enginePrimary,
                        )
                        MetricMiniBlock(
                            label = "Pace",
                            value = a.avgPaceSecPerKm?.let { UnitFormatter.formatPace(it, units) } ?: "--",
                            accent = colors.textPrimary,
                        )
                        MetricMiniBlock(
                            label = "Cadence",
                            value = a.avgCadenceSpm?.let { "${it.roundToInt()} spm" } ?: "--",
                            accent = colors.textSecondary,
                        )
                    }
                    if (a.elevationGainM != null || a.elevationLossM != null) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Elevation: +%d / -%d m",
                                (a.elevationGainM ?: 0.0).roundToInt(),
                                (a.elevationLossM ?: 0.0).roundToInt(),
                            ),
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.textSecondary,
                        )
                    }
                    a.decouplingPct?.let { dec ->
                        Text(
                            text = String.format(Locale.US, "Aerobic Decoupling: %.1f%% (EF %.2f)", dec, a.efficiencyFactor ?: 0.0),
                            style = MaterialTheme.typography.bodyMedium.tnum(),
                            color = colors.textPrimary,
                        )
                    }
                    if (a.hasRunningDynamics && (a.avgGctMs != null || a.avgVoMm != null)) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Dynamics: GCT %.0f ms · VO %.0f mm",
                                a.avgGctMs ?: 0.0,
                                a.avgVoMm ?: 0.0,
                            ),
                            style = MaterialTheme.typography.bodySmall.tnum(),
                            color = colors.chassisSecondary,
                        )
                    }
                    if (a.heatConfounder) {
                        Text(
                            text = "Heat confounder flagged (${a.avgTempC?.let { "%.1f°C".format(Locale.US, it) } ?: "warm"}): aerobic efficiency drift partially heat-driven.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.statusCaution,
                        )
                    }
                    if (a.formCollapseFlag) {
                        Text(
                            text = "Late-run Q4 biomechanical drift detected (${a.formCollapseConf.name}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.chassisSecondary,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RenderWorkoutStepTree(
    step: CanonicalWorkoutStep,
    lthrBpm: Int?,
    maxHrBpm: Int?,
    indentDp: Int,
) {
    val colors = StrideSyncTheme.colors
    if (step.type == WorkoutStepType.REPEAT && step.children.isNotEmpty()) {
        Text(
            text = "• Repeat ${step.iterations ?: 1}x:",
            style = MaterialTheme.typography.labelLarge.tnum(),
            color = colors.enginePrimary,
            modifier = Modifier.padding(start = indentDp.dp, top = 4.dp),
        )
        step.children.forEach { child ->
            RenderWorkoutStepTree(
                step = child,
                lthrBpm = lthrBpm,
                maxHrBpm = maxHrBpm,
                indentDp = indentDp + 16,
            )
        }
    } else {
        Text(
            text = formatStepDescription(step, lthrBpm, maxHrBpm),
            style = MaterialTheme.typography.bodyMedium.tnum(),
            color = colors.textSecondary,
            modifier = Modifier.padding(start = indentDp.dp, top = 2.dp),
        )
    }
}

private fun formatStepDescription(
    step: CanonicalWorkoutStep,
    lthrBpm: Int?,
    maxHrBpm: Int?,
): String {
    val endText = when (step.endCondition) {
        StepEndCondition.TIME_S -> {
            val secs = step.endValue ?: 0
            if (secs >= 60 && secs % 60 == 0) "${secs / 60} min"
            else if (secs >= 60) "${secs / 60}m ${secs % 60}s"
            else "${secs}s"
        }
        StepEndCondition.DISTANCE_M -> {
            val m = step.endValue ?: 0
            if (m >= 1000) String.format(Locale.US, "%.1f km", m / 1000.0) else "$m m"
        }
        StepEndCondition.OPEN, null -> "Lap button"
    }
    val targetText = when (step.targetType) {
        StepTargetType.HR_LTHR_PCT -> {
            val lo = step.lowPct
            val hi = step.highPct
            if (lthrBpm != null && lo != null && hi != null) {
                "${(lthrBpm * lo / 100.0).roundToInt()}–${(lthrBpm * hi / 100.0).roundToInt()} bpm ($lo–$hi% LTHR)"
            } else if (lo != null && hi != null) {
                "$lo–$hi% LTHR"
            } else {
                "Easy HR"
            }
        }
        StepTargetType.HR_MAX_PCT -> {
            val lo = step.lowPct
            val hi = step.highPct
            if (maxHrBpm != null && lo != null && hi != null) {
                "${(maxHrBpm * lo / 100.0).roundToInt()}–${(maxHrBpm * hi / 100.0).roundToInt()} bpm ($lo–$hi% Max)"
            } else if (lo != null && hi != null) {
                "$lo–$hi% Max HR"
            } else {
                "Target HR"
            }
        }
        StepTargetType.PACE_VDOT_E -> "Easy pace"
        StepTargetType.PACE_VDOT_M -> "Marathon pace"
        StepTargetType.PACE_VDOT_T -> "Threshold pace"
        StepTargetType.PACE_VDOT_I -> "Interval pace"
        StepTargetType.PACE_VDOT_R -> "Repetition pace"
        StepTargetType.OPEN, null -> "By feel"
    }
    val typeLabel = step.type.name.lowercase().replaceFirstChar { it.uppercase() }
    return "• $typeLabel $endText · $targetText"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogRunDialog(
    plannedWorkout: PlannedWorkoutEntity?,
    unitSystem: UnitSystem,
    onSave: (title: String, sportKey: String, durationMinutes: Int, distanceKm: Double, rpe1To10: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val isImperial = unitSystem == UnitSystem.IMPERIAL
    var title by remember(plannedWorkout?.id) {
        mutableStateOf(plannedWorkout?.title ?: "Easy Aerobic Run")
    }
    var sportKey by remember(plannedWorkout?.id) {
        mutableStateOf(
            if (plannedWorkout?.rationaleCode == "PINNED_CROSS_TRAIN") "CYCLING" else "ROAD_RUN",
        )
    }
    var durationText by remember(plannedWorkout?.id) {
        val estMin = plannedWorkout?.let { ((it.expectedEngineLoad / 50.0) * 45.0).roundToInt().coerceIn(20, 150) } ?: 40
        mutableStateOf(estMin.toString())
    }
    var distanceText by remember(plannedWorkout?.id) {
        val estKm = ((durationText.toIntOrNull() ?: 40) / 6.0)
        val shown = if (isImperial) estKm * 0.621371 else estKm
        mutableStateOf(String.format(Locale.US, "%.1f", shown))
    }
    var rpe by remember(plannedWorkout?.id) {
        mutableStateOf(if (plannedWorkout?.targetBucket == "LOW_AER") 4 else 6)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (plannedWorkout != null) "Complete Today's Session" else "Log Activity Manually") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Sport", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        "ROAD_RUN" to "Road",
                        "TRAIL_RUN" to "Trail",
                        "CYCLING" to "Bike XT",
                        "WALKING" to "Walk",
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = sportKey == key,
                            onClick = { sportKey = key },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                                selectedLabelColor = colors.enginePrimary,
                            ),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = durationText,
                        onValueChange = { durationText = it },
                        label = { Text("Minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = distanceText,
                        onValueChange = { distanceText = it },
                        label = { Text(if (isImperial) "Miles" else "km") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text("Perceived Effort (RPE $rpe/10)", style = MaterialTheme.typography.labelLarge.tnum(), color = colors.textPrimary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(3 to "Easy (3)", 5 to "Steady (5)", 7 to "Tempo (7)", 9 to "Hard (9)").forEach { (valRpe, label) ->
                        FilterChip(
                            selected = rpe == valRpe,
                            onClick = { rpe = valRpe },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                                selectedLabelColor = colors.enginePrimary,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mins = (durationText.trim().toIntOrNull() ?: 40).coerceIn(5, 600)
                    val distEntered = (distanceText.trim().toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                    val distKm = if (isImperial) distEntered / 0.621371 else distEntered
                    onSave(title.ifBlank { "Manual Run" }, sportKey, mins, distKm, rpe)
                },
            ) { Text("Save & Recompute") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlashcardDeckModalScreen(
    cardId: String?,
    todayViewModel: TodayViewModel,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val state by todayViewModel.uiState.collectAsStateWithLifecycle()
    val ordered = remember(state.orderedFlashcards, cardId) {
        if (cardId == null) state.orderedFlashcards
        else state.orderedFlashcards.sortedByDescending { it.id == cardId }
    }
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Coach Evidence Deck") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            if (ordered.isEmpty()) {
                StrideSyncCard {
                    Text("No active flashcards.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                FlashcardCarousel(
                    cards = ordered,
                    initialFlippedIds = cardId?.let { setOf(it) } ?: emptySet(),
                    onPrimaryAction = { onBack() },
                    onDismiss = { card ->
                        todayViewModel.dismissFlashcard(card)
                        onBack()
                    },
                )
            }
        }
    }
}
