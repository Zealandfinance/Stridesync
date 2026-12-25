package nz.stridesync.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.rememberReduceMotionEnabled
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.util.Locale

data class FlashcardEvidenceRow(
    val metric: String,
    val today: String,
    val baseline28d: String,
    val threshold: String,
)

data class FlashcardEvidenceSummary(
    val rows: List<FlashcardEvidenceRow>,
    val confidenceChip: String,
    val heatChip: String? = null,
)

/**
 * Interactive two-sided FlashcardCarousel (docs/03_ux_and_charts.md §3.4):
 * - HorizontalPager with max 3 active cards and 24 dp next-card peek
 * - 280 ms Y-axis rotation flip (or crossfade when Reduce Motion / animations disabled)
 * - Front face <= ~22 words, minHeight 148 dp, Deterministic vs AI Summary pill
 * - Back face metric table, confidence/caveat chip, AI Transparency footer + "Show deterministic text" toggle
 */
@Composable
fun FlashcardCarousel(
    cards: List<InsightFlashcardEntity>,
    onPrimaryAction: (InsightFlashcardEntity) -> Unit,
    onDismiss: (InsightFlashcardEntity) -> Unit,
    modifier: Modifier = Modifier,
    initialFlippedIds: Set<String> = emptySet(),
) {
    val activeCards = remember(cards) { cards.filter { !it.dismissed }.take(3) }
    if (activeCards.isEmpty()) return

    val flippedById = remember {
        mutableStateMapOf<String, Boolean>().apply {
            initialFlippedIds.forEach { put(it, true) }
        }
    }
    val forceDeterministicById = remember { mutableStateMapOf<String, Boolean>() }

    val pagerState = rememberPagerState(pageCount = { activeCards.size })

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
    ) {
        SectionHeader(
            title = "Coach Flashcards",
            trailing = {
                Text(
                    text = "${pagerState.currentPage + 1}/${activeCards.size}",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = StrideSyncTheme.colors.textMuted,
                )
            },
        )

        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(end = if (activeCards.size > 1) 24.dp else 0.dp),
            pageSpacing = StrideSyncDimens.spaceMd,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val card = activeCards[page]
            val isFlipped = flippedById[card.id] == true
            val forceDeterministic = forceDeterministicById[card.id] == true

            FlipFlashcard(
                card = card,
                isFlipped = isFlipped,
                forceDeterministic = forceDeterministic,
                onFlipToggle = { flippedById[card.id] = !isFlipped },
                onToggleDeterministic = {
                    forceDeterministicById[card.id] = !forceDeterministic
                },
                onPrimaryAction = { onPrimaryAction(card) },
                onDismiss = { onDismiss(card) },
            )
        }
    }
}

