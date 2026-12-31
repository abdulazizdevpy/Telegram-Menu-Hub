package com.example.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Global motion accessibility controls.
 * Automatically honors Android system ANIMATOR_DURATION_SCALE == 0f OR the in-app Reduce Motion toggle.
 */
val LocalReduceMotion = compositionLocalOf { false }
val LocalHapticsEnabled = compositionLocalOf { true }

fun isSystemReduceMotionEnabled(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    )
    scale <= 0.01f
}.getOrDefault(false)

object MotionSpecs {
    fun <T> bouncySpring() = spring<T>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    fun <T> snappySpring() = spring<T>(
        dampingRatio = 0.78f,
        stiffness = Spring.StiffnessMedium
    )

    fun <T> gentleSpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow
    )
}

/**
 * #3 Magnetic Button micro-interaction.
 * Gently pulls interactive buttons toward the user's finger or mouse/stylus pointer
 * and rebounds back to center with spring physics without consuming clicks.
 */
fun Modifier.magneticPull(
    enabled: Boolean = true,
    maxOffset: Dp = 6.dp,
    pressScale: Float = 0.96f,
    hoverScale: Float = 1.03f
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    if (!enabled || reduceMotion) return@composed this

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPx = with(density) { maxOffset.toPx() }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    var componentSize by remember { mutableStateOf(IntSize.Zero) }

    this
        .onSizeChanged { componentSize = it }
        .pointerInput(maxPx) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull()
                    when (event.type) {
                        PointerEventType.Press -> {
                            val target = computeMagneticOffset(change?.position, componentSize, maxPx, 0.72f)
                            scope.launch { offsetX.animateTo(target.x, MotionSpecs.snappySpring()) }
                            scope.launch { offsetY.animateTo(target.y, MotionSpecs.snappySpring()) }
                            scope.launch { scale.animateTo(pressScale, MotionSpecs.snappySpring()) }
                        }
                        PointerEventType.Move, PointerEventType.Enter -> {
                            val pressed = event.changes.any { it.pressed }
                            val factor = if (pressed) 0.9f else 0.65f
                            val target = computeMagneticOffset(change?.position, componentSize, maxPx, factor)
                            scope.launch { offsetX.snapTo(offsetX.value + (target.x - offsetX.value) * 0.45f) }
                            scope.launch { offsetY.snapTo(offsetY.value + (target.y - offsetY.value) * 0.45f) }
                            if (!pressed) {
                                scope.launch { scale.animateTo(hoverScale, MotionSpecs.snappySpring()) }
                            }
                        }
                        PointerEventType.Release, PointerEventType.Exit -> {
                            scope.launch { offsetX.animateTo(0f, MotionSpecs.bouncySpring()) }
                            scope.launch { offsetY.animateTo(0f, MotionSpecs.bouncySpring()) }
                            scope.launch { scale.animateTo(1f, MotionSpecs.bouncySpring()) }
                        }
                        else -> Unit
                    }
                }
            }
        }
        .graphicsLayer {
            translationX = offsetX.value
            translationY = offsetY.value
            scaleX = scale.value
            scaleY = scale.value
        }
}

private fun computeMagneticOffset(
    position: Offset?,
    size: IntSize,
    maxPx: Float,
    strength: Float
): Offset {
    if (position == null || size.width <= 0 || size.height <= 0) return Offset.Zero
    val cx = size.width / 2f
    val cy = size.height / 2f
    val normX = ((position.x - cx) / cx).coerceIn(-1f, 1f)
    val normY = ((position.y - cy) / cy).coerceIn(-1f, 1f)
    return Offset(normX * maxPx * strength, normY * maxPx * strength)
}

/**
 * #9 Velocity Tilt micro-interaction.
 * Applies a subtle 3D perspective tilt driven by touch/pointer velocity and position,
 * then smoothly settles back to flat on release without interfering with scrolling or taps.
 */
