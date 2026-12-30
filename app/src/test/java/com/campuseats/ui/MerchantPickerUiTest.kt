package com.campuseats.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.CaptureLeadStatus
import com.campuseats.storage.LeadSlot
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.components.MerchantPickerSheet
import com.campuseats.ui.groupbuy.GroupBuyActivityEditorScreen
import com.campuseats.ui.groupbuy.GroupBuysAndLeadsSection
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantPickerUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun merchants(count: Int) = (1..count).map { index ->
        TestFixtures.merchantProfile(
            id = "m-$index",
            name = "商家$index",
            aliases = listOf("别名$index"),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
        )
    }

    @Test
    fun activityEditor_showsOnlyQuickChips_thenSearchFiltersAndSelects() {
        var savedMerchantId: String? = null
        composeRule.setThemedContent {
            GroupBuyActivityEditorScreen(
                merchants = merchants(6),
                existing = null,
                zoneId = zone,
                nowEpochMillis = now,
                onBack = {},
                onSave = { savedMerchantId = it.merchantId },
            )
        }

        // 平铺芯片退场：只保留 5 家快捷入口。
        composeRule.onNodeWithTag("activity_merchant_picker_chip_m-1").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_merchant_picker_chip_m-5").assertIsDisplayed()
        assertThat(
            composeRule.onAllNodesWithTag("activity_merchant_picker_chip_m-6").fetchSemanticsNodes()
        ).isEmpty()

        composeRule.onNodeWithTag("activity_merchant_picker_open").performClick()
        composeRule.onNodeWithTag("activity_merchant_picker_search").performTextInput("别名3")
        composeRule.onNodeWithTag("activity_merchant_picker_row_m-3").assertIsDisplayed()
        assertThat(
            composeRule.onAllNodesWithTag("activity_merchant_picker_row_m-1").fetchSemanticsNodes()
        ).isEmpty()
        composeRule.onNodeWithTag("activity_merchant_picker_row_m-3").performClick()
        composeRule.waitForTag("activity_merchant_picker_selected").assertTextEquals("商家3")

        composeRule.onNodeWithTag("save_activity_button").performClick()
        assertThat(savedMerchantId).isEqualTo("m-3")
    }

    @Test
    fun activityEditor_quickCreateInsideSheetSelectsNewMerchant() {
        var selected: String? = null
        var createdName: String? = null
        var createdMode: SupplyMode? = null
        composeRule.setThemedContent {
            GroupBuyActivityEditorScreen(
                merchants = merchants(2),
                existing = null,
                zoneId = zone,
                nowEpochMillis = now,
                onBack = {},
                onSave = {},
                onQuickCreateMerchant = { name, mode ->
                    createdName = name
                    createdMode = mode
                    selected = "m-new"
                    "m-new"
                },
            )
        }

        composeRule.onNodeWithTag("activity_merchant_picker_open").performClick()
        composeRule.onNodeWithTag("activity_merchant_picker_quick_create").performClick()
        composeRule.onNodeWithTag("activity_merchant_picker_new_name").performTextInput("快建小馆")
        composeRule.onNodeWithTag("activity_merchant_picker_new_mode_DELIVERY").performClick()
        composeRule.onNodeWithTag("activity_merchant_picker_new_confirm").performClick()
        composeRule.waitForIdle()

        assertThat(createdName).isEqualTo("快建小馆")
        assertThat(createdMode).isEqualTo(SupplyMode.DELIVERY)
        assertThat(selected).isEqualTo("m-new")
    }

    @Test
    fun leadWithCandidateNameButNoMerchant_offersBindingInsteadOfDeadEndConvert() {
        val merchants = merchants(2)
        val lead = CaptureLead(
            id = "l-1",
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "四点五十前下单 甜品商家",
            imageUri = null,
            merchantId = null,
            candidateMerchantName = "甜品商家",
            status = CaptureLeadStatus.PENDING,
            slots = listOf(LeadSlot(dateEpochDay = 20_000L, pickupMinuteOfDay = 18 * 60)),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        var boundMerchantId: String? = null
        var convertedMerchantId: String? = null

        composeRule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = emptyList(),
                leads = listOf(lead),
                merchants = merchants,
                zoneId = zone,
                nowEpochMillis = now,
                onConvertLead = { _, merchantId, _, _, _, _ -> convertedMerchantId = merchantId },
                onRebindLead = { original, id, _, _ ->
                    assertThat(original.id).isEqualTo(lead.id)
                    boundMerchantId = id
                },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
            )
        }
        composeRule.onNodeWithTag("segment_PENDING_VERIFICATION").performClick()

        // 有候选店名但未绑定：按钮必须是「绑定商家」，不能误导为可直接转活动。
        composeRule.onNodeWithText("绑定商家").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("lead_convert_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("lead_merchant_picker_row_m-2").performClick()
        assertThat(boundMerchantId).isEqualTo("m-2")
        assertThat(convertedMerchantId).isNull()
    }

    @Test
    fun quickCreate_onSiteModeChip_isSelectableAndSaved() {
        var createdMode: SupplyMode? = null
        composeRule.setThemedContent {
            MerchantPickerSheet(
                merchants = emptyList(),
                selectedMerchantId = null,
                onSelect = {},
                onDismiss = {},
                quickCreate = { _, mode ->
                    createdMode = mode
                    "m-new"
                },
                tagPrefix = "site_picker",
            )
        }

        composeRule.onNodeWithTag("site_picker_quick_create").performClick()
        composeRule.onNodeWithTag("site_picker_new_mode_ON_SITE").assertIsDisplayed()
        composeRule.onNodeWithTag("site_picker_new_mode_ON_SITE").performClick()
        composeRule.onNodeWithTag("site_picker_new_name").performTextInput("三饭")
        composeRule.onNodeWithTag("site_picker_new_confirm").performClick()
        composeRule.waitForIdle()

        assertThat(createdMode).isEqualTo(SupplyMode.ON_SITE)
    }

    @Test
    fun quickCreate_duplicateName_offersViewExistingWithoutAutoMerge() {
        val existing = TestFixtures.merchantProfile(
            id = "m-1",
            name = "老张轻食",
            supplyMode = SupplyMode.ON_SITE,
        )
        var selectedId: String? = null
        var createCalled = false

        composeRule.setThemedContent {
            MerchantPickerSheet(
                merchants = listOf(existing),
                selectedMerchantId = null,
                onSelect = { selectedId = it },
                onDismiss = {},
                quickCreate = { _, _ ->
                    createCalled = true
                    "m-new"
                },
                tagPrefix = "dup_picker",
            )
        }

        composeRule.onNodeWithTag("dup_picker_quick_create").performClick()
        composeRule.onNodeWithTag("dup_picker_new_name").performTextInput("老张轻食")
        composeRule.onNodeWithTag("dup_picker_duplicate_warning").assertIsDisplayed()

        // 查看已有：只选中已有商家，不自动合并、不触发新建。
        composeRule.onNodeWithTag("dup_picker_duplicate_view_existing").performClick()
        assertThat(selectedId).isEqualTo("m-1")
        assertThat(createCalled).isFalse()
    }

    @Test
    fun quickCreate_duplicateName_createAnyway_proceedsToCreateNew() {
        val existing = TestFixtures.merchantProfile(
            id = "m-1",
            name = "老张轻食",
            supplyMode = SupplyMode.ON_SITE,
        )
        var selectedId: String? = null
        var createdName: String? = null

        composeRule.setThemedContent {
            MerchantPickerSheet(
                merchants = listOf(existing),
                selectedMerchantId = null,
                onSelect = { selectedId = it },
                onDismiss = {},
                quickCreate = { name, _ ->
                    createdName = name
                    "m-new"
                },
                tagPrefix = "dup_picker",
            )
        }

        composeRule.onNodeWithTag("dup_picker_quick_create").performClick()
        composeRule.onNodeWithTag("dup_picker_new_name").performTextInput("老张轻食")
        composeRule.onNodeWithTag("dup_picker_duplicate_warning").assertIsDisplayed()

        // 仍要另建：关闭提示后显式确认，才新建一条独立商家。
        composeRule.onNodeWithTag("dup_picker_duplicate_create_anyway").performClick()
        composeRule.onNodeWithTag("dup_picker_new_confirm").performClick()
        composeRule.waitForIdle()

        assertThat(createdName).isEqualTo("老张轻食")
        assertThat(selectedId).isEqualTo("m-new")
    }

    @Test
    fun quickCreate_cancel_doesNotCreateMerchant() {
        var createCalled = false
        composeRule.setThemedContent {
            MerchantPickerSheet(
                merchants = emptyList(),
                selectedMerchantId = null,
                onSelect = {},
                onDismiss = {},
                quickCreate = { _, _ ->
                    createCalled = true
                    "m-new"
                },
                tagPrefix = "cancel_picker",
            )
        }

        composeRule.onNodeWithTag("cancel_picker_quick_create").performClick()
        composeRule.onNodeWithTag("cancel_picker_new_name").performTextInput("未保存的店")
        composeRule.onNodeWithTag("cancel_picker_new_cancel").performClick()
        composeRule.waitForIdle()

        assertThat(createCalled).isFalse()
    }
}
