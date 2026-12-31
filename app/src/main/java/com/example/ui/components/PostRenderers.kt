package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.BotPost
import com.example.data.BotTreeHelper
import com.example.data.DownloadedMediaItem
import com.example.data.PostType
import com.example.media.MediaResolutionResult
import com.example.media.TelegramMediaService
import com.example.ui.AppStrings
import com.example.ui.DownloadProgressState
import com.example.ui.motion.LiquidHeartButton
import com.example.ui.motion.ShimmerSkeletonBox
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import com.example.ui.theme.MonoFontFamily

@Composable
fun PostCardItem(
    post: BotPost,
    resolution: MediaResolutionResult?,
    downloadState: DownloadProgressState?,
    mediaService: TelegramMediaService,
    imageLoader: ImageLoader,
    strings: AppStrings,
    onRequestResolve: (String, Boolean) -> Unit,
    onRetryResolve: (String) -> Unit,
    onPlayTracked: (BotPost) -> Unit,
    onDownloadClick: (BotPost) -> Unit,
    modifier: Modifier = Modifier,
    savedDownload: DownloadedMediaItem? = null,
    onCancelDownload: (BotPost) -> Unit = {},
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onCopyTitle: ((String) -> Unit)? = null
) {
    val fileId = post.fileId
    val localFileUri = savedDownload?.file?.takeIf { it.exists() && it.length() > 0L }?.let {
        Uri.fromFile(it).toString()
    }
    val isSavedInApp = localFileUri != null

    when (post.type) {
        PostType.TEXT -> TextPostCard(
            post = post,
            strings = strings,
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            modifier = modifier
        )
        PostType.PHOTO -> PhotoPostCard(
            post = post,
            resolution = resolution,
            imageLoader = imageLoader,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            modifier = modifier
        )
        PostType.VIDEO -> CloudVideoPlayerCard(
            post = post,
            resolution = resolution,
            downloadState = downloadState,
            mediaService = mediaService,
            imageLoader = imageLoader,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            onPlayTracked = { onPlayTracked(post) },
            onDownloadClick = { onDownloadClick(post) },
            modifier = modifier,
            localFileUri = localFileUri,
            isSavedInApp = isSavedInApp,
            onCancelDownload = { onCancelDownload(post) }
        )
        PostType.AUDIO -> CloudAudioPlayerCard(
            post = post,
            isVoice = false,
            resolution = resolution,
            downloadState = downloadState,
            mediaService = mediaService,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            onPlayTracked = { onPlayTracked(post) },
            onDownloadClick = { onDownloadClick(post) },
            modifier = modifier,
            localFileUri = localFileUri,
            isSavedInApp = isSavedInApp,
            onCancelDownload = { onCancelDownload(post) },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            onCopyTitle = onCopyTitle
        )
        PostType.VOICE -> CloudAudioPlayerCard(
            post = post,
            isVoice = true,
            resolution = resolution,
            downloadState = downloadState,
            mediaService = mediaService,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            onPlayTracked = { onPlayTracked(post) },
            onDownloadClick = { onDownloadClick(post) },
            modifier = modifier,
            localFileUri = localFileUri,
            isSavedInApp = isSavedInApp,
            onCancelDownload = { onCancelDownload(post) },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            onCopyTitle = onCopyTitle
        )
        PostType.DOCUMENT -> DocumentPostCard(
            post = post,
            downloadState = downloadState,
            isSavedInApp = isSavedInApp,
            strings = strings,
            onDownloadClick = { onDownloadClick(post) },
            onCancelDownload = { onCancelDownload(post) },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            modifier = modifier
        )
        PostType.STICKER -> StickerPostCard(
            post = post,
            resolution = resolution,
            mediaService = mediaService,
            imageLoader = imageLoader,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            modifier = modifier
        )
        PostType.ANIMATION -> CloudAnimationCard(
            post = post,
            resolution = resolution,
            mediaService = mediaService,
            strings = strings,
            onRequestResolve = { if (!fileId.isNullOrBlank()) onRequestResolve(fileId, false) },
            onRetryResolve = { if (!fileId.isNullOrBlank()) onRetryResolve(fileId) },
            modifier = modifier
        )
    }
}

