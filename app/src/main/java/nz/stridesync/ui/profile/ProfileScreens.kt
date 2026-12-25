package nz.stridesync.ui.profile

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.hr.HrAnchorSource
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.preferences.AppThemeMode
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenRecordsAndTests: () -> Unit,
    onOpenHrZones: () -> Unit,
    onOpenSportMultipliers: () -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    onOpenGarminConnect: () -> Unit,
    onOpenFitImport: () -> Unit,
    onOpenPrivacyAndAi: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMethodRouter: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val isDebuggable = remember(context) {
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }
    var showUnitThemeSheet by remember { mutableStateOf(false) }

    if (showUnitThemeSheet) {
        UnitAndThemeSheet(
            currentUnits = state.profile?.unitSystem ?: UnitSystem.METRIC,
            currentTheme = state.uiPreferences.themeMode,
            onSelectUnits = viewModel::setUnitSystem,
            onSelectTheme = viewModel::setThemeMode,
            onDismiss = { showUnitThemeSheet = false },
        )
    }

    val profile = state.profile

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(
            horizontal = StrideSyncDimens.screenHorizontalPadding,
            vertical = StrideSyncDimens.spaceMd,
        ),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
    ) {
        item {
            StrideSyncCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Athlete Profile", style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    val isEngine = profile?.personaTrack != PersonaTrack.TIME_GOAL
                    StrideSyncPill(
                        text = if (isEngine) "Build My Engine" else "Chase a Number",
                        accentColor = if (isEngine) colors.enginePrimary else colors.chassisSecondary,
                    )
                }
                Text(
                    text = "Method: ${profile?.activeMethodId ?: "PYRAMIDAL"} · LTHR ${profile?.lthrBpm ?: "--"} bpm · Max ${profile?.maxHrBpm ?: "--"} bpm",
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = colors.textSecondary,
                )
                Text(
                    text = "Imported .FIT runs: ${state.syncState?.importedFitCount ?: 0} · CoachNarrator: ${if (profile?.coachNarratorEnabled == true) "ON" else "OFF (default)"}",
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = colors.textMuted,
                )
            }
        }

        // Soft backup nudge after onboarding
        if (state.uiPreferences.lastBackupUtc == null) {
            item {
                Surface(
                    onClick = onOpenSyncAndBackup,
                    shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                    color = colors.subtleTint(colors.enginePrimary),
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.enginePrimary.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Rounded.Backup, contentDescription = null, tint = colors.enginePrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Create an encrypted .ssbackup", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                            Text(
                                text = "Local-first storage means backups keep your runs portable across phones.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.enginePrimary)
                    }
                }
            }
        }

        item {
            StrideSyncCard {
                ProfileNavRow(
                    icon = Icons.Rounded.EmojiEvents,
                    title = "Personal Bests & Fitness Tests",
                    subtitle = "Distance PBs, pending candidates, Bronco & Beep",
                    onClick = onOpenRecordsAndTests,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Favorite,
                    title = "Heart Rate Zones & Anchors",
                    subtitle = "LTHR ${profile?.lthrBpm ?: "--"} · Max ${profile?.maxHrBpm ?: "--"} · MAF modifier",
                    accent = if (profile?.pendingMaxHrBpm != null) colors.statusCaution else colors.enginePrimary,
                    onClick = onOpenHrZones,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.CalendarMonth,
                    title = "Rolling Cycle & Coaching Method",
                    subtitle = "${profile?.runDaysPerCycle ?: 4} runs / ${profile?.microcycleLengthDays ?: 7}d · ${profile?.activeMethodId ?: "PYRAMIDAL"}",
                    onClick = onOpenMethodRouter,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Speed,
                    title = "Sport Multipliers",
                    subtitle = "${state.sportMultipliers.size} sports (Engine vs Chassis weights)",
                    onClick = onOpenSportMultipliers,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Backup,
                    title = "Sync & Portable Backup (.ssbackup)",
                    subtitle = "Relay sync + PBKDF2-AES-256-GCM export/restore",
                    onClick = onOpenSyncAndBackup,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Watch,
                    title = "Garmin Connect Relay",
                    subtitle = when {
                        state.credentialsState is RelayCredentialsState.Connected -> "Connected"
                        !state.portalVerified -> "Pending starter portal verification"
                        else -> "Disconnected"
                    },
                    onClick = onOpenGarminConnect,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.FileUpload,
                    title = "Import .FIT / .zip History",
                    subtitle = "Bulk SAF import on background WorkManager",
                    onClick = onOpenFitImport,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Gavel,
                    title = "Privacy, AI & Legal (Clause 15.10)",
                    subtitle = "CoachNarrator toggle (OFF by default) & NZ Privacy Policy",
                    onClick = onOpenPrivacyAndAi,
                )
                HorizontalDivider(color = colors.outlineSubtle)
                ProfileNavRow(
                    icon = Icons.Rounded.Palette,
                    title = "Units & Theme",
                    subtitle = "${profile?.unitSystem?.name ?: "METRIC"} · ${if (state.uiPreferences.themeMode == AppThemeMode.DARK) "Dark" else "Daylight Light"}",
                    onClick = { showUnitThemeSheet = true },
                )
            }
        }

        if (isDebuggable) {
            item {
                StrideSyncCard(containerColor = colors.surfaceElevated) {
                    Text(
                        text = "Debug Sample Data (Debug Build Only)",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Seeds deterministic Engine/Chassis mismatches, HR-lag burst streams, heat runs, BASIC_WRIST & FULL_DYNAMICS quarters, and downhill Q4.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    state.debugSeedMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.enginePrimary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { viewModel.seedDebugInsightsSample(45) },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) { Text("Seed 45d (HIGH)") }
                        OutlinedButton(
                            onClick = { viewModel.seedDebugInsightsSample(9) },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Seed 9d (LOW)") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    accent: Color = StrideSyncTheme.colors.enginePrimary,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.textMuted)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HrZonesScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val profile = state.profile

    var lthrText by remember(profile?.lthrBpm) { mutableStateOf(profile?.lthrBpm?.toString().orEmpty()) }
    var maxHrText by remember(profile?.maxHrBpm) { mutableStateOf(profile?.maxHrBpm?.toString().orEmpty()) }
    var restingText by remember(profile?.restingHrBaseline) { mutableStateOf((profile?.restingHrBaseline ?: 54).toString()) }
    var ageText by remember(profile?.ageYears) { mutableStateOf((profile?.ageYears ?: 34).toString()) }
    var mafModifier by remember(profile?.mafModifier) {
        mutableStateOf(
            MafModifier.entries.minByOrNull { abs(it.bpmOffset - (profile?.mafModifier ?: 0)) }
                ?: MafModifier.STEADY_HEALTHY,
        )
    }
    var sexBand by remember(profile?.sexCoefficientBand) {
        mutableStateOf(profile?.sexCoefficientBand ?: SexCoefficientBand.NEUTRAL)
    }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val resolution = remember(lthrText, maxHrText, restingText) {
        HrZoneResolver.resolve(
            lthrBpm = lthrText.toIntOrNull(),
            maxHrBpm = maxHrText.toIntOrNull(),
            restingHrBpm = restingText.toIntOrNull(),
        )
    }

    ProfileSubScaffold(title = "HR Zones & Anchors", onBack = onBack) {
        profile?.pendingMaxHrBpm?.let { pending ->
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                color = colors.subtleTint(colors.statusCaution),
                border = BorderStroke(1.2.dp, colors.statusCaution.copy(alpha = 0.7f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Pending Max HR Spike: ${profile.maxHrBpm ?: "--"} -> $pending bpm",
                        style = MaterialTheme.typography.titleSmall.tnum(),
                        color = colors.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.resolvePendingMaxHr(false) },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Keep ${profile.maxHrBpm ?: "Current"}") }
                        Button(
                            onClick = { viewModel.resolvePendingMaxHr(true) },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.statusCaution,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) { Text("Accept $pending bpm") }
                    }
                }
            }
        }

        StrideSyncCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = lthrText,
                    onValueChange = { lthrText = it; errorMsg = null },
                    label = { Text("LTHR (bpm)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = maxHrText,
                    onValueChange = { maxHrText = it; errorMsg = null },
                    label = { Text("Max HR (bpm)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = restingText,
                    onValueChange = { restingText = it; errorMsg = null },
                    label = { Text("Resting HR") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = ageText,
                    onValueChange = { ageText = it; errorMsg = null },
                    label = { Text("Age (years)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Text("MAF Modifier", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MafModifier.entries.forEach { mod ->
                    FilterChip(
                        selected = mafModifier == mod,
                        onClick = { mafModifier = mod },
                        label = { Text("${if (mod.bpmOffset >= 0) "+" else ""}${mod.bpmOffset} bpm") },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            Text("Sex Coefficient Band", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SexCoefficientBand.entries.forEach { band ->
                    FilterChip(
                        selected = sexBand == band,
                        onClick = { sexBand = band },
                        label = { Text(band.name) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    )
                }
            }

            if (errorMsg != null) {
                Text(errorMsg!!, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
            }

            Button(
                onClick = {
                    val lthr = lthrText.trim().toIntOrNull()
                    val max = maxHrText.trim().toIntOrNull()
                    val rhr = restingText.trim().toIntOrNull()
                    val age = ageText.trim().toIntOrNull()
                    when {
                        lthr == null && max == null -> errorMsg = "Provide LTHR or Max HR."
                        lthr != null && lthr !in 120..210 -> errorMsg = "LTHR must be 120–210 bpm."
                        max != null && max !in 130..225 -> errorMsg = "Max HR must be 130–225 bpm."
                        lthr != null && max != null && lthr >= max -> errorMsg = "LTHR must be below Max HR."
                        else -> viewModel.saveHrAnchors(lthr, max, rhr, age, mafModifier, sexBand, onBack)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Save & Recompute Zones") }
        }

        if (resolution.anchorSource != HrAnchorSource.PROMPT_MANUAL) {
            StrideSyncCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Resolved 5-Zone Table", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    StrideSyncPill(text = resolution.anchorSource.name, accentColor = colors.statusReady)
                }
                resolution.zones.forEach { band ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(band.zone.name, style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                        val txt = band.maxBpmInclusive?.let { "${band.minBpmInclusive}–$it bpm" }
                            ?: "${band.minBpmInclusive}+ bpm"
                        Text(txt, style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.enginePrimary)
                    }
                }
            }
        }
    }
}

@Composable
fun SportMultipliersScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    var editableList by remember(state.sportMultipliers) { mutableStateOf(state.sportMultipliers) }

    ProfileSubScaffold(title = "Sport Multipliers", onBack = onBack) {
        StrideSyncCard {
            Text(
                text = "Engine weights scale cardiovascular TRIMP; Chassis weights scale mechanical impact (musculoskeletal EMA).",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = viewModel::resetSportMultipliers,
                    modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Reset Defaults") }
                Button(
                    onClick = { viewModel.saveSportMultipliers(editableList, onBack) },
                    modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Save") }
            }
        }

        editableList.forEach { item ->
            StrideSyncCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Run km", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Switch(
                            checked = item.countsAsRunKm,
                            onCheckedChange = { checked ->
                                editableList = editableList.map {
                                    if (it.sportKey == item.sportKey) it.copy(countsAsRunKm = checked) else it
                                }
                            },
                        )
                    }
                }
                Text(
                    text = String.format(Locale.US, "Engine Weight: %.2f", item.engineWeight),
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = colors.enginePrimary,
                )
                Slider(
                    value = item.engineWeight.toFloat(),
                    onValueChange = { next ->
                        val rounded = (next * 20).roundToInt() / 20.0
                        editableList = editableList.map {
                            if (it.sportKey == item.sportKey) it.copy(engineWeight = rounded) else it
                        }
                    },
                    valueRange = 0.2f..1.2f,
                )
                Text(
                    text = String.format(Locale.US, "Chassis Weight: %.2f · Surface %.2f", item.chassisWeight, item.defaultSurfaceFactor),
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = colors.chassisSecondary,
                )
                Slider(
                    value = item.chassisWeight.toFloat(),
                    onValueChange = { next ->
                        val rounded = (next * 20).roundToInt() / 20.0
                        editableList = editableList.map {
                            if (it.sportKey == item.sportKey) it.copy(chassisWeight = rounded) else it
                        }
                    },
                    valueRange = 0.0f..1.4f,
                )
            }
        }
    }
}

@Composable
fun SyncAndBackupScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
    onOpenGarminConnect: () -> Unit = {},
    onOpenFitImport: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current

    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshCredentials()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupToUri(uri, passphrase)
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackupFromUri(uri, passphrase)
        }
    }

    val lastPullStr = remember(state.syncState?.lastPullUtc) {
        state.syncState?.lastPullUtc?.let { epoch ->
            Instant.ofEpochSecond(epoch)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm"))
        } ?: "Never"
    }

    val isConnected = state.credentialsState is RelayCredentialsState.Connected

    ProfileSubScaffold(title = "Sync & .ssbackup", onBack = onBack) {
        // Cloud Relay Sync
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Sync, contentDescription = null, tint = colors.enginePrimary)
                    Text("Cloudflare Relay Sync", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                }
                StrideSyncPill(
                    text = if (isConnected) "Connected" else "Offline",
                    accentColor = if (isConnected) colors.statusReady else colors.textMuted,
                )
            }
            Text(
                text = "Last pull: $lastPullStr · Last recompute: ${state.syncState?.lastRecomputeDate ?: "Pending"} · Imported .FITs: ${state.syncState?.importedFitCount ?: 0}",
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = colors.textSecondary,
            )
            state.syncMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.enginePrimary)
            }
            if (isConnected) {
                Button(
                    onClick = viewModel::triggerRelaySync,
                    enabled = !state.isSyncRunning,
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) {
                    Text(if (state.isSyncRunning) "Syncing..." else "Sync Now")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onOpenGarminConnect,
                        modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) { Text("Connect Garmin") }
                    OutlinedButton(
                        onClick = onOpenFitImport,
                        modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Import .FIT / .zip") }
                }
            }
        }

        // Portable Encrypted .ssbackup
        StrideSyncCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Backup, contentDescription = null, tint = colors.statusReady)
                Text("Encrypted Portable Backup (.ssbackup)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            }
            Text(
                text = "AES-256-GCM encrypted SQLite snapshot using PBKDF2-HMAC-SHA256 (310,000 iterations). Explicitly excludes OAuth and Keystore secrets.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.subtleTint(colors.statusCaution),
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusCaution.copy(alpha = 0.5f)),
            ) {
                Text(
                    text = "Passphrase warning: Minimum 10 characters. Lost passphrases cannot be recovered.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(10.dp),
                )
            }

            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text("Backup Passphrase (>= 10 chars)") },
                visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassphrase = !showPassphrase }) {
                        Icon(
                            imageVector = if (showPassphrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle passphrase visibility",
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (state.backupFeedback.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.enginePrimary)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { exportLauncher.launch("stridesync-backup-${LocalDate.now()}.ssbackup") },
                    enabled = passphrase.length >= 10 && !state.backupFeedback.isBusy,
                    modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Export .ssbackup") }

                OutlinedButton(
                    onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                    enabled = passphrase.length >= 10 && !state.backupFeedback.isBusy,
                    modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Restore") }
            }

            state.backupFeedback.successMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.statusReady)
            }
            state.backupFeedback.errorMessage?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
            }
            if (state.backupFeedback.promptGarminReconnect) {
                Text(
                    text = "Backup restored without OAuth tokens. Reconnect Garmin Connect if syncing live feeds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.statusCaution,
                )
            }
            if (state.backupFeedback.requiresReloadAfterRestore) {
                Button(
                    onClick = {
                        val activity = context as? Activity
                        if (activity != null) {
                            val restart = Intent(activity, activity::class.java)
                            activity.finish()
                            activity.startActivity(restart)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.statusReady,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Reload App with Restored Database") }
            }
        }
    }
}

