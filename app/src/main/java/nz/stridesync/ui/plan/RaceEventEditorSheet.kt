package nz.stridesync.ui.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.engine.taper.EventCollisionCode
import nz.stridesync.engine.taper.EventCollisionWarning
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceEventEditorModalSheet(
    initialDraft: RaceEventDraft,
    viewModel: PlanViewModel,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        RaceEventEditorContent(
            initialDraft = initialDraft,
            viewModel = viewModel,
            onDone = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceEventEditorRouteScreen(
    eventId: String?,
    viewModel: PlanViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val existing = remember(eventId, state.raceEvents) {
        eventId?.let { id -> state.raceEvents.firstOrNull { it.id == id } }
    }
    val draft = remember(existing, eventId) {
        existing?.toDraft() ?: RaceEventDraft()
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Add Race Event" else "Edit Race Event") },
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
        RaceEventEditorContent(
            initialDraft = draft,
            viewModel = viewModel,
            onDone = onBack,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(StrideSyncDimens.screenHorizontalPadding),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun RaceEventEditorContent(
    initialDraft: RaceEventDraft,
    viewModel: PlanViewModel,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val unitSystem = state.unitSystem

    var draft by remember(initialDraft) { mutableStateOf(initialDraft) }
    var customDistanceText by remember(initialDraft) {
        mutableStateOf(String.format(Locale.US, "%.1f", initialDraft.distanceM / 1000.0))
    }
    var customMode by remember(initialDraft) {
        mutableStateOf(initialDraft.distanceM !in setOf(5_000, 10_000, 21_097, 21_098, 42_195))
    }
    var elevText by remember(initialDraft) {
        mutableStateOf(initialDraft.elevationGainM?.roundToInt()?.toString().orEmpty())
    }
    var goalTimeText by remember(initialDraft) {
        mutableStateOf(initialDraft.goalTimeS?.let(::formatGoalSeconds).orEmpty())
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showConflictDialog by remember { mutableStateOf(false) }
    var dateError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(initialDraft) {
        draft = initialDraft
    }

    val (computedTaper, computedRec) = remember(
        draft.distanceM,
        draft.priority,
        draft.bMode,
        draft.elevationGainM,
        draft.sportKey,
    ) {
        viewModel.computeDefaultTaperAndRecovery(
            distanceM = draft.distanceM,
            priority = draft.priority,
            bMode = draft.bMode,
            elevationGainM = draft.elevationGainM,
            sportKey = draft.sportKey,
        )
    }

    val collisions = remember(draft, state.raceEvents) {
        viewModel.previewCollisions(draft)
    }
    val hasBlockingCollision = collisions.any { it.blocksSilentSave }

    val effectiveTaper = draft.taperDaysOverride ?: computedTaper
    val effectiveRec = draft.recoveryDaysOverride ?: computedRec

    if (showDatePicker) {
        val initMillis = runCatching {
            LocalDate.parse(draft.eventDateLocal).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrElse { System.currentTimeMillis() }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            draft = draft.copy(eventDateLocal = picked.toString())
                            dateError = null
                        }
                        showDatePicker = false
                    },
                ) { Text("Select") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showConflictDialog) {
        val primaryA = state.raceEvents.firstOrNull {
            it.id != draft.id && it.priority == EventPriority.PRIMARY_A.name
        }
        AlertDialog(
            onDismissRequest = { showConflictDialog = false },
            title = { Text("Race Schedule Conflict") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    collisions.forEach { warning ->
                        Text(warning.message, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                    }
                    Text(
                        text = "Choose a one-tap adjustment below or confirm an explicit override:",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    CollisionFixChips(
                        collisions = collisions,
                        draft = draft,
                        primaryADate = primaryA?.eventDateLocal,
                        onApplyDraftFix = { fixed ->
                            draft = fixed
                            showConflictDialog = false
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConflictDialog = false
                        viewModel.saveRaceEvent(draft) { onDone() }
                    },
                ) { Text("Save Anyway") }
            },
            dismissButton = {
                TextButton(onClick = { showConflictDialog = false }) { Text("Back to Edit") }
            },
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (draft.id == null) "New Race Event" else "Edit Race Event",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )

        OutlinedTextField(
            value = draft.name,
            onValueChange = { draft = draft.copy(name = it) },
            label = { Text("Event Name") },
            placeholder = { Text("e.g. Auckland Half Marathon") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = draft.eventDateLocal,
                onValueChange = { raw ->
                    draft = draft.copy(eventDateLocal = raw)
                    dateError = if (runCatching { LocalDate.parse(raw) }.isFailure) {
                        "Use YYYY-MM-DD"
                    } else null
                },
                label = { Text("Date (YYYY-MM-DD)") },
                isError = dateError != null,
                supportingText = dateError?.let { msg -> { Text(msg) } },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { showDatePicker = true },
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = "Pick date")
            }
        }

        // Distance presets
        Text("Distance", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        val presets = listOf(
            "5 km" to 5_000,
            "10 km" to 10_000,
            "Half" to 21_098,
            "Marathon" to 42_195,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { (label, meters) ->
                val selected = !customMode && absDiff(draft.distanceM, meters) <= 10
                FilterChip(
                    selected = selected,
                    onClick = {
                        customMode = false
                        draft = draft.copy(distanceM = meters)
                        customDistanceText = String.format(Locale.US, "%.1f", meters / 1000.0)
                    },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                        selectedLabelColor = colors.enginePrimary,
                    ),
                )
            }
            FilterChip(
                selected = customMode,
                onClick = { customMode = true },
                label = { Text("Custom") },
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                    selectedLabelColor = colors.enginePrimary,
                ),
            )
        }

        if (customMode) {
            OutlinedTextField(
                value = customDistanceText,
                onValueChange = { raw ->
                    customDistanceText = raw
                    raw.toDoubleOrNull()?.let { km ->
                        if (km > 0.3) draft = draft.copy(distanceM = (km * 1000.0).roundToInt())
                    }
                },
                label = { Text("Custom Distance (km)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Sport & Elevation
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("ROAD_RUN" to "Road", "TRAIL_RUN" to "Trail / Hilly").forEach { (key, label) ->
                FilterChip(
                    selected = draft.sportKey == key,
                    onClick = { draft = draft.copy(sportKey = key) },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                )
            }
            OutlinedTextField(
                value = elevText,
                onValueChange = { raw ->
                    elevText = raw
                    val g = raw.toDoubleOrNull()
                    draft = draft.copy(elevationGainM = g)
                },
                label = { Text(if (unitSystem == UnitSystem.METRIC) "Gain (m)" else "Gain (m eq.)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        OutlinedTextField(
            value = goalTimeText,
            onValueChange = { raw ->
                goalTimeText = raw
                draft = draft.copy(goalTimeS = parseGoalSeconds(raw))
            },
            label = { Text("Goal Time (optional, mm:ss or h:mm:ss)") },
            placeholder = { Text("e.g. 1:38:00") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Priority picker
        Text("Event Priority", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EventPriority.entries.forEach { prio ->
                val label = when (prio) {
                    EventPriority.PRIMARY_A -> "A · Goal Race"
                    EventPriority.SECONDARY_B -> "B · Tune-Up"
                    EventPriority.SOCIAL_C -> "C · Social Run"
                }
                val accent = when (prio) {
                    EventPriority.PRIMARY_A -> colors.statusCaution
                    EventPriority.SECONDARY_B -> colors.chassisSecondary
                    EventPriority.SOCIAL_C -> colors.enginePrimary
                }
                FilterChip(
                    selected = draft.priority == prio,
                    onClick = { draft = draft.copy(priority = prio) },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(accent),
                        selectedLabelColor = accent,
                    ),
                )
            }
        }

        // B-mode radio cards
        if (draft.priority == EventPriority.SECONDARY_B) {
            Text("Secondary B Strategy", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BModeRadioCard(
                    title = "Train Through",
                    subtitle = "B_BIG_WEEK 105–115% (T-10..T-4), 3d ease",
                    selected = draft.bMode == SecondaryBStrategy.TRAIN_THROUGH,
                    onClick = { draft = draft.copy(bMode = SecondaryBStrategy.TRAIN_THROUGH) },
                    modifier = Modifier.weight(1f),
                )
                BModeRadioCard(
                    title = "Mini-Taper",
                    subtitle = "Linear 85%->60% + VDOT recal",
                    selected = draft.bMode == SecondaryBStrategy.MINI_TAPER,
                    onClick = { draft = draft.copy(bMode = SecondaryBStrategy.MINI_TAPER) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Taper & Recovery override steppers
        StrideSyncCard(containerColor = colors.surfaceElevated) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Taper & Recovery Windows", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                if (draft.taperDaysOverride != null || draft.recoveryDaysOverride != null) {
                    TextButton(
                        onClick = { draft = draft.copy(taperDaysOverride = null, recoveryDaysOverride = null) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Reset auto") }
                }
            }
            Text(
                text = "Auto computed: Taper ${computedTaper}d · Post-race recovery ${computedRec}d",
                style = MaterialTheme.typography.bodySmall.tnum(),
                color = colors.textSecondary,
            )
            StepperRow(
                label = "Pre-race Taper",
                value = effectiveTaper,
                onDecrement = { draft = draft.copy(taperDaysOverride = (effectiveTaper - 1).coerceAtLeast(0)) },
                onIncrement = { draft = draft.copy(taperDaysOverride = (effectiveTaper + 1).coerceAtMost(28)) },
            )
            StepperRow(
                label = "Post-race Recovery",
                value = effectiveRec,
                onDecrement = { draft = draft.copy(recoveryDaysOverride = (effectiveRec - 1).coerceAtLeast(0)) },
                onIncrement = { draft = draft.copy(recoveryDaysOverride = (effectiveRec + 1).coerceAtMost(28)) },
            )
        }

        // Pre-save collision guard banner
        if (collisions.isNotEmpty()) {
            val primaryA = state.raceEvents.firstOrNull {
                it.id != draft.id && it.priority == EventPriority.PRIMARY_A.name
            }
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                color = colors.subtleTint(if (hasBlockingCollision) colors.statusAlert else colors.statusCaution),
                border = BorderStroke(
                    1.2.dp,
                    if (hasBlockingCollision) colors.statusAlert else colors.statusCaution,
                ),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = "Collision warning",
                            tint = if (hasBlockingCollision) colors.statusAlert else colors.statusCaution,
                        )
                        StrideSyncPill(
                            text = if (hasBlockingCollision) "Collision Guard (Blocked)" else "Schedule Advisory",
                            accentColor = if (hasBlockingCollision) colors.statusAlert else colors.statusCaution,
                        )
                    }
                    collisions.forEach { c ->
                        Text(c.message, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
                    }
                    CollisionFixChips(
                        collisions = collisions,
                        draft = draft,
                        primaryADate = primaryA?.eventDateLocal,
                        onApplyDraftFix = { fixed -> draft = fixed },
                    )
                }
            }
        }

        // Save & Delete actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (draft.id != null) {
                OutlinedButton(
                    onClick = { viewModel.deleteRaceEvent(draft.id!!) { onDone() } },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete race", tint = colors.statusAlert)
                }
            }
            Button(
                onClick = {
                    val parsedDate = runCatching { LocalDate.parse(draft.eventDateLocal) }.getOrNull()
                    if (parsedDate == null) {
                        dateError = "Enter a valid YYYY-MM-DD date"
                        return@Button
                    }
                    if (hasBlockingCollision) {
                        showConflictDialog = true
                    } else {
                        viewModel.saveRaceEvent(draft) { onDone() }
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) {
                Text(if (hasBlockingCollision) "Review Conflict & Save" else "Save Race Event")
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollisionFixChips(
    collisions: List<EventCollisionWarning>,
    draft: RaceEventDraft,
    primaryADate: String?,
    onApplyDraftFix: (RaceEventDraft) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (collisions.any { it.code == EventCollisionCode.CONFLICT_B_INSIDE_A_TAPER }) {
            OutlinedButton(
                onClick = { onApplyDraftFix(draft.copy(priority = EventPriority.SOCIAL_C)) },
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Switch to Social C") }

            val aDate = primaryADate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (aDate != null && draft.priority == EventPriority.SECONDARY_B) {
                val safeDate = aDate.minusDays(28).toString()
                OutlinedButton(
                    onClick = { onApplyDraftFix(draft.copy(eventDateLocal = safeDate)) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Move to $safeDate (-28d)") }
            }
        }

        if (collisions.any { it.code == EventCollisionCode.CONFLICT_DOUBLE_A_PEAK }) {
            OutlinedButton(
                onClick = {
                    onApplyDraftFix(
                        draft.copy(
                            priority = EventPriority.SECONDARY_B,
                            bMode = SecondaryBStrategy.MINI_TAPER,
                        ),
                    )
                },
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Downgrade to Secondary B") }
        }

        if (collisions.any {
                it.code == EventCollisionCode.WARN_MARATHON_TRAIN_THROUGH ||
                    it.code == EventCollisionCode.MERGE_RECOVERY_DROP_BIG_WEEK
            }
        ) {
            OutlinedButton(
                onClick = { onApplyDraftFix(draft.copy(bMode = SecondaryBStrategy.MINI_TAPER)) },
                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
            ) { Text("Switch to Mini-Taper", color = colors.enginePrimary) }
        }
    }
}

@Composable
private fun BModeRadioCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = if (selected) colors.subtleTint(colors.chassisSecondary) else colors.surfaceElevated,
        border = BorderStroke(
            width = if (selected) 1.5.dp else StrideSyncDimens.hairlineBorder,
            color = if (selected) colors.chassisSecondary else colors.outlineSubtle,
        ),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                onClick = onDecrement,
                modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Decrease $label")
            }
            Text("${value}d", style = MaterialTheme.typography.titleSmall.tnum(), color = colors.enginePrimary)
            IconButton(
                onClick = onIncrement,
                modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Increase $label")
            }
        }
    }
}

internal fun RaceEventEntity.toDraft(): RaceEventDraft {
    val prio = runCatching { EventPriority.valueOf(priority) }.getOrDefault(EventPriority.PRIMARY_A)
    val strategy = bMode?.let { runCatching { SecondaryBStrategy.valueOf(it) }.getOrNull() }
        ?: SecondaryBStrategy.MINI_TAPER
    return RaceEventDraft(
        id = id,
        name = name,
        eventDateLocal = eventDateLocal,
        distanceM = distanceM,
        elevationGainM = elevationGainM,
        sportKey = sportKey,
        priority = prio,
        bMode = strategy,
        goalTimeS = goalTimeS,
        source = source,
        taperDaysOverride = taperDaysOverride,
        recoveryDaysOverride = recoveryDaysOverride,
    )
}

private fun absDiff(a: Int, b: Int): Int = kotlin.math.abs(a - b)

private fun parseGoalSeconds(raw: String): Int? {
    val parts = raw.trim().split(":").mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> null
    }?.takeIf { it > 0 }
}

private fun formatGoalSeconds(total: Int): String {
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
