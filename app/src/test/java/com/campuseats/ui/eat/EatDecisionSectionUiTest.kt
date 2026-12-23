package com.campuseats.ui.eat

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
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
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.OnSiteKind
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
    fun homeImmediatelyShowsTheTopCardAndShowsRoundLimitedProgressAndEvidence() {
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

        composeRule.onNodeWithText("点牌揭晓").assertDoesNotExist()

        composeRule.onNodeWithTag("eat_recommendation_name").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_deck_progress").assert(hasText("1 / 5"))
        composeRule.onNodeWithTag("eat_reason_list").performScrollTo().assertIsDisplayed()
        assertThat(flips).isEmpty()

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

        composeRule.waitForTag("eat_pantry_card").assertIsDisplayed()
        composeRule.onNodeWithText("红烧泡面").assertIsDisplayed()
        composeRule.onNodeWithText("囤货现货").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_conditions_toggle").performClick()
        composeRule.onNodeWithTag("meal_source_PANTRY").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("meal_effective_filters").assert(hasText("只看囤货", substring = true))
        composeRule.onNodeWithText("就吃这个").performClick()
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
        composeRule.onNodeWithText("均衡 · 全部来源 · 全部分组 · 全部印象").assertExists()
        composeRule.onNodeWithText("调整条件").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("eat_keep_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(deck.history).hasSize(2)
            assertThat(deck.kept).hasSize(1)
        }

        // 仅展开面板不重发，且面板解释每项条件的含义与改动后的效果。
        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "仅影响本餐翻牌，不改长期偏好。",
        ).assertExists()
        composeRule.onNodeWithText(
            "只调整翻牌顺序，不排除商家",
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
        composeRule.onNodeWithText("尝新 · 全部来源 · 全部分组 · 全部印象").assertExists()
        composeRule.runOnIdle {
            assertThat(deck.history).hasSize(1)
            assertThat(deck.kept).hasSize(1)
            assertThat(deck.cursor).isEqualTo(0)
        }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_source_DELIVERY").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新 · 只看外卖 · 全部分组 · 全部印象").assertExists()
        composeRule.runOnIdle { assertThat(deck.source).isEqualTo(SupplyMode.DELIVERY) }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_filter_group_g-lunch").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新 · 只看外卖 · 分组 #午饭 · 全部印象").assertExists()
        composeRule.runOnIdle { assertThat(filters.groupId).isEqualTo("g-lunch") }

        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("eat_filter_stance_FAVORITE").performScrollTo().performClick()
        composeRule.onNodeWithText("尝新 · 只看外卖 · 分组 #午饭 · 印象 收藏").assertExists()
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
        composeRule.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_conditions_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("仅影响本餐翻牌，不改长期偏好。")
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
        composeRule.onNodeWithText("点牌揭晓").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_deck_rules_button").performClick()
        composeRule.waitForTag("eat_deck_rules_sheet").assertExists()
        (1..5).forEach { index ->
            composeRule.onNodeWithTag("eat_deck_rules_line_$index").assertExists()
        }
        composeRule.onNodeWithTag("eat_deck_rules_line_4")
            .assert(hasText("重新洗牌", substring = true))
        composeRule.onNodeWithTag("eat_deck_rules_line_5")
            .assert(hasText("翻牌纯本地离线", substring = true))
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
        repeat(5) {
            composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
        composeRule.waitForText("这轮翻完了")
        composeRule.onNodeWithText("再翻一组").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("优先翻本餐还没看过的").assertExists()
        composeRule.onNodeWithTag("meal_reshuffle_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("eat_deck_rules_button").assertExists()
    }

    @Test
    fun cardActionsKeepOrderedHeartTogglesAndAiDoesNotFlipOrChoose() {
        val first = merchantProfile(id = "a", name = "商家A", supplyMode = SupplyMode.DELIVERY)
        val second = merchantProfile(id = "b", name = "商家B", supplyMode = SupplyMode.DELIVERY)
        val recommendations = listOf(first, second).map { profile ->
            Recommendation(
                profile = profile,
                score = 1.0,
                reasons = listOf(RecommendationReason.NeverEaten),
                lastEatenAtEpochMillis = null,
                referencePriceCents = null,
                recentGoodCount = 0,
                urgentCutoffAtEpochMillis = null,
            )
        }
        val deck = MealDeck()
        val flips = mutableListOf<Int>()
        val kept = mutableListOf<String>()
        val removed = mutableListOf<Pair<String, String?>>()
        val launched = mutableListOf<String>()
        val sessions = mutableListOf<String>()
        var askedAi = 0

        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = recommendations,
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(first, second),
                onFiltersChange = {},
                onLaunch = { launched += it.merchant.id },
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                state = deck,
                onFlip = { flips += 1 },
                onKeep = { kept += it.profile.merchant.id },
                onRemoveAlternative = { removed += it },
                onAskAi = { askedAi += 1 },
                onSession = { sessions += it },
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.waitForText("商家A").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_keep_button").assert(hasContentDescription("留备选"))
        val next = composeRule.onNodeWithTag("eat_next_button").fetchSemanticsNode().boundsInRoot
        val ai = composeRule.onNodeWithTag("eat_ask_ai_button").fetchSemanticsNode().boundsInRoot
        val choose = composeRule.onNodeWithTag("eat_choose_button").fetchSemanticsNode().boundsInRoot
        assertThat(next.left).isLessThan(ai.left)
        assertThat(ai.left).isLessThan(choose.left)
        assertThat(kotlin.math.abs(next.center.y - ai.center.y)).isAtMost(2f)
        assertThat(kotlin.math.abs(ai.center.y - choose.center.y)).isAtMost(2f)

        composeRule.onNodeWithTag("eat_ask_ai_button").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(askedAi).isEqualTo(1)
            assertThat(flips).isEmpty()
            assertThat(deck.history).hasSize(1)
            assertThat(deck.cursor).isEqualTo(0)
            assertThat(launched).isEmpty()
            assertThat(sessions).isEmpty()
        }

        composeRule.onNodeWithTag("eat_keep_button").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("已留备选").assertExists()
        composeRule.runOnIdle {
            assertThat(kept).containsExactly("a")
            assertThat(deck.kept.map { it.profile.merchant.id }).containsExactly("a")
        }

        composeRule.onNodeWithTag("eat_next_button").performScrollTo().performClick()
        composeRule.waitForText("商家B").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_choose_button").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(launched).containsExactly("b")
            assertThat(sessions).isEmpty()
            assertThat(flips).hasSize(1)
            assertThat(askedAi).isEqualTo(1)
            assertThat(kept).containsExactly("a")
            assertThat(deck.kept.map { it.profile.merchant.id }).containsExactly("a")
        }

        composeRule.onNodeWithText("上一张").performScrollTo().performClick()
        composeRule.waitForText("商家A").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_keep_button").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("留备选").assertExists()
        composeRule.runOnIdle {
            assertThat(removed).containsExactly("a" to null)
            assertThat(deck.kept).isEmpty()
        }
    }

    @Test
    fun mealTargetSelectorAndAlternativeEntryShareTheTopRow() {
        val profile = merchantProfile(id = "m-row", name = "同排商家", supplyMode = SupplyMode.DELIVERY)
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
                alternatives = listOf("m-row" to null),
                targetSelector = { Text("明天午餐", Modifier.testTag("meal_target_selector")) },
                zone = ZoneId.of("Asia/Shanghai"),
            )
        }

        composeRule.onNodeWithText("本餐备选 1 ›").assertIsDisplayed()
        val selector = composeRule.onNodeWithTag("meal_target_selector").fetchSemanticsNode().boundsInRoot
        val alternatives = composeRule.onNodeWithTag("meal_compare_alternatives").fetchSemanticsNode().boundsInRoot
        assertThat(kotlin.math.abs(selector.center.y - alternatives.center.y)).isAtMost(2f)
        assertThat(selector.left).isLessThan(alternatives.left)
    }

    @Test
    fun canteenCardOffersPickInsideThatCanteen() {
        val base = merchantProfile(id = "canteen-1", name = "三饭", supplyMode = SupplyMode.ON_SITE)
        val canteen = base.copy(
            merchant = base.merchant.copy(venueKind = OnSiteKind.CANTEEN, canteen = "三饭"),
        )
        val recommendation = Recommendation(
            profile = canteen,
            score = 1.0,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val opened = mutableListOf<String>()
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = listOf(recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = listOf(canteen),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                zone = ZoneId.of("Asia/Shanghai"),
                onOpenCanteen = { opened += it },
            )
        }

        composeRule.onNodeWithTag("eat_open_canteen_picker").performScrollTo().performClick()
        assertThat(opened).containsExactly("canteen-1")
    }

    @Test
    fun dishAlternativeAppearsInComparisonAndCanBeLoggedOrRemoved() {
        val dish = DishAlternative(
            day = 101L,
            slot = MealSlot.DINNER,
            dishName = "泰式打抛饭",
            merchantName = "泰岛蛋",
            canteen = "三饭",
            floor = "二楼",
            stall = "泰岛蛋",
            referencePriceCents = 1800,
        )
        val chosen = mutableListOf<DishAlternative>()
        val removed = mutableListOf<DishAlternative>()
        val savedMerchant = mutableListOf<DishAlternative>()
        composeRule.setScrollableThemedContent {
            EatDecisionSection(
                recommendations = emptyList(),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = emptyList(),
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
                zone = ZoneId.of("Asia/Shanghai"),
                dishAlternatives = listOf(dish),
                onChooseDishAlternative = { chosen += it },
                onRemoveDishAlternative = { removed += it },
                onSaveDishMerchant = { savedMerchant += it },
            )
        }

        composeRule.onNodeWithText("本餐备选 1 ›").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("meal_compare_alternatives").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_alternative_comparison").assertIsDisplayed()
        composeRule.onNodeWithText("泰式打抛饭").assertIsDisplayed()
        composeRule.onNodeWithText("参考价：¥18.00").assertIsDisplayed()
        composeRule.onNodeWithText("临时备选 · 未加入候选池").assertIsDisplayed()

        composeRule.onNodeWithTag("meal_alternative_dish_log").performClick()
        composeRule.onNodeWithTag("meal_alternative_dish_save_merchant").performClick()
        composeRule.onNodeWithTag("meal_alternative_dish_remove").performClick()
        composeRule.runOnIdle {
            assertThat(chosen).containsExactly(dish)
            assertThat(savedMerchant).containsExactly(dish)
            assertThat(removed).containsExactly(dish)
        }
    }
}
