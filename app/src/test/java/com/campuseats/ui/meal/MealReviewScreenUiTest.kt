package com.campuseats.ui.meal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class MealReviewScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2025-10-10T12:00:00+08:00").toEpochMilli()

    private fun at(day: Int, hour: Int, minute: Int): Long =
        Instant.parse("2025-10-${day.toString().padStart(2, '0')}T${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}:00+08:00")
            .toEpochMilli()

    private fun record(
        id: String,
        merchantId: String?,
        eatenAt: Long?,
        priceCents: Long?,
        slot: MealSlot? = null,
        items: List<String> = listOf("双拼"),
        gifted: Boolean = false,
    ) = MealRecord(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        eatenAtEpochMillis = eatenAt,
        mealSlot = slot,
        itemNames = items,
        paidPriceCents = priceCents,
        couponNote = null,
        sentiment = null,
        reviewNote = null,
        photoPaths = emptyList(),
        gifted = gifted,
        createdAtEpochMillis = eatenAt ?: 1L,
        updatedAtEpochMillis = eatenAt ?: 1L,
    )

    private val records = listOf(
        record("r1", "m-a", at(9, 12, 0), 1380, MealSlot.LUNCH, listOf("双拼")),
        record("r2", "m-b", at(9, 19, 30), 2000, MealSlot.DINNER, listOf("粥")),
        record("r3", "m-a", at(8, 12, 20), null, MealSlot.LUNCH, listOf("面")),
        record("r4", "m-a", at(9, 13, 0), 0, MealSlot.SNACK, listOf("甜品"), gifted = true),
    )
    private val names = mapOf("m-a" to "甜品商家A", "m-b" to "面包商家B")

    @Test
    fun showsSummaryAndTraceableRecords() {
        var edited: MealRecord? = null
        composeRule.setThemedContent {
            MealReviewScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = { edited = it },
                onBack = {},
            )
        }

        composeRule.onNodeWithText("用餐复盘").assertIsDisplayed()
        composeRule.onNodeWithTag("review_stat_meals").assertIsDisplayed()
        composeRule.onNodeWithText("¥33.80").assertIsDisplayed()
        composeRule.onNodeWithText("¥16.90").assertIsDisplayed()
        composeRule.onNodeWithTag("review_record_r1").assertIsDisplayed()
        composeRule.onNodeWithTag("review_record_r4").assertIsDisplayed()

        composeRule.onNodeWithTag("review_record_r2").performClick()
        assertThat(edited?.id).isEqualTo("r2")
    }

    @Test
    fun hidesAmountsWhenEnabled() {
        composeRule.setThemedContent {
            MealReviewScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = true,
                onEditRecord = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("¥33.80").assertDoesNotExist()
        composeRule.onNodeWithText("¥16.90").assertDoesNotExist()
        composeRule.onNodeWithTag("review_record_r1").assertIsDisplayed()
    }

    @Test
    fun showsHonestEmptyState() {
        composeRule.setThemedContent {
            MealReviewScreen(
                records = emptyList(),
                merchantNames = emptyMap(),
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithTag("review_empty").assertIsDisplayed()
    }

    @Test
    fun switchesPeriod() {
        composeRule.setThemedContent {
            MealReviewScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithTag("review_period_MONTH").performClick()
        composeRule.onNodeWithTag("review_period_MONTH").assertIsDisplayed()
    }

    @Test
    fun showsPurchaseBreakdownAndAllowsOpeningPantryEntry() {
        val pantryItem = com.campuseats.storage.PantryItem(
            id = "p-1",
            merchantId = "m-b",
            itemName = "全麦贝果",
            quantity = 4,
            purchasedQuantity = 4,
            allocatedPaidCents = 4800L,
            unit = "袋",
            storageType = com.campuseats.storage.PantryStorageType.FREEZER,
            producedOnEpochDay = null,
            expiresOnEpochDay = null,
            referencePriceCents = 1200L,
            sourceOrderId = null,
            note = null,
            depletedAtEpochMillis = null,
            createdAtEpochMillis = at(8, 15, 0),
            updatedAtEpochMillis = at(8, 15, 0),
        )
        var clickedPantryId: String? = null
        composeRule.setThemedContent {
            MealReviewScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onBack = {},
                pantry = listOf(pantryItem),
                onEditPantryItem = { clickedPantryId = it.id },
            )
        }

        composeRule.onNodeWithTag("review_spent_breakdown").assertIsDisplayed()
        composeRule.onNodeWithText("支出构成：用餐 ¥33.80 · 采购 ¥48.00").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("review_purchase_section"))
        composeRule.onNodeWithTag("review_purchase_section").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("review_purchase_pantry:p-1"))
        composeRule.onNodeWithTag("review_purchase_pantry:p-1").assertIsDisplayed().performClick()
        assertThat(clickedPantryId).isEqualTo("p-1")
    }
}
