package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.example.data.BotTreeHelper
import com.example.data.DownloadedMediaItem
import com.example.data.PostType
import com.example.media.TelegramMediaService
import com.example.ui.AppStrings
import com.example.ui.components.CloudAudioPlayerCard
import com.example.ui.components.CloudVideoPlayerCard
import com.example.ui.motion.GlidingPillTabBar
import com.example.ui.motion.GlidingTabItem
import com.example.ui.motion.HoldToConfirmIconButton
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import com.example.ui.theme.MonoFontFamily

@Composable
fun InAppDownloadsTopBar(
    downloadsCount: Int,
    totalBytes: Long,
    strings: AppStrings,
    onBack: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .magneticPull(maxOffset = 4.dp)
                        .testTag("downloads_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back
                    )
                }
                Text(
                    text = strings.downloadsTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (downloadsCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        val sizeText = if (totalBytes > 0L) {
                            "$downloadsCount • ${BotTreeHelper.formatFileSize(totalBytes)}"
                        } else {
                            downloadsCount.toString()
                        }
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
fun InAppDownloadsContent(
    downloads: List<DownloadedMediaItem>,
    mediaService: TelegramMediaService,
    imageLoader: ImageLoader,
    strings: AppStrings,
    onBack: () -> Unit,
    onDeleteItem: (DownloadedMediaItem) -> Unit,
    onAudioPlayTriggered: () -> Unit = {},
    onDeleteHint: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    if (downloads.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Filled.DownloadForOffline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = strings.downloadsEmptyTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = strings.downloadsEmptyBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val audioCount = remember(downloads) {
        downloads.count { it.postType == PostType.AUDIO || it.postType == PostType.VOICE }
    }
    val otherCount = remember(downloads, audioCount) { downloads.size - audioCount }
    val tabs = remember(downloads.size, audioCount, otherCount, strings) {
        listOf(
            GlidingTabItem("all", strings.tabAll, downloads.size),
            GlidingTabItem("audio", strings.tabAudio, audioCount),
            GlidingTabItem("other", strings.tabOther, otherCount)
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        GlidingPillTabBar(
            tabs = tabs,
            selectedIndex = selectedTab,
            onSelectTab = { selectedTab = it },
            testTagPrefix = "downloads_tab",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )

        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "downloads_tab_filter",
            modifier = Modifier.weight(1f)
        ) { activeTab ->
            val filteredDownloads = remember(downloads, activeTab) {
                when (activeTab) {
                    1 -> downloads.filter { it.postType == PostType.AUDIO || it.postType == PostType.VOICE }
                    2 -> downloads.filter { it.postType != PostType.AUDIO && it.postType != PostType.VOICE }
                    else -> downloads
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("in_app_downloads_list")
            ) {
                items(items = filteredDownloads, key = { "saved_${it.fileId}" }) { item ->
                    val localUri = remember(item.localPath) { Uri.fromFile(item.file).toString() }
                    val post = remember(item) { item.toBotPost() }

                    when (item.postType) {
                        PostType.AUDIO, PostType.VOICE -> {
                            CloudAudioPlayerCard(
                                post = post,
                                isVoice = item.postType == PostType.VOICE,
                                resolution = null,
                                downloadState = null,
                                mediaService = mediaService,
                                strings = strings,
                                onRequestResolve = {},
                                onRetryResolve = {},
                                onPlayTracked = onAudioPlayTriggered,
                                onDownloadClick = {},
                                localFileUri = localUri,
                                isSavedInApp = true,
                                onDeleteClick = { onDeleteItem(item) },
                                onDeleteHint = onDeleteHint
                            )
                        }
                        PostType.VIDEO -> {
                            CloudVideoPlayerCard(
                                post = post,
                                resolution = null,
                                downloadState = null,
                                mediaService = mediaService,
                                imageLoader = imageLoader,
                                strings = strings,
                                onRequestResolve = {},
                                onRetryResolve = {},
                                onPlayTracked = {},
                                onDownloadClick = {},
                                localFileUri = localUri,
                                isSavedInApp = true,
                                onDeleteClick = { onDeleteItem(item) },
                                onDeleteHint = onDeleteHint
                            )
                        }
                        else -> {
                            SavedDocumentCard(
                                item = item,
                                strings = strings,
                                onDeleteClick = { onDeleteItem(item) },
                                onDeleteHint = onDeleteHint
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedDocumentCard(
    item: DownloadedMediaItem,
    strings: AppStrings,
    onDeleteClick: () -> Unit,
    onDeleteHint: (() -> Unit)? = null
) {
    val ext = item.localFileName.substringAfterLast('.', "FILE").uppercase().take(4)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .velocityTilt(maxDegrees = 3.5f),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = ext,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 9.sp
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.numberedTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!item.performer.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.performer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = listOfNotNull(
                        BotTreeHelper.formatFileSize(item.fileSize).takeIf { it != "—" },
                        strings.savedInAppBadge
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HoldToConfirmIconButton(
                icon = Icons.Outlined.Delete,
                contentDescription = strings.deleteDownload,
                onConfirmed = onDeleteClick,
                onShortTapHint = onDeleteHint,
                modifier = Modifier.testTag("delete_download_${item.fileId.take(8)}")
            )
        }
    }
}
