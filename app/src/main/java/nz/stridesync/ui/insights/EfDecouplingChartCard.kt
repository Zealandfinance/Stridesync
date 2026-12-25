package nz.stridesync.ui.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLineComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.columnModel
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.decoration.HorizontalLine
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayerPadding
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.DashedShape
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

private val EfPointsExtraKey = ExtraStore.Key<List<EfPointUi>>()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EfDecouplingChartCard(
    state: EfChartUiState,
    unitSystem: UnitSystem,
    timeframe: InsightsTimeframe,
    baselineConfidence: BaselineConfidence,
    trackedDays: Int,
    viewport: ChartViewportState,
    isFullscreen: Boolean,
    onSelectTimeframe: (InsightsTimeframe) -> Unit,
    onSelectTab: (EfChartTab) -> Unit,
    onSelectDurationFilter: (EfDurationFilter) -> Unit,
    onToggleExcludeHeat: () -> Unit,
    onTogglePan: () -> Unit,
    onVisibleDatesChanged: (String, String) -> Unit,
    onInspectPoint: (activityId: String?, localDate: String?) -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
    onExpand: () -> Unit,
    onOpenGlossary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors

    val activePoint = remember(state.points, state.inspectedActivityId, viewport.inspectedDate) {
        state.inspectedActivityId?.let { id -> state.points.firstOrNull { it.activityId == id } }
            ?: viewport.inspectedDate?.let { d -> state.points.firstOrNull { it.localDate == d } }
            ?: state.points.lastOrNull()
    }

    val talkBackSummary = remember(state, activePoint, timeframe) {
        if (state.points.isEmpty()) {
            "Aerobic Efficiency and Decoupling chart. No qualifying steady runs in ${timeframe.label}."
        } else {
            val latest = activePoint ?: state.points.last()
            "Aerobic Efficiency and Decoupling chart showing ${state.activeTab.name}, ${state.points.size} qualifying steady runs. " +
                "Selected ${latest.localDate}: EF ${String.format(Locale.US, "%.2f", latest.efficiencyFactor)}, " +
                "Decoupling ${latest.decouplingPct?.let { String.format(Locale.US, "%.1f percent", it) } ?: "unavailable"}."
        }
    }

    InsightsChartShell(
        title = "Aerobic Efficiency & Decoupling",
        subtitle = "Steady-state pace per heartbeat (EF) & Pa:HR drift",
        baselineConfidence = baselineConfidence,
        trackedDays = trackedDays,
        isFullscreen = isFullscreen,
        talkBackSummary = talkBackSummary,
        modifier = modifier,
        showTimeframeChips = true,
        timeframe = timeframe,
        onSelectTimeframe = onSelectTimeframe,
        showLockPanToggle = state.points.isNotEmpty(),
        isPanEnabled = viewport.isPanEnabled,
        onTogglePan = onTogglePan,
        onExpand = onExpand,
        onOpenGlossary = onOpenGlossary,
        headerExtras = {
            val segmentedColors = SegmentedButtonDefaults.colors(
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
                    .heightIn(min = StrideSyncDimens.minTouchTarget),
            ) {
                SegmentedButton(
                    selected = state.activeTab == EfChartTab.EF_AND_MAF,
                    onClick = { onSelectTab(EfChartTab.EF_AND_MAF) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    colors = segmentedColors,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("EF & MAF", style = MaterialTheme.typography.labelLarge)
                }
                SegmentedButton(
                    selected = state.activeTab == EfChartTab.DECOUPLING_PCT,
                    onClick = { onSelectTab(EfChartTab.DECOUPLING_PCT) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    colors = segmentedColors,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("Decoupling %", style = MaterialTheme.typography.labelLarge)
                }
            }

            // Filter chips: Steady >=25m, Long >=60m, Exclude Heat
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EfDurationFilter.entries.forEach { filter ->
                    val selected = state.durationFilter == filter
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectDurationFilter(filter) },
                        label = { Text(filter.label, style = MaterialTheme.typography.labelMedium.tnum()) },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                            selectedLabelColor = colors.enginePrimary,
                        ),
                    )
                }
                FilterChip(
                    selected = state.excludeHeat,
                    onClick = onToggleExcludeHeat,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.WbSunny,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text("Exclude Heat", style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.subtleTint(colors.statusCaution),
                        selectedLabelColor = colors.statusCaution,
                    ),
                )
            }

            if (state.activeTab == EfChartTab.EF_AND_MAF) {
                MafKpiBanner(state = state, unitSystem = unitSystem)
            }

            if (activePoint != null) {
                EfScrubberCard(
                    point = activePoint,
                    isPinned = state.inspectedActivityId != null,
                    unitSystem = unitSystem,
                    onClearPin = { onInspectPoint(null, null) },
                    onOpenDebrief = { onOpenActivityDebrief(activePoint.activityId) },
                )
            }
        },
        footerContent = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.activeTab == EfChartTab.EF_AND_MAF) {
                        LegendMarkerChip(label = "30d Smooth EF", color = colors.enginePrimary)
                    } else {
                        LegendMarkerChip(label = "<= 5.0% Strong", color = colors.statusReady)
                        LegendMarkerChip(label = "5–8% Drift", color = colors.statusCaution)
                        LegendMarkerChip(label = "> 8.0% High", color = colors.statusAlert)
                    }
                    LegendMarkerChip(
                        label = "Heat >= 22.0°C",
                        color = colors.statusCaution,
                        hollowRing = true,
                    )
                    if (state.allFlatOrRawPace) {
                        StrideSyncPill(
                            text = "Flat/Raw Pace",
                            accentColor = colors.textSecondary,
                        )
                    }
                }
                if (state.hasAnyTempMissing) {
                    Text(
                        text = "Temperature unavailable on some runs — heat confounder check skipped where missing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            }
        },
    ) { chartAreaHeight ->
        if (state.points.isEmpty()) {
            EmptyEfPlaceholder(
                durationFilter = state.durationFilter,
                excludeHeat = state.excludeHeat,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartAreaHeight),
            )
        } else if (state.activeTab == EfChartTab.EF_AND_MAF) {
            EfScatterAndTrendVicoChart(
                points = state.points,
                viewport = viewport,
                chartAreaHeight = chartAreaHeight,
                onVisibleDatesChanged = onVisibleDatesChanged,
                onInspectPoint = onInspectPoint,
            )
        } else {
            DecouplingColumnVicoChart(
                points = state.points,
                viewport = viewport,
                chartAreaHeight = chartAreaHeight,
                onVisibleDatesChanged = onVisibleDatesChanged,
                onInspectPoint = onInspectPoint,
            )
        }
    }
}