@Composable
fun GarminConnectScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val isConnected = state.credentialsState is RelayCredentialsState.Connected

    LaunchedEffect(Unit) {
        viewModel.refreshCredentials()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (state.garminAwaitingBrowser && !isConnected) {
            viewModel.verifyGarminConnection()
        } else {
            viewModel.refreshCredentials()
        }
    }

    ProfileSubScaffold(title = "Garmin Connect Relay", onBack = onBack) {
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Relay Status", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                val (label, accent) = when {
                    state.credentialsState is RelayCredentialsState.Connected -> "Connected" to colors.statusReady
                    state.garminAwaitingBrowser -> "Awaiting Auth" to colors.statusCaution
                    state.credentialsState is RelayCredentialsState.RequiresReconnect -> "Reconnect Required" to colors.statusCaution
                    else -> "Disconnected" to colors.textMuted
                }
                StrideSyncPill(text = label, accentColor = accent)
            }

            if (!state.portalVerified && !isConnected) {
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.subtleTint(colors.statusCaution),
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusCaution.copy(alpha = 0.5f)),
                ) {
                    Text(
                        text = "Connect Garmin below to enable Activity, Health, and Training API wireless sync (offline .FIT export works anytime).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else if (isConnected) {
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.subtleTint(colors.statusReady),
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusReady.copy(alpha = 0.5f)),
                ) {
                    Text(
                        text = "Garmin Connect OAuth, Activity sync, Health wellness, and Training API wireless Push to Watch are active via your Cloudflare Worker.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Text(
                text = "Security boundary: Garmin OAuth tokens live encrypted only in Cloudflare D1. Android holds a device-scoped bearer token sealed in AndroidKeyStore AES-256-GCM.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )

            state.garminActionMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.enginePrimary)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { viewModel.connectGarmin(context) },
                    modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text(if (isConnected) "Reconnect" else "Connect Garmin") }

                if (state.garminAwaitingBrowser && !isConnected) {
                    OutlinedButton(
                        onClick = viewModel::verifyGarminConnection,
                        modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Verify") }
                } else {
                    OutlinedButton(
                        onClick = viewModel::disconnectGarmin,
                        modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Disconnect") }
                }
            }
        }
    }
}

