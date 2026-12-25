package nz.stridesync.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.ui.TopBarSyncStatus
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.rememberReduceMotionEnabled
import nz.stridesync.ui.theme.tnum

/**
 * Consistent top bar across all 4 tabs (docs/03_ux_and_charts.md §3.1):
 * - Left: rolling cycle badge (e.g. Cycle 4 · Day 3/12)
 * - Right: 4-state Sync Status indicator (shape + colour + label) + one-tap Persona Switch chip
 */
@Composable
fun StrideSyncTopBar(
    cycleLabel: String,
    syncStatus: TopBarSyncStatus,
    syncStatusLabel: String,
    personaTrack: PersonaTrack,
    onSyncClick: () -> Unit,
    onTogglePersona: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surface,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = StrideSyncDimens.spaceLg, vertical = StrideSyncDimens.spaceSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Rolling cycle badge
            Surface(
                shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                color = colors.surfaceElevated,
                border = BorderStroke(StrideSyncDimens.hairlineBorder, colors.outlineSubtle),
            ) {
                Text(
                    text = cycleLabel,
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            // Right: 4-state Sync Status dot + Persona Switch chip
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
            ) {
                SyncStatusChip(
                    status = syncStatus,
                    label = syncStatusLabel,
                    onClick = onSyncClick,
                )
                PersonaSwitchChip(
                    track = personaTrack,
                    onClick = onTogglePersona,
                )
            }
        }
    }
}

@Composable
private fun SyncStatusChip(
    status: TopBarSyncStatus,
    label: String,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val reduceMotion = rememberReduceMotionEnabled()
    val accent = when (status) {
        TopBarSyncStatus.SYNCED -> colors.statusReady
        TopBarSyncStatus.PULLING -> colors.enginePrimary
        TopBarSyncStatus.UNACKED_OR_STALE -> colors.statusCaution
        TopBarSyncStatus.OFFLINE -> colors.textMuted
    }

    val spinAngle = if (status == TopBarSyncStatus.PULLING && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "syncSpin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "syncAngle",
        )
        angle
    } else {
        0f
    }

    Surface(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
            .heightIn(min = StrideSyncDimens.minTouchTarget)
            .semantics { contentDescription = "Sync status: $label. Tap to open sync and backup." },
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.surfaceElevated,
        border = BorderStroke(StrideSyncDimens.hairlineBorder, accent.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (status) {
                TopBarSyncStatus.SYNCED -> {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                TopBarSyncStatus.PULLING -> {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        drawArc(
                            color = accent,
                            startAngle = spinAngle,
                            sweepAngle = 250f,
                            useCenter = false,
                            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                }
                TopBarSyncStatus.UNACKED_OR_STALE -> {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                TopBarSyncStatus.OFFLINE -> {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val strokeW = 1.8.dp.toPx()
                        drawCircle(
                            color = accent,
                            style = Stroke(width = strokeW),
                        )
                        drawLine(
                            color = accent,
                            start = androidx.compose.ui.geometry.Offset(size.width * 0.25f, size.height * 0.5f),
                            end = androidx.compose.ui.geometry.Offset(size.width * 0.75f, size.height * 0.5f),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (status == TopBarSyncStatus.OFFLINE) colors.textSecondary else accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PersonaSwitchChip(
    track: PersonaTrack,
    onClick: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val isEngine = track == PersonaTrack.ENGINE_BUILDER
    val accent = if (isEngine) colors.enginePrimary else colors.chassisSecondary
    val badgeLetter = if (isEngine) "A" else "B"
    val badgeName = if (isEngine) "Engine" else "Goal"

    Surface(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = StrideSyncDimens.minTouchTarget)
            .heightIn(min = StrideSyncDimens.minTouchTarget)
            .semantics {
                contentDescription = "Persona track $badgeName. Tap to switch between Engine and Goal mode."
            },
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = colors.subtleTint(accent),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.75f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = badgeLetter,
                style = MaterialTheme.typography.labelMedium.tnum(),
                fontWeight = FontWeight.Bold,
                color = accent,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = badgeName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}
