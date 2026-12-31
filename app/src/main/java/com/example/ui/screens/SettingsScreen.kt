package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.TouchApp
import com.example.BuildConfig
import com.example.data.BotTreeHelper
import com.example.ui.ApkDownloadPhase
import com.example.ui.ApkInstallPhase
import com.example.ui.AppStrings
import com.example.ui.AppUpdatePanelState
import com.example.ui.UpdateCheckStatus
import com.example.ui.motion.HoldToConfirmPillButton
import com.example.ui.motion.MorphButtonState
import com.example.ui.motion.MorphingProgressButton
import com.example.ui.motion.SquashToggleSwitch
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusActiveGreen

@Composable
fun SettingsTopBar(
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
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .magneticPull(maxOffset = 4.dp)
                        .testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = strings.settingsTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
fun SettingsScreenContent(
    state: AppUpdatePanelState,
    installedSigningSha256: String?,
    strings: AppStrings,
    onCheckForUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onApplyUpdate: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    modifier: Modifier = Modifier,
    reduceMotionEnabled: Boolean = false,
    hapticFeedbackEnabled: Boolean = true,
    onToggleReduceMotion: (Boolean) -> Unit = {},
    onToggleHapticFeedback: (Boolean) -> Unit = {},
    onClearCachedUpdate: () -> Unit = {},
    onShortHoldHint: () -> Unit = {}
) {
    val release = state.latestRelease
    val isChecking = state.checkStatus == UpdateCheckStatus.CHECKING
    val isDownloading = state.downloadPhase is ApkDownloadPhase.Downloading
    val isVerifying = state.downloadPhase is ApkDownloadPhase.Verifying
    val readyPhase = state.downloadPhase as? ApkDownloadPhase.ReadyToInstall
    val canDownload = release != null &&
        release.isValidRelease() &&
        state.checkStatus != UpdateCheckStatus.SIGNATURE_MISMATCH &&
        state.checkStatus != UpdateCheckStatus.INVALID_URL &&
        !isChecking &&
        !isDownloading &&
        !isVerifying

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .testTag("settings_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Section Header: إعدادات تحديث التطبيق
        item(key = "update_section_header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = strings.updateSettingsSectionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Main Update Overview & Check Card
        item(key = "update_overview_card") {
            val primaryColor = MaterialTheme.colorScheme.primary
            val containerColor = MaterialTheme.colorScheme.surfaceContainer

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = containerColor,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .velocityTilt(maxDegrees = 3.5f)
                    .testTag("settings_update_overview_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Subtle blue dark header band matching app identity
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                                    )
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(primaryColor.copy(alpha = 0.18f))
                            ) {
                                if (isChecking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.4.dp,
                                        color = primaryColor
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.SystemUpdate,
                                        contentDescription = null,
                                        tint = primaryColor,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.updateStatusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = resolveCheckStatusText(state, strings),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = resolveCheckStatusColor(state),
                                    modifier = Modifier.testTag("settings_update_status_text")
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Installed vs Latest Version comparison tiles
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            VersionMetricTile(
                                label = strings.installedVersionLabel,
                                primaryValue = "v${BuildConfig.VERSION_NAME}",
                                secondaryValue = "Code ${BuildConfig.VERSION_CODE}",
                                highlighted = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_installed_version_tile")
                            )
                            val latestPrimary = release?.let {
                                it.effectiveTitle.ifBlank { "Update ${it.effectiveReleaseNumber}" }
                            } ?: strings.notCheckedYet
                            val latestSecondary = release?.let {
                                it.effectiveTag.ifBlank { "#${it.effectiveReleaseNumber}" }
                            } ?: ""
                            VersionMetricTile(
                                label = strings.latestVersionLabel,
                                primaryValue = latestPrimary,
                                secondaryValue = latestSecondary,
                                highlighted = state.checkStatus == UpdateCheckStatus.UPDATE_AVAILABLE,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_latest_version_tile")
                            )
                        }

                        // Check for update button (#6 Button to Progress)
                        val checkMorphState = when (state.checkStatus) {
                            UpdateCheckStatus.CHECKING -> MorphButtonState.Loading(strings.checkingForUpdates)
                            UpdateCheckStatus.UP_TO_DATE -> MorphButtonState.Success(strings.updateStatusUpToDate)
                            UpdateCheckStatus.ERROR,
                            UpdateCheckStatus.INVALID_URL,
                            UpdateCheckStatus.SIGNATURE_MISMATCH -> MorphButtonState.Error(strings.retry)
                            else -> MorphButtonState.Idle(
                                label = strings.checkForUpdatesButton,
                                icon = Icons.Filled.Sync
                            )
                        }
                        MorphingProgressButton(
                            state = checkMorphState,
                            onClick = onCheckForUpdate,
                            enabled = !isChecking && !isDownloading && !isVerifying,
                            modifier = Modifier.testTag("settings_check_update_button")
                        )
                    }
                }
            }
        }

        // Release Notes Card
        if (release != null) {
            item(key = "release_notes_card") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_release_notes_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = strings.releaseNotesLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = release.releaseNotes.ifBlank { strings.noReleaseNotes },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (release.publishedAt.isNotBlank()) {
                            Text(
                                text = release.publishedAt.replace("T", " • ").removeSuffix("Z"),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }
        }

        // Download & Apply Update Card
        if (release != null) {
            item(key = "download_and_apply_card") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_download_apply_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Download Progress & File Size Section
                        when (val dl = state.downloadPhase) {
                            ApkDownloadPhase.Idle -> {
                                // Show clean idle prompt before download starts
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "${release.effectiveTitle} (${release.effectiveTag})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            is ApkDownloadPhase.Downloading -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = strings.downloadingUpdateStatus,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = if (dl.percent >= 0) "${dl.percent}%" else "...",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.testTag("settings_download_percent_text")
                                    )
                                }

                                if (dl.percent >= 0) {
                                    LinearProgressIndicator(
                                        progress = { dl.percent / 100f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .testTag("settings_download_progress_bar")
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .testTag("settings_download_progress_bar")
                                    )
                                }

                                val sizeSummary = if (dl.totalBytes > 0L) {
                                    "${strings.fileSizeLabel}: ${BotTreeHelper.formatFileSize(dl.bytesRead)} / ${BotTreeHelper.formatFileSize(dl.totalBytes)}"
                                } else {
                                    "${strings.fileSizeLabel}: ${BotTreeHelper.formatFileSize(dl.bytesRead)}"
                                }
                                Text(
                                    text = sizeSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("settings_download_size_text")
                                )
                            }

                            ApkDownloadPhase.Verifying -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = strings.verifyingUpdateStatus,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                            }

                            is ApkDownloadPhase.ReadyToInstall -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = StatusActiveGreen.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, StatusActiveGreen.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.VerifiedUser,
                                                contentDescription = null,
                                                tint = StatusActiveGreen,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                text = strings.verifiedUpdateReadyStatus,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = StatusActiveGreen
                                            )
                                        }
                                        Text(
                                            text = "${strings.fileSizeLabel}: ${BotTreeHelper.formatFileSize(dl.verifiedApk.fileSizeBytes)} • 100%",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = MonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("settings_download_size_text")
                                        )
                                    }
                                }
                            }

                            ApkDownloadPhase.Cancelled -> {
                                Text(
                                    text = strings.downloadCancelledToast,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            is ApkDownloadPhase.Error -> {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = dl.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                        }

                        // Action buttons: Download / Cancel / Retry
                        if (isDownloading) {
                            OutlinedButton(
                                onClick = onCancelDownload,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_cancel_download_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(strings.cancelDownload)
                            }
                        } else if (readyPhase == null) {
                            val isRetry = state.downloadPhase is ApkDownloadPhase.Error ||
                                state.downloadPhase is ApkDownloadPhase.Cancelled
                            val downloadMorphState = when (val dl = state.downloadPhase) {
                                is ApkDownloadPhase.Verifying -> MorphButtonState.Loading(strings.verifyingUpdateStatus)
                                is ApkDownloadPhase.Error -> MorphButtonState.Error(strings.retry)
                                else -> MorphButtonState.Idle(
                                    label = if (isRetry) strings.retry else strings.downloadUpdateButton,
                                    icon = Icons.Filled.Download
                                )
                            }
                            MorphingProgressButton(
                                state = downloadMorphState,
                                onClick = onDownloadUpdate,
                                enabled = canDownload,
                                defaultContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                defaultContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.testTag("settings_download_update_button")
                            )
                        }

                        // Apply Update button (enabled once verified APK is ready)
                        AnimatedVisibility(visible = readyPhase != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onApplyUpdate,
                                    enabled = state.installPhase !is ApkInstallPhase.Preparing,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(vertical = 13.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .magneticPull(maxOffset = 4.dp)
                                        .testTag("settings_apply_update_button")
                                ) {
                                    if (state.installPhase is ApkInstallPhase.Preparing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.InstallMobile,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = strings.applyUpdateButton,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                if (state.installPhase is ApkInstallPhase.AwaitingUnknownSourcesPermission) {
                                    OutlinedButton(
                                        onClick = onOpenInstallPermission,
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(vertical = 12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .magneticPull(maxOffset = 3.dp)
                                            .testTag("settings_grant_install_permission_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Security,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(strings.grantInstallPermissionButton)
                                    }
                                }

                                // #2 Hold to Confirm for clearing cached APK
                                HoldToConfirmPillButton(
                                    text = strings.holdToClearCacheButton,
                                    icon = Icons.Filled.DeleteSweep,
                                    onConfirmed = onClearCachedUpdate,
                                    onShortTapHint = onShortHoldHint,
                                    modifier = Modifier.testTag("settings_clear_cache_hold_button")
                                )
                            }
                        }
                    }
                }
            }
        }

        // Installation Result Card
        if (state.installPhase !is ApkInstallPhase.Idle) {
            item(key = "install_result_card") {
                InstallResultBannerCard(
                    installPhase = state.installPhase,
                    strings = strings
                )
            }
        }

        // Motion & Interaction Preferences Card (#1 Toggle Squash)
        item(key = "motion_preferences_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Animation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = strings.motionSettingsSectionTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_motion_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Animation,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.reduceMotionTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = strings.reduceMotionSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SquashToggleSwitch(
                                checked = reduceMotionEnabled,
                                onCheckedChange = onToggleReduceMotion,
                                contentDescriptionText = strings.reduceMotionTitle,
                                modifier = Modifier.testTag("settings_reduce_motion_toggle")
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.TouchApp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.hapticFeedbackTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = strings.hapticFeedbackSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SquashToggleSwitch(
                                checked = hapticFeedbackEnabled,
                                onCheckedChange = onToggleHapticFeedback,
                                contentDescriptionText = strings.hapticFeedbackTitle,
                                modifier = Modifier.testTag("settings_haptics_toggle")
                            )
                        }
                    }
                }
            }
        }

        // Live Sync & Package Info Card
        item(key = "app_sync_info_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.externalBotSyncTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = strings.externalBotSyncBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                    Text(
                        text = "ID: ${BuildConfig.APPLICATION_ID}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                    if (!installedSigningSha256.isNullOrBlank()) {
                        Text(
                            text = "SHA-256: ${installedSigningSha256.take(20)}…",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionMetricTile(
    label: String,
    primaryValue: String,
    secondaryValue: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = primaryValue,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (secondaryValue.isNotBlank()) {
                Text(
                    text = secondaryValue,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun InstallResultBannerCard(
    installPhase: ApkInstallPhase,
    strings: AppStrings
) {
    val (bgColor, fgColor, icon, text) = when (installPhase) {
        ApkInstallPhase.Idle -> return
        ApkInstallPhase.Preparing -> Quad(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Filled.InstallMobile,
            strings.installPreparingStatus
        )
        ApkInstallPhase.AwaitingUnknownSourcesPermission -> Quad(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Filled.Security,
            strings.installPermissionRequiredMsg
        )
        ApkInstallPhase.AwaitingUserConfirmation -> Quad(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Filled.SystemUpdate,
            strings.installAwaitingConfirmationStatus
        )
        is ApkInstallPhase.Success -> Quad(
            StatusActiveGreen.copy(alpha = 0.16f),
            StatusActiveGreen,
            Icons.Filled.CheckCircle,
            installPhase.message.ifBlank { strings.installSuccessStatus }
        )
        is ApkInstallPhase.Cancelled -> Quad(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurface,
            Icons.Outlined.Info,
            installPhase.message.ifBlank { strings.installCancelledStatus }
        )
        is ApkInstallPhase.Error -> Quad(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Filled.ErrorOutline,
            installPhase.message
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_install_result_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = strings.installResultLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fgColor
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = fgColor
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun resolveCheckStatusText(state: AppUpdatePanelState, strings: AppStrings): String =
    when (state.checkStatus) {
        UpdateCheckStatus.IDLE -> strings.updateStatusIdle
        UpdateCheckStatus.CHECKING -> strings.checkingForUpdates
        UpdateCheckStatus.UPDATE_AVAILABLE -> strings.updateStatusAvailable
        UpdateCheckStatus.UP_TO_DATE -> strings.updateStatusUpToDate
        UpdateCheckStatus.NO_RELEASE_FOUND -> strings.updateStatusNoRelease
        UpdateCheckStatus.INVALID_URL -> strings.updateStatusInvalidUrl
        UpdateCheckStatus.SIGNATURE_MISMATCH -> strings.appUpdateSignatureMismatch
        UpdateCheckStatus.ERROR -> state.checkError ?: strings.updateStatusCheckError
    }

@Composable
private fun resolveCheckStatusColor(state: AppUpdatePanelState): Color =
    when (state.checkStatus) {
        UpdateCheckStatus.UPDATE_AVAILABLE -> MaterialTheme.colorScheme.primary
        UpdateCheckStatus.UP_TO_DATE -> StatusActiveGreen
        UpdateCheckStatus.INVALID_URL,
        UpdateCheckStatus.SIGNATURE_MISMATCH,
        UpdateCheckStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
