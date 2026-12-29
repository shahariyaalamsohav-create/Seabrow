package tech.xvanturing.freeproxy.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen

/**
 * Liquid Glass toggle switch inspired by translucent refractive glass controls:
 * - Frosted specular track that transitions with spring physics into luminous liquid emerald/accent glass
 * - Glossy capsule thumb that stretches and refracts softly on press
 * - Meets 48.dp touch target and Switch accessibility semantics
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeColor: Color = ConnectedGreen,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val trackWidth = 60.dp
    val trackHeight = 32.dp
    val thumbHeight = 26.dp
    val thumbIdleWidth = 32.dp
    val thumbPressedWidth = 36.dp
    val trackPadding = 3.dp

    val thumbWidth by animateDpAsState(
        targetValue = if (isPressed && enabled) thumbPressedWidth else thumbIdleWidth,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "lg_switch_thumb_w",
    )

    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = 460f,
        ),
        label = "lg_switch_progress",
    )

    val trackTopColor by animateColorAsState(
        targetValue = when {
            checked -> activeColor.copy(alpha = if (isDark) 0.90f else 0.92f)
            isDark -> Color.White.copy(alpha = 0.16f)
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "lg_switch_track_top",
    )
    val trackBottomColor by animateColorAsState(
        targetValue = when {
            checked -> activeColor.copy(alpha = if (isDark) 0.66f else 0.76f)
            isDark -> Color.White.copy(alpha = 0.08f)
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "lg_switch_track_bottom",
    )

    val thumbTravel = (trackWidth - thumbWidth - trackPadding * 2).coerceAtLeast(0.dp)
    val thumbOffsetX = trackPadding + thumbTravel * progress
    val thumbPressAlpha by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.72f else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "lg_switch_thumb_alpha",
    )

    val clickModifier = if (onCheckedChange != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Switch,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(clickModifier)
            .alpha(if (enabled) 1f else 0.42f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = trackWidth, height = trackHeight)
                .clip(RoundedCornerShape(50))
                .drawBehind {
                    val corner = CornerRadius(size.height / 2f, size.height / 2f)
                    // 1) Translucent liquid base gradient
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(trackTopColor, trackBottomColor),
                        ),
                        cornerRadius = corner,
                    )
                    // 2) Subtle inner top-edge recess / specular sheen
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.White.copy(alpha = if (checked) 0.28f else 0.18f),
                                0.48f to Color.Transparent,
                                1f to Color.Black.copy(alpha = if (isDark) 0.20f else 0.08f),
                            ),
                        ),
                        cornerRadius = corner,
                    )
                    // 3) Luminous specular glass border rim
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (checked) 0.65f else 0.44f),
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = if (checked) 0.42f else 0.24f),
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                        cornerRadius = corner,
                        style = Stroke(width = 1.1.dp.toPx()),
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // Refractive Liquid Glass thumb capsule
            Box(
                modifier = Modifier
                    .offset(x = thumbOffsetX)
                    .size(width = thumbWidth, height = thumbHeight)
                    .shadow(
                        elevation = if (isPressed) 2.dp else 5.dp,
                        shape = RoundedCornerShape(50),
                        ambientColor = Color.Black.copy(alpha = 0.28f),
                        spotColor = Color.Black.copy(alpha = 0.34f),
                    )
                    .clip(RoundedCornerShape(50)),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = CornerRadius(size.height / 2f, size.height / 2f)
                    // Base luminous white/frosted droplet fill (becomes clearer on press to show refraction)
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = thumbPressAlpha),
                                Color(0xFFEAF3FF).copy(alpha = thumbPressAlpha * 0.88f),
                            ),
                        ),
                        cornerRadius = r,
                    )
                    // Top curved specular lens reflection
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.92f),
                                Color.White.copy(alpha = 0.05f),
                            ),
                            startY = 0f,
                            endY = size.height * 0.55f,
                        ),
                        topLeft = Offset(size.width * 0.08f, size.height * 0.06f),
                        size = Size(size.width * 0.84f, size.height * 0.44f),
                        cornerRadius = CornerRadius(size.height * 0.25f, size.height * 0.25f),
                    )
                    // Crisp inner refractive edge
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.95f),
                                Color.White.copy(alpha = 0.28f),
                                if (checked) activeColor.copy(alpha = 0.32f) else Color.Black.copy(alpha = 0.12f),
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                        cornerRadius = r,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        }
    }
}

/**
 * Full labeled Liquid Glass Switch row (mirrors `<Switch label="..." description="..." checked={...} onChange={...} />`).
 */
