package com.campuseats.ui.eat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.recommend.BookableMealActivity
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.recommend.RecommendationReason
import com.campuseats.recommend.pantryRecommendation
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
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
            val deck = remember { MealDeck() }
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
        composeRule.onNodeWithTag("eat_reason_list").performScrollTo().assertIsDisplayed()
        assertThat(flips).hasSize(1)

        composeRule.onNodeWithTag("meal_compare_alternatives").performClick()
        composeRule.onNodeWithTag("meal_alternative_comparison").assertIsDisplayed()
        composeRule.onNodeWithText("商家1").assertIsDisplayed()
        composeRule.onNodeWithText("上次实付：暂无记录").assertIsDisplayed()
        composeRule.onNodeWithText("暂无菜单，按店铺印象、历史实付和吃过记录比较").assertIsDisplayed()
        composeRule.onNodeWithText("本期价格：未提供").assertDoesNotExist()
    }

    @Test
    fun savedDeliveryAlternativeShowsItsLightweightMenuInComparisonDialog() {
        val profile = merchantProfile(
            id = "menu-merchant",
            name = "有菜单外卖",
            supplyMode = SupplyMode.DELIVERY,
        ).let { base -> base.copy(merchant = base.merchant.copy(menuText = "香辣鸡腿堡 ¥18\n杨枝甘露 ¥12")) }
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )

        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = com.campuseats.recommend.RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                alternatives = listOf("menu-merchant" to null),
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.onNodeWithTag("meal_compare_alternatives").performClick()
        composeRule.onNodeWithText("本期菜单：香辣鸡腿堡 ¥18\n杨枝甘露 ¥12").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_alternative_no_menu_hint").assertDoesNotExist()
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

    @Test
    fun pantryCardCanBeRevealedFilteredAndEatenInOneTapFlow() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.now(zone).toEpochDay().toInt()
        val nowEpochMillis = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val pantry = PantryItem(
            id = "pantry-1",
            merchantId = null,
            itemName = "红烧泡面",
            quantity = 2,
            unit = "桶",
            storageType = PantryStorageType.ROOM_TEMP,
            producedOnEpochDay = null,
            expiresOnEpochDay = today + 1,
            referencePriceCents = 550,
            sourceOrderId = null,
            note = null,
            sourceLabel = "宿舍抽屉",
            depletedAtEpochMillis = null,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )
        val recommendation = pantryRecommendation(pantry, today, "宿舍抽屉")
        val eaten = mutableListOf<PantryItem>()

        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = emptyList(),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                onEatPantry = { eaten += it },
                nowEpochMillis = nowEpochMillis,
                zone = zone,
            )
        }

        composeRule.onNodeWithTag("eat_reveal_action").performClick()
        composeRule.onNodeWithTag("eat_pantry_card").assertIsDisplayed()
        composeRule.onNodeWithText("红烧泡面").assertIsDisplayed()
        composeRule.onNodeWithText("囤货现货").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_conditions_toggle").performClick()
        composeRule.onNodeWithTag("meal_source_PANTRY").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("meal_effective_filters").assert(hasText("只看囤货", substring = true))
        composeRule.onNodeWithText("就吃它").performClick()
        composeRule.onNodeWithTag("pantry_eat_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_eat_confirm").performClick()
        assertThat(eaten).containsExactly(pantry)
    }

    @Test
    fun conditionsPanelExplainsMeaningAndOnlyRedealsWhenChanged() {
        val group = CustomGroup(id = "g-lunch", name = "午饭", sortOrder = 0, createdAtEpochMillis = 1L)
        val profiles = List(6) { index ->
            merchantProfile(
                id = "m-$index",
                name = "商家$index",
                supplyMode = if (index % 2 == 0) SupplyMode.DELIVERY else SupplyMode.CAMPUS_GROUP_MEAL,
                stance = if (index == 0) MerchantStance.FAVORITE else MerchantStance.TO_EXPLORE,
                groups = if (index == 0) listOf(group) else emptyList(),
            )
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
        val deck = MealDeck()
        var filters by mutableStateOf(RecommendationFilters())

        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = recommendations,
                groups = listOf(group),
                filters = filters,
                merchants = profiles,
                onFiltersChange = { filters = it },
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
        composeRule.onNodeWithText("均衡（常吃与尝新兼顾） · 全部来源 · 全部分组 · 全部印象").assertExists()
        composeRule.onNodeWithText("调整本餐条件").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("eat_reveal_action").performScrollTo().performClick()
        composeRule.onNodeWithText("留备选").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(deck.history).hasSize(2)
            assertThat(deck.kept).hasSize(1)
        }

        // 仅展开面板不重发，且面板解释每项条件的含义与改动后的效果。
        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "只影响这一餐，不会改动长期饮食偏好。改动后按新条件重新发牌，已留的本餐备选会保留。",
        ).assertExists()
        composeRule.onNodeWithText(
            "熟悉多推常吃，尝新多推没吃过的；只调整翻牌顺序，不会排除任何商家。",
        ).assertExists()
        composeRule.onNodeWithTag("meal_temporary_demand").assertDoesNotExist()
        composeRule.runOnIdle {
            assertThat(deck.history).hasSize(2)
            assertThat(deck.cursor).isEqualTo(1)
        }

        // 点已选中的条件不重发，面板保持展开。
        composeRule.onNodeWithTag("meal_preference_均衡").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").assertExists()
        composeRule.runOnIdle { assertThat(deck.history).hasSize(2) }

        // 实际修改后收起面板、按新条件开一轮，摘要和备选保留。
        composeRule.onNodeWithTag("meal_preference_尝新").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
        composeRule.onNodeWithText("尝新（多推没吃过的） · 全部来源 · 全部分组 · 全部印象").assertExists()
        composeRule.runOnIdle {
            assertThat(deck.history).hasSize(1)
            assertThat(deck.kept).hasSize(1)
            assertThat(deck.cursor).isEqualTo(0)
        }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_source_DELIVERY").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新（多推没吃过的） · 只看外卖 · 全部分组 · 全部印象").assertExists()
        composeRule.runOnIdle { assertThat(deck.source).isEqualTo(SupplyMode.DELIVERY) }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_filter_group_g-lunch").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新（多推没吃过的） · 只看外卖 · 分组 #午饭 · 全部印象").assertExists()
        composeRule.runOnIdle { assertThat(filters.groupId).isEqualTo("g-lunch") }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_filter_stance_FAVORITE").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新（多推没吃过的） · 只看外卖 · 分组 #午饭 · 印象 收藏").assertExists()
        composeRule.runOnIdle {
            assertThat(filters).isEqualTo(RecommendationFilters(groupId = "g-lunch", stance = MerchantStance.FAVORITE))
            assertThat(deck.history).hasSize(1)
            assertThat(deck.kept).hasSize(1)
        }
    }

    @Test
    fun twoEmptyRoundsOpenTheSharedConditionsPanelAndDismissGuidance() {
        val profile = merchantProfile(id = "m-only", name = "唯一商家", supplyMode = SupplyMode.DELIVERY)
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val deck = MealDeck()
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        fun finishEmptyRound() {
            composeRule.onNodeWithTag("eat_reveal_action").performScrollTo().performClick()
            composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
        }
        finishEmptyRound()
        composeRule.onNodeWithTag("meal_temporary_taste_help").assertDoesNotExist()
        composeRule.onNodeWithTag("meal_next_round").performScrollTo().performClick()
        finishEmptyRound()

        composeRule.onNodeWithTag("meal_temporary_taste_help").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("连续两轮没有留下备选").assertExists()
        composeRule.onNodeWithTag("meal_temporary_adjust").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("meal_temporary_taste_help").assertDoesNotExist()
        composeRule.runOnIdle { assertThat(deck.guidanceDismissed).isTrue() }
    }

    @Test
    fun skipGuidanceIsRememberedWithoutOpeningConditions() {
        val profile = merchantProfile(id = "m-skip", name = "跳过商家", supplyMode = SupplyMode.DELIVERY)
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val deck = MealDeck()
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        fun finishEmptyRound() {
            composeRule.onNodeWithTag("eat_reveal_action").performScrollTo().performClick()
            composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
        }
        finishEmptyRound()
        composeRule.onNodeWithTag("meal_next_round").performScrollTo().performClick()
        finishEmptyRound()

        composeRule.onNodeWithTag("meal_skip_taste_help").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_temporary_taste_help").assertDoesNotExist()
        composeRule.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
        composeRule.runOnIdle {
            assertThat(deck.guidanceDismissed).isTrue()
            assertThat(deck.roundsWithoutNewAlternatives).isEqualTo(2)
        }
    }

    @Test
    fun conditionsPanelKeepsOnlyPerMealFlipControlsWithoutAnAiInput() {
        val profile = merchantProfile(id = "m-ai", name = "AI 商家", supplyMode = SupplyMode.DELIVERY)
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val deck = MealDeck()
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        composeRule.onNodeWithTag("meal_conditions_scope", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("这些条件只用于上方翻牌选店；AI 帮我选按长期饮食偏好和它自己的输入框推荐，不用这里的条件，也不会改动这里的翻牌记录。")
            .assertExists()
        composeRule.onNodeWithTag("meal_temporary_demand").assertDoesNotExist()
        composeRule.onNodeWithTag("meal_temporary_ai_request").assertDoesNotExist()
    }

    @Test
    fun deckHeaderRulesIconOpensLocalFlipRulesSheet() {
        val profile = merchantProfile(id = "m-rules", name = "规则商家", supplyMode = SupplyMode.DELIVERY)
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        composeRule.onNodeWithText("点牌揭晓").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("翻牌规则").assertExists()
        val rulesButton = composeRule.onNodeWithTag("eat_deck_rules_button").assertIsDisplayed()
        val rulesBounds = rulesButton.fetchSemanticsNode().boundsInRoot
        val minTouchPx = 44f * composeRule.density.density
        assertThat(rulesBounds.width).isAtLeast(minTouchPx)
        assertThat(rulesBounds.height).isAtLeast(minTouchPx)
        rulesButton.performClick()
        composeRule.waitForTag("eat_deck_rules_sheet").assertExists()
        (1..5).forEach { index ->
            composeRule.onNodeWithTag("eat_deck_rules_line_$index").assertExists()
        }
        composeRule.onNodeWithTag("eat_deck_rules_line_4")
            .assert(hasText("本餐从头再翻", substring = true))
        composeRule.onNodeWithTag("eat_deck_rules_line_5")
            .assert(hasText("翻牌不调用 AI、不需要联网", substring = true))
    }

    @Test
    fun conditionsPanelLinksToGlobalPoolRulesAndClosesPanel() {
        val profile = merchantProfile(id = "m-pool", name = "规则商家", supplyMode = SupplyMode.DELIVERY)
        val recommendation = Recommendation(
            profile = profile,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        var opened = false
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(profile),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                onOpenPoolRules = { opened = true },
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("meal_open_pool_rules").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertThat(opened).isTrue()
        composeRule.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
    }

    @Test
    fun finishedRoundShowsPrimaryNextRoundAndHidesShuffleWhileUnseenRemain() {
        val profiles = List(6) { index ->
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
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = recommendations,
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = profiles,
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }
        composeRule.onNodeWithTag("eat_deck_rules_button").assertExists()
        composeRule.onNodeWithTag("eat_reveal_action").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_deck_rules_button").assertExists()
        repeat(5) {
            composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
        composeRule.waitForText("这轮翻完了")
        composeRule.onNodeWithText("再翻一组").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("优先翻本餐还没看过的").assertExists()
        composeRule.onNodeWithTag("meal_reshuffle_button").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_deck_rules_button").assertExists()
    }
}
