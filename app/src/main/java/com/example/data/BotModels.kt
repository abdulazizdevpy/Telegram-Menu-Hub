package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class PostType(val raw: String) {
    TEXT("text"),
    PHOTO("photo"),
    VIDEO("video"),
    DOCUMENT("document"),
    AUDIO("audio"),
    VOICE("voice"),
    STICKER("sticker"),
    ANIMATION("animation");

    companion object {
        fun fromRaw(value: String?): PostType =
            entries.firstOrNull { it.raw.equals(value, ignoreCase = true) } ?: TEXT
    }
}

data class BotPost(
    val type: PostType = PostType.TEXT,
    val content: String? = null,
    val fileId: String? = null,
    val caption: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val fileSize: Long? = null,
    val performer: String? = null,
    val title: String? = null,
    val appTitle: String? = null,
    val appPerformer: String? = null,
    val durationSeconds: Long? = null,
    val thumbnailFileId: String? = null,
    val emoji: String? = null,
    val timestamp: String = ""
) {
    /**
     * Resolves the audio title for display in the Android app:
     * 1. App-only title set from the bot Content Editor (`app_title`)
     * 2. Telegram/file title (`title`)
     * 3. Probed ID3/tag title (`cachedTitle`)
     * 4. File name without extension (`fileName`)
     * 5. Fallback label
     */
    fun resolveAudioTitle(cachedTitle: String? = null, fallbackLabel: String = "ملف صوتي"): String =
        appTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: title?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackLabel

    /**
     * Resolves the audio performer for display in the Android app:
     * 1. App-only performer set from the bot Content Editor (`app_performer`)
     * 2. Telegram/file performer (`performer`)
     * 3. Probed ID3/tag performer (`cachedPerformer`)
     */
    fun resolveAudioPerformer(cachedPerformer: String? = null): String? =
        appPerformer?.trim()?.takeIf { it.isNotEmpty() }
            ?: performer?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedPerformer?.trim()?.takeIf { it.isNotEmpty() }

    val displayTitle: String
        get() = when (type) {
            PostType.AUDIO -> resolveAudioTitle(fallbackLabel = "Audio Track")
            PostType.DOCUMENT -> fileName?.takeIf { it.isNotBlank() } ?: "Document"
            PostType.VOICE -> appTitle?.takeIf { it.isNotBlank() }
                ?: caption?.takeIf { it.isNotBlank() }
                ?: "Voice Message"
            PostType.VIDEO -> appTitle?.takeIf { it.isNotBlank() }
                ?: caption?.takeIf { it.isNotBlank() }
                ?: fileName
                ?: "Video"
            PostType.PHOTO -> caption?.takeIf { it.isNotBlank() } ?: "Photo"
            PostType.ANIMATION -> caption?.takeIf { it.isNotBlank() } ?: "Animation"
            PostType.STICKER -> emoji?.takeIf { it.isNotBlank() } ?: "Sticker"
            PostType.TEXT -> content?.lineSequence()?.firstOrNull()?.take(60) ?: "Message"
        }

    fun toFirestoreMap(): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "type" to type.raw,
            "timestamp" to timestamp
        )
        content?.let { map["content"] = it }
        fileId?.let { map["file_id"] = it }
        caption?.let { map["caption"] = it }
        fileName?.let { map["file_name"] = it }
        mimeType?.let { map["mime_type"] = it }
        fileSize?.let { map["file_size"] = it }
        performer?.let { map["performer"] = it }
        title?.let { map["title"] = it }
        appTitle?.let { map["app_title"] = it }
        appPerformer?.let { map["app_performer"] = it }
        durationSeconds?.let { map["duration"] = it }
        thumbnailFileId?.let { map["thumbnail_file_id"] = it }
        emoji?.let { map["emoji"] = it }
        return map
    }
}

data class MenuButton(
    val name: String = "",
    val subButtons: List<MenuButton> = emptyList(),
    val posts: List<BotPost> = emptyList(),
    val hidden: Boolean = false
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "name" to name,
        "sub_buttons" to subButtons.map { it.toFirestoreMap() },
        "posts" to posts.map { it.toFirestoreMap() },
        "hidden" to hidden
    )
}

