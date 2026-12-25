package nz.stridesync.ui.insights

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.SensorsOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicalMaskReason
import nz.stridesync.engine.metrics.BiomechanicalSignal
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.rememberReduceMotionEnabled
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class CellRamp {
    NEUTRAL,
    AMBER,
    CORAL,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BiomechHeatmapChartCard(
    state: BiomechChartUiState,
    unitSystem: UnitSystem,
    baselineConfidence: BaselineConfidence,
    trackedDays: Int,
    isFullscreen: Boolean,
    onToggleRowExpanded: (String) -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
    onOpenDynamicsLegend: () -> Unit,
    onExpand: () -> Unit,
    onOpenGlossary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val collapseCount = remember(state.rows) { state.rows.count { it.formCollapseFlag } }
    val talkBackSummary = remember(state.rows, collapseCount) {
        if (state.rows.isEmpty()) {
            "Biomechanical Fatigue Q1 to Q4 heatmap. No runs of 30 minutes or longer recorded."
        } else {
            "Biomechanical Fatigue Q1 to Q4 heatmap showing last ${state.rows.size} runs of 30 minutes or more. " +
                "$collapseCount runs flagged with form collapse."
        }
    }

    InsightsChartShell(
        title = "Biomechanical Fatigue (Q1–Q4)",
        subtitle = "Late-run Q4 vs Q2 degradation on runs >= 30 min",
        baselineConfidence = baselineConfidence,
        trackedDays = trackedDays,
        isFullscreen = isFullscreen,
        talkBackSummary = talkBackSummary,
        modifier = modifier,
        showConfidenceWatermark = false,
        onExpand = onExpand,
        onOpenGlossary = onOpenGlossary,
        footerContent = {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.Center,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LegendMarkerChip(label = "Neutral", color = colors.textMuted)
                    LegendMarkerChip(label = "Watch ▲", color = colors.statusCaution)
                    LegendMarkerChip(label = "Triggered !", color = colors.statusAlert)
                }
                TextButton(
                    onClick = onOpenDynamicsLegend,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("Dynamics Legend", style = MaterialTheme.typography.labelMedium, color = colors.enginePrimary)
                }
            }
        },
    ) { chartAreaHeight ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = chartAreaHeight),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.rows.isEmpty() -> {
                    EmptyBiomechState(
                        icon = Icons.Rounded.SensorsOff,
                        title = "No >= 30 min runs yet",
                        body = "Complete runs of 30 minutes or longer with heart rate and cadence to inspect Q4 vs Q2 fatigue.",
                    )
                }
                state.sensorUnavailableOnly -> {
                    EmptyBiomechState(
                        icon = Icons.Rounded.SensorsOff,
                        title = "SENSOR_UNAVAILABLE",
                        body = "Cadence and heart-rate data are unavailable on recent >= 30 min runs. Pair wrist cadence/HR or a running dynamics pod.",
                    )
                }
                else -> {
                    HeatmapHeaderRow(allBasicWrist = state.allBasicWrist)
                    HorizontalDivider(color = colors.outlineSubtle)

                    state.rows.forEach { row ->
                        val isExpanded = state.expandedActivityId == row.activityId
                        BiomechHeatmapRow(
                            row = row,
                            allBasicWrist = state.allBasicWrist,
                            isExpanded = isExpanded,
                            unitSystem = unitSystem,
                            onClick = { onToggleRowExpanded(row.activityId) },
                            onOpenDebrief = { onOpenActivityDebrief(row.activityId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapHeaderRow(allBasicWrist: Boolean) {
    val colors = StrideSyncTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Run",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            modifier = Modifier.width(68.dp),
        )
        Text(
            text = "HR Drift",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "Cadence",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        if (allBasicWrist) {
            Text(
                text = "GCT / VO · Pod or compatible watch",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(2f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = "GCT",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "VO",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BiomechHeatmapRow(
    row: BiomechRowUi,
    allBasicWrist: Boolean,
    isExpanded: Boolean,
    unitSystem: UnitSystem,
    onClick: () -> Unit,
    onOpenDebrief: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val reduceMotion = rememberReduceMotionEnabled()

    val rowBorder = if (row.formCollapseFlag) {
        BorderStroke(2.dp, colors.statusAlert)
    } else {
        BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle)
    }

    val rowDesc = buildString {
        append("${row.localDate}, ${row.durationActiveS / 60} minutes. ")
        if (row.maskReason == BiomechanicalMaskReason.DOWNHILL_Q4) {
            append("Q4 downhill skipped, grade ${String.format(Locale.US, "%.1f", row.q4GradePct)} percent.")
        } else if (row.formCollapseFlag) {
            append("Form collapse detected.")
        }
    }

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = StrideSyncDimens.minTouchTarget)
            .semantics { contentDescription = rowDesc },
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = if (row.formCollapseFlag) colors.subtleTint(colors.statusAlert) else colors.surfaceElevated.copy(alpha = 0.5f),
        border = rowBorder,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Pinned left date label
                Column(modifier = Modifier.width(64.dp)) {
                    Text(
                        text = formatShortLocalDate(row.localDate),
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = "${row.durationActiveS / 60}m",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = colors.textMuted,
                    )
                }

                when (row.maskReason) {
                    BiomechanicalMaskReason.DOWNHILL_Q4 -> {
                        DownhillHatchMaskCell(
                            gradePct = row.q4GradePct,
                            modifier = Modifier
                                .weight(4f)
                                .heightIn(min = 36.dp),
                        )
                    }
                    BiomechanicalMaskReason.SENSOR_UNAVAILABLE -> {
                        Surface(
                            modifier = Modifier
                                .weight(4f)
                                .heightIn(min = 36.dp),
                            shape = RoundedCornerShape(6.dp),
                            color = colors.surface,
                            border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                Text(
                                    text = "SENSOR_UNAVAILABLE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                    else -> {
                        // HR Drift cell
                        val hrRamp = when {
                            BiomechanicalSignal.HR_DRIFT in row.triggeredSignals -> CellRamp.CORAL
                            (row.hrDriftBpm ?: 0.0) >= 2.5 || (row.hrDriftPct ?: 0.0) >= 1.8 -> CellRamp.AMBER
                            else -> CellRamp.NEUTRAL
                        }
                        val hrText = row.hrDriftBpm?.let {
                            "${UnitFormatter.formatSignedDelta(it)} bpm"
                        } ?: "--"
                        HeatmapDeltaCanvasCell(
                            text = hrText,
                            ramp = hrRamp,
                            modifier = Modifier.weight(1f),
                        )

                        // Cadence cell
                        val cadRamp = when {
                            BiomechanicalSignal.CADENCE_DROP in row.triggeredSignals -> CellRamp.CORAL
                            (row.cadenceDropPct ?: 0.0) >= 2.0 -> CellRamp.AMBER
                            else -> CellRamp.NEUTRAL
                        }
                        val cadText = row.cadenceDeltaSpm?.let {
                            "${UnitFormatter.formatSignedDelta(it)} spm"
                        } ?: "--"
                        HeatmapDeltaCanvasCell(
                            text = cadText,
                            ramp = cadRamp,
                            modifier = Modifier.weight(1f),
                        )

                        if (row.confidence == BiomechanicalConfidence.BASIC_WRIST || allBasicWrist) {
                            // Clean merged GCT / VO slate placeholder
                            Surface(
                                modifier = Modifier
                                    .weight(2f)
                                    .heightIn(min = 36.dp),
                                shape = RoundedCornerShape(6.dp),
                                color = colors.surface.copy(alpha = 0.7f),
                                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = "Pod or compatible watch",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else {
                            // GCT cell
                            val gctRamp = when {
                                BiomechanicalSignal.GCT_LENGTHENING in row.triggeredSignals -> CellRamp.CORAL
                                (row.gctDeltaPct ?: 0.0) >= 3.0 -> CellRamp.AMBER
                                else -> CellRamp.NEUTRAL
                            }
                            val gctText = row.gctDeltaMs?.let {
                                "${UnitFormatter.formatSignedDelta(it)} ms"
                            } ?: "--"
                            HeatmapDeltaCanvasCell(
                                text = gctText,
                                ramp = gctRamp,
                                modifier = Modifier.weight(1f),
                            )

                            // VO cell
                            val voRamp = when {
                                BiomechanicalSignal.VO_CLIMB in row.triggeredSignals -> CellRamp.CORAL
                                (row.voDeltaPct ?: 0.0) >= 3.5 -> CellRamp.AMBER
                                else -> CellRamp.NEUTRAL
                            }
                            val voText = row.voDeltaMm?.let {
                                "${UnitFormatter.formatSignedDelta(it, decimals = 1)} mm"
                            } ?: "--"
                            HeatmapDeltaCanvasCell(
                                text = voText,
                                ramp = voRamp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (row.formCollapseFlag) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = colors.statusAlert,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "FORM COLLAPSE · ${row.triggeredSignals.size} concurrent Q4 signals",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.statusAlert,
                    )
                }
            }

            // Inline Q1 -> Q4 sparkline drawer
            if (reduceMotion) {
                if (isExpanded) {
                    QuarterSparklineDrawer(
                        row = row,
                        unitSystem = unitSystem,
                        onOpenDebrief = onOpenDebrief,
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    QuarterSparklineDrawer(
                        row = row,
                        unitSystem = unitSystem,
                        onOpenDebrief = onOpenDebrief,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeatmapDeltaCanvasCell(
    text: String,
    ramp: CellRamp,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val (bgColor, strokeColor, textColor, badgeGlyph) = when (ramp) {
        CellRamp.NEUTRAL -> Quadruple(
            colors.surface,
            colors.outlineSubtle,
            colors.textPrimary,
            null,
        )
        CellRamp.AMBER -> Quadruple(
            colors.subtleTint(colors.statusCaution),
            colors.statusCaution,
            colors.statusCaution,
            "▲",
        )
        CellRamp.CORAL -> Quadruple(
            colors.subtleTint(colors.statusAlert),
            colors.statusAlert,
            colors.statusAlert,
            "!",
        )
    }

    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            drawRoundRect(color = bgColor, cornerRadius = radius)
            drawRoundRect(
                color = strokeColor,
                cornerRadius = radius,
                style = Stroke(width = if (ramp == CellRamp.CORAL) 1.5.dp.toPx() else 1.dp.toPx()),
            )
        }
        Text(
            text = if (badgeGlyph != null) "$text $badgeGlyph" else text,
            style = MaterialTheme.typography.labelSmall.tnum().copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
            ),
            fontWeight = if (ramp == CellRamp.CORAL) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun DownhillHatchMaskCell(
    gradePct: Double,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    Box(
        modifier = modifier.clip(RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            drawRoundRect(color = colors.surface.copy(alpha = 0.75f), cornerRadius = radius)
            clipRect {
                val step = 9.dp.toPx()
                val hatchColor = colors.textMuted.copy(alpha = 0.24f)
                var startX = -size.height
                while (startX < size.width + size.height) {
                    drawLine(
                        color = hatchColor,
                        start = Offset(startX, size.height),
                        end = Offset(startX + size.height, 0f),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                    startX += step
                }
            }
            drawRoundRect(
                color = colors.outlineSubtle,
                cornerRadius = radius,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = colors.surface.copy(alpha = 0.90f),
        ) {
            Text(
                text = String.format(Locale.US, "Q4 downhill — skipped (%.1f%%)", gradePct),
                style = MaterialTheme.typography.labelSmall.tnum(),
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuarterSparklineDrawer(
    row: BiomechRowUi,
    unitSystem: UnitSystem,
    onOpenDebrief: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surface,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Q1 → Q4 Progression",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                TextButton(
                    onClick = onOpenDebrief,
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text("Open Debrief", style = MaterialTheme.typography.labelMedium, color = colors.enginePrimary)
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Open run debrief",
                        tint = colors.enginePrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (row.q1toQ4Hr.size >= 2) {
                    MiniQuarterSparkline(
                        label = "HR (bpm)",
                        values = row.q1toQ4Hr,
                        lineColor = colors.statusAlert,
                        valueFormatter = { "${it.roundToInt()}" },
                    )
                }
                if (row.q1toQ4Cadence.size >= 2) {
                    MiniQuarterSparkline(
                        label = "Cadence (spm)",
                        values = row.q1toQ4Cadence,
                        lineColor = colors.enginePrimary,
                        valueFormatter = { "${it.roundToInt()}" },
                    )
                }
                if (row.q1toQ4PaceSecPerKm.size >= 2) {
                    MiniQuarterSparkline(
                        label = "Pace",
                        values = row.q1toQ4PaceSecPerKm,
                        lineColor = colors.statusReady,
                        valueFormatter = { UnitFormatter.formatPace(it, unitSystem).substringBefore(' ') },
                    )
                }
                if (row.q1toQ4Gct.size >= 2) {
                    MiniQuarterSparkline(
                        label = "GCT (ms)",
                        values = row.q1toQ4Gct,
                        lineColor = colors.chassisSecondary,
                        valueFormatter = { "${it.roundToInt()}" },
                    )
                }
                if (row.q1toQ4Vo.size >= 2) {
                    MiniQuarterSparkline(
                        label = "VO (mm)",
                        values = row.q1toQ4Vo,
                        lineColor = colors.bucketHighAer,
                        valueFormatter = { String.format(Locale.US, "%.1f", it) },
                    )
                }
            }

            if (row.triggeredSignals.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.triggeredSignals.forEach { sig ->
                        StrideSyncPill(
                            text = sig.name.replace('_', ' '),
                            accentColor = colors.statusAlert,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniQuarterSparkline(
    label: String,
    values: List<Double>,
    lineColor: Color,
    valueFormatter: (Double) -> String,
) {
    val colors = StrideSyncTheme.colors
    val chartDesc = remember(label, values) {
        "$label quarter progression: ${values.joinToString(", ") { valueFormatter(it) }}"
    }
    Surface(
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = chartDesc
        },
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier
                .width(128.dp)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
            ) {
                val minV = values.min()
                val maxV = values.max()
                val span = (maxV - minV).coerceAtLeast(1e-3)
                val pad = 5.dp.toPx()
                val path = Path()
                val pts = values.mapIndexed { idx, v ->
                    val x = if (values.size == 1) size.width / 2f else {
                        pad + (idx.toFloat() / (values.size - 1).toFloat()) * (size.width - pad * 2)
                    }
                    val norm = ((v - minV) / span).toFloat()
                    val y = (size.height - pad) - norm * (size.height - pad * 2)
                    Offset(x, y)
                }
                pts.forEachIndexed { i, offset ->
                    if (i == 0) path.moveTo(offset.x, offset.y) else path.lineTo(offset.x, offset.y)
                }
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
                pts.forEach { pt ->
                    drawCircle(color = lineColor, radius = 2.8.dp.toPx(), center = pt)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Q1 ${valueFormatter(values.first())}",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = colors.textSecondary,
                )
                Text(
                    text = "Q4 ${valueFormatter(values.last())}",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    fontWeight = FontWeight.Bold,
                    color = lineColor,
                )
            }
        }
    }
}

@Composable
private fun EmptyBiomechState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surfaceElevated,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(28.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(body, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