@Composable
fun FitImportScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val feedback = state.fitImportFeedback

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importFitDocuments(uris)
        }
    }

    ProfileSubScaffold(title = "Import .FIT / .zip", onBack = onBack) {
        StrideSyncCard {
            Text("Streamed Bulk .FIT Backfill", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                text = "Runs sync automatically from Garmin Connect when linked. Use the picker below to import one or more .FIT files or a Garmin export .zip archive.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Button(
                onClick = { launcher.launch(arrayOf("*/*")) },
                enabled = !feedback.isImporting,
                modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Choose .FIT or .zip Files") }

            if (feedback.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.enginePrimary)
                Text(
                    text = "Scanned ${feedback.scanned} · Imported ${feedback.imported}",
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.enginePrimary,
                )
            }
            feedback.message?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall.tnum(), color = colors.statusReady)
            }
            feedback.error?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
            }
        }
    }
}

@Composable
fun PrivacyAndAiScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val narratorEnabled = state.profile?.coachNarratorEnabled ?: false

    ProfileSubScaffold(title = "Privacy, AI & Legal", onBack = onBack) {
        // Conspicuous Clause 15.10 AI Transparency Statement
        Surface(
            shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
            color = colors.surface,
            border = BorderStroke(1.5.dp, colors.bucketHighAer),
        ) {
            Column(
                modifier = Modifier.padding(StrideSyncDimens.spaceLg),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = colors.bucketHighAer)
                    Text(
                        text = "AI Transparency Statement (Clause 15.10)",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }
                Text(
                    text = "All heart-rate zones, Engine/Chassis load curves, race tapers, personal best detections, and watch workouts are computed deterministically on-device without AI.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Optional CoachNarrator wording is OFF by default. When enabled, only stripped anonymised numeric snapshots pass through the Cloudflare relay under zero-training provider terms; names, emails, Garmin IDs, titles, GPS routes, and .FIT files are never sent.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Text(
                    text = "Every AI-worded card enforces a <= 4 s timeout, an automatic numeric faithfulness verifier (rejecting unverified numbers), an \"AI Summary\" badge, and a \"Show deterministic text\" toggle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }

        // CoachNarrator Opt-In Toggle (OFF by default)
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CoachNarrator AI Wording",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (narratorEnabled) {
                            "Enabled (max 5 calls/UTC day · anonymised numeric snapshot only)"
                        } else {
                            "OFF by default — deterministic coaching templates active"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (narratorEnabled) colors.bucketHighAer else colors.statusReady,
                    )
                }
                Switch(
                    checked = narratorEnabled,
                    onCheckedChange = viewModel::setCoachNarratorEnabled,
                )
            }
        }

        // NZ Privacy Act 2020 Draft Policy (docs/04_sync_security_legal.md §4.9)
        StrideSyncCard {
            Text(
                text = "New Zealand Privacy Policy (Beta Draft)",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            PolicySection(
                "1. Operator & Local-First Storage",
                "StrideSync Beta is operated independently in New Zealand. Your .FIT streams, dual loads, and race plans stay locally on your device. For data access, correction, or deletion inquiries, contact Privacy Officer: robertshanks@hotmail.co.nz.",
            )
            PolicySection(
                "2. Direct & Indirect Collection (NZ IPP 3A)",
                "Direct collection: HR anchors, age, units, and race events entered in-app. Indirect collection (IPP 3A, effective 1 May 2026): if you link Garmin Connect, activity summaries, .FIT files, sleep, HRV, and resting HR are retrieved via Garmin OAuth.",
            )
            PolicySection(
                "3. Purpose & Zero Data Sale",
                "Data is used solely to calculate your training load, readiness, and watch workouts. StrideSync never sells data or serves ads.",
            )
            PolicySection(
                "4. Transient Relay & Cross-Border Disclosure (IPP 12)",
                "Queued Garmin webhooks reside temporarily in Cloudflare D1/R2 and are deleted immediately upon authenticated device ACK (with a 30-day automatic purge fallback).",
            )
            PolicySection(
                "5. Not Medical Advice & LTHR Variance",
                "StrideSync is a fitness planning aid, not medical advice. Individual LTHR and MAF estimates carry physiological variance; consult a clinician for health concerns.",
            )
            PolicySection(
                "6. Security & Portable Backups",
                "Relay bearer credentials are sealed in AndroidKeyStore AES-256-GCM and excluded from Android cloud backup and .ssbackup exports.",
            )
            PolicySection(
                "7. Disconnection & Retention",
                "Disconnecting Garmin deletes relay link tokens and queued events; workout_push_log rows expire after 90 days.",
            )
            PolicySection(
                "8. Access, Correction & Complaints",
                "You may export, edit, or delete local records anytime, and contact the Office of the Privacy Commissioner (privacy.org.nz) regarding privacy concerns.",
            )
            PolicySection(
                "9. Beta & Trademark Notice",
                "StrideSync is an independent small-beta training tool not affiliated with or endorsed by Garmin Ltd.",
            )
        }
    }
}

