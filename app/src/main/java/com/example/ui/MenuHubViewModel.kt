package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppPreferences
import com.example.data.BotData
import com.example.data.BotPost
import com.example.data.BotRepository
import com.example.data.PreferencesRepository
import com.example.media.DownloadResult
import com.example.media.MediaResolutionResult
import com.example.media.TelegramMediaService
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
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    val preferences: StateFlow<AppPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AppPreferences()
        )

    // Real-time read-only observer of `/bot/data` updated by the external bot server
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

    private val resolvingFileIds = mutableSetOf<String>()

    fun ensureMediaResolved(fileId: String?, verifyWithHead: Boolean = false) {
        if (fileId.isNullOrBlank()) return
        val existing = _resolvedMedia.value[fileId]
        if (existing is MediaResolutionResult.Ready) return
        if (!resolvingFileIds.add(fileId)) return

        viewModelScope.launch {
            try {
                val res = mediaService.resolveStreamUrl(fileId = fileId, verifyWithHead = verifyWithHead)
                _resolvedMedia.update { it + (fileId to res) }
            } finally {
                resolvingFileIds.remove(fileId)
            }
        }
    }

    fun retryMediaResolution(fileId: String) {
        resolvingFileIds.add(fileId)
        viewModelScope.launch {
            try {
                _resolvedMedia.update { it - fileId }
                val res = mediaService.resolveStreamUrl(fileId = fileId, verifyWithHead = false)
                _resolvedMedia.update { it + (fileId to res) }
            } finally {
                resolvingFileIds.remove(fileId)
            }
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

    companion object {
        private const val TAG = "MenuHubVM"
        private const val STOP_TIMEOUT_MS = 5000L
        private const val INITIAL_POST_PAGE_SIZE = 10
    }
}
