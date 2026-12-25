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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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
import com.patrykandpatrick.vico.compose.cartesian.axis.BaseAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLineComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.decoration.HorizontalBox
import com.patrykandpatrick.vico.compose.cartesian.decoration.HorizontalLine
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayerPadding
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import kotlinx.coroutines.flow.collectLatest
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val DualPointsExtraKey = ExtraStore.Key<List<DualLoadPointUi>>()
private val RacePinsExtraKey = ExtraStore.Key<List<RacePinUi>>()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualLoadChartCard(
    state: DualLoadChartUiState,
    timeframe: InsightsTimeframe,
    viewport: ChartViewportState,
    isFullscreen: Boolean,
    onSelectTimeframe: (InsightsTimeframe) -> Unit,
    onToggleShowAtlEff: () -> Unit,
    onTogglePan: () -> Unit,
    onVisibleDatesChanged: (String, String) -> Unit,
    onInspectDate: (String?) -> Unit,
    onExpand: () -> Unit,
    onOpenGlossary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val atlPurpleColor = remember(colors.isDark) {
        if (colors.isDark) Color(0xFFC084FC) else Color(0xFF7E22CE)
    }

    val activePoint = remember(state.points, viewport.inspectedDate) {
        val date = viewport.inspectedDate
        if (date != null) {
            state.points.firstOrNull { it.localDate == date } ?: state.points.lastOrNull()
        } else {
            state.points.lastOrNull()
        }
    }

    val talkBackSummary = remember(state, activePoint, timeframe) {
        if (state.isEmpty || activePoint == null) {
            "Dual Engine versus Chassis chart. Empty state. Import Garmin FIT history or sync first run."
        } else {
            "Dual Engine versus Chassis chart over ${timeframe.label}. Baseline confidence ${state.baselineConfidence.name}. " +
                "Selected date ${activePoint.localDate}: Engine CTL ${activePoint.engineCtl.roundToInt()}, " +
                "Engine TSB ${UnitFormatter.formatSignedDelta(activePoint.engineTsb)}, " +
                "Chassis CTL ${activePoint.chassisCtl.roundToInt()}, " +
                "Chassis TSB ${UnitFormatter.formatSignedDelta(activePoint.chassisTsb)}, status ${activePoint.mismatchState}."
        }
    }

    InsightsChartShell(
        title = "Dual Engine vs. Chassis",
        subtitle = "Cardiorespiratory fitness (42d) vs musculoskeletal load (28d)",
        baselineConfidence = state.baselineConfidence,
        trackedDays = state.trackedDays,
        isFullscreen = isFullscreen,
        talkBackSummary = talkBackSummary,
        modifier = modifier,
        showTimeframeChips = true,
        timeframe = timeframe,
        onSelectTimeframe = onSelectTimeframe,
        showLockPanToggle = !state.isEmpty,
        isPanEnabled = viewport.isPanEnabled,
        onTogglePan = onTogglePan,
        onExpand = onExpand,
        onOpenGlossary = onOpenGlossary,
        headerExtras = {
            if (!state.isEmpty && activePoint != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = state.showAtlEff,
                        onClick = onToggleShowAtlEff,
                        label = {
                            Text(
                                text = "ATL eff (dotted)",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.subtleTint(atlPurpleColor),
                            selectedLabelColor = atlPurpleColor,
                        ),
                    )
                    state.upcomingRaceNote?.let { note ->
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelSmall.tnum(),
                                color = colors.statusReady,
                            )
                        }
                    }
                }

                StickyDualScrubberCard(
                    point = activePoint,
                    isPinned = viewport.inspectedDate != null,
                    showAtlEff = state.showAtlEff,
                    atlPurpleColor = atlPurpleColor,
                    onClearPin = { onInspectDate(null) },
                )
            }
        },
        footerContent = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LegendMarkerChip(label = "Engine CTL/TSB", color = colors.enginePrimary)
                LegendMarkerChip(label = "Chassis CTL/TSB", color = colors.chassisSecondary, dashed = true)
                if (state.showAtlEff) {
                    LegendMarkerChip(label = "ATL eff", color = atlPurpleColor, dotted = true)
                }
                LegendMarkerChip(label = "Summary / Proxy stem", color = colors.enginePrimary, hollowRing = true)
            }
        },
    ) { chartAreaHeight ->
        if (state.isEmpty) {
            EmptyDualLoadGhostChart(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartAreaHeight),
            )
        } else {
            val upperHeight = (chartAreaHeight * 0.64f)
            val lowerHeight = (chartAreaHeight - upperHeight).coerceAtLeast(72.dp)

            DualLoadVicoCharts(
                state = state,
                viewport = viewport,
                atlPurpleColor = atlPurpleColor,
                upperHeight = upperHeight,
                lowerHeight = lowerHeight,
                onVisibleDatesChanged = onVisibleDatesChanged,
                onInspectDate = onInspectDate,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickyDualScrubberCard(
    point: DualLoadPointUi,
    isPinned: Boolean,
    showAtlEff: Boolean,
    atlPurpleColor: Color,
    onClearPin: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val (mismatchLabel, mismatchColor, mismatchIcon) = when (point.mismatchState) {
        MismatchState.CHASSIS_BOTTLENECK.name ->
            Triple("Chassis Bottleneck", colors.chassisSecondary, Icons.Rounded.Warning)
        MismatchState.ENGINE_BOTTLENECK.name ->
            Triple("Engine Bottleneck", colors.bucketHighAer, Icons.Rounded.Warning)
        MismatchState.BOTH_OVERREACHED.name ->
            Triple("Both Overreached", colors.statusAlert, Icons.Rounded.Warning)
        MismatchState.GREEN_BOTH.name ->
            Triple("Balanced", colors.statusReady, Icons.Rounded.CheckCircle)
        else ->
            Triple("Building Baseline", colors.textMuted, Icons.Rounded.CheckCircle)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${formatShortLocalDate(point.localDate)} (${point.localDate})",
                        style = MaterialTheme.typography.labelLarge.tnum(),
                        color = colors.textPrimary,
                    )
                    if (!isPinned) {
                        Text(
                            text = "Latest",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.enginePrimary,
                        )
                    }
                }
                if (isPinned) {
                    TextButton(
                        onClick = onClearPin,
                        modifier = Modifier.heightIn(min = 32.dp),
                    ) {
                        Text("Reset", style = MaterialTheme.typography.labelSmall, color = colors.enginePrimary)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ScrubberMetric(
                    label = "Engine",
                    value = String.format(
                        Locale.US,
                        "CTL %.1f · TSB %s",
                        point.engineCtl,
                        UnitFormatter.formatSignedDelta(point.engineTsb, decimals = 1),
                    ),
                    color = colors.enginePrimary,
                )
                ScrubberMetric(
                    label = "Chassis",
                    value = String.format(
                        Locale.US,
                        "CTL %.1f · TSB %s",
                        point.chassisCtl,
                        UnitFormatter.formatSignedDelta(point.chassisTsb, decimals = 1),
                    ),
                    color = colors.chassisSecondary,
                )
                if (showAtlEff) {
                    ScrubberMetric(
                        label = "ATL eff",
                        value = String.format(Locale.US, "%.1f", point.engineAtlEff),
                        color = atlPurpleColor,
                    )
                }
                // Hide ACWR whenever CTL < 15.0 or baseline confidence is LOW
                if (point.engineCtl >= 15.0 &&
                    point.baselineConfidence != BaselineConfidence.LOW &&
                    point.acwrEngine != null
                ) {
                    val acwrText = if (point.chassisCtl >= 15.0 && point.acwrChassis != null) {
                        String.format(Locale.US, "E %.2f / C %.2f", point.acwrEngine, point.acwrChassis)
                    } else {
                        String.format(Locale.US, "E %.2f", point.acwrEngine)
                    }
                    ScrubberMetric(
                        label = "ACWR",
                        value = acwrText,
                        color = colors.textPrimary,
                    )
                }
                if (point.hasActivity) {
                    val qualText = when (point.loadQuality) {
                        LoadQuality.STREAM_EXACT -> "Stream"
                        LoadQuality.SUMMARY_EST -> "Summary"
                        LoadQuality.GARMIN_PROXY -> "Proxy"
                        LoadQuality.LOW_CONF -> "Low conf"
                        null -> "Run"
                    }
                    ScrubberMetric(
                        label = "Daily Raw",
                        value = "${point.engineLoadRaw.roundToInt()} ($qualText)",
                        color = colors.textSecondary,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StrideSyncPill(
                    text = mismatchLabel,
                    accentColor = mismatchColor,
                    leadingIcon = {
                        Icon(mismatchIcon, contentDescription = null, tint = mismatchColor, modifier = Modifier.size(14.dp))
                    },
                )
                point.racePinLabel?.let { raceLabel ->
                    StrideSyncPill(
                        text = raceLabel,
                        accentColor = colors.statusCaution,
                        leadingIcon = {
                            Icon(Icons.Rounded.Flag, contentDescription = null, tint = colors.statusCaution, modifier = Modifier.size(14.dp))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrubberMetric(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = StrideSyncTheme.colors.textMuted)
        Text(value, style = MaterialTheme.typography.labelLarge.tnum(), color = color)
    }
}

@Composable
private fun DualLoadVicoCharts(
    state: DualLoadChartUiState,
    viewport: ChartViewportState,
    atlPurpleColor: Color,
    upperHeight: androidx.compose.ui.unit.Dp,
    lowerHeight: androidx.compose.ui.unit.Dp,
    onVisibleDatesChanged: (String, String) -> Unit,
    onInspectDate: (String?) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val haptics = LocalHapticFeedback.current

    val upperProducer = remember { CartesianChartModelProducer() }
    val lowerProducer = remember { CartesianChartModelProducer() }

    val pointsByEpoch = remember(state.points) {
        state.points.associateBy { it.epochDay }
    }
    val currentPointsByEpoch by rememberUpdatedState(pointsByEpoch)
    val currentOnInspect by rememberUpdatedState(onInspectDate)
    val currentOnVisibleChanged by rememberUpdatedState(onVisibleDatesChanged)

    var lastHapticDate by remember { mutableStateOf<String?>(null) }

    val initialScroll = remember(viewport.visibleStartDate) {
        val savedDate = viewport.visibleStartDate
        if (savedDate != null) {
            runCatching {
                Scroll.Absolute.x(LocalDate.parse(savedDate).toEpochDay().toDouble())
            }.getOrElse { Scroll.Absolute.End }
        } else {
            Scroll.Absolute.End
        }
    }

    val upperScrollState = rememberVicoScrollState(
        scrollEnabled = viewport.isPanEnabled,
        initialScroll = initialScroll,
    )
    val lowerScrollState = rememberVicoScrollState(
        scrollEnabled = viewport.isPanEnabled,
        initialScroll = initialScroll,
    )

    val upperZoomState = rememberVicoZoomState(
        zoomEnabled = viewport.isPanEnabled,
        initialZoom = Zoom.Content,
        minZoom = Zoom.Content,
        maxZoom = remember { Zoom.max(Zoom.fixed(4f), Zoom.Content) },
    )
    val lowerZoomState = rememberVicoZoomState(
        zoomEnabled = viewport.isPanEnabled,
        initialZoom = Zoom.Content,
        minZoom = Zoom.Content,
        maxZoom = remember { Zoom.max(Zoom.fixed(4f), Zoom.Content) },
    )

    // Keep upper CTL and lower TSB strips scrolled synchronously when panning
    LaunchedEffect(upperScrollState, lowerScrollState, viewport.isPanEnabled) {
        if (!viewport.isPanEnabled) return@LaunchedEffect
        snapshotFlow { upperScrollState.value }.collectLatest { upperPx ->
            if (abs(lowerScrollState.value - upperPx) > 1.5f) {
                lowerScrollState.scroll(Scroll.Absolute.pixels(upperPx))
            }
        }
    }
    LaunchedEffect(upperScrollState, lowerScrollState, viewport.isPanEnabled) {
        if (!viewport.isPanEnabled) return@LaunchedEffect
        snapshotFlow { lowerScrollState.value }.collectLatest { lowerPx ->
            if (abs(upperScrollState.value - lowerPx) > 1.5f) {
                upperScrollState.scroll(Scroll.Absolute.pixels(lowerPx))
            }
        }
    }

    LaunchedEffect(state.points, state.racePins, state.showAtlEff) {
        if (state.points.isEmpty()) return@LaunchedEffect
        val xVals = state.points.map { it.epochDay }
        val engCtl = state.points.map { it.engineCtl }
        val chaCtl = state.points.map { it.chassisCtl }
        val atlEff = state.points.map { it.engineAtlEff }
        val engTsb = state.points.map { it.engineTsb }
        val chaTsb = state.points.map { it.chassisTsb }

        upperProducer.runTransaction {
            lineModel {
                series(x = xVals, y = engCtl, key = "eng_ctl")
                series(x = xVals, y = chaCtl, key = "cha_ctl")
                if (state.showAtlEff) {
                    series(x = xVals, y = atlEff, key = "atl_eff")
                }
            }
            extras { store ->
                store[DualPointsExtraKey] = state.points
                store[RacePinsExtraKey] = state.racePins
            }
        }

        lowerProducer.runTransaction {
            lineModel {
                series(x = xVals, y = engTsb, key = "eng_tsb")
                series(x = xVals, y = chaTsb, key = "cha_tsb")
            }
            extras { store ->
                store[DualPointsExtraKey] = state.points
                store[RacePinsExtraKey] = state.racePins
            }
        }
    }

    val markerVisibilityListener = remember {
        object : CartesianMarkerVisibilityListener {
            private fun handleTargets(targets: List<CartesianMarker.Target>) {
                val x = targets.firstOrNull()?.x ?: return
                val pt = currentPointsByEpoch[x] ?: return
                currentOnInspect(pt.localDate)
                if (pt.isPeakOrEventTick && lastHapticDate != pt.localDate) {
                    lastHapticDate = pt.localDate
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) =
                handleTargets(targets)

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) =
                handleTargets(targets)

            override fun onHidden(marker: CartesianMarker) {
                lastHapticDate = null
                currentOnInspect(null)
            }
        }
    }

    val markerController = CartesianMarkerController.rememberToggleOnTap()
    val transparentLabel = rememberTextComponent(
        style = TextStyle(color = Color.Transparent, fontSize = 1.sp),
    )
    val guideline = rememberLineComponent(
        fill = Fill(colors.textMuted.copy(alpha = 0.65f)),
        thickness = 1.dp,
    )
    val hiddenMarker = rememberDefaultCartesianMarker(
        label = transparentLabel,
        guideline = guideline,
        indicator = null,
    )

    val axisLabel = rememberAxisLabelComponent(
        style = TextStyle(
            color = colors.textMuted,
            fontSize = 10.sp,
            fontFeatureSettings = "tnum",
        ),
    )
    val axisLine = rememberAxisLineComponent(fill = Fill(colors.outlineSubtle))
    val axisGuideline = rememberAxisGuidelineComponent(
        fill = Fill(colors.outlineSubtle.copy(alpha = 0.45f)),
    )

    val upperRangeProvider = remember {
        object : CartesianLayerRangeProvider {
            override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double = 0.0
            override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                maxOf(maxY * 1.12, 20.0)
        }
    }
    val lowerRangeProvider = remember {
        object : CartesianLayerRangeProvider {
            override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                minOf(-40.0, minY - 4.0)

            override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
                maxOf(30.0, maxY + 4.0)
        }
    }

    val upperLines = buildList {
        add(
            LineCartesianLayer.rememberLine(
                fill = LineCartesianLayer.LineFill.single(Fill(colors.enginePrimary)),
                stroke = LineCartesianLayer.LineStroke.Continuous(
                    thickness = 2.5.dp,
                    cap = StrokeCap.Round,
                ),
            ),
        )
        add(
            LineCartesianLayer.rememberLine(
                fill = LineCartesianLayer.LineFill.single(Fill(colors.chassisSecondary)),
                stroke = LineCartesianLayer.LineStroke.Dashed(
                    thickness = 2.5.dp,
                    cap = StrokeCap.Round,
                    dashLength = 10.dp,
                    gapLength = 6.dp,
                ),
            ),
        )
        if (state.showAtlEff) {
            add(
                LineCartesianLayer.rememberLine(
                    fill = LineCartesianLayer.LineFill.single(Fill(atlPurpleColor)),
                    stroke = LineCartesianLayer.LineStroke.Dashed(
                        thickness = 1.5.dp,
                        cap = StrokeCap.Round,
                        dashLength = 2.dp,
                        gapLength = 4.dp,
                    ),
                ),
            )
        }
    }

    val lowerLines = listOf(
        LineCartesianLayer.rememberLine(
            fill = LineCartesianLayer.LineFill.single(Fill(colors.enginePrimary)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 2.dp, cap = StrokeCap.Round),
        ),
        LineCartesianLayer.rememberLine(
            fill = LineCartesianLayer.LineFill.single(Fill(colors.chassisSecondary)),
            stroke = LineCartesianLayer.LineStroke.Dashed(
                thickness = 2.dp,
                cap = StrokeCap.Round,
                dashLength = 10.dp,
                gapLength = 6.dp,
            ),
        ),
    )

    val upperDecorations = remember(colors, viewport.inspectedDate) {
        listOf(
            RaceTaperAndPinsDecoration(
                taperColor = colors.statusReady.copy(alpha = 0.11f),
                bigWeekColor = colors.chassisSecondary.copy(alpha = 0.13f),
                primaryPinColor = colors.statusCaution,
                secondaryPinColor = colors.chassisSecondary,
                socialPinColor = colors.textMuted,
                drawLabels = true,
            ),
            RawStemsDecoration(
                stemColor = colors.enginePrimary.copy(alpha = 0.35f),
                solidCapColor = colors.enginePrimary.copy(alpha = 0.85f),
                hollowInteriorColor = colors.surface,
                mutedColor = colors.textMuted,
            ),
            SyncedInspectLineDecoration(
                inspectedDate = viewport.inspectedDate,
                lineColor = colors.textMuted.copy(alpha = 0.55f),
            ),
            VisibleDateRangeObserverDecoration { start, end ->
                currentOnVisibleChanged(start, end)
            },
        )
    }

    val freshZoneFill = Fill(colors.statusReady.copy(alpha = 0.14f))
    val zeroLineComp = rememberLineComponent(
        fill = Fill(colors.outlineSubtle),
        thickness = 1.dp,
    )
    val lowerDecorations = remember(colors, freshZoneFill, zeroLineComp, viewport.inspectedDate) {
        listOf(
            HorizontalBox(
                y = { 5.0..20.0 },
                box = ShapeComponent(fill = freshZoneFill),
            ),
            HorizontalLine(
                y = { 0.0 },
                line = zeroLineComp,
            ),
            RaceTaperAndPinsDecoration(
                taperColor = colors.statusReady.copy(alpha = 0.11f),
                bigWeekColor = colors.chassisSecondary.copy(alpha = 0.13f),
                primaryPinColor = colors.statusCaution,
                secondaryPinColor = colors.chassisSecondary,
                socialPinColor = colors.textMuted,
                drawLabels = false,
            ),
            MismatchShadingDecoration(
                chassisBottleneckColor = colors.chassisSecondary.copy(alpha = 0.18f),
                engineBottleneckColor = colors.bucketHighAer.copy(alpha = 0.22f),
                bothOverreachedColor = colors.statusAlert.copy(alpha = 0.20f),
            ),
            SyncedInspectLineDecoration(
                inspectedDate = viewport.inspectedDate,
                lineColor = colors.textMuted.copy(alpha = 0.55f),
            ),
        )
    }

    val dateValueFormatter = remember {
        CartesianValueFormatter { _, value, _ ->
            epochDayToShortDate(value)
        }
    }

    val layerPad = remember { { _: ExtraStore -> CartesianLayerPadding(scalableStart = 8.dp, scalableEnd = 8.dp) } }

    ProvideStrideSyncVicoTheme {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            CartesianChartHost(
                chart = rememberCartesianChart(
                    rememberLineCartesianLayer(
                        lineProvider = LineCartesianLayer.LineProvider.series(upperLines),
                        pointSpacing = 10.dp,
                        rangeProvider = upperRangeProvider,
                    ),
                    startAxis = VerticalAxis.rememberStart(
                        line = axisLine,
                        label = axisLabel,
                        guideline = axisGuideline,
                        size = BaseAxis.Size.Fixed(36.dp),
                        valueFormatter = CartesianValueFormatter.decimal(decimalCount = 0),
                    ),
                    bottomAxis = null,
                    marker = hiddenMarker,
                    markerVisibilityListener = markerVisibilityListener,
                    markerController = markerController,
                    layerPadding = layerPad,
                    decorations = upperDecorations,
                    getXStep = { _, _, _ -> 1.0 },
                ),
                modelProducer = upperProducer,
                scrollState = upperScrollState,
                zoomState = upperZoomState,
                chartAreaHeight = upperHeight,
                modifier = Modifier.fillMaxWidth(),
            )

            CartesianChartHost(
                chart = rememberCartesianChart(
                    rememberLineCartesianLayer(
                        lineProvider = LineCartesianLayer.LineProvider.series(lowerLines),
                        pointSpacing = 10.dp,
                        rangeProvider = lowerRangeProvider,
                    ),
                    startAxis = VerticalAxis.rememberStart(
                        line = axisLine,
                        label = axisLabel,
                        guideline = axisGuideline,
                        size = BaseAxis.Size.Fixed(36.dp),
                        valueFormatter = CartesianValueFormatter.decimal(decimalCount = 0),
                    ),
                    bottomAxis = HorizontalAxis.rememberBottom(
                        line = axisLine,
                        label = axisLabel,
                        guideline = null,
                        valueFormatter = dateValueFormatter,
                        itemPlacer = HorizontalAxis.ItemPlacer.aligned(
                            spacing = { 12 },
                            shiftExtremeLabels = true,
                        ),
                    ),
                    marker = hiddenMarker,
                    markerVisibilityListener = markerVisibilityListener,
                    markerController = markerController,
                    layerPadding = layerPad,
                    decorations = lowerDecorations,
                    getXStep = { _, _, _ -> 1.0 },
                ),
                modelProducer = lowerProducer,
                scrollState = lowerScrollState,
                zoomState = lowerZoomState,
                chartAreaHeight = lowerHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun CartesianDrawingContext.epochToCanvasX(epochDay: Double): Float {
    val startBound = if (isLtr) layerBounds.left else layerBounds.right
    val drawingStart = startBound +
        layoutDirectionMultiplier * layerDimensions.startPadding - scroll
    return drawingStart +
        layoutDirectionMultiplier * layerDimensions.xSpacing *
        ((epochDay - ranges.minX) / ranges.xStep).toFloat()
}

private fun CartesianDrawingContext.yValueToCanvasY(value: Double): Float {
    val yRange = ranges.getYRange(null)
    val len = yRange.length.coerceAtLeast(1e-6)
    return layerBounds.bottom - ((value - yRange.minY) / len).toFloat() * layerBounds.height
}

private class RawStemsDecoration(
    private val stemColor: Color,
    private val solidCapColor: Color,
    private val hollowInteriorColor: Color,
    private val mutedColor: Color,
) : Decoration {
    private val stemPaint = Paint().apply { style = PaintingStyle.Stroke }
    private val fillPaint = Paint().apply { style = PaintingStyle.Fill }
    private val ringPaint = Paint().apply { style = PaintingStyle.Stroke }

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            val points = model.extraStore.getOrNull(DualPointsExtraKey).orEmpty()
            if (points.isEmpty()) return
            val maxRaw = points.maxOf { it.engineLoadRaw }.coerceAtLeast(100.0)
            val maxStemHeight = layerBounds.height * 0.28f

            stemPaint.color = stemColor
            stemPaint.strokeWidth = 2.dp.pixels
            ringPaint.strokeWidth = 1.6.dp.pixels

            val capRadius = 3.dp.pixels
            canvas.save()
            canvas.clipRect(layerBounds)
            for (pt in points) {
                if (!pt.hasActivity || pt.engineLoadRaw <= 0.0) continue
                val x = epochToCanvasX(pt.epochDay)
                if (x < layerBounds.left - 8f || x > layerBounds.right + 8f) continue
                val stemH = ((pt.engineLoadRaw / maxRaw).toFloat().coerceIn(0.05f, 1f)) * maxStemHeight
                val topY = layerBounds.bottom - stemH
                canvas.drawLine(Offset(x, layerBounds.bottom), Offset(x, topY), stemPaint)

                when (pt.loadQuality) {
                    LoadQuality.SUMMARY_EST, LoadQuality.GARMIN_PROXY -> {
                        fillPaint.color = hollowInteriorColor
                        ringPaint.color = solidCapColor
                        canvas.drawCircle(Offset(x, topY), capRadius, fillPaint)
                        canvas.drawCircle(Offset(x, topY), capRadius, ringPaint)
                    }
                    LoadQuality.LOW_CONF -> {
                        fillPaint.color = hollowInteriorColor
                        ringPaint.color = mutedColor
                        canvas.drawCircle(Offset(x, topY), capRadius, fillPaint)
                        canvas.drawCircle(Offset(x, topY), capRadius, ringPaint)
                    }
                    else -> {
                        fillPaint.color = solidCapColor
                        canvas.drawCircle(Offset(x, topY), capRadius, fillPaint)
                    }
                }
            }
            canvas.restore()
        }
    }
}

private class RaceTaperAndPinsDecoration(
    private val taperColor: Color,
    private val bigWeekColor: Color,
    private val primaryPinColor: Color,
    private val secondaryPinColor: Color,
    private val socialPinColor: Color,
    private val drawLabels: Boolean,
) : Decoration {
    private val washPaint = Paint().apply { style = PaintingStyle.Fill }
    private val pinPaint = Paint().apply { style = PaintingStyle.Stroke }
    private val markerFill = Paint().apply { style = PaintingStyle.Fill }
    private val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        isFakeBoldText = true
    }

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            val pins = model.extraStore.getOrNull(RacePinsExtraKey).orEmpty()
            if (pins.isEmpty()) return
            canvas.save()
            canvas.clipRect(layerBounds)
            for (pin in pins) {
                val startX = epochToCanvasX(pin.taperStartEpochDay).coerceIn(layerBounds.left, layerBounds.right)
                val endX = epochToCanvasX(pin.taperEndEpochDay).coerceIn(layerBounds.left, layerBounds.right)
                if (endX > startX) {
                    washPaint.color = if (pin.isBigWeekTrainThrough) bigWeekColor else taperColor
                    canvas.drawRect(Rect(startX, layerBounds.top, endX, layerBounds.bottom), washPaint)
                }
            }
            canvas.restore()
        }
    }

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val pins = model.extraStore.getOrNull(RacePinsExtraKey).orEmpty()
            if (pins.isEmpty()) return
            pinPaint.strokeWidth = 1.5.dp.pixels
            pinPaint.pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.pixels, 3.dp.pixels), 0f)
            canvas.save()
            canvas.clipRect(layerBounds)
            for (pin in pins) {
                val x = epochToCanvasX(pin.epochDay)
                if (x < layerBounds.left - 4f || x > layerBounds.right + 4f) continue
                val pinColor = when (pin.priority) {
                    "PRIMARY_A" -> primaryPinColor
                    "SECONDARY_B" -> secondaryPinColor
                    else -> socialPinColor
                }
                pinPaint.color = pinColor
                canvas.drawLine(Offset(x, layerBounds.top), Offset(x, layerBounds.bottom), pinPaint)

                if (drawLabels) {
                    val badgeY = layerBounds.top + 8.dp.pixels
                    markerFill.color = pinColor
                    val r = 4.dp.pixels
                    val diamond = Path().apply {
                        moveTo(x, badgeY - r)
                        lineTo(x + r, badgeY)
                        lineTo(x, badgeY + r)
                        lineTo(x - r, badgeY)
                        close()
                    }
                    canvas.drawPath(diamond, markerFill)
                    labelPaint.color = pinColor.toArgb()
                    val shortTag = pin.priority.substringAfter('_')
                    canvas.nativeCanvas.drawText(shortTag, x + 6.dp.pixels, badgeY + 4.dp.pixels, labelPaint)
                }
            }
            canvas.restore()
        }
    }
}

private class MismatchShadingDecoration(
    private val chassisBottleneckColor: Color,
    private val engineBottleneckColor: Color,
    private val bothOverreachedColor: Color,
) : Decoration {
    private val fillPaint = Paint().apply { style = PaintingStyle.Fill }

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            val points = model.extraStore.getOrNull(DualPointsExtraKey).orEmpty()
            if (points.size < 2) return
            canvas.save()
            canvas.clipRect(layerBounds)
            for (i in 0 until points.lastIndex) {
                val p0 = points[i]
                val p1 = points[i + 1]
                val mismatch = when {
                    p0.mismatchState == MismatchState.BOTH_OVERREACHED.name ||
                        p1.mismatchState == MismatchState.BOTH_OVERREACHED.name -> bothOverreachedColor
                    p0.mismatchState == MismatchState.CHASSIS_BOTTLENECK.name ||
                        p1.mismatchState == MismatchState.CHASSIS_BOTTLENECK.name -> chassisBottleneckColor
                    p0.mismatchState == MismatchState.ENGINE_BOTTLENECK.name ||
                        p1.mismatchState == MismatchState.ENGINE_BOTTLENECK.name -> engineBottleneckColor
                    else -> null
                } ?: continue

                val x0 = epochToCanvasX(p0.epochDay)
                val x1 = epochToCanvasX(p1.epochDay)
                if (x1 < layerBounds.left || x0 > layerBounds.right) continue

                val yEng0 = yValueToCanvasY(p0.engineTsb)
                val yCha0 = yValueToCanvasY(p0.chassisTsb)
                val yEng1 = yValueToCanvasY(p1.engineTsb)
                val yCha1 = yValueToCanvasY(p1.chassisTsb)

                fillPaint.color = mismatch
                val poly = Path().apply {
                    moveTo(x0, yEng0)
                    lineTo(x1, yEng1)
                    lineTo(x1, yCha1)
                    lineTo(x0, yCha0)
                    close()
                }
                canvas.drawPath(poly, fillPaint)
            }
            canvas.restore()
        }
    }
}

