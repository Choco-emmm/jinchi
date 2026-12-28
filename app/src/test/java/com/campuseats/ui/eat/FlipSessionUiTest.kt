package com.campuseats.ui.eat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.Lifecycle
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h800dp")
class FlipSessionUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightTheme() = exerciseSession(false)
    @Test fun darkTheme() = exerciseSession(true)

    private fun exerciseSession(dark: Boolean) {
        fun card(name: String, score: Double = 10.0) = Recommendation(
            merchantProfile(name, name = name), score, emptyList(), null, null, 0, null,
        )
        val store = FlipSessionStore()
        val a = card("甲店", 100.0)
        val b = card("乙店")
        val c = card("丙店", 200.0)
        val d = card("丁店", 300.0)
        var visible by mutableStateOf(true)
        var slot by mutableStateOf(MealSlot.LUNCH)
        var pool by mutableStateOf(listOf(a, b))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                CampusEatsTheme(darkTheme = dark) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        if (visible) {
                            WhatToEatSection(
                                recommendations = pool,
                                groups = emptyList(),
                                merchants = pool.map { it.profile },
                                filters = RecommendationFilters(),
                                onFiltersChange = {},
                                onLaunch = {},
                                onOpenMerchant = {},
                                onAddMerchant = {},
                                onOpenMerchantList = {},
                                dailySection = {},
                                targetMealLabel = slot.displayName,
                                targetEpochDay = 20500L,
                                mealSlot = slot,
                                sessionStore = store,
                            )
                        }
                    }
                }
            }
        }
        fun click(tag: String) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
        }
        fun shown(name: String) {
            compose.onNodeWithText(name).performScrollTo().assertIsDisplayed()
        }
        shown("甲店")
        click("eat_keep_button")
        compose.runOnIdle { pool = listOf(c, a, b) }
        shown("甲店")
        click("eat_next_button")
        shown("乙店")
        compose.runOnIdle { visible = false }
        compose.runOnIdle {
            pool = emptyList()
            visible = true
        }
        compose.runOnIdle { pool = listOf(d, c, b, a) }
        shown("乙店")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shown("乙店")
        click("eat_previous_button_top")
        shown("甲店")
        compose.onNodeWithContentDescription("已留备选").assertExists()
        compose.runOnIdle { slot = MealSlot.DINNER }
        shown("丁店")
        compose.runOnIdle { slot = MealSlot.LUNCH }
        shown("甲店")
        click("eat_next_button")
        shown("乙店")
        click("eat_next_button")
        shown("丙店")
        compose.runOnIdle { pool = listOf(d, c, a) }
        shown("丙店")
        click("eat_next_button")
        shown("丁店")
        click("eat_next_button")
        click("meal_next_round")
        shown("丁店")
        click("meal_reshuffle_button")
        shown("丁店")
    }
}
