package nz.stridesync.ui.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoadFocusChartCard(
    state: LoadFocusUiState,
    baselineConfidence: BaselineConfidence,
    isFullscreen: Boolean,
    onSelectDisplayMode: (LoadFocusDisplayMode) -> Unit,
    onClickBucket: (String) -> Unit,
    onExpand: () -> Unit,
    onOpenGlossary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val talkBackSummary = remember(state) {
        if (!state.hasHrData) {
            "3-Bucket Load Focus chart. Heart rate data is missing."
        } else {
            val summaryParts = state.buckets.joinToString(", ") { b ->
                "${b.label} ${b.actualPct.roundToInt()} percent, target ${b.targetMinPct} to ${b.targetMaxPct} percent"
            }
            "3-Bucket Load Focus chart for ${state.method.name} method, showing ${state.displayMode.name}. $summaryParts."
        }
    }

    InsightsChartShell(
        title = "3-Bucket Load Focus (28d)",
        subtitle = state.subtitleNote,
        baselineConfidence = baselineConfidence,
        trackedDays = state.trackedDays,
        isFullscreen = isFullscreen,
        talkBackSummary = talkBackSummary,
        modifier = modifier,
        onExpand = onExpand,
        onOpenGlossary = onOpenGlossary,
        showConfidenceWatermark = false,
        headerExtras = {
            val segmentedColors = SegmentedButtonDefaults.colors(
                activeContainerColor = colors.subtleTint(colors.enginePrimary),
                activeContentColor = colors.enginePrimary,
                activeBorderColor = colors.enginePrimary.copy(alpha = 0.7f),
                inactiveContainerColor = colors.surfaceElevated,
                inactiveContentColor = colors.textSecondary,
                inactiveBorderColor = colors.outlineSubtle,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    SegmentedButton(
                        selected = state.displayMode == LoadFocusDisplayMode.LOAD_PCT,
                        onClick = { onSelectDisplayMode(LoadFocusDisplayMode.LOAD_PCT) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        colors = segmentedColors,
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) {
                        Text("Load %", style = MaterialTheme.typography.labelMedium)
                    }
                    SegmentedButton(
                        selected = state.displayMode == LoadFocusDisplayMode.TIME_PCT,
                        onClick = { onSelectDisplayMode(LoadFocusDisplayMode.TIME_PCT) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        colors = segmentedColors,
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) {
                        Text("Time %", style = MaterialTheme.typography.labelMedium)
                    }
                }

                BaselineConfidenceWatermark(
                    confidence = baselineConfidence,
                    trackedDays = state.trackedDays,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )

                StrideSyncPill(
                    text = "Method: ${state.method.name}",
                    accentColor = colors.enginePrimary,
                )

                if (state.isLowWindow) {
                    StrideSyncPill(
                        text = "${state.trackedDays}/28 days",
                        accentColor = colors.statusCaution,
                    )
                }

                if (state.burstOverrideMinutes > 0) {
                    StrideSyncPill(
                        text = "incl. ${state.burstOverrideMinutes} burst min",
                        accentColor = colors.bucketAnaer,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = colors.bucketAnaer,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                    )
                }
            }
        },
        footerContent = {
            Text(
                text = if (state.hasHrData) {
                    "Tap any bucket row to inspect the top 5 contributing runs or suggest a workout."
                } else {
                    "Heart rate data needed for 3-bucket load focus. Sync a run with optical or chest HR."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        },
    ) { chartAreaHeight ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = chartAreaHeight),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.buckets.forEach { bucket ->
                val accent = when (bucket.bucketKey) {
                    "LOW_AER" -> colors.enginePrimary
                    "HIGH_AER" -> colors.bucketHighAer
                    else -> colors.bucketAnaer
                }
                BulletBucketRow(
                    bucket = bucket,
                    accentColor = accent,
                    hasHrData = state.hasHrData,
                    onClick = { onClickBucket(bucket.bucketKey) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulletBucketRow(
    bucket: LoadFocusBucketUi,
    accentColor: Color,
    hasHrData: Boolean,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val deltaColor = when {
        !hasHrData -> colors.textMuted
        bucket.inRange -> colors.statusReady
        abs(bucket.deltaPp) <= 8.0 -> colors.statusCaution
        else -> colors.statusAlert
    }
    val deltaText = when {
        !hasHrData -> "No HR"
        bucket.isMafZeroTarget && bucket.actualPct <= 0.5 -> "Target 0%"
        bucket.inRange -> "In range"
        else -> String.format(Locale.US, "%+.0f pp", bucket.deltaPp)
    }
    val deltaIcon = when {
        !hasHrData -> null
        bucket.inRange -> Icons.Rounded.CheckCircle
        bucket.deltaPp > 0.0 -> Icons.AutoMirrored.Rounded.TrendingUp
        else -> Icons.AutoMirrored.Rounded.TrendingDown
    }

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = StrideSyncDimens.minTouchTarget),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surfaceElevated.copy(alpha = 0.55f),
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = bucket.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (bucket.isMafZeroTarget) {
                        Text(
                            text = "Target 0%",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    } else {
                        Text(
                            text = "Target ${bucket.targetMinPct}–${bucket.targetMaxPct}%",
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            color = colors.textMuted,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (hasHrData) String.format(Locale.US, "%.0f%%", bucket.actualPct) else "--%",
                        style = MaterialTheme.typography.titleMedium.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = if (hasHrData) accentColor else colors.textMuted,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = colors.subtleTint(deltaColor),
                        border = BorderStroke(StrideSyncDimens.hairlineBorder, deltaColor.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (deltaIcon != null) {
                                Icon(
                                    imageVector = deltaIcon,
                                    contentDescription = null,
                                    tint = deltaColor,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                            Text(
                                text = deltaText,
                                style = MaterialTheme.typography.labelSmall.tnum(),
                                fontWeight = FontWeight.SemiBold,
                                color = deltaColor,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Inspect ${bucket.label} contributors",
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Bullet bar Canvas with framed method target bracket
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp),
            ) {
                val trackH = 14.dp.toPx()
                val trackTop = (size.height - trackH) / 2f
                val corner = CornerRadius(trackH / 2f, trackH / 2f)

                if (!hasHrData) {
                    drawRoundRect(
                        color = colors.outlineSubtle,
                        topLeft = Offset(0f, trackTop),
                        size = Size(size.width, trackH),
                        cornerRadius = corner,
                        style = Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f),
                        ),
                    )
                    return@Canvas
                }

                // Base pill rail
                drawRoundRect(
                    color = colors.background.copy(alpha = 0.65f),
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width, trackH),
                    cornerRadius = corner,
                )

                val minFrac = (bucket.targetMinPct / 100f).coerceIn(0f, 1f)
                val maxFrac = (bucket.targetMaxPct / 100f).coerceIn(minFrac, 1f)
                val targetLeft = minFrac * size.width
                val targetRight = maxFrac * size.width

                // Target band background tint
                if (targetRight > targetLeft) {
                    drawRect(
                        color = accentColor.copy(alpha = 0.16f),
                        topLeft = Offset(targetLeft, 2.dp.toPx()),
                        size = Size(targetRight - targetLeft, size.height - 4.dp.toPx()),
                    )
                }

                // Actual load fill bar
                val actualFrac = (bucket.actualPct.toFloat() / 100f).coerceIn(0f, 1f)
                val fillW = (actualFrac * size.width).coerceAtLeast(if (bucket.actualPct > 0.5) 4.dp.toPx() else 0f)
                if (fillW > 0f) {
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(0f, trackTop),
                        size = Size(fillW, trackH),
                        cornerRadius = corner,
                    )
                }

                // Framed target bracket ticks ([  ])
                val bracketColor = colors.textPrimary.copy(alpha = 0.85f)
                val strokeW = 2.dp.toPx()
                val serifLen = 4.dp.toPx()
                val topY = 1.dp.toPx()
                val botY = size.height - 1.dp.toPx()

                if (bucket.isMafZeroTarget) {
                    // Clean 0% bracket at left origin
                    drawLine(bracketColor, Offset(strokeW, topY), Offset(strokeW, botY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(strokeW, topY), Offset(strokeW + serifLen, topY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(strokeW, botY), Offset(strokeW + serifLen, botY), strokeWidth = strokeW)
                } else {
                    // Left bracket [
                    drawLine(bracketColor, Offset(targetLeft, topY), Offset(targetLeft, botY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(targetLeft, topY), Offset(targetLeft + serifLen, topY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(targetLeft, botY), Offset(targetLeft + serifLen, botY), strokeWidth = strokeW)

                    // Right bracket ]
                    val rightX = targetRight.coerceAtMost(size.width - strokeW)
                    drawLine(bracketColor, Offset(rightX, topY), Offset(rightX, botY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(rightX, topY), Offset(rightX - serifLen, topY), strokeWidth = strokeW)
                    drawLine(bracketColor, Offset(rightX, botY), Offset(rightX - serifLen, botY), strokeWidth = strokeW)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoadFocusContributorsSheet(
    bucket: LoadFocusBucketUi,
    suggestedWorkout: SuggestedBucketWorkout?,
    unitSystem: UnitSystem,
    onDismiss: () -> Unit,
    onSuggestWorkout: () -> Unit,
    onScheduleSuggestedWorkout: () -> Unit,
    onOpenActivityDebrief: (String) -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val accent = when (bucket.bucketKey) {
        "LOW_AER" -> colors.enginePrimary
        "HIGH_AER" -> colors.bucketHighAer
        else -> colors.bucketAnaer
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "${bucket.label} · Top 5 Contributors",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "28d total: %.0f load · %.0f min (Target %d–%d%%)",
                            bucket.totalLoad,
                            bucket.totalMinutes,
                            bucket.targetMinPct,
                            bucket.targetMaxPct,
                        ),
                        style = MaterialTheme.typography.bodySmall.tnum(),
                        color = colors.textSecondary,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }

            if (bucket.topContributors.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                    color = colors.surfaceElevated,
                ) {
                    Text(
                        text = "No sessions contributed to ${bucket.label} in the last 28 days.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                bucket.topContributors.forEach { item ->
                    Surface(
                        onClick = {
                            onDismiss()
                            onOpenActivityDebrief(item.activityId)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = StrideSyncDimens.minTouchTarget),
                        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                        color = colors.surfaceElevated,
                        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${formatShortLocalDate(item.localDate)} · ${item.sportKey.replace('_', ' ')}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "${UnitFormatter.formatDuration(item.durationActiveS)} · ${UnitFormatter.formatDistance(item.distanceM, unitSystem)}",
                                    style = MaterialTheme.typography.bodySmall.tnum(),
                                    color = colors.textSecondary,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = String.format(Locale.US, "+%.0f load", item.bucketLoad),
                                    style = MaterialTheme.typography.labelLarge.tnum(),
                                    color = accent,
                                )
                                Text(
                                    text = String.format(Locale.US, "%.0f%% of bucket", item.shareOfBucketPct),
                                    style = MaterialTheme.typography.labelSmall.tnum(),
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onSuggestWorkout,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = StrideSyncDimens.minTouchTarget),
                shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = colors.onSolidAccent(),
                ),
            ) {
                Icon(Icons.Rounded.FitnessCenter, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Suggest workout")
            }

            if (suggestedWorkout != null && suggestedWorkout.bucketKey == bucket.bucketKey) {
                Surface(
                    shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
                    color = colors.subtleTint(accent),
                    border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            Text(
                                text = suggestedWorkout.plan.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                            )
                        }
                        Text(
                            text = suggestedWorkout.rationale,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Expected: Engine +%.0f · Chassis +%.0f · Method %s",
                                suggestedWorkout.expectedEngineLoad,
                                suggestedWorkout.expectedChassisLoad,
                                suggestedWorkout.plan.coachingMethod?.name ?: "AUTO",
                            ),
                            style = MaterialTheme.typography.labelMedium.tnum(),
                            color = accent,
                        )
                        Button(
                            onClick = onScheduleSuggestedWorkout,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = StrideSyncDimens.minTouchTarget),
                            shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.surface,
                                contentColor = accent,
                            ),
                        ) {
                            Text("Add to Today's Plan")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