private class SyncedInspectLineDecoration(
    private val inspectedDate: String?,
    private val lineColor: Color,
) : Decoration {
    private val paint = Paint().apply { style = PaintingStyle.Stroke }

    override fun drawOverLayers(context: CartesianDrawingContext) {
        val dateStr = inspectedDate ?: return
        val epoch = runCatching { LocalDate.parse(dateStr).toEpochDay().toDouble() }.getOrNull() ?: return
        with(context) {
            val x = epochToCanvasX(epoch)
            if (x < layerBounds.left || x > layerBounds.right) return
            paint.color = lineColor
            paint.strokeWidth = 1.2.dp.pixels
            canvas.drawLine(Offset(x, layerBounds.top), Offset(x, layerBounds.bottom), paint)
        }
    }
}

@Composable
private fun EmptyDualLoadGhostChart(modifier: Modifier = Modifier) {
    val colors = StrideSyncTheme.colors
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = size.height
            val w = size.width
            // Subtle ghost horizontal guides
            listOf(0.25f, 0.55f, 0.80f).forEach { frac ->
                drawLine(
                    color = colors.outlineSubtle.copy(alpha = 0.5f),
                    start = Offset(0f, h * frac),
                    end = Offset(w, h * frac),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            val engGhost = Path().apply {
                moveTo(w * 0.05f, h * 0.65f)
                cubicTo(w * 0.30f, h * 0.55f, w * 0.60f, h * 0.40f, w * 0.95f, h * 0.30f)
            }
            val chaGhost = Path().apply {
                moveTo(w * 0.05f, h * 0.72f)
                cubicTo(w * 0.35f, h * 0.60f, w * 0.65f, h * 0.52f, w * 0.95f, h * 0.42f)
            }
            drawPath(
                path = engGhost,
                color = colors.enginePrimary.copy(alpha = 0.25f),
                style = Stroke(
                    width = 2.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                ),
            )
            drawPath(
                path = chaGhost,
                color = colors.chassisSecondary.copy(alpha = 0.25f),
                style = Stroke(
                    width = 2.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                ),
            )
        }
        Surface(
            shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
            color = colors.surface.copy(alpha = 0.92f),
            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
        ) {
            Text(
                text = "Import Garmin .FIT history or sync first run",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}
