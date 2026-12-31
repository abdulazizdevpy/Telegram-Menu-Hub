package com.example.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class AudioPlaybackSnapshot(
    val activeFileId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val playbackSpeed: Float = 1.0f,
    val errorFileId: String? = null,
    val errorMessage: String? = null,
    val expiredFileId: String? = null
)

data class AudioTrackMetadata(
    val title: String? = null,
    val performer: String? = null
)

/**
 * Single warm Media3 ExoPlayer backed by a 120 MB disk LRU SimpleCache and a bounded background
 * head-preloader (first 256 KB per track). Eliminates multi-player contention in LazyColumn,
 * keeps playback alive across scrolling, and starts preloaded audio almost instantaneously.
 */
@OptIn(UnstableApi::class)
object SharedAudioPlayerEngine {

    private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L // 200 MB persistent LRU disk storage
    private const val PRELOAD_HEAD_BYTES = 256L * 1024L     // Save opening 256 KB per track permanently
    private const val MIN_CACHED_HEAD_BYTES = 32L * 1024L   // Considered cached once >= 32 KB stored

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preloadSemaphore = Semaphore(permits = 3)
    private val activePreloads = ConcurrentHashMap.newKeySet<String>()
    private val probedFileIds = ConcurrentHashMap.newKeySet<String>()
    private val initialized = AtomicBoolean(false)
    private val serviceBindingStarted = AtomicBoolean(false)

    @Volatile
    private var appContextRef: Context? = null
    @Volatile
    private var simpleCache: SimpleCache? = null
    @Volatile
    private var cachedArtworkBytes: ByteArray? = null
    private var cacheDataSourceFactory: CacheDataSource.Factory? = null
    private var exoPlayer: ExoPlayer? = null
    private var tickerJob: Job? = null
    private var persistJob: Job? = null

    private val _playbackState = MutableStateFlow(AudioPlaybackSnapshot())
    val playbackState: StateFlow<AudioPlaybackSnapshot> = _playbackState.asStateFlow()

    private val _preloadedFileIds = MutableStateFlow<Set<String>>(emptySet())
    val preloadedFileIds: StateFlow<Set<String>> = _preloadedFileIds.asStateFlow()

    private val _trackDurations = MutableStateFlow<Map<String, Long>>(emptyMap())
    val trackDurations: StateFlow<Map<String, Long>> = _trackDurations.asStateFlow()

    private val _trackMetadata = MutableStateFlow<Map<String, AudioTrackMetadata>>(emptyMap())
    val trackMetadata: StateFlow<Map<String, AudioTrackMetadata>> = _trackMetadata.asStateFlow()

    private var currentStreamUrl: String? = null
    private val autoRetriedFileIds = mutableSetOf<String>()

    /**
     * Loads persisted startup head status, durations, and ID3 tags from internal storage once
     * so previously cached tracks never repeat startup preloading or probing across app restarts.
     */
    fun initialize(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        if (!initialized.compareAndSet(false, true)) return

        engineScope.launch(Dispatchers.IO) {
            loadPersistedStartupIndex(appContext)
        }
    }

    /**
     * Returns true if this file's opening bytes and metadata were already persisted in app storage,
     * allowing UI cards to avoid repeating Telegram URL resolution and head preloading.
     */
    fun isStartupAlreadySaved(fileId: String, needsMetadata: Boolean): Boolean {
        if (fileId.isBlank()) return false
        if (fileId !in _preloadedFileIds.value) return false
        val hasDuration = (_trackDurations.value[fileId] ?: 0L) > 0L
        val metaSatisfied = !needsMetadata || _trackMetadata.value[fileId] != null || (fileId in probedFileIds)
        return hasDuration && metaSatisfied
    }

    fun getOrCreatePlayerForService(context: Context): ExoPlayer {
        initialize(context)
        return ensurePlayer(context, TelegramMediaService())
    }

