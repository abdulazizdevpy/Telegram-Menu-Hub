package com.example.ui.components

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.data.BotPost
import com.example.data.BotTreeHelper
import com.example.media.MediaResolutionResult
import com.example.media.SharedAudioPlayerEngine
import com.example.media.TelegramMediaService
import com.example.ui.AppStrings
import com.example.ui.DownloadProgressState
import com.example.ui.theme.MonoFontFamily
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
    onPlayStarted: () -> Unit = {}
): ExoPlayer? {
    val context = LocalContext.current
    if (streamUrl.isNullOrBlank()) return null

    val player = remember(streamUrl) {
        val dataSourceFactory = OkHttpDataSource.Factory(mediaService.streamingOkHttpClient)
            .setDefaultRequestProperties(mapOf("Cache-Control" to "public, max-age=3600"))
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(streamUrl))
                volume = if (muted) 0f else 1f
                repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                playWhenReady = autoPlay
                prepare()
            }
    }

    var tracked by remember(streamUrl) { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !tracked) {
                    tracked = true
                    onPlayStarted()
                }
            }
        }
        player.addListener(listener)
        onDispose {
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val fileId = post.fileId.orEmpty()
    val readyResult = resolution as? MediaResolutionResult.Ready
    val readyUrl = readyResult?.streamUrl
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
    val isPreloaded = fileId in preloadedIds

    var pendingPlay by remember(fileId) { mutableStateOf(false) }
    var playbackSpeed by remember(fileId) { mutableFloatStateOf(1.0f) }
    var dragFraction by remember(fileId) { mutableStateOf<Float?>(null) }

    // Step 1: Resolve Telegram CDN URL as soon as card enters viewport
    LaunchedEffect(fileId) {
        if (fileId.isNotEmpty()) {
            onRequestResolve()
        }
    }

    // Step 2: Preload opening 256 KB into shared SimpleCache + resolve duration & tags in advance
    LaunchedEffect(fileId, readyUrl, postDurationMs, resolvedFileSize) {
        if (fileId.isNotEmpty() && !readyUrl.isNullOrBlank()) {
            val needsId3 = !isVoice && (post.title.isNullOrBlank() || post.performer.isNullOrBlank())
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
                speed = playbackSpeed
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

    val cachedMeta = trackMetadata[fileId]
    val audioTitle = if (isVoice) {
        post.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: post.caption?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.voiceMessage
    } else {
        post.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedMeta?.title
            ?: post.fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.audioLabel
    }

    val audioPerformer = if (isVoice) {
        post.performer?.trim()?.takeIf { it.isNotEmpty() }
    } else {
        post.performer?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedMeta?.performer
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

    Surface(
        modifier = modifier.fillMaxWidth(),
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
            // 1. العنوان (Title)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isVoice) Icons.Filled.Mic else Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = audioTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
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
                                        SharedAudioPlayerEngine.seekToFraction(
                                            context = context,
                                            mediaService = mediaService,
                                            fileId = fileId,
                                            streamUrl = readyUrl,
                                            fraction = fraction,
                                            speed = playbackSpeed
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
                                        SharedAudioPlayerEngine.seekToFraction(
                                            context = context,
                                            mediaService = mediaService,
                                            fileId = fileId,
                                            streamUrl = readyUrl,
                                            fraction = target,
                                            speed = playbackSpeed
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
                            SharedAudioPlayerEngine.clearError(fileId)
                            if (!readyUrl.isNullOrBlank() && fileId.isNotEmpty()) {
                                if (!isPlaying) onPlayTracked()
                                SharedAudioPlayerEngine.togglePlayPause(
                                    context = context,
                                    mediaService = mediaService,
                                    fileId = fileId,
                                    streamUrl = readyUrl,
                                    speed = playbackSpeed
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
                        modifier = Modifier.testTag("audio_play_button_${fileId.take(8)}")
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
                        TextButton(
                            onClick = {
                                val next = when (playbackSpeed) {
                                    1.0f -> 1.25f
                                    1.25f -> 1.5f
                                    1.5f -> 2.0f
                                    else -> 1.0f
                                }
                                playbackSpeed = next
                                SharedAudioPlayerEngine.setPlaybackSpeed(fileId, next)
                            }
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
                    DownloadIconAction(
                        downloadState = downloadState,
                        strings = strings,
                        onClick = onDownloadClick
                    )
                }
            }

            MediaErrorBannerIfNeeded(
                resolution = resolution,
                playerError = playerError,
                strings = strings,
                onRetry = {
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
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    onPlayTracked: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var streamStarted by remember(post.fileId) { mutableStateOf(false) }
    var showFullscreen by remember(post.fileId) { mutableStateOf(false) }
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
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Color(0xFF070B10)),
                contentAlignment = Alignment.Center
            ) {
                if (!streamStarted) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                streamStarted = true
                                onRequestResolve()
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
                            color = Color.White
                        )
                        post.fileSize?.let {
                            Text(
                                text = BotTreeHelper.formatFileSize(it),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.7f)
                            )
                        }
                    }
                } else if (readyUrl == null && resolution == null) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                } else if (readyUrl != null && !showFullscreen) {
                    val exoPlayer = rememberStreamingExoPlayer(
                        mediaService = mediaService,
                        streamUrl = readyUrl,
                        autoPlay = true,
                        onPlayStarted = onPlayTracked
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
                            onClick = { showFullscreen = true },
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
                        text = post.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    DownloadIconAction(
                        downloadState = downloadState,
                        strings = strings,
                        onClick = onDownloadClick
                    )
                }

                MediaErrorBannerIfNeeded(
                    resolution = if (streamStarted) resolution else null,
                    playerError = null,
                    strings = strings,
                    onRetry = onRetryResolve
                )

                if (!post.caption.isNullOrBlank()) {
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
                    autoPlay = true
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
fun DownloadIconAction(
    downloadState: DownloadProgressState?,
    strings: AppStrings,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = downloadState?.inProgress != true
    ) {
        if (downloadState?.inProgress == true) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Download,
                contentDescription = strings.download,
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
            if (resolution !is MediaResolutionResult.MissingToken) {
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
