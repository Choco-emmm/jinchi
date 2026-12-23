package com.campuseats.ui.dish

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.DishDetail
import com.campuseats.storage.DishDetailComposer
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TrackedItem
import com.campuseats.storage.TrackedItemTag
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.home.HomeMeal
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class DishDetailScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleDetail(): DishDetail {
        val profile = MerchantProfile(
            merchant = Merchant(
                id = "c1", name = "泰岛蛋", aliases = emptyList(), supplyMode = SupplyMode.ON_SITE,
                venueKind = OnSiteKind.CANTEEN, stance = MerchantStance.TO_EXPLORE, noteUrl = null,
                school = "广东工业大学", campus = "大学城校区", canteen = "三饭", floor = "二楼", stall = "泰岛蛋",
                isArchived = false, deletedAtEpochMillis = null, createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
            ),
            channels = emptyList(), groups = emptyList(),
        )
        val record = MealRecord(
            id = "r1", merchantId = "c1", channelEntryId = null, eatenAtEpochMillis = 1_700_000_000_000L,
            mealSlot = MealSlot.LUNCH, itemNames = listOf("泰式打抛饭"), paidPriceCents = 1800,
            couponNote = null, sentiment = MealSentiment.GOOD, reviewNote = "香辣够味", photoPaths = emptyList(),
            stall = "泰岛蛋", createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
        )
        val tracked = TrackedItem("t1", "c1", "泰式打抛饭", TrackedItemTag.STAPLE, "15 元", 1, 1)
        val pantry = PantryItem(
            id = "p1", merchantId = "c1", itemName = "泰式打抛饭", quantity = 2, unit = "份",
            storageType = PantryStorageType.FRIDGE, producedOnEpochDay = null, expiresOnEpochDay = null,
            referencePriceCents = 1500, sourceOrderId = null, note = null, sourceLabel = "同学推荐",
            depletedAtEpochMillis = null, createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
        )
        return DishDetailComposer.compose(
            dishName = "泰式打抛饭",
            merchantId = "c1",
            records = listOf(record),
            trackedItems = listOf(tracked),
            pantryItems = listOf(pantry),
            merchants = listOf(profile),
        )
    }

    @Test
    fun showsScenarioSectionsAndAddsAlternativeToTomorrowDinnerWithoutChangingLunch() {
        val detail = sampleDetail()
        val added = mutableListOf<Pair<Long, MealSlot>>()
        var logged = 0
        var back = 0
        val today = 100L

        composeRule.setThemedContent {
            DishDetailScreen(
                detail = detail,
                todayEpochDay = today,
                initialTarget = HomeMeal(today, MealSlot.LUNCH),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = { back += 1 },
                onAddAlternative = { day, slot -> added += day to slot },
                onLogMeal = { logged += 1 },
                onOpenMerchant = {},
            )
        }

        composeRule.onNodeWithTag("dish_detail_title").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_source").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_location").assertIsDisplayed()
        composeRule.onNodeWithText("位置：广东工业大学 · 大学城校区 · 三饭 · 二楼 · 泰岛蛋").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_price").assertIsDisplayed()
        composeRule.onNodeWithText("参考价：¥18.00（按 1 条有价记录）").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_reviews").assertIsDisplayed()
        composeRule.onAllNodesWithText("香辣够味")[0].assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_history").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dish_detail_pantry").performScrollTo().assertIsDisplayed()

        // 默认目标为今天午餐 → 改成明天晚餐。
        composeRule.onNodeWithTag("dish_add_alternative").performClick()
        composeRule.onNodeWithTag("dish_alternative_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_alt_day_1").performClick()
        composeRule.onNodeWithTag("dish_alt_slot_DINNER").performClick()
        composeRule.onNodeWithTag("dish_alt_confirm").performClick()

        assertThat(added).containsExactly(today + 1 to MealSlot.DINNER)
        assertThat(added).doesNotContain(today to MealSlot.LUNCH)

        composeRule.onNodeWithTag("dish_log_meal").performClick()
        assertThat(logged).isEqualTo(1)
        composeRule.onNodeWithTag("dish_detail_back").performClick()
        assertThat(back).isEqualTo(1)
    }

    @Test
    fun emptyDishStillRendersAndCanBeAddedToCurrentMeal() {
        val detail = DishDetailComposer.compose(
            dishName = "查无此菜", merchantId = null, records = emptyList(),
            trackedItems = emptyList(), pantryItems = emptyList(), merchants = emptyList(),
        )
        val added = mutableListOf<Pair<Long, MealSlot>>()
        val today = 200L
        composeRule.setThemedContent {
            DishDetailScreen(
                detail = detail,
                todayEpochDay = today,
                initialTarget = HomeMeal(today, MealSlot.LUNCH),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onAddAlternative = { day, slot -> added += day to slot },
                onLogMeal = {},
                onOpenMerchant = {},
            )
        }
        composeRule.onNodeWithText("来源：我的记录").assertIsDisplayed()
        composeRule.onNodeWithTag("dish_add_alternative").performClick()
        composeRule.onNodeWithTag("dish_alt_confirm").performClick()
        assertThat(added).containsExactly(today to MealSlot.LUNCH)
    }
}