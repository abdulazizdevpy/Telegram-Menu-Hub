package com.example.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class DownloadedMediaItem(
    val fileId: String,
    val sequenceNumber: Int = 0,
    val localFileName: String,
    val localPath: String,
    val displayTitle: String,
    val performer: String? = null,
    val caption: String? = null,
    val postType: PostType = PostType.AUDIO,
    val mimeType: String? = null,
    val fileSize: Long = 0L,
    val durationSeconds: Long? = null,
    val downloadedAtMillis: Long = System.currentTimeMillis()
) {
    val file: File get() = File(localPath)

    /**
     * Numbered display title combining sequence number + title (e.g. "01 - سورة الفاتحة").
     */
    val numberedTitle: String
        get() = InAppDownloadRepository.formatNumberedTitle(sequenceNumber, displayTitle)

    fun toBotPost(): BotPost = BotPost(
        type = postType,
        fileId = fileId,
        caption = caption,
        fileName = localFileName,
        mimeType = mimeType,
        fileSize = fileSize.takeIf { it > 0L },
        performer = performer,
        title = displayTitle,
        appTitle = numberedTitle,
        appPerformer = performer,
        durationSeconds = durationSeconds
    )
}

/**
 * Manages files downloaded inside the application's private internal storage
 * (`filesDir/in_app_downloads/`) along with a persistent JSON index.
 * Saved files are automatically named with sequential numbers + title + performer
 * (e.g. `01 - العنوان - المؤدي.mp3`) and remain playable completely offline.
 */
class InAppDownloadRepository(context: Context) {

    private val appContext = context.applicationContext
    private val downloadsDir: File = File(appContext.filesDir, "in_app_downloads").apply { mkdirs() }
    private val indexFile: File = File(downloadsDir, "index.json")
    private val ioMutex = Mutex()
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _downloads = MutableStateFlow<List<DownloadedMediaItem>>(emptyList())
    val downloads: StateFlow<List<DownloadedMediaItem>> = _downloads.asStateFlow()

    val downloadsByFileId: StateFlow<Map<String, DownloadedMediaItem>> = _downloads
        .map { list -> list.associateBy { it.fileId } }
        .stateIn(
            scope = repoScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyMap()
        )

    init {
        repoScope.launch {
            reloadFromDisk()
        }
    }

    fun getNextSequenceNumber(): Int {
        val current = _downloads.value
        val maxSeq = current.maxOfOrNull { it.sequenceNumber } ?: 0
        return (maxOf(maxSeq, current.size) + 1).coerceAtLeast(1)
    }

    /**
     * Builds a clean, numbered filename in internal storage using sequence number, title,
     * and performer (e.g. `01 - العنوان - المؤدي.mp3`).
     */
    fun getTargetFile(
        fileId: String,
        sequenceNumber: Int,
        title: String,
        performer: String?,
        preferredFileName: String?,
        fallbackExt: String = "bin"
    ): File {
        if (!downloadsDir.exists()) downloadsDir.mkdirs()
        val ext = preferredFileName
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.filter { it.isLetterOrDigit() }
            ?.takeIf { it.length in 1..6 }
            ?: fallbackExt

        val baseName = buildSavedBaseName(sequenceNumber, title, performer)
        val primary = File(downloadsDir, "$baseName.$ext")
        if (!primary.exists()) return primary

        val hash = sha256Short(fileId).take(6)
        return File(downloadsDir, "${baseName}_$hash.$ext")
    }

