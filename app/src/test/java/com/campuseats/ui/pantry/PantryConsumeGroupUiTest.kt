package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryConsumeGroupSnapshot
import com.campuseats.storage.PantryConsumeReason
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B23（#517）食品柜 UI：组级扣减整组转发、点数量改数并选原因、归零批次原位禁减。
 * 跨批选批与整组撤销基线在仓库级测试覆盖，这里只核对 UI 回调与控件状态。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PantryConsumeGroupUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val bakery: MerchantProfile = TestFixtures.merchantProfile(id = "bakery", name = "山谷面包房")
    private val today = 20_000

    private fun pantryItem(
        id: String,
        name: String,
        quantity: Int,
        expiresOn: Int?,
        createdAt: Long = 1L,
    ) = PantryItem(
        id = id,
        merchantId = "bakery",
        itemName = name,
        quantity = quantity,
        unit = "袋",
        storageType = PantryStorageType.FREEZER,
        producedOnEpochDay = null,
        expiresOnEpochDay = expiresOn,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        sourceLabel = null,
        depletedAtEpochMillis = if (quantity == 0) 1L else null,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = createdAt,
    )

    @Test
    fun groupConsumeForwardsWholeBatchGroupToHost() {
        val a = pantryItem("a", "原味贝果", quantity = 3, expiresOn = today + 1, createdAt = 100L)
        val b = pantryItem("b", "原味贝果", quantity = 2, expiresOn = today + 5, createdAt = 200L)
        var forwarded: List<PantryItem> = emptyList()

        mount(
            stock = listOf(a, b),
            onConsumeGroup = { batches ->
                forwarded = batches
                PantryConsumeGroupSnapshot("g-1", emptyList(), 1L)
            },
        )

        composeRule.onNodeWithTag("pantry_group_consume_a").performClick()

        assertThat(forwarded.map { it.id }).containsExactly("a", "b")
    }

    @Test
    fun adjustDialogOpensWithReasonChoiceAndSaves() {
        val a = pantryItem("a", "原味贝果", quantity = 3, expiresOn = today + 1)
        var saved: Triple<PantryItem, Int, PantryConsumeReason>? = null

        mount(
            stock = listOf(a),
            onAdjustStock = { item, qty, reason -> saved = Triple(item, qty, reason) },
        )

        composeRule.onNodeWithTag("pantry_adjust_a").performClick()
        composeRule.onNodeWithTag("pantry_adjust_title").assertIsDisplayed()

        composeRule.onNodeWithTag("pantry_adjust_reason_GIFTED").performClick()
        composeRule.onNodeWithTag("pantry_adjust_quantity_input").performTextReplacement("2")
        composeRule.onNodeWithTag("pantry_adjust_save").performClick()

        assertThat(saved!!.first.id).isEqualTo("a")
        assertThat(saved!!.second).isEqualTo(2)
        assertThat(saved!!.third).isEqualTo(PantryConsumeReason.GIFTED)
    }

    @Test
    fun depletedBatchConsumeButtonIsDisabledInPlace() {
        val old = pantryItem("old", "临期面包", quantity = 0, expiresOn = today - 2)
        val fresh = pantryItem("fresh", "原味贝果", quantity = 3, expiresOn = today + 3)

        mount(stock = listOf(old, fresh))

        composeRule.onNodeWithTag("pantry_consume_old").assertIsNotEnabled()
        composeRule.onNodeWithTag("pantry_consume_fresh").assertIsEnabled()
    }

    @Test
    fun expiredOnlyGroupConsume_opensAdjustDialogWithDiscardReasonAndAllowsZero() {
        val a = pantryItem("a", "过期贝果", quantity = 2, expiresOn = today - 2, createdAt = 100L)
        val b = pantryItem("b", "过期贝果", quantity = 1, expiresOn = today - 1, createdAt = 200L)
        var groupCalled = false
        var saved: Triple<PantryItem, Int, PantryConsumeReason>? = null

        mount(
            stock = listOf(a, b),
            onConsumeGroup = {
                groupCalled = true
                PantryConsumeGroupSnapshot("g-1", emptyList(), 1L)
            },
            onAdjustStock = { item, qty, reason -> saved = Triple(item, qty, reason) },
        )

        composeRule.onNodeWithTag("pantry_group_consume_a").performClick()

        assertThat(groupCalled).isFalse()
        composeRule.onNodeWithTag("pantry_adjust_title").assertIsDisplayed()
        composeRule.onNode(hasText("过期丢弃")).assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_adjust_save").performClick()

        assertThat(saved!!.first.id).isEqualTo("a")
        assertThat(saved!!.second).isEqualTo(0)
        assertThat(saved!!.third).isEqualTo(PantryConsumeReason.DISCARDED)
    }

    private fun mount(
        stock: List<PantryItem>,
        onConsumeGroup: suspend (List<PantryItem>) -> PantryConsumeGroupSnapshot? = { null },
        onAdjustStock: suspend (PantryItem, Int, PantryConsumeReason) -> Unit = { _, _, _ -> },
    ) {
        composeRule.setThemedContent {
            PantryTabContent(
                stock = stock,
                depleted = emptyList(),
                merchants = listOf(bakery),
                replenishment = emptyList<ReplenishmentEntry>(),
                todayEpochDay = today,
                contentPadding = PaddingValues(0.dp),
                onConsume = { false },
                onConsumeGroup = onConsumeGroup,
                onUndo = { false },
                onSaveDraft = {},
                onEditStock = { _, _ -> },
                onAdjustStock = onAdjustStock,
                onOpenMerchant = {},
                onOpenActivity = {},
                onLogMeal = {},
                onLaunchReplenishment = {},
                onStapleFromPantry = {},
                spaceSnapshot = PantrySpaceSnapshot(zones = emptyList(), inflightOrders = emptyList()),
                onSetSpaceStatus = { _, _ -> },
                onSetSpaceCap = { _, _ -> },
                onSetSpaceNote = { _, _ -> },
            )
        }
    }
}
