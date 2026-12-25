package nz.stridesync.ui.onboarding

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.navigation
import nz.stridesync.AppContainer
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.engine.coach.CoachingMethodRouter
import nz.stridesync.engine.coach.MafModifier
import nz.stridesync.engine.hr.HrAnchorSource
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.navigation.OnboardingGoalRoute
import nz.stridesync.ui.navigation.OnboardingGraph
import nz.stridesync.ui.navigation.OnboardingHrRoute
import nz.stridesync.ui.navigation.OnboardingImportRoute
import nz.stridesync.ui.navigation.OnboardingMicrocycleRoute
import nz.stridesync.ui.navigation.OnboardingPersonaRoute
import nz.stridesync.ui.navigation.OnboardingWelcomeRoute
import nz.stridesync.ui.navigation.TodayRoute
import nz.stridesync.ui.preferences.AppThemeMode
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

fun NavGraphBuilder.onboardingGraph(
    navController: NavHostController,
    container: AppContainer,
) {
    navigation<OnboardingGraph>(
        startDestination = OnboardingWelcomeRoute,
    ) {
        composable<OnboardingWelcomeRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingWelcomeStep(
                state = state,
                onPrivacyAcceptedChange = vm::setPrivacyAccepted,
                onRestoreBackup = { uri, passphrase ->
                    vm.restoreBackupFromUri(uri, passphrase) {
                        navController.navigate(TodayRoute) {
                            popUpTo(OnboardingGraph) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
                onClearRestoreError = vm::clearRestoreError,
                onNext = { navController.navigate(OnboardingPersonaRoute) },
            )
        }
        composable<OnboardingPersonaRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingPersonaStep(
                state = state,
                onSelectTrack = vm::setPersonaTrack,
                onSelectUnits = vm::setUnitSystem,
                onSelectTheme = vm::setThemeMode,
                onBack = { navController.popBackStack() },
                onNext = { navController.navigate(OnboardingImportRoute) },
            )
        }
        composable<OnboardingImportRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingImportStep(
                state = state,
                onConnectGarmin = vm::connectGarmin,
                onVerifyGarminConnection = vm::verifyGarminConnection,
                onDocumentsSelected = vm::importSelectedDocuments,
                onWeeklyHoursToggle = vm::setWeeklyHoursFallback,
                onWeeklyHoursChange = vm::setWeeklyHoursEstimate,
                onBack = { navController.popBackStack() },
                onNext = { navController.navigate(OnboardingHrRoute) },
            )
        }
        composable<OnboardingHrRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingHrStep(
                state = state,
                onUpdateFields = vm::updateHrFields,
                onEstimateHrFromAge = vm::estimateHrFromAge,
                onSelectMafModifier = vm::setMafModifier,
                onSelectSexBand = vm::setSexBand,
                onBack = { navController.popBackStack() },
                onNext = {
                    if (vm.validateHrStep()) {
                        navController.navigate(OnboardingMicrocycleRoute)
                    }
                },
            )
        }
        composable<OnboardingMicrocycleRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingMicrocycleStep(
                state = state,
                onSelectCycleLength = vm::setMicrocycleLength,
                onApplyPreset = vm::applyMicrocyclePreset,
                onAdjustRunDays = vm::adjustRunDaysPerCycle,
                onCycleDayRole = vm::cyclePinnedDayRole,
                onToggleSportMultipliers = vm::toggleSportMultipliersExpanded,
                onUpdateMultiplier = vm::updateSportMultiplierWeight,
                onBack = { navController.popBackStack() },
                onNext = { navController.navigate(OnboardingGoalRoute) },
            )
        }
        composable<OnboardingGoalRoute> { entry ->
            val vm = sharedOnboardingViewModel(navController, entry, container)
            val state by vm.uiState.collectAsStateWithLifecycle()
            OnboardingGoalStep(
                state = state,
                onToggleGoalRace = vm::setAddGoalRace,
                onUpdateRace = vm::updateGoalRace,
                onBack = { navController.popBackStack() },
                onBuildPlan = {
                    vm.buildPlanAndFinish {
                        navController.navigate(TodayRoute) {
                            popUpTo(OnboardingGraph) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun sharedOnboardingViewModel(
    navController: NavHostController,
    currentEntry: androidx.navigation.NavBackStackEntry,
    container: AppContainer,
): OnboardingViewModel {
    val parentEntry = remember(currentEntry) {
        navController.getBackStackEntry<OnboardingGraph>()
    }
    return viewModel(
        viewModelStoreOwner = parentEntry,
        factory = OnboardingViewModel.factory(container),
    )
}

@Composable
private fun OnboardingStepScaffold(
    stepNumber: Int,
    title: String,
    subtitle: String,
    onBack: (() -> Unit)?,
    primaryLabel: String,
    primaryEnabled: Boolean = true,
    isLoading: Boolean = false,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = StrideSyncDimens.spaceLg, vertical = StrideSyncDimens.spaceMd),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = colors.textPrimary,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Step $stepNumber of 6",
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            color = colors.enginePrimary,
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.textPrimary,
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { stepNumber / 6f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = colors.enginePrimary,
                    trackColor = colors.surfaceElevated,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        },
        bottomBar = {
            Surface(
                color = colors.surface,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = StrideSyncDimens.spaceLg, vertical = StrideSyncDimens.spaceMd),
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceMd),
                ) {
                    if (secondaryLabel != null && onSecondaryClick != null) {
                        OutlinedButton(
                            onClick = onSecondaryClick,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = StrideSyncDimens.minTouchTarget),
                            shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                        ) {
                            Text(secondaryLabel)
                        }
                    }
                    Button(
                        onClick = onPrimaryClick,
                        enabled = primaryEnabled && !isLoading,
                        modifier = Modifier
                            .weight(1.4f)
                            .heightIn(min = StrideSyncDimens.minTouchTarget),
                        shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.onSolidAccent(),
                            )
                        } else {
                            Text(primaryLabel, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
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
            content()
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun OnboardingWelcomeStep(
    state: OnboardingUiState,
    onPrivacyAcceptedChange: (Boolean) -> Unit,
    onRestoreBackup: (Uri, String) -> Unit,
    onClearRestoreError: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var restorePassphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onClearRestoreError()
            pendingRestoreUri = uri
        }
    }

    pendingRestoreUri?.let { pickedUri ->
        AlertDialog(
            onDismissRequest = {
                if (!state.isRestoringBackup) {
                    pendingRestoreUri = null
                    restorePassphrase = ""
                }
            },
            title = { Text("Restore Encrypted .ssbackup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your backup passphrase to restore your previous runs, PBs, and plan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it },
                        label = { Text("Passphrase (>= 10 chars)") },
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
                    if (state.isRestoringBackup) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.enginePrimary)
                    }
                    state.restoreError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onRestoreBackup(pickedUri, restorePassphrase) },
                    enabled = restorePassphrase.length >= 10 && !state.isRestoringBackup,
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingRestoreUri = null
                        restorePassphrase = ""
                    },
                    enabled = !state.isRestoringBackup,
                ) { Text("Cancel") }
            },
        )
    }

    OnboardingStepScaffold(
        stepNumber = 1,
        title = "Welcome to StrideSync",
        subtitle = "Local-first training intelligence for your aerobic engine and running chassis.",
        onBack = null,
        primaryLabel = "Continue",
        primaryEnabled = state.privacyAccepted,
        onPrimaryClick = onNext,
    ) {
        StrideSyncCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = colors.statusReady)
                Text(
                    text = "On-Device Storage First",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }
            Text(
                text = "Your .FIT activity streams, heart-rate zones, dual Engine/Chassis loads, and race plans live locally on your phone. Nothing is sold or shared with advertisers or data brokers.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }

        StrideSyncCard {
            Text(
                text = "NZ Privacy Act (IPP 3A) Notice",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Text(
                text = "Direct input: your HR anchors, age, units, and race goals stay on-device. Indirect collection: if you connect Garmin Connect, activity summaries, .FIT files, sleep, HRV, and resting HR pass transiently through our Cloudflare relay and are deleted once synced to your device.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }

        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "AI Narrative (CoachNarrator)",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                StrideSyncPill(text = "OFF by default", accentColor = colors.statusReady)
            }
            Text(
                text = "Zones, loads, tapers, and workouts are 100% deterministic on-device. Optional AI flashcard wording starts disabled and can be reviewed or toggled anytime under Profile -> Privacy & AI.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }

        Surface(
            onClick = { onPrivacyAcceptedChange(!state.privacyAccepted) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = StrideSyncDimens.minTouchTarget),
            shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
            color = colors.surfaceElevated,
            border = BorderStroke(
                width = if (state.privacyAccepted) 1.5.dp else StrideSyncDimens.hairlineBorder,
                color = if (state.privacyAccepted) colors.enginePrimary else colors.outlineSubtle,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Checkbox(
                    checked = state.privacyAccepted,
                    onCheckedChange = onPrivacyAcceptedChange,
                )
                Text(
                    text = "I understand StrideSync stores data locally, uses deterministic coaching by default, and is not medical advice.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
            }
        }

        OutlinedButton(
            onClick = { restoreLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = StrideSyncDimens.minTouchTarget),
            shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
        ) {
            Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text("Already a StrideSync runner? Restore .ssbackup")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingPersonaStep(
    state: OnboardingUiState,
    onSelectTrack: (PersonaTrack) -> Unit,
    onSelectUnits: (UnitSystem) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    OnboardingStepScaffold(
        stepNumber = 2,
        title = "Choose Your Track",
        subtitle = "Switch anytime from the top bar without losing or mutating your training history.",
        onBack = onBack,
        primaryLabel = "Continue",
        onPrimaryClick = onNext,
    ) {
        PersonaChoiceCard(
            title = "Build My Engine (Track A)",
            badge = "Plain Verdict & MAF",
            description = "Simple traffic-light daily verdict, one clear heart-rate ceiling, and safe aerobic progression without CTL/TSB jargon.",
            selected = state.personaTrack == PersonaTrack.ENGINE_BUILDER,
            accent = colors.enginePrimary,
            onClick = { onSelectTrack(PersonaTrack.ENGINE_BUILDER) },
        )

        PersonaChoiceCard(
            title = "Chase a Number (Track B)",
            badge = "Dual Engine & Chassis",
            description = "Readiness score, separate Engine (42d) vs Chassis (28d) Form pills, structured interval targets, and race-taper curves.",
            selected = state.personaTrack == PersonaTrack.TIME_GOAL,
            accent = colors.chassisSecondary,
            onClick = { onSelectTrack(PersonaTrack.TIME_GOAL) },
        )

        StrideSyncCard {
            Text("Units", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                SelectionChip(
                    label = "Metric (km, min/km, m)",
                    selected = state.unitSystem == UnitSystem.METRIC,
                    onClick = { onSelectUnits(UnitSystem.METRIC) },
                )
                SelectionChip(
                    label = "Imperial (mi, min/mi, ft)",
                    selected = state.unitSystem == UnitSystem.IMPERIAL,
                    onClick = { onSelectUnits(UnitSystem.IMPERIAL) },
                )
            }
        }

        StrideSyncCard {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                SelectionChip(
                    label = "Dark (Default)",
                    selected = state.themeMode == AppThemeMode.DARK,
                    onClick = { onSelectTheme(AppThemeMode.DARK) },
                )
                SelectionChip(
                    label = "Daylight Light",
                    selected = state.themeMode == AppThemeMode.LIGHT,
                    onClick = { onSelectTheme(AppThemeMode.LIGHT) },
                )
            }
        }
    }
}

@Composable
private fun PersonaChoiceCard(
    title: String,
    badge: String,
    description: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp),
        shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
        color = if (selected) colors.subtleTint(accent) else colors.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else StrideSyncDimens.hairlineBorder,
            color = if (selected) accent else colors.outlineSubtle,
        ),
    ) {
        Column(
            modifier = Modifier.padding(StrideSyncDimens.spaceLg),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                StrideSyncPill(text = badge, accentColor = accent)
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingImportStep(
    state: OnboardingUiState,
    onConnectGarmin: (android.content.Context) -> Unit,
    onVerifyGarminConnection: () -> Unit,
    onDocumentsSelected: (List<Uri>) -> Unit,
    onWeeklyHoursToggle: (Boolean) -> Unit,
    onWeeklyHoursChange: (Float) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            onDocumentsSelected(uris)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (state.garminAwaitingBrowser && !state.garminConnected) {
            onVerifyGarminConnection()
        }
    }

    OnboardingStepScaffold(
        stepNumber = 3,
        title = "Connect & Import History",
        subtitle = "Link Garmin Connect or import historical .FIT files / Garmin export .zip archives.",
        onBack = onBack,
        primaryLabel = "Continue",
        primaryEnabled = !state.isImporting,
        onPrimaryClick = onNext,
    ) {
        // Garmin Connect OAuth Card
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    Icon(Icons.Rounded.Watch, contentDescription = null, tint = colors.enginePrimary)
                    Text("Garmin Connect Relay", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                }
                StrideSyncPill(
                    text = when {
                        state.garminConnected -> "Connected"
                        state.garminAwaitingBrowser -> "Awaiting Auth"
                        !state.portalVerified -> "Pending portal approval"
                        else -> "Not linked"
                    },
                    accentColor = when {
                        state.garminConnected -> colors.statusReady
                        state.garminAwaitingBrowser || !state.portalVerified -> colors.statusCaution
                        else -> colors.textMuted
                    },
                )
            }
            Text(
                text = if (!state.portalVerified) {
                    "Authorise Garmin Connect below when using your Cloudflare relay, or import local .FIT/.zip files right away."
                } else {
                    "Authorise read-only activity & wellness delivery via Chrome Custom Tab."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            if (state.garminBannerNote != null) {
                Text(
                    text = state.garminBannerNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.garminConnected) colors.statusReady else colors.statusCaution,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                OutlinedButton(
                    onClick = { onConnectGarmin(context) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                ) {
                    Text(if (state.garminConnected) "Reconnect" else "Connect Garmin")
                }
                if (state.garminAwaitingBrowser && !state.garminConnected) {
                    Button(
                        onClick = onVerifyGarminConnection,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = StrideSyncDimens.minTouchTarget),
                        shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        Text("Verify")
                    }
                }
            }
        }

        // Bulk .FIT / .zip SAF Import Card
        StrideSyncCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = colors.enginePrimary)
                Text("Bulk .FIT / .zip Import", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            }
            Text(
                text = "Pick one or more .FIT runs, or a Garmin Connect bulk export .zip archive. Imported and compressed on background threads.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )

            Button(
                onClick = { safLauncher.launch(arrayOf("*/*")) },
                enabled = !state.isImporting,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = StrideSyncDimens.minTouchTarget),
                shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.enginePrimary,
                    contentColor = colors.onSolidAccent(),
                ),
            ) {
                Text("Import .FIT or .zip Files")
            }

            if (state.isImporting) {
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = colors.enginePrimary,
                    trackColor = colors.surfaceElevated,
                )
                Text(
                    text = "Scanning: ${state.importFilesScanned} files · Imported: ${state.importSucceededCount}",
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = colors.enginePrimary,
                )
            }

            if (state.importCompleted || state.importSucceededCount > 0) {
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.subtleTint(colors.statusReady),
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusReady.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.statusReady)
                        Text(
                            text = "${state.importSucceededCount} activities imported (${state.importMergedCount} merged) · ${state.importRecomputedDays} days computed",
                            style = MaterialTheme.typography.bodyMedium.tnum(),
                            color = colors.textPrimary,
                        )
                    }
                }
            }

            if (state.importError != null) {
                Text(
                    text = state.importError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.statusAlert,
                )
            }
        }

        // Weekly-hours cold-start option (seeded_ctl_estimate)
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cold-Start Weekly Hours",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Estimate starting Engine fitness if you have no .FIT files yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Switch(
                    checked = state.useWeeklyHoursFallback,
                    onCheckedChange = onWeeklyHoursToggle,
                )
            }
            if (state.useWeeklyHoursFallback || state.importSucceededCount == 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    listOf(2.0f to "Beginner (2 h)", 4.0f to "Regular (4 h)", 7.0f to "High Vol (7 h)").forEach { (hrs, label) ->
                        SelectionChip(
                            label = label,
                            selected = kotlin.math.abs(state.weeklyHoursEstimate - hrs) < 0.2f,
                            onClick = { onWeeklyHoursChange(hrs) },
                        )
                    }
                }
                val seededCtl = (state.weeklyHoursEstimate * 10.0f).roundToInt()
                Text(
                    text = String.format(
                        Locale.US,
                        "Recent running volume: %.1f h/wk (seeds Engine CTL ~ %d)",
                        state.weeklyHoursEstimate,
                        seededCtl,
                    ),
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.enginePrimary,
                )
                Slider(
                    value = state.weeklyHoursEstimate,
                    onValueChange = onWeeklyHoursChange,
                    valueRange = 0.5f..15.0f,
                    steps = 28,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingHrStep(
    state: OnboardingUiState,
    onUpdateFields: (String?, String?, String?, String?) -> Unit,
    onEstimateHrFromAge: () -> Unit,
    onSelectMafModifier: (MafModifier) -> Unit,
    onSelectSexBand: (SexCoefficientBand) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val resolution = state.hrZoneResolution
    val estimatedMaxHr = (208.0 - 0.7 * state.ageYears).roundToInt().coerceIn(135, 220)

    OnboardingStepScaffold(
        stepNumber = 4,
        title = "HR Anchors & MAF Basics",
        subtitle = "Zones resolve strictly from Friel %LTHR first, then Karvonen HRR or %MaxHR.",
        onBack = onBack,
        primaryLabel = "Continue",
        onPrimaryClick = onNext,
    ) {
        if (state.zonesDetectedFromFit) {
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.subtleTint(colors.statusReady),
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusReady.copy(alpha = 0.5f)),
            ) {
                Text(
                    text = "Auto-filled from your imported .FIT zones_target data. Confirm or adjust below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else if (state.lthrBpm == null && state.maxHrBpm == null) {
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.subtleTint(colors.statusCaution),
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusCaution.copy(alpha = 0.5f)),
            ) {
                Text(
                    text = "Don't know your thresholds yet? Tap Estimate Max HR below (Tanaka formula from age).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceMd),
            ) {
                OutlinedTextField(
                    value = state.lthrText,
                    onValueChange = { onUpdateFields(it, null, null, null) },
                    label = { Text("LTHR (bpm)") },
                    placeholder = { Text("e.g. 165") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = state.maxHrText,
                    onValueChange = { onUpdateFields(null, it, null, null) },
                    label = { Text("Max HR (bpm)") },
                    placeholder = { Text("e.g. $estimatedMaxHr") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceMd),
            ) {
                OutlinedTextField(
                    value = state.restingHrText,
                    onValueChange = { onUpdateFields(null, null, it, null) },
                    label = { Text("Resting HR") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = state.ageYearsText,
                    onValueChange = { onUpdateFields(null, null, null, it) },
                    label = { Text("Age (years)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedButton(
                onClick = onEstimateHrFromAge,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = StrideSyncDimens.minTouchTarget),
                shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(8.dp))
                Text("Estimate Max HR from Age ($estimatedMaxHr bpm)", style = MaterialTheme.typography.labelLarge.tnum())
            }

            if (state.hrValidationError != null) {
                Text(
                    text = state.hrValidationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.statusAlert,
                )
            }
        }

        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("MAF 180-Age Modifier", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                StrideSyncPill(
                    text = "Ceiling ${state.mafCeilingBpm} bpm",
                    accentColor = colors.enginePrimary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                val options = listOf(
                    MafModifier.INJURY_OR_ILLNESS_RECOVERING to "-10 Recovering",
                    MafModifier.INCONSISTENT_OR_BEGINNER to "-5 Beginner",
                    MafModifier.STEADY_HEALTHY to "0 Healthy",
                    MafModifier.VETERAN_TWO_PLUS_YEARS to "+5 Veteran",
                )
                options.forEach { (mod, label) ->
                    SelectionChip(
                        label = label,
                        selected = state.mafModifier == mod,
                        onClick = { onSelectMafModifier(mod) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text("TRIMP Sex Coefficient Band", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                listOf(
                    SexCoefficientBand.NEUTRAL to "Neutral (1.80)",
                    SexCoefficientBand.FEMALE to "Female (1.67)",
                    SexCoefficientBand.MALE to "Male (1.92)",
                ).forEach { (band, label) ->
                    SelectionChip(
                        label = label,
                        selected = state.sexBand == band,
                        onClick = { onSelectSexBand(band) },
                    )
                }
            }
        }

        if (resolution.anchorSource != HrAnchorSource.PROMPT_MANUAL && resolution.zones.isNotEmpty()) {
            StrideSyncCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Resolved 5-Zone Preview", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    StrideSyncPill(text = resolution.anchorSource.name, accentColor = colors.statusReady)
                }
                resolution.zones.forEach { band ->
                    val rangeText = if (band.maxBpmInclusive != null) {
                        "${band.minBpmInclusive}–${band.maxBpmInclusive} bpm"
                    } else {
                        "${band.minBpmInclusive}+ bpm"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(band.zone.name, style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                        Text(rangeText, style = MaterialTheme.typography.bodyMedium.tnum(), color = colors.enginePrimary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingMicrocycleStep(
    state: OnboardingUiState,
    onSelectCycleLength: (Int) -> Unit,
    onApplyPreset: (Int, Int) -> Unit,
    onAdjustRunDays: (Int) -> Unit,
    onCycleDayRole: (Int) -> Unit,
    onToggleSportMultipliers: () -> Unit,
    onUpdateMultiplier: (String, Double?, Double?) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    OnboardingStepScaffold(
        stepNumber = 5,
        title = "Rolling Cycle & Sports",
        subtitle = "StrideSync schedules rolling cycles (7–14 days) so long runs and quality sessions breathe.",
        onBack = onBack,
        primaryLabel = "Continue",
        onPrimaryClick = onNext,
    ) {
        StrideSyncCard {
            Text("Quick Presets", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                listOf(
                    (7 to 4) to "7d · 4 runs",
                    (10 to 5) to "10d · 5 runs",
                    (12 to 6) to "12d · 6 runs",
                    (14 to 7) to "14d · 7 runs",
                ).forEach { (pair, label) ->
                    SelectionChip(
                        label = label,
                        selected = state.microcycleLengthDays == pair.first && state.runDaysPerCycle == pair.second,
                        onClick = { onApplyPreset(pair.first, pair.second) },
                    )
                }
            }

            HorizontalDivider(color = colors.outlineSubtle, modifier = Modifier.padding(vertical = 4.dp))

            Text("Microcycle Length", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                listOf(7, 10, 12, 14).forEach { days ->
                    SelectionChip(
                        label = "$days days",
                        selected = state.microcycleLengthDays == days,
                        onClick = { onSelectCycleLength(days) },
                    )
                }
            }

            HorizontalDivider(color = colors.outlineSubtle, modifier = Modifier.padding(vertical = 4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Run Days per Cycle", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        text = "${state.runDaysPerCycle} runs across ${state.microcycleLengthDays} days",
                        style = MaterialTheme.typography.bodySmall.tnum(),
                        color = colors.textSecondary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onAdjustRunDays(-1) },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                    ) { Text("-") }
                    Text(
                        text = "${state.runDaysPerCycle}",
                        style = MaterialTheme.typography.headlineSmall.tnum(),
                        color = colors.textPrimary,
                    )
                    OutlinedButton(
                        onClick = { onAdjustRunDays(1) },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                    ) { Text("+") }
                }
            }
        }

        StrideSyncCard {
            Text("Pinned Days (Tap to Cycle)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                text = "Tap any slot to rotate between Flexible Run, Pinned Cross-Train, or Pinned Rest.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                (1..state.microcycleLengthDays).forEach { day ->
                    val role = state.pinnedDayRoles[day] ?: PinnedDayRole.RUN_FLEX
                    val (roleLabel, accent) = when (role) {
                        PinnedDayRole.RUN_FLEX -> "D$day · Run" to colors.enginePrimary
                        PinnedDayRole.CROSS_TRAIN -> "D$day · XT" to colors.bucketHighAer
                        PinnedDayRole.REST -> "D$day · Rest" to colors.statusCaution
                    }
                    Surface(
                        onClick = { onCycleDayRole(day) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                        color = colors.subtleTint(accent),
                        border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.6f)),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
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
        }

        // Expandable sport_multipliers
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sport Multipliers", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(
                        text = "Engine vs Chassis weighting for cross-training & surfaces",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(
                    onClick = onToggleSportMultipliers,
                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                ) {
                    Icon(
                        imageVector = if (state.sportMultipliersExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Toggle sport multipliers",
                        tint = colors.textPrimary,
                    )
                }
            }

            if (state.sportMultipliersExpanded) {
                HorizontalDivider(color = colors.outlineSubtle)
                state.sportMultipliers.forEach { sport ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(sport.label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Eng %.2f · Cha %.2f",
                                    sport.engineWeight,
                                    sport.chassisWeight,
                                ),
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.enginePrimary,
                            )
                        }
                        Slider(
                            value = sport.chassisWeight.toFloat(),
                            onValueChange = { nextCha ->
                                onUpdateMultiplier(sport.sportKey, null, (nextCha * 20).roundToInt() / 20.0)
                            },
                            valueRange = 0f..1.4f,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OnboardingGoalStep(
    state: OnboardingUiState,
    onToggleGoalRace: (Boolean) -> Unit,
    onUpdateRace: (String?, String?, RaceDistanceCategory?, Boolean, String?, String?, Boolean?) -> Unit,
    onBack: () -> Unit,
    onBuildPlan: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val methodPreview = state.methodDecisionPreview()
    var showDatePicker by remember { mutableStateOf(false) }

    if (showDatePicker) {
        val initialMillis = runCatching {
            LocalDate.parse(state.raceDateIso).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrElse { System.currentTimeMillis() + 84L * 86400L * 1000L }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            onUpdateRace(null, picked.toString(), null, false, null, null, null)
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

    OnboardingStepScaffold(
        stepNumber = 6,
        title = "Goal Race & Method",
        subtitle = "Add an optional PRIMARY_A goal race or train for steady aerobic fitness.",
        onBack = onBack,
        primaryLabel = "Build My Plan",
        isLoading = state.isBuildingPlan,
        onPrimaryClick = onBuildPlan,
    ) {
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.DirectionsRun, contentDescription = null, tint = colors.enginePrimary)
                    Text("Add Goal Race (PRIMARY_A)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                }
                Switch(
                    checked = state.addGoalRace,
                    onCheckedChange = onToggleGoalRace,
                )
            }

            if (state.addGoalRace) {
                OutlinedTextField(
                    value = state.raceName,
                    onValueChange = { onUpdateRace(it, null, null, false, null, null, null) },
                    label = { Text("Race Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Target Date: ${state.raceDateIso}", style = MaterialTheme.typography.labelLarge.tnum())
                }

                Text("Distance", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    listOf(
                        RaceDistanceCategory.FIVE_K to "5 km",
                        RaceDistanceCategory.TEN_K to "10 km",
                        RaceDistanceCategory.HALF_MARATHON to "Half",
                        RaceDistanceCategory.MARATHON to "Marathon",
                    ).forEach { (cat, label) ->
                        SelectionChip(
                            label = label,
                            selected = state.raceDistancePreset == cat,
                            onClick = { onUpdateRace(null, null, cat, false, null, null, null) },
                        )
                    }
                    SelectionChip(
                        label = "Custom",
                        selected = state.raceDistancePreset == null,
                        onClick = { onUpdateRace(null, null, null, true, null, null, null) },
                    )
                }

                if (state.raceDistancePreset == null) {
                    OutlinedTextField(
                        value = state.customDistanceKmText,
                        onValueChange = { onUpdateRace(null, null, null, true, it, null, null) },
                        label = { Text("Custom Distance (km)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Method Router Preview
        StrideSyncCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Method Router Pick", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                StrideSyncPill(text = methodPreview.method.name, accentColor = colors.bucketHighAer)
            }
            Text(
                text = "Target Load Focus: Low ${methodPreview.targetBand.lowPctRange.first}–${methodPreview.targetBand.lowPctRange.last}% · High ${methodPreview.targetBand.highPctRange.first}–${methodPreview.targetBand.highPctRange.last}% · Anaer ${methodPreview.targetBand.anaerPctRange.first}–${methodPreview.targetBand.anaerPctRange.last}%",
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = colors.textSecondary,
            )
            methodPreview.guidanceNotes.forEach { note ->
                Text("• $note", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }

            if (state.personaTrack == PersonaTrack.TIME_GOAL) {
                HorizontalDivider(color = colors.outlineSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Opt in to Norwegian Sub-Threshold", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(
                            text = "Requires >= 7 h/wk & 6 runs/wk + 6m base.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Switch(
                        checked = state.norwegianOptIn,
                        onCheckedChange = { onUpdateRace(null, null, null, false, null, null, it) },
                    )
                }
                if (state.norwegianOptIn) {
                    Text(
                        text = CoachingMethodRouter.NORWEGIAN_LACTATE_CAUTION,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.statusCaution,
                    )
                }
            }
        }

        // Plan Summary Snapshot
        StrideSyncCard(containerColor = colors.surfaceElevated) {
            Text("Plan Summary", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            val z2Upper = state.hrZoneResolution.zones.getOrNull(1)?.maxBpmInclusive ?: state.mafCeilingBpm
            Text(
                text = "Track: ${if (state.personaTrack == PersonaTrack.ENGINE_BUILDER) "Build My Engine" else "Chase a Number"} · " +
                    "Schedule: ${state.runDaysPerCycle} runs / ${state.microcycleLengthDays} days",
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = colors.textSecondary,
            )
            Text(
                text = "Easy HR Ceiling <= $z2Upper bpm · Goal: ${if (state.addGoalRace) "${state.raceName} (${state.raceDateIso})" else "General Fitness (12 wk)"}",
                style = MaterialTheme.typography.bodySmall.tnum(),
                color = colors.enginePrimary,
            )
        }

        // Garmin dual-taper note
        Surface(
            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
            color = colors.subtleTint(colors.statusCaution),
            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.statusCaution.copy(alpha = 0.5f)),
        ) {
            Text(
                text = "Dual-Taper Note: Keep Garmin Connect's Race Calendar empty so Garmin's built-in taper does not override StrideSync's Engine & Chassis taper.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
                modifier = Modifier.padding(12.dp),
            )
        }

        if (state.buildError != null) {
            Text(
                text = state.buildError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusAlert,
            )
        }
    }
}

@Composable
private fun SelectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelLarge.tnum()) },
        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.subtleTint(colors.enginePrimary),
            selectedLabelColor = colors.enginePrimary,
        ),
    )
}
