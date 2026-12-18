package com.melonhu.echovault.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
    onClick: (() -> Unit)? = null,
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
    val inner: @Composable () -> Unit = {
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
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border,
            content = inner
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border,
            content = inner
        )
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

/** Material 3 Expressive 5-bar acoustic wave loader matching EchoStone's Quiet Acoustic Vault style. */
@Composable
internal fun VaultAcousticLoader(
    label: String = "正在读取加密档案…",
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "vaultAcousticLoader")
    val barFactors = listOf(0, 140, 280, 420, 560).map { delayMs ->
        transition.animateFloat(
            initialValue = 0.30f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680, delayMillis = delayMs, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bar_$delayMs"
        ).value
    }
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.height(22.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            barFactors.forEachIndexed { idx, factor ->
                val color = if (idx % 2 == 0) scheme.primary else scheme.tertiary
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight(factor)
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.85f))
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant
        )
    }
}

/** Breathing Material 3 tonal skeleton rows used inside cards while async Store queries settle. */
@Composable
internal fun VaultSkeletonLines(
    lines: Int = 3,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "vaultSkeleton")
    val alpha = transition.animateFloat(
        initialValue = 0.36f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    ).value
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha)
    val fractions = listOf(1.0f, 0.84f, 0.62f, 0.90f, 0.70f)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(lines.coerceAtLeast(1)) { idx ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(fractions[idx % fractions.size])
                    .height(if (idx == 0) 14.dp else 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(baseColor)
            )
        }
    }
}

/**
 * Material 3 Expressive morphing-polygon indicator smoothly cycling across
 * soft burst, rounded pentagon, pill, clover, flower, and oval forms.
 */
@Composable
internal fun MorphingPolygonIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = MaterialTheme.colorScheme.primary
) {
    val transition = rememberInfiniteTransition(label = "m3MorphingPolygon")
    // 6-stage continuous morph progress in [0f, 6f) over 3.9s.
    val stageProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "morphStage"
    )
    val rotationDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "morphRotation"
    )

    val path = remember { Path() }

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val maxR = this.size.minDimension * 0.44f
        val stageCount = 6
        val idxA = stageProgress.toInt().coerceIn(0, stageCount - 1)
        val idxB = (idxA + 1) % stageCount
        val rawFrac = stageProgress - idxA
        val t = FastOutSlowInEasing.transform(rawFrac.coerceIn(0f, 1f))
        val rotRad = rotationDeg * (PI / 180.0)

        val steps = 64
        val xs = FloatArray(steps)
        val ys = FloatArray(steps)
        for (i in 0 until steps) {
            val theta = 2.0 * PI * i / steps
            val rA = polygonPolarRadius(idxA, theta)
            val rB = polygonPolarRadius(idxB, theta)
            val r = (rA + (rB - rA) * t) * maxR
            val angle = theta + rotRad
            xs[i] = (cx + r * cos(angle)).toFloat()
            ys[i] = (cy + r * sin(angle)).toFloat()
        }

        path.reset()
        val startMidX = (xs[steps - 1] + xs[0]) * 0.5f
        val startMidY = (ys[steps - 1] + ys[0]) * 0.5f
        path.moveTo(startMidX, startMidY)
        for (i in 0 until steps) {
            val next = (i + 1) % steps
            val midX = (xs[i] + xs[next]) * 0.5f
            val midY = (ys[i] + ys[next]) * 0.5f
            path.quadraticTo(xs[i], ys[i], midX, midY)
        }
        path.close()
        drawPath(path = path, color = color)
    }
}

private fun polygonPolarRadius(shapeIndex: Int, theta: Double): Float = when (shapeIndex) {
    // 0: Soft 8-petal starburst
    0 -> (0.83 + 0.17 * cos(8.0 * theta)).toFloat()
    // 1: Rounded pentagon
    1 -> (0.87 + 0.11 * cos(5.0 * theta) + 0.02 * cos(10.0 * theta)).toFloat()
    // 2: Expressive pill / capsule
    2 -> {
        val c = abs(cos(theta)).pow(2.0)
        val s = abs(sin(theta)).pow(2.0)
        (1.0 / kotlin.math.sqrt((c / 1.10) + (s / 0.58))).coerceAtMost(1.05).toFloat()
    }
    // 3: Soft 4-leaf clover (Cookie 4-sided)
    3 -> (0.82 + 0.18 * cos(4.0 * theta)).toFloat()
    // 4: 7-lobe flower (Cookie 7-sided)
    4 -> (0.85 + 0.15 * cos(7.0 * theta)).toFloat()
    // 5: Rounded triangle / trefoil
    else -> (0.84 + 0.14 * cos(3.0 * theta) + 0.02 * cos(6.0 * theta)).toFloat()
}

/** Material 3 Expressive morphing-polygon centered loader matching StatsScreen style. */
@Composable
internal fun VaultExpressivePolygonLoader(
    label: String = "正在加载统计数据…",
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .padding(vertical = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        MorphingPolygonIndicator(
            size = 48.dp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { contentDescription = label }
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp)
        )
    }
}

/** Compact Material 3 Expressive morphing-polygon loader for overview cards. */
@Composable
internal fun VaultCompactPolygonLoader(
    label: String = "正在加载…",
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MorphingPolygonIndicator(
            size = 24.dp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { contentDescription = label }
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
