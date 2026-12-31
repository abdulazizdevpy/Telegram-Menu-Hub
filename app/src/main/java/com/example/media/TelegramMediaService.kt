package com.example.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed class MediaResolutionResult {
    data class Ready(
        val streamUrl: String,
        val filePath: String,
        val contentLength: Long?,
        val supportsRange: Boolean
    ) : MediaResolutionResult()

    data object MissingToken : MediaResolutionResult()
    data object RateLimited : MediaResolutionResult()
    data object FileTooBig : MediaResolutionResult()
    data object Gone410 : MediaResolutionResult()
    data class Error(val message: String) : MediaResolutionResult()
}

sealed class DownloadResult {
    data class Success(
        val displayName: String,
        val savedUri: Uri?,
        val savedFile: File? = null,
        val bytesWritten: Long = 0L,
        val resolvedMimeType: String? = null
    ) : DownloadResult()
    data object MissingToken : DownloadResult()
    data object FileTooBig : DownloadResult()
    data object Gone410 : DownloadResult()
    data class Error(val message: String) : DownloadResult()
}

/**
 * Cloud media resolution, Range-streaming client, and direct streaming downloader for Telegram CDN.
 *
 * How Telegram cloud streaming works without downloading full files up front:
 * 1. Calls Telegram Bot API `getFile(file_id)` to retrieve the temporary `file_path`.
 * 2. Caches `file_id -> file_path` in memory for 50 minutes (Telegram expires `file_path` after 60 min).
 * 3. Validates availability with a lightweight HTTP HEAD request when requested. If Telegram responds 404,
 *    the cache entry is invalidated and `getFile` is retried once; a second 404 surfaces HTTP 410 Gone.
 * 4. Passes the direct CDN URL (`https://api.telegram.org/file/bot<BOT_TOKEN>/<file_path>`)
 *    into Media3 ExoPlayer's cached `OkHttpDataSource`, which issues HTTP `Range: bytes=...` requests
 *    (HTTP 206 Partial Content) so audio/video playback starts immediately and seeking jumps cleanly.
 * 5. Never logs `BOT_TOKEN` or token-bearing URLs.
 */