data class AppUpdateInfo(
    val releaseNumber: Int = 0,
    val releaseTag: String = "",
    val releaseTitle: String = "",
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val downloadUrl: String = "",
    val releaseNotes: String = "",
    val publishedAt: String = "",
    val publishedAtMs: Long = 0L,
    val signingSha256: String = ""
) {
    val effectiveReleaseNumber: Int
        get() = if (releaseNumber > 0) releaseNumber else latestVersionCode

    val effectiveTag: String
        get() = releaseTag.ifBlank { if (effectiveReleaseNumber > 0) "v$effectiveReleaseNumber" else "" }

    val effectiveTitle: String
        get() = releaseTitle.ifBlank {
            latestVersionName.ifBlank {
                if (effectiveReleaseNumber > 0) "Update $effectiveReleaseNumber" else ""
            }
        }

    fun isValidRelease(): Boolean =
        effectiveReleaseNumber > 0 &&
            (downloadUrl.startsWith("https://", ignoreCase = true) ||
                downloadUrl.startsWith("http://", ignoreCase = true))

    /**
     * Determines whether this independent GitHub Release should be shown to the user
     * without relying on Android's internal versionCode changing.
     * - Suppresses already dismissed or handled releases.
     * - Suppresses releases published BEFORE this APK was installed/updated on the device.
     */
    fun shouldNotifyUser(
        handledOrDismissedRelease: Int,
        installedLastUpdateTimeMs: Long
    ): Boolean {
        if (!isValidRelease()) return false
        if (effectiveReleaseNumber <= handledOrDismissedRelease) return false
        if (publishedAtMs > 0L && installedLastUpdateTimeMs > 0L &&
            installedLastUpdateTimeMs >= publishedAtMs + INSTALL_TIME_GRACE_MS
        ) {
            return false
        }
        return true
    }

    /**
     * Verifies that the remote APK's signing certificate SHA-256 matches the installed app.
     * If the remote metadata omits signing_sha256 (e.g. manual /set_update), compatibility is assumed.
     */
    fun isSignatureCompatible(installedSha256: String?): Boolean {
        val remoteNormalized = AppSignatureHelper.normalizeSha256(signingSha256)
        if (remoteNormalized.isEmpty()) return true
        val localNormalized = AppSignatureHelper.normalizeSha256(installedSha256)
        if (localNormalized.isEmpty()) return true
        return remoteNormalized == localNormalized
    }

    fun toFirestoreMap(): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "release_number" to effectiveReleaseNumber,
            "release_tag" to effectiveTag,
            "release_title" to effectiveTitle,
            "latest_version_code" to effectiveReleaseNumber,
            "latest_version_name" to effectiveTitle,
            "download_url" to downloadUrl,
            "release_notes" to releaseNotes
        )
        if (publishedAt.isNotBlank()) map["published_at"] = publishedAt
        if (publishedAtMs > 0L) map["published_at_ms"] = publishedAtMs
        if (signingSha256.isNotBlank()) map["signing_sha256"] = signingSha256
        return map
    }

    companion object {
        private const val INSTALL_TIME_GRACE_MS = 15_000L
    }
}

data class BotData(
    val botState: String = "active",
    val mainPosts: List<BotPost> = emptyList(),
    val buttons: List<MenuButton> = emptyList(),
    val buttonsLayout: Map<String, List<Int>> = emptyMap(),
    val buttonsLayoutUser: Map<String, List<Int>> = emptyMap(),
    val appUpdate: AppUpdateInfo? = null
) {
    val active: Boolean get() = botState.equals("active", ignoreCase = true)
}

data class IndexedButton(
    val originalIndex: Int,
    val button: MenuButton,
    val fullPath: List<Int>
)

data class BreadcrumbSegment(
    val label: String,
    val path: List<Int>
)

data class SearchMatch(
    val button: MenuButton,
    val path: List<Int>,
    val breadcrumbLabel: String
)

