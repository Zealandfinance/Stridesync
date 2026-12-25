package nz.stridesync.ui.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.common.VicoTheme
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

private val ShortDateFormatter = DateTimeFormatter.ofPattern("d MMM")

fun formatShortLocalDate(isoDate: String): String {
    return runCatching { LocalDate.parse(isoDate).format(ShortDateFormatter) }.getOrDefault(isoDate)
}

fun epochDayToShortDate(epochDay: Double): String {
    return runCatching {
        LocalDate.ofEpochDay(epochDay.roundToLong()).format(ShortDateFormatter)
    }.getOrDefault("")
}

fun epochDayToIsoDate(epochDay: Double): String {
    return runCatching {
        LocalDate.ofEpochDay(epochDay.roundToLong()).toString()
    }.getOrDefault("")
}

/**
 * Observes the currently visible X-range in a Vico chart and maps it back to ISO local_date bounds.
 */
class VisibleDateRangeObserverDecoration(
    private val onVisibleDatesChanged: (startDate: String, endDate: String) -> Unit,
) : Decoration {
    private var lastStart: String? = null
    private var lastEnd: String? = null

    override fun drawOverLayers(context: CartesianDrawingContext) {
        val xSpacing = context.layerDimensions.xSpacing
        if (xSpacing <= 0f || context.ranges.xStep <= 0.0) return
        val startEpoch = context.ranges.minX +
            ((context.scroll - context.layerDimensions.startPadding) / xSpacing) *
            context.ranges.xStep
        val endEpoch = startEpoch +
            (context.layerBounds.width / xSpacing) * context.ranges.xStep

        val startIso = epochDayToIsoDate(startEpoch)
        val endIso = epochDayToIsoDate(endEpoch)
        if (startIso.isNotEmpty() && endIso.isNotEmpty() && (startIso != lastStart || endIso != lastEnd)) {
            lastStart = startIso
            lastEnd = endIso
            onVisibleDatesChanged(startIso, endIso)
        }
    }
}

