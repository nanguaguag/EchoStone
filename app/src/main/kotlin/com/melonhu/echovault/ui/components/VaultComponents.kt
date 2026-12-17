package com.melonhu.echovault.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.VaultTheme
import com.melonhu.echovault.ui.theme.tabular

internal enum class VaultSurfaceTone {
    Lowest,
    Low,
    Default,
    High,
    Primary,
    Error,
    Warning
}

internal enum class BadgeTone {
    Neutral,
    Primary,
    Secondary,
    Tertiary,
    Success,
    Warning,
    Error,
    Highlight
}

@Composable
internal fun badgeColors(tone: BadgeTone): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val semantic = VaultTheme.semanticColors
    return when (tone) {
        BadgeTone.Neutral -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
        BadgeTone.Primary -> scheme.primaryContainer to scheme.onPrimaryContainer
        BadgeTone.Secondary -> scheme.secondaryContainer to scheme.onSecondaryContainer
        BadgeTone.Tertiary -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        BadgeTone.Success -> semantic.successContainer to semantic.onSuccessContainer
        BadgeTone.Warning -> semantic.warningContainer to semantic.onWarningContainer
        BadgeTone.Error -> scheme.errorContainer to scheme.onErrorContainer
        BadgeTone.Highlight -> semantic.highlightContainer to semantic.onHighlightContainer
    }
}

@Composable
internal fun TonalSectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    icon: ImageVector? = null,
    badge: (@Composable () -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    tone: VaultSurfaceTone = VaultSurfaceTone.Low,
    shape: Shape = MaterialTheme.shapes.large,
    contentPadding: Dp = VaultDimens.CardPadding,
    contentSpacing: Dp = VaultDimens.ItemGap,
    content: @Composable ColumnScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val semantic = VaultTheme.semanticColors
    val containerColor = when (tone) {
        VaultSurfaceTone.Lowest -> scheme.surfaceContainerLowest
        VaultSurfaceTone.Low -> scheme.surfaceContainerLow
        VaultSurfaceTone.Default -> scheme.surfaceContainer
        VaultSurfaceTone.High -> scheme.surfaceContainerHigh
        VaultSurfaceTone.Primary -> scheme.primaryContainer
        VaultSurfaceTone.Error -> scheme.errorContainer
        VaultSurfaceTone.Warning -> semantic.warningContainer
    }
    val contentColor = when (tone) {
        VaultSurfaceTone.Primary -> scheme.onPrimaryContainer
        VaultSurfaceTone.Error -> scheme.onErrorContainer
        VaultSurfaceTone.Warning -> semantic.onWarningContainer
        else -> scheme.onSurface
    }
    val border = when (tone) {
        VaultSurfaceTone.Lowest, VaultSurfaceTone.Low, VaultSurfaceTone.Default ->
            BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.48f))
        VaultSurfaceTone.Error -> BorderStroke(1.dp, scheme.error.copy(alpha = 0.28f))
        VaultSurfaceTone.Warning -> BorderStroke(1.dp, semantic.warning.copy(alpha = 0.28f))
        else -> null
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = border
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            if (title != null || icon != null || badge != null || action != null) {
                SectionHeader(
                    title = title.orEmpty(),
                    subtitle = subtitle,
                    icon = icon,
                    badge = badge,
                    action = action,
                    titleColor = contentColor,
                    subtitleColor = when (tone) {
                        VaultSurfaceTone.Primary -> scheme.onPrimaryContainer.copy(alpha = 0.78f)
                        VaultSurfaceTone.Error -> scheme.onErrorContainer.copy(alpha = 0.82f)
                        VaultSurfaceTone.Warning -> semantic.onWarningContainer.copy(alpha = 0.82f)
                        else -> scheme.onSurfaceVariant
                    },
                    iconContainerColor = when (tone) {
                        VaultSurfaceTone.Primary -> scheme.primary.copy(alpha = 0.14f)
                        VaultSurfaceTone.Error -> scheme.error.copy(alpha = 0.14f)
                        VaultSurfaceTone.Warning -> semantic.warning.copy(alpha = 0.16f)
                        else -> scheme.primaryContainer.copy(alpha = 0.65f)
                    },
                    iconTint = when (tone) {
                        VaultSurfaceTone.Primary -> scheme.onPrimaryContainer
                        VaultSurfaceTone.Error -> scheme.error
                        VaultSurfaceTone.Warning -> semantic.warning
                        else -> scheme.primary
                    }
                )
            }
            content()
        }
    }
}

@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    badge: (@Composable () -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
    iconTint: Color = MaterialTheme.colorScheme.primary
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconContainerColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = iconTint)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (title.isNotEmpty()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = titleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                badge?.invoke()
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor
                )
            }
        }
        if (action != null) {
            Row(verticalAlignment = Alignment.CenterVertically, content = action)
        }
    }
}

@Composable
internal fun StatusBadge(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: BadgeTone = BadgeTone.Neutral
) {
    val (bg, fg) = badgeColors(tone)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = bg,
        contentColor = fg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = fg)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchContentDescription: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    blockerReason: String? = null,
    badge: (@Composable () -> Unit)? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    val semantic = VaultTheme.semanticColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(MaterialTheme.shapes.small)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.62f),
                    modifier = Modifier.weight(1f, fill = false)
                )
                badge?.invoke()
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
            if (!blockerReason.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = semantic.warningContainer.copy(alpha = 0.72f),
                    contentColor = semantic.onWarningContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = semantic.onWarningContainer
                        )
                        Text(
                            text = blockerReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.onWarningContainer
                        )
                    }
                }
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = switchContentDescription }
        )
    }
}

@Composable
internal fun InlineStatusBanner(
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.Info,
    tone: BadgeTone = BadgeTone.Primary,
    action: (@Composable RowScope.() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val (bg, fg) = badgeColors(tone)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = bg,
        contentColor = fg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = fg)
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = fg,
                modifier = Modifier.weight(1f)
            )
            if (action != null) {
                Row(verticalAlignment = Alignment.CenterVertically, content = action)
            }
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭提示",
                        modifier = Modifier.size(16.dp),
                        tint = fg
                    )
                }
            }
        }
    }
}

@Composable
internal fun VaultDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    )
}

@Composable
internal fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = valueColor,
            textAlign = TextAlign.End
        )
    }
}

@Composable
internal fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (action != null) {
            Spacer(Modifier.height(4.dp))
            action()
        }
    }
}

@Composable
internal fun LegendDot(
    color: Color,
    label: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun HelpInfoButton(
    title: String,
    body: String,
    contentDescription: String = "查看说明"
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { open = false }) { Text("知道了") } }
        )
    }
}