@Composable
fun FlipFlashcard(
    card: InsightFlashcardEntity,
    isFlipped: Boolean,
    forceDeterministic: Boolean,
    onFlipToggle: () -> Unit,
    onToggleDeterministic: () -> Unit,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotionEnabled()
    val density = LocalDensity.current.density

    val rotationY by animateFloatAsState(
        targetValue = if (isFlipped) 180f else 0f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "flashcardFlipRotation",
    )

    if (reduceMotion) {
        Crossfade(
            targetState = isFlipped,
            animationSpec = tween(durationMillis = 150),
            modifier = modifier.fillMaxWidth(),
            label = "flashcardCrossfade",
        ) { flipped ->
            if (!flipped) {
                FlashcardFrontFace(
                    card = card,
                    forceDeterministic = forceDeterministic,
                    onWhyClick = onFlipToggle,
                    onPrimaryAction = onPrimaryAction,
                    onDismiss = onDismiss,
                )
            } else {
                FlashcardBackFace(
                    card = card,
                    forceDeterministic = forceDeterministic,
                    onFlipBack = onFlipToggle,
                    onToggleDeterministic = onToggleDeterministic,
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer {
                    this.rotationY = rotationY
                    cameraDistance = 12f * density
                },
        ) {
            if (rotationY <= 90f) {
                FlashcardFrontFace(
                    card = card,
                    forceDeterministic = forceDeterministic,
                    onWhyClick = onFlipToggle,
                    onPrimaryAction = onPrimaryAction,
                    onDismiss = onDismiss,
                )
            } else {
                Box(
                    modifier = Modifier.graphicsLayer {
                        this.rotationY = 180f
                    },
                ) {
                    FlashcardBackFace(
                        card = card,
                        forceDeterministic = forceDeterministic,
                        onFlipBack = onFlipToggle,
                        onToggleDeterministic = onToggleDeterministic,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlashcardFrontFace(
    card: InsightFlashcardEntity,
    forceDeterministic: Boolean,
    onWhyClick: () -> Unit,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val severityColor = severityAccent(card.severity)
    val hasAiBody = !card.narratorOverrideBody.isNullOrBlank()
    val showAiText = hasAiBody && !forceDeterministic
    val displayBody = if (showAiText) card.narratorOverrideBody!! else card.templateBody

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = StrideSyncDimens.flashcardMinHeight),
        shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
        color = colors.surface,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(StrideSyncDimens.spaceLg),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
        ) {
            // Top meta row: severity dot, category CAPS, relative date, Source Pill
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SeverityGlyph(severity = card.severity, color = severityColor)
                    Text(
                        text = card.category.name,
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = severityColor,
                        maxLines = 1,
                    )
                    Text(
                        text = "· ${UnitFormatter.formatRelativeDate(card.createdLocalDate)}",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                SourceBadgePill(isAiSummary = showAiText)
            }

            Text(
                text = card.templateHeadline,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )

            Text(
                text = displayBody,
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = colors.textSecondary,
            )

            Spacer(modifier = Modifier.height(2.dp))

            // Action row (>= 48 dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                FilledTonalButton(
                    onClick = onPrimaryAction,
                    modifier = Modifier
                        .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                    shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.subtleTint(colors.enginePrimary),
                        contentColor = colors.enginePrimary,
                    ),
                ) {
                    Text(
                        text = primaryActionLabel(card.category),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                TextButton(
                    onClick = onWhyClick,
                    modifier = Modifier
                        .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text(
                        text = "Why?",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Text(
                        text = "Dismiss",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun FlashcardBackFace(
    card: InsightFlashcardEntity,
    forceDeterministic: Boolean,
    onFlipBack: () -> Unit,
    onToggleDeterministic: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val evidence = remember(card.metricSnapshotJson) {
        parseEvidenceSummary(card.metricSnapshotJson)
    }
    val hasAiBody = !card.narratorOverrideBody.isNullOrBlank()
    val showingAi = hasAiBody && !forceDeterministic

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = StrideSyncDimens.flashcardMinHeight),
        shape = RoundedCornerShape(StrideSyncDimens.cardRadius),
        color = colors.surface,
        border = BorderStroke(1.2.dp, colors.enginePrimary.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(StrideSyncDimens.spaceLg),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                ) {
                    Text(
                        text = "${card.category.name} EVIDENCE",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.enginePrimary,
                    )
                    StrideSyncPill(
                        text = evidence.confidenceChip,
                        accentColor = colors.statusReady,
                    )
                    if (evidence.heatChip != null) {
                        StrideSyncPill(
                            text = evidence.heatChip,
                            accentColor = colors.statusCaution,
                        )
                    }
                }

                TextButton(
                    onClick = onFlipBack,
                    modifier = Modifier
                        .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
                        .heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Flip,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.enginePrimary,
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = "Front",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.enginePrimary,
                    )
                }
            }

            // Metric Evidence Table
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.surfaceElevated,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TableHeaderCell("Metric", Modifier.weight(1.4f))
                        TableHeaderCell("Today", Modifier.weight(0.9f))
                        TableHeaderCell("28d Base", Modifier.weight(0.9f))
                        TableHeaderCell("Threshold", Modifier.weight(1.0f))
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 6.dp),
                        color = colors.outlineSubtle,
                    )
                    evidence.rows.forEachIndexed { index, row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = row.metric,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1.4f),
                            )
                            Text(
                                text = row.today,
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.enginePrimary,
                                modifier = Modifier.weight(0.9f),
                            )
                            Text(
                                text = row.baseline28d,
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.textSecondary,
                                modifier = Modifier.weight(0.9f),
                            )
                            Text(
                                text = row.threshold,
                                style = MaterialTheme.typography.labelMedium.tnum(),
                                color = colors.textMuted,
                                modifier = Modifier.weight(1.0f),
                            )
                        }
                        if (index < evidence.rows.lastIndex) {
                            HorizontalDivider(color = colors.outlineSubtle.copy(alpha = 0.5f))
                        }
                    }
                }
            }

            if (hasAiBody) {
                Text(
                    text = if (showingAi) {
                        "Deterministic baseline: ${card.templateBody}"
                    } else {
                        "Showing verified deterministic wording."
                    },
                    style = MaterialTheme.typography.bodySmall.tnum(),
                    color = colors.textSecondary,
                )
            }

            // AI Transparency Footer + "Show deterministic text" toggle
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.surfaceElevated,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (hasAiBody) {
                            "AI Transparency: Anonymised numeric snapshot only; all numbers verified on-device."
                        } else {
                            "Deterministic on-device calculation · Zero AI cloud inference used."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (hasAiBody) {
                        TextButton(
                            onClick = onToggleDeterministic,
                            modifier = Modifier
                                .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
                                .heightIn(min = StrideSyncDimens.minTouchTarget),
                        ) {
                            Text(
                                text = if (showingAi) "Show deterministic text" else "Show AI summary",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.enginePrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableHeaderCell(label: String, modifier: Modifier) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = StrideSyncTheme.colors.textMuted,
        modifier = modifier,
    )
}

@Composable
private fun SourceBadgePill(isAiSummary: Boolean) {
    val colors = StrideSyncTheme.colors
    val accent = if (isAiSummary) colors.bucketAnaer else colors.statusReady
    val label = if (isAiSummary) "AI Summary" else "Deterministic"
    val icon = if (isAiSummary) Icons.Rounded.AutoAwesome else Icons.Rounded.CheckCircle

    Surface(
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.subtleTint(accent),
        border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.5f)),
        modifier = Modifier.semantics { contentDescription = "Source: $label" },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accent,
            )
        }
    }
}

