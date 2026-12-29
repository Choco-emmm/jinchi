package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import com.campuseats.testutil.waitForCondition
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.InflightLine
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.testutil.waitForText
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.ReplenishmentReason
import com.campuseats.storage.TrackedItem
import com.campuseats.storage.TrackedItemTag
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PantryBatchingUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val bakery: MerchantProfile = TestFixtures.merchantProfile(id = "bakery", name = "山谷面包房")
    private val today = 20_000

    private val stock = listOf(
        pantryItem(
            id = "a", name = "原味贝果", merchantId = "bakery", unit = "袋",
            zone = PantryStorageType.FREEZER, quantity = 3, expiresOn = today + 5, createdAt = 100L,
        ),
        pantryItem(
            id = "b", name = "原味贝果", merchantId = "bakery", unit = "袋",
            zone = PantryStorageType.FREEZER, quantity = 2, expiresOn = today + 12, createdAt = 200L,
        ),
        pantryItem(
            id = "c", name = "核桃", merchantId = null, unit = "份", sourceLabel = "老家寄的",
            zone = PantryStorageType.ROOM_TEMP, quantity = 1, expiresOn = null,
        ),
    )
    private val depleted = listOf(
        pantryItem(
            id = "old", name = "贝果旧批次", merchantId = "bakery", unit = "份",
            zone = PantryStorageType.FRIDGE, quantity = 0, expiresOn = today - 2,
        ),
    )
    private val replenishment = listOf(
        ReplenishmentEntry(
            tracked = TrackedItem(
                id = "wish-1",
                merchantId = "bakery",
                itemName = "想尝鲜奶",
                tag = TrackedItemTag.WANT_TO_TRY,
                targetPriceNote = null,
                createdAtEpochMillis = 1L,
                updatedAtEpochMillis = 1L,
            ),
            profile = bakery,
            reason = ReplenishmentReason.WANT_TO_TRY,
        ),
    )
    private val snapshot = PantrySpaceSnapshot(
        zones = emptyList(),
        inflightOrders = listOf(
            InflightOrderEntry(
                orderId = "o-1", activityId = "a-1", merchantId = "bakery",
                merchantName = "线上面包房", itemNames = listOf("贝果"), totalItemCount = 2,
                shipLabel = "预计收货 12/15", awaitingImport = false,
            ),
        ),
        receivedOrders = listOf(
            InflightOrderEntry(
                orderId = "o-2", activityId = "a-2", merchantId = "bakery",
                merchantName = "待入库吐司社", itemNames = listOf("吐司"), totalItemCount = 1,
                shipLabel = null, awaitingImport = true,
                state = com.campuseats.storage.OrderFulfillmentState.AWAITING_IMPORT,
                order = GroupBuyOrder(
                    id = "o-2", activityId = "a-2", items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                    totalPaidCents = null, totalManuallyOverridden = false,
                    shipDateEpochDay = null, courier = null, origin = null,
                    createdAtEpochMillis = 100L, updatedAtEpochMillis = 200L, received = true,
                ),
                lines = listOf(InflightLine("吐司", quantity = 1, received = 1, imported = 0)),
            ),
        ),
    )

    @Test
    fun partitionsSwitchBetweenPantryInflightWantHistory() {
        var openedActivity: String? = null
        mount { openedActivity = it }

        composeRule.onNodeWithTag("pantry_partition_inflight").performClick()
        composeRule.onNodeWithText("收到的先入柜").assertIsDisplayed()
        composeRule.onNodeWithText("全部入库").assertIsDisplayed()
        composeRule.onNodeWithText("其他 1 单").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_inflight_card_o-1").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_inflight_card_o-2").assertIsDisplayed()

        composeRule.onNodeWithText("全部入库").performClick()
        composeRule.waitForText("待入库吐司社 · 确认收货入库").assertIsDisplayed()
        composeRule.onNodeWithText("吐司 · 已收 1/1").assertIsDisplayed()
        composeRule.onNodeWithText("确认入库 1 件").assertIsDisplayed()
        composeRule.onNodeWithText("查看原订单 ›").performClick()
        composeRule.waitForIdle()
        assertThat(openedActivity).isEqualTo("a-2")

        composeRule.onNodeWithTag("pantry_partition_want").performClick()
        composeRule.onNodeWithText("想尝试").assertIsDisplayed()
        composeRule.onNodeWithText("  1 样").assertIsDisplayed()
        composeRule.onNodeWithText("想尝鲜奶").assertIsDisplayed()

        composeRule.onNodeWithTag("pantry_partition_history").performClick()
        composeRule.onNodeWithTag("pantry_card_old").assertIsDisplayed()
    }

    @Test
    fun sameSpecBatchesShowTotalsAndOpenBatchSheet() {
        mount()

        composeRule.onNodeWithTag("pantry_group_a").assertIsDisplayed()
        // 货架卡片分别展示总余量、批次数角标与最近到期日。
        composeRule.onNodeWithTag("pantry_adjust_a").assert(hasText("5 袋"))
        composeRule.onNodeWithText("5 天后到期 · 2 批 ›").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_a").assertDoesNotExist()
        composeRule.onNodeWithText("原味贝果").performClick()
        composeRule.waitForCondition("批次面板展开") {
            composeRule.onNodeWithTag("pantry_batch_sheet").isDisplayed()
        }
        composeRule.onNodeWithTag("pantry_batch_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("共 5 袋 · 2 批", substring = true).assertIsDisplayed()
        // 展开后逐批数量 / 日期 / 价格可查。
        composeRule.onNodeWithTag("pantry_card_a").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_b").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_batch_close").performClick()
        composeRule.onNodeWithTag("pantry_batch_sheet").assertDoesNotExist()
        // 不同来源 / 品名不强并，单批直接渲染扁平卡片，不再包外层组头和重复扣减按钮。
        composeRule.onNodeWithTag("pantry_group_c").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_c").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_group_consume_c").assertDoesNotExist()
        composeRule.onNodeWithTag("pantry_group_expand_c").assertDoesNotExist()
        // 顶部统一分区芯片已承接现货/历史切换，不再重复渲染第二排现货/历史开关。
        composeRule.onNodeWithTag("pantry_toggle_stock").assertDoesNotExist()
        composeRule.onNodeWithTag("pantry_toggle_depleted").assertDoesNotExist()
    }

    @Test
    fun nameSortOrdersGroupsByDisplayName() {
        mount()

        composeRule.onNodeWithTag("pantry_sort_menu").performClick()
        composeRule.onNodeWithTag("pantry_sort_NAME").performClick()

        val expectedFirst = listOf("核桃", "原味贝果").minBy { it.lowercase() }
        val firstTag = if (expectedFirst == "核桃") "pantry_group_c" else "pantry_group_a"
        val otherTag = if (firstTag == "pantry_group_c") "pantry_group_a" else "pantry_group_c"
        val first = composeRule.onNodeWithTag(firstTag).fetchSemanticsNode().boundsInRoot
        val other = composeRule.onNodeWithTag(otherTag).fetchSemanticsNode().boundsInRoot
        assertThat(first.top).isLessThan(other.top)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longNameInEditorDialogIsFullyReadableWithoutOverflow() {
        val longName = "手工烘焙低糖少油早餐家庭分享装独立包装每日现做限量供应斑斓素米".repeat(2)
        val item = pantryItem(
            id = "long", name = longName, merchantId = "bakery", unit = "份",
            zone = PantryStorageType.FRIDGE, quantity = 3, expiresOn = today + 9,
        )
        composeRule.setThemedContent {
            PantryEditorDialog(
                existing = item,
                merchants = listOf(bakery),
                todayEpochDay = today,
                onDismiss = {},
                onSave = {},
            )
        }

        val name = composeRule.onNodeWithTag("pantry_name_input").assert(hasText(longName))
        val layouts = mutableListOf<TextLayoutResult>()
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertThat(layout.lineCount).isGreaterThan(1)
        assertThat(layout.getLineEnd(layout.lineCount - 1)).isEqualTo(longName.length)
        assertThat(layout.hasVisualOverflow).isFalse()
    }

    private fun mount(onOpenActivity: (String) -> Unit = {}) {
        composeRule.setThemedContent {
            PantryTabContent(
                stock = stock,
                depleted = depleted,
                merchants = listOf(bakery),
                replenishment = replenishment,
                todayEpochDay = today,
                contentPadding = PaddingValues(0.dp),
                onConsume = { false },
                onConsumeGroup = { null },
                onUndo = { false },
                onSaveDraft = {},
                onEditStock = { _, _ -> },
                onAdjustStock = { _, _, _ -> },
                onOpenMerchant = {},
                onOpenActivity = onOpenActivity,
                onLogMeal = {},
                onLaunchReplenishment = {},
                onStapleFromPantry = {},
                spaceSnapshot = snapshot,
                onSetSpaceStatus = { _, _ -> },
                onSetSpaceCap = { _, _ -> },
                onSetSpaceNote = { _, _ -> },
            )
        }
    }

    private fun pantryItem(
        id: String,
        name: String,
        merchantId: String?,
        unit: String,
        zone: PantryStorageType,
        quantity: Int,
        expiresOn: Int?,
        createdAt: Long = 1L,
        sourceLabel: String? = null,
    ) = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = name,
        quantity = quantity,
        unit = unit,
        storageType = zone,
        producedOnEpochDay = null,
        expiresOnEpochDay = expiresOn,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = null,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = createdAt,
    )
}
