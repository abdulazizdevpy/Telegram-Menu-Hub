package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PostAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import com.example.data.BotData
import com.example.data.BotTreeHelper
import com.example.data.IndexedButton
import com.example.ui.AppStrings
import com.example.ui.MenuHubViewModel
import com.example.ui.UiState
import com.example.ui.components.LoadingSkeletonList
import com.example.ui.components.PostCardItem
import com.example.ui.theme.AdminPurple
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusActiveGreen
import com.example.ui.theme.StatusStoppedAmber
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TelegramBlueBright

@Composable
fun MenuHubScreen(
    viewModel: MenuHubViewModel,
    strings: AppStrings,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val botDataState by viewModel.botDataState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val isAdmin by viewModel.isAdmin.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val adminStatsState by viewModel.adminStatsState.collectAsStateWithLifecycle()
    val currentPath by viewModel.currentPath.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val visiblePostCount by viewModel.visiblePostCount.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val resolvedMedia by viewModel.resolvedMedia.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showStatsScreen by remember { mutableStateOf(false) }
    var showAddButtonDialog by remember { mutableStateOf(false) }
    var showAddPostDialog by remember { mutableStateOf(false) }

    val showHiddenForAdmin = isAdmin && !prefs.previewAsUser

    // Dedicated Coil ImageLoader backed by our non-logging OkHttpClient
    val imageLoader = remember(context) {
        ImageLoader.Builder(context)
            .okHttpClient { viewModel.mediaService.streamingOkHttpClient }
            .crossfade(true)
            .build()
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    // Native Android Back gesture navigates up the menu tree without leaving the app
    BackHandler(enabled = showStatsScreen || currentPath.isNotEmpty()) {
        if (showStatsScreen) {
            showStatsScreen = false
        } else {
            viewModel.navigateUp()
        }
    }

    if (showStatsScreen && isAdmin) {
        AdminStatsScreen(
            statsState = adminStatsState,
            strings = strings,
            onBack = { showStatsScreen = false }
        )
        return
    }

    val botData = (botDataState as? UiState.Success)?.data

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TelegramHubTopBar(
                botData = botData,
                isAdmin = isAdmin,
                darkTheme = prefs.darkTheme,
                strings = strings,
                onLogoClick = { viewModel.navigateHome() },
                onToggleLanguage = { viewModel.toggleArabicLocale() },
                onToggleTheme = { viewModel.toggleDarkTheme() },
                onOpenStats = { showStatsScreen = true },
                onOpenAccount = { showAccountSheet = true }
            )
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
                // Non-blocking notice if BOT_TOKEN secret is not configured yet
                if (!viewModel.mediaService.hasValidBotToken()) {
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

                when (val state = botDataState) {
                    UiState.Loading -> LoadingSkeletonList()
                    is UiState.Error -> {
                        ErrorStateCard(
                            message = state.message,
                            strings = strings,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                    is UiState.Success -> {
                        val data = state.data
                        if (data == null || (data.mainPosts.isEmpty() && data.buttons.isEmpty())) {
                            EmptyBotMenuCard(
                                isAdmin = isAdmin,
                                strings = strings,
                                onInitBotData = { viewModel.initializeBotData() },
                                onAddButton = { showAddButtonDialog = true },
                                onAddPost = { showAddPostDialog = true },
                                modifier = Modifier.padding(16.dp)
                            )
                        } else {
                            // Search Bar
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { viewModel.updateSearchQuery(it) },
                                placeholder = {
                                    Text(
                                        text = strings.searchPlaceholder,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = strings.searchPlaceholder
                                    )
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = strings.close
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .testTag("search_buttons_input")
                            )

                            // Breadcrumb + Back navigation bar
                            if (currentPath.isNotEmpty() || searchQuery.isBlank()) {
                                BreadcrumbBar(
                                    data = data,
                                    currentPath = currentPath,
                                    strings = strings,
                                    onBack = { viewModel.navigateUp() },
                                    onSelectPath = { viewModel.navigateTo(it) }
                                )
                            }

                            // Admin quick toolbar (Edit in Bot + Add Button + Add Post)
                            if (showHiddenForAdmin) {
                                AdminActionStrip(
                                    editInBotUrl = viewModel.mediaService.buildEditInBotUrl(),
                                    strings = strings,
                                    onOpenBot = { url ->
                                        runCatching { uriHandler.openUri(url) }
                                    },
                                    onAddButton = { showAddButtonDialog = true },
                                    onAddPost = { showAddPostDialog = true }
                                )
                            }

                            // Main animated menu content (SPA-style transition without reload)
                            AnimatedContent(
                                targetState = Pair(currentPath, searchQuery.trim()),
                                transitionSpec = { fadeIn() togetherWith fadeOut() },
                                label = "menu_level_transition",
                                modifier = Modifier.weight(1f)
                            ) { (path, trimmedQuery) ->
                                if (trimmedQuery.isNotEmpty()) {
                                    val matches = remember(data, trimmedQuery, showHiddenForAdmin, strings.mainMenu) {
                                        BotTreeHelper.searchButtons(
                                            data = data,
                                            query = trimmedQuery,
                                            showHidden = showHiddenForAdmin,
                                            rootLabel = strings.mainMenu
                                        )
                                    }
                                    SearchResultsList(
                                        matches = matches,
                                        strings = strings,
                                        onSelectPath = { viewModel.navigateTo(it) }
                                    )
                                } else {
                                    val allPosts = remember(data, path) {
                                        BotTreeHelper.getPostsAtPath(data, path)
                                    }
                                    val visiblePosts = remember(allPosts, visiblePostCount) {
                                        allPosts.take(visiblePostCount)
                                    }
                                    val buttonRows = remember(data, path, showHiddenForAdmin) {
                                        BotTreeHelper.getButtonRowsAtPath(data, path, showHiddenForAdmin)
                                    }

                                    LazyColumn(
                                        contentPadding = PaddingValues(
                                            start = 16.dp,
                                            end = 16.dp,
                                            top = 8.dp,
                                            bottom = 28.dp
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        // Sequential Posts section
                                        if (visiblePosts.isNotEmpty()) {
                                            item(key = "posts_header") {
                                                SectionHeaderRow(
                                                    title = strings.postsSection,
                                                    count = allPosts.size
                                                )
                                            }
                                            itemsIndexed(
                                                items = visiblePosts,
                                                key = { idx, p -> "post_${path.joinToString("_")}_${idx}_${p.timestamp}_${p.fileId.orEmpty().take(8)}" }
                                            ) { idx, post ->
                                                // Infinite scroll trigger near the end of loaded posts
                                                if (idx == visiblePosts.lastIndex && visiblePosts.size < allPosts.size) {
                                                    LaunchedEffect(visiblePosts.size) {
                                                        viewModel.loadMorePosts()
                                                    }
                                                }
                                                PostCardItem(
                                                    post = post,
                                                    resolution = post.fileId?.let { resolvedMedia[it] },
                                                    downloadState = post.fileId?.let { downloadStates[it] },
                                                    mediaService = viewModel.mediaService,
                                                    imageLoader = imageLoader,
                                                    strings = strings,
                                                    onRequestResolve = { fid, verify ->
                                                        viewModel.ensureMediaResolved(fid, verify)
                                                    },
                                                    onRetryResolve = { fid ->
                                                        viewModel.retryMediaResolution(fid)
                                                    },
                                                    onPlayTracked = { viewModel.trackMediaPlay(it) },
                                                    onDownloadClick = {
                                                        viewModel.downloadMedia(context, it, strings)
                                                    }
                                                )
                                            }
                                            if (visiblePosts.size < allPosts.size) {
                                                item(key = "load_more_posts") {
                                                    OutlinedButton(
                                                        onClick = { viewModel.loadMorePosts() },
                                                        shape = RoundedCornerShape(14.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .testTag("load_more_posts_button")
                                                    ) {
                                                        Text("${strings.loadMorePosts} (${allPosts.size - visiblePosts.size})")
                                                    }
                                                }
                                            }
                                        }

                                        // Menu Buttons Grid respecting buttons_layout_user
                                        if (buttonRows.isNotEmpty()) {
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

                                        if (visiblePosts.isEmpty() && buttonRows.isEmpty()) {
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

    if (showAccountSheet) {
        AccountAndSettingsDialog(
            userEmail = viewModel.currentUserEmail,
            userDisplayName = userProfile?.displayName ?: viewModel.currentUserDisplayName,
            userProfile = userProfile,
            isAdmin = isAdmin,
            botActive = botData?.active ?: true,
            prefs = prefs,
            primaryAdminTelegramId = viewModel.mediaService.getPrimaryAdminTelegramId(),
            strings = strings,
            onToggleDarkTheme = { viewModel.toggleDarkTheme() },
            onToggleArabicLocale = { viewModel.toggleArabicLocale() },
            onTogglePreviewAsUser = { viewModel.togglePreviewAsUser() },
            onToggleBotState = { viewModel.toggleBotState() },
            onSaveTelegramLink = { tgId, username ->
                viewModel.saveTelegramIdentity(tgId, username)
            },
            onSignOut = {
                showAccountSheet = false
                onSignOut()
            },
            onDismiss = { showAccountSheet = false }
        )
    }

    if (showAddButtonDialog && isAdmin) {
        QuickAddButtonDialog(
            strings = strings,
            onConfirm = { name, hidden ->
                viewModel.addButtonAtCurrentPath(name, hidden)
                showAddButtonDialog = false
            },
            onDismiss = { showAddButtonDialog = false }
        )
    }

    if (showAddPostDialog && isAdmin) {
        QuickAddPostDialog(
            strings = strings,
            onConfirm = { content ->
                viewModel.addTextPostAtCurrentPath(content)
                showAddPostDialog = false
            },
            onDismiss = { showAddPostDialog = false }
        )
    }
}

@Composable
private fun TelegramHubTopBar(
    botData: BotData?,
    isAdmin: Boolean,
    darkTheme: Boolean,
    strings: AppStrings,
    onLogoClick: () -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenAccount: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onLogoClick() }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("home_logo_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(TelegramBlueBright, TelegramBlue))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = strings.appTitle,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = strings.appTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (botData != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (botData.active) StatusActiveGreen else StatusStoppedAmber)
                                )
                                Text(
                                    text = if (botData.active) strings.statusActive else strings.statusStopped,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onToggleLanguage,
                    modifier = Modifier.testTag("toggle_language_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Translate,
                        contentDescription = strings.languageToggle
                    )
                }

                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.testTag("toggle_theme_button")
                ) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = strings.darkMode
                    )
                }

                if (isAdmin) {
                    IconButton(
                        onClick = onOpenStats,
                        modifier = Modifier.testTag("admin_stats_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Analytics,
                            contentDescription = strings.adminStats,
                            tint = AdminPurple
                        )
                    }
                }

                IconButton(
                    onClick = onOpenAccount,
                    modifier = Modifier.testTag("account_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AccountCircle,
                        contentDescription = strings.accountTitle
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun BreadcrumbBar(
    data: BotData,
    currentPath: List<Int>,
    strings: AppStrings,
    onBack: () -> Unit,
    onSelectPath: (List<Int>) -> Unit
) {
    val breadcrumbs = remember(data, currentPath, strings.mainMenu) {
        BotTreeHelper.getBreadcrumbs(data, currentPath, strings.mainMenu)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (currentPath.isNotEmpty()) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("menu_back_button")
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
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = segment.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                        color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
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

        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = BotTreeHelper.formatPathUrl(currentPath),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun AdminActionStrip(
    editInBotUrl: String?,
    strings: AppStrings,
    onOpenBot: (String) -> Unit,
    onAddButton: () -> Unit,
    onAddPost: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = onAddButton,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.testTag("admin_add_button")
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.addQuickButton, style = MaterialTheme.typography.labelMedium)
        }
        FilledTonalButton(
            onClick = onAddPost,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.testTag("admin_add_post")
        ) {
            Icon(Icons.Filled.PostAdd, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.addQuickPost, style = MaterialTheme.typography.labelMedium)
        }
        if (editInBotUrl != null) {
            OutlinedButton(
                onClick = { onOpenBot(editInBotUrl) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("edit_in_bot_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(strings.editInBot, style = MaterialTheme.typography.labelMedium)
            }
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
    val hasChildren = button.subButtons.isNotEmpty()
    val postCount = button.posts.size

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (button.hidden) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (button.hidden) {
                AdminPurple.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            }
        ),
        tonalElevation = 1.dp,
        modifier = modifier.testTag("menu_btn_${indexedButton.fullPath.joinToString("_")}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (button.hidden) {
                Text(text = "👻", style = MaterialTheme.typography.titleMedium)
            } else if (hasChildren) {
                Icon(
                    imageVector = Icons.Filled.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = button.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = buildList {
                    if (hasChildren) add("📁 ${button.subButtons.size}")
                    if (postCount > 0) add("$postCount ${strings.itemsCountLabel}")
                    if (button.hidden) add(strings.hiddenBadge)
                }
                if (metaParts.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SearchResultsList(
    matches: List<com.example.data.SearchMatch>,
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

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items = matches, key = { "search_${it.path.joinToString("_")}" }) { match ->
            Surface(
                onClick = { onSelectPath(match.path) },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (match.button.hidden) {
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = strings.hiddenBadge,
                            tint = AdminPurple
                        )
                    } else if (match.button.subButtons.isNotEmpty()) {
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
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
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
    isAdmin: Boolean,
    strings: AppStrings,
    onInitBotData: () -> Unit,
    onAddButton: () -> Unit,
    onAddPost: () -> Unit,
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
            if (isAdmin) {
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = onInitBotData,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TelegramBlue,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("init_bot_data_button")
                ) {
                    Text(strings.initBotData)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onAddButton,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(strings.addQuickButton, maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = onAddPost,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(strings.addQuickPost, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorStateCard(
    message: String,
    strings: AppStrings,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = strings.appTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
