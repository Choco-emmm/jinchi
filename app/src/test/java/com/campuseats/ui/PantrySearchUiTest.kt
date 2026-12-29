package com.campuseats.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantryStorageType
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.pantry.PantryTabContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PantrySearchUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val currentBatch = pantryItem("current", "原味贝果", merchantId = "bakery")
    private val otherCurrentBatch = pantryItem("other-current", "燕麦")
    private val historicalBatch = pantryItem("history", "贝果旧批次", merchantId = "bakery")
    private val merchant = TestFixtures.merchantProfile(
        id = "bakery",
        name = "山谷面包房",
        aliases = listOf("麦香坊"),
    )

    @Test
    fun keywordFiltersBothListsAndSurvivesSwitchingBetweenThem() {
        setPantryContent()

        composeRule.onNodeWithContentDescription("搜索囤货").performClick()
        composeRule.onNodeWithTag("pantry_search_input").performTextInput("麦香坊")
        composeRule.onNodeWithTag("pantry_card_current").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_other-current").assertDoesNotExist()

        composeRule.onNodeWithTag("pantry_partition_history").performClick()
        composeRule.onNodeWithTag("pantry_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_history").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_partition_pantry").performClick()
        composeRule.onNodeWithTag("pantry_card_current").assertIsDisplayed()

        composeRule.onNodeWithTag("pantry_search_clear").performClick()
        composeRule.onNodeWithTag("pantry_card_current").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_card_other-current").assertIsDisplayed()
    }

    @Test
    fun unmatchedSearchHasDistinctEmptyStateAndCanBeCleared() {
        setPantryContent()

        composeRule.onNodeWithContentDescription("搜索囤货").performClick()
        composeRule.onNodeWithTag("pantry_search_input").performTextInput("找不到的商品")
        composeRule.onNodeWithText("没有匹配的囤货").assertIsDisplayed()
        composeRule.onNodeWithText("当前没有现货").assertDoesNotExist()
        composeRule.onNodeWithTag("pantry_search_clear_empty").performClick()
        composeRule.onNodeWithTag("pantry_card_current").assertIsDisplayed()
    }

    @Test
    fun quickActionReceivesTheFilteredBatch() {
        var consumed: PantryItem? = null
        setPantryContent(onConsume = { consumed = it; true })

        composeRule.onNodeWithContentDescription("搜索囤货").performClick()
        composeRule.onNodeWithTag("pantry_search_input").performTextInput("麦香坊")
        composeRule.onNodeWithTag("pantry_consume_current").performClick()

        org.junit.Assert.assertSame(currentBatch, consumed)
    }

    private fun setPantryContent(onConsume: suspend (PantryItem) -> Boolean = { true }) {
        composeRule.setThemedContent {
            PantryTabContent(
                stock = listOf(currentBatch, otherCurrentBatch),
                depleted = listOf(historicalBatch),
                merchants = listOf(merchant),
                replenishment = emptyList(),
                todayEpochDay = 20_000,
                contentPadding = PaddingValues(0.dp),
                onConsume = onConsume,
                onConsumeGroup = { null },
                onUndo = { true },
                onSaveDraft = {},
                onEditStock = { _, _ -> },
                onAdjustStock = { _, _, _ -> },
                onOpenMerchant = {},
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

    private fun pantryItem(
        id: String,
        name: String,
        merchantId: String? = null,
    ) = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = name,
        quantity = 1,
        unit = "份",
        storageType = PantryStorageType.FRIDGE,
        producedOnEpochDay = null,
        expiresOnEpochDay = null,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        depletedAtEpochMillis = null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )
}