class TelegramMediaService(
    private val botTokenProvider: () -> String = { BuildConfig.BOT_TOKEN },
    private val botUsernameProvider: () -> String = { BuildConfig.TELEGRAM_BOT_USERNAME },
    private val primaryAdminProvider: () -> String = { BuildConfig.PRIMARY_ADMIN }
) {
    private data class CachedFilePath(
        val filePath: String,
        val fileSize: Long?,
        val expiresAtMillis: Long
    )

    // Dedicated OkHttpClient with persistent HTTP/2 connection pooling, raised per-host concurrency,
    // and zero URL/header logging so BOT_TOKEN is never printed to logcat.
    val streamingOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 12
            }
        )
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    // 50-minute TTL cache (Telegram CDN file_path expires after 60 minutes)
    private val filePathCache = ConcurrentHashMap<String, CachedFilePath>()

    // 60 requests / minute sliding window rate limiter for Telegram API resolution
    private val requestTimestamps = ConcurrentLinkedDeque<Long>()

    fun hasValidBotToken(): Boolean {
        val token = botTokenProvider().trim()
        return token.isNotEmpty() && token != PLACEHOLDER_TOKEN && token.contains(":")
    }

    fun getConfiguredBotUsername(): String {
        val raw = botUsernameProvider().trim().removePrefix("@")
        return if (raw.isBlank() || raw == PLACEHOLDER_USERNAME) "" else raw
    }

    fun getPrimaryAdminTelegramId(): String {
        val raw = primaryAdminProvider().trim()
        return if (raw.isBlank() || raw == "0") "" else raw
    }

    fun buildEditInBotUrl(): String? {
        val username = getConfiguredBotUsername()
        if (username.isBlank()) return null
        val sanitized = username.filter { it.isLetterOrDigit() || it == '_' }
        if (sanitized.isBlank()) return null
        return "https://t.me/$sanitized"
    }

    /**
     * Resolves a Telegram `file_id` into a Range-capable streaming URL.
     * Returns immediately from the 50-minute memory cache without burning rate limit quota.
     */
    suspend fun resolveStreamUrl(
        fileId: String,
        verifyWithHead: Boolean = false
    ): MediaResolutionResult = withContext(Dispatchers.IO) {
        if (!hasValidBotToken()) {
            return@withContext MediaResolutionResult.MissingToken
        }
        if (fileId.isBlank()) {
            return@withContext MediaResolutionResult.Error("Missing Telegram file_id")
        }

        val token = botTokenProvider().trim()
        val now = System.currentTimeMillis()
        val cached = filePathCache[fileId]?.takeIf { it.expiresAtMillis > now }
        if (cached != null && !verifyWithHead) {
            return@withContext MediaResolutionResult.Ready(
                streamUrl = buildCdnUrl(token, cached.filePath),
                filePath = cached.filePath,
                contentLength = cached.fileSize,
                supportsRange = true
            )
        }

        if (cached == null && !checkAndRecordRateLimit()) {
            return@withContext MediaResolutionResult.RateLimited
        }

        // Attempt 1: Use valid 50-min cached file_path or fetch fresh via getFile
        val firstPath = cached ?: when (val fetched = getOrFetchFilePath(token, fileId, forceRefresh = false)) {
            is GetFileResult.Found -> fetched.entry
            GetFileResult.FileTooBig -> return@withContext MediaResolutionResult.FileTooBig
            GetFileResult.NotFound -> return@withContext MediaResolutionResult.Gone410
            is GetFileResult.ApiError -> return@withContext MediaResolutionResult.Error(fetched.message)
        }

        val firstUrl = buildCdnUrl(token, firstPath.filePath)
        if (!verifyWithHead) {
            return@withContext MediaResolutionResult.Ready(
                streamUrl = firstUrl,
                filePath = firstPath.filePath,
                contentLength = firstPath.fileSize,
                supportsRange = true
            )
        }

        when (val head = probeHead(firstUrl)) {
            is HeadProbe.Available -> MediaResolutionResult.Ready(
                streamUrl = firstUrl,
                filePath = firstPath.filePath,
                contentLength = head.contentLength ?: firstPath.fileSize,
                supportsRange = head.supportsRange
            )
            HeadProbe.NotFound404 -> {
                // Invalidate expired path and re-fetch once; if still missing -> 410 Gone
                filePathCache.remove(fileId)
                val retryPath = when (val refetched = getOrFetchFilePath(token, fileId, forceRefresh = true)) {
                    is GetFileResult.Found -> refetched.entry
                    GetFileResult.FileTooBig -> return@withContext MediaResolutionResult.FileTooBig
                    GetFileResult.NotFound -> return@withContext MediaResolutionResult.Gone410
                    is GetFileResult.ApiError -> return@withContext MediaResolutionResult.Error(refetched.message)
                }
                val retryUrl = buildCdnUrl(token, retryPath.filePath)
                when (val retryHead = probeHead(retryUrl)) {
                    is HeadProbe.Available -> MediaResolutionResult.Ready(
                        streamUrl = retryUrl,
                        filePath = retryPath.filePath,
                        contentLength = retryHead.contentLength ?: retryPath.fileSize,
                        supportsRange = retryHead.supportsRange
                    )
                    HeadProbe.NotFound404 -> MediaResolutionResult.Gone410
                    is HeadProbe.Failed -> MediaResolutionResult.Error(retryHead.reason)
                }
            }
            is HeadProbe.Failed -> MediaResolutionResult.Error(head.reason)
        }
    }

    /**
     * Streams a Telegram media file directly to the device Downloads collection using
     * zero-permission scoped storage (MediaStore on API 29+, app Downloads dir on API 24-28).
     */
    suspend fun downloadMediaToDevice(
        context: Context,
        fileId: String,
        preferredFileName: String?,
        mimeType: String?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): DownloadResult = withContext(Dispatchers.IO) {
        if (!hasValidBotToken()) return@withContext DownloadResult.MissingToken

        var resolved = resolveStreamUrl(fileId = fileId, verifyWithHead = false)
        var ready = when (resolved) {
            is MediaResolutionResult.Ready -> resolved
            MediaResolutionResult.MissingToken -> return@withContext DownloadResult.MissingToken
            MediaResolutionResult.FileTooBig -> return@withContext DownloadResult.FileTooBig
            MediaResolutionResult.Gone410 -> return@withContext DownloadResult.Gone410
            MediaResolutionResult.RateLimited -> return@withContext DownloadResult.Error("Rate limit exceeded (60 req/min)")
            is MediaResolutionResult.Error -> return@withContext DownloadResult.Error(resolved.message)
        }

        val fallbackName = ready.filePath.substringAfterLast('/').ifBlank { "telegram_media" }
        val safeFileName = sanitizeFileName(preferredFileName?.takeIf { it.isNotBlank() } ?: fallbackName)
        val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(safeFileName)

        try {
            fun openDownloadCall(url: String) = streamingOkHttpClient.newCall(
                Request.Builder()
                    .url(url)
                    .header("Cache-Control", "public, max-age=3600")
                    .get()
                    .build()
            ).execute()

            var response = openDownloadCall(ready.streamUrl)
            if (response.code == 404) {
                response.close()
                filePathCache.remove(fileId)
                resolved = resolveStreamUrl(fileId = fileId, verifyWithHead = false)
                ready = when (resolved) {
                    is MediaResolutionResult.Ready -> resolved
                    MediaResolutionResult.MissingToken -> return@withContext DownloadResult.MissingToken
                    MediaResolutionResult.FileTooBig -> return@withContext DownloadResult.FileTooBig
                    MediaResolutionResult.Gone410 -> return@withContext DownloadResult.Gone410
                    MediaResolutionResult.RateLimited -> return@withContext DownloadResult.Error("Rate limit exceeded (60 req/min)")
                    is MediaResolutionResult.Error -> return@withContext DownloadResult.Error(resolved.message)
                }
                response = openDownloadCall(ready.streamUrl)
            }

            response.use { activeResponse ->
                if (activeResponse.code == 404) {
                    filePathCache.remove(fileId)
                    return@withContext DownloadResult.Gone410
                }
                if (!activeResponse.isSuccessful) {
                    return@withContext DownloadResult.Error("Download failed (HTTP ${activeResponse.code})")
                }
                val body = activeResponse.body ?: return@withContext DownloadResult.Error("Empty media response")
                val totalBytes = body.contentLength().takeIf { it > 0 } ?: (ready.contentLength ?: -1L)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeFileName)
                        put(MediaStore.Downloads.MIME_TYPE, safeMime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TelegramMenuHub")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext DownloadResult.Error("Could not create download entry")

                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(16 * 1024)
                                var readTotal = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count == -1) break
                                    out.write(buffer, 0, count)
                                    readTotal += count
                                    onProgress(readTotal, totalBytes)
                                }
                                out.flush()
                            }
                        } ?: throw IOException("Unable to open output stream")

                        val doneValues = ContentValues().apply {
                            put(MediaStore.Downloads.IS_PENDING, 0)
                        }
                        resolver.update(uri, doneValues, null, null)
                        DownloadResult.Success(displayName = safeFileName, savedUri = uri)
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                } else {
                    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                    if (!dir.exists()) dir.mkdirs()
                    val destFile = File(dir, safeFileName)
                    FileOutputStream(destFile).use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(16 * 1024)
                            var readTotal = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break
                                out.write(buffer, 0, count)
                                readTotal += count
                                onProgress(readTotal, totalBytes)
                            }
                            out.flush()
                        }
                    }
                    DownloadResult.Success(displayName = safeFileName, savedUri = Uri.fromFile(destFile), savedFile = destFile)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DownloadResult.Error(e.localizedMessage ?: "Download failed")
        }
    }

    /**
     * Streams a Telegram media file directly into the app's private internal storage [targetFile]
     * using an atomic `.tmp` swap so downloaded audio, videos, and documents stay inside the app
     * and remain playable completely offline.
     */
    suspend fun downloadMediaToAppFile(
        fileId: String,
        targetFile: File,
        preferredFileName: String?,
        mimeType: String?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): DownloadResult = withContext(Dispatchers.IO) {
        if (!hasValidBotToken()) return@withContext DownloadResult.MissingToken

        var resolved = resolveStreamUrl(fileId = fileId, verifyWithHead = false)
        var ready = when (resolved) {
            is MediaResolutionResult.Ready -> resolved
            MediaResolutionResult.MissingToken -> return@withContext DownloadResult.MissingToken
            MediaResolutionResult.FileTooBig -> return@withContext DownloadResult.FileTooBig
            MediaResolutionResult.Gone410 -> return@withContext DownloadResult.Gone410
            MediaResolutionResult.RateLimited -> return@withContext DownloadResult.Error("Rate limit exceeded (60 req/min)")
            is MediaResolutionResult.Error -> return@withContext DownloadResult.Error(resolved.message)
        }

        val fallbackName = ready.filePath.substringAfterLast('/').ifBlank { "telegram_media" }
        val safeFileName = sanitizeFileName(preferredFileName?.takeIf { it.isNotBlank() } ?: fallbackName)
        val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(safeFileName)
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")

        var activeCall: Call? = null
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { activeCall?.cancel() }
            }
        }

        try {
            currentCoroutineContext().ensureActive()
            targetFile.parentFile?.mkdirs()

            fun openDownloadCall(url: String) = streamingOkHttpClient.newCall(
                Request.Builder()
                    .url(url)
                    .header("Cache-Control", "public, max-age=3600")
                    .get()
                    .build()
            ).also { activeCall = it }.execute()

            var response = openDownloadCall(ready.streamUrl)
            if (response.code == 404) {
                response.close()
                currentCoroutineContext().ensureActive()
                filePathCache.remove(fileId)
                resolved = resolveStreamUrl(fileId = fileId, verifyWithHead = false)
                ready = when (resolved) {
                    is MediaResolutionResult.Ready -> resolved
                    MediaResolutionResult.MissingToken -> return@withContext DownloadResult.MissingToken
                    MediaResolutionResult.FileTooBig -> return@withContext DownloadResult.FileTooBig
                    MediaResolutionResult.Gone410 -> return@withContext DownloadResult.Gone410
                    MediaResolutionResult.RateLimited -> return@withContext DownloadResult.Error("Rate limit exceeded (60 req/min)")
                    is MediaResolutionResult.Error -> return@withContext DownloadResult.Error(resolved.message)
                }
                response = openDownloadCall(ready.streamUrl)
            }

            response.use { activeResponse ->
                if (activeResponse.code == 404) {
                    filePathCache.remove(fileId)
                    return@withContext DownloadResult.Gone410
                }
                if (!activeResponse.isSuccessful) {
                    return@withContext DownloadResult.Error("Download failed (HTTP ${activeResponse.code})")
                }
                val body = activeResponse.body ?: return@withContext DownloadResult.Error("Empty media response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: (ready.contentLength ?: -1L)

                var readTotal = 0L
                FileOutputStream(tempFile).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            out.write(buffer, 0, count)
                            readTotal += count
                            onProgress(readTotal, totalBytes)
                        }
                        out.flush()
                    }
                }

                currentCoroutineContext().ensureActive()
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                DownloadResult.Success(
                    displayName = safeFileName,
                    savedUri = Uri.fromFile(targetFile),
                    savedFile = targetFile,
                    bytesWritten = readTotal,
                    resolvedMimeType = safeMime
                )
            }
        } catch (e: CancellationException) {
            runCatching { activeCall?.cancel() }
            runCatching { if (tempFile.exists()) tempFile.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { if (tempFile.exists()) tempFile.delete() }
            // If the coroutine was cancelled while OkHttp was reading, surface CancellationException cleanly
            currentCoroutineContext().ensureActive()
            DownloadResult.Error(e.localizedMessage ?: "Download failed")
        } finally {
            completionHandle?.dispose()
        }
    }

    /**
     * Verifies a Telegram Login Widget payload using Telegram's official HMAC-SHA256 algorithm:
     * secret_key = SHA256(BOT_TOKEN)
     * data_check_string = sorted "key=value" lines excluding "hash"
     * valid iff hex(HMAC_SHA256(data_check_string, secret_key)) == hash
     */
    fun verifyTelegramAuthPayload(fields: Map<String, String>): Boolean {
        if (!hasValidBotToken()) return false
        val providedHash = fields["hash"]?.lowercase()?.trim() ?: return false
        if (providedHash.length != 64) return false

        val checkString = fields
            .filterKeys { it != "hash" }
            .filterValues { it.isNotBlank() }
            .toSortedMap()
            .entries
            .joinToString("\n") { (k, v) -> "$k=$v" }

        if (checkString.isBlank()) return false

        return try {
            val token = botTokenProvider().trim()
            val secretKeyBytes = MessageDigest.getInstance("SHA-256")
                .digest(token.toByteArray(Charsets.UTF_8))
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secretKeyBytes, "HmacSHA256"))
            val expectedHash = mac.doFinal(checkString.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            MessageDigest.isEqual(
                expectedHash.toByteArray(Charsets.UTF_8),
                providedHash.toByteArray(Charsets.UTF_8)
            )
        } catch (_: Exception) {
            false
        }
    }

    private sealed class GetFileResult {
        data class Found(val entry: CachedFilePath) : GetFileResult()
        data object FileTooBig : GetFileResult()
        data object NotFound : GetFileResult()
        data class ApiError(val message: String) : GetFileResult()
    }

    private fun getOrFetchFilePath(
        token: String,
        fileId: String,
        forceRefresh: Boolean
    ): GetFileResult {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = filePathCache[fileId]
            if (cached != null && cached.expiresAtMillis > now) {
                return GetFileResult.Found(cached)
            }
        }

        val encodedId = URLEncoder.encode(fileId, "UTF-8")
        val url = "https://api.telegram.org/bot$token/getFile?file_id=$encodedId"
        val request = Request.Builder().url(url).get().build()

        return try {
            streamingOkHttpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                val json = try {
                    if (bodyStr.isNotBlank()) JSONObject(bodyStr) else null
                } catch (_: Exception) {
                    null
                }
                val description = json?.optString("description", "")?.trim().orEmpty()

                if (description.contains("file is too big", ignoreCase = true)) {
                    return GetFileResult.FileTooBig
                }

                if (!response.isSuccessful || json == null || !json.optBoolean("ok", false)) {
                    return when {
                        response.code == 404 ||
                            description.contains("wrong file_id", ignoreCase = true) ||
                            description.contains("temporarily unavailable", ignoreCase = true) ||
                            description.contains("invalid file_id", ignoreCase = true) -> GetFileResult.NotFound
                        description.isNotBlank() -> GetFileResult.ApiError(description)
                        else -> GetFileResult.ApiError("Telegram API error (HTTP ${response.code})")
                    }
                }

                val resultObj = json.optJSONObject("result") ?: return GetFileResult.NotFound
                val filePath = resultObj.optString("file_path", "").trim()
                if (filePath.isEmpty()) return GetFileResult.NotFound
                val fileSize = if (resultObj.has("file_size")) resultObj.optLong("file_size") else null
                val entry = CachedFilePath(
                    filePath = filePath,
                    fileSize = fileSize,
                    expiresAtMillis = now + CACHE_TTL_MILLIS
                )
                filePathCache[fileId] = entry
                GetFileResult.Found(entry)
            }
        } catch (e: Exception) {
            GetFileResult.ApiError(e.localizedMessage ?: "Network error while contacting Telegram")
        }
    }

    private sealed class HeadProbe {
        data class Available(val contentLength: Long?, val supportsRange: Boolean) : HeadProbe()
        data object NotFound404 : HeadProbe()
        data class Failed(val reason: String) : HeadProbe()
    }

    private fun probeHead(cdnUrl: String): HeadProbe {
        return try {
            val request = Request.Builder()
                .url(cdnUrl)
                .head()
                .header("Cache-Control", "public, max-age=3600")
                .build()
            streamingOkHttpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> HeadProbe.NotFound404
                    response.isSuccessful -> {
                        val len = response.header("Content-Length")?.toLongOrNull()
                        val acceptRanges = response.header("Accept-Ranges")
                        val supportsRange = acceptRanges?.equals("bytes", ignoreCase = true) ?: true
                        HeadProbe.Available(len, supportsRange)
                    }
                    else -> HeadProbe.Failed("Telegram CDN returned HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            HeadProbe.Failed(e.localizedMessage ?: "Network error while checking media")
        }
    }

    private fun buildCdnUrl(token: String, filePath: String): String {
        val cleanPath = filePath.trimStart('/')
        return "https://api.telegram.org/file/bot$token/$cleanPath"
    }

    @Synchronized
    private fun checkAndRecordRateLimit(): Boolean {
        val now = System.currentTimeMillis()
        val windowStart = now - 60_000L
        while (requestTimestamps.isNotEmpty() && (requestTimestamps.peekFirst() ?: 0L) < windowStart) {
            requestTimestamps.pollFirst()
        }
        if (requestTimestamps.size >= MAX_REQUESTS_PER_MINUTE) {
            return false
        }
        requestTimestamps.addLast(now)
        return true
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF ]"), "_")
        return cleaned.ifBlank { "telegram_file" }.take(120)
    }

    private fun guessMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "ogg", "oga" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "gif" -> "image/gif"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    companion object {
        private const val PLACEHOLDER_TOKEN = "YOUR_TELEGRAM_BOT_TOKEN"
        private const val PLACEHOLDER_USERNAME = "YourBotUsername"
        private const val CACHE_TTL_MILLIS = 50L * 60L * 1000L // 50 minutes
        private const val MAX_REQUESTS_PER_MINUTE = 60
    }
}
