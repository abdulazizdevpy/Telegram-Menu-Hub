package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppPreferences
import com.example.data.BotData
import com.example.data.BotPost
import com.example.data.BotRepository
import com.example.data.BotTreeHelper
import com.example.data.MediaStat
import com.example.data.MenuButton
import com.example.data.PostType
import com.example.data.PreferencesRepository
import com.example.data.UserProfile
import com.example.media.DownloadResult
import com.example.media.MediaResolutionResult
import com.example.media.TelegramMediaService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class DownloadProgressState(
    val inProgress: Boolean = false,
    val bytesRead: Long = 0L,
    val totalBytes: Long = -1L,
    val completedName: String? = null,
    val error: String? = null
)

class MenuHubViewModel(
    private val repository: BotRepository,
    val mediaService: TelegramMediaService,
    private val preferencesRepository: PreferencesRepository,
    val currentUserId: String,
    val currentUserEmail: String?,
    val currentUserDisplayName: String?
) : ViewModel() {

    val preferences: StateFlow<AppPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AppPreferences()
        )

    // Real-time /bot/data stream with two-tier Flow error unwrapping
    val botDataState: StateFlow<UiState<BotData?>> = repository.observeBotData()
        .map<BotData?, UiState<BotData?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing bot/data", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load bot menu"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val userProfile: StateFlow<UserProfile?> = repository.observeUserProfile(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(null)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null
        )

    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    private val _adminStatsState = MutableStateFlow<UiState<List<MediaStat>>>(UiState.Loading)
    val adminStatsState: StateFlow<UiState<List<MediaStat>>> = _adminStatsState.asStateFlow()

    private val _currentPath = MutableStateFlow<List<Int>>(emptyList())
    val currentPath: StateFlow<List<Int>> = _currentPath.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _visiblePostCount = MutableStateFlow(INITIAL_POST_PAGE_SIZE)
    val visiblePostCount: StateFlow<Int> = _visiblePostCount.asStateFlow()

    private val _downloadStates = MutableStateFlow<Map<String, DownloadProgressState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadProgressState>> = _downloadStates.asStateFlow()

    private val _resolvedMedia = MutableStateFlow<Map<String, MediaResolutionResult>>(emptyMap())
    val resolvedMedia: StateFlow<Map<String, MediaResolutionResult>> = _resolvedMedia.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var statsListeningStarted = false

    init {
        viewModelScope.launch {
            val admin = repository.isUserAdmin(Firebase.auth.currentUser)
            _isAdmin.value = admin
            if (admin) {
                startAdminStatsListener()
            }
        }
        viewModelScope.launch {
            // Ensure profile exists for the signed-in user
            val display = currentUserDisplayName?.takeIf { it.isNotBlank() }
                ?: currentUserEmail?.substringBefore('@')
                ?: "Member"
            repository.upsertUserProfile(displayName = display)
        }
    }

    private fun startAdminStatsListener() {
        if (statsListeningStarted) return
        statsListeningStarted = true
        viewModelScope.launch {
            repository.observeAdminMediaStats()
                .map<List<MediaStat>, UiState<List<MediaStat>>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    emit(UiState.Error((firestoreError ?: error).localizedMessage ?: "Failed to load stats"))
                }
                .collect { _adminStatsState.value = it }
        }
    }

    fun navigateTo(path: List<Int>) {
        _currentPath.value = path
        _searchQuery.value = ""
        _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
    }

    fun navigateUp() {
        val current = _currentPath.value
        if (current.isNotEmpty()) {
            _currentPath.value = current.dropLast(1)
            _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
        }
    }

    fun navigateHome() {
        _currentPath.value = emptyList()
        _searchQuery.value = ""
        _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun loadMorePosts() {
        _visiblePostCount.update { it + INITIAL_POST_PAGE_SIZE }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun postMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun toggleDarkTheme() {
        viewModelScope.launch {
            preferencesRepository.setDarkTheme(!preferences.value.darkTheme)
        }
    }

    fun toggleArabicLocale() {
        viewModelScope.launch {
            preferencesRepository.setArabicLocale(!preferences.value.arabicLocale)
        }
    }

    fun togglePreviewAsUser() {
        viewModelScope.launch {
            preferencesRepository.setPreviewAsUser(!preferences.value.previewAsUser)
        }
    }

    fun ensureMediaResolved(fileId: String?, verifyWithHead: Boolean = true) {
        if (fileId.isNullOrBlank()) return
        val existing = _resolvedMedia.value[fileId]
        if (existing is MediaResolutionResult.Ready) return

        viewModelScope.launch {
            val res = mediaService.resolveStreamUrl(fileId = fileId, verifyWithHead = verifyWithHead)
            _resolvedMedia.update { it + (fileId to res) }
        }
    }

    fun retryMediaResolution(fileId: String) {
        viewModelScope.launch {
            _resolvedMedia.update { it - fileId }
            val res = mediaService.resolveStreamUrl(fileId = fileId, verifyWithHead = true)
            _resolvedMedia.update { it + (fileId to res) }
        }
    }

    fun trackMediaPlay(post: BotPost) {
        val fid = post.fileId ?: return
        viewModelScope.launch {
            repository.trackMediaEvent(
                fileId = fid,
                title = post.displayTitle,
                mediaType = post.type,
                isDownload = false
            )
        }
    }

    fun downloadMedia(context: Context, post: BotPost, strings: AppStrings) {
        val fid = post.fileId ?: return
        if (_downloadStates.value[fid]?.inProgress == true) return

        viewModelScope.launch {
            _downloadStates.update {
                it + (fid to DownloadProgressState(inProgress = true))
            }
            val result = mediaService.downloadMediaToDevice(
                context = context.applicationContext,
                fileId = fid,
                preferredFileName = post.fileName ?: post.title,
                mimeType = post.mimeType,
                onProgress = { read, total ->
                    _downloadStates.update { map ->
                        map + (fid to DownloadProgressState(
                            inProgress = true,
                            bytesRead = read,
                            totalBytes = total
                        ))
                    }
                }
            )
            when (result) {
                is DownloadResult.Success -> {
                    _downloadStates.update {
                        it + (fid to DownloadProgressState(
                            inProgress = false,
                            completedName = result.displayName
                        ))
                    }
                    _snackbarMessage.value = "${strings.downloadedToast}: ${result.displayName}"
                    repository.trackMediaEvent(
                        fileId = fid,
                        title = post.displayTitle,
                        mediaType = post.type,
                        isDownload = true
                    )
                }
                DownloadResult.MissingToken -> {
                    _downloadStates.update {
                        it + (fid to DownloadProgressState(error = strings.botTokenMissingBanner))
                    }
                    _snackbarMessage.value = strings.botTokenMissingBanner
                }
                DownloadResult.Gone410 -> {
                    _downloadStates.update {
                        it + (fid to DownloadProgressState(error = strings.mediaGone410))
                    }
                    _snackbarMessage.value = strings.mediaGone410
                }
                is DownloadResult.Error -> {
                    _downloadStates.update {
                        it + (fid to DownloadProgressState(error = result.message))
                    }
                    _snackbarMessage.value = result.message
                }
            }
        }
    }

    fun saveTelegramIdentity(
        telegramId: String,
        username: String,
        optionalHashPayload: Map<String, String> = emptyMap()
    ) {
        viewModelScope.launch {
            val verified = if (optionalHashPayload.isNotEmpty()) {
                mediaService.verifyTelegramAuthPayload(optionalHashPayload)
            } else {
                false
            }
            val display = userProfile.value?.displayName?.takeIf { it.isNotBlank() }
                ?: currentUserDisplayName
                ?: "Member"
            val result = repository.upsertUserProfile(
                displayName = display,
                telegramId = telegramId,
                telegramUsername = username,
                telegramVerified = verified
            )
            if (result.isSuccess) {
                _snackbarMessage.value = if (verified) {
                    "Telegram account verified (HMAC-SHA256)"
                } else {
                    "Telegram profile saved"
                }
            } else {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Failed to save"
            }
        }
    }

    // --- Admin Firestore Actions (operate on real /bot/data) ---

    fun initializeBotData() {
        if (!_isAdmin.value) return
        viewModelScope.launch {
            val initial = BotData(
                botState = "active",
                mainPosts = emptyList(),
                buttons = emptyList(),
                buttonsLayout = emptyMap(),
                buttonsLayoutUser = emptyMap()
            )
            val res = repository.saveBotData(initial)
            if (res.isFailure) {
                _snackbarMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to initialize"
            }
        }
    }

    fun toggleBotState() {
        if (!_isAdmin.value) return
        val current = (botDataState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            val next = current.copy(botState = if (current.active) "stopped" else "active")
            val res = repository.saveBotData(next)
            if (res.isFailure) {
                _snackbarMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to update bot state"
            }
        }
    }

    fun addButtonAtCurrentPath(name: String, hidden: Boolean) {
        if (!_isAdmin.value) return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val current = (botDataState.value as? UiState.Success)?.data ?: BotData()
        val path = _currentPath.value

        val newBtn = MenuButton(name = trimmed, hidden = hidden)
        val updatedButtons = appendButtonAtPath(current.buttons, path, newBtn)
        val pathKey = path.joinToString(separator = ", ", prefix = "[", postfix = "]")
        val updatedAdminLayout = current.buttonsLayout.toMutableMap().apply {
            val existing = this[pathKey] ?: emptyList()
            this[pathKey] = existing + 1
        }
        val updatedUserLayout = current.buttonsLayoutUser.toMutableMap().apply {
            if (!hidden) {
                val existing = this[pathKey] ?: emptyList()
                this[pathKey] = existing + 1
            }
        }

        viewModelScope.launch {
            val res = repository.saveBotData(
                current.copy(
                    buttons = updatedButtons,
                    buttonsLayout = updatedAdminLayout,
                    buttonsLayoutUser = updatedUserLayout
                )
            )
            if (res.isFailure) {
                _snackbarMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to add button"
            }
        }
    }

    fun addTextPostAtCurrentPath(markdownText: String) {
        if (!_isAdmin.value) return
        val trimmed = markdownText.trim()
        if (trimmed.isEmpty()) return
        val current = (botDataState.value as? UiState.Success)?.data ?: BotData()
        val path = _currentPath.value

        val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val newPost = BotPost(
            type = PostType.TEXT,
            content = trimmed,
            timestamp = isoNow
        )

        val updated = if (path.isEmpty()) {
            current.copy(mainPosts = current.mainPosts + newPost)
        } else {
            current.copy(buttons = appendPostAtPath(current.buttons, path, newPost))
        }

        viewModelScope.launch {
            val res = repository.saveBotData(updated)
            if (res.isFailure) {
                _snackbarMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to add post"
            }
        }
    }

    private fun appendButtonAtPath(
        buttons: List<MenuButton>,
        path: List<Int>,
        newButton: MenuButton
    ): List<MenuButton> {
        if (path.isEmpty()) return buttons + newButton
        val idx = path.first()
        if (idx !in buttons.indices) return buttons
        return buttons.mapIndexed { i, btn ->
            if (i == idx) {
                btn.copy(subButtons = appendButtonAtPath(btn.subButtons, path.drop(1), newButton))
            } else {
                btn
            }
        }
    }

    private fun appendPostAtPath(
        buttons: List<MenuButton>,
        path: List<Int>,
        post: BotPost
    ): List<MenuButton> {
        if (path.isEmpty()) return buttons
        val idx = path.first()
        if (idx !in buttons.indices) return buttons
        return buttons.mapIndexed { i, btn ->
            if (i == idx) {
                if (path.size == 1) {
                    btn.copy(posts = btn.posts + post)
                } else {
                    btn.copy(subButtons = appendPostAtPath(btn.subButtons, path.drop(1), post))
                }
            } else {
                btn
            }
        }
    }

    companion object {
        private const val TAG = "MenuHubVM"
        private const val STOP_TIMEOUT_MS = 5000L
        private const val INITIAL_POST_PAGE_SIZE = 10
    }
}
