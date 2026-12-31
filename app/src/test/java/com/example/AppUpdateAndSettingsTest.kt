package com.example

import android.content.Context
import android.content.pm.PackageInstaller
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApkInstallEvent
import com.example.data.ApkVerificationResult
import com.example.data.AppUpdateInfo
import com.example.data.AppUpdateInstallEventBus
import com.example.data.AppUpdateManager
import com.example.data.BotData
import com.example.data.VerifiedApkInfo
import com.example.ui.ApkDownloadPhase
import com.example.ui.ApkInstallPhase
import com.example.ui.AppUpdatePanelState
import com.example.ui.appStrings
import com.example.ui.UpdateCheckStatus
import com.example.ui.screens.CompactNavigationHeader
import com.example.ui.screens.SettingsScreenContent
import com.example.ui.theme.TelegramMenuHubTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateAndSettingsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `top bar replaces refresh icon with settings icon and preserves navigation actions`() {
        var settingsClicked = false
        var downloadsClicked = false
        var searchClicked = false

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                CompactNavigationHeader(
                    data = BotData(),
                    currentPath = emptyList(),
                    isSearchExpanded = false,
                    searchQuery = "",
                    downloadsCount = 2,
                    hasUpdateBadge = true,
                    strings = appStrings(true),
                    onBack = {},
                    onSelectPath = {},
                    onOpenSettings = { settingsClicked = true },
                    onOpenDownloads = { downloadsClicked = true },
                    onOpenSearch = { searchClicked = true },
                    onCloseSearch = {},
                    onSearchQueryChange = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Old refresh button must no longer exist
        composeTestRule.onNodeWithTag("sync_menu_button").assertDoesNotExist()

        // New Settings button plus preserved Downloads & Search buttons must be visible & clickable
        composeTestRule.onNodeWithTag("open_settings_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("open_downloads_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("open_search_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(appStrings(true).mainMenu).assertIsDisplayed()

        assertTrue(settingsClicked)
        assertTrue(downloadsClicked)
        assertTrue(searchClicked)
    }

    @Test
    fun `settings screen shows update section release notes progress and apply action`() {
        val sampleRelease = AppUpdateInfo(
            releaseNumber = 3,
            releaseTag = "v3",
            releaseTitle = "Update 3",
            downloadUrl = "https://github.com/abdulazizdevpy/Telegram-Menu-Hub/releases/download/v3/audio-library-v3.apk",
            releaseNotes = "تحسينات شاملة وإضافة شاشة الإعدادات.",
            signingSha256 = "27410C5BC65BEC8F05A517C3E237156B0F1140F49E91680C4C618FB32EB72669"
        )
        val verifiedApk = VerifiedApkInfo(
            filePath = "/tmp/update_v3.apk",
            fileSizeBytes = 29_280_090L,
            packageName = BuildConfig.APPLICATION_ID,
            versionCode = BuildConfig.VERSION_CODE.toLong(),
            versionName = BuildConfig.VERSION_NAME,
            signingSha256 = sampleRelease.signingSha256,
            releaseNumber = 3
        )
        val readyState = AppUpdatePanelState(
            checkStatus = UpdateCheckStatus.UPDATE_AVAILABLE,
            latestRelease = sampleRelease,
            downloadPhase = ApkDownloadPhase.ReadyToInstall(verifiedApk),
            installPhase = ApkInstallPhase.Success("تم تثبيت التحديث بنجاح.")
        )

        var checkClicked = false
        var applyClicked = false

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                SettingsScreenContent(
                    state = readyState,
                    installedSigningSha256 = sampleRelease.signingSha256,
                    strings = appStrings(true),
                    onCheckForUpdate = { checkClicked = true },
                    onDownloadUpdate = {},
                    onCancelDownload = {},
                    onApplyUpdate = { applyClicked = true },
                    onOpenInstallPermission = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(appStrings(true).updateSettingsSectionTitle).assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_installed_version_tile").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_latest_version_tile").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_check_update_button").assertIsDisplayed().performClick()

        composeTestRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_release_notes_card"))
        composeTestRule.onNodeWithTag("settings_release_notes_card").assertIsDisplayed()
        composeTestRule.onNodeWithText(sampleRelease.releaseNotes).assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_apply_update_button"))
        composeTestRule.onNodeWithTag("settings_apply_update_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeTestRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_install_result_card"))
        composeTestRule.onNodeWithTag("settings_install_result_card").assertIsDisplayed()

        assertTrue(checkClicked)
        assertTrue(applyClicked)
    }

    @Test
    fun `settings screen shows live download progress percentage bar`() {
        val sampleRelease = AppUpdateInfo(
            releaseNumber = 4,
            releaseTag = "v4",
            releaseTitle = "Update 4",
            downloadUrl = "https://github.com/abdulazizdevpy/Telegram-Menu-Hub/releases/download/v4/audio-library-v4.apk",
            releaseNotes = "Application Update 4"
        )
        val downloadingState = AppUpdatePanelState(
            checkStatus = UpdateCheckStatus.UPDATE_AVAILABLE,
            latestRelease = sampleRelease,
            downloadPhase = ApkDownloadPhase.Downloading(
                bytesRead = 15_000_000L,
                totalBytes = 30_000_000L,
                percent = 50
            )
        )

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                SettingsScreenContent(
                    state = downloadingState,
                    installedSigningSha256 = null,
                    strings = appStrings(true),
                    onCheckForUpdate = {},
                    onDownloadUpdate = {},
                    onCancelDownload = {},
                    onApplyUpdate = {},
                    onOpenInstallPermission = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_download_progress_bar"))
        composeTestRule.onNodeWithTag("settings_download_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_download_percent_text")
            .assertIsDisplayed()
            .assertTextContains("50%")
        composeTestRule.onNodeWithTag("settings_cancel_download_button").assertIsDisplayed()
    }

    @Test
    fun `update manager enforces https urls and rejects corrupted apk files`() = runBlocking {
        assertTrue(
            AppUpdateManager.isSecureApkDownloadUrl(
                "https://github.com/abdulazizdevpy/Telegram-Menu-Hub/releases/download/v2/audio-library-v2.apk"
            )
        )
        assertFalse(AppUpdateManager.isSecureApkDownloadUrl("http://example.com/update.apk"))
        assertFalse(AppUpdateManager.isSecureApkDownloadUrl("file:///sdcard/update.apk"))
        assertFalse(AppUpdateManager.isSecureApkDownloadUrl(""))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = AppUpdateManager(context)
        val badFile = File(context.cacheDir, "corrupted_test.apk").apply {
            writeBytes(ByteArray(150_000) { 0x42 })
        }
        try {
            val result = manager.verifyDownloadedApk(
                apkFile = badFile,
                updateInfo = AppUpdateInfo(
                    releaseNumber = 2,
                    downloadUrl = "https://github.com/example/repo/releases/download/v2/app.apk"
                )
            )
            assertTrue("Expected corrupted non-ZIP APK to be rejected", result is ApkVerificationResult.Invalid)
        } finally {
            badFile.delete()
        }

        // Verify PackageInstaller event bus propagation
        AppUpdateInstallEventBus.emit(ApkInstallEvent.Success)
        assertTrue(AppUpdateInstallEventBus.lastEvent.value is ApkInstallEvent.Success)
        AppUpdateInstallEventBus.emit(ApkInstallEvent.Failure(PackageInstaller.STATUS_FAILURE_CONFLICT, "conflict"))
        val failure = AppUpdateInstallEventBus.lastEvent.value as ApkInstallEvent.Failure
        assertEquals(PackageInstaller.STATUS_FAILURE_CONFLICT, failure.statusCode)
        AppUpdateInstallEventBus.clear()
    }
}
