package com.campuseats.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.merchant.MerchantEditorScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantNotesUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editorSavesMultiLineMerchantNotesWithRenamedLinkLabel() {
        var saved: MerchantDraft? = null

        composeRule.setContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.ONLINE_BAKERY,
                groups = emptyList(),
                onBack = {},
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("merchant_name_input").performTextInput("吐司店")
        composeRule.onNodeWithText("菜单与对外介绍").performScrollTo().performClick()
        composeRule.onNodeWithText("攻略 / 菜单链接（选填）").assertExists()
        composeRule.onNodeWithText("菜名与参考价，每行一道").assertExists()
        composeRule.onNodeWithTag("merchant_menu").performScrollTo().performTextInput("牛肉面 ¥20\n卤蛋 ¥3")
        composeRule.onNodeWithText("备注与团购规律").performScrollTo().performClick()
        composeRule.onNodeWithTag("merchant_notes").performScrollTo().performTextInput("微辣就很辣\n周五不上新")
        composeRule.onNodeWithText("渠道入口").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_target_input").performScrollTo().performTextInput("https://weidian.com/?userid=toast")
        composeRule.onNodeWithTag("save_merchant_button").performClick()

        assertThat(saved?.notes).isEqualTo("微辣就很辣\n周五不上新")
        assertThat(saved?.menuText).isEqualTo("牛肉面 ¥20\n卤蛋 ¥3")
        assertThat(saved?.noteUrl).isNull()
    }
}
