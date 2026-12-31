package com.example.ui.motion

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.ui.theme.HeartRose
import com.example.ui.theme.HeartRoseGlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class GlidingTabItem(
    val id: String,
    val label: String,
    val badgeCount: Int = 0
)

/**
 * #4 Tab Pill Glide micro-interaction.
 * Renders a sleek pill container whose active indicator glides smoothly with spring physics
 * across measured tab bounds (accurately supporting both RTL Arabic and LTR layouts).
 */
@Composable
fun GlidingPillTabBar(
    tabs: List<GlidingTabItem>,
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "gliding_tab"
) {
    if (tabs.isEmpty()) return

    val reduceMotion = LocalReduceMotion.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val tabPositions = remember { mutableStateMapOf<Int, Pair<Float, Float>>() } // index -> (leftPx, widthPx)
    var rowWidthPx by remember { mutableFloatStateOf(0f) }

    val safeIndex = selectedIndex.coerceIn(0, tabs.lastIndex)
    val selectedBounds = tabPositions[safeIndex]

    val targetOffsetDp = if (selectedBounds != null && rowWidthPx > 0f) {
        with(density) {
            if (layoutDirection == LayoutDirection.Rtl) {
                // In RTL, Modifier.offset(x = dp) shifts from the right edge leftward
                (rowWidthPx - (selectedBounds.first + selectedBounds.second)).coerceAtLeast(0f).toDp()
            } else {
                selectedBounds.first.coerceAtLeast(0f).toDp()
            }
        }
    } else {
        0.dp
    }
    val targetWidthDp = if (selectedBounds != null) {
        with(density) { selectedBounds.second.coerceAtLeast(0f).toDp() }
    } else {
        0.dp
    }

    val animatedOffset by animateDpAsState(
        targetValue = targetOffsetDp,
        animationSpec = if (reduceMotion) {
            tween(60)
        } else {
            spring(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "tab_pill_offset"
    )
    val animatedWidth by animateDpAsState(
        targetValue = targetWidthDp,
        animationSpec = if (reduceMotion) {
            tween(60)
        } else {
            spring(
                dampingRatio = 0.75f,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "tab_pill_width"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_bar")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .onGloballyPositioned { coords ->
                    rowWidthPx = coords.size.width.toFloat()
                }
        ) {
            // Gliding active pill indicator behind the tab labels
            if (animatedWidth > 0.dp) {
                Box(
                    modifier = Modifier
                        .offset(x = animatedOffset)
                        .width(animatedWidth)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, tab ->
                    val isSelected = index == safeIndex
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(if (reduceMotion) 60 else 200),
                        label = "tab_text_color_$index"
                    )
                    val interactionSource = remember { MutableInteractionSource() }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 40.dp)
                            .onGloballyPositioned { coords ->
                                tabPositions[index] = Pair(
                                    coords.positionInParent().x,
                                    coords.size.width.toFloat()
                                )
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            }
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null
                            ) {
                                if (index != safeIndex) {
                                    if (hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelectTab(index)
                                }
                            }
                            .testTag("${testTagPrefix}_${tab.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (tab.badgeCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    }
                                ) {
                                    Text(
                                        text = if (tab.badgeCount > 99) "99+" else tab.badgeCount.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

data class OriginAwareMenuItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

/**
 * #7 Origin-Aware Menu micro-interaction.
 * Measures anchor bounds in window coordinates, automatically picks upward vs downward and
 * left vs right expansion based on available screen space, and scales out from the exact press origin.
 */
@Composable
fun OriginAwareMenuAnchor(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<OriginAwareMenuItem>,
    modifier: Modifier = Modifier,
    menuTestTag: String = "origin_aware_menu",
    anchor: @Composable () -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val view = LocalView.current
    val density = LocalDensity.current
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }
    var expandUpward by remember { mutableStateOf(false) }
    var alignEnd by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.onGloballyPositioned { coords ->
            val bounds = coords.boundsInWindow()
            anchorBounds = bounds
            val windowHeight = view.height.takeIf { it > 0 } ?: 1600
            val windowWidth = view.width.takeIf { it > 0 } ?: 900
            val estimatedMenuHeightPx = with(density) { (items.size * 50 + 24).dp.toPx() }
            val spaceBelow = windowHeight - bounds.bottom
            val spaceAbove = bounds.top
            expandUpward = spaceBelow < estimatedMenuHeightPx && spaceAbove > spaceBelow
            alignEnd = bounds.center.x > windowWidth * 0.5f
        }
    ) {
        anchor()

        if (expanded) {
            val scaleAnim = remember { Animatable(if (reduceMotion) 1f else 0.72f) }
            val alphaAnim = remember { Animatable(if (reduceMotion) 1f else 0f) }

            LaunchedEffect(Unit) {
                if (reduceMotion) {
                    scaleAnim.snapTo(1f)
                    alphaAnim.snapTo(1f)
                } else {
                    launch {
                        scaleAnim.animateTo(
                            1f,
                            spring(
                                dampingRatio = 0.72f,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    }
                    launch {
                        alphaAnim.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
                    }
                }
            }

            val gapPx = with(density) { 6.dp.roundToPx() }
            val marginPx = with(density) { 12.dp.roundToPx() }

            val positionProvider = remember(expandUpward, alignEnd, gapPx, marginPx) {
                object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize
                    ): IntOffset {
                        val y = if (expandUpward) {
                            (anchorBounds.top - popupContentSize.height - gapPx)
                                .coerceAtLeast(marginPx)
                        } else {
                            (anchorBounds.bottom + gapPx)
                                .coerceAtMost((windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx))
                        }
                        val x = if (alignEnd) {
                            (anchorBounds.right - popupContentSize.width)
                                .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
                        } else {
                            anchorBounds.left
                                .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
                        }
                        return IntOffset(x, y)
                    }
                }
            }

            val origin = TransformOrigin(
                pivotFractionX = if (alignEnd) 0.92f else 0.08f,
                pivotFractionY = if (expandUpward) 1f else 0f
            )

            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = onDismissRequest,
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    shadowElevation = 10.dp,
                    tonalElevation = 6.dp,
                    modifier = Modifier
                        .widthIn(min = 164.dp, max = 240.dp)
                        .graphicsLayer {
                            transformOrigin = origin
                            scaleX = scaleAnim.value
                            scaleY = scaleAnim.value
                            alpha = alphaAnim.value
                        }
                        .testTag(menuTestTag)
                ) {
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        items.forEach { item ->
                            val itemColor = when {
                                item.destructive -> MaterialTheme.colorScheme.error
                                item.selected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(
                                        if (item.selected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                                    .clickable {
                                        onDismissRequest()
                                        item.onClick()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("${menuTestTag}_item_${item.id}")
                            ) {
                                if (item.icon != null) {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = null,
                                        tint = itemColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Medium,
                                    color = itemColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * #10 Liquid Heart micro-interaction.
 * Custom Canvas heart that pulses elastically, fills upward with a subtle liquid wave,
 * emits a glowing halo ring, and bursts 6 radial micro-droplets on like.
 */
@Composable
fun LiquidHeartButton(
    liked: Boolean,
    onToggle: () -> Unit,
    likeContentDescription: String,
    unlikeContentDescription: String,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current

    val fillProgress = remember { Animatable(if (liked) 1f else 0f) }
    val pulseScale = remember { Animatable(1f) }
    val burstProgress = remember { Animatable(0f) }
    val wavePhase = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(liked, reduceMotion) {
        if (!initialized) {
            initialized = true
            fillProgress.snapTo(if (liked) 1f else 0f)
            return@LaunchedEffect
        }
        if (reduceMotion) {
            fillProgress.snapTo(if (liked) 1f else 0f)
            pulseScale.snapTo(1f)
            burstProgress.snapTo(0f)
            return@LaunchedEffect
        }

        if (liked) {
            launch {
                pulseScale.animateTo(0.74f, tween(75))
                pulseScale.animateTo(
                    1.32f,
                    spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMedium)
                )
                pulseScale.animateTo(
                    1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
            launch {
                fillProgress.snapTo(0.05f)
                fillProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
            }
            launch {
                wavePhase.snapTo(0f)
                wavePhase.animateTo((PI * 3f).toFloat(), tween(420, easing = FastOutSlowInEasing))
            }
            launch {
                burstProgress.snapTo(0f)
                burstProgress.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
                burstProgress.snapTo(0f)
            }
        } else {
            launch {
                pulseScale.animateTo(0.84f, tween(90))
                pulseScale.animateTo(1f, MotionSpecs.snappySpring())
            }
            launch {
                fillProgress.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
            }
            burstProgress.snapTo(0f)
        }
    }

    val heartRed = HeartRose
    val heartGlow = HeartRoseGlow
    val outlineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .semantics {
                contentDescription = if (liked) unlikeContentDescription else likeContentDescription
                role = Role.Button
                selected = liked
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    onToggle()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer {
                    scaleX = pulseScale.value
                    scaleY = pulseScale.value
                }
        ) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val heartW = w * 0.64f
            val heartH = h * 0.60f
            val topY = cy - heartH * 0.45f

            val heartPath = Path().apply {
                moveTo(cx, topY + heartH)
                cubicTo(
                    cx - heartW * 0.65f, topY + heartH * 0.62f,
                    cx - heartW * 0.68f, topY + heartH * 0.04f,
                    cx - heartW * 0.28f, topY
                )
                cubicTo(
                    cx - heartW * 0.06f, topY - heartH * 0.02f,
                    cx, topY + heartH * 0.16f,
                    cx, topY + heartH * 0.24f
                )
                cubicTo(
                    cx, topY + heartH * 0.16f,
                    cx + heartW * 0.06f, topY - heartH * 0.02f,
                    cx + heartW * 0.28f, topY
                )
                cubicTo(
                    cx + heartW * 0.68f, topY + heartH * 0.04f,
                    cx + heartW * 0.65f, topY + heartH * 0.62f,
                    cx, topY + heartH
                )
                close()
            }

            // Expanding liquid ripple halo & radial droplets during like burst
            val burst = burstProgress.value
            if (burst > 0.01f && burst < 0.99f) {
                val ringAlpha = (1f - burst) * 0.55f
                val ringRadius = (w * 0.28f) + (w * 0.30f * burst)
                drawCircle(
                    color = heartGlow.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.dp.toPx() * (1f - burst * 0.6f))
                )

                val particleCount = 6
                val dist = (w * 0.26f) + (w * 0.28f * burst)
                val dotRadius = 2.4.dp.toPx() * (1f - burst * 0.7f)
                for (i in 0 until particleCount) {
                    val angle = (i * (2.0 * PI / particleCount)) - PI / 2.0
                    val px = cx + (cos(angle) * dist).toFloat()
                    val py = cy + (sin(angle) * dist).toFloat()
                    drawCircle(
                        color = if (i % 2 == 0) heartRed.copy(alpha = 1f - burst) else heartGlow.copy(alpha = 1f - burst),
                        radius = dotRadius,
                        center = Offset(px, py)
                    )
                }
            }

            // Liquid rising wave clipped inside the heart shape
            val fill = fillProgress.value
            if (fill > 0.01f) {
                clipPath(heartPath) {
                    val liquidTop = (topY + heartH) - (heartH * 1.15f * fill)
                    val waveAmp = if (fill in 0.05f..0.95f) 2.8.dp.toPx() else 0f
                    val liquidPath = Path().apply {
                        moveTo(0f, h)
                        lineTo(0f, liquidTop)
                        val steps = 12
                        for (s in 0..steps) {
                            val x = (w / steps) * s
                            val y = liquidTop + sin((s * 0.85f) + wavePhase.value) * waveAmp
                            lineTo(x, y)
                        }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(path = liquidPath, color = heartRed)
                }
            }

            // Crisp heart stroke
            drawPath(
                path = heartPath,
                color = if (fill > 0.35f) heartRed else outlineColor,
                style = Stroke(
                    width = 1.9.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