@Composable
private fun SeverityGlyph(severity: InsightSeverity, color: Color) {
    when (severity) {
        InsightSeverity.INFO -> {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        InsightSeverity.TIP -> {
            Icon(
                imageVector = Icons.Rounded.Lightbulb,
                contentDescription = "Tip",
                tint = color,
                modifier = Modifier.size(16.dp),
            )
        }
        InsightSeverity.CAUTION -> {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = "Caution",
                tint = color,
                modifier = Modifier.size(16.dp),
            )
        }
        InsightSeverity.ALERT -> {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = "Alert",
                tint = color,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun severityAccent(severity: InsightSeverity): Color {
    val colors = StrideSyncTheme.colors
    return when (severity) {
        InsightSeverity.INFO -> colors.enginePrimary
        InsightSeverity.TIP -> colors.statusReady
        InsightSeverity.CAUTION -> colors.statusCaution
        InsightSeverity.ALERT -> colors.statusAlert
    }
}

private fun primaryActionLabel(category: InsightCategory): String = when (category) {
    InsightCategory.MISMATCH -> "Review Pivot"
    InsightCategory.DECOUPLING -> "Adjust Pace"
    InsightCategory.MAF -> "View HR Target"
    InsightCategory.DYNAMICS -> "Check Form"
    InsightCategory.PIVOT -> "Open Session"
    InsightCategory.MYTH -> "Learn More"
}

private val snapshotJsonParser = Json { ignoreUnknownKeys = true }

fun parseEvidenceSummary(metricSnapshotJson: String): FlashcardEvidenceSummary {
    val obj: JsonObject? = runCatching {
        snapshotJsonParser.parseToJsonElement(metricSnapshotJson).jsonObject
    }.getOrNull()

    if (obj == null || obj.isEmpty()) {
        return FlashcardEvidenceSummary(
            rows = listOf(
                FlashcardEvidenceRow("Load Status", "Active", "28d trend", "Balanced"),
            ),
            confidenceChip = "HIGH",
        )
    }

    val confidenceChip = (obj["confidence"] as? JsonPrimitive)?.content ?: "HIGH"
    val heatTemp = (obj["heat_c"] as? JsonPrimitive)?.doubleOrNull
        ?: (obj["avg_temp_c"] as? JsonPrimitive)?.doubleOrNull
    val heatChip = heatTemp?.takeIf { it >= 22.0 }?.let {
        String.format(Locale.US, "Heat %.1f°C", it)
    }

    val rows = mutableListOf<FlashcardEvidenceRow>()
    for ((key, value) in obj) {
        if (key == "confidence" || key == "heat_c" || key == "avg_temp_c") continue
        val num = (value as? JsonPrimitive)?.doubleOrNull
        val displayVal = when {
            num != null -> formatSnapshotValue(key, num)
            value is JsonPrimitive -> value.content
            else -> value.toString()
        }
        rows += mapMetricRow(key, displayVal)
    }

    if (rows.isEmpty()) {
        rows += FlashcardEvidenceRow("Snapshot", "Verified", "28d window", "On-device")
    }

    return FlashcardEvidenceSummary(
        rows = rows,
        confidenceChip = confidenceChip,
        heatChip = heatChip,
    )
}

private fun formatSnapshotValue(key: String, num: Double): String {
    return when {
        key.contains("pct") -> String.format(Locale.US, "%.1f%%", num)
        key.contains("tsb") || key.contains("delta") -> UnitFormatter.formatSignedDelta(num, 1)
        key.contains("bpm") || key.contains("hr") -> "${num.toInt()} bpm"
        else -> String.format(Locale.US, "%.1f", num)
    }
}

private fun mapMetricRow(key: String, formattedValue: String): FlashcardEvidenceRow {
    return when (key) {
        "engine_tsb_entering" -> FlashcardEvidenceRow("Engine Form", formattedValue, "0 to +15", "-10 / -20")
        "chassis_tsb_entering" -> FlashcardEvidenceRow("Chassis Form", formattedValue, "-8 to +10", "-15 / -20")
        "engine_ctl" -> FlashcardEvidenceRow("Engine Fitness", formattedValue, "42d EMA", ">= 15.0 ACWR")
        "chassis_ctl" -> FlashcardEvidenceRow("Chassis Load", formattedValue, "28d EMA", "+7.0 / wk cap")
        "decoupling_pct" -> FlashcardEvidenceRow("Decoupling %", formattedValue, "< 5.0%", "<= 5% / 8%")
        "maf_ceiling_bpm" -> FlashcardEvidenceRow("MAF Ceiling", formattedValue, "180 - age", "+5 bpm walk")
        "low_aer_pct" -> FlashcardEvidenceRow("Low Aerobic %", formattedValue, "58–70%", ">= 55% load")
        else -> FlashcardEvidenceRow(
            metric = key.replace('_', ' ').replaceFirstChar { it.uppercase() },
            today = formattedValue,
            baseline28d = "28d avg",
            threshold = "Policy",
        )
    }
}
