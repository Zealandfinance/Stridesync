package nz.stridesync.ui.plan

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Terrain
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.ParsedGpxCourse
import nz.stridesync.engine.taper.ParsedIcsEvent
import nz.stridesync.engine.taper.RaceEventSpec
import nz.stridesync.engine.taper.TaperEngine
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventImportModalSheet(
    viewModel: PlanViewModel,
    onDismiss: () -> Unit,
    onOpenRaceEditorWithDraft: (RaceEventDraft) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        EventImportContent(
            viewModel = viewModel,
            onOpenRaceEditorWithDraft = { draft ->
                onDismiss()
                onOpenRaceEditorWithDraft(draft)
            },
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventImportRouteScreen(
    viewModel: PlanViewModel,
    onBack: () -> Unit,
    onOpenRaceEditorWithDraft: (RaceEventDraft) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    var pendingDraftForEditor by remember { mutableStateOf<RaceEventDraft?>(null) }

    pendingDraftForEditor?.let { draft ->
        RaceEventEditorModalSheet(
            initialDraft = draft,
            viewModel = viewModel,
            onDismiss = { pendingDraftForEditor = null },
        )
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Import Race Event") },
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
        EventImportContent(
            viewModel = viewModel,
            onOpenRaceEditorWithDraft = { draft ->
                pendingDraftForEditor = draft
                onOpenRaceEditorWithDraft(draft)
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(StrideSyncDimens.screenHorizontalPadding),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventImportContent(
    viewModel: PlanViewModel,
    onOpenRaceEditorWithDraft: (RaceEventDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Manual, 1 = .ics, 2 = GPX
    var icsRawText by remember { mutableStateOf("") }
    var parsedIcs by remember { mutableStateOf<List<ParsedIcsEvent>>(emptyList()) }
    var icsError by remember { mutableStateOf<String?>(null) }

    var gpxRawText by remember { mutableStateOf("") }
    var parsedGpx by remember { mutableStateOf<ParsedGpxCourse?>(null) }
    var gpxError by remember { mutableStateOf<String?>(null) }
    var gpxDateIso by remember { mutableStateOf(LocalDate.now().plusWeeks(8).toString()) }

    val icsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (content.isNullOrBlank()) {
                icsError = "Unable to read .ics file."
            } else {
                icsRawText = content
                parsedIcs = viewModel.parseIcsText(content)
                icsError = if (parsedIcs.isEmpty()) "No VEVENT entries found in .ics file." else null
            }
        }
    }

    val gpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (content.isNullOrBlank()) {
                gpxError = "Unable to read .gpx file."
            } else {
                gpxRawText = content
                parsedGpx = viewModel.parseGpxText(content, "Imported GPX Course")
                gpxError = if (parsedGpx == null || parsedGpx?.trackPointCount == 0) {
                    "No trackpoints found in .gpx file."
                } else null
            }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Add or Import Event", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)

        val tabs = listOf("Manual", ".ics File", "GPX Route")
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
        ) {
            tabs.forEachIndexed { idx, label ->
                SegmentedButton(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        when (selectedTab) {
            0 -> {
                StrideSyncCard {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.EditCalendar, contentDescription = null, tint = colors.enginePrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Manual Race Setup", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = "Configure A/B/C priority, B-mode (Train Through vs Mini-Taper), and taper/recovery windows.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Button(
                        onClick = { onOpenRaceEditorWithDraft(RaceEventDraft()) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        Text("Open Race Editor")
                    }
                }
            }

            1 -> {
                StrideSyncCard {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = colors.enginePrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(".ics Calendar Parser", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = "Reads VEVENT summary, date, and distance/gain hints from race calendar invites.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { icsLauncher.launch(arrayOf("text/calendar", "*/*")) },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null)
                            Spacer(Modifier.padding(start = 6.dp))
                            Text("Pick .ics")
                        }
                        OutlinedButton(
                            onClick = {
                                val sample = SAMPLE_ICS
                                icsRawText = sample
                                parsedIcs = viewModel.parseIcsText(sample)
                                icsError = null
                            },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Load Sample") }
                    }

                    OutlinedTextField(
                        value = icsRawText,
                        onValueChange = { raw ->
                            icsRawText = raw
                            parsedIcs = viewModel.parseIcsText(raw)
                            icsError = if (raw.isNotBlank() && parsedIcs.isEmpty()) "No valid VEVENT blocks parsed." else null
                        },
                        label = { Text("Or paste .ics content") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    icsError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
                    }

                    parsedIcs.forEach { ev ->
                        Surface(
                            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                            color = colors.surfaceElevated,
                            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(ev.summary, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                val distLabel = ev.inferredDistanceM?.let {
                                    UnitFormatter.formatDistance(it.toDouble(), state.unitSystem)
                                } ?: "Distance unspecified (defaults 10 km)"
                                Text(
                                    text = "${ev.date} · $distLabel" +
                                        (ev.inferredElevationGainM?.let { " · +${it.toInt()}m" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall.tnum(),
                                    color = colors.textSecondary,
                                )
                                Button(
                                    onClick = {
                                        onOpenRaceEditorWithDraft(
                                            RaceEventDraft(
                                                name = ev.summary,
                                                eventDateLocal = ev.date.toString(),
                                                distanceM = ev.inferredDistanceM ?: 10_000,
                                                elevationGainM = ev.inferredElevationGainM,
                                                sportKey = if ((ev.inferredElevationGainM ?: 0.0) >= 300.0) "TRAIL_RUN" else "ROAD_RUN",
                                                priority = EventPriority.PRIMARY_A,
                                                source = RaceEventSource.ICS_IMPORT,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.enginePrimary,
                                        contentColor = colors.onSolidAccent(),
                                    ),
                                ) { Text("Configure in Editor") }
                            }
                        }
                    }
                }
            }

            else -> {
                StrideSyncCard {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Terrain, contentDescription = null, tint = colors.chassisSecondary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("GPX Distance + Elevation Importer", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = "Calculates course distance and positive vertical climb to auto-apply Trail/Hilly taper buffers (+2–4 d).",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { gpxLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f).heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null)
                            Spacer(Modifier.padding(start = 6.dp))
                            Text("Pick .gpx")
                        }
                        OutlinedButton(
                            onClick = {
                                gpxRawText = SAMPLE_GPX
                                parsedGpx = viewModel.parseGpxText(SAMPLE_GPX, "Mountain Trail 21k")
                                gpxError = null
                            },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) { Text("Load Sample") }
                    }

                    OutlinedTextField(
                        value = gpxRawText,
                        onValueChange = { raw ->
                            gpxRawText = raw
                            parsedGpx = if (raw.isBlank()) null else viewModel.parseGpxText(raw, "Imported GPX Course")
                            gpxError = if (raw.isNotBlank() && parsedGpx == null) "Invalid GPX XML." else null
                        },
                        label = { Text("Or paste .gpx XML") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    gpxError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = colors.statusAlert)
                    }

                    parsedGpx?.let { course ->
                        val trailBuffer = TaperEngine.trailExtraBufferDays(
                            RaceEventSpec(
                                id = "gpx-preview",
                                name = course.name,
                                date = LocalDate.now().plusWeeks(8),
                                distance = PlanViewModel.distanceCategoryForMeters(course.distanceMeters),
                                priority = EventPriority.PRIMARY_A,
                                isTrailOrHilly = course.inferredTrail,
                                elevationGainMeters = course.elevationGainMeters,
                            ),
                        )
                        Surface(
                            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                            color = colors.surfaceElevated,
                            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(course.name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                Text(
                                    text = "${UnitFormatter.formatDistance(course.distanceMeters.toDouble(), state.unitSystem)} · " +
                                        "+${UnitFormatter.formatElevation(course.elevationGainMeters, UnitSystem.METRIC)} gain · " +
                                        "${course.trackPointCount} pts",
                                    style = MaterialTheme.typography.bodySmall.tnum(),
                                    color = colors.enginePrimary,
                                )
                                if (trailBuffer > 0) {
                                    StrideSyncPill(
                                        text = "Trail/Hilly Buffer: +${trailBuffer}d pre & post",
                                        accentColor = colors.chassisSecondary,
                                    )
                                }
                                OutlinedTextField(
                                    value = gpxDateIso,
                                    onValueChange = { gpxDateIso = it },
                                    label = { Text("Event Date (YYYY-MM-DD)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    onClick = {
                                        onOpenRaceEditorWithDraft(
                                            RaceEventDraft(
                                                name = course.name,
                                                eventDateLocal = gpxDateIso,
                                                distanceM = course.distanceMeters.coerceAtLeast(400),
                                                elevationGainM = course.elevationGainMeters,
                                                sportKey = if (course.inferredTrail) "TRAIL_RUN" else "ROAD_RUN",
                                                priority = EventPriority.PRIMARY_A,
                                                source = RaceEventSource.GPX_COURSE,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.enginePrimary,
                                        contentColor = colors.onSolidAccent(),
                                    ),
                                ) { Text("Configure in Editor") }
                            }
                        }
                    }
                }
            }
        }

        // Disabled Garmin Race Sync row stubbing GarminEventAdapter
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
            color = colors.surfaceElevated.copy(alpha = 0.7f),
            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.Watch, contentDescription = null, tint = colors.textMuted)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.garminEventSyncLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textMuted,
                    )
                    Text(
                        text = "GarminEventAdapter remains disabled until Starter Developer Portal constants are verified.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
                Icon(Icons.Rounded.Lock, contentDescription = "Awaiting portal confirmation", tint = colors.textMuted)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

private val SAMPLE_ICS = """
    BEGIN:VCALENDAR
    VERSION:2.0
    BEGIN:VEVENT
    UID:sample-rotorua-2027
    DTSTART;VALUE=DATE:${LocalDate.now().plusWeeks(10).toString().replace("-", "")}
    SUMMARY:Rotorua Lakeside 21.1 km
    DESCRIPTION:Scenic loop with 320m gain
    LOCATION:Rotorua, NZ
    END:VEVENT
    END:VCALENDAR
""".trimIndent()

private val SAMPLE_GPX = """
    <?xml version="1.0" encoding="UTF-8"?>
    <gpx version="1.1">
      <metadata><name>Port Hills Trail 15k</name></metadata>
      <trk><trkseg>
        <trkpt lat="-43.5800" lon="172.6500"><ele>120.0</ele></trkpt>
        <trkpt lat="-43.5950" lon="172.6600"><ele>310.0</ele></trkpt>
        <trkpt lat="-43.6100" lon="172.6750"><ele>510.0</ele></trkpt>
        <trkpt lat="-43.6250" lon="172.6850"><ele>280.0</ele></trkpt>
      </trkseg></trk>
    </gpx>
""".trimIndent()
