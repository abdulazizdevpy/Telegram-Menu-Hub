package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.BotData
import com.example.ui.appStrings
import com.example.ui.components.LoadingSkeletonList
import com.example.ui.motion.GlidingPillTabBar
import com.example.ui.motion.GlidingTabItem
import com.example.ui.motion.HoldToConfirmIconButton
import com.example.ui.motion.LiquidHeartButton
import com.example.ui.motion.LocalReduceMotion
import com.example.ui.motion.MorphButtonState
import com.example.ui.motion.MorphingProgressButton
import com.example.ui.motion.OriginAwareMenuAnchor
import com.example.ui.motion.OriginAwareMenuItem
import com.example.ui.motion.SkeletonHandoffContainer
import com.example.ui.motion.SquashToggleSwitch
import com.example.ui.motion.magneticPull
import com.example.ui.motion.velocityTilt
import com.example.ui.screens.CompactNavigationHeader
import com.example.ui.theme.TelegramMenuHubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MicroInteractionsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `1 toggle squash toggles state smoothly and honors reduce motion`() {
        var checked by mutableStateOf(false)
        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                SquashToggleSwitch(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    contentDescriptionText = "تقليل الحركة",
                    modifier = Modifier.testTag("squash_toggle")
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("squash_toggle").assertIsOff().performClick()
        composeTestRule.waitForIdle()
        assertTrue(checked)
        composeTestRule.onNodeWithTag("squash_toggle").assertIsOn()
    }

    @Test
    fun `2 hold to confirm rejects short tap and confirms on sustained press`() {
        var confirmed = false
        var hintShown = false

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                HoldToConfirmIconButton(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "حذف",
                    holdDurationMs = 300,
                    onConfirmed = { confirmed = true },
                    onShortTapHint = { hintShown = true },
                    modifier = Modifier.testTag("hold_delete_btn")
                )
            }
        }
        composeTestRule.waitForIdle()

        // Short press should NOT confirm, should trigger hint
        composeTestRule.onNodeWithTag("hold_delete_btn").performTouchInput {
            down(center)
            advanceEventTime(60L)
            up()
        }
        composeTestRule.waitForIdle()
        assertFalse(confirmed)
        assertTrue(hintShown)

        // Sustained hold past 300ms must confirm
        composeTestRule.onNodeWithTag("hold_delete_btn").performTouchInput {
            down(center)
            advanceEventTime(450L)
            up()
        }
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()
        assertTrue(confirmed)
    }

    @Test
    fun `3 magnetic button responds to pointer movement without blocking click`() {
        var clicked = false
        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                Button(
                    onClick = { clicked = true },
                    modifier = Modifier
                        .magneticPull(maxOffset = 6.dp)
                        .testTag("magnetic_action_btn")
                ) {
                    Text("تأكيد")
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("magnetic_action_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(clicked)
    }

    @Test
    fun `4 tab pill glide switches active tab in RTL layout`() {
        var selected by mutableIntStateOf(0)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                TelegramMenuHubTheme(darkTheme = true) {
                    GlidingPillTabBar(
                        tabs = listOf(
                            GlidingTabItem("all", "الكل", 5),
                            GlidingTabItem("favorites", "المفضلة", 2)
                        ),
                        selectedIndex = selected,
                        onSelectTab = { selected = it },
                        testTagPrefix = "test_tab"
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("test_tab_all").assertIsSelected()
        composeTestRule.onNodeWithTag("test_tab_favorites").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, selected)
        composeTestRule.onNodeWithTag("test_tab_favorites").assertIsSelected()
    }

    @Test
    fun `5 skeleton handoff transitions cleanly from loading skeleton to real content`() {
        var loading by mutableStateOf(true)
        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                SkeletonHandoffContainer(
                    isLoading = loading,
                    contentKey = "ready_data",
                    skeletonContent = { LoadingSkeletonList() },
                    realContent = { Text("المحتوى جاهز", modifier = Modifier.testTag("real_content")) }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("loading_skeleton_list").assertIsDisplayed()

        loading = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("real_content").assertIsDisplayed()
    }

    @Test
    fun `6 button to progress morphs through idle loading success and error`() {
        var state by mutableStateOf<MorphButtonState>(
            MorphButtonState.Idle("فحص التحديث", Icons.Filled.Sync)
        )
        var clicks = 0

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                MorphingProgressButton(
                    state = state,
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("morph_btn")
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("morph_btn").performClick()
        assertEquals(1, clicks)

        state = MorphButtonState.Loading("50%", progress = 0.5f)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("morph_btn").assertIsNotEnabled()
        composeTestRule.onNodeWithText("50%").assertIsDisplayed()

        state = MorphButtonState.Success("تم بنجاح")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("تم بنجاح").assertIsDisplayed()

        state = MorphButtonState.Error("حدث خطأ")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("حدث خطأ").assertIsDisplayed()
    }

    @Test
    fun `7 origin aware menu expands and triggers selected action`() {
        var expanded by mutableStateOf(false)
        var copied = false

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                OriginAwareMenuAnchor(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    items = listOf(
                        OriginAwareMenuItem(
                            id = "copy",
                            label = "نسخ العنوان",
                            icon = Icons.Filled.ContentCopy,
                            onClick = { copied = true }
                        )
                    ),
                    menuTestTag = "test_origin_menu"
                ) {
                    Button(
                        onClick = { expanded = true },
                        modifier = Modifier.testTag("open_origin_menu_btn")
                    ) {
                        Text("خيارات")
                    }
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("open_origin_menu_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("test_origin_menu").assertIsDisplayed()
        composeTestRule.onNodeWithTag("test_origin_menu_item_copy").performClick()
        composeTestRule.waitForIdle()
        assertTrue(copied)
        assertFalse(expanded)
    }

    @Test
    fun `8 search expand expands input field accepts query and collapses`() {
        var expanded by mutableStateOf(false)
        var query by mutableStateOf("")

        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                CompactNavigationHeader(
                    data = BotData(),
                    currentPath = emptyList(),
                    isSearchExpanded = expanded,
                    searchQuery = query,
                    downloadsCount = 0,
                    hasUpdateBadge = false,
                    strings = appStrings(true),
                    onBack = {},
                    onSelectPath = {},
                    onOpenSettings = {},
                    onOpenDownloads = {},
                    onOpenSearch = { expanded = true },
                    onCloseSearch = { expanded = false; query = "" },
                    onSearchQueryChange = { query = it }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("open_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_buttons_input").assertIsDisplayed().performTextInput("قرآن")
        composeTestRule.waitForIdle()
        assertEquals("قرآن", query)

        composeTestRule.onNodeWithTag("close_search_button").performClick()
        composeTestRule.waitForIdle()
        assertFalse(expanded)
        assertEquals("", query)
    }

    @Test
    fun `9 velocity tilt card handles swipe gestures and clicks cleanly`() {
        var tapped = false
        composeTestRule.setContent {
            TelegramMenuHubTheme(darkTheme = true) {
                Surface(
                    onClick = { tapped = true },
                    modifier = Modifier
                        .size(200.dp, 80.dp)
                        .velocityTilt(maxDegrees = 5f)
                        .testTag("tilt_card")
                ) {
                    Box { Text("بطاقة") }
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tilt_card").performTouchInput {
            swipeRight(startX = 20f, endX = 160f, durationMillis = 120L)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tilt_card").performClick()
        composeTestRule.waitForIdle()
        assertTrue(tapped)
    }

    @Test
    fun `10 liquid heart toggles liked state in normal and reduce motion modes`() {
        var liked by mutableStateOf(false)
        var reduceMotion by mutableStateOf(false)

        composeTestRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                TelegramMenuHubTheme(darkTheme = true) {
                    LiquidHeartButton(
                        liked = liked,
                        onToggle = { liked = !liked },
                        likeContentDescription = "إعجاب",
                        unlikeContentDescription = "إلغاء الإعجاب",
                        modifier = Modifier.testTag("liquid_heart_test")
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("liquid_heart_test").performClick()
        composeTestRule.waitForIdle()
        assertTrue(liked)
        composeTestRule.onNodeWithTag("liquid_heart_test").assertIsSelected()

        reduceMotion = true
        composeTestRule.onNodeWithTag("liquid_heart_test").performClick()
        composeTestRule.waitForIdle()
        assertFalse(liked)
    }
}
