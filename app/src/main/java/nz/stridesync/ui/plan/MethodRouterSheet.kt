package nz.stridesync.ui.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.Json
import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.CoachingMethod
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.onboarding.OnboardingUiState
import nz.stridesync.ui.onboarding.PinnedDayRole
import nz.stridesync.ui.onboarding.PinnedDayRule
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MethodRouterScreen(
    viewModel: PlanViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val decision = state.methodDecision
    val profile = state.profile
    val cycleLen = state.activePlan?.microcycleLengthDays ?: profile?.microcycleLengthDays ?: 7
    val engineTrack = if (state.personaTrack == nz.stridesync.core.database.PersonaTrack.ENGINE_BUILDER) {
        AthleteTrack.TRACK_A
    } else {
        AthleteTrack.TRACK_B
    }
    val deloadPolicy = CoachingMethodRouter.resolveDeloadPolicy(
        track = engineTrack,
        ageYears = profile?.ageYears ?: 34,
        cycleLengthDays = cycleLen.takeIf { it in setOf(7, 10, 12, 14) } ?: 7,
    )

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Coaching Method Router") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                    ) {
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
            if (decision != null) {
                StrideSyncCard {
                    StrideSyncPill(text = "Active: ${decision.method.name}", accentColor = colors.enginePrimary)
                    Text(
                        text = methodTitle(decision.method),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "28d Load Focus Target: ${decision.targetBand.lowPctRange.first}–${decision.targetBand.lowPctRange.last}% Low · " +
                            "${decision.targetBand.highPctRange.first}–${decision.targetBand.highPctRange.last}% High · " +
                            "${decision.targetBand.anaerPctRange.first}–${decision.targetBand.anaerPctRange.last}% Anaer",
                        style = MaterialTheme.typography.bodyMedium.tnum(),
                        color = colors.textSecondary,
                    )
                    decision.mafCeilingBpm?.let { ceiling ->
                        Text(
                            text = "MAF Aerobic Ceiling: $ceiling bpm",
                            style = MaterialTheme.typography.titleSmall.tnum(),
                            color = colors.statusReady,
                        )
                    }
                    decision.guidanceNotes.forEach { note ->
                        Text("• $note", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    decision.persistentCautionNotice?.let { caution ->
                        Surface(
                            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                            color = colors.subtleTint(colors.statusCaution),
                            border = BorderStroke(1.dp, colors.statusCaution),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = colors.statusCaution)
                                Text(caution, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
                            }
                        }
                    }
                }
            }

            StrideSyncCard {
                Text("Rolling Microcycle & Pinned Days", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "Cycle length: ${deloadPolicy.cycleLengthDays} days · Deload every ${deloadPolicy.deloadEveryNthCycle} cycles " +
                        "(${((1.0 - deloadPolicy.volumeMultiplier) * 100).toInt()}% volume cut, light strides retained).",
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = colors.textSecondary,
                )

                var editCycleLen by remember(profile?.microcycleLengthDays) {
                    mutableIntStateOf(
                        (profile?.microcycleLengthDays ?: cycleLen).takeIf { it in setOf(7, 10, 12, 14) } ?: 7,
                    )
                }
                var editRunDays by remember(profile?.runDaysPerCycle, editCycleLen) {
                    mutableIntStateOf((profile?.runDaysPerCycle ?: 4).coerceIn(1, editCycleLen))
                }
                var editPinnedRoles by remember(profile?.pinnedDayRulesJson, editCycleLen) {
                    val savedRules = profile?.pinnedDayRulesJson?.let { raw ->
                        runCatching { Json.decodeFromString<List<PinnedDayRule>>(raw) }.getOrNull()
                    }.orEmpty().associate { rule ->
                        rule.dayIndex to (runCatching { PinnedDayRole.valueOf(rule.role) }.getOrNull() ?: PinnedDayRole.RUN_FLEX)
                    }
                    val defaults = OnboardingUiState.defaultPinnedRoles(editCycleLen)
                    mutableStateOf(
                        (1..editCycleLen).associateWith { day ->
                            savedRules[day] ?: defaults[day] ?: PinnedDayRole.RUN_FLEX
                        },
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(7, 10, 12, 14).forEach { len ->
                        FilterChip(
                            selected = editCycleLen == len,
                            onClick = {
                                val scaled = ((editRunDays.toDouble() / editCycleLen.toDouble()) * len)
                                    .roundToInt()
                                    .coerceIn(2, len - 1)
                                editCycleLen = len
                                editRunDays = scaled
                                editPinnedRoles = OnboardingUiState.defaultPinnedRoles(len)
                            },
                            label = { Text("$len days", style = MaterialTheme.typography.labelLarge.tnum()) },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                                selectedLabelColor = colors.enginePrimary,
                            ),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Run days per cycle: $editRunDays / $editCycleLen",
                        style = MaterialTheme.typography.titleSmall.tnum(),
                        color = colors.textPrimary,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { editRunDays = (editRunDays - 1).coerceAtLeast(1) },
                            modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                        ) { Text("-") }
                        OutlinedButton(
                            onClick = { editRunDays = (editRunDays + 1).coerceAtMost(editCycleLen) },
                            modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                        ) { Text("+") }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    (1..editCycleLen).forEach { day ->
                        val role = editPinnedRoles[day] ?: PinnedDayRole.RUN_FLEX
                        val (roleLabel, accent) = when (role) {
                            PinnedDayRole.RUN_FLEX -> "D$day · Run" to colors.enginePrimary
                            PinnedDayRole.CROSS_TRAIN -> "D$day · XT" to colors.bucketHighAer
                            PinnedDayRole.REST -> "D$day · Rest" to colors.statusCaution
                        }
                        Surface(
                            onClick = {
                                val next = when (role) {
                                    PinnedDayRole.RUN_FLEX -> PinnedDayRole.CROSS_TRAIN
                                    PinnedDayRole.CROSS_TRAIN -> PinnedDayRole.REST
                                    PinnedDayRole.REST -> PinnedDayRole.RUN_FLEX
                                }
                                editPinnedRoles = editPinnedRoles + (day to next)
                            },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                            color = colors.subtleTint(accent),
                            border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.6f)),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = roleLabel,
                                    style = MaterialTheme.typography.labelMedium.tnum(),
                                    color = colors.textPrimary,
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        viewModel.updateTrainingSchedule(editCycleLen, editRunDays, editPinnedRoles)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Apply Schedule & Refresh Queue") }

                HorizontalDivider(color = colors.outlineSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Norwegian Sub-Threshold Opt-In", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(
                            text = "Requires Track B, >= 80 km/wk (or >= 7 h/wk), 6+ runs/wk, 6+ mo base.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Switch(
                        checked = profile?.norwegianOptIn == true,
                        onCheckedChange = viewModel::setNorwegianOptIn,
                    )
                }
            }

            StrideSyncCard {
                Text("All Supported Coaching Methods", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                CoachingMethod.entries.forEach { method ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(methodTitle(method), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(methodRuleSummary(method), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    if (method != CoachingMethod.entries.last()) {
                        HorizontalDivider(color = colors.outlineSubtle)
                    }
                }
            }
        }
    }
}

private fun methodTitle(method: CoachingMethod): String = when (method) {
    CoachingMethod.MAF -> "MAF Aerobic Base"
    CoachingMethod.PYRAMIDAL -> "Pyramidal Balanced"
    CoachingMethod.POLARIZED -> "Polarized 80/20"
    CoachingMethod.VDOT -> "Daniels VDOT Pace-Driven"
    CoachingMethod.NORWEGIAN -> "Norwegian Sub-Threshold"
}

private fun methodRuleSummary(method: CoachingMethod): String = when (method) {
    CoachingMethod.MAF -> "Track A starters (< 20 km/wk or < 3 runs/wk). Keeps HR <= 180 - age + modifier with walk breaks above +5 bpm."
    CoachingMethod.PYRAMIDAL -> "Default progression model (~75–80% easy, ~12–18% steady/threshold, ~5% VO2)."
    CoachingMethod.POLARIZED -> "Track B >= 40 km/wk, 4+ runs/wk, 8+ wk horizon. Max 1–2 hard days per 7d eq. separated >= 48–72 h."
    CoachingMethod.VDOT -> "Track B PB-focused >= 30 km/wk with recent race/TT proxy. Short R reps target pace, not lagged HR."
    CoachingMethod.NORWEGIAN -> "Opt-in high-volume sub-threshold (~85–90% LTHR) + easy miles."
}
