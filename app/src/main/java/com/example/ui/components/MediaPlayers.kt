package com.example.ui.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.data.BotPost
import com.example.data.BotTreeHelper
import com.example.media.MediaResolutionResult
import com.example.media.TelegramMediaService
import com.example.ui.AppStrings
import com.example.ui.DownloadProgressState
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Ensures only one cloud audio/voice player plays at a time.
 */
private object ActiveAudioCoordinator {
    private var activePlayer: ExoPlayer? = null

    fun onPlayerStarting(player: ExoPlayer) {
        val previous = activePlayer
        if (previous != null && previous !== player) {
            runCatching {
                if (previous.isPlaying || previous.playWhenReady) {
                    previous.pause()
                }
            }
        }
        activePlayer = player
    }

    fun onPlayerReleased(player: ExoPlayer) {
        if (activePlayer === player) {
            activePlayer = null
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun rememberStreamingExoPlayer(
    mediaService: TelegramMediaService,
    streamUrl: String?,
    autoPlay: Boolean = false,
    muted: Boolean = false,
    loop: Boolean = false,
    fastStartBuffer: Boolean = false,
    onPlayStarted: () -> Unit = {}
): ExoPlayer? {
    val context = LocalContext.current
    if (streamUrl.isNullOrBlank()) return null

    val player = remember(streamUrl) {
        val dataSourceFactory = OkHttpDataSource.Factory(mediaService.streamingOkHttpClient)
            .setDefaultRequestProperties(mapOf("Cache-Control" to "public, max-age=3600"))
        val builder = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        if (fastStartBuffer) {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 15_000,
                    /* maxBufferMs = */ 30_000,
                    /* bufferForPlaybackMs = */ 400,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_000
                )
                .setBackBuffer(5_000, true)
                .build()
            builder.setLoadControl(loadControl)
        }
        builder.build().apply {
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
            ActiveAudioCoordinator.onPlayerReleased(player)
            player.removeListener(listener)
            player.release()
        }
    }
    return player
}

/**
 * Cloud-streamed Audio / Voice player that automatically resolves and pre-buffers the beginning
 * of the audio file so playback starts immediately on tap, displays exact file title & performer
 * (from Telegram metadata or embedded ID3 tags), supports waveform Range seeking and download.
 */
@OptIn(UnstableApi::class)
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
    // Automatically resolve and prepare audio as soon as the card enters the viewport
    LaunchedEffect(post.fileId) {
        onRequestResolve()
    }

    val readyUrl = (resolution as? MediaResolutionResult.Ready)?.streamUrl

    val exoPlayer = rememberStreamingExoPlayer(
        mediaService = mediaService,
        streamUrl = readyUrl,
        autoPlay = false,
        fastStartBuffer = true,
        onPlayStarted = onPlayTracked
    )

    var pendingPlay by remember(post.fileId) { mutableStateOf(false) }
    var playRequested by remember(post.fileId) { mutableStateOf(false) }
    var isPlaying by remember(post.fileId) { mutableStateOf(false) }
    var isBuffering by remember(post.fileId) { mutableStateOf(false) }
    var positionMs by remember(post.fileId) { mutableLongStateOf(0L) }
    var durationMs by remember(post.fileId) { mutableLongStateOf(0L) }
    var bufferedFraction by remember(post.fileId) { mutableFloatStateOf(0f) }
    var playbackSpeed by remember(post.fileId) { mutableFloatStateOf(1.0f) }
    var playerError by remember(post.fileId) { mutableStateOf<String?>(null) }
    var hasAutoRetried by remember(post.fileId) { mutableStateOf(false) }
    var embeddedTitle by remember(post.fileId) { mutableStateOf<String?>(null) }
    var embeddedPerformer by remember(post.fileId) { mutableStateOf<String?>(null) }

    // If the user tapped Play while the URL was still resolving, begin immediately once ready
    LaunchedEffect(exoPlayer, pendingPlay) {
        if (exoPlayer != null && pendingPlay) {
            pendingPlay = false
            playRequested = true
            ActiveAudioCoordinator.onPlayerStarting(exoPlayer)
            exoPlayer.play()
        }
    }

    // Cancel pending play if resolution failed so the button stops spinning
    LaunchedEffect(resolution) {
        if (resolution != null && resolution !is MediaResolutionResult.Ready) {
            pendingPlay = false
            playRequested = false
        }
    }

    LaunchedEffect(exoPlayer) {
        if (exoPlayer == null) return@LaunchedEffect

        fun updateFromMetadata(metadata: MediaMetadata) {
            val metaTitle = metadata.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val metaArtist = (metadata.artist ?: metadata.albumArtist)
                ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (metaTitle != null) embeddedTitle = metaTitle
            if (metaArtist != null) embeddedPerformer = metaArtist
        }

        updateFromMetadata(exoPlayer.mediaMetadata)

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                    playerError = null
                } else if (state == Player.STATE_ENDED) {
                    playRequested = false
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && !exoPlayer.playWhenReady) {
                    playRequested = false
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updateFromMetadata(mediaMetadata)
            }

            override fun onPlayerError(error: PlaybackException) {
                val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if ((httpCode == 404 || httpCode == 410) && !hasAutoRetried) {
                    hasAutoRetried = true
                    onRetryResolve()
                } else {
                    playRequested = false
                    playerError = error.localizedMessage ?: "Streaming error"
                }
            }
        }
        exoPlayer.addListener(listener)
        try {
            while (true) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                    bufferedFraction = (exoPlayer.bufferedPosition.toFloat() / durationMs.toFloat())
                        .coerceIn(0f, 1f)
                } else {
                    bufferedFraction = (exoPlayer.bufferedPercentage / 100f).coerceIn(0f, 1f)
                }
                delay(200L)
            }
        } finally {
            exoPlayer.removeListener(listener)
        }
    }

    // Audio title & performer as present in the audio file (Telegram metadata or embedded ID3 tags)
    val audioTitle = if (isVoice) {
        post.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: post.caption?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.voiceMessage
    } else {
        post.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: embeddedTitle
            ?: post.fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.audioLabel
    }

    val audioPerformer = if (isVoice) {
        post.performer?.trim()?.takeIf { it.isNotEmpty() }
    } else {
        post.performer?.trim()?.takeIf { it.isNotEmpty() }
            ?: embeddedPerformer
    }

    // Deterministic decorative waveform heights seeded by file_id
    val waveformBars = remember(post.fileId) {
        val seed = (post.fileId ?: post.displayTitle).hashCode()
        List(32) { i ->
            val h = abs(((seed * 31 + i * 17) xor (i * 13)) % 100)
            0.22f + (h / 100f) * 0.78f
        }
    }

    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val showPlaySpinner = pendingPlay || (playRequested && isBuffering)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (isVoice) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledIconButton(
                    onClick = {
                        playerError = null
                        if (exoPlayer != null) {
                            if (exoPlayer.isPlaying) {
                                playRequested = false
                                exoPlayer.pause()
                            } else {
                                if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                    exoPlayer.seekTo(0L)
                                }
                                if (exoPlayer.playbackState == Player.STATE_IDLE) {
                                    exoPlayer.prepare()
                                }
                                playRequested = true
                                ActiveAudioCoordinator.onPlayerStarting(exoPlayer)
                                exoPlayer.play()
                            }
                        } else {
                            pendingPlay = true
                            playRequested = true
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
                    modifier = Modifier.testTag("audio_play_button_${post.fileId.orEmpty().take(8)}")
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

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isVoice) Icons.Filled.Mic else Icons.Filled.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = audioTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!audioPerformer.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = audioPerformer,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isVoice && exoPlayer != null) {
                    TextButton(
                        onClick = {
                            val next = when (playbackSpeed) {
                                1.0f -> 1.5f
                                1.5f -> 2.0f
                                else -> 1.0f
                            }
                            playbackSpeed = next
                            exoPlayer.setPlaybackSpeed(next)
                        }
                    ) {
                        Text(
                            text = "${playbackSpeed}x",
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                DownloadIconAction(
                    downloadState = downloadState,
                    strings = strings,
                    onClick = onDownloadClick
                )
            }

            Spacer(Modifier.height(12.dp))

            // Interactive Waveform Scrubber (shows pre-buffered segment + playback progress)
            val activeColor = MaterialTheme.colorScheme.primary
            val bufferedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
            val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .pointerInput(exoPlayer, durationMs) {
                        detectTapGestures { offset ->
                            if (exoPlayer != null && durationMs > 0L && size.width > 0) {
                                val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                exoPlayer.seekTo((fraction * durationMs).toLong())
                            } else {
                                pendingPlay = true
                                playRequested = true
                                onRequestResolve()
                            }
                        }
                    }
            ) {
                val barCount = waveformBars.size
                val gap = 4.dp.toPx()
                val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2.dp.toPx())
                waveformBars.forEachIndexed { idx, amp ->
                    val barHeight = (size.height * amp).coerceAtLeast(4.dp.toPx())
                    val left = idx * (barWidth + gap)
                    val top = (size.height - barHeight) / 2f
                    val barFraction = idx.toFloat() / barCount.toFloat()
                    val barColor = when {
                        barFraction <= progress && progress > 0f -> activeColor
                        barFraction <= bufferedFraction && bufferedFraction > 0f -> bufferedColor
                        else -> inactiveColor
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(left, top),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatDurationMs(positionMs)} / ${if (durationMs > 0L) formatDurationMs(durationMs) else "--:--"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                post.fileSize?.let {
                    Text(
                        text = BotTreeHelper.formatFileSize(it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            MediaErrorBannerIfNeeded(
                resolution = resolution,
                playerError = playerError,
                strings = strings,
                onRetry = {
                    playerError = null
                    hasAutoRetried = false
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
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format("%d:%02d", mins, secs)
}