    @Synchronized
    private fun ensureCacheFactory(
        context: Context,
        mediaService: TelegramMediaService
    ): CacheDataSource.Factory {
        initialize(context)
        cacheDataSourceFactory?.let { return it }
        val appContext = context.applicationContext
        // Store opening segments in persistent filesDir (not volatile cacheDir) so Android won't wipe them
        val storageDir = File(appContext.filesDir, "audio_head_storage").apply { mkdirs() }
        val cache = simpleCache ?: SimpleCache(
            storageDir,
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            StandaloneDatabaseProvider(appContext)
        ).also { simpleCache = it }

        val upstreamFactory = OkHttpDataSource.Factory(mediaService.streamingOkHttpClient)
            .setDefaultRequestProperties(mapOf("Cache-Control" to "public, max-age=3600"))

        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { cacheDataSourceFactory = it }
    }

    private fun ensurePlayer(
        context: Context,
        mediaService: TelegramMediaService
    ): ExoPlayer {
        exoPlayer?.let { return it }
        val factory = ensureCacheFactory(context, mediaService)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 45_000,
                /* bufferForPlaybackMs = */ 200,
                /* bufferForPlaybackAfterRebufferMs = */ 500
            )
            .setBackBuffer(10_000, true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val player = ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                val fileId = _playbackState.value.activeFileId
                val dur = player.duration.takeIf { it > 0L }
                if (fileId != null && dur != null && _trackDurations.value[fileId] != dur) {
                    _trackDurations.update { it + (fileId to dur) }
                    schedulePersistStartupIndex()
                }
                if (fileId != null && state == Player.STATE_READY) {
                    val cache = simpleCache
                    if (cache != null && cache.getCachedBytes(fileId, 0L, PRELOAD_HEAD_BYTES) >= MIN_CACHED_HEAD_BYTES) {
                        if (fileId !in _preloadedFileIds.value) {
                            _preloadedFileIds.update { it + fileId }
                            schedulePersistStartupIndex()
                        }
                    }
                }
                _playbackState.update { cur ->
                    cur.copy(
                        isBuffering = state == Player.STATE_BUFFERING,
                        durationMs = dur ?: cur.durationMs,
                        errorFileId = if (state == Player.STATE_READY) null else cur.errorFileId,
                        errorMessage = if (state == Player.STATE_READY) null else cur.errorMessage
                    )
                }
                syncTicker(player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playbackState.update { it.copy(isPlaying = isPlaying) }
                syncTicker(player)
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val fileId = _playbackState.value.activeFileId ?: return
                val metaTitle = mediaMetadata.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val metaArtist = (mediaMetadata.artist ?: mediaMetadata.albumArtist)
                    ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (metaTitle != null || metaArtist != null) {
                    _trackMetadata.update { map ->
                        val prev = map[fileId]
                        map + (fileId to AudioTrackMetadata(
                            title = metaTitle ?: prev?.title,
                            performer = metaArtist ?: prev?.performer
                        ))
                    }
                    probedFileIds.add(fileId)
                    schedulePersistStartupIndex()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val fileId = _playbackState.value.activeFileId
                val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (fileId != null && (httpCode == 404 || httpCode == 410) && autoRetriedFileIds.add(fileId)) {
                    _playbackState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = true,
                            expiredFileId = fileId,
                            errorFileId = null,
                            errorMessage = null
                        )
                    }
                } else {
                    _playbackState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            errorFileId = fileId,
                            errorMessage = error.localizedMessage ?: "Streaming error"
                        )
                    }
                }
                syncTicker(player)
            }
        })

        exoPlayer = player
        return player
    }

    /**
     * Preloads the opening 256 KB of an audio file into the shared LRU disk cache in the background
     * without allocating an ExoPlayer. Also resolves duration (for pre-play display) and ID3/tag
     * metadata if not already provided by Firestore.
     */
    fun preloadAudioHead(
        context: Context,
        mediaService: TelegramMediaService,
        fileId: String,
        streamUrl: String,
        extractId3Metadata: Boolean,
        knownDurationMs: Long = 0L,
        knownFileSizeBytes: Long? = null
    ) {
        if (fileId.isBlank() || streamUrl.isBlank()) return
        if (knownDurationMs > 0L && _trackDurations.value[fileId] == null) {
            _trackDurations.update { it + (fileId to knownDurationMs) }
        }

        val factory = ensureCacheFactory(context, mediaService)
        val cache = simpleCache ?: return

        val alreadyCached = cache.getCachedBytes(fileId, 0L, PRELOAD_HEAD_BYTES) >= MIN_CACHED_HEAD_BYTES
        val needsDuration = knownDurationMs <= 0L && (_trackDurations.value[fileId] ?: 0L) <= 0L
        val needsMetadata = extractId3Metadata && _trackMetadata.value[fileId] == null && (fileId !in probedFileIds)

        if (alreadyCached) {
            if (fileId !in _preloadedFileIds.value) {
                _preloadedFileIds.update { it + fileId }
                schedulePersistStartupIndex()
            }
            if (!needsDuration && !needsMetadata) return
        }

        if (!activePreloads.add(fileId)) return

        // Fast path for files saved inside the app (file:// URI): zero network, instant local probe
        if (streamUrl.startsWith("file://", ignoreCase = true)) {
            if (fileId !in _preloadedFileIds.value) {
                _preloadedFileIds.update { it + fileId }
            }
            if (needsDuration || needsMetadata) {
                engineScope.launch(Dispatchers.IO) {
                    try {
                        val localPath = Uri.parse(streamUrl).path
                        if (!localPath.isNullOrBlank()) {
                            probeLocalFileMetadata(localPath)?.let { probed ->
                                if (needsDuration && probed.durationMs > 0L) {
                                    _trackDurations.update { it + (fileId to probed.durationMs) }
                                }
                                if (needsMetadata && (probed.title != null || probed.performer != null)) {
                                    _trackMetadata.update { map ->
                                        val prev = map[fileId]
                                        map + (fileId to AudioTrackMetadata(
                                            title = probed.title ?: prev?.title,
                                            performer = probed.performer ?: prev?.performer
                                        ))
                                    }
                                }
                            }
                        }
                        probedFileIds.add(fileId)
                        schedulePersistStartupIndex()
                    } finally {
                        activePreloads.remove(fileId)
                    }
                }
            } else {
                activePreloads.remove(fileId)
            }
            return
        }

        engineScope.launch(Dispatchers.IO) {
            try {
                preloadSemaphore.withPermit {
                    if (cache.getCachedBytes(fileId, 0L, PRELOAD_HEAD_BYTES) < MIN_CACHED_HEAD_BYTES) {
                        val dataSpec = DataSpec.Builder()
                            .setUri(Uri.parse(streamUrl))
                            .setKey(fileId)
                            .setPosition(0L)
                            .setLength(PRELOAD_HEAD_BYTES)
                            .build()
                        val cacheDataSource = factory.createDataSourceForDownloading()
                        CacheWriter(cacheDataSource, dataSpec, ByteArray(16 * 1024), null).cache()
                    }
                    if (cache.getCachedBytes(fileId, 0L, PRELOAD_HEAD_BYTES) > 0L) {
                        _preloadedFileIds.update { it + fileId }
                    }

                    // 1. Fast zero-network probe from cached opening bytes (ID3v2 + MP3 duration)
                    val cachedBytes = if (needsDuration || needsMetadata) {
                        readCachedHeadBytes(factory, fileId, streamUrl)
                    } else {
                        null
                    }

                    var resolvedDurationMs = _trackDurations.value[fileId] ?: knownDurationMs
                    if (cachedBytes != null) {
                        if (needsMetadata) {
                            parseId3v2(cachedBytes.first, cachedBytes.second)?.let { meta ->
                                if (meta.title != null || meta.performer != null) {
                                    _trackMetadata.update { it + (fileId to meta) }
                                }
                            }
                        }
                        if (resolvedDurationMs <= 0L) {
                            val mp3Dur = parseMp3DurationMs(
                                bytes = cachedBytes.first,
                                length = cachedBytes.second,
                                totalFileBytes = knownFileSizeBytes
                            )
                            if (mp3Dur != null && mp3Dur > 0L) {
                                resolvedDurationMs = mp3Dur
                                _trackDurations.update { it + (fileId to mp3Dur) }
                            }
                        }
                    }

                    // 2. Fallback via MediaMetadataRetriever for OGG/Opus, M4A, WAV, or VBR without Xing
                    val stillNeedsDuration = resolvedDurationMs <= 0L
                    val stillNeedsMeta = extractId3Metadata && _trackMetadata.value[fileId] == null
                    if (stillNeedsDuration || stillNeedsMeta) {
                        probeViaMetadataRetriever(streamUrl)?.let { probed ->
                            if (stillNeedsDuration && probed.durationMs > 0L) {
                                _trackDurations.update { it + (fileId to probed.durationMs) }
                            }
                            if (stillNeedsMeta && (probed.title != null || probed.performer != null)) {
                                _trackMetadata.update { map ->
                                    val prev = map[fileId]
                                    map + (fileId to AudioTrackMetadata(
                                        title = probed.title ?: prev?.title,
                                        performer = probed.performer ?: prev?.performer
                                    ))
                                }
                            }
                        }
                    }

                    probedFileIds.add(fileId)
                    schedulePersistStartupIndex()
                }
            } catch (_: Exception) {
                // Preloading is best-effort; active playback still streams cleanly on demand
            } finally {
                activePreloads.remove(fileId)
            }
        }
    }

    fun pauseIfPlaying() {
        exoPlayer?.let { player ->
            if (player.isPlaying) {
                player.pause()
            }
        }
    }

    fun stopIfActive(fileId: String) {
        if (_playbackState.value.activeFileId == fileId) {
            exoPlayer?.stop()
            currentStreamUrl = null
            _playbackState.value = AudioPlaybackSnapshot()
        }
    }

    /**
     * Ensures the background MediaSessionService is started & connected so audio keeps playing
     * when the app is backgrounded or closed, with a live player notification in the status bar.
     */
    private fun ensurePlaybackServiceConnected(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            appContext.startService(Intent(appContext, AudioPlaybackService::class.java))
        }
        if (serviceBindingStarted.compareAndSet(false, true)) {
            runCatching {
                val token = SessionToken(
                    appContext,
                    ComponentName(appContext, AudioPlaybackService::class.java)
                )
                MediaController.Builder(appContext, token).buildAsync()
            }.onFailure {
                serviceBindingStarted.set(false)
            }
        }
    }

    private fun buildNotificationMetadata(
        context: Context,
        title: String?,
        performer: String?
    ): MediaMetadata {
        val builder = MediaMetadata.Builder()
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "المكتبة الصوتية"
        builder.setTitle(cleanTitle)
        builder.setDisplayTitle(cleanTitle)
        val cleanPerformer = performer?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPerformer != null) {
            builder.setArtist(cleanPerformer)
            builder.setSubtitle(cleanPerformer)
        }
        getOrLoadArtworkBytes(context)?.let { art ->
            builder.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
        return builder.build()
    }

    private fun getOrLoadArtworkBytes(context: Context): ByteArray? {
        cachedArtworkBytes?.let { return it }
        return runCatching {
            val bitmap = BitmapFactory.decodeResource(
                context.applicationContext.resources,
                R.drawable.ic_audio_library_custom
            ) ?: return null
            val scaled = if (bitmap.width > 384 || bitmap.height > 384) {
                Bitmap.createScaledBitmap(bitmap, 384, 384, true).also {
                    if (it !== bitmap) bitmap.recycle()
                }
            } else {
                bitmap
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
            scaled.recycle()
            out.toByteArray().also { cachedArtworkBytes = it }
        }.getOrNull()
    }

    /**
     * Toggles play/pause for [fileId]. Switching tracks reuses the single warm ExoPlayer and
     * immediately reads preloaded bytes from persistent storage (or direct local file for in-app
     * downloads) for near-zero startup latency, while keeping playback alive via AudioPlaybackService.
     */
    fun togglePlayPause(
        context: Context,
        mediaService: TelegramMediaService,
        fileId: String,
        streamUrl: String,
        speed: Float = 1.0f,
        title: String? = null,
        performer: String? = null
    ) {
        val player = ensurePlayer(context, mediaService)
        ensurePlaybackServiceConnected(context)
        val cur = _playbackState.value

        if (cur.activeFileId == fileId && currentStreamUrl == streamUrl && cur.errorFileId != fileId) {
            if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) {
                player.pause()
                _playbackState.update { it.copy(isPlaying = false, isBuffering = false) }
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                }
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                player.setPlaybackSpeed(speed)
                player.play()
                _playbackState.update {
                    it.copy(
                        isBuffering = player.playbackState != Player.STATE_READY,
                        errorFileId = null,
                        errorMessage = null,
                        expiredFileId = null
                    )
                }
                syncTicker(player)
            }
            return
        }

        // Switch immediately to the new track on the single warm ExoPlayer
        currentStreamUrl = streamUrl
        val isLocalFile = streamUrl.startsWith("file://", ignoreCase = true)
        val isPreloaded = isLocalFile || (fileId in _preloadedFileIds.value)
        val knownDuration = _trackDurations.value[fileId] ?: 0L
        val metadata = buildNotificationMetadata(context, title, performer)

        _playbackState.value = AudioPlaybackSnapshot(
            activeFileId = fileId,
            isPlaying = false,
            isBuffering = !isPreloaded,
            positionMs = 0L,
            durationMs = knownDuration,
            bufferedFraction = if (isLocalFile) 1f else if (isPreloaded) 0.15f else 0f,
            playbackSpeed = speed,
            errorFileId = null,
            errorMessage = null,
            expiredFileId = null
        )

        if (isLocalFile) {
            val localFactory = DefaultDataSource.Factory(context.applicationContext)
            val localItem = MediaItem.Builder()
                .setUri(streamUrl)
                .setMediaId(fileId)
                .setMediaMetadata(metadata)
                .build()
            val localSource = ProgressiveMediaSource.Factory(localFactory)
                .createMediaSource(localItem)
            player.setMediaSource(localSource)
        } else {
            val mediaItem = MediaItem.Builder()
                .setUri(streamUrl)
                .setMediaId(fileId)
                .setCustomCacheKey(fileId)
                .setMediaMetadata(metadata)
                .build()
            player.setMediaItem(mediaItem)
        }
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.play()
        syncTicker(player)
    }

    /**
     * Seeks the active track (or starts playing an inactive track at the requested fraction).
     */
    fun seekToFraction(
        context: Context,
        mediaService: TelegramMediaService,
        fileId: String,
        streamUrl: String?,
        fraction: Float,
        speed: Float = 1.0f,
        title: String? = null,
        performer: String? = null
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        val cur = _playbackState.value
        val player = exoPlayer

        if (cur.activeFileId == fileId && player != null) {
            val dur = player.duration.takeIf { it > 0L } ?: cur.durationMs
            if (dur > 0L) {
                val targetMs = (clamped * dur).toLong()
                player.seekTo(targetMs)
                _playbackState.update { it.copy(positionMs = targetMs) }
            }
        } else if (!streamUrl.isNullOrBlank()) {
            togglePlayPause(context, mediaService, fileId, streamUrl, speed, title, performer)
            val dur = _trackDurations.value[fileId] ?: 0L
            if (dur > 0L) {
                val targetMs = (clamped * dur).toLong()
                exoPlayer?.seekTo(targetMs)
                _playbackState.update { it.copy(positionMs = targetMs) }
            }
        }
    }

    private fun getMetadataIndexFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "offline_cache").apply { mkdirs() }
        return File(dir, "audio_head_meta.json")
    }

    private fun loadPersistedStartupIndex(context: Context) {
        runCatching {
            val file = getMetadataIndexFile(context)
            if (!file.exists() || file.length() <= 0L) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val durations = mutableMapOf<String, Long>()
            val metadata = mutableMapOf<String, AudioTrackMetadata>()
            val preloaded = mutableSetOf<String>()

            val keys = root.keys()
            while (keys.hasNext()) {
                val fid = keys.next()
                val obj = root.optJSONObject(fid) ?: continue
                val dur = obj.optLong("duration_ms", 0L)
                if (dur > 0L) durations[fid] = dur
                val t = obj.optString("title", "").takeIf { it.isNotBlank() }
                val p = obj.optString("performer", "").takeIf { it.isNotBlank() }
                if (t != null || p != null) {
                    metadata[fid] = AudioTrackMetadata(title = t, performer = p)
                }
                if (obj.optBoolean("head_cached", false)) {
                    preloaded.add(fid)
                }
                if (obj.optBoolean("probed", false)) {
                    probedFileIds.add(fid)
                }
            }

            if (durations.isNotEmpty()) {
                _trackDurations.update { cur -> durations + cur }
            }
            if (metadata.isNotEmpty()) {
                _trackMetadata.update { cur -> metadata + cur }
            }
            if (preloaded.isNotEmpty()) {
                _preloadedFileIds.update { cur -> cur + preloaded }
            }
        }
    }

    private fun schedulePersistStartupIndex() {
        val appContext = appContextRef ?: return
        persistJob?.cancel()
        persistJob = engineScope.launch(Dispatchers.IO) {
            delay(400L)
            persistStartupIndexNow(appContext)
        }
    }

    @Synchronized
    private fun persistStartupIndexNow(context: Context) {
        runCatching {
            val durations = _trackDurations.value
            val metadata = _trackMetadata.value
            val preloaded = _preloadedFileIds.value
            val allIds = (durations.keys + metadata.keys + preloaded + probedFileIds)
            val root = JSONObject()
            for (fid in allIds) {
                val obj = JSONObject()
                durations[fid]?.takeIf { it > 0L }?.let { obj.put("duration_ms", it) }
                metadata[fid]?.title?.takeIf { it.isNotBlank() }?.let { obj.put("title", it) }
                metadata[fid]?.performer?.takeIf { it.isNotBlank() }?.let { obj.put("performer", it) }
                if (fid in preloaded) obj.put("head_cached", true)
                if (fid in probedFileIds) obj.put("probed", true)
                if (obj.length() > 0) {
                    root.put(fid, obj)
                }
            }
            val target = getMetadataIndexFile(context)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun setPlaybackSpeed(fileId: String, speed: Float) {
        if (_playbackState.value.activeFileId == fileId) {
            exoPlayer?.setPlaybackSpeed(speed)
            _playbackState.update { it.copy(playbackSpeed = speed) }
        }
    }

    fun clearExpiredSignal(fileId: String) {
        if (_playbackState.value.expiredFileId == fileId) {
            _playbackState.update { it.copy(expiredFileId = null) }
        }
    }

    fun clearError(fileId: String) {
        autoRetriedFileIds.remove(fileId)
        if (_playbackState.value.errorFileId == fileId) {
            _playbackState.update { it.copy(errorFileId = null, errorMessage = null) }
        }
    }

    private fun syncTicker(player: ExoPlayer) {
        val shouldTick = player.isPlaying || player.playbackState == Player.STATE_BUFFERING
        if (shouldTick) {
            if (tickerJob?.isActive == true) return
            tickerJob = engineScope.launch {
                while (isActive) {
                    val activeId = _playbackState.value.activeFileId
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it > 0L } ?: _playbackState.value.durationMs
                    val buf = if (dur > 0L) {
                        (player.bufferedPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    } else {
                        (player.bufferedPercentage / 100f).coerceIn(0f, 1f)
                    }
                    if (activeId != null && dur > 0L && _trackDurations.value[activeId] != dur) {
                        _trackDurations.update { it + (activeId to dur) }
                    }
                    _playbackState.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            bufferedFraction = buf
                        )
                    }
                    if (!player.isPlaying && player.playbackState != Player.STATE_BUFFERING) break
                    delay(80L)
                }
            }
        } else {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private data class ProbedAudioInfo(
        val durationMs: Long,
        val title: String?,
        val performer: String?
    )

    private fun probeViaMetadataRetriever(streamUrl: String): ProbedAudioInfo? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(streamUrl, emptyMap())
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf { it.isNotEmpty() }
            val artist = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                ?.trim()?.takeIf { it.isNotEmpty() }
            if (durMs > 0L || title != null || artist != null) {
                ProbedAudioInfo(durMs, title, artist)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * Reads up to 64 KB of already-cached local bytes from SimpleCache without touching the network.
     */
    private fun readCachedHeadBytes(
        factory: CacheDataSource.Factory,
        fileId: String,
        streamUrl: String
    ): Pair<ByteArray, Int>? {
        return try {
            val ds = factory.createDataSource()
            val headerSpec = DataSpec.Builder()
                .setUri(Uri.parse(streamUrl))
                .setKey(fileId)
                .setPosition(0L)
                .setLength(64L * 1024L)
                .build()
            ds.open(headerSpec)
            val buf = ByteArray(64 * 1024)
            var total = 0
            try {
                while (total < buf.size) {
                    val n = ds.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
            } finally {
                ds.close()
            }
            if (total > 0) buf to total else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fast, zero-network MP3 duration parser (supports ID3v2 offset + Xing/Info VBR header or CBR bitrate).
     */
    private fun parseMp3DurationMs(
        bytes: ByteArray,
        length: Int,
        totalFileBytes: Long?
    ): Long? {
        if (length < 16) return null
        var start = 0
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            start = 10 + tagSize
        }
        if (start + 4 >= length) return null

        val bitratesMpeg1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
        val bitratesMpeg2L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
        val sampleRatesMpeg1 = intArrayOf(44100, 48000, 32000, 0)
        val sampleRatesMpeg2 = intArrayOf(22050, 24000, 16000, 0)
        val sampleRatesMpeg25 = intArrayOf(11025, 12000, 8000, 0)

        val scanEnd = (start + 4096).coerceAtMost(length - 4)
        var pos = start
        while (pos < scanEnd) {
            val b0 = bytes[pos].toInt() and 0xFF
            val b1 = bytes[pos + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                val versionBits = (b1 shr 3) and 0x03
                val layerBits = (b1 shr 1) and 0x03
                if (versionBits != 1 && layerBits == 1) { // Layer III (MP3)
                    val b2 = bytes[pos + 2].toInt() and 0xFF
                    val b3 = bytes[pos + 3].toInt() and 0xFF
                    val bitrateIdx = (b2 shr 4) and 0x0F
                    val sampleIdx = (b2 shr 2) and 0x03
                    val channelMode = (b3 shr 6) and 0x03
                    val isMpeg1 = versionBits == 3
                    val bitrateKbps = if (isMpeg1) bitratesMpeg1L3[bitrateIdx] else bitratesMpeg2L3[bitrateIdx]
                    val sampleRate = when (versionBits) {
                        3 -> sampleRatesMpeg1[sampleIdx]
                        2 -> sampleRatesMpeg2[sampleIdx]
                        0 -> sampleRatesMpeg25[sampleIdx]
                        else -> 0
                    }
                    if (bitrateKbps > 0 && sampleRate > 0) {
                        val samplesPerFrame = if (isMpeg1) 1152 else 576
                        // Check Xing / Info VBR frame count header first
                        val sideInfoLen = if (isMpeg1) {
                            if (channelMode == 3) 17 else 32
                        } else {
                            if (channelMode == 3) 9 else 17
                        }
                        val xingPos = pos + 4 + sideInfoLen
                        if (xingPos + 12 <= length) {
                            val tag = String(bytes, xingPos, 4, Charsets.ISO_8859_1)
                            if (tag == "Xing" || tag == "Info") {
                                val flags = ((bytes[xingPos + 4].toInt() and 0xFF) shl 24) or
                                    ((bytes[xingPos + 5].toInt() and 0xFF) shl 16) or
                                    ((bytes[xingPos + 6].toInt() and 0xFF) shl 8) or
                                    (bytes[xingPos + 7].toInt() and 0xFF)
                                if ((flags and 0x01) != 0) {
                                    val frames = ((bytes[xingPos + 8].toInt() and 0xFF).toLong() shl 24) or
                                        ((bytes[xingPos + 9].toInt() and 0xFF).toLong() shl 16) or
                                        ((bytes[xingPos + 10].toInt() and 0xFF).toLong() shl 8) or
                                        (bytes[xingPos + 11].toInt() and 0xFF).toLong()
                                    if (frames > 0L) {
                                        return (frames * samplesPerFrame * 1000L) / sampleRate
                                    }
                                }
                            }
                        }
                        // Fall back to CBR calculation using exact Telegram file_size
                        if (totalFileBytes != null && totalFileBytes > pos) {
                            val audioBytes = totalFileBytes - pos
                            val durationMs = (audioBytes * 8L) / bitrateKbps
                            if (durationMs in 500L..86_400_000L) {
                                return durationMs
                            }
                        }
                    }
                }
            }
            pos++
        }
        return null
    }

    private fun parseId3v2(bytes: ByteArray, length: Int): AudioTrackMetadata? {
        if (length < 10 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
            return null
        }
        val majorVersion = bytes[3].toInt() and 0xFF
        if (majorVersion !in 3..4) return null
        val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
            ((bytes[7].toInt() and 0x7F) shl 14) or
            ((bytes[8].toInt() and 0x7F) shl 7) or
            (bytes[9].toInt() and 0x7F)
        val limit = (10 + tagSize).coerceAtMost(length)
        var offset = 10
        var title: String? = null
        var performer: String? = null

        while (offset + 10 <= limit) {
            if (bytes[offset] == 0.toByte()) break
            val frameId = String(bytes, offset, 4, Charsets.ISO_8859_1)
            val frameSize = if (majorVersion == 4) {
                ((bytes[offset + 4].toInt() and 0x7F) shl 21) or
                    ((bytes[offset + 5].toInt() and 0x7F) shl 14) or
                    ((bytes[offset + 6].toInt() and 0x7F) shl 7) or
                    (bytes[offset + 7].toInt() and 0x7F)
            } else {
                ((bytes[offset + 4].toInt() and 0xFF) shl 24) or
                    ((bytes[offset + 5].toInt() and 0xFF) shl 16) or
                    ((bytes[offset + 6].toInt() and 0xFF) shl 8) or
                    (bytes[offset + 7].toInt() and 0xFF)
            }
            offset += 10
            if (frameSize <= 0 || offset + frameSize > limit) break

            if (frameId == "TIT2" || frameId == "TPE1") {
                val text = decodeId3Text(bytes, offset, frameSize)
                if (!text.isNullOrBlank()) {
                    if (frameId == "TIT2" && title == null) title = text
                    if (frameId == "TPE1" && performer == null) performer = text
                }
            }
            offset += frameSize
            if (title != null && performer != null) break
        }
        return if (title != null || performer != null) AudioTrackMetadata(title, performer) else null
    }

    private fun probeLocalFileMetadata(localPath: String): ProbedAudioInfo? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(localPath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf { it.isNotEmpty() }
            val artist = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                ?.trim()?.takeIf { it.isNotEmpty() }
            if (durMs > 0L || title != null || artist != null) {
                ProbedAudioInfo(durMs, title, artist)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeId3Text(bytes: ByteArray, offset: Int, size: Int): String? {
        if (size <= 1) return null
        val encoding = bytes[offset].toInt() and 0xFF
        val payloadOffset = offset + 1
        val payloadLen = size - 1
        val charset: Charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.UTF_8
        }
        return runCatching {
            String(bytes, payloadOffset, payloadLen, charset)
                .trim { it <= ' ' || it == '\u0000' || it == '\uFEFF' }
                .takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}
