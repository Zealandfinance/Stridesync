package nz.stridesync.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum

@Composable
fun StrideSyncCard(
    modifier: Modifier = Modifier,
    containerColor: Color = StrideSyncTheme.colors.surface,
    borderColor: Color = StrideSyncTheme.colors.outlineSubtle,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(StrideSyncDimens.cardRadius)
    val border = BorderStroke(StrideSyncDimens.hairlineBorder, borderColor)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = border,
        ) {
            Column(
                modifier = Modifier.padding(StrideSyncDimens.spaceLg),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                content = content,
            )
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = border,
        ) {
            Column(
                modifier = Modifier.padding(StrideSyncDimens.spaceLg),
                verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                content = content,
            )
        }
    }
}

@Composable
fun StrideSyncPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    dashedBorder: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = StrideSyncTheme.colors
    val radius = StrideSyncDimens.chipRadius
    val bgColor = colors.subtleTint(accentColor)
    val borderModifier = if (dashedBorder) {
        Modifier.dashedRoundedBorder(
            color = accentColor,
            cornerRadius = radius,
            strokeWidth = 1.5.dp,
        )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier.then(borderModifier),
        shape = RoundedCornerShape(radius),
        color = bgColor,
        border = if (dashedBorder) null else BorderStroke(StrideSyncDimens.hairlineBorder, accentColor.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon()
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.tnum(),
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = StrideSyncTheme.colors.textPrimary,
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StrideSyncDimens.spaceSm),
                content = trailing,
            )
        }
    }
}

fun Modifier.dashedRoundedBorder(
    color: Color,
    cornerRadius: Dp = StrideSyncDimens.chipRadius,
    strokeWidth: Dp = 1.5.dp,
    dashOn: Dp = 6.dp,
    dashOff: Dp = 4.dp,
): Modifier = drawWithContent {
    drawContent()
    val strokePx = strokeWidth.toPx()
    val radiusPx = cornerRadius.toPx()
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radiusPx, radiusPx),
        style = Stroke(
            width = strokePx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashOn.toPx(), dashOff.toPx()), 0f),
        ),
    )
}

@Composable
fun AccessibleActionChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = StrideSyncTheme.colors.enginePrimary,
    selected: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minWidth = StrideSyncDimens.minTouchTarget, minHeight = StrideSyncDimens.minTouchTarget)
            .heightIn(min = StrideSyncDimens.minTouchTarget),
        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
        color = if (selected) colors.subtleTint(accentColor) else colors.surfaceElevated,
        border = BorderStroke(
            width = if (selected) 1.5.dp else StrideSyncDimens.hairlineBorder,
            color = if (selected) accentColor else colors.outlineSubtle,
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}