@Composable
fun LiquidGlassSwitch(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    activeColor: Color = ConnectedGreen,
) {
    val rowModifier = if (enabled) {
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch, onClick = { onChange(!checked) })
    } else {
        modifier.fillMaxWidth()
    }
    Row(
        modifier = rowModifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            )
            if (description != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            activeColor = activeColor,
        )
    }
}

enum class LiquidGlassVariant {
    /** Vibrant translucent tinted glass for primary actions (replaces Material `Button`). */
    PRIMARY,

    /** Frosted soft-tinted glass for secondary / tonal actions (replaces `FilledTonalButton`). */
    TONAL,

    /** Ultra-clear crystal glass with crisp luminous specular rim (replaces `OutlinedButton`). */
    OUTLINED,
}

/**
 * Tactile Liquid Glass button with translucent gradient depth, top meniscus highlight,
 * bottom caustic bounce glow, diagonal specular rim, and bouncy spring press compression.
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: LiquidGlassVariant = LiquidGlassVariant.PRIMARY,
    tintColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = RoundedCornerShape(50),
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
    minHeight: Dp = 48.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.965f else 1f,
        animationSpec = spring(
            dampingRatio = 0.58f,
            stiffness = 520f,
        ),
        label = "lg_btn_scale",
    )

    val resolvedTint = tintColor ?: when (variant) {
        LiquidGlassVariant.PRIMARY -> colorScheme.primary
        LiquidGlassVariant.TONAL -> colorScheme.secondaryContainer
        LiquidGlassVariant.OUTLINED -> colorScheme.surfaceContainerHigh
    }

    val resolvedContentColor = contentColor ?: when {
        tintColor != null && variant == LiquidGlassVariant.PRIMARY ->
            if (tintColor.luminance() > 0.55f) Color(0xFF0C1116) else Color.White
        variant == LiquidGlassVariant.PRIMARY -> colorScheme.onPrimary
        variant == LiquidGlassVariant.TONAL -> colorScheme.onSecondaryContainer
        else -> colorScheme.onSurface
    }

    val topFillAlpha = when (variant) {
        LiquidGlassVariant.PRIMARY -> if (isDark) 0.86f else 0.90f
        LiquidGlassVariant.TONAL -> if (isDark) 0.52f else 0.72f
        LiquidGlassVariant.OUTLINED -> if (isDark) 0.28f else 0.56f
    }
    val bottomFillAlpha = when (variant) {
        LiquidGlassVariant.PRIMARY -> if (isDark) 0.64f else 0.74f
        LiquidGlassVariant.TONAL -> if (isDark) 0.30f else 0.46f
        LiquidGlassVariant.OUTLINED -> if (isDark) 0.12f else 0.28f
    }
    val sheenAlpha = when {
        isPressed && enabled -> if (isDark) 0.40f else 0.54f
        variant == LiquidGlassVariant.PRIMARY -> if (isDark) 0.30f else 0.36f
        else -> if (isDark) 0.22f else 0.48f
    }
    val borderTopAlpha = when (variant) {
        LiquidGlassVariant.PRIMARY -> if (isDark) 0.58f else 0.72f
        LiquidGlassVariant.TONAL -> if (isDark) 0.44f else 0.78f
        LiquidGlassVariant.OUTLINED -> if (isDark) 0.52f else 0.82f
    }
    val borderBottomAlpha = when (variant) {
        LiquidGlassVariant.PRIMARY -> 0.26f
        LiquidGlassVariant.TONAL -> if (isDark) 0.18f else 0.34f
        LiquidGlassVariant.OUTLINED -> if (isDark) 0.22f else 0.38f
    }

    val elevation = when {
        !enabled -> 0.dp
        isPressed -> 1.dp
        variant == LiquidGlassVariant.PRIMARY -> 6.dp
        variant == LiquidGlassVariant.TONAL -> 3.dp
        else -> 2.dp
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.44f)
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = resolvedTint.copy(alpha = if (variant == LiquidGlassVariant.PRIMARY) 0.40f else 0.18f),
                spotColor = resolvedTint.copy(alpha = if (variant == LiquidGlassVariant.PRIMARY) 0.45f else 0.22f),
            )
            .clip(shape)
            .drawBehind {
                val cornerRadiusPx = when (shape) {
                    CircleShape -> size.minDimension / 2f
                    is CornerBasedShape -> shape.topStart.toPx(size, this)
                        .coerceAtMost(size.minDimension / 2f)
                    else -> (size.minDimension / 2f).coerceAtMost(24.dp.toPx())
                }
                val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)

                // 1) Translucent liquid glass body fill
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            resolvedTint.copy(alpha = topFillAlpha),
                            resolvedTint.copy(alpha = bottomFillAlpha),
                        ),
                    ),
                    cornerRadius = corner,
                )

                // 2) Upper meniscus specular glass reflection
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.White.copy(alpha = sheenAlpha),
                            0.52f to Color.White.copy(alpha = 0.03f),
                            0.84f to Color.Transparent,
                            1f to Color.White.copy(alpha = if (isDark) 0.14f else 0.24f),
                        ),
                    ),
                    cornerRadius = corner,
                )

                // 3) Crisp diagonal refractive rim stroke
                val rimStrokeColor = if (variant == LiquidGlassVariant.OUTLINED && !isDark) {
                    colorScheme.outline.copy(alpha = 0.36f)
                } else {
                    Color.White.copy(alpha = borderBottomAlpha)
                }
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = borderTopAlpha),
                            Color.White.copy(alpha = 0.10f),
                            rimStrokeColor,
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height),
                    ),
                    cornerRadius = corner,
                    style = Stroke(width = 1.15.dp.toPx()),
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = resolvedContentColor),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

/** Convenience frosted tonal Liquid Glass button (replaces `FilledTonalButton`). */
@Composable
fun LiquidGlassTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = RoundedCornerShape(50),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = LiquidGlassVariant.TONAL,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = shape,
        contentPadding = contentPadding,
        content = content,
    )
}