@Composable
private fun MafKpiBanner(
    state: EfChartUiState,
    unitSystem: UnitSystem,
) {
    val colors = StrideSyncTheme.colors
    val unitFactor = if (unitSystem == UnitSystem.METRIC) 1.0 else 1.609344
    val unitSuffix = if (unitSystem == UnitSystem.METRIC) "s/km" else "s/mi"

    fun fmtDelta(secPerKm: Double?): Pair<String, Color> {
        if (secPerKm == null) return "-- $unitSuffix" to colors.textMuted
        val scaled = (secPerKm * unitFactor).roundToInt()
        val text = "${UnitFormatter.formatSignedDelta(scaled.toDouble())} $unitSuffix"
        val color = if (scaled <= -2) colors.statusReady else if (scaled >= 3) colors.statusCaution else colors.textPrimary
        return text to color
    }

    val (d30Text, d30Color) = fmtDelta(state.delta30dSecPerKm)
    val (d90Text, d90Color) = fmtDelta(state.delta90dSecPerKm)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surfaceElevated,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "MAF Trend @ ${state.mafRefHrBpm} ± 3 bpm",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = colors.textMuted,
                )
                Text(
                    text = "${state.qualifyingCount} qualifying steady runs",
                    style = MaterialTheme.typography.bodySmall.tnum(),
                    color = colors.textSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(horizontalAlignment = Alignment.End) {
                    Text("30d", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                    Text(d30Text, style = MaterialTheme.typography.labelLarge.tnum(), color = d30Color)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("90d", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                    Text(d90Text, style = MaterialTheme.typography.labelLarge.tnum(), color = d90Color)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EfScrubberCard(
    point: EfPointUi,
    isPinned: Boolean,
    unitSystem: UnitSystem,
    onClearPin: () -> Unit,
    onOpenDebrief: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val pace = point.gapPaceSecPerKm ?: point.avgPaceSecPerKm
    val dec = point.decouplingPct
    val decColor = when {
        dec == null -> colors.textMuted
        dec <= 5.0 -> colors.statusReady
        dec <= 8.0 -> colors.statusCaution
        else -> colors.statusAlert
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surfaceElevated,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatShortLocalDate(point.localDate)} · ${UnitFormatter.formatDuration(point.durationActiveS)}",
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.textPrimary,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isPinned) {
                        TextButton(onClick = onClearPin, modifier = Modifier.heightIn(min = 32.dp)) {
                            Text("Reset", style = MaterialTheme.typography.labelSmall, color = colors.enginePrimary)
                        }
                    }
                    TextButton(onClick = onOpenDebrief, modifier = Modifier.heightIn(min = 32.dp)) {
                        Text("Debrief", style = MaterialTheme.typography.labelSmall, color = colors.enginePrimary)
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open activity debrief",
                            tint = colors.enginePrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "EF %.2f", point.efficiencyFactor),
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.enginePrimary,
                )
                dec?.let {
                    Text(
                        text = String.format(Locale.US, "Drift %.1f%%", it),
                        style = MaterialTheme.typography.labelLarge.tnum(),
                        color = decColor,
                    )
                }
                if (pace != null) {
                    Text(
                        text = "${UnitFormatter.formatPace(pace, unitSystem)} (${if (point.gapPaceSecPerKm != null) "GAP" else "Flat/Raw"})",
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        color = colors.textSecondary,
                    )
                }
                point.avgHr?.let { hr ->
                    Text(
                        text = "${hr.roundToInt()} bpm",
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        color = colors.textSecondary,
                    )
                }
            }

            if (point.heatConfounder) {
                StrideSyncPill(
                    text = "Heat ${String.format(Locale.US, "%.1f°C", point.avgTempC ?: 22.0)} (>=22°C confounder)",
                    accentColor = colors.statusCaution,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.WbSunny,
                            contentDescription = null,
                            tint = colors.statusCaution,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun EfScatterAndTrendVicoChart(
    points: List<EfPointUi>,
    viewport: ChartViewportState,
    chartAreaHeight: androidx.compose.ui.unit.Dp,
    onVisibleDatesChanged: (String, String) -> Unit,
    onInspectPoint: (String?, String?) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val haptics = LocalHapticFeedback.current
    val modelProducer = remember { CartesianChartModelProducer() }

    val pointsByEpoch = remember(points) { points.associateBy { it.epochDay } }
    val currentPointsByEpoch by rememberUpdatedState(pointsByEpoch)
    val currentOnInspect by rememberUpdatedState(onInspectPoint)
    val currentOnVisibleChanged by rememberUpdatedState(onVisibleDatesChanged)
    var lastHapticId by remember { mutableStateOf<String?>(null) }

    val initialScroll = remember(viewport.visibleStartDate) {
        val saved = viewport.visibleStartDate
        if (saved != null) {
            runCatching { Scroll.Absolute.x(LocalDate.parse(saved).toEpochDay().toDouble()) }
                .getOrElse { Scroll.Absolute.End }
        } else {
            Scroll.Absolute.End
        }
    }
    val scrollState = rememberVicoScrollState(
        scrollEnabled = viewport.isPanEnabled,
        initialScroll = initialScroll,
    )
    val zoomState = rememberVicoZoomState(
        zoomEnabled = viewport.isPanEnabled,
        initialZoom = Zoom.Content,
        minZoom = Zoom.Content,
        maxZoom = remember { Zoom.max(Zoom.fixed(4f), Zoom.Content) },
    )

    LaunchedEffect(points) {
        val xVals = points.map { it.epochDay }
        val efVals = points.map { it.efficiencyFactor }
        val trendVals = points.map { it.trendEf30d }
        modelProducer.runTransaction {
            lineModel {
                series(x = xVals, y = efVals, key = "ef_scatter")
                series(x = xVals, y = trendVals, key = "ef_trend_30d")
            }
            extras { it[EfPointsExtraKey] = points }
        }
    }

    val normalPoint = remember(colors.enginePrimary) {
        LineCartesianLayer.Point(
            component = ShapeComponent(fill = Fill(colors.enginePrimary), shape = CircleShape),
            size = 8.dp,
        )
    }
    val heatPoint = remember(colors.surface, colors.statusCaution) {
        LineCartesianLayer.Point(
            component = ShapeComponent(
                fill = Fill(colors.surface),
                shape = CircleShape,
                strokeFill = Fill(colors.statusCaution),
                strokeThickness = 2.5.dp,
            ),
            size = 10.dp,
        )
    }
    val scatterPointProvider = remember(normalPoint, heatPoint) {
        object : LineCartesianLayer.PointProvider {
            override fun getPoint(
                entry: LineCartesianLayerModel.Entry,
                extraStore: ExtraStore,
            ): LineCartesianLayer.Point {
                val pt = extraStore.getOrNull(EfPointsExtraKey)?.firstOrNull { it.epochDay == entry.x }
                return if (pt?.heatConfounder == true) heatPoint else normalPoint
            }

            override fun getLargestPoint(extraStore: ExtraStore): LineCartesianLayer.Point = heatPoint
        }
    }

    val scatterLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill.Transparent),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 0.dp),
        pointProvider = scatterPointProvider,
    )
    val trendLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(colors.enginePrimary)),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 2.5.dp, cap = StrokeCap.Round),
        interpolator = LineCartesianLayer.Interpolator.cubic(0.45f),
    )

    val rangeProvider = remember {
        object : CartesianLayerRangeProvider {
            override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                (minY - 0.12).coerceAtLeast(0.5)

            override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                maxOf(maxY + 0.12, minY + 0.25)
        }
    }

    val markerListener = remember {
        object : CartesianMarkerVisibilityListener {
            private fun handle(targets: List<CartesianMarker.Target>) {
                val x = targets.firstOrNull()?.x ?: return
                val pt = currentPointsByEpoch[x] ?: return
                currentOnInspect(pt.activityId, pt.localDate)
                if (pt.isPeakOrEventTick && lastHapticId != pt.activityId) {
                    lastHapticId = pt.activityId
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = handle(targets)
            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = handle(targets)
            override fun onHidden(marker: CartesianMarker) {
                lastHapticId = null
                currentOnInspect(null, null)
            }
        }
    }

    val transparentLabel = rememberTextComponent(style = TextStyle(color = Color.Transparent, fontSize = 1.sp))
    val guideline = rememberLineComponent(fill = Fill(colors.textMuted.copy(alpha = 0.65f)), thickness = 1.dp)
    val hiddenMarker = rememberDefaultCartesianMarker(label = transparentLabel, guideline = guideline)
    val markerController = CartesianMarkerController.rememberToggleOnTap()

    val axisLabel = rememberAxisLabelComponent(
        style = TextStyle(color = colors.textMuted, fontSize = 10.sp, fontFeatureSettings = "tnum"),
    )
    val axisLine = rememberAxisLineComponent(fill = Fill(colors.outlineSubtle))
    val axisGuideline = rememberAxisGuidelineComponent(fill = Fill(colors.outlineSubtle.copy(alpha = 0.45f)))

    val decorations = remember {
        listOf(
            VisibleDateRangeObserverDecoration { start, end ->
                currentOnVisibleChanged(start, end)
            },
        )
    }

    ProvideStrideSyncVicoTheme {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(scatterLine, trendLine),
                    pointSpacing = 8.dp,
                    rangeProvider = rangeProvider,
                ),
                startAxis = VerticalAxis.rememberStart(
                    line = axisLine,
                    label = axisLabel,
                    guideline = axisGuideline,
                    valueFormatter = CartesianValueFormatter.decimal(decimalCount = 2),
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    line = axisLine,
                    label = axisLabel,
                    guideline = null,
                    valueFormatter = { _, value, _ -> epochDayToShortDate(value) },
                    itemPlacer = HorizontalAxis.ItemPlacer.aligned(
                        spacing = { 12 },
                        shiftExtremeLabels = true,
                    ),
                ),
                marker = hiddenMarker,
                markerVisibilityListener = markerListener,
                markerController = markerController,
                layerPadding = { CartesianLayerPadding(scalableStart = 10.dp, scalableEnd = 10.dp) },
                decorations = decorations,
                getXStep = { _, _, _ -> 1.0 },
            ),
            modelProducer = modelProducer,
            scrollState = scrollState,
            zoomState = zoomState,
            chartAreaHeight = chartAreaHeight,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun DecouplingColumnVicoChart(
    points: List<EfPointUi>,
    viewport: ChartViewportState,
    chartAreaHeight: androidx.compose.ui.unit.Dp,
    onVisibleDatesChanged: (String, String) -> Unit,
    onInspectPoint: (String?, String?) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val haptics = LocalHapticFeedback.current
    val modelProducer = remember { CartesianChartModelProducer() }

    val currentPoints by rememberUpdatedState(points)
    val currentOnInspect by rememberUpdatedState(onInspectPoint)
    val currentOnVisibleChanged by rememberUpdatedState(onVisibleDatesChanged)
    var lastHapticId by remember { mutableStateOf<String?>(null) }

    val initialScroll = remember(viewport.visibleStartDate, points) {
        val saved = viewport.visibleStartDate
        if (saved != null && points.isNotEmpty()) {
            val idx = points.indexOfFirst { it.localDate >= saved }.coerceAtLeast(0)
            Scroll.Absolute.x(idx.toDouble())
        } else {
            Scroll.Absolute.End
        }
    }

    val scrollState = rememberVicoScrollState(
        scrollEnabled = viewport.isPanEnabled,
        initialScroll = initialScroll,
    )
    val zoomState = rememberVicoZoomState(
        zoomEnabled = viewport.isPanEnabled,
        initialZoom = Zoom.Content,
        minZoom = Zoom.Content,
        maxZoom = remember { Zoom.max(Zoom.fixed(4f), Zoom.Content) },
    )

    LaunchedEffect(points) {
        val xIndices = points.indices.map { it.toDouble() }
        val decValues = points.map { it.decouplingPct ?: 0.0 }
        modelProducer.runTransaction {
            columnModel {
                series(x = xIndices, y = decValues, key = "decoupling_pct")
            }
            extras { it[EfPointsExtraKey] = points }
        }
    }

    val barShape = remember { RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp) }
    val readyCol = rememberLineComponent(fill = Fill(colors.statusReady), thickness = 16.dp, shape = barShape)
    val cautionCol = rememberLineComponent(fill = Fill(colors.statusCaution), thickness = 16.dp, shape = barShape)
    val alertCol = rememberLineComponent(fill = Fill(colors.statusAlert), thickness = 16.dp, shape = barShape)
    val heatCol = rememberLineComponent(
        fill = Fill(colors.surface),
        thickness = 16.dp,
        shape = barShape,
        strokeFill = Fill(colors.statusCaution),
        strokeThickness = 2.dp,
    )

    val columnProvider = remember(readyCol, cautionCol, alertCol, heatCol) {
        object : ColumnCartesianLayer.ColumnProvider {
            override fun getColumn(
                entry: ColumnCartesianLayerModel.Entry,
                extraStore: ExtraStore,
            ): LineComponent {
                val pt = extraStore.getOrNull(EfPointsExtraKey)?.getOrNull(entry.x.roundToInt())
                return when {
                    pt?.heatConfounder == true -> heatCol
                    entry.y <= 5.0 -> readyCol
                    entry.y <= 8.0 -> cautionCol
                    else -> alertCol
                }
            }

            override fun getWidestSeriesColumn(
                seriesKey: Any,
                seriesIndex: Int,
                extraStore: ExtraStore,
            ): LineComponent = heatCol
        }
    }

    val rangeProvider = remember {
        object : CartesianLayerRangeProvider {
            override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                minOf(0.0, minY - 1.0)

            override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                maxOf(10.0, maxY + 1.5)
        }
    }

    val line5Pct = rememberLineComponent(fill = Fill(colors.statusReady), thickness = 1.5.dp)
    val line8Pct = rememberLineComponent(
        fill = Fill(colors.statusCaution),
        thickness = 1.5.dp,
        shape = DashedShape(dashLength = 6.dp, gapLength = 4.dp),
    )
    val guideLabelReady = rememberTextComponent(
        style = TextStyle(color = colors.statusReady, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    )
    val guideLabelCaution = rememberTextComponent(
        style = TextStyle(color = colors.statusCaution, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    )

    val decorations = remember(line5Pct, line8Pct, guideLabelReady, guideLabelCaution) {
        listOf(
            HorizontalLine(
                y = { 5.0 },
                line = line5Pct,
                labelComponent = guideLabelReady,
                label = { "5.0%" },
            ),
            HorizontalLine(
                y = { 8.0 },
                line = line8Pct,
                labelComponent = guideLabelCaution,
                label = { "8.0%" },
            ),
            VisibleIndexRangeObserverDecoration { startIdx, endIdx ->
                val list = currentPoints
                if (list.isNotEmpty()) {
                    val s = list[startIdx.coerceIn(0, list.lastIndex)].localDate
                    val e = list[endIdx.coerceIn(0, list.lastIndex)].localDate
                    currentOnVisibleChanged(s, e)
                }
            },
        )
    }

    val markerListener = remember {
        object : CartesianMarkerVisibilityListener {
            private fun handle(targets: List<CartesianMarker.Target>) {
                val x = targets.firstOrNull()?.x ?: return
                val pt = currentPoints.getOrNull(x.roundToInt()) ?: return
                currentOnInspect(pt.activityId, pt.localDate)
                if (pt.isPeakOrEventTick && lastHapticId != pt.activityId) {
                    lastHapticId = pt.activityId
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = handle(targets)
            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = handle(targets)
            override fun onHidden(marker: CartesianMarker) {
                lastHapticId = null
                currentOnInspect(null, null)
            }
        }
    }

    val transparentLabel = rememberTextComponent(style = TextStyle(color = Color.Transparent, fontSize = 1.sp))
    val guideline = rememberLineComponent(fill = Fill(colors.textMuted.copy(alpha = 0.65f)), thickness = 1.dp)
    val hiddenMarker = rememberDefaultCartesianMarker(label = transparentLabel, guideline = guideline)
    val markerController = CartesianMarkerController.rememberToggleOnTap()

    val axisLabel = rememberAxisLabelComponent(
        style = TextStyle(color = colors.textMuted, fontSize = 10.sp, fontFeatureSettings = "tnum"),
    )
    val axisLine = rememberAxisLineComponent(fill = Fill(colors.outlineSubtle))
    val axisGuideline = rememberAxisGuidelineComponent(fill = Fill(colors.outlineSubtle.copy(alpha = 0.45f)))

    ProvideStrideSyncVicoTheme {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberColumnCartesianLayer(
                    columnProvider = columnProvider,
                    groupSpacing = 8.dp,
                    rangeProvider = rangeProvider,
                ),
                startAxis = VerticalAxis.rememberStart(
                    line = axisLine,
                    label = axisLabel,
                    guideline = axisGuideline,
                    valueFormatter = CartesianValueFormatter.decimal(decimalCount = 1, suffix = "%"),
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    line = axisLine,
                    label = axisLabel,
                    guideline = null,
                    valueFormatter = { context, value, _ ->
                        val list = context.model.extraStore.getOrNull(EfPointsExtraKey).orEmpty()
                        list.getOrNull(value.roundToInt())?.let { formatShortLocalDate(it.localDate) } ?: ""
                    },
                    itemPlacer = HorizontalAxis.ItemPlacer.aligned(
                        spacing = { 3 },
                        shiftExtremeLabels = true,
                    ),
                ),
                marker = hiddenMarker,
                markerVisibilityListener = markerListener,
                markerController = markerController,
                layerPadding = { CartesianLayerPadding(scalableStart = 8.dp, scalableEnd = 8.dp) },
                decorations = decorations,
                getXStep = { _, _, _ -> 1.0 },
            ),
            modelProducer = modelProducer,
            scrollState = scrollState,
            zoomState = zoomState,
            chartAreaHeight = chartAreaHeight,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private class VisibleIndexRangeObserverDecoration(
    private val onVisibleIndexRangeChanged: (startIdx: Int, endIdx: Int) -> Unit,
) : Decoration {
    private var lastStart = -1
    private var lastEnd = -1

    override fun drawOverLayers(context: CartesianDrawingContext) {
        val xSpacing = context.layerDimensions.xSpacing
        if (xSpacing <= 0f || context.ranges.xStep <= 0.0) return
        val startIdx = (context.ranges.minX + ((context.scroll - context.layerDimensions.startPadding) / xSpacing) * context.ranges.xStep).roundToInt()
        val endIdx = (startIdx + (context.layerBounds.width / xSpacing) * context.ranges.xStep).roundToInt()
        if (startIdx != lastStart || endIdx != lastEnd) {
            lastStart = startIdx
            lastEnd = endIdx
            onVisibleIndexRangeChanged(startIdx, endIdx)
        }
    }
}

@Composable
private fun EmptyEfPlaceholder(
    durationFilter: EfDurationFilter,
    excludeHeat: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            listOf(0.3f, 0.6f, 0.85f).forEach { frac ->
                drawLine(
                    color = colors.outlineSubtle.copy(alpha = 0.45f),
                    start = Offset(0f, size.height * frac),
                    end = Offset(size.width, size.height * frac),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
            color = colors.surfaceElevated,
            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
        ) {
            val tip = buildString {
                append("No steady runs matching ")
                append(durationFilter.label)
                if (excludeHeat) append(" (excluding >=22°C)")
                append(". Run >=25 min on flat steady effort with <=5% pauses.")
            }
            Text(
                text = tip,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
