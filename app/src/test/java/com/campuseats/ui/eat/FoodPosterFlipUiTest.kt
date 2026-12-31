package com.campuseats.ui.eat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h800dp")
class FoodPosterFlipUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightLargeText() = exercise(false)
    @Test fun darkLargeText() = exercise(true)

    @Test fun compactReceiptPreviewResumesCardAndResetsAfterChangingMealOrClosingReceipt() {
        val first = Recommendation(
            merchantProfile("first", name = "第一家"), 1.0, emptyList(), null, null, 0, null,
        )
        val second = first.copy(profile = merchantProfile("second", name = "南门小厨"), referencePriceCents = 1250L)
        val store = FlipSessionStore()
        val deck = store.deck(100L, MealSlot.DINNER).apply {
            history = listOf(first, second)
            cursor = 1
            kept = listOf(first)
        }
        val compact = mutableStateOf(true)
        val slot = mutableStateOf(MealSlot.DINNER)
        compose.setContent {
            CompositionLocalProvider(
                LocalCompactMealPoster provides compact.value,
                LocalDensity provides Density(LocalDensity.current.density, 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        WhatToEatSection(
                            recommendations = listOf(first, second), merchants = listOf(first.profile, second.profile),
                            groups = emptyList(), filters = RecommendationFilters(), onFiltersChange = {},
                            onLaunch = { error("unexpected launch") }, onOpenMerchant = { error("unexpected detail") },
                            onAddMerchant = {}, onOpenMerchantList = {}, dailySection = {},
                            onFlip = { error("preview must not draw a new card") },
                            targetMealLabel = "今天${slot.value.displayName}", targetEpochDay = 100L,
                            mealSlot = slot.value, sessionStore = store, state = deck,
                        )
                    }
                }
            }
        }
        val preview = compose.onNodeWithTag("compact_meal_poster")
        preview.assertIsDisplayed()
        compose.onNodeWithText("翻牌选晚餐 →").assertIsDisplayed()
        compose.runOnIdle { assertTrue(!deck.holdsMealFocus) }
        compose.onNodeWithText("晚餐翻牌 · 02 / 02").assertExists()
        compose.onNodeWithText("南门小厨").assertExists()
        compose.onNodeWithText("本餐备选 1").assertExists()
        compose.onNodeWithTag("meal_conditions_toggle").assertDoesNotExist()
        compose.onNodeWithTag("eat_choose_button").assertDoesNotExist()
        preview.performClick()
        compose.runOnIdle { assertTrue(deck.holdsMealFocus) }
        compose.onNodeWithTag("food_poster_body").assertIsDisplayed()
        compose.onNodeWithText("南门小厨").assertExists()
        compose.onNodeWithTag("eat_keep_button").performClick()
        compose.onNodeWithText("本餐备选 2").assertExists()
        compose.runOnIdle { slot.value = MealSlot.LUNCH }
        compose.onNodeWithText("翻牌选午餐 →").assertIsDisplayed()
        compose.runOnIdle { slot.value = MealSlot.DINNER }
        preview.assertIsDisplayed().performClick()
        compose.runOnIdle { compact.value = false }
        compose.onNodeWithTag("eat_choose_button").assertExists()
        compose.runOnIdle { compact.value = true }
        preview.assertIsDisplayed()
        compose.onNodeWithText("本餐备选 2").assertExists()
        compose.onNodeWithText("晚餐翻牌 · 02 / 02").assertExists()
        compose.runOnIdle { compact.value = false }
        preview.assertDoesNotExist()
        compose.onNodeWithText("南门小厨").assertExists()
    }

    private fun exercise(dark: Boolean) {
        val shop = Recommendation(
            merchantProfile("shop", name = "南门小店", channels = emptyList()),
            100.0, emptyList(), null, null, 0, null,
        )
        val stock = shop.copy(
            profile = merchantProfile("pantry:batch"), score = 1.0, pantryItem = posterStock(),
        )
        val store = FlipSessionStore()
        val events = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                CampusEatsTheme(darkTheme = dark) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        WhatToEatSection(
                            recommendations = listOf(shop, stock), merchants = listOf(shop.profile),
                            groups = emptyList(), filters = RecommendationFilters(), onFiltersChange = {},
                            onLaunch = { error("unexpected launch") },
                            onEatPantry = { error("unexpected deduction") },
                            onSession = { error("unexpected session") },
                            onKeep = { events.add("keep") },
                            onOpenMerchant = { events.add(it) },
                            onAddMerchant = {}, onOpenMerchantList = {}, dailySection = {},
                            onAskAi = { events.add("ai") }, aiConfigured = false,
                            targetMealLabel = "午餐", targetEpochDay = 100L, mealSlot = MealSlot.LUNCH,
                            nowEpochMillis = 8_640_000_000L, zone = java.time.ZoneOffset.UTC,
                            sessionStore = store, targetSelector = { Text("今天午餐") },
                        )
                    }
                }
            }
        }
        fun click(text: String) {
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
        }
        compose.onNodeWithTag("flip_fact_reason").assertDoesNotExist()
        val target = compose.onNodeWithText("今天午餐").fetchSemanticsNode().boundsInRoot
        val alternatives = compose.onNodeWithTag("meal_compare_alternatives").fetchSemanticsNode().boundsInRoot
        assertTrue(target.center.y in alternatives.top..alternatives.bottom)
        compose.onNodeWithText("01 / 02").assertIsDisplayed()
        val card = compose.onNodeWithTag("food_poster_body").fetchSemanticsNode().boundsInRoot
        val heart = compose.onNodeWithTag("eat_keep_button").assertIsDisplayed()
        assertTrue(card.contains(heart.fetchSemanticsNode().boundsInRoot.center))
        heart.performClick()
        compose.onNodeWithContentDescription("已留备选").assertExists()
        compose.onNodeWithText("本餐备选 1").assertExists()
        compose.onNodeWithTag("eat_choose_button").assertIsDisplayed()
        val adjust = compose.onNodeWithTag("meal_conditions_toggle").fetchSemanticsNode().boundsInRoot
        assertTrue(adjust.top >= card.bottom)
        click("南门小店")
        click("就吃这个")
        compose.onNodeWithTag("flip_tentative").performScrollTo().assertIsDisplayed()
        click("AI 帮我选")
        click("换一个")
        compose.onNodeWithText("临期囤货").assertExists()
        click("苹果")
        compose.onNodeWithText("冷藏 · 剩余 2个").assertExists()
        compose.onNodeWithText("关闭").assertIsDisplayed().performClick()
        click("就吃这个")
        compose.onNodeWithText("暂定 · 苹果　撤销").assertExists()
        compose.runOnIdle { assertEquals(listOf("keep", "shop", "ai"), events) }
    }
}
