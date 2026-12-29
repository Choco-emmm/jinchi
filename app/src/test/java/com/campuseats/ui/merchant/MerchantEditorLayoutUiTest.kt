package com.campuseats.ui.merchant

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantPrefill
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.common.truth.Truth.assertThat

/**
 * A12（#489）编辑器：长表单分组、固定保存按钮避让键盘、私人备注与对外资料分区。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantEditorLayoutUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onlyChosenStorefrontIsSubmitted() {
        var saved: MerchantDraft? = null
        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null, initialSupplyMode = SupplyMode.ON_SITE,
                groups = emptyList(), onBack = {}, onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }
        composeRule.onNodeWithTag("merchant_name_input").performTextInput("茶屋")
        composeRule.onNodeWithText("渠道与位置").performScrollTo().performClick()
        composeRule.onNodeWithText("位置 / 所属食堂").performScrollTo().performClick()
        composeRule.onNodeWithText("食堂档口").performScrollTo().performClick()
        composeRule.onNodeWithText("所属食堂").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("饮品店").performScrollTo().performClick()
        composeRule.onNodeWithText("所属食堂").assertDoesNotExist()
        composeRule.onNodeWithText("完成").performClick()
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        assertThat(saved?.linkStorefront).isTrue()
        assertThat(saved?.placeProposal).isNull()
    }

    @Test
    fun groupedForm_fixedBottomSaveButton_privateNotesSeparatedFromExternalProfile() {
        var saved: MerchantDraft? = null

        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.DELIVERY,
                groups = emptyList(),
                onBack = {},
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }

        // 四张折叠分组卡片：基本资料 / 渠道入口 / 菜单与对外介绍 / 备注（私人备注独立分区）。
        composeRule.onNodeWithText("基本资料").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("渠道入口").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("菜单与对外介绍").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("备注").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("默认不分享").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("merchant_name_input").performScrollTo().performTextInput("吐司店")
        composeRule.onNodeWithTag("merchant_notes").performScrollTo().performTextInput("微辣就很辣")

        // 保存按钮固定在底部，不随长表单滚走。
        composeRule.onNodeWithTag("save_merchant_button").assertIsDisplayed()
        composeRule.onNodeWithTag("save_merchant_button").performClick()

        assertThat(saved?.name).isEqualTo("吐司店")
        assertThat(saved?.notes).isEqualTo("微辣就很辣")
    }

    @Test
    fun blankName_validationErrorStaysOnFixedBottomBar() {
        var saved: MerchantDraft? = null

        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.DELIVERY,
                groups = emptyList(),
                onBack = {},
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.onNodeWithText("请输入商家主名").assertIsDisplayed()
        assertThat(saved).isNull()
    }

    @Test
    fun prefill_seedsNameMenuChannel_andSourceHint_onlyNameRequired() {
        var saved: MerchantDraft? = null
        var backInvoked = false

        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.ON_SITE,
                groups = emptyList(),
                onBack = { backInvoked = true },
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
                prefill = MerchantPrefill(
                    name = "三饭",
                    aliases = listOf("第三食堂"),
                    menuText = "今日套餐",
                    channelTarget = "学校第三食堂",
                    sourceKind = "来自群通知",
                ),
            )
        }

        composeRule.onNodeWithTag("merchant_name_input").assert(hasText("三饭"))
        composeRule.onNodeWithTag("merchant_source_hint").assert(hasText("来自群通知"))
        composeRule.onNodeWithText("菜单与对外介绍").performScrollTo().performClick()
        composeRule.onNodeWithTag("merchant_menu").performScrollTo().assert(hasText("今日套餐"))
        composeRule.onNodeWithText("渠道与位置").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_target_input").performScrollTo().assert(hasText("学校第三食堂"))

        // 仅名称即可保存；未保存前取消返回不写商家。
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        assertThat(saved?.name).isEqualTo("三饭")
        assertThat(saved?.supplyMode).isEqualTo(SupplyMode.ON_SITE)
        assertThat(backInvoked).isFalse()
    }
}
