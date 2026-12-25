package nz.stridesync.ui.records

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.shape.CircleShape
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLineComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.insights.ProvideStrideSyncVicoTheme
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordHistoryModalSheet(
    recordKey: PersonalRecordKey,
    customDistanceM: Double?,
    viewModel: RecordsAndTestsViewModel,
    onOpenActivityDebrief: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        RecordHistoryContent(
            recordKey = recordKey,
            customDistanceM = customDistanceM,
            viewModel = viewModel,
            onOpenActivityDebrief = { actId ->
                onDismiss()
                onOpenActivityDebrief(actId)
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
fun RecordHistoryRouteScreen(
    recordKeyRaw: String,
    viewModel: RecordsAndTestsViewModel,
    onOpenActivityDebrief: (String) -> Unit,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val parsedKey = remember(recordKeyRaw) {
        runCatching { PersonalRecordKey.valueOf(recordKeyRaw) }.getOrDefault(PersonalRecordKey.D_5K)
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("${RecordsAndTestsViewModel.recordKeyDisplayName(parsedKey)} History") },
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
        RecordHistoryContent(
            recordKey = parsedKey,
            customDistanceM = null,
            viewModel = viewModel,
            onOpenActivityDebrief = onOpenActivityDebrief,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(StrideSyncDimens.screenHorizontalPadding),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordHistoryContent(
    recordKey: PersonalRecordKey,
    customDistanceM: Double?,
    viewModel: RecordsAndTestsViewModel,
    onOpenActivityDebrief: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val isLifetime = RecordsAndTestsViewModel.isLifetimeKey(recordKey)

    val matching = remember(state.allConfirmedRecords, recordKey, customDistanceM) {
        state.allConfirmedRecords.filter { row ->
            row.recordKey == recordKey && (customDistanceM == null ||
                kotlin.math.abs((row.customDistanceM ?: 0.0) - customDistanceM) < 5.0)
        }
    }

    val topDistinct = remember(matching, isLifetime) {
        val sorted = if (isLifetime) {
            matching.sortedByDescending { it.valueNumeric }
        } else {
            matching.sortedBy { it.valueNumeric }
        }
        sorted.distinctBy { it.linkedActivityId ?: it.id }.take(10)
    }

    val chronological = remember(matching) {
        matching.sortedBy { it.sortEpochUtc }
    }

    val titleLabel = if (recordKey == PersonalRecordKey.CUSTOM && customDistanceM != null) {
        UnitFormatter.formatDistance(customDistanceM, state.unitSystem)
    } else {
        RecordsAndTestsViewModel.recordKeyDisplayName(recordKey)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$titleLabel Progression", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)

        if (chronological.size >= 2) {
            RecordProgressionVicoChart(
                entries = chronological,
                recordKey = recordKey,
                unitSystem = state.unitSystem,
            )
        } else {
            StrideSyncCard(containerColor = colors.surfaceElevated) {
                Text(
                    text = if (chronological.isEmpty()) "No confirmed entries yet for $titleLabel." else "Log >= 2 entries to view Vico progression curve.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }

        Text(
            text = "Top ${topDistinct.size} Distinct Efforts",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )

        if (topDistinct.isEmpty()) {
            Text("No confirmed records logged.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        } else {
            topDistinct.forEachIndexed { idx, rec ->
                val distM = rec.customDistanceM ?: RecordsAndTestsViewModel.distanceMetersForKey(recordKey)
                val paceLabel = if (!isLifetime && distM != null && distM > 0.0) {
                    UnitFormatter.formatPace(rec.valueNumeric / (distM / 1000.0), state.unitSystem)
                } else null

                val kindBadge = when (rec.entryKind) {
                    PersonalRecordEntryKind.OFFICIAL_RACE -> "Official Race" to colors.statusCaution
                    PersonalRecordEntryKind.TRAINING_SEGMENT -> "Training Segment" to colors.enginePrimary
                    PersonalRecordEntryKind.TEST_RESULT -> "Fitness Test" to colors.bucketHighAer
                    PersonalRecordEntryKind.MANUAL -> "Manual" to colors.textSecondary
                }

                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.surfaceElevated,
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "#${idx + 1}",
                                    style = MaterialTheme.typography.labelLarge.tnum(),
                                    color = colors.textMuted,
                                )
                                Text(
                                    text = RecordsAndTestsViewModel.formatRecordValue(recordKey, rec.valueNumeric, state.unitSystem),
                                    style = MaterialTheme.typography.titleMedium.tnum(),
                                    color = colors.textPrimary,
                                )
                                paceLabel?.let { p ->
                                    Text(
                                        text = "($p)",
                                        style = MaterialTheme.typography.bodySmall.tnum(),
                                        color = colors.enginePrimary,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { viewModel.deletePersonalRecord(rec.id) },
                                modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete record", tint = colors.textMuted)
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            StrideSyncPill(text = kindBadge.first, accentColor = kindBadge.second)
                            StrideSyncPill(text = rec.surface, accentColor = colors.textSecondary)
                            StrideSyncPill(text = "${rec.dateLabel} (${rec.datePrecision.name})", accentColor = colors.textMuted)
                        }

                        rec.eventOrRouteName?.let { evName ->
                            Text(evName, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
                        }

                        rec.linkedActivityId?.let { actId ->
                            TextButton(
                                onClick = { onOpenActivityDebrief(actId) },
                                modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            ) {
                                Text("Open Linked Activity", color = colors.enginePrimary)
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun RecordProgressionVicoChart(
    entries: List<PersonalRecordEntity>,
    recordKey: PersonalRecordKey,
    unitSystem: UnitSystem,
) {
    val colors = StrideSyncTheme.colors
    val producer = remember { CartesianChartModelProducer() }
    val isLifetime = RecordsAndTestsViewModel.isLifetimeKey(recordKey)

    LaunchedEffect(entries, recordKey) {
        val xVals = entries.indices.map { it.toDouble() }
        val yVals = entries.map { e ->
            when (recordKey) {
                PersonalRecordKey.MAX_DIST_M -> e.valueNumeric / 1000.0
                PersonalRecordKey.MAX_DUR_S -> e.valueNumeric / 60.0
                else -> e.valueNumeric
            }
        }
        producer.runTransaction {
            lineModel {
                series(x = xVals, y = yVals, key = "pb_prog")
            }
        }
    }

    val scrollState = rememberVicoScrollState(scrollEnabled = false)
    val zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content)
    val axisLabel = rememberAxisLabelComponent(
        style = TextStyle(color = colors.textMuted, fontSize = 10.sp, fontFeatureSettings = "tnum"),
    )
    val xFormatter = remember(entries) {
        CartesianValueFormatter { _, value, _ ->
            entries.getOrNull(value.toInt())?.dateLabel ?: ""
        }
    }
    val yFormatter = remember(recordKey, isLifetime, unitSystem) {
        CartesianValueFormatter { _, value, _ ->
            when (recordKey) {
                PersonalRecordKey.MAX_DIST_M -> String.format(Locale.US, "%.1fk", value)
                PersonalRecordKey.MAX_DUR_S -> String.format(Locale.US, "%.0fm", value)
                PersonalRecordKey.MAX_ELEV_M -> String.format(Locale.US, "%.0fm", value)
                PersonalRecordKey.MAX_7D_KM -> String.format(Locale.US, "%.0fk", value)
                else -> UnitFormatter.formatDuration(value.toInt())
            }
        }
    }

    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = LineCartesianLayer.LineProvider.series(
                LineCartesianLayer.rememberLine(
                    fill = LineCartesianLayer.LineFill.single(Fill(colors.enginePrimary)),
                    pointProvider = LineCartesianLayer.PointProvider.single(
                        LineCartesianLayer.Point(
                            ShapeComponent(
                                fill = Fill(colors.enginePrimary),
                                shape = CircleShape,
                            ),
                            size = 6.dp,
                        ),
                    ),
                ),
            ),
        ),
        startAxis = VerticalAxis.rememberStart(
            label = axisLabel,
            line = rememberAxisLineComponent(fill = Fill(colors.outlineSubtle), thickness = 1.dp),
            guideline = rememberAxisGuidelineComponent(fill = Fill(colors.outlineSubtle.copy(alpha = 0.5f))),
            valueFormatter = yFormatter,
        ),
        bottomAxis = HorizontalAxis.rememberBottom(
            label = axisLabel,
            line = rememberAxisLineComponent(fill = Fill(colors.outlineSubtle), thickness = 1.dp),
            guideline = null,
            valueFormatter = xFormatter,
        ),
    )

    StrideSyncCard(
        modifier = Modifier.semantics(mergeDescendants = false) {
            contentDescription = "Record progression chart with ${entries.size} entries"
        },
    ) {
        ProvideStrideSyncVicoTheme {
            CartesianChartHost(
                chart = chart,
                modelProducer = producer,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                scrollState = scrollState,
                zoomState = zoomState,
            )
        }
    }
}
