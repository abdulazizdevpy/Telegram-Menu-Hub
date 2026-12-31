package com.example.ui

import android.content.Context
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.ApkInstallEvent
import com.example.data.ApkInstallLaunchResult
import com.example.data.ApkVerificationResult
import com.example.data.AppPreferences
import com.example.data.AppUpdateInfo
import com.example.data.AppUpdateInstallEventBus
import com.example.data.AppUpdateManager
import com.example.data.BotData
import com.example.data.BotPost
import com.example.data.BotRepository
import com.example.data.BotTreeHelper
import com.example.data.DownloadedMediaItem
import com.example.data.InAppDownloadRepository
import com.example.data.PostType
import com.example.data.PreferencesRepository
import com.example.data.VerifiedApkInfo
import com.example.media.DownloadResult
import com.example.media.MediaResolutionResult
import com.example.media.SharedAudioPlayerEngine
import com.example.media.TelegramMediaService
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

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

data class SnackbarNotice(
    val message: String,
    val id: Long = System.nanoTime()
)

enum class UpdateCheckStatus {
    IDLE,
    CHECKING,
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    NO_RELEASE_FOUND,
    INVALID_URL,
    SIGNATURE_MISMATCH,
    ERROR
}

sealed interface ApkDownloadPhase {
    data object Idle : ApkDownloadPhase
    data class Downloading(val bytesRead: Long, val totalBytes: Long, val percent: Int) : ApkDownloadPhase
    data object Verifying : ApkDownloadPhase
    data class ReadyToInstall(val verifiedApk: VerifiedApkInfo) : ApkDownloadPhase
    data object Cancelled : ApkDownloadPhase
    data class Error(val message: String) : ApkDownloadPhase
}

sealed interface ApkInstallPhase {
    data object Idle : ApkInstallPhase
    data object AwaitingUnknownSourcesPermission : ApkInstallPhase
    data object Preparing : ApkInstallPhase
    data object AwaitingUserConfirmation : ApkInstallPhase
    data class Success(val message: String) : ApkInstallPhase
    data class Cancelled(val message: String) : ApkInstallPhase
    data class Error(val message: String) : ApkInstallPhase
}

data class AppUpdatePanelState(
    val checkStatus: UpdateCheckStatus = UpdateCheckStatus.IDLE,
    val checkError: String? = null,
    val latestRelease: AppUpdateInfo? = null,
    val downloadPhase: ApkDownloadPhase = ApkDownloadPhase.Idle,
    val installPhase: ApkInstallPhase = ApkInstallPhase.Idle
)

