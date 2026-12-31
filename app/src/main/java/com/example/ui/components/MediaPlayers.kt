package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.BotPost
import com.example.data.BotTreeHelper
import com.example.media.MediaResolutionResult
import com.example.media.SharedAudioPlayerEngine
import com.example.media.TelegramMediaService
import com.example.ui.AppStrings
import com.example.ui.DownloadProgressState
import com.example.ui.theme.MonoFontFamily
import com.example.ui.motion.HoldToConfirmIconButton
import com.example.ui.motion.LiquidHeartButton
import com.example.ui.motion.OriginAwareMenuAnchor
import com.example.ui.motion.OriginAwareMenuItem
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

@OptIn(UnstableApi::class)
@Composable
private fun rememberStreamingExoPlayer(
    mediaService: TelegramMediaService,
    streamUrl: String?,
    autoPlay: Boolean = false,
    muted: Boolean = false,
    loop: Boolean = false,
    initialPositionMs: Long = 0L,
    onPlayStarted: () -> Unit = {},
    onDisposePosition: (Long) -> Unit = {},
    onPlayerError: (message: String, isExpiredHttpUrl: Boolean) -> Unit = { _, _ -> }
): ExoPlayer? {
    val context = LocalContext.current
    if (streamUrl.isNullOrBlank()) return null

    val player = remember(streamUrl) {
        val httpFactory = OkHttpDataSource.Factory(mediaService.streamingOkHttpClient)
            .setDefaultRequestProperties(mapOf("Cache-Control" to "public, max-age=3600"))
        val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext, httpFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 45_000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .build()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ !muted)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(streamUrl))
                volume = if (muted) 0f else 1f
                repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                if (initialPositionMs > 0L) {
                    seekTo(initialPositionMs)
                }
                playWhenReady = autoPlay
                prepare()
            }
    }

    var tracked by remember(streamUrl) { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (!muted) {
                        SharedAudioPlayerEngine.pauseIfPlaying()
                    }
                    if (!tracked) {
                        tracked = true
                        onPlayStarted()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                val isExpired = httpCode == 404 || httpCode == 410
                val msg = error.localizedMessage ?: "Video playback error (${error.errorCodeName})"
                onPlayerError(msg, isExpired)
            }
        }
        player.addListener(listener)
        onDispose {
            onDisposePosition(player.currentPosition.coerceAtLeast(0L))
            player.removeListener(listener)
            player.release()
        }
    }
    return player
}

/**
 * High-responsiveness Audio / Voice player backed by SharedAudioPlayerEngine:
 * - Preloads the opening 256 KB directly into a shared 120 MB disk LRU cache in the background
 * - Reuses a single warm ExoPlayer for near-instant playback startup and seamless track switching
 * - Displays exact file title & performer (Telegram metadata or cached ID3v2 tags)
 * - Supports both tap-to-seek and smooth horizontal drag-to-seek on the waveform scrubber
 */
