package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B26（#520）存放空间：温区筛选含「未设置」；空状态不阻断添加入口操作。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PantrySpaceFilterUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val bakery: MerchantProfile = TestFixtures.merchantProfile(id = "bakery", name = "山谷面包房")
    private val today = 20_000

    private fun pantryItem(
        id: String,
        name: String,
        zone: PantryStorageType,
        createdAt: Long = 1L,
    ) = PantryItem(
        id = id,
        merchantId = "bakery",
        itemName = name,
        quantity = 1,
        unit = "袋",
        storageType = zone,
        producedOnEpochDay = null,
        expiresOnEpochDay = today + 5,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        sourceLabel = null,
        depletedAtEpochMillis = null,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = createdAt,
    )

    @Test
    fun unsetZoneFilter_listsOnlyUnsetItemsAndOtherZonesRemainFilterable() {
        val fridge = pantryItem("f-1", "冷藏奶", PantryStorageType.FRIDGE)
        val unset = pantryItem("u-1", "散装干货", PantryStorageType.UNSET)

        mount(stock = listOf(fridge, unset))

        composeRule.onNodeWithTag("pantry_card_f-1").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_u-1").assertIsDisplayed()

        composeRule.onNodeWithTag("pantry_zone_menu").performClick()
        composeRule.onNodeWithTag("pantry_zone_UNSET").performClick()
        composeRule.onNodeWithTag("pantry_card_u-1").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_f-1").assertDoesNotExist()

        composeRule.onNodeWithTag("pantry_zone_menu").performClick()
        composeRule.onNodeWithTag("pantry_zone_FRIDGE").performClick()
        composeRule.onNodeWithTag("pantry_card_f-1").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_u-1").assertDoesNotExist()
    }

    @Test
    fun emptyState_keepsAddAndImportActionsAvailable() {
        mount(stock = emptyList())

        // 空状态提示存在，但不遮挡 / 禁用手动录入与截图入库入口（截图入库收在「更多」面板内）。
        composeRule.onNodeWithTag("pantry_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_add_button").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.onNodeWithTag("pantry_import_button").assertIsDisplayed()
    }

    private fun mount(stock: List<PantryItem>) {
        composeRule.setThemedContent {
            PantryTabContent(
                stock = stock,
                depleted = emptyList(),
                merchants = listOf(bakery),
                replenishment = emptyList<ReplenishmentEntry>(),
                todayEpochDay = today,
                contentPadding = PaddingValues(0.dp),
                onConsume = { false },
                onConsumeGroup = { _ -> PantryConsumeGroupSnapshot("g-1", emptyList(), 1L) },
                onUndo = { false },
                onSaveDraft = {},
                onEditStock = { _, _ -> },
                onAdjustStock = { _, _, _ -> },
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
