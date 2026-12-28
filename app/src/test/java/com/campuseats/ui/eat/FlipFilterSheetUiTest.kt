package com.campuseats.ui.eat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class FlipFilterSheetUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lunchGroup = CustomGroup(
        id = "g-lunch",
        name = "午饭",
        sortOrder = 0,
        createdAtEpochMillis = 1L,
    )

    private fun launch(
        actions: MutableList<String> = mutableListOf(),
    ): Pair<MealDeck, MutableList<RecommendationFilters>> {
        val shop = Recommendation(
            merchantProfile("shop", name = "南门小店", channels = emptyList()),
            100.0, emptyList(), null, null, 0, null,
        )
        // 预置一张已翻出的牌，让 WhatToEatSection 直接进入带「调整条件」的海报态。
        val deck = MealDeck().apply {
            history = listOf(shop)
            cursor = 0
        }
        val reported = mutableListOf<RecommendationFilters>()
        var filters by mutableStateOf(RecommendationFilters())
        val sessions = FlipSessionStore()
        compose.setContent {
            CampusEatsTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    WhatToEatSection(
                        recommendations = listOf(shop),
                        groups = listOf(lunchGroup),
                        filters = filters,
                        merchants = listOf(shop.profile),
                        onFiltersChange = {
                            filters = it
                            reported += it
                        },
                        onLaunch = {},
                        onOpenMerchant = {},
                        onAddMerchant = {},
                        onOpenMerchantList = { actions += "groups" },
                        dailySection = {},
                        targetMealLabel = "午餐",
                        onOpenPoolRules = { actions += "rules" },
                        state = deck,
                        targetEpochDay = 100L,
                        mealSlot = MealSlot.LUNCH,
                        nowEpochMillis = 8_640_000_000L,
                        zone = ZoneOffset.UTC,
                        sessionStore = sessions,
                    )
                }
            }
        }
        compose.waitForIdle()
        return deck to reported
    }

    @Test
    fun adjustConditions_opensGroupedSheetAndSelectionTriggersCallback() {
        val (deck, reported) = launch()

        compose.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        compose.waitForTag("flip_filter_sheet")

        compose.onNodeWithText("翻牌风格").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("来源范围").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("快速筛选").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("eat_filter_group_g-lunch").performScrollTo().performClick()
        compose.waitForIdle()

        compose.runOnIdle {
            assertThat(reported.map { it.groupId }).contains("g-lunch")
            assertThat(reported.last().groupId).isEqualTo("g-lunch")
            assertThat(deck.filters.groupId).isEqualTo("g-lunch")
        }
    }

    @Test
    fun sheetSelection_updatesDeckScopeAndClosesSheet() {
        val (deck, _) = launch()

        compose.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        compose.waitForTag("flip_filter_sheet")
        compose.onNodeWithTag("meal_preference_尝新").performScrollTo().performClick()
        compose.waitForIdle()

        compose.runOnIdle { assertThat(deck.preference).isEqualTo("尝新") }
        compose.onNodeWithTag("flip_filter_sheet").assertDoesNotExist()

        compose.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        compose.waitForTag("flip_filter_sheet")
        compose.onNodeWithTag("meal_source_PANTRY").performScrollTo().performClick()
        compose.waitForIdle()

        compose.runOnIdle {
            assertThat(deck.pantryOnly).isTrue()
            assertThat(deck.source).isNull()
        }
        compose.onNodeWithTag("flip_filter_sheet").assertDoesNotExist()
    }

    @Test
    fun navigationActions_closeSheetAndInvokeExistingCallbacks() {
        val actions = mutableListOf<String>()
        launch(actions)

        compose.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        compose.waitForTag("flip_filter_sheet")
        compose.onNodeWithTag("meal_open_pool_rules").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("flip_filter_sheet").assertDoesNotExist()
        compose.runOnIdle { assertThat(actions).containsExactly("rules") }

        compose.onNodeWithTag("meal_conditions_toggle").performScrollTo().performClick()
        compose.waitForTag("flip_filter_sheet")
        compose.onNodeWithTag("flip_filter_manage_groups").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("flip_filter_sheet").assertDoesNotExist()
        compose.runOnIdle { assertThat(actions).containsExactly("rules", "groups").inOrder() }
    }
}