@Composable
private fun PolicySection(heading: String, body: String) {
    val colors = StrideSyncTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(heading, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text(body, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Spacer(modifier = Modifier.height(4.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UnitAndThemeSheet(
    currentUnits: UnitSystem,
    currentTheme: AppThemeMode,
    onSelectUnits: (UnitSystem) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Units & Appearance", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)

            Text("Measurement Units", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = currentUnits == UnitSystem.METRIC,
                    onClick = { onSelectUnits(UnitSystem.METRIC) },
                    label = { Text("Metric (km, min/km, m)") },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                        selectedLabelColor = colors.enginePrimary,
                    ),
                )
                FilterChip(
                    selected = currentUnits == UnitSystem.IMPERIAL,
                    onClick = { onSelectUnits(UnitSystem.IMPERIAL) },
                    label = { Text("Imperial (mi, min/mi, ft)") },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                        selectedLabelColor = colors.enginePrimary,
                    ),
                )
            }

            Text("Theme", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = currentTheme == AppThemeMode.DARK,
                    onClick = { onSelectTheme(AppThemeMode.DARK) },
                    label = { Text("Dark (#0E1116)") },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                        selectedLabelColor = colors.enginePrimary,
                    ),
                )
                FilterChip(
                    selected = currentTheme == AppThemeMode.LIGHT,
                    onClick = { onSelectTheme(AppThemeMode.LIGHT) },
                    label = { Text("Daylight Light (#F7F9FC)") },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                        selectedLabelColor = colors.enginePrimary,
                    ),
                )
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) { Text("Done") }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSubScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(title, color = colors.textPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary,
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
                .padding(
                    horizontal = StrideSyncDimens.screenHorizontalPadding,
                    vertical = StrideSyncDimens.spaceMd,
                ),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            content()
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