@Composable
private fun TextPostCard(
    post: BotPost,
    strings: AppStrings,
    isFavorite: Boolean,
    onToggleFavorite: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .velocityTilt(maxDegrees = 3.5f),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            MarkdownText(
                markdown = post.content.orEmpty(),
                style = MaterialTheme.typography.bodyLarge
            )
            if (post.timestamp.isNotBlank() || onToggleFavorite != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (post.timestamp.isNotBlank()) formatTimestampLabel(post.timestamp) else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onToggleFavorite != null) {
                        LiquidHeartButton(
                            liked = isFavorite,
                            onToggle = onToggleFavorite,
                            likeContentDescription = strings.likeContentDesc,
                            unlikeContentDescription = strings.unlikeContentDesc
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoPostCard(
    post: BotPost,
    resolution: MediaResolutionResult?,
    imageLoader: ImageLoader,
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showLightbox by remember(post.fileId) { mutableStateOf(false) }

    LaunchedEffect(post.fileId) {
        onRequestResolve()
    }
    val imageUrl = (resolution as? MediaResolutionResult.Ready)?.streamUrl

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = imageUrl != null) { showLightbox = true }
                    .testTag("photo_post_${post.fileId.orEmpty().take(8)}"),
                contentAlignment = Alignment.Center
            ) {
                if (imageUrl != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(imageUrl)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = post.caption ?: "Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (resolution == null) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Filled.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }

            if (!post.caption.isNullOrBlank() || resolution !is MediaResolutionResult.Ready || onToggleFavorite != null) {
                Column(modifier = Modifier.padding(14.dp)) {
                    MediaErrorBannerIfNeeded(
                        resolution = resolution,
                        playerError = null,
                        strings = strings,
                        onRetry = onRetryResolve
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (!post.caption.isNullOrBlank()) {
                                MarkdownText(
                                    markdown = post.caption,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        if (onToggleFavorite != null) {
                            LiquidHeartButton(
                                liked = isFavorite,
                                onToggle = onToggleFavorite,
                                likeContentDescription = strings.likeContentDesc,
                                unlikeContentDescription = strings.unlikeContentDesc
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLightbox && imageUrl != null) {
        PhotoLightboxDialog(
            imageUrl = imageUrl,
            caption = post.caption,
            imageLoader = imageLoader,
            closeLabel = strings.close,
            onDismiss = { showLightbox = false }
        )
    }
}

@Composable
private fun PhotoLightboxDialog(
    imageUrl: String,
    caption: String?,
    imageLoader: ImageLoader,
    closeLabel: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                    }
                }
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(imageUrl).crossfade(true).build(),
                imageLoader = imageLoader,
                contentDescription = caption ?: "Fullscreen Photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(scaleX = scale, scaleY = scale)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = closeLabel,
                    tint = Color.White
                )
            }
            if (!caption.isNullOrBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    Text(
                        text = caption,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DocumentPostCard(
    post: BotPost,
    downloadState: DownloadProgressState?,
    isSavedInApp: Boolean,
    strings: AppStrings,
    onDownloadClick: () -> Unit,
    onCancelDownload: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val fileName = post.fileName?.takeIf { it.isNotBlank() } ?: strings.documentLabel
    val ext = fileName.substringAfterLast('.', "FILE").uppercase().take(4)
    val isDownloading = downloadState?.inProgress == true

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .velocityTilt(maxDegrees = 3.5f),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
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
                        text = fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = listOfNotNull(
                            BotTreeHelper.formatFileSize(post.fileSize).takeIf { it != "—" },
                            post.mimeType?.substringAfter('/')?.uppercase()
                        ).joinToString(" • ").ifBlank { strings.documentLabel },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (onToggleFavorite != null) {
                    LiquidHeartButton(
                        liked = isFavorite,
                        onToggle = onToggleFavorite,
                        likeContentDescription = strings.likeContentDesc,
                        unlikeContentDescription = strings.unlikeContentDesc
                    )
                }

                Button(
                    onClick = if (isDownloading) onCancelDownload else onDownloadClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDownloading) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primary,
                        contentColor = if (isDownloading) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .magneticPull(maxOffset = 4.dp)
                        .testTag("download_doc_${post.fileId.orEmpty().take(8)}")
                ) {
                    Icon(
                        imageVector = when {
                            isDownloading -> Icons.Outlined.Close
                            isSavedInApp -> Icons.Filled.DownloadDone
                            else -> Icons.Filled.Download
                        },
                        contentDescription = when {
                            isDownloading -> strings.cancelDownload
                            isSavedInApp -> strings.savedInAppBadge
                            else -> strings.download
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            isDownloading -> strings.cancelShort
                            isSavedInApp -> strings.savedInAppBadge
                            else -> strings.download
                        },
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            DownloadProgressBarSection(
                downloadState = downloadState,
                strings = strings,
                onCancelDownload = onCancelDownload
            )

            if (!post.caption.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                MarkdownText(
                    markdown = post.caption,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun StickerPostCard(
    post: BotPost,
    resolution: MediaResolutionResult?,
    mediaService: TelegramMediaService,
    imageLoader: ImageLoader,
    strings: AppStrings,
    onRequestResolve: () -> Unit,
    onRetryResolve: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(post.fileId) {
        onRequestResolve()
    }
    val ready = resolution as? MediaResolutionResult.Ready
    val isWebm = ready?.filePath?.endsWith(".webm", ignoreCase = true) == true

    if (isWebm) {
        CloudAnimationCard(
            post = post,
            resolution = resolution,
            mediaService = mediaService,
            strings = strings,
            onRequestResolve = onRequestResolve,
            onRetryResolve = onRetryResolve,
            modifier = modifier
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
            modifier = Modifier.size(164.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                if (ready != null && !ready.filePath.endsWith(".tgs", ignoreCase = true)) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(ready.streamUrl)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = post.emoji ?: strings.stickerLabel,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp)
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = post.emoji?.takeIf { it.isNotBlank() } ?: "✨",
                            fontSize = 54.sp
                        )
                        Text(
                            text = strings.stickerLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LoadingSkeletonList(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("loading_skeleton_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ShimmerSkeletonBox(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
        )
        ShimmerSkeletonBox(
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth(0.56f)
                .height(20.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerSkeletonBox(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            )
            ShimmerSkeletonBox(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerSkeletonBox(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            )
            ShimmerSkeletonBox(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            )
        }
        ShimmerSkeletonBox(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
        )
    }
}

private fun formatTimestampLabel(iso: String): String =
    iso.replace('T', ' ').substringBefore('.').removeSuffix("Z").take(16)
