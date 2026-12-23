package com.campuseats.ui.merchant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B04 修复：完整商家新建表单也必须提示疑似重复，允许查看已有或确认另建，绝不静默合并。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantEditorDuplicateUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val now = 1_760_000_000_000L

    private fun existingProfile(
        id: String = "m-existing",
        name: String = "老张轻食",
        aliases: List<String> = emptyList(),
        rawTarget: String? = null,
        school: String? = null,
        campus: String? = null,
    ) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = aliases,
            supplyMode = SupplyMode.DELIVERY,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
            school = school,
            campus = campus,
        ),
        channels = rawTarget?.let {
            listOf(
                ChannelEntry(
                    id = "c-$id",
                    merchantId = id,
                    platform = ChannelPlatform.MEITUAN,
                    label = "美团",
                    rawTarget = it,
                    isPreferred = true,
                    createdAtEpochMillis = now,
                ),
            )
        } ?: emptyList(),
        groups = emptyList(),
    )

    @Test
    fun duplicateName_showsInlineWarning_andSaveRequiresExplicitChoice() {
        var saved: MerchantDraft? = null
        var viewedId: String? = null

        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.DELIVERY,
                groups = emptyList(),
                existingMerchants = listOf(existingProfile()),
                onViewExistingMerchant = { viewedId = it },
                onBack = {},
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("merchant_name_input").performTextInput("老张轻食")
        composeRule.onNodeWithTag("merchant_duplicate_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_duplicate_view_existing").performClick()
        assertThat(viewedId).isEqualTo("m-existing")
        assertThat(saved).isNull()

        // 直接点保存必须先进入重复确认，不能静默保存。
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.onNodeWithTag("merchant_duplicate_save_anyway").assertIsDisplayed()
        assertThat(saved).isNull()
        composeRule.onNodeWithTag("merchant_duplicate_save_anyway").performClick()
        assertThat(saved?.name).isEqualTo("老张轻食")
    }

    @Test
    fun duplicateAlias_warns_andCreateAnywayAllowsSaveDirectly() {
        var saved: MerchantDraft? = null

        composeRule.setThemedContent {
            MerchantEditorScreen(
                existingProfile = null,
                initialSupplyMode = SupplyMode.DELIVERY,
                groups = emptyList(),
                existingMerchants = listOf(existingProfile(aliases = listOf("老张家"))),
                onBack = {},
                onCreateGroupInline = { _, _ -> },
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("merchant_name_input").performTextInput("老张家")
        composeRule.onNodeWithTag("merchant_duplicate_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_duplicate_create_anyway").performClick()
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        assertThat(saved?.name).isEqualTo("老张家")
    }
}