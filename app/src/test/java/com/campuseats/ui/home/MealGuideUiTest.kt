package com.campuseats.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.OnboardingDraft
import com.campuseats.storage.OnboardingStep
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h900dp")
class MealGuideUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun emptyPreferences(): MealPlanningPreferences = MealPlanningPreferences(
        enabledScenes = emptySet(),
        preferredSources = emptySet(),
        onboardingCompleted = false,
    )

    @Test
    fun welcomeScreenOffersStartSkipAndRestoreWithoutUnverifiedTakeoutPromise() {
        var skipped = 0
        var restored = 0
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = {},
                    onRestore = { restored++ },
                    onSkip = { skipped++ },
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_planning_onboarding_skip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("onboarding_restore").assertIsDisplayed().performClick()

        assertThat(skipped).isEqualTo(1)
        assertThat(restored).isEqualTo(1)
        composeRule.onNode(hasText("美团", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("淘宝闪购", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("自动外卖", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("「", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("」", substring = true)).assertDoesNotExist()
    }

    @Test
    fun scenesCoverAllLifeGoalsWithoutCornerBrackets() {
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = {},
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()

        composeRule.onNodeWithTag("scene_option_campus").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("scene_option_pick_meal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("scene_option_pantry").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("scene_option_online").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("scene_option_log_meal").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("盯校园团餐").assertIsDisplayed()
        composeRule.onNodeWithText("今天吃什么").assertIsDisplayed()
        composeRule.onNodeWithText("自己囤点吃的").assertIsDisplayed()
        composeRule.onNodeWithText("参加线上团购").assertIsDisplayed()
        composeRule.onNodeWithText("记一餐和复盘").assertIsDisplayed()

        composeRule.onNode(hasText("美团", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("淘宝闪购", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("「", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("」", substring = true)).assertDoesNotExist()
    }

    @Test
    fun pantryOnlySkipsDirectlyToFirstPantryItem() {
        var finishedPrefs: MealPlanningPreferences? = null
        var startedPantry = 0
        var startedMeal = 0
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = { finishedPrefs = it },
                    onStartPantryAdd = { startedPantry++ },
                    onStartMealRecord = { startedMeal++ },
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()
        composeRule.onNodeWithTag("scene_option_pantry").performScrollTo().performClick()

        composeRule.onNodeWithText("去添加第一件囤货").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_finish").performClick()

        assertThat(finishedPrefs?.enabledScenes).containsExactly(MealPlanningScene.PANTRY)
        assertThat(finishedPrefs?.onboardingCompleted).isTrue()
        assertThat(startedPantry).isEqualTo(1)
        assertThat(startedMeal).isEqualTo(0)
    }

    @Test
    fun logMealOnlySkipsDirectlyToFirstMealRecord() {
        var finishedPrefs: MealPlanningPreferences? = null
        var startedPantry = 0
        var startedMeal = 0
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = { finishedPrefs = it },
                    onStartPantryAdd = { startedPantry++ },
                    onStartMealRecord = { startedMeal++ },
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()
        composeRule.onNodeWithTag("scene_option_log_meal").performScrollTo().performClick()

        composeRule.onNodeWithText("去记第一餐").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_finish").performClick()

        assertThat(finishedPrefs?.enabledScenes).containsExactly(MealPlanningScene.DELIVERY)
        assertThat(finishedPrefs?.onboardingCompleted).isTrue()
        assertThat(startedMeal).isEqualTo(1)
        assertThat(startedPantry).isEqualTo(0)
    }

    @Test
    fun campusGroupOnlySkipsTasteAndBudgetStepsAndDoesNotRequirePermission() {
        var finishedPrefs: MealPlanningPreferences? = null
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = { finishedPrefs = it },
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()
        composeRule.onNodeWithTag("scene_option_campus").performScrollTo().performClick()
        composeRule.onNodeWithTag("onboarding_next").performClick()

        // Directly enters LISTS without MEAL_SLOTS / TASTE / BUDGET
        composeRule.onNodeWithText("先收几家店？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()

        // Enters NOTIFY, autoFollow defaults off, can proceed without granting permission
        composeRule.onNodeWithText("想及时知道开团吗？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()

        composeRule.onNodeWithText("准备好啦！").assertIsDisplayed()
        composeRule.onNode(hasText("「", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("」", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithTag("onboarding_finish").performClick()

        assertThat(finishedPrefs?.enabledScenes).containsExactly(MealPlanningScene.GROUP_BUYS)
        assertThat(finishedPrefs?.onboardingCompleted).isTrue()
    }

    @Test
    fun multiSelectCampusAndPickMealIncludesTasteTaboosAndLists() {
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    onFinish = {},
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()
        composeRule.onNodeWithTag("scene_option_campus").performScrollTo().performClick()
        composeRule.onNodeWithTag("scene_option_pick_meal").performScrollTo().performClick()
        composeRule.onNodeWithTag("onboarding_next").performClick()

        composeRule.onNodeWithText("常吃哪几餐？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()
        composeRule.onNodeWithText("喜欢吃什么？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()
        composeRule.onNodeWithText("有什么忌口？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()
        composeRule.onNodeWithText("每餐大概预算？").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next").performClick()
        composeRule.onNodeWithText("先收几家店？").assertIsDisplayed()
    }

    @Test
    fun replayModeAllowsExitAndLegacyDeliveryDraftMapsToPickMeal() {
        var skipped = 0
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = emptyPreferences(),
                    draft = OnboardingDraft(
                        sceneOptions = listOf("DELIVERY"),
                        scenes = setOf(MealPlanningScene.DELIVERY),
                        activeStep = OnboardingStep.SCENES.name,
                    ),
                    replay = true,
                    onFinish = {},
                    onRestore = {},
                    onSkip = { skipped++ },
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = {},
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithText("退出").assertIsDisplayed().performClick()
        assertThat(skipped).isEqualTo(1)

        // Next goes to meal prefs because legacy DELIVERY maps to PICK_MEAL
        composeRule.onNodeWithTag("onboarding_next").performClick()
        composeRule.onNodeWithText("常吃哪几餐？").assertIsDisplayed()
    }

    @Test
    fun narrow320dpLargeFontDarkThemeKeepsPrimaryActionReachable() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.4f)) {
                CampusEatsTheme(darkTheme = true) {
                    Box(Modifier.width(320.dp).height(640.dp)) {
                        MealGuide(
                            initial = emptyPreferences(),
                            onFinish = {},
                            onRestore = {},
                            onSkip = {},
                            onDiscover = {},
                            onAddMerchant = {},
                            onNotify = {},
                            onModel = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("meal_planning_onboarding_setup").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("onboarding_next").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_planning_onboarding_skip").assertIsDisplayed()
    }
}