@Composable
fun CloudAudioPlayerCard(
    post: BotPost,
    isVoice: Boolean,
    resolution: MediaResolutionResult?,
    downloadState: DownloadProgressState?,
    mediaService: TelegramMediaService,
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    onPlayTracked: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier,
    localFileUri: String? = null,
    isSavedInApp: Boolean = !localFileUri.isNullOrBlank(),
    onDeleteClick: (() -> Unit)? = null,
    onCancelDownload: () -> Unit = {},
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onCopyTitle: ((String) -> Unit)? = null,
    onDeleteHint: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val fileId = post.fileId.orEmpty()
    val readyResult = resolution as? MediaResolutionResult.Ready
    val readyUrl = localFileUri?.takeIf { it.isNotBlank() } ?: readyResult?.streamUrl
    val resolvedFileSize = post.fileSize ?: readyResult?.contentLength
    val postDurationMs = (post.durationSeconds ?: 0L).coerceAtLeast(0L) * 1000L

    // Observe shared warm player engine states
    val playbackState by SharedAudioPlayerEngine.playbackState.collectAsStateWithLifecycle()
    val preloadedIds by SharedAudioPlayerEngine.preloadedFileIds.collectAsStateWithLifecycle()
    val trackDurations by SharedAudioPlayerEngine.trackDurations.collectAsStateWithLifecycle()
    val trackMetadata by SharedAudioPlayerEngine.trackMetadata.collectAsStateWithLifecycle()

    val isActive = fileId.isNotEmpty() && playbackState.activeFileId == fileId
    val isPlaying = isActive && playbackState.isPlaying
    val isBuffering = isActive && playbackState.isBuffering
    val isPreloaded = isSavedInApp || (fileId in preloadedIds)

    var pendingPlay by remember(fileId) { mutableStateOf(false) }
    var userAttemptedPlay by remember(fileId) { mutableStateOf(false) }
    var playbackSpeed by remember(fileId) { mutableFloatStateOf(1.0f) }
    var dragFraction by remember(fileId) { mutableStateOf<Float?>(null) }

    val cachedMeta = trackMetadata[fileId]
    val audioTitle = if (isVoice) {
        post.appTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: post.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: post.caption?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.voiceMessage
    } else {
        post.resolveAudioTitle(
            cachedTitle = cachedMeta?.title,
            fallbackLabel = strings.audioLabel
        )
    }

    val audioPerformer = if (isVoice) {
        post.resolveAudioPerformer(null)
    } else {
        post.resolveAudioPerformer(cachedMeta?.performer)
    }

    val needsId3 = !isVoice && (
        (post.appTitle.isNullOrBlank() && post.title.isNullOrBlank()) ||
            (post.appPerformer.isNullOrBlank() && post.performer.isNullOrBlank())
        )
    val startupAlreadySaved = isSavedInApp || SharedAudioPlayerEngine.isStartupAlreadySaved(fileId, needsId3)

    // Step 1: Resolve Telegram CDN URL on viewport entry ONLY if startup bytes/metadata aren't saved on disk yet
    LaunchedEffect(fileId, localFileUri, startupAlreadySaved) {
        if (fileId.isNotEmpty() && localFileUri.isNullOrBlank() && !startupAlreadySaved) {
            onRequestResolve()
        }
    }

    // Step 2: Save opening 256 KB into persistent app storage + resolve duration & tags once
    LaunchedEffect(fileId, readyUrl, postDurationMs, resolvedFileSize, startupAlreadySaved) {
        if (fileId.isNotEmpty() && !readyUrl.isNullOrBlank() && !startupAlreadySaved) {
            SharedAudioPlayerEngine.preloadAudioHead(
                context = context,
                mediaService = mediaService,
                fileId = fileId,
                streamUrl = readyUrl,
                extractId3Metadata = needsId3,
                knownDurationMs = postDurationMs,
                knownFileSizeBytes = resolvedFileSize
            )
        }
    }

    // Step 3: If the user tapped Play while the URL was still resolving, start immediately once ready
    LaunchedEffect(readyUrl, pendingPlay) {
        if (pendingPlay && !readyUrl.isNullOrBlank() && fileId.isNotEmpty()) {
            pendingPlay = false
            onPlayTracked()
            SharedAudioPlayerEngine.togglePlayPause(
                context = context,
                mediaService = mediaService,
                fileId = fileId,
                streamUrl = readyUrl,
                speed = playbackSpeed,
                title = audioTitle,
                performer = audioPerformer
            )
        }
    }

    // Cancel pending play if resolution failed
    LaunchedEffect(resolution) {
        if (resolution != null && resolution !is MediaResolutionResult.Ready) {
            pendingPlay = false
        }
    }

    // Auto-refresh expired Telegram CDN URL (HTTP 404/410) once
    LaunchedEffect(playbackState.expiredFileId) {
        if (fileId.isNotEmpty() && playbackState.expiredFileId == fileId) {
            SharedAudioPlayerEngine.clearExpiredSignal(fileId)
            pendingPlay = true
            onRetryResolve()
        }
    }

    val durationMs = when {
        isActive && playbackState.durationMs > 0L -> playbackState.durationMs
        (trackDurations[fileId] ?: 0L) > 0L -> trackDurations[fileId] ?: 0L
        postDurationMs > 0L -> postDurationMs
        else -> 0L
    }
    val livePositionMs = if (isActive) playbackState.positionMs else 0L
    val displayPositionMs = dragFraction?.let { frac ->
        if (durationMs > 0L) (frac * durationMs).toLong() else 0L
    } ?: livePositionMs

    val progress = dragFraction ?: if (durationMs > 0L) {
        (livePositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val bufferedFraction = when {
        isActive -> playbackState.bufferedFraction
        isPreloaded -> 0.18f
        else -> 0f
    }

    val playerError = if (playbackState.errorFileId == fileId) playbackState.errorMessage else null
    val showPlaySpinner = pendingPlay || isBuffering

    var showSpeedMenu by remember(fileId) { mutableStateOf(false) }
    var showMoreMenu by remember(fileId) { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .velocityTilt(maxDegrees = 4f),
        shape = RoundedCornerShape(18.dp),
        color = if (isVoice) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (isActive) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        } else {
            null
        },
        tonalElevation = if (isActive) 3.dp else 1.dp
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // 1. العنوان + القلب السائل + قائمة خيارات من نقطة الضغط
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isVoice) Icons.Filled.Mic else Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = audioTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onToggleFavorite != null) {
                    LiquidHeartButton(
                        liked = isFavorite,
                        onToggle = onToggleFavorite,
                        likeContentDescription = strings.likeContentDesc,
                        unlikeContentDescription = strings.unlikeContentDesc,
                        modifier = Modifier.testTag("liquid_heart_${fileId.take(8)}")
                    )
                }
                if (onCopyTitle != null || onToggleFavorite != null) {
                    val menuItems = buildList {
                        if (onCopyTitle != null) {
                            add(
                                OriginAwareMenuItem(
                                    id = "copy",
                                    label = strings.copyTitleAction,
                                    icon = Icons.Filled.ContentCopy,
                                    onClick = { onCopyTitle(audioTitle) }
                                )
                            )
                        }
                        if (onToggleFavorite != null) {
                            add(
                                OriginAwareMenuItem(
                                    id = "fav",
                                    label = if (isFavorite) strings.unlikeContentDesc else strings.likeContentDesc,
                                    icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    selected = isFavorite,
                                    onClick = onToggleFavorite
                                )
                            )
                        }
                        if (onDeleteClick == null && !isSavedInApp) {
                            val isDownloading = downloadState?.inProgress == true
                            add(
                                OriginAwareMenuItem(
                                    id = "download",
                                    label = if (isDownloading) strings.cancelDownload else strings.download,
                                    icon = if (isDownloading) Icons.Outlined.Close else Icons.Filled.Download,
                                    destructive = isDownloading,
                                    onClick = { if (isDownloading) onCancelDownload() else onDownloadClick() }
                                )
                            )
                        }
                    }
                    if (menuItems.isNotEmpty()) {
                        OriginAwareMenuAnchor(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            items = menuItems,
                            menuTestTag = "audio_origin_menu_${fileId.take(8)}"
                        ) {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier
                                    .magneticPull(maxOffset = 4.dp)
                                    .testTag("audio_more_button_${fileId.take(8)}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.MoreVert,
                                    contentDescription = strings.moreOptionsDesc,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. المؤدي (Performer)
            if (!audioPerformer.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = audioPerformer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 26.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

            // 3. شريط الصوت العادي (Standard horizontal audio seek bar + time labels)
            val activeColor = MaterialTheme.colorScheme.primary
            val bufferedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
            val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f)
            val thumbHaloColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            val isDragging = dragFraction != null

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .pointerInput(fileId, readyUrl, durationMs, playbackSpeed) {
                            detectTapGestures { offset ->
                                if (size.width > 0) {
                                    val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    if (!readyUrl.isNullOrBlank() && fileId.isNotEmpty()) {
                                        onPlayTracked()
                                        SharedAudioPlayerEngine.seekToFraction(
                                            context = context,
                                            mediaService = mediaService,
                                            fileId = fileId,
                                            streamUrl = readyUrl,
                                            fraction = fraction,
                                            speed = playbackSpeed,
                                            title = audioTitle,
                                            performer = audioPerformer
                                        )
                                    } else {
                                        pendingPlay = true
                                        onRequestResolve()
                                    }
                                }
                            }
                        }
                        .pointerInput(fileId, readyUrl, durationMs, playbackSpeed) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (size.width > 0 && durationMs > 0L) {
                                        dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                },
                                onDragCancel = { dragFraction = null },
                                onDragEnd = {
                                    val target = dragFraction
                                    dragFraction = null
                                    if (target != null && !readyUrl.isNullOrBlank() && fileId.isNotEmpty()) {
                                        onPlayTracked()
                                        SharedAudioPlayerEngine.seekToFraction(
                                            context = context,
                                            mediaService = mediaService,
                                            fileId = fileId,
                                            streamUrl = readyUrl,
                                            fraction = target,
                                            speed = playbackSpeed,
                                            title = audioTitle,
                                            performer = audioPerformer
                                        )
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    if (size.width > 0 && durationMs > 0L) {
                                        change.consume()
                                        dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                }
                            )
                        }
                ) {
                    val thumbRadius = (if (isDragging) 8.5.dp else 6.5.dp).toPx()
                    val trackHeight = 4.dp.toPx()
                    val trackStartX = thumbRadius
                    val trackEndX = (size.width - thumbRadius).coerceAtLeast(trackStartX)
                    val trackWidth = (trackEndX - trackStartX).coerceAtLeast(0f)
                    val centerY = size.height / 2f
                    val trackTop = centerY - trackHeight / 2f
                    val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                    // Full inactive track
                    drawRoundRect(
                        color = inactiveColor,
                        topLeft = Offset(trackStartX, trackTop),
                        size = Size(trackWidth, trackHeight),
                        cornerRadius = corner
                    )

                    // Preloaded / buffered segment
                    if (bufferedFraction > 0f) {
                        drawRoundRect(
                            color = bufferedColor,
                            topLeft = Offset(trackStartX, trackTop),
                            size = Size(trackWidth * bufferedFraction.coerceIn(0f, 1f), trackHeight),
                            cornerRadius = corner
                        )
                    }

                    // Active played segment
                    val clampedProgress = progress.coerceIn(0f, 1f)
                    if (clampedProgress > 0f) {
                        drawRoundRect(
                            color = activeColor,
                            topLeft = Offset(trackStartX, trackTop),
                            size = Size(trackWidth * clampedProgress, trackHeight),
                            cornerRadius = corner
                        )
                    }

                    // Thumb indicator
                    val thumbX = trackStartX + trackWidth * clampedProgress
                    if (isActive || isDragging) {
                        drawCircle(
                            color = thumbHaloColor,
                            radius = thumbRadius + 4.dp.toPx(),
                            center = Offset(thumbX, centerY)
                        )
                    }
                    drawCircle(
                        color = activeColor,
                        radius = thumbRadius,
                        center = Offset(thumbX, centerY)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatDurationMs(displayPositionMs),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (durationMs > 0L) formatDurationMs(durationMs) else "--:--",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 4. زر التشغيل وزر التحميل (Play button & Download button)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledIconButton(
                        onClick = {
                            userAttemptedPlay = true
                            SharedAudioPlayerEngine.clearError(fileId)
                            if (!readyUrl.isNullOrBlank() && fileId.isNotEmpty()) {
                                if (!isPlaying) onPlayTracked()
                                SharedAudioPlayerEngine.togglePlayPause(
                                    context = context,
                                    mediaService = mediaService,
                                    fileId = fileId,
                                    streamUrl = readyUrl,
                                    speed = playbackSpeed,
                                    title = audioTitle,
                                    performer = audioPerformer
                                )
                            } else {
                                pendingPlay = true
                                if (resolution == null) {
                                    onRequestResolve()
                                } else {
                                    onRetryResolve()
                                }
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .magneticPull(maxOffset = 5.dp)
                            .testTag("audio_play_button_${fileId.take(8)}")
                    ) {
                        if (showPlaySpinner) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) strings.pauseAudio else strings.playAudio
                            )
                        }
                    }

                    if (isActive) {
                        val speedOptions = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                        OriginAwareMenuAnchor(
                            expanded = showSpeedMenu,
                            onDismissRequest = { showSpeedMenu = false },
                            items = speedOptions.map { option ->
                                val label = if (option % 1f == 0f) "${option.toInt()}x" else "${option}x"
                                OriginAwareMenuItem(
                                    id = label,
                                    label = "${strings.playbackSpeedLabel} $label",
                                    icon = Icons.Filled.Speed,
                                    selected = playbackSpeed == option,
                                    onClick = {
                                        playbackSpeed = option
                                        SharedAudioPlayerEngine.setPlaybackSpeed(fileId, option)
                                    }
                                )
                            },
                            menuTestTag = "audio_speed_menu_${fileId.take(8)}"
                        ) {
                            TextButton(
                                onClick = { showSpeedMenu = true },
                                modifier = Modifier
                                    .magneticPull(maxOffset = 3.dp)
                                    .testTag("audio_speed_button_${fileId.take(8)}")
                            ) {
                                val speedLabel = if (playbackSpeed % 1f == 0f) {
                                    "${playbackSpeed.toInt()}x"
                                } else {
                                    "${playbackSpeed}x"
                                }
                                Text(
                                    text = speedLabel,
                                    fontFamily = MonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    resolvedFileSize?.let {
                        Text(
                            text = BotTreeHelper.formatFileSize(it),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (onDeleteClick != null) {
                        HoldToConfirmIconButton(
                            icon = Icons.Outlined.Delete,
                            contentDescription = strings.deleteDownload,
                            onConfirmed = onDeleteClick,
                            onShortTapHint = onDeleteHint,
                            modifier = Modifier.testTag("delete_download_${fileId.take(8)}")
                        )
                    } else {
                        DownloadIconAction(
                            downloadState = downloadState,
                            isSavedInApp = isSavedInApp,
                            strings = strings,
                            onClick = onDownloadClick,
                            onCancelClick = onCancelDownload
                        )
                    }
                }
            }

            DownloadProgressBarSection(
                downloadState = downloadState,
                strings = strings,
                onCancelDownload = onCancelDownload
            )

            val visibleAudioResolutionError = when {
                isSavedInApp -> null
                resolution is MediaResolutionResult.MissingToken -> resolution
                resolution is MediaResolutionResult.FileTooBig -> resolution
                userAttemptedPlay -> resolution
                else -> null
            }

            MediaErrorBannerIfNeeded(
                resolution = visibleAudioResolutionError,
                playerError = playerError,
                strings = strings,
                onRetry = {
                    userAttemptedPlay = true
                    SharedAudioPlayerEngine.clearError(fileId)
                    onRetryResolve()
                }
            )

            if (!post.caption.isNullOrBlank() && (!isVoice || post.caption.trim() != audioTitle)) {
                Spacer(Modifier.height(8.dp))
                MarkdownText(
                    markdown = post.caption,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/**
 * Cloud-streamed Video Player card using Media3 ExoPlayer + PlayerView with HTTP 206 Range seeking,
 * fullscreen playback dialog, and direct download button.
 */
@OptIn(UnstableApi::class)
@Composable
fun CloudVideoPlayerCard(
    post: BotPost,
    resolution: MediaResolutionResult?,
    downloadState: DownloadProgressState?,
    mediaService: TelegramMediaService,
    imageLoader: ImageLoader,
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    onPlayTracked: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier,
    localFileUri: String? = null,
    isSavedInApp: Boolean = !localFileUri.isNullOrBlank(),
    onDeleteClick: (() -> Unit)? = null,
    onCancelDownload: () -> Unit = {},
    onDeleteHint: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var streamStarted by remember(post.fileId) { mutableStateOf(false) }
    var showFullscreen by remember(post.fileId) { mutableStateOf(false) }
    var savedPositionMs by remember(post.fileId) { mutableLongStateOf(0L) }
    var videoPlayerError by remember(post.fileId) { mutableStateOf<String?>(null) }
    var autoRetriedExpired by remember(post.fileId) { mutableStateOf(false) }
    var thumbnailUrl by remember(post.thumbnailFileId) { mutableStateOf<String?>(null) }

    // Resolve lightweight video cover thumbnail (<20 KB) when available
    LaunchedEffect(post.thumbnailFileId) {
        val thumbId = post.thumbnailFileId
        if (!thumbId.isNullOrBlank()) {
            val res = mediaService.resolveStreamUrl(thumbId, verifyWithHead = false)
            if (res is MediaResolutionResult.Ready) {
                thumbnailUrl = res.streamUrl
            }
        }
    }

    val readyUrl = localFileUri?.takeIf { it.isNotBlank() } ?: (resolution as? MediaResolutionResult.Ready)?.streamUrl
    val isKnownTooBig = !isSavedInApp && (
        resolution is MediaResolutionResult.FileTooBig ||
            (post.fileSize ?: 0L) > 20L * 1024L * 1024L
        )
    val effectiveResolution = if (isKnownTooBig && resolution == null) {
        MediaResolutionResult.FileTooBig
    } else if (isSavedInApp) {
        null
    } else {
        resolution
    }
    val hasResolutionError = effectiveResolution != null && effectiveResolution !is MediaResolutionResult.Ready
    val videoTitle = post.appTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: post.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: post.fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
        ?: post.caption?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        ?: strings.videoLabel
    val telegramBotUrl = remember { mediaService.buildEditInBotUrl() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Color(0xFF070B10)),
                contentAlignment = Alignment.Center
            ) {
                if (isKnownTooBig) {
                    if (thumbnailUrl != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(thumbnailUrl).crossfade(true).build(),
                            imageLoader = imageLoader,
                            contentDescription = videoTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.68f))
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VideocamOff,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = post.fileSize?.let {
                                "${BotTreeHelper.formatFileSize(it)} • > 20 MB"
                            } ?: "> 20 MB",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = MonoFontFamily,
                            color = Color.White
                        )
                        if (telegramBotUrl != null) {
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(telegramBotUrl))
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("video_open_telegram_${post.fileId.orEmpty().take(8)}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(text = strings.watchInTelegram)
                            }
                        }
                    }
                } else if (!streamStarted || hasResolutionError || videoPlayerError != null) {
                    if (thumbnailUrl != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(thumbnailUrl).crossfade(true).build(),
                            imageLoader = imageLoader,
                            contentDescription = videoTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.42f))
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                videoPlayerError = null
                                autoRetriedExpired = false
                                streamStarted = true
                                if (hasResolutionError) {
                                    onRetryResolve()
                                } else {
                                    onRequestResolve()
                                }
                            }
                            .testTag("video_stream_trigger_${post.fileId.orEmpty().take(8)}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = strings.videoStream,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = strings.videoStream,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        val subtitleParts = listOfNotNull(
                            post.durationSeconds?.takeIf { it > 0L }?.let { formatDurationMs(it * 1000L) },
                            post.fileSize?.takeIf { it > 0L }?.let { BotTreeHelper.formatFileSize(it) }
                        )
                        if (subtitleParts.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subtitleParts.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = Color.White.copy(alpha = 0.8f)
                            )
                        }
                    }
                } else if (readyUrl == null) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                } else if (!showFullscreen) {
                    val exoPlayer = rememberStreamingExoPlayer(
                        mediaService = mediaService,
                        streamUrl = readyUrl,
                        autoPlay = true,
                        initialPositionMs = savedPositionMs,
                        onPlayStarted = onPlayTracked,
                        onDisposePosition = { pos -> savedPositionMs = pos },
                        onPlayerError = { msg, isExpired ->
                            if (isExpired && !autoRetriedExpired) {
                                autoRetriedExpired = true
                                onRetryResolve()
                            } else {
                                videoPlayerError = msg
                            }
                        }
                    )
                    if (exoPlayer != null) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = true
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { view ->
                                if (view.player != exoPlayer) view.player = exoPlayer
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        IconButton(
                            onClick = {
                                savedPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                showFullscreen = true
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Fullscreen,
                                contentDescription = "Fullscreen",
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = videoTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (onDeleteClick != null) {
                        HoldToConfirmIconButton(
                            icon = Icons.Outlined.Delete,
                            contentDescription = strings.deleteDownload,
                            onConfirmed = onDeleteClick,
                            onShortTapHint = onDeleteHint,
                            modifier = Modifier.testTag("delete_download_${post.fileId.orEmpty().take(8)}")
                        )
                    } else if (!isKnownTooBig) {
                        DownloadIconAction(
                            downloadState = downloadState,
                            isSavedInApp = isSavedInApp,
                            strings = strings,
                            onClick = onDownloadClick,
                            onCancelClick = onCancelDownload
                        )
                    }
                }

                DownloadProgressBarSection(
                    downloadState = downloadState,
                    strings = strings,
                    onCancelDownload = onCancelDownload
                )

                MediaErrorBannerIfNeeded(
                    resolution = if (streamStarted || isKnownTooBig) effectiveResolution else null,
                    playerError = videoPlayerError,
                    strings = strings,
                    onRetry = {
                        videoPlayerError = null
                        autoRetriedExpired = false
                        streamStarted = true
                        onRetryResolve()
                    }
                )

                if (!post.caption.isNullOrBlank() && post.caption.trim() != videoTitle) {
                    Spacer(Modifier.height(6.dp))
                    MarkdownText(
                        markdown = post.caption,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }

    if (showFullscreen && readyUrl != null) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                val fsPlayer = rememberStreamingExoPlayer(
                    mediaService = mediaService,
                    streamUrl = readyUrl,
                    autoPlay = true,
                    initialPositionMs = savedPositionMs,
                    onDisposePosition = { pos -> savedPositionMs = pos }
                )
                if (fsPlayer != null) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = fsPlayer
                                useController = true
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                IconButton(
                    onClick = { showFullscreen = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = strings.close,
                        tint = Color.White
                    )
                }
            }
        }
    }
}

/**
 * Autoplaying, muted, looping Animation (MP4/GIF) card using Media3 ExoPlayer.
 */
@OptIn(UnstableApi::class)
@Composable
fun CloudAnimationCard(
    post: BotPost,
    resolution: MediaResolutionResult?,
    mediaService: TelegramMediaService,
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(post.fileId) {
        onRequestResolve()
    }
    val readyUrl = (resolution as? MediaResolutionResult.Ready)?.streamUrl

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Color(0xFF0A0F16)),
                contentAlignment = Alignment.Center
            ) {
                if (readyUrl != null) {
                    val loopPlayer = rememberStreamingExoPlayer(
                        mediaService = mediaService,
                        streamUrl = readyUrl,
                        autoPlay = true,
                        muted = true,
                        loop = true
                    )
                    if (loopPlayer != null) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = loopPlayer
                                    useController = false
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else if (resolution == null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = strings.animationLabel,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "GIF",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (!post.caption.isNullOrBlank() || resolution !is MediaResolutionResult.Ready) {
                Column(modifier = Modifier.padding(12.dp)) {
                    MediaErrorBannerIfNeeded(
                        resolution = resolution,
                        playerError = null,
                        strings = strings,
                        onRetry = onRetryResolve
                    )
                    if (!post.caption.isNullOrBlank()) {
                        MarkdownText(
                            markdown = post.caption,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadProgressBarSection(
    downloadState: DownloadProgressState?,
    strings: AppStrings,
    modifier: Modifier = Modifier,
    onCancelDownload: (() -> Unit)? = null
) {
    var lastActiveState by remember { mutableStateOf<DownloadProgressState?>(null) }
    if (downloadState?.inProgress == true) {
        lastActiveState = downloadState
    }

    AnimatedVisibility(
        visible = downloadState?.inProgress == true,
        enter = fadeIn(tween(150)) + expandVertically(tween(200)),
        exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
        modifier = modifier
    ) {
        val state = (if (downloadState?.inProgress == true) downloadState else lastActiveState)
            ?: return@AnimatedVisibility
        val hasKnownTotal = state.totalBytes > 0L
        val rawFraction = if (hasKnownTotal && state.bytesRead > 0L) {
            (state.bytesRead.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val animatedFraction by animateFloatAsState(
            targetValue = rawFraction,
            animationSpec = tween(durationMillis = 120),
            label = "download_progress"
        )
        val percent = (rawFraction * 100f).toInt().coerceIn(0, 100)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .testTag("download_progress_bar")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusDetail = when {
                    hasKnownTotal && state.bytesRead > 0L ->
                        "${strings.downloading} (${BotTreeHelper.formatFileSize(state.bytesRead)} / ${BotTreeHelper.formatFileSize(state.totalBytes)})"
                    state.bytesRead > 0L ->
                        "${strings.downloading} (${BotTreeHelper.formatFileSize(state.bytesRead)})"
                    else -> strings.downloading
                }
                Text(
                    text = statusDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hasKnownTotal && state.bytesRead > 0L) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (onCancelDownload != null) {
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.testTag("cancel_download_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = strings.cancelDownload,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = strings.cancelShort,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            if (hasKnownTotal && state.bytesRead > 0L) {
                LinearProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    strokeCap = StrokeCap.Round
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    strokeCap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
fun DownloadIconAction(
    downloadState: DownloadProgressState?,
    strings: AppStrings,
    onClick: () -> Unit,
    isSavedInApp: Boolean = false,
    onCancelClick: (() -> Unit)? = null
) {
    val isDownloading = downloadState?.inProgress == true
    val isCompleted = isSavedInApp || (!isDownloading && !downloadState?.completedName.isNullOrBlank())
    IconButton(
        onClick = {
            if (isDownloading) {
                onCancelClick?.invoke()
            } else {
                onClick()
            }
        },
        enabled = !isDownloading || onCancelClick != null,
        modifier = if (isDownloading) Modifier.testTag("cancel_download_icon") else Modifier
    ) {
        if (isDownloading) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp
                )
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = strings.cancelDownload,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(13.dp)
                )
            }
        } else {
            Icon(
                imageVector = if (isCompleted) Icons.Filled.DownloadDone else Icons.Filled.Download,
                contentDescription = if (isCompleted) strings.savedInAppBadge else strings.download,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
fun MediaErrorBannerIfNeeded(
    resolution: MediaResolutionResult?,
    playerError: String?,
    strings: AppStrings,
    onRetry: () -> Unit
) {
    val message = playerError ?: when (resolution) {
        MediaResolutionResult.MissingToken -> strings.botTokenMissingBanner
        MediaResolutionResult.FileTooBig -> strings.fileTooBig20Mb
        MediaResolutionResult.Gone410 -> strings.mediaGone410
        MediaResolutionResult.RateLimited -> "Rate limit reached (60/min). Please wait."
        is MediaResolutionResult.Error -> resolution.message
        else -> null
    } ?: return

    Spacer(Modifier.height(8.dp))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Outlined.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            if (resolution !is MediaResolutionResult.MissingToken && resolution !is MediaResolutionResult.FileTooBig) {
                IconButton(onClick = onRetry) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = strings.retry,
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format("%d:%02d", mins, secs)
    }
}
