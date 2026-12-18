package com.campuseats.ui.eat

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.recommend.BookableMealActivity
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.testutil.setScrollableThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class EatDecisionSectionUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firstTapRevealsTheTopCardAndShowsRoundLimitedProgressAndEvidence() {
        val profiles = List(8) { index ->
            merchantProfile(id = "m-$index", name = "商家$index", supplyMode = SupplyMode.DELIVERY)
        }
        val recommendations = profiles.mapIndexed { index, profile ->
            Recommendation(
                profile = profile,
                score = 10.0 - index,
                reasons = listOf(RecommendationReason.NeverEaten),
                lastEatenAtEpochMillis = null,
                referencePriceCents = null,
                recentGoodCount = 0,
                urgentCutoffAtEpochMillis = null,
            )
        }
        val flips = mutableListOf<Int>()

        composeRule.setScrollableThemedContent {
            val deck = remember { MealDeck(sample = { 0.0 }) }
            EatDecisionSection(
                recommendations = recommendations,
                groups = emptyList(),
                filters = com.campuseats.recommend.RecommendationFilters(),
                merchants = profiles,
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                alternatives = listOf("m-1" to null),
                onFlip = { flips += 1 },
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.onNodeWithText("点牌揭晓").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_recommendation_name").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_reveal_action").performClick()

        composeRule.onNodeWithTag("eat_recommendation_name").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_deck_progress").assert(hasText("1 / 5"))
        composeRule.onNodeWithTag("eat_reason_list").assertIsDisplayed()
        composeRule.onNodeWithText("还没打过卡，正好试试").assertIsDisplayed()
        assertThat(flips).hasSize(1)

        composeRule.onNodeWithTag("meal_compare_alternatives").performClick()
        composeRule.onNodeWithTag("meal_alternative_comparison").assertIsDisplayed()
        composeRule.onNodeWithText("商家1").assertIsDisplayed()
        composeRule.onNodeWithText("上次实付：暂无记录").assertIsDisplayed()
    }

    @Test
    fun expiredSavedSessionAppearsAsUnavailableInTheSharedComparisonDialog() {
        val profile = merchantProfile(id = "stale-merchant", name = "过期团餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL)
        val stale = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = 5L,
            session = BookableMealActivity(
                merchantId = "stale-merchant",
                mealDateEpochDay = 1L,
                mealSlot = CampusMealSlot.LUNCH,
                activityId = "stale-session",
                cutoff = 5L,
                summary = "今日菜单",
            ),
        )
        var reviewedSession: String? = null

        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(stale),
                groups = emptyList(),
                filters = com.campuseats.recommend.RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                alternatives = listOf("stale-merchant" to "stale-session"),
                nowEpochMillis = 10L,
                onSession = { reviewedSession = it },
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.onNodeWithTag("meal_compare_alternatives").performClick()
        composeRule.onNodeWithTag("meal_alternative_comparison").assertIsDisplayed()
        composeRule.onNodeWithText("已截单或当前不可订，仅供回看").assertIsDisplayed()
        composeRule.onNodeWithText("回看场次").performClick()
        assertThat(reviewedSession).isEqualTo("stale-session")
    }
}