    suspend fun saveRecord(item: DownloadedMediaItem) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val assignedSeq = if (item.sequenceNumber > 0) item.sequenceNumber else getNextSequenceNumber()
            val normalized = item.copy(sequenceNumber = assignedSeq)
            val updated = listOf(normalized) + _downloads.value.filterNot { it.fileId == normalized.fileId }
            _downloads.value = updated
            writeIndexLocked(updated)
        }
    }

    suspend fun deleteDownload(fileId: String): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val existing = _downloads.value.firstOrNull { it.fileId == fileId } ?: return@withContext false
            runCatching {
                val f = File(existing.localPath)
                if (f.exists()) f.delete()
            }
            val updated = _downloads.value.filterNot { it.fileId == fileId }
            _downloads.value = updated
            writeIndexLocked(updated)
            true
        }
    }

    private suspend fun reloadFromDisk() {
        ioMutex.withLock {
            if (!indexFile.exists()) {
                _downloads.value = emptyList()
                return
            }
            val parsed = runCatching {
                val raw = indexFile.readText(Charsets.UTF_8)
                val arr = JSONArray(raw)
                val items = mutableListOf<DownloadedMediaItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val localPath = obj.optString("local_path", "")
                    val file = File(localPath)
                    if (localPath.isBlank() || !file.exists() || file.length() <= 0L) continue
                    items.add(
                        DownloadedMediaItem(
                            fileId = obj.optString("file_id", ""),
                            sequenceNumber = obj.optInt("sequence_number", 0),
                            localFileName = obj.optString("local_file_name", file.name),
                            localPath = localPath,
                            displayTitle = obj.optString("display_title", file.name),
                            performer = obj.optString("performer", "").takeIf { it.isNotBlank() },
                            caption = obj.optString("caption", "").takeIf { it.isNotBlank() },
                            postType = PostType.fromRaw(obj.optString("post_type", "audio")),
                            mimeType = obj.optString("mime_type", "").takeIf { it.isNotBlank() },
                            fileSize = obj.optLong("file_size", file.length()),
                            durationSeconds = if (obj.has("duration_seconds") && !obj.isNull("duration_seconds")) {
                                obj.optLong("duration_seconds").takeIf { it > 0L }
                            } else {
                                null
                            },
                            downloadedAtMillis = obj.optLong("downloaded_at", file.lastModified())
                        )
                    )
                }
                // Backfill sequential numbers for any legacy records without sequence_number
                val chronological = items.sortedBy { it.downloadedAtMillis }
                var nextSeq = (chronological.maxOfOrNull { it.sequenceNumber } ?: 0) + 1
                val normalized = chronological.map { item ->
                    if (item.sequenceNumber > 0) {
                        item
                    } else {
                        item.copy(sequenceNumber = nextSeq++)
                    }
                }
                normalized.sortedByDescending { it.downloadedAtMillis }
            }.getOrDefault(emptyList())

            _downloads.value = parsed
            if (indexFile.exists()) {
                writeIndexLocked(parsed)
            }
        }
    }

    private fun writeIndexLocked(items: List<DownloadedMediaItem>) {
        runCatching {
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val arr = JSONArray()
            items.forEach { item ->
                val obj = JSONObject().apply {
                    put("file_id", item.fileId)
                    put("sequence_number", item.sequenceNumber)
                    put("local_file_name", item.localFileName)
                    put("local_path", item.localPath)
                    put("display_title", item.displayTitle)
                    put("performer", item.performer ?: "")
                    put("caption", item.caption ?: "")
                    put("post_type", item.postType.raw)
                    put("mime_type", item.mimeType ?: "")
                    put("file_size", item.fileSize)
                    if (item.durationSeconds != null) {
                        put("duration_seconds", item.durationSeconds)
                    }
                    put("downloaded_at", item.downloadedAtMillis)
                }
                arr.put(obj)
            }
            val tmp = File(downloadsDir, "index.json.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun formatSequencePrefix(sequenceNumber: Int): String =
            if (sequenceNumber in 1..99) "%02d".format(sequenceNumber) else sequenceNumber.toString()

        fun formatNumberedTitle(sequenceNumber: Int, title: String): String {
            val clean = title.trim().ifEmpty { "ملف" }
            if (sequenceNumber <= 0) return clean
            val prefix = "${formatSequencePrefix(sequenceNumber)} - "
            return if (clean.startsWith(prefix)) clean else "$prefix$clean"
        }

        fun buildSavedBaseName(sequenceNumber: Int, title: String, performer: String?): String {
            val num = formatSequencePrefix(sequenceNumber.coerceAtLeast(1))
            val safeTitle = sanitizeSegment(title).ifEmpty { "ملف" }.take(64)
            val safePerformer = performer?.let { sanitizeSegment(it) }?.takeIf { it.isNotEmpty() }?.take(48)
            return if (safePerformer != null) {
                "$num - $safeTitle - $safePerformer"
            } else {
                "$num - $safeTitle"
            }
        }

        private fun sanitizeSegment(raw: String): String =
            raw.replace(Regex("[/\\\\:*?\"<>|\\r\\n\\t]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
    }
}