@Composable
fun ProvideStrideSyncVicoTheme(content: @Composable () -> Unit) {
    val colors = StrideSyncTheme.colors
    val vicoTheme: VicoTheme = rememberM3VicoTheme(
        columnCartesianLayerColors = listOf(
            colors.enginePrimary,
            colors.bucketHighAer,
            colors.bucketAnaer,
        ),
        lineCartesianLayerColors = listOf(
            colors.enginePrimary,
            colors.chassisSecondary,
            colors.bucketHighAer,
        ),
        lineColor = colors.outlineSubtle,
        textColor = colors.textMuted,
    )
    ProvideVicoTheme(theme = vicoTheme, content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsightsChartShell(
    title: String,
    baselineConfidence: BaselineConfidence,
    trackedDays: Int,
    isFullscreen: Boolean,
    talkBackSummary: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showTimeframeChips: Boolean = false,
    timeframe: InsightsTimeframe = InsightsTimeframe.W6,
    onSelectTimeframe: ((InsightsTimeframe) -> Unit)? = null,
    showLockPanToggle: Boolean = false,
    isPanEnabled: Boolean = false,
    onTogglePan: (() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    onOpenGlossary: (() -> Unit)? = null,
    showConfidenceWatermark: Boolean = true,
    headerExtras: (@Composable ColumnScope.() -> Unit)? = null,
    footerContent: (@Composable ColumnScope.() -> Unit)? = null,
    chartContent: @Composable BoxScope.(chartAreaHeight: Dp) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val containerSize = LocalWindowInfo.current.containerSize
    val isLandscape = containerSize.width > containerSize.height
    val chartAreaHeight = if (isFullscreen) {
        if (isLandscape) 300.dp else 340.dp
    } else {
        220.dp
    }

    val cardModifier = modifier.semantics(mergeDescendants = false) {
        contentDescription = talkBackSummary
    }

    val contentBlock: @Composable ColumnScope.() -> Unit = {
        // Header row: Title (inline only, TopAppBar owns title in fullscreen) + info (?) + Lock/Pan + Expand
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (!isFullscreen) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showLockPanToggle && onTogglePan != null) {
                    Surface(
                        onClick = onTogglePan,
                        modifier = Modifier
                            .defaultMinSize(minWidth = StrideSyncDimens.minTouchTarget, minHeight = StrideSyncDimens.minTouchTarget)
                            .heightIn(min = StrideSyncDimens.minTouchTarget),
                        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                        color = if (isPanEnabled) colors.subtleTint(colors.enginePrimary) else colors.surfaceElevated,
                        border = BorderStroke(
                            width = if (isPanEnabled) 1.5.dp else StrideSyncDimens.hairlineBorder,
                            color = if (isPanEnabled) colors.enginePrimary else colors.outlineSubtle,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isPanEnabled) Icons.Rounded.OpenWith else Icons.Rounded.Lock,
                                contentDescription = if (isPanEnabled) "Pan mode active, tap to lock chart" else "Locked mode active, tap to pan and zoom",
                                tint = if (isPanEnabled) colors.enginePrimary else colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isPanEnabled) "Pan" else "Lock",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isPanEnabled) colors.enginePrimary else colors.textSecondary,
                            )
                        }
                    }
                }

                if (onOpenGlossary != null) {
                    IconButton(
                        onClick = onOpenGlossary,
                        modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = "About $title",
                            tint = colors.textMuted,
                        )
                    }
                }

                if (!isFullscreen && onExpand != null) {
                    IconButton(
                        onClick = onExpand,
                        modifier = Modifier.defaultMinSize(StrideSyncDimens.minTouchTarget, StrideSyncDimens.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Expand $title fullscreen",
                            tint = colors.enginePrimary,
                        )
                    }
                }
            }
        }

        // Optional timeframe chips (6W / 3M / 6M / 1Y / All)
        if (showTimeframeChips && onSelectTimeframe != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                InsightsTimeframe.entries.forEach { tf ->
                    val selected = tf == timeframe
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectTimeframe(tf) },
                        label = {
                            Text(
                                text = tf.label,
                                style = MaterialTheme.typography.labelMedium.tnum(),
                            )
                        },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.subtleTint(colors.enginePrimary),
                            selectedLabelColor = colors.enginePrimary,
                        ),
                    )
                }
            }
        }

        // Sticky scrubber / KPI / filter extras
        if (headerExtras != null) {
            headerExtras()
        }

        // Chart area + Baseline confidence watermark
        Box(
            modifier = Modifier.fillMaxWidth(),
        ) {
            chartContent(chartAreaHeight)
            if (showConfidenceWatermark) {
                BaselineConfidenceWatermark(
                    confidence = baselineConfidence,
                    trackedDays = trackedDays,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 4.dp),
                )
            }
        }

        if (footerContent != null) {
            footerContent()
        }
    }

    if (isFullscreen) {
        Column(
            modifier = cardModifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            content = contentBlock,
        )
    } else {
        StrideSyncCard(
            modifier = cardModifier,
            content = contentBlock,
        )
    }
}

@Composable
fun BaselineConfidenceWatermark(
    confidence: BaselineConfidence,
    trackedDays: Int,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val (label, accent) = when (confidence) {
        BaselineConfidence.LOW -> "LOW · ${trackedDays}d" to colors.statusCaution
        BaselineConfidence.MED -> "MED · ${trackedDays}d" to colors.enginePrimary
        BaselineConfidence.HIGH -> "HIGH · ${trackedDays}d" to colors.statusReady
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = colors.surface.copy(alpha = 0.86f),
        border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.55f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tnum(),
            fontWeight = FontWeight.SemiBold,
            color = accent,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun LegendMarkerChip(
    label: String,
    color: Color,
    dashed: Boolean = false,
    dotted: Boolean = false,
    hollowRing: Boolean = false,
) {
    val colors = StrideSyncTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(width = 16.dp, height = 10.dp)) {
            if (hollowRing) {
                drawCircle(
                    color = color,
                    radius = 3.5.dp.toPx(),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx()),
                )
            } else {
                val pathEffect = when {
                    dashed -> androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(5.dp.toPx(), 3.dp.toPx()),
                        0f,
                    )
                    dotted -> androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(2.dp.toPx(), 3.dp.toPx()),
                        0f,
                    )
                    else -> null
                }
                drawLine(
                    color = color,
                    start = androidx.compose.ui.geometry.Offset(0f, size.height / 2f),
                    end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2f),
                    strokeWidth = 2.5.dp.toPx(),
                    pathEffect = pathEffect,
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}