@Keep
@IgnoreExtraProperties
data class MediaStat(
    @DocumentId val id: String = "",
    val fileId: String = "",
    val title: String = "",
    val mediaType: String = "audio",
    val playCount: Long = 0L,
    val downloadCount: Long = 0L,
    val lastPlayedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val telegramId: String? = null,
    val telegramUsername: String? = null,
    val telegramVerified: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

object BotTreeHelper {

    fun parseBotData(raw: Map<String, Any?>): BotData {
        val state = (raw["bot_state"] as? String)?.takeIf { it in setOf("active", "stopped") } ?: "active"
        val mainPostsRaw = raw["main_posts"] as? List<*> ?: emptyList<Any?>()
        val buttonsRaw = raw["buttons"] as? List<*> ?: emptyList<Any?>()
        val layoutRaw = raw["buttons_layout"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val layoutUserRaw = raw["buttons_layout_user"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val appUpdateRaw = raw["app_update"] as? Map<*, *>

        return BotData(
            botState = state,
            mainPosts = mainPostsRaw.mapNotNull { parsePost(it as? Map<*, *>) },
            buttons = buttonsRaw.mapNotNull { parseButton(it as? Map<*, *>) },
            buttonsLayout = parseLayoutMap(layoutRaw),
            buttonsLayoutUser = parseLayoutMap(layoutUserRaw),
            appUpdate = parseAppUpdate(appUpdateRaw)
        )
    }

    private fun parseAppUpdate(raw: Map<*, *>?): AppUpdateInfo? {
        if (raw == null) return null
        val releaseNum = (raw["release_number"] as? Number)?.toInt()
            ?: (raw["latest_version_code"] as? Number)?.toInt()
            ?: 0
        val downloadUrl = (raw["download_url"] as? String)?.trim().orEmpty()
        if (releaseNum <= 0 || downloadUrl.isBlank()) return null
        val versionCode = (raw["latest_version_code"] as? Number)?.toInt() ?: releaseNum
        val title = (raw["release_title"] as? String)?.trim().orEmpty()
        val versionName = (raw["latest_version_name"] as? String)?.trim().orEmpty()
        return AppUpdateInfo(
            releaseNumber = releaseNum,
            releaseTag = (raw["release_tag"] as? String)?.trim().orEmpty(),
            releaseTitle = title.ifBlank { versionName.ifBlank { "Update $releaseNum" } },
            latestVersionCode = versionCode,
            latestVersionName = versionName.ifBlank { title.ifBlank { "Update $releaseNum" } },
            downloadUrl = downloadUrl,
            releaseNotes = (raw["release_notes"] as? String)?.trim().orEmpty(),
            publishedAt = (raw["published_at"] as? String)?.trim().orEmpty(),
            publishedAtMs = (raw["published_at_ms"] as? Number)?.toLong() ?: 0L,
            signingSha256 = (raw["signing_sha256"] as? String)?.trim().orEmpty()
        )
    }

    private fun parsePost(raw: Map<*, *>?): BotPost? {
        if (raw == null) return null
        return BotPost(
            type = PostType.fromRaw(raw["type"] as? String),
            content = raw["content"] as? String,
            fileId = raw["file_id"] as? String,
            caption = raw["caption"] as? String,
            fileName = raw["file_name"] as? String,
            mimeType = raw["mime_type"] as? String,
            fileSize = (raw["file_size"] as? Number)?.toLong(),
            performer = raw["performer"] as? String,
            title = raw["title"] as? String,
            appTitle = raw["app_title"] as? String,
            appPerformer = raw["app_performer"] as? String,
            durationSeconds = (raw["duration"] as? Number)?.toLong(),
            thumbnailFileId = raw["thumbnail_file_id"] as? String,
            emoji = raw["emoji"] as? String,
            timestamp = (raw["timestamp"] as? String) ?: ""
        )
    }

    private fun parseButton(raw: Map<*, *>?): MenuButton? {
        if (raw == null) return null
        val name = (raw["name"] as? String) ?: return null
        val subRaw = raw["sub_buttons"] as? List<*> ?: emptyList<Any?>()
        val postsRaw = raw["posts"] as? List<*> ?: emptyList<Any?>()
        val hidden = (raw["hidden"] as? Boolean) ?: false
        return MenuButton(
            name = name,
            subButtons = subRaw.mapNotNull { parseButton(it as? Map<*, *>) },
            posts = postsRaw.mapNotNull { parsePost(it as? Map<*, *>) },
            hidden = hidden
        )
    }

    private fun parseLayoutMap(raw: Map<*, *>): Map<String, List<Int>> {
        val out = mutableMapOf<String, List<Int>>()
        for ((k, v) in raw) {
            val key = k as? String ?: continue
            val list = (v as? List<*>)?.mapNotNull { (it as? Number)?.toInt()?.coerceAtLeast(1) }
            if (list != null && list.isNotEmpty()) {
                out[key] = list
            }
        }
        return out
    }

    fun getButtonAtPath(data: BotData, path: List<Int>): MenuButton? {
        if (path.isEmpty()) return null
        var list = data.buttons
        var current: MenuButton? = null
        for (idx in path) {
            if (idx !in list.indices) return null
            current = list[idx]
            list = current.subButtons
        }
        return current
    }

    fun getPostsAtPath(data: BotData, path: List<Int>): List<BotPost> {
        if (path.isEmpty()) return data.mainPosts
        return getButtonAtPath(data, path)?.posts ?: emptyList()
    }

    fun getBreadcrumbs(data: BotData, path: List<Int>, rootLabel: String): List<BreadcrumbSegment> {
        val result = mutableListOf(BreadcrumbSegment(label = rootLabel, path = emptyList()))
        var list = data.buttons
        val running = mutableListOf<Int>()
        for (idx in path) {
            if (idx !in list.indices) break
            val btn = list[idx]
            running.add(idx)
            result.add(BreadcrumbSegment(label = btn.name, path = running.toList()))
            list = btn.subButtons
        }
        return result
    }

    /**
     * Groups visible buttons at [path] into rows respecting Firestore's buttons_layout_user
     * (or buttons_layout when viewing hidden buttons as admin). Falls back to 1 per row.
     */
    fun getButtonRowsAtPath(
        data: BotData,
        path: List<Int>,
        showHidden: Boolean
    ): List<List<IndexedButton>> {
        val rawChildren = if (path.isEmpty()) {
            data.buttons
        } else {
            getButtonAtPath(data, path)?.subButtons ?: emptyList()
        }

        val visible = rawChildren.mapIndexedNotNull { idx, btn ->
            if (!showHidden && btn.hidden) null
            else IndexedButton(originalIndex = idx, button = btn, fullPath = path + idx)
        }
        if (visible.isEmpty()) return emptyList()

        // Match Python's str(path) key "[0, 1]" or compact "[0,1]"
        val pythonKey = path.joinToString(separator = ", ", prefix = "[", postfix = "]")
        val compactKey = path.joinToString(separator = ",", prefix = "[", postfix = "]")

        val layoutSource = if (showHidden) data.buttonsLayout else data.buttonsLayoutUser
        val fallbackSource = if (showHidden) data.buttonsLayoutUser else data.buttonsLayout
        val layout = layoutSource[pythonKey]
            ?: layoutSource[compactKey]
            ?: fallbackSource[pythonKey]
            ?: fallbackSource[compactKey]

        if (layout.isNullOrEmpty()) {
            return visible.map { listOf(it) }
        }

        val rows = mutableListOf<List<IndexedButton>>()
        var cursor = 0
        for (rowSize in layout) {
            val clamped = rowSize.coerceIn(1, 4)
            if (cursor >= visible.size) break
            val end = (cursor + clamped).coerceAtMost(visible.size)
            rows.add(visible.subList(cursor, end))
            cursor = end
        }
        while (cursor < visible.size) {
            rows.add(listOf(visible[cursor]))
            cursor++
        }
        return rows
    }

    fun searchButtons(
        data: BotData,
        query: String,
        showHidden: Boolean,
        rootLabel: String
    ): List<SearchMatch> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val matches = mutableListOf<SearchMatch>()

        fun dfs(buttons: List<MenuButton>, currentPath: List<Int>, labels: List<String>) {
            buttons.forEachIndexed { index, button ->
                if (!showHidden && button.hidden) return@forEachIndexed
                val nextPath = currentPath + index
                val nextLabels = labels + button.name
                if (button.name.contains(trimmed, ignoreCase = true)) {
                    matches.add(
                        SearchMatch(
                            button = button,
                            path = nextPath,
                            breadcrumbLabel = nextLabels.joinToString(" → ")
                        )
                    )
                }
                if (button.subButtons.isNotEmpty()) {
                    dfs(button.subButtons, nextPath, nextLabels)
                }
            }
        }

        dfs(data.buttons, emptyList(), listOf(rootLabel))
        return matches
    }

    fun formatPathUrl(path: List<Int>): String =
        if (path.isEmpty()) "/menu" else "/menu/${path.joinToString("/")}"

    fun formatFileSize(bytes: Long?): String {
        if (bytes == null || bytes <= 0L) return "—"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