/** Convenience clear-crystal outlined Liquid Glass button (replaces `OutlinedButton`). */
@Composable
fun LiquidGlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = RoundedCornerShape(50),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = LiquidGlassVariant.OUTLINED,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = shape,
        contentPadding = contentPadding,
        content = content,
    )
}

/** Circular frosted Liquid Glass icon button (replaces `FilledTonalIconButton`). */
@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color? = null,
    contentColor: Color? = null,
    content: @Composable () -> Unit,
) {
    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        enabled = enabled,
        variant = LiquidGlassVariant.TONAL,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        minHeight = 48.dp,
    ) {
        content()
    }
}

/** Floating Liquid Glass action button (replaces `FloatingActionButton`). */
@Composable
fun LiquidGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    content: @Composable () -> Unit,
) {
    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier.size(56.dp),
        enabled = enabled,
        variant = LiquidGlassVariant.PRIMARY,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(0.dp),
        minHeight = 56.dp,
    ) {
        content()
    }
}

/** Extended Floating Liquid Glass pill button (replaces `ExtendedFloatingActionButton`). */
@Composable
fun LiquidGlassExtendedFab(
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    text: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    expanded: Boolean = true,
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
    LiquidGlassButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = LiquidGlassVariant.PRIMARY,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(50),
        contentPadding = if (expanded) {
            PaddingValues(horizontal = 20.dp, vertical = 14.dp)
        } else {
            PaddingValues(horizontal = 16.dp, vertical = 14.dp)
        },
        minHeight = 56.dp,
    ) {
        icon()
        if (expanded) {
            Spacer(Modifier.width(10.dp))
            text()
        }
    }
}
