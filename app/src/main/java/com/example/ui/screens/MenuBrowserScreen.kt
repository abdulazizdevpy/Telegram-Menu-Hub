package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import com.example.BuildConfig
import com.example.data.AppSignatureHelper
import com.example.data.AppUpdateInfo
import com.example.data.BotData
import com.example.data.BotPost
import com.example.data.BotTreeHelper
import com.example.data.IndexedButton
import com.example.data.SearchMatch
import com.example.ui.AppStrings
import com.example.ui.MenuHubViewModel
import com.example.ui.UiState
import com.example.ui.components.LoadingSkeletonList
import com.example.ui.components.PostCardItem
import com.example.ui.motion.GlidingPillTabBar
import com.example.ui.motion.GlidingTabItem
import com.example.ui.motion.LocalReduceMotion
import com.example.ui.motion.MotionSpecs
import com.example.ui.motion.SkeletonHandoffContainer
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import com.example.ui.theme.MonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuHubScreen(
    viewModel: MenuHubViewModel,
    strings: AppStrings
) {
    val context = LocalContext.current

    val botDataState by viewModel.botDataState.collectAsStateWithLifecycle()
    val currentPath by viewModel.currentPath.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val visiblePostCount by viewModel.visiblePostCount.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val savedDownloads by viewModel.savedDownloads.collectAsStateWithLifecycle()
    val savedDownloadsByFileId by viewModel.savedDownloadsByFileId.collectAsStateWithLifecycle()
    val resolvedMedia by viewModel.resolvedMedia.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val updateDownloadFailedRelease by viewModel.updateDownloadFailedRelease.collectAsStateWithLifecycle()
    val updateDownloadStartedRelease by viewModel.updateDownloadStartedRelease.collectAsStateWithLifecycle()
    val appUpdatePanelState by viewModel.appUpdatePanelState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var isSearchExpanded by remember { mutableStateOf(false) }
    var showDownloadsScreen by remember { mutableStateOf(false) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    var notificationPermissionPrompted by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Playback continues seamlessly regardless of notification permission result
    }

    val ensureNotificationPermissionIfNeeded = remember(context) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermissionPrompted) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionPrompted = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    // Dedicated Coil ImageLoader backed by our non-logging OkHttpClient
    val imageLoader = remember(context) {
        ImageLoader.Builder(context)
            .okHttpClient { viewModel.mediaService.streamingOkHttpClient }
            .crossfade(true)
            .build()
    }

    LaunchedEffect(snackbarMessage?.id) {
        snackbarMessage?.let { notice ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(notice.message)
            viewModel.consumeSnackbar()
        }
    }

    val botData = (botDataState as? UiState.Success)?.data
    val hasContent = botData != null && (botData.mainPosts.isNotEmpty() || botData.buttons.any { !it.hidden })
    val totalSavedBytes = remember(savedDownloads) { savedDownloads.sumOf { it.fileSize } }
    val installedSigningSha256 = remember(context) {
        AppSignatureHelper.getInstalledSigningSha256(context)
    }
    val installedLastUpdateTimeMs = remember(context) {
        AppSignatureHelper.getInstalledLastUpdateTimeMs(context)
    }

    val hasAvailableUpdateBadge = remember(botData?.appUpdate, preferences.lastAcknowledgedRelease, installedLastUpdateTimeMs, installedSigningSha256) {
        val remote = botData?.appUpdate
        remote != null &&
            remote.shouldNotifyUser(
                handledOrDismissedRelease = preferences.lastAcknowledgedRelease,
                installedLastUpdateTimeMs = installedLastUpdateTimeMs
            ) &&
            remote.isSignatureCompatible(installedSigningSha256)
    }

    // Sync Settings screen with live Firestore release info when opened
    LaunchedEffect(showSettingsScreen, botData?.appUpdate) {
        if (showSettingsScreen) {
            viewModel.syncSettingsWithCurrentBotUpdate(
                remoteUpdate = botData?.appUpdate,
                installedSigningSha256 = installedSigningSha256,
                installedLastUpdateTimeMs = installedLastUpdateTimeMs
            )
        }
    }

    // Validate restored/active path against live Firestore data (gracefully steps up if a submenu was removed)
    LaunchedEffect(botData, currentPath) {
        if (botData != null && currentPath.isNotEmpty()) {
            viewModel.reconcilePathWithBotData(botData)
        }
    }

    // Native Android Back gesture closes settings/downloads/search first, then steps back through saved menu stages
    BackHandler(enabled = showSettingsScreen || showDownloadsScreen || isSearchExpanded || currentPath.isNotEmpty()) {
        when {
            showSettingsScreen -> showSettingsScreen = false
            showDownloadsScreen -> showDownloadsScreen = false
            isSearchExpanded -> {
                isSearchExpanded = false
                viewModel.updateSearchQuery("")
            }
            else -> viewModel.navigateUp()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (showSettingsScreen) {
                SettingsTopBar(
                    strings = strings,
                    onBack = { showSettingsScreen = false }
                )
            } else if (showDownloadsScreen) {
                InAppDownloadsTopBar(
                    downloadsCount = savedDownloads.size,
                    totalBytes = totalSavedBytes,
                    strings = strings,
                    onBack = { showDownloadsScreen = false }
                )
            } else if (hasContent && botData != null) {
                CompactNavigationHeader(
                    data = botData,
                    currentPath = currentPath,
                    isSearchExpanded = isSearchExpanded,
                    searchQuery = searchQuery,
                    downloadsCount = savedDownloads.size,
                    hasUpdateBadge = hasAvailableUpdateBadge,
                    strings = strings,
                    onBack = { viewModel.navigateUp() },
                    onSelectPath = { viewModel.navigateTo(it) },
                    onOpenSettings = {
                        isSearchExpanded = false
                        showSettingsScreen = true
                    },
                    onOpenDownloads = {
                        isSearchExpanded = false
                        showDownloadsScreen = true
                    },
                    onOpenSearch = { isSearchExpanded = true },
                    onCloseSearch = {
                        isSearchExpanded = false
                        viewModel.updateSearchQuery("")
                    },
                    onSearchQueryChange = { viewModel.updateSearchQuery(it) }
                )
            } else {
                // Offline / empty fallback bar with settings + saved downloads shortcuts
                OfflineDownloadsShortcutBar(
                    downloadsCount = savedDownloads.size,
                    hasUpdateBadge = hasAvailableUpdateBadge,
                    strings = strings,
                    onOpenSettings = { showSettingsScreen = true },
                    onOpenDownloads = { showDownloadsScreen = true }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
            ) {
                val remoteUpdate = botData?.appUpdate
                val releaseNum = remoteUpdate?.effectiveReleaseNumber ?: 0
                val isRetryOrSessionBanner = remoteUpdate != null && (
                    updateDownloadFailedRelease == releaseNum ||
                        updateDownloadStartedRelease == releaseNum
                    )
                val shouldShowUpdateBanner = remoteUpdate != null &&
                    !showDownloadsScreen &&
                    !showSettingsScreen &&
                    (
                        remoteUpdate.shouldNotifyUser(
                            handledOrDismissedRelease = preferences.lastAcknowledgedRelease,
                            installedLastUpdateTimeMs = installedLastUpdateTimeMs
                        ) || isRetryOrSessionBanner
                    )

                if (shouldShowUpdateBanner && remoteUpdate != null) {
                    val signatureCompatible = remember(remoteUpdate.signingSha256, installedSigningSha256) {
                        remoteUpdate.isSignatureCompatible(installedSigningSha256)
                    }
                    val isDownloadFailed = updateDownloadFailedRelease == releaseNum
                    val isDownloadStarted = updateDownloadStartedRelease == releaseNum
                    AppUpdateBannerCard(
                        updateInfo = remoteUpdate,
                        signatureCompatible = signatureCompatible,
                        isDownloadFailed = isDownloadFailed,
                        isDownloadStarted = isDownloadStarted,
                        strings = strings,
                        onUpdateClick = {
                            if (signatureCompatible) {
                                isSearchExpanded = false
                                showSettingsScreen = true
                            }
                        },
                        onDismissClick = {
                            viewModel.dismissAppUpdate(releaseNum)
                        }
                    )
                }
                // Non-blocking notice if BOT_TOKEN secret is not configured yet
                if (!showSettingsScreen && !viewModel.mediaService.hasValidBotToken()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = strings.botTokenMissingBanner,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                if (showSettingsScreen) {
                    SettingsScreenContent(
                        state = appUpdatePanelState,
                        installedSigningSha256 = installedSigningSha256,
                        strings = strings,
                        onCheckForUpdate = {
                            viewModel.checkForAppUpdate(
                                strings = strings,
                                installedSigningSha256 = installedSigningSha256,
                                installedLastUpdateTimeMs = installedLastUpdateTimeMs
                            )
                        },
                        onDownloadUpdate = {
                            viewModel.startApkUpdateDownload(strings)
                        },
                        onCancelDownload = {
                            viewModel.cancelApkUpdateDownload()
                        },
                        onApplyUpdate = {
                            viewModel.applyDownloadedAppUpdate(context)
                        },
                        onOpenInstallPermission = {
                            viewModel.openInstallUnknownAppsPermission(context)
                        },
                        reduceMotionEnabled = preferences.reduceMotion,
                        hapticFeedbackEnabled = preferences.hapticFeedback,
                        onToggleReduceMotion = { viewModel.setReduceMotion(it) },
                        onToggleHapticFeedback = { viewModel.setHapticFeedback(it) },
                        onClearCachedUpdate = { viewModel.clearCachedUpdateApk(strings) },
                        onShortHoldHint = { viewModel.showHint(strings.holdToClearCacheButton) },
                        modifier = Modifier.weight(1f)
                    )
                } else if (showDownloadsScreen) {
                    InAppDownloadsContent(
                        downloads = savedDownloads,
                        mediaService = viewModel.mediaService,
                        imageLoader = imageLoader,
                        strings = strings,
                        onBack = { showDownloadsScreen = false },
                        onDeleteItem = { item ->
                            viewModel.deleteDownloadedMedia(item.fileId, strings)
                        },
                        onAudioPlayTriggered = ensureNotificationPermissionIfNeeded,
                        onDeleteHint = { viewModel.showHint(strings.holdToDeleteHint) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = {
                            viewModel.refreshMenuAndCheckUpdate(
                                strings = strings,
                                installedSigningSha256 = installedSigningSha256,
                                installedLastUpdateTimeMs = installedLastUpdateTimeMs
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("menu_pull_to_refresh")
                    ) {
                        // #5 Skeleton Handoff: seamless crossfade + subtle scale & lift into live content
                        SkeletonHandoffContainer(
                            isLoading = botDataState is UiState.Loading,
                            contentKey = botDataState,
                            modifier = Modifier.fillMaxSize(),
                            skeletonContent = { LoadingSkeletonList() }
                        ) { state ->
                            when (state) {
                                UiState.Loading -> LoadingSkeletonList()
                                is UiState.Error -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        ErrorStateCard(
                                            message = state.message,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                                is UiState.Success -> {
                                val data = state.data
                                if (data == null || (data.mainPosts.isEmpty() && data.buttons.none { !it.hidden })) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        EmptyBotMenuCard(
                                            strings = strings,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                } else {
                                    // Main animated menu content (SPA-style transition without reload)
                                    AnimatedContent(
                                        targetState = Pair(currentPath, if (isSearchExpanded) searchQuery.trim() else ""),
                                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                                        label = "menu_level_transition",
                                        modifier = Modifier.fillMaxSize()
                                    ) { (path, trimmedQuery) ->
                                if (trimmedQuery.isNotEmpty()) {
                                    val matches = remember(data, trimmedQuery, strings.mainMenu) {
                                        BotTreeHelper.searchButtons(
                                            data = data,
                                            query = trimmedQuery,
                                            showHidden = false,
                                            rootLabel = strings.mainMenu
                                        )
                                    }
                                    SearchResultsList(
                                        matches = matches,
                                        strings = strings,
                                        onSelectPath = {
                                            isSearchExpanded = false
                                            viewModel.navigateTo(it)
                                        }
                                    )
                                } else {
                                    val allPosts = remember(data, path) {
                                        BotTreeHelper.getPostsAtPath(data, path)
                                    }
                                    var selectedContentTab by rememberSaveable(path) { mutableIntStateOf(0) }
                                    val favoriteKeys = preferences.favoritePostKeys
                                    val favoritePosts = remember(allPosts, favoriteKeys, path) {
                                        allPosts.filterIndexed { idx, post ->
                                            buildFavoritePostKey(path, idx, post) in favoriteKeys
                                        }
                                    }
                                    val activePosts = if (selectedContentTab == 1) favoritePosts else allPosts
                                    val visiblePosts = remember(activePosts, visiblePostCount) {
                                        activePosts.take(visiblePostCount)
                                    }
                                    val buttonRows = remember(data, path) {
                                        BotTreeHelper.getButtonRowsAtPath(
                                            data = data,
                                            path = path,
                                            showHidden = false
                                        )
                                    }

                                    LazyColumn(
                                        contentPadding = PaddingValues(
                                            start = 16.dp,
                                            end = 16.dp,
                                            top = 10.dp,
                                            bottom = 28.dp
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        // #4 Tab Pill Glide for switching All / Favorites when posts exist
                                        if (allPosts.isNotEmpty()) {
                                            item(key = "posts_filter_tabs") {
                                                GlidingPillTabBar(
                                                    tabs = listOf(
                                                        GlidingTabItem("all", strings.tabAll, allPosts.size),
                                                        GlidingTabItem("favorites", strings.tabFavorites, favoritePosts.size)
                                                    ),
                                                    selectedIndex = selectedContentTab,
                                                    onSelectTab = { selectedContentTab = it },
                                                    testTagPrefix = "menu_content_tab"
                                                )
                                            }
                                        }

                                        // Sequential Posts section
                                        if (selectedContentTab == 1 && favoritePosts.isEmpty() && allPosts.isNotEmpty()) {
                                            item(key = "favorites_empty_state") {
                                                Surface(
                                                    shape = RoundedCornerShape(18.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                                    ),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("favorites_empty_card")
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(20.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = strings.favoritesEmptyTitle,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            textAlign = TextAlign.Center
                                                        )
                                                        Text(
                                                            text = strings.favoritesEmptyBody,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            textAlign = TextAlign.Center
                                                        )
                                                    }
                                                }
                                            }
                                        } else if (visiblePosts.isNotEmpty()) {
                                            item(key = "posts_header") {
                                                SectionHeaderRow(
                                                    title = if (selectedContentTab == 1) strings.tabFavorites else strings.postsSection,
                                                    count = activePosts.size
                                                )
                                            }
                                            itemsIndexed(
                                                items = visiblePosts,
                                                key = { idx, p -> "post_${selectedContentTab}_${path.joinToString("_")}_${idx}_${p.timestamp}_${p.fileId.orEmpty().take(8)}" }
                                            ) { idx, post ->
                                                if (idx == visiblePosts.lastIndex && visiblePosts.size < activePosts.size) {
                                                    LaunchedEffect(visiblePosts.size) {
                                                        viewModel.loadMorePosts()
                                                    }
                                                }
                                                val originalIdx = remember(allPosts, post) { allPosts.indexOf(post).coerceAtLeast(idx) }
                                                val favKey = remember(path, originalIdx, post) {
                                                    buildFavoritePostKey(path, originalIdx, post)
                                                }
                                                PostCardItem(
                                                    post = post,
                                                    resolution = post.fileId?.let { resolvedMedia[it] },
                                                    downloadState = post.fileId?.let { downloadStates[it] },
                                                    savedDownload = post.fileId?.let { savedDownloadsByFileId[it] },
                                                    mediaService = viewModel.mediaService,
                                                    imageLoader = imageLoader,
                                                    strings = strings,
                                                    onRequestResolve = { fid, verify ->
                                                        viewModel.ensureMediaResolved(fid, verify)
                                                    },
                                                    onRetryResolve = { fid ->
                                                        viewModel.retryMediaResolution(fid)
                                                    },
                                                    onPlayTracked = {
                                                        ensureNotificationPermissionIfNeeded()
                                                    },
                                                    onDownloadClick = {
                                                        viewModel.downloadMedia(context, it, strings)
                                                    },
                                                    onCancelDownload = { postToCancel ->
                                                        postToCancel.fileId?.let { fid ->
                                                            viewModel.cancelDownload(fid, strings)
                                                        }
                                                    },
                                                    isFavorite = favKey in favoriteKeys,
                                                    onToggleFavorite = {
                                                        viewModel.toggleFavoritePost(favKey, strings)
                                                    },
                                                    onCopyTitle = { titleText ->
                                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                                        cm?.setPrimaryClip(ClipData.newPlainText("title", titleText))
                                                        viewModel.showHint(strings.copiedToast)
                                                    }
                                                )
                                            }
                                            if (visiblePosts.size < activePosts.size) {
                                                item(key = "load_more_posts") {
                                                    OutlinedButton(
                                                        onClick = { viewModel.loadMorePosts() },
                                                        shape = RoundedCornerShape(14.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .magneticPull(maxOffset = 4.dp)
                                                            .testTag("load_more_posts_button")
                                                    ) {
                                                        Text("${strings.loadMorePosts} (${activePosts.size - visiblePosts.size})")
                                                    }
                                                }
                                            }
                                        }

                                        // Menu Buttons Grid respecting buttons_layout_user
                                        if (buttonRows.isNotEmpty() && selectedContentTab == 0) {
                                            item(key = "menu_header") {
                                                if (visiblePosts.isNotEmpty()) {
                                                    Spacer(Modifier.height(4.dp))
                                                }
                                                SectionHeaderRow(
                                                    title = strings.menuSection,
                                                    count = buttonRows.sumOf { it.size }
                                                )
                                            }
                                            itemsIndexed(
                                                items = buttonRows,
                                                key = { rowIdx, row ->
                                                    "row_${path.joinToString("_")}_${rowIdx}_${row.joinToString("_") { it.originalIndex.toString() }}"
                                                }
                                            ) { _, rowButtons ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    rowButtons.forEach { indexedBtn ->
                                                        MenuGridButtonCard(
                                                            indexedButton = indexedBtn,
                                                            strings = strings,
                                                            onClick = {
                                                                viewModel.navigateTo(indexedBtn.fullPath)
                                                            },
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        if (visiblePosts.isEmpty() && buttonRows.isEmpty() && selectedContentTab == 0) {
                                            item(key = "empty_submenu") {
                                                Surface(
                                                    shape = RoundedCornerShape(18.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(24.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally
                                                    ) {
                                                        Text(
                                                            text = strings.emptyMenuTitle,
                                                            style = MaterialTheme.typography.titleMedium,
                                                            textAlign = TextAlign.Center
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppUpdateBannerCard(
    updateInfo: AppUpdateInfo,
    signatureCompatible: Boolean,
    isDownloadFailed: Boolean,
    isDownloadStarted: Boolean,
    strings: AppStrings,
    onUpdateClick: () -> Unit,
    onDismissClick: () -> Unit
) {
    val isErrorState = !signatureCompatible || isDownloadFailed
    val containerColor = if (isErrorState) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isErrorState) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    val releaseLabel = buildString {
        append(updateInfo.effectiveTitle.ifBlank { "Update ${updateInfo.effectiveReleaseNumber}" })
        if (updateInfo.effectiveTag.isNotBlank() && !contains(updateInfo.effectiveTag, ignoreCase = true)) {
            append(" • ")
            append(updateInfo.effectiveTag)
        }
    }

    val subtitleText = when {
        !signatureCompatible -> strings.appUpdateSignatureMismatch
        isDownloadFailed -> strings.appUpdateDownloadFailed
        isDownloadStarted -> strings.appUpdateDownloadStarted
        else -> updateInfo.releaseNotes
    }

    val actionLabel = if (isDownloadFailed || isDownloadStarted) {
        strings.retry
    } else {
        strings.appUpdateAction
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("app_update_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.SystemUpdate,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${strings.appUpdateAvailableTitle} ($releaseLabel)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitleText.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor.copy(alpha = 0.88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismissClick,
                    modifier = Modifier.testTag("app_update_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.appUpdateDismiss,
                        tint = contentColor
                    )
                }
            }
            if (signatureCompatible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onUpdateClick,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .magneticPull(maxOffset = 4.dp)
                            .testTag("app_update_button")
                    ) {
                        Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineDownloadsShortcutBar(
    downloadsCount: Int,
    hasUpdateBadge: Boolean,
    strings: AppStrings,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("offline_open_settings_button")
                ) {
                    if (hasUpdateBadge) {
                        BadgedBox(badge = { Badge() }) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = strings.settingsTitle,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = strings.settingsTitle,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(strings.settingsTitle)
                }
                if (downloadsCount > 0) {
                    TextButton(
                        onClick = onOpenDownloads,
                        modifier = Modifier.testTag("offline_open_downloads_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DownloadForOffline,
                            contentDescription = strings.downloadsTitle,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("${strings.downloadsTitle} ($downloadsCount)")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
internal fun CompactNavigationHeader(
    data: BotData,
    currentPath: List<Int>,
    isSearchExpanded: Boolean,
    searchQuery: String,
    downloadsCount: Int,
    hasUpdateBadge: Boolean,
    strings: AppStrings,
    onBack: () -> Unit,
    onSelectPath: (List<Int>) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit
) {
    val breadcrumbs = remember(data, currentPath, strings.mainMenu) {
        BotTreeHelper.getBreadcrumbs(data, currentPath, strings.mainMenu)
    }
    val focusRequester = remember { FocusRequester() }
    val reduceMotion = LocalReduceMotion.current

    // #8 Search Expand: smooth animated expansion progress driving capsule width & icon glide
    val searchExpandProgress by animateFloatAsState(
        targetValue = if (isSearchExpanded) 1f else 0f,
        animationSpec = if (reduceMotion) tween(80) else MotionSpecs.snappySpring(),
        label = "search_expand_progress"
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                    } else if (targetState) {
                        (expandHorizontally(
                            expandFrom = Alignment.End,
                            animationSpec = MotionSpecs.snappySpring()
                        ) + fadeIn(tween(200, easing = FastOutSlowInEasing)))
                            .togetherWith(fadeOut(tween(130)))
                    } else {
                        fadeIn(tween(200))
                            .togetherWith(
                                shrinkHorizontally(
                                    shrinkTowards = Alignment.End,
                                    animationSpec = MotionSpecs.snappySpring()
                                ) + fadeOut(tween(150))
                            )
                    }
                },
                label = "search_bar_toggle"
            ) { expanded ->
                if (expanded) {
                    LaunchedEffect(Unit) {
                        runCatching { focusRequester.requestFocus() }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    text = strings.searchPlaceholder,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = strings.searchPlaceholder,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.graphicsLayer {
                                        val s = 0.85f + (0.15f * searchExpandProgress)
                                        scaleX = s
                                        scaleY = s
                                    }
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = onCloseSearch,
                                    modifier = Modifier
                                        .magneticPull(maxOffset = 3.dp)
                                        .testTag("close_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = strings.close
                                    )
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.32f + 0.68f * searchExpandProgress.coerceIn(0f, 1f))
                                .focusRequester(focusRequester)
                                .testTag("search_buttons_input")
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentPath.isNotEmpty()) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .magneticPull(maxOffset = 4.dp)
                                    .testTag("menu_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = strings.back
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            breadcrumbs.forEachIndexed { idx, segment ->
                                val isLast = idx == breadcrumbs.lastIndex
                                TextButton(
                                    onClick = { onSelectPath(segment.path) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    if (idx == 0) {
                                        Icon(
                                            imageVector = Icons.Filled.Home,
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = segment.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isLast) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isLast) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .magneticPull(maxOffset = 4.dp)
                                .testTag("open_settings_button")
                        ) {
                            if (hasUpdateBadge) {
                                BadgedBox(badge = { Badge() }) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = strings.settingsTitle
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = strings.settingsTitle
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenDownloads,
                            modifier = Modifier
                                .magneticPull(maxOffset = 4.dp)
                                .testTag("open_downloads_button")
                        ) {
                            if (downloadsCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(
                                                text = if (downloadsCount > 99) "99+" else downloadsCount.toString()
                                            )
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DownloadForOffline,
                                        contentDescription = strings.downloadsTitle
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.DownloadForOffline,
                                    contentDescription = strings.downloadsTitle
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenSearch,
                            modifier = Modifier
                                .magneticPull(maxOffset = 4.dp)
                                .testTag("open_search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = strings.searchPlaceholder
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun MenuGridButtonCard(
    indexedButton: IndexedButton,
    strings: AppStrings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val button = indexedButton.button
    val hasChildren = remember(button.subButtons) { button.subButtons.any { !it.hidden } }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        ),
        tonalElevation = 1.dp,
        modifier = modifier
            .velocityTilt(maxDegrees = 5f)
            .testTag("menu_btn_${indexedButton.fullPath.joinToString("_")}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (hasChildren) {
                Icon(
                    imageVector = Icons.Filled.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Text(
                text = button.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SearchResultsList(
    matches: List<SearchMatch>,
    strings: AppStrings,
    onSelectPath: (List<Int>) -> Unit
) {
    if (matches.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = strings.emptySearch,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    val reduceMotion = LocalReduceMotion.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list")
    ) {
        itemsIndexed(items = matches, key = { _, m -> "search_${m.path.joinToString("_")}" }) { idx, match ->
            var revealed by remember(match.path) { mutableStateOf(reduceMotion) }
            LaunchedEffect(match.path) { revealed = true }
            AnimatedVisibility(
                visible = revealed,
                enter = if (reduceMotion) {
                    fadeIn(tween(60))
                } else {
                    val delayMs = (idx.coerceAtMost(6) * 28)
                    fadeIn(tween(220, delayMillis = delayMs, easing = FastOutSlowInEasing)) +
                        slideInVertically(
                            initialOffsetY = { it / 3 },
                            animationSpec = tween(240, delayMillis = delayMs, easing = FastOutSlowInEasing)
                        )
                }
            ) {
                Surface(
                    onClick = { onSelectPath(match.path) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .velocityTilt(maxDegrees = 4f)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (match.button.subButtons.any { !it.hidden }) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = match.button.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = match.breadcrumbLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildFavoritePostKey(path: List<Int>, index: Int, post: BotPost): String {
    val fileId = post.fileId?.trim().orEmpty()
    if (fileId.isNotEmpty()) return "file:$fileId"
    return "post:${path.joinToString("_")}:$index:${post.timestamp}:${post.content.orEmpty().hashCode()}"
}

@Composable
private fun SectionHeaderRow(title: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun EmptyBotMenuCard(
    strings: AppStrings,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = strings.emptyMenuTitle,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = strings.emptyMenuBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ErrorStateCard(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
