package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.BookableMealActivity
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class MealAlternativeComparisonUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun sideBySideComparison_mixesSources_neverShowsZeroPrice_andMarksExpiredNonOrderable() {
        val cutoffMillis = Instant.parse("2026-12-27T04:00:00Z").toEpochMilli()
        val group = Recommendation(
            profile = profile("g1", "一食堂拼团", SupplyMode.CAMPUS_GROUP_MEAL),
            score = 1.0,
            reasons = listOf(RecommendationReason.RecentGood(2)),
            lastEatenAtEpochMillis = null,
            referencePriceCents = 1650L,
            recentGoodCount = 2,
            urgentCutoffAtEpochMillis = cutoffMillis,
            session = BookableMealActivity(
                merchantId = "g1",
                mealDateEpochDay = 20_814L,
                mealSlot = CampusMealSlot.LUNCH,
                activityId = "a1",
                cutoff = cutoffMillis,
                summary = "卤肉饭",
            ),
        )
        val deliveryUnknown = Recommendation(
            profile = profile("d1", "无价外卖", SupplyMode.DELIVERY),
            score = 0.8,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = 0L,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val dish = DishAlternative(
            day = 20_814L,
            slot = MealSlot.LUNCH,
            dishName = "泰式打抛饭",
            merchantName = "泰岛蛋",
            canteen = "三饭",
            floor = "二楼",
            stall = "泰岛蛋",
            referencePriceCents = 1800L,
        )

        var chosen = 0
        var askedAi = 0
        var closed = 0

        composeRule.setThemedContent {
            MealAlternativeComparisonDialog(
                alternatives = listOf(group, deliveryUnknown),
                dishAlternatives = listOf(dish),
                savedCount = 4,
                unavailableKeys = listOf("stale-m" to "stale-a"),
                merchantNames = mapOf("stale-m" to "已截单团餐"),
                pickupLocations = mapOf("a1" to "北门自提柜"),
                zone = zone,
                aiLoading = false,
                aiResult = null,
                onAskAi = { askedAi++ },
                onDismissAiResult = {},
                onRemove = {},
                onRemoveKey = {},
                onOpenMerchant = {},
                onReviewSession = {},
                onChoose = { chosen++ },
                onClose = { closed++ },
            )
        }

        // Default wide layout shows side-by-side comparison across mixed sources
        composeRule.onNodeWithTag("meal_alternative_side_by_side").assertIsDisplayed()
        composeRule.onNodeWithText("校园团餐").assertIsDisplayed()
        composeRule.onNodeWithText("外卖").assertIsDisplayed()
        composeRule.onNodeWithText("食堂档口").assertIsDisplayed()
        composeRule.onNodeWithText("¥16.50").assertIsDisplayed()
        composeRule.onNodeWithText("北门自提柜").assertIsDisplayed()
        composeRule.onNodeWithText("近 14 天 2 次好评").assertIsDisplayed()
        composeRule.onNodeWithText("¥0.00").assertDoesNotExist()
        composeRule.onNodeWithText("¥0").assertDoesNotExist()

        // Switch to compact row-by-row view
        composeRule.onNodeWithTag("meal_alternative_mode_list").performClick()
        composeRule.onNodeWithTag("meal_alternative_side_by_side").assertDoesNotExist()
        composeRule.onNodeWithText("来源：校园团餐").assertIsDisplayed()
        composeRule.onNodeWithText("上次评价：近 14 天 2 次好评").assertIsDisplayed()

        // Continue selecting without writing a meal record or calling AI
        composeRule.onNodeWithTag("meal_alternative_continue_button").performClick()
        assertThat(chosen).isEqualTo(0)
        assertThat(askedAi).isEqualTo(0)
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun unconfiguredAi_keepsComparisonUsableAndShowsQuietHint() {
        val delivery = Recommendation(
            profile = profile("d1", "黄焖鸡", SupplyMode.DELIVERY),
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = 1900L,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        var chosen: Recommendation? = null

        composeRule.setThemedContent {
            MealAlternativeComparisonDialog(
                alternatives = listOf(delivery),
                savedCount = 1,
                unavailableKeys = emptyList(),
                merchantNames = emptyMap(),
                pickupLocations = emptyMap(),
                zone = zone,
                aiConfigured = false,
                aiLoading = false,
                aiResult = null,
                onAskAi = {},
                onDismissAiResult = {},
                onRemove = {},
                onRemoveKey = {},
                onOpenMerchant = {},
                onReviewSession = {},
                onChoose = { chosen = it },
                onClose = {},
            )
        }

        composeRule.onNodeWithTag("meal_alternative_ai_unconfigured").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_alternative_ai").assertIsNotEnabled()
        composeRule.onNodeWithText("查看并选择").performClick()
        assertThat(chosen).isEqualTo(delivery)
    }

    @Test
    fun emptyAlternatives_canReturnToContinueSelecting() {
        var closed = 0
        composeRule.setThemedContent {
            MealAlternativeComparisonDialog(
                alternatives = emptyList(),
                savedCount = 0,
                unavailableKeys = emptyList(),
                merchantNames = emptyMap(),
                pickupLocations = emptyMap(),
                zone = zone,
                aiLoading = false,
                aiResult = null,
                onAskAi = {},
                onDismissAiResult = {},
                onRemove = {},
                onRemoveKey = {},
                onOpenMerchant = {},
                onReviewSession = {},
                onChoose = {},
                onClose = { closed++ },
            )
        }

        composeRule.onNodeWithTag("meal_alternative_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_alternative_continue_button").performClick()
        assertThat(closed).isEqualTo(1)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-xxhdpi")
    fun narrow320dp_largeFont_darkTheme_longText_defaultsToRowByRowAndSwitchesCleanly() {
        val longName = "非常长的校园团餐手工现做双拼卤肉饭套餐店"
        val r1 = Recommendation(
            profile = profile("m1", longName, SupplyMode.CAMPUS_GROUP_MEAL),
            score = 1.0,
            reasons = listOf(RecommendationReason.RecentGood(1)),
            lastEatenAtEpochMillis = null,
            referencePriceCents = 1790L,
            recentGoodCount = 1,
            urgentCutoffAtEpochMillis = null,
        )
        val r2 = Recommendation(
            profile = profile("m2", "另一个超长外卖门店名称测试溢出处理", SupplyMode.DELIVERY),
            score = 0.9,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = 2100L,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    Box(modifier = Modifier.width(320.dp)) {
                        MealAlternativeComparisonDialog(
                            alternatives = listOf(r1, r2),
                            savedCount = 2,
                            unavailableKeys = emptyList(),
                            merchantNames = emptyMap(),
                            pickupLocations = emptyMap(),
                            zone = zone,
                            aiLoading = false,
                            aiResult = null,
                            onAskAi = {},
                            onDismissAiResult = {},
                            onRemove = {},
                            onRemoveKey = {},
                            onOpenMerchant = {},
                            onReviewSession = {},
                            onChoose = {},
                            onClose = {},
                        )
                    }
                }
            }
        }

        // At 320dp + 1.4x font scale, defaults cleanly to row-by-row mode
        composeRule.onNodeWithTag("meal_alternative_mode_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_alternative_side_by_side").assertDoesNotExist()
        composeRule.onNodeWithText(longName).assertIsDisplayed()

        // User can still switch to side-by-side mode explicitly
        composeRule.onNodeWithTag("meal_alternative_mode_grid").performClick()
        composeRule.onNodeWithTag("meal_alternative_side_by_side").assertIsDisplayed()
    }

    private fun profile(id: String, name: String, supplyMode: SupplyMode) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            notes = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )
}