class MenuHubViewModel(
    private val repository: BotRepository,
    val mediaService: TelegramMediaService,
    private val preferencesRepository: PreferencesRepository,
    private val downloadRepository: InAppDownloadRepository,
    private val appUpdateManager: AppUpdateManager
) : ViewModel() {

    val preferences: StateFlow<AppPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AppPreferences()
        )

    val savedDownloads: StateFlow<List<DownloadedMediaItem>> = downloadRepository.downloads
    val savedDownloadsByFileId: StateFlow<Map<String, DownloadedMediaItem>> = downloadRepository.downloadsByFileId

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

    private val _navigationHistory = MutableStateFlow<List<List<Int>>>(listOf(emptyList()))
    val navigationHistory: StateFlow<List<List<Int>>> = _navigationHistory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _visiblePostCount = MutableStateFlow(INITIAL_POST_PAGE_SIZE)
    val visiblePostCount: StateFlow<Int> = _visiblePostCount.asStateFlow()

    private val _downloadStates = MutableStateFlow<Map<String, DownloadProgressState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadProgressState>> = _downloadStates.asStateFlow()

    private val _resolvedMedia = MutableStateFlow<Map<String, MediaResolutionResult>>(emptyMap())
    val resolvedMedia: StateFlow<Map<String, MediaResolutionResult>> = _resolvedMedia.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<SnackbarNotice?>(null)
    val snackbarMessage: StateFlow<SnackbarNotice?> = _snackbarMessage.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    // Tracks in-session download retry / confirmation state per GitHub release number
    private val _updateDownloadFailedRelease = MutableStateFlow<Int?>(null)
    val updateDownloadFailedRelease: StateFlow<Int?> = _updateDownloadFailedRelease.asStateFlow()

    private val _updateDownloadStartedRelease = MutableStateFlow<Int?>(null)
    val updateDownloadStartedRelease: StateFlow<Int?> = _updateDownloadStartedRelease.asStateFlow()

    private val _appUpdatePanelState = MutableStateFlow(AppUpdatePanelState())
    val appUpdatePanelState: StateFlow<AppUpdatePanelState> = _appUpdatePanelState.asStateFlow()

    private var apkUpdateDownloadJob: Job? = null

    private fun postSnackbar(message: String) {
        _snackbarMessage.value = SnackbarNotice(message = message)
    }

    init {
        // Restore the user's saved menu stages & path across app restarts
        viewModelScope.launch {
            runCatching { preferencesRepository.readSavedNavigationState() }
                .onSuccess { saved ->
                    if (_currentPath.value.isEmpty() && saved.currentPath.isNotEmpty()) {
                        _currentPath.value = saved.currentPath
                        _navigationHistory.value = saved.historyStack
                    }
                }
        }

        // Observe real Android PackageInstaller callbacks
        viewModelScope.launch {
            AppUpdateInstallEventBus.lastEvent.collect { event ->
                when (event) {
                    null -> Unit
                    ApkInstallEvent.PendingUserAction -> {
                        _appUpdatePanelState.update {
                            it.copy(installPhase = ApkInstallPhase.AwaitingUserConfirmation)
                        }
                    }
                    ApkInstallEvent.Success -> {
                        val relNum = _appUpdatePanelState.value.latestRelease?.effectiveReleaseNumber ?: 0
                        if (relNum > 0) {
                            runCatching { preferencesRepository.setHandledUpdateRelease(relNum) }
                        }
                        _appUpdatePanelState.update {
                            it.copy(
                                checkStatus = UpdateCheckStatus.UP_TO_DATE,
                                installPhase = ApkInstallPhase.Success(
                                    "تم تثبيت التحديث بنجاح فوق النسخة السابقة مع الحفاظ على بياناتك."
                                )
                            )
                        }
                    }
                    is ApkInstallEvent.Cancelled -> {
                        _appUpdatePanelState.update {
                            it.copy(
                                installPhase = ApkInstallPhase.Cancelled(
                                    "تم إلغاء التثبيت من قِبل المستخدم."
                                )
                            )
                        }
                    }
                    is ApkInstallEvent.Failure -> {
                        val readable = mapPackageInstallerError(event.statusCode, event.detail)
                        _appUpdatePanelState.update {
                            it.copy(installPhase = ApkInstallPhase.Error(readable))
                        }
                    }
                }
            }
        }
    }

    fun navigateTo(path: List<Int>) {
        if (path == _currentPath.value) {
            _searchQuery.value = ""
            return
        }
        val currentStack = _navigationHistory.value
        val existingIndex = currentStack.lastIndexOf(path)
        val updatedStack = if (existingIndex >= 0) {
            currentStack.subList(0, existingIndex + 1)
        } else {
            (currentStack + listOf(path)).takeLast(40)
        }
        _currentPath.value = path
        _navigationHistory.value = updatedStack
        _searchQuery.value = ""
        _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
        persistNavigationState(path, updatedStack)
    }

    fun navigateUp() {
        val currentStack = _navigationHistory.value
        val nextPath: List<Int>
        val updatedStack: List<List<Int>>

        if (currentStack.size > 1) {
            updatedStack = currentStack.dropLast(1)
            nextPath = updatedStack.last()
        } else if (_currentPath.value.isNotEmpty()) {
            nextPath = _currentPath.value.dropLast(1)
            updatedStack = buildAncestorStack(nextPath)
        } else {
            return
        }

        _currentPath.value = nextPath
        _navigationHistory.value = updatedStack
        _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
        persistNavigationState(nextPath, updatedStack)
    }

    fun navigateHome() {
        val rootStack = listOf(emptyList<Int>())
        _currentPath.value = emptyList()
        _navigationHistory.value = rootStack
        _searchQuery.value = ""
        _visiblePostCount.value = INITIAL_POST_PAGE_SIZE
        persistNavigationState(emptyList(), rootStack)
    }

    /**
     * Validates the restored/current menu path against live Firestore menu data.
     * If a deep button was removed or hidden, steps back to the nearest valid visible parent stage.
     */
    fun reconcilePathWithBotData(data: BotData) {
        val cur = _currentPath.value
        if (cur.isEmpty()) return
        val activeBtn = BotTreeHelper.getButtonAtPath(data, cur)
        if (activeBtn != null && !activeBtn.hidden) return

        var fallback = cur.dropLast(1)
        while (fallback.isNotEmpty()) {
            val candidate = BotTreeHelper.getButtonAtPath(data, fallback)
            if (candidate != null && !candidate.hidden) break
            fallback = fallback.dropLast(1)
        }
        val filteredStack = _navigationHistory.value
            .filter { p ->
                p.isEmpty() || BotTreeHelper.getButtonAtPath(data, p)?.hidden == false
            }
            .ifEmpty { buildAncestorStack(fallback) }
        val finalStack = if (filteredStack.lastOrNull() == fallback) {
            filteredStack
        } else {
            filteredStack + listOf(fallback)
        }
        _currentPath.value = fallback
        _navigationHistory.value = finalStack
        persistNavigationState(fallback, finalStack)
    }

    private fun persistNavigationState(path: List<Int>, stack: List<List<Int>>) {
        viewModelScope.launch {
            runCatching { preferencesRepository.saveNavigationState(path, stack) }
        }
    }

    private fun buildAncestorStack(path: List<Int>): List<List<Int>> {
        val result = mutableListOf<List<Int>>(emptyList())
        for (i in 1..path.size) {
            result.add(path.subList(0, i))
        }
        return result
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

    fun dismissAppUpdate(releaseNumber: Int) {
        _updateDownloadFailedRelease.value = null
        _updateDownloadStartedRelease.value = null
        viewModelScope.launch {
            runCatching { preferencesRepository.setDismissedUpdateRelease(releaseNumber) }
        }
    }

    fun onAppUpdateDownloadAttempt(
        releaseNumber: Int,
        launchedSuccessfully: Boolean,
        strings: AppStrings
    ) {
        if (launchedSuccessfully) {
            _updateDownloadFailedRelease.value = null
            _updateDownloadStartedRelease.value = releaseNumber
            viewModelScope.launch {
                runCatching { preferencesRepository.setHandledUpdateRelease(releaseNumber) }
            }
        } else {
            _updateDownloadStartedRelease.value = null
            _updateDownloadFailedRelease.value = releaseNumber
            postSnackbar(strings.appUpdateDownloadFailed)
        }
    }

    fun syncSettingsWithCurrentBotUpdate(
        remoteUpdate: AppUpdateInfo?,
        installedSigningSha256: String?,
        installedLastUpdateTimeMs: Long
    ) {
        val current = _appUpdatePanelState.value
        if (current.checkStatus == UpdateCheckStatus.CHECKING) return
        if (remoteUpdate == null) return
        if (current.latestRelease == remoteUpdate && current.checkStatus != UpdateCheckStatus.IDLE) return

        viewModelScope.launch {
            evaluateRemoteUpdate(
                remoteUpdate = remoteUpdate,
                installedSigningSha256 = installedSigningSha256,
                installedLastUpdateTimeMs = installedLastUpdateTimeMs
            )
        }
    }

    fun checkForAppUpdate(
        strings: AppStrings,
        installedSigningSha256: String?,
        installedLastUpdateTimeMs: Long
    ) {
        if (_appUpdatePanelState.value.checkStatus == UpdateCheckStatus.CHECKING) return
        viewModelScope.launch {
            AppUpdateInstallEventBus.clear()
            _appUpdatePanelState.update {
                it.copy(
                    checkStatus = UpdateCheckStatus.CHECKING,
                    checkError = null,
                    installPhase = ApkInstallPhase.Idle
                )
            }
            val result = repository.refreshFromServer()
            result.onSuccess { refreshed ->
                val remoteUpdate = refreshed?.appUpdate
                if (remoteUpdate == null) {
                    _appUpdatePanelState.update {
                        it.copy(
                            checkStatus = UpdateCheckStatus.NO_RELEASE_FOUND,
                            latestRelease = null,
                            downloadPhase = ApkDownloadPhase.Idle
                        )
                    }
                    return@onSuccess
                }
                evaluateRemoteUpdate(
                    remoteUpdate = remoteUpdate,
                    installedSigningSha256 = installedSigningSha256,
                    installedLastUpdateTimeMs = installedLastUpdateTimeMs
                )
            }.onFailure { err ->
                _appUpdatePanelState.update {
                    it.copy(
                        checkStatus = UpdateCheckStatus.ERROR,
                        checkError = err.localizedMessage ?: strings.updateStatusCheckError
                    )
                }
            }
        }
    }

    private suspend fun evaluateRemoteUpdate(
        remoteUpdate: AppUpdateInfo,
        installedSigningSha256: String?,
        installedLastUpdateTimeMs: Long
    ) {
        if (!remoteUpdate.isValidRelease()) {
            _appUpdatePanelState.update {
                it.copy(
                    checkStatus = UpdateCheckStatus.INVALID_URL,
                    latestRelease = remoteUpdate,
                    downloadPhase = ApkDownloadPhase.Idle
                )
            }
            return
        }
        if (!remoteUpdate.isSignatureCompatible(installedSigningSha256)) {
            _appUpdatePanelState.update {
                it.copy(
                    checkStatus = UpdateCheckStatus.SIGNATURE_MISMATCH,
                    latestRelease = remoteUpdate,
                    downloadPhase = ApkDownloadPhase.Idle
                )
            }
            return
        }

        val isNewerThanInstalled = remoteUpdate.shouldNotifyUser(
            handledOrDismissedRelease = 0,
            installedLastUpdateTimeMs = installedLastUpdateTimeMs
        )
        val cachedVerified = appUpdateManager.findVerifiedCachedApk(remoteUpdate)

        _appUpdatePanelState.update { prev ->
            val preservedDownload = when {
                prev.downloadPhase is ApkDownloadPhase.Downloading -> prev.downloadPhase
                cachedVerified != null -> ApkDownloadPhase.ReadyToInstall(cachedVerified)
                else -> ApkDownloadPhase.Idle
            }
            prev.copy(
                checkStatus = if (isNewerThanInstalled) {
                    UpdateCheckStatus.UPDATE_AVAILABLE
                } else {
                    UpdateCheckStatus.UP_TO_DATE
                },
                checkError = null,
                latestRelease = remoteUpdate,
                downloadPhase = preservedDownload
            )
        }
    }

    fun startApkUpdateDownload(strings: AppStrings) {
        val release = _appUpdatePanelState.value.latestRelease ?: return
        if (!release.isValidRelease()) {
            _appUpdatePanelState.update {
                it.copy(downloadPhase = ApkDownloadPhase.Error(strings.updateStatusInvalidUrl))
            }
            return
        }
        if (_appUpdatePanelState.value.downloadPhase is ApkDownloadPhase.Downloading) return

        apkUpdateDownloadJob?.cancel()
        AppUpdateInstallEventBus.clear()

        apkUpdateDownloadJob = viewModelScope.launch {
            _appUpdatePanelState.update {
                it.copy(
                    downloadPhase = ApkDownloadPhase.Downloading(bytesRead = 0L, totalBytes = -1L, percent = 0),
                    installPhase = ApkInstallPhase.Idle
                )
            }

            val downloadResult = appUpdateManager.downloadApk(
                updateInfo = release,
                onProgress = { bytesRead, totalBytes, percent ->
                    _appUpdatePanelState.update { state ->
                        if (state.downloadPhase is ApkDownloadPhase.Downloading) {
                            state.copy(
                                downloadPhase = ApkDownloadPhase.Downloading(
                                    bytesRead = bytesRead,
                                    totalBytes = totalBytes,
                                    percent = percent
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
            )

            downloadResult.onSuccess { apkFile ->
                _appUpdatePanelState.update {
                    it.copy(downloadPhase = ApkDownloadPhase.Verifying)
                }
                when (val verification = appUpdateManager.verifyDownloadedApk(apkFile, release)) {
                    is ApkVerificationResult.Valid -> {
                        _appUpdatePanelState.update {
                            it.copy(downloadPhase = ApkDownloadPhase.ReadyToInstall(verification.info))
                        }
                    }
                    is ApkVerificationResult.Invalid -> {
                        runCatching { apkFile.delete() }
                        _appUpdatePanelState.update {
                            it.copy(downloadPhase = ApkDownloadPhase.Error(verification.reasonArabic))
                        }
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) {
                    _appUpdatePanelState.update {
                        it.copy(downloadPhase = ApkDownloadPhase.Cancelled)
                    }
                } else {
                    val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                    _appUpdatePanelState.update {
                        it.copy(
                            downloadPhase = ApkDownloadPhase.Error(
                                if (detail != null) "${strings.appUpdateDownloadFailed} ($detail)"
                                else strings.appUpdateDownloadFailed
                            )
                        )
                    }
                }
            }
        }
    }

    fun cancelApkUpdateDownload() {
        appUpdateManager.cancelActiveDownload()
        apkUpdateDownloadJob?.cancel()
        apkUpdateDownloadJob = null
        _appUpdatePanelState.update {
            it.copy(downloadPhase = ApkDownloadPhase.Cancelled)
        }
    }

    fun applyDownloadedAppUpdate(activityContext: Context) {
        val current = _appUpdatePanelState.value
        val release = current.latestRelease ?: return
        val ready = current.downloadPhase as? ApkDownloadPhase.ReadyToInstall ?: return
        val apkFile = File(ready.verifiedApk.filePath)

        viewModelScope.launch {
            AppUpdateInstallEventBus.clear()
            _appUpdatePanelState.update {
                it.copy(installPhase = ApkInstallPhase.Preparing)
            }
            when (val launch = appUpdateManager.installVerifiedApk(apkFile, release)) {
                ApkInstallLaunchResult.PermissionRequired -> {
                    _appUpdatePanelState.update {
                        it.copy(installPhase = ApkInstallPhase.AwaitingUnknownSourcesPermission)
                    }
                    appUpdateManager.openInstallUnknownAppsSettings(activityContext)
                }
                ApkInstallLaunchResult.SessionCommitted,
                ApkInstallLaunchResult.FallbackIntentLaunched -> {
                    _appUpdatePanelState.update {
                        it.copy(installPhase = ApkInstallPhase.AwaitingUserConfirmation)
                    }
                }
                is ApkInstallLaunchResult.Failed -> {
                    _appUpdatePanelState.update {
                        it.copy(installPhase = ApkInstallPhase.Error(launch.reasonArabic))
                    }
                }
            }
        }
    }

    fun openInstallUnknownAppsPermission(activityContext: Context) {
        appUpdateManager.openInstallUnknownAppsSettings(activityContext)
    }

    private fun mapPackageInstallerError(statusCode: Int, detail: String): String = when (statusCode) {
        PackageInstaller.STATUS_FAILURE_BLOCKED ->
            "تم حظر التثبيت من إعدادات الحماية في الجهاز."
        PackageInstaller.STATUS_FAILURE_CONFLICT ->
            "يوجد تعارض مع النسخة المثبتة (قد يختلف التوقيع أو الحزمة)."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            "حزمة التحديث غير متوافقة مع هذا الجهاز."
        PackageInstaller.STATUS_FAILURE_INVALID ->
            "ملف التحديث غير صالح أو تالف."
        PackageInstaller.STATUS_FAILURE_STORAGE ->
            "مساحة التخزين غير كافية لتثبيت التحديث."
        else ->
            if (detail.isNotBlank()) "فشل التثبيت: $detail"
            else "فشل تثبيت التحديث. يمكنك المحاولة مرة أخرى."
    }

    fun refreshMenuAndCheckUpdate(
        strings: AppStrings,
        installedSigningSha256: String? = null,
        installedLastUpdateTimeMs: Long = 0L
    ) {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val result = repository.refreshFromServer()
                result.onSuccess { refreshed ->
                    _resolvedMedia.value = emptyMap()
                    val remoteUpdate = refreshed?.appUpdate
                    val acknowledgedRelease = preferences.value.lastAcknowledgedRelease
                    val hasCompatibleUpdate = remoteUpdate != null &&
                        remoteUpdate.shouldNotifyUser(
                            handledOrDismissedRelease = acknowledgedRelease,
                            installedLastUpdateTimeMs = installedLastUpdateTimeMs
                        ) &&
                        remoteUpdate.isSignatureCompatible(installedSigningSha256)
                    if (hasCompatibleUpdate) {
                        postSnackbar(strings.appUpdateAvailableToast)
                    } else {
                        postSnackbar(strings.menuRefreshedToast)
                    }
                }.onFailure {
                    postSnackbar(strings.refreshOfflineToast)
                }
            } finally {
                _isRefreshing.value = false
            }
        }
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
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()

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

        val existingLocal = savedDownloadsByFileId.value[fid]
        if (existingLocal != null && existingLocal.file.exists() && existingLocal.file.length() > 0L) {
            postSnackbar(strings.alreadyDownloadedToast)
            return
        }

        val fallbackExt = when (post.type) {
            PostType.AUDIO -> "mp3"
            PostType.VOICE -> "ogg"
            PostType.VIDEO -> "mp4"
            PostType.PHOTO -> "jpg"
            PostType.ANIMATION -> "mp4"
            else -> "bin"
        }
        val fallbackLabel = when (post.type) {
            PostType.AUDIO -> strings.audioLabel
            PostType.VOICE -> strings.voiceMessage
            PostType.VIDEO -> strings.videoLabel
            PostType.DOCUMENT -> strings.documentLabel
            else -> strings.audioLabel
        }
        val cachedMeta = SharedAudioPlayerEngine.trackMetadata.value[fid]
        val resolvedTitle = when (post.type) {
            PostType.AUDIO -> post.resolveAudioTitle(cachedMeta?.title, fallbackLabel)
            PostType.VOICE -> post.appTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: post.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: post.caption?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackLabel
            else -> post.appTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: post.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: post.fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
                ?: post.caption?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackLabel
        }
        val resolvedPerformer = post.resolveAudioPerformer(cachedMeta?.performer)
        val seqNumber = downloadRepository.getNextSequenceNumber()
        val targetFile = downloadRepository.getTargetFile(
            fileId = fid,
            sequenceNumber = seqNumber,
            title = resolvedTitle,
            performer = resolvedPerformer,
            preferredFileName = post.fileName,
            fallbackExt = fallbackExt
        )

        val job = viewModelScope.launch {
            _downloadStates.update {
                it + (fid to DownloadProgressState(
                    inProgress = true,
                    bytesRead = 0L,
                    totalBytes = post.fileSize ?: -1L
                ))
            }
            var lastEmitMs = 0L
            try {
                val result = mediaService.downloadMediaToAppFile(
                    fileId = fid,
                    targetFile = targetFile,
                    preferredFileName = targetFile.name,
                    mimeType = post.mimeType,
                    onProgress = { read, total ->
                        val now = System.currentTimeMillis()
                        val isComplete = total > 0L && read >= total
                        if (isComplete || now - lastEmitMs >= 50L) {
                            lastEmitMs = now
                            _downloadStates.update { map ->
                                map + (fid to DownloadProgressState(
                                    inProgress = true,
                                    bytesRead = read,
                                    totalBytes = if (total > 0L) total else (post.fileSize ?: -1L)
                                ))
                            }
                        }
                    }
                )
                when (result) {
                    is DownloadResult.Success -> {
                        val savedFile = result.savedFile ?: targetFile
                        val latestMeta = SharedAudioPlayerEngine.trackMetadata.value[fid]
                        val finalTitle = when (post.type) {
                            PostType.AUDIO -> post.resolveAudioTitle(latestMeta?.title ?: cachedMeta?.title, fallbackLabel)
                            else -> resolvedTitle
                        }
                        val finalPerformer = post.resolveAudioPerformer(latestMeta?.performer ?: cachedMeta?.performer)
                        val cachedDurationSec = SharedAudioPlayerEngine.trackDurations.value[fid]
                            ?.takeIf { it > 0L }
                            ?.div(1000L)

                        downloadRepository.saveRecord(
                            DownloadedMediaItem(
                                fileId = fid,
                                sequenceNumber = seqNumber,
                                localFileName = savedFile.name,
                                localPath = savedFile.absolutePath,
                                displayTitle = finalTitle,
                                performer = finalPerformer,
                                caption = post.caption,
                                postType = post.type,
                                mimeType = result.resolvedMimeType ?: post.mimeType,
                                fileSize = result.bytesWritten.takeIf { it > 0L } ?: savedFile.length(),
                                durationSeconds = post.durationSeconds ?: cachedDurationSec,
                                downloadedAtMillis = System.currentTimeMillis()
                            )
                        )
                        _downloadStates.update {
                            it + (fid to DownloadProgressState(
                                inProgress = false,
                                completedName = finalTitle
                            ))
                        }
                        postSnackbar(strings.downloadedToast)
                    }
                    DownloadResult.MissingToken -> {
                        _downloadStates.update {
                            it + (fid to DownloadProgressState(error = strings.botTokenMissingBanner))
                        }
                        postSnackbar(strings.botTokenMissingBanner)
                    }
                    DownloadResult.FileTooBig -> {
                        _downloadStates.update {
                            it + (fid to DownloadProgressState(error = strings.fileTooBig20Mb))
                        }
                        postSnackbar(strings.fileTooBig20Mb)
                    }
                    DownloadResult.Gone410 -> {
                        _downloadStates.update {
                            it + (fid to DownloadProgressState(error = strings.mediaGone410))
                        }
                        postSnackbar(strings.mediaGone410)
                    }
                    is DownloadResult.Error -> {
                        _downloadStates.update {
                            it + (fid to DownloadProgressState(error = result.message))
                        }
                        postSnackbar(result.message)
                    }
                }
            } catch (e: CancellationException) {
                _downloadStates.update { it - fid }
                throw e
            } finally {
                activeDownloadJobs.remove(fid)
            }
        }
        activeDownloadJobs[fid] = job
    }

    fun cancelDownload(fileId: String, strings: AppStrings) {
        val job = activeDownloadJobs.remove(fileId)
        val wasDownloading = job != null || _downloadStates.value[fileId]?.inProgress == true
        job?.cancel()
        _downloadStates.update { it - fileId }
        if (wasDownloading) {
            postSnackbar(strings.downloadCancelledToast)
        }
    }

    fun deleteDownloadedMedia(fileId: String, strings: AppStrings) {
        viewModelScope.launch {
            SharedAudioPlayerEngine.stopIfActive(fileId)
            if (downloadRepository.deleteDownload(fileId)) {
                _downloadStates.update { it - fileId }
                postSnackbar(strings.deletedToast)
            }
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch {
            runCatching { preferencesRepository.setReduceMotion(enabled) }
        }
    }

    fun setHapticFeedback(enabled: Boolean) {
        viewModelScope.launch {
            runCatching { preferencesRepository.setHapticFeedback(enabled) }
        }
    }

    fun toggleFavoritePost(postKey: String, strings: AppStrings) {
        viewModelScope.launch {
            val liked = runCatching { preferencesRepository.toggleFavoritePost(postKey) }.getOrNull()
            if (liked != null) {
                postSnackbar(if (liked) strings.addedToFavoritesToast else strings.removedFromFavoritesToast)
            }
        }
    }

    fun clearCachedUpdateApk(strings: AppStrings) {
        val current = _appUpdatePanelState.value
        val ready = current.downloadPhase as? ApkDownloadPhase.ReadyToInstall
        viewModelScope.launch {
            ready?.let { runCatching { File(it.verifiedApk.filePath).delete() } }
            current.latestRelease?.let { rel ->
                runCatching { appUpdateManager.getCachedApkFile(rel.effectiveReleaseNumber).delete() }
            }
            _appUpdatePanelState.update {
                it.copy(
                    downloadPhase = ApkDownloadPhase.Idle,
                    installPhase = ApkInstallPhase.Idle
                )
            }
            postSnackbar(strings.cacheClearedToast)
        }
    }

    fun showHint(message: String) {
        postSnackbar(message)
    }

    companion object {
        private const val TAG = "MenuHubVM"
        private const val STOP_TIMEOUT_MS = 5000L
        private const val INITIAL_POST_PAGE_SIZE = 10
    }
}