fun Modifier.velocityTilt(
    enabled: Boolean = true,
    maxDegrees: Float = 5.5f
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    if (!enabled || reduceMotion) return@composed this

    val scope = rememberCoroutineScope()
    val rotX = remember { Animatable(0f) }
    val rotY = remember { Animatable(0f) }
    val liftScale = remember { Animatable(1f) }
    var componentSize by remember { mutableStateOf(IntSize.Zero) }

    this
        .onSizeChanged { componentSize = it }
        .pointerInput(maxDegrees) {
            awaitPointerEventScope {
                var lastPos: Offset? = null
                var lastTimeMs = 0L
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull()
                    val now = change?.uptimeMillis ?: System.currentTimeMillis()
                    when (event.type) {
                        PointerEventType.Press -> {
                            lastPos = change?.position
                            lastTimeMs = now
                            if (change != null && componentSize.width > 0 && componentSize.height > 0) {
                                val nx = ((change.position.x / componentSize.width) - 0.5f) * 2f
                                val ny = ((change.position.y / componentSize.height) - 0.5f) * 2f
                                val targetRotY = (nx * maxDegrees * 0.55f).coerceIn(-maxDegrees, maxDegrees)
                                val targetRotX = (-ny * maxDegrees * 0.55f).coerceIn(-maxDegrees, maxDegrees)
                                scope.launch { rotX.animateTo(targetRotX, MotionSpecs.snappySpring()) }
                                scope.launch { rotY.animateTo(targetRotY, MotionSpecs.snappySpring()) }
                                scope.launch { liftScale.animateTo(0.99f, MotionSpecs.snappySpring()) }
                            }
                        }
                        PointerEventType.Move -> {
                            val pos = change?.position
                            val prev = lastPos
                            if (pos != null && prev != null && componentSize.width > 0 && componentSize.height > 0) {
                                val dt = (now - lastTimeMs).coerceAtLeast(8L).toFloat()
                                val vx = (pos.x - prev.x) / dt // px/ms
                                val vy = (pos.y - prev.y) / dt
                                val nx = ((pos.x / componentSize.width) - 0.5f) * 2f
                                val ny = ((pos.y / componentSize.height) - 0.5f) * 2f

                                // Combine velocity impulse + subtle positional tilt
                                val velRotY = (vx * 3.8f + nx * maxDegrees * 0.45f).coerceIn(-maxDegrees, maxDegrees)
                                val velRotX = (-vy * 3.8f - ny * maxDegrees * 0.45f).coerceIn(-maxDegrees, maxDegrees)

                                if (abs(velRotX - rotX.value) > 0.08f || abs(velRotY - rotY.value) > 0.08f) {
                                    scope.launch { rotX.snapTo(rotX.value + (velRotX - rotX.value) * 0.35f) }
                                    scope.launch { rotY.snapTo(rotY.value + (velRotY - rotY.value) * 0.35f) }
                                }
                            }
                            lastPos = pos
                            lastTimeMs = now
                        }
                        PointerEventType.Release, PointerEventType.Exit -> {
                            lastPos = null
                            scope.launch { rotX.animateTo(0f, MotionSpecs.bouncySpring()) }
                            scope.launch { rotY.animateTo(0f, MotionSpecs.bouncySpring()) }
                            scope.launch { liftScale.animateTo(1f, MotionSpecs.bouncySpring()) }
                        }
                        else -> Unit
                    }
                }
            }
        }
        .graphicsLayer {
            rotationX = rotX.value
            rotationY = rotY.value
            scaleX = liftScale.value
            scaleY = liftScale.value
            cameraDistance = 14f * density
        }
}

/**
 * #5 Skeleton Handoff shimmer surface.
 * Uses a single lightweight GPU linear gradient sweep when motion is enabled,
 * and falls back to a calm static surface when Reduce Motion is active.
 */
@Composable
fun ShimmerSkeletonBox(
    shape: Shape,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f)

    if (reduceMotion) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(baseColor.copy(alpha = 0.7f))
        )
        return
    }

    val transition = rememberInfiniteTransition(label = "skeleton_shimmer")
    val shimmerProgress by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_sweep"
    )

    val brush = Brush.linearGradient(
        colors = listOf(
            baseColor.copy(alpha = 0.55f),
            highlightColor,
            baseColor.copy(alpha = 0.55f)
        ),
        start = Offset(shimmerProgress * 900f - 280f, 0f),
        end = Offset(shimmerProgress * 900f + 280f, 240f)
    )

    Box(
        modifier = modifier
            .clip(shape)
            .background(brush)
    )
}

/**
 * #5 Skeleton Handoff container.
 * Performs a seamless crossfade + subtle vertical lift & scale handoff from loading skeleton
 * into real content without any jarring snap.
 */
@Composable
fun <T> SkeletonHandoffContainer(
    isLoading: Boolean,
    contentKey: T,
    modifier: Modifier = Modifier,
    skeletonContent: @Composable () -> Unit,
    realContent: @Composable (T) -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = Pair(isLoading, contentKey),
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(120)) togetherWith fadeOut(tween(100))
            } else {
                val enteringFromSkeleton = initialState.first && !targetState.first
                if (enteringFromSkeleton) {
                    ContentTransform(
                        targetContentEnter = fadeIn(tween(320, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.98f, animationSpec = MotionSpecs.snappySpring()) +
                            slideInVertically(
                                initialOffsetY = { it / 28 },
                                animationSpec = tween(320, easing = FastOutSlowInEasing)
                            ),
                        initialContentExit = fadeOut(tween(180)) +
                            scaleOut(targetScale = 0.99f, animationSpec = tween(180))
                    )
                } else {
                    fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(150))
                }
            }
        },
        label = "skeleton_handoff",
        modifier = modifier
    ) { (loading, key) ->
        if (loading) {
            skeletonContent()
        } else {
            realContent(key)
        }
    }
}
