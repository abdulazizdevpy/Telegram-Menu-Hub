package com.example.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StatusActiveGreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * #1 Toggle Squash micro-interaction.
 * Pill switch whose thumb stretches horizontally & compresses vertically mid-flight
 * before bouncing into its resting position using spring physics.
 */
@Composable
fun SquashToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val reduceMotion = LocalReduceMotion.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current

    val trackWidth = 54.dp
    val trackHeight = 30.dp
    val thumbSize = 24.dp
    val horizontalPadding = 3.dp
    val travelPx = with(density) { (trackWidth - thumbSize - horizontalPadding * 2).toPx() }

    val thumbProgress = remember { Animatable(if (checked) 1f else 0f) }
    val squashX = remember { Animatable(1f) }
    val squashY = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(checked, reduceMotion) {
        val target = if (checked) 1f else 0f
        if (!initialized) {
            initialized = true
            thumbProgress.snapTo(target)
            return@LaunchedEffect
        }
        if (reduceMotion) {
            thumbProgress.snapTo(target)
            squashX.snapTo(1f)
            squashY.snapTo(1f)
        } else {
            launch {
                // Stretch horizontally & squash vertically during travel, then rebound elastically
                squashX.animateTo(1.34f, tween(95, easing = FastOutSlowInEasing))
                squashX.animateTo(
                    1f,
                    spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            launch {
                squashY.animateTo(0.80f, tween(95, easing = FastOutSlowInEasing))
                squashY.animateTo(
                    1f,
                    spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            thumbProgress.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val trackColor by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(if (reduceMotion) 60 else 220),
        label = "squash_track_color"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.8f)
        },
        animationSpec = tween(if (reduceMotion) 60 else 220),
        label = "squash_border_color"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(if (reduceMotion) 60 else 220),
        label = "squash_thumb_color"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics {
                contentDescription = contentDescriptionText
                role = Role.Switch
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    onCheckedChange(!checked)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = trackWidth, height = trackHeight)
                .clip(RoundedCornerShape(50))
                .background(trackColor)
                .border(1.dp, borderColor, RoundedCornerShape(50))
                .padding(horizontal = horizontalPadding),
            contentAlignment = Alignment.CenterStart
        ) {
            val rtlSign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
            Box(
                modifier = Modifier
                    .size(thumbSize)
                    .graphicsLayer {
                        translationX = thumbProgress.value * travelPx * rtlSign
                        scaleX = squashX.value
                        scaleY = squashY.value
                    }
                    .clip(CircleShape)
                    .background(thumbColor)
            )
        }
    }
}

/**
 * #2 Hold to Confirm (IconButton variant).
 * Requires pressing and holding until the circular progress arc completes,
 * preventing accidental destructive actions (such as deleting downloaded offline files).
 */
@Composable
fun HoldToConfirmIconButton(
    icon: ImageVector,
    contentDescription: String,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Int = 850,
    tint: Color = MaterialTheme.colorScheme.error,
    ringColor: Color = MaterialTheme.colorScheme.error,
    onShortTapHint: (() -> Unit)? = null
) {
    val reduceMotion = LocalReduceMotion.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val progress = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    var isHolding by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                onClick(label = contentDescription) {
                    onConfirmed()
                    true
                }
            }
            .pointerInput(holdDurationMs, reduceMotion, onConfirmed, onShortTapHint) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isHolding = true
                    var confirmed = false
                    var holdJob: Job? = null

                    if (!reduceMotion) {
                        scope.launch { scale.animateTo(0.90f, MotionSpecs.snappySpring()) }
                    }

                    holdJob = scope.launch {
                        try {
                            val effectiveDuration = if (reduceMotion) 350 else holdDurationMs
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = effectiveDuration,
                                    easing = LinearEasing
                                )
                            )
                            confirmed = true
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            if (!reduceMotion) {
                                launch {
                                    scale.animateTo(1.14f, MotionSpecs.snappySpring())
                                    scale.animateTo(1f, MotionSpecs.bouncySpring())
                                }
                            }
                            onConfirmed()
                        } catch (_: CancellationException) {
                            // Released before completion
                        }
                    }

                    waitForUpOrCancellation()
                    isHolding = false
                    if (!confirmed) {
                        holdJob.cancel()
                        if (progress.value < 0.85f) {
                            onShortTapHint?.invoke()
                        }
                        scope.launch {
                            progress.animateTo(0f, tween(if (reduceMotion) 50 else 220))
                        }
                        if (!reduceMotion) {
                            scope.launch { scale.animateTo(1f, MotionSpecs.bouncySpring()) }
                        }
                    } else {
                        scope.launch {
                            progress.animateTo(0f, tween(180))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val trackColor = ringColor.copy(alpha = 0.22f)
        Canvas(
            modifier = Modifier
                .size(40.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
        ) {
            val strokeWidth = 3.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            if (isHolding || progress.value > 0.01f) {
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.value,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
        )
    }
}

/**
 * #2 Hold to Confirm (Full pill button variant with circular progress indicator on the icon).
 */
@Composable
fun HoldToConfirmPillButton(
    text: String,
    icon: ImageVector,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Int = 900,
    accentColor: Color = MaterialTheme.colorScheme.error,
    onShortTapHint: (() -> Unit)? = null
) {
    val reduceMotion = LocalReduceMotion.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val progress = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .semantics {
                contentDescription = text
                role = Role.Button
                onClick(label = text) {
                    onConfirmed()
                    true
                }
            }
            .pointerInput(holdDurationMs, reduceMotion, onConfirmed, onShortTapHint) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var confirmed = false
                    if (!reduceMotion) {
                        scope.launch { scale.animateTo(0.97f, MotionSpecs.snappySpring()) }
                    }
                    val holdJob = scope.launch {
                        try {
                            val effectiveDuration = if (reduceMotion) 350 else holdDurationMs
                            progress.animateTo(1f, tween(effectiveDuration, easing = LinearEasing))
                            confirmed = true
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            onConfirmed()
                        } catch (_: CancellationException) {
                            // Released early
                        }
                    }
                    waitForUpOrCancellation()
                    if (!confirmed) {
                        holdJob.cancel()
                        if (progress.value < 0.85f) {
                            onShortTapHint?.invoke()
                        }
                        scope.launch { progress.animateTo(0f, tween(if (reduceMotion) 50 else 220)) }
                    } else {
                        scope.launch { progress.animateTo(0f, tween(180)) }
                    }
                    if (!reduceMotion) {
                        scope.launch { scale.animateTo(1f, MotionSpecs.bouncySpring()) }
                    }
                }
            }
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Subtle progress fill sweep across pill background
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                    .matchParentSize()
                    .background(accentColor.copy(alpha = 0.20f))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(26.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val ringTrack = accentColor.copy(alpha = 0.24f)
                    Canvas(modifier = Modifier.size(26.dp)) {
                        val sw = 2.4.dp.toPx()
                        val inset = sw / 2f
                        val arcSize = Size(size.width - sw, size.height - sw)
                        drawArc(
                            color = ringTrack,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = sw, cap = StrokeCap.Round)
                        )
                        if (progress.value > 0.01f) {
                            drawArc(
                                color = accentColor,
                                startAngle = -90f,
                                sweepAngle = 360f * progress.value,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(width = sw, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

sealed interface MorphButtonState {
    data class Idle(val label: String, val icon: ImageVector) : MorphButtonState
    data class Loading(val label: String, val progress: Float? = null) : MorphButtonState
    data class Success(val label: String) : MorphButtonState
    data class Error(val label: String) : MorphButtonState
}

/**
 * #6 Button to Progress micro-interaction.
 * Morphs seamlessly between Idle -> Loading (spinner or progress bar) -> Success (check) / Error (shake).
 */
@Composable
fun MorphingProgressButton(
    state: MorphButtonState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    defaultContainerColor: Color = MaterialTheme.colorScheme.primary,
    defaultContentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    val reduceMotion = LocalReduceMotion.current
    val shakeX = remember { Animatable(0f) }

    LaunchedEffect(state, reduceMotion) {
        if (state is MorphButtonState.Error && !reduceMotion) {
            shakeX.snapTo(0f)
            val offsets = listOf(-10f, 10f, -7f, 7f, -3f, 0f)
            for (target in offsets) {
                shakeX.animateTo(target, tween(45))
            }
        } else {
            shakeX.snapTo(0f)
        }
    }

    val targetContainerColor = when (state) {
        is MorphButtonState.Idle -> defaultContainerColor
        is MorphButtonState.Loading -> MaterialTheme.colorScheme.primaryContainer
        is MorphButtonState.Success -> StatusActiveGreen.copy(alpha = 0.22f)
        is MorphButtonState.Error -> MaterialTheme.colorScheme.errorContainer
    }
    val targetContentColor = when (state) {
        is MorphButtonState.Idle -> defaultContentColor
        is MorphButtonState.Loading -> MaterialTheme.colorScheme.onPrimaryContainer
        is MorphButtonState.Success -> StatusActiveGreen
        is MorphButtonState.Error -> MaterialTheme.colorScheme.onErrorContainer
    }

    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = tween(if (reduceMotion) 60 else 260),
        label = "morph_btn_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = targetContentColor,
        animationSpec = tween(if (reduceMotion) 60 else 260),
        label = "morph_btn_fg"
    )
    val cornerRadius: Dp by animateDpAsState(
        targetValue = when (state) {
            is MorphButtonState.Loading -> 24.dp
            else -> 14.dp
        },
        animationSpec = if (reduceMotion) tween(60) else MotionSpecs.snappySpring(),
        label = "morph_btn_corner"
    )

    val isLoading = state is MorphButtonState.Loading

    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shape = RoundedCornerShape(cornerRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor.copy(alpha = if (isLoading) 1f else 0.45f),
            disabledContentColor = contentColor.copy(alpha = if (isLoading) 1f else 0.55f)
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .magneticPull(enabled = enabled && !isLoading, maxOffset = 4.dp)
            .graphicsLayer { translationX = shakeX.value }
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                } else {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.92f, animationSpec = MotionSpecs.snappySpring()))
                        .togetherWith(fadeOut(tween(130)) + scaleOut(targetScale = 0.94f))
                }
            },
            label = "morph_btn_content"
        ) { current ->
            when (current) {
                is MorphButtonState.Idle -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = current.icon,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = current.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                is MorphButtonState.Loading -> {
                    if (current.progress != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = current.progress.coerceIn(0f, 1f),
                            animationSpec = tween(if (reduceMotion) 60 else 180),
                            label = "morph_btn_progress"
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp,
                                color = contentColor
                            )
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = contentColor,
                                trackColor = contentColor.copy(alpha = 0.22f)
                            )
                            Text(
                                text = current.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp,
                                color = contentColor
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = current.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                is MorphButtonState.Success -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = current.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                is MorphButtonState.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = current.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
