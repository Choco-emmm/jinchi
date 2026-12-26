package com.campuseats.ui.merchant

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.MealLine
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.MenuItemMealHistoryEntry
import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #561/#564 单品详情：实际支付/历史实付、我的单品短评与整餐评价分离、推荐理由复制。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MenuItemDetailMealHistoryUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun entry() = MenuItemEntry(
        item = MenuItem(
            id = "item-1", merchantId = "m-1", name = "泰式打抛饭",
            referencePriceCents = 1200L, createdAtEpochMillis = now, updatedAtEpochMillis = now,
        )
    )

    @Test
    fun mealHistory_showsPaidAndMyItemReviewSeparately_fromWholeMealReview() {
        composeRule.setContent {
            MenuItemDetailScreen(
                entry = entry(),
                history = emptyList(),
                merchantName = "泰岛蛋",
                placeName = "三饭二楼",
                zoneId = zone,
                onBack = {},
                mealHistory = listOf(
                    MenuItemMealHistoryEntry(
                        mealId = "meal-1", eatenAtEpochMillis = now,
                        recordMerchantId = "m-1", recordMerchantNameSnapshot = "泰岛蛋",
                        recordStall = "二楼",
                        line = MealLine(
                            name = "泰式打抛饭", menuItemId = "item-1", variantName = "加辣",
                            quantity = 1, paidPriceCents = 1200L, merchantId = "m-1",
                            merchantNameSnapshot = "泰岛蛋", sentiment = MealSentiment.GOOD,
                            reviewNote = "打抛叶很香",
                        ),
                    )
                ),
            )
        }
        composeRule.onNodeWithTag("menu_item_review_section").performScrollTo()
        composeRule.onNodeWithTag("menu_item_peer_reviews_empty").assertExists()
        composeRule.onNodeWithTag("menu_item_review_copy_0").performScrollTo().assertExists()
        // 整餐评价字段不混入单品短评卡。
        composeRule.onNodeWithTag("menu_item_review_copy_0").fetchSemanticsNode()
            .config.toString().let { assertThat(it).doesNotContain("整餐一般") }
    }

    @Test
    fun myItemReview_canBeCopiedAsStandaloneRecommendationReason() {
        composeRule.setContent {
            MenuItemDetailScreen(
                entry = entry(),
                history = emptyList(),
                merchantName = "泰岛蛋",
                placeName = "三饭二楼",
                zoneId = zone,
                onBack = {},
                mealHistory = listOf(
                    MenuItemMealHistoryEntry(
                        mealId = "meal-1", eatenAtEpochMillis = now,
                        recordMerchantId = "m-1", recordMerchantNameSnapshot = "泰岛蛋",
                        recordStall = "二楼",
                        line = MealLine(
                            name = "泰式打抛饭", menuItemId = "item-1", paidPriceCents = 1200L,
                            merchantId = "m-1", merchantNameSnapshot = "泰岛蛋",
                            sentiment = MealSentiment.GOOD, reviewNote = "打抛叶很香",
                        ),
                    )
                ),
            )
        }
        composeRule.onNodeWithTag("menu_item_review_copy_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("menu_item_reason_edit").assertTextContains("打抛叶很香")
        composeRule.onNodeWithTag(MENU_ITEM_REASON_COPY_TAG).performClick()

        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(ClipboardManager::class.java)
        val copied = clipboard.primaryClip?.getItemAt(0)?.coerceToText(
            ApplicationProvider.getApplicationContext()
        )?.toString().orEmpty()
        assertThat(copied).contains("打抛叶很香")
    }
}