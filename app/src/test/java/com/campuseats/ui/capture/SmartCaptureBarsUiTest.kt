package com.campuseats.ui.capture

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.CaptureRedirect
import com.campuseats.capture.ContextHint
import com.campuseats.capture.PendingCaptureInput
import com.campuseats.storage.MealPlanningScene
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SmartCaptureBarsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun redirectBannerIsVisibleAndSwitchBackIsClickable() {
        var switchedBack = false
        var dismissed = false
        val redirect = CaptureRedirect(
            target = CaptureKind.ORDER,
            originalHint = ContextHint.GROUP_BUY,
        )

        composeRule.setContent {
            CaptureRedirectBanner(
                redirect = redirect,
                onSwitchBack = { switchedBack = true },
                onDismiss = { dismissed = true },
            )
        }

        composeRule.onNodeWithTag("capture_redirect_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("capture_redirect_switch").performClick()
        assertThat(switchedBack).isTrue()

        composeRule.onNodeWithTag("capture_redirect_dismiss").performClick()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun purposeSheetExposesAllFourCaptureKinds() {
        val picked = mutableStateOf<CaptureKind?>(null)

        composeRule.setContent {
            CapturePurposeSheet(
                scenes = MealPlanningScene.entries.toSet(),
                onPick = { picked.value = it },
                onCancel = {},
                onManual = {},
            )
        }

        composeRule.onNodeWithTag("capture_kind_picker").assertIsDisplayed()
        CaptureKind.entries.forEach { kind ->
            composeRule.onNodeWithTag("capture_kind_${kind.name.lowercase()}").assertIsDisplayed()
        }

        composeRule.onNodeWithTag("capture_kind_favorites").performClick()
        assertThat(picked.value).isEqualTo(CaptureKind.FAVORITES)
    }

    @Test
    fun purposeSheetForImageShowsPreviewAllApplicableEntriesAndSmartAuto() {
        var groupListPicked = false
        var autoPicked = false

        composeRule.setContent {
            CapturePurposeSheet(
                scenes = MealPlanningScene.entries.toSet(),
                input = PendingCaptureInput(
                    imageUri = "content://demo/group.png",
                    imageUris = listOf("content://demo/group.png"),
                ),
                onPick = {},
                onAutoClassify = { autoPicked = true },
                onGroupList = { groupListPicked = true },
                onPantry = {},
                onCancel = {},
                onManual = {},
            )
        }

        composeRule.onNodeWithTag("capture_preview").assertIsDisplayed()
        composeRule.onNodeWithText("已收到 1 张图片").assertIsDisplayed()
        composeRule.onNodeWithText("添加或更新商家").assertExists()
        composeRule.onNodeWithText("绑定发团来源").assertExists()
        composeRule.onNodeWithText("识别开团活动").assertExists()
        composeRule.onNodeWithText("记录跟团订单").assertExists()
        composeRule.onNodeWithText("囤货入库").assertExists()
        composeRule.onNodeWithText("记一餐").assertExists()
        composeRule.onNodeWithText("智能判断").assertExists()

        composeRule.onNodeWithTag("capture_kind_group_list").performClick()
        assertThat(groupListPicked).isTrue()
        composeRule.onNodeWithTag("capture_kind_auto").performClick()
        assertThat(autoPicked).isTrue()
    }

    @Test
    fun purposeSheetForTextShowsTextPreviewAndHidesImageOnlyEntries() {
        composeRule.setContent {
            CapturePurposeSheet(
                scenes = MealPlanningScene.entries.toSet(),
                input = PendingCaptureInput(text = "老张轻食 今日午餐11:30截单"),
                onPick = {},
                onAutoClassify = {},
                onGroupList = null,
                onPantry = null,
                onCancel = {},
                onManual = {},
            )
        }

        composeRule.onNodeWithTag("capture_preview_text").assertIsDisplayed()
        composeRule.onNodeWithText("老张轻食 今日午餐11:30截单").assertIsDisplayed()
        composeRule.onNodeWithTag("capture_kind_favorites").assertExists()
        composeRule.onNodeWithTag("capture_kind_group_buy").assertExists()
        composeRule.onNodeWithTag("capture_kind_order").assertExists()
        composeRule.onNodeWithTag("capture_kind_meal").assertExists()
        composeRule.onNodeWithTag("capture_kind_auto").assertExists()
        composeRule.onNodeWithTag("capture_kind_group_list").assertDoesNotExist()
        composeRule.onNodeWithTag("capture_kind_pantry").assertDoesNotExist()
    }

    @Test
    fun smartCaptureSheetShowsAllPurposesAndHidesPasteWhenGroupListSelected() {
        val selected = mutableStateOf(SmartCaptureChoice.AUTO)
        val scenes = mutableStateOf(MealPlanningScene.entries.toSet())

        composeRule.setContent {
            SmartCaptureSheet(
                scenes = scenes.value,
                selected = selected.value,
                onPurpose = { selected.value = it },
                onPickImage = {},
                onCaptureCamera = {},
                onPasteText = {},
                onDismiss = {},
            )
        }

        for (tag in listOf(
            "purpose_favorites",
            "purpose_group_list",
            "purpose_group_buy",
            "purpose_order",
            "purpose_pantry",
            "purpose_meal",
            "purpose_auto",
        )) {
            composeRule.onNodeWithTag(tag).assertExists()
        }
        composeRule.onNodeWithTag("smart_capture_paste").assertExists()

        composeRule.onNodeWithTag("purpose_group_list").performClick()
        composeRule.onNodeWithTag("smart_capture_paste").assertDoesNotExist()
        composeRule.onNodeWithTag("smart_capture_pick").assertExists()

        scenes.value = setOf(MealPlanningScene.GROUP_BUYS)
        composeRule.onNodeWithTag("purpose_favorites").assertExists()
        composeRule.onNodeWithTag("purpose_group_list").assertExists()
        composeRule.onNodeWithTag("purpose_meal").assertDoesNotExist()
        composeRule.onNodeWithTag("purpose_pantry").assertDoesNotExist()
    }
}
