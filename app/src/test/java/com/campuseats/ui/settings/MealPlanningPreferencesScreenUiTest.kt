package com.campuseats.ui.settings

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.MealHomeSection
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealPlanningSource
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealPlanningPreferencesScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reorderPinAndRestoreSmartOrderPreserveMealPreferences() {
        val original = MealPlanningPreferences(
            usualMealSlots = setOf(MealSlot.LUNCH, MealSlot.DINNER),
            preferredSources = setOf(MealPlanningSource.DELIVERY),
        )
        var saved = original
        composeRule.setContent {
            CampusEatsTheme {
                MealPlanningPreferencesScreen(initial = original, onUpdate = { saved = it }, onBack = {})
            }
        }
        composeRule.onNode(hasText("上移") and hasAnyAncestor(hasTestTag("order_GROUP_OVERVIEW")))
            .performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(saved.smartHomeOrder).isFalse()
            assertThat(saved.homeSectionOrder).containsExactly(
                MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS, MealHomeSection.ONLINE_GROUP_BUYS,
            ).inOrder()
        }
        composeRule.onNodeWithTag("pin_flip").performScrollTo().performClick()
        composeRule.onNodeWithText("已固定").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("恢复智能排序").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertThat(saved.smartHomeOrder).isTrue()
            assertThat(saved.flipCardsPinned).isTrue()
            assertThat(saved.usualMealSlots).isEqualTo(original.usualMealSlots)
            assertThat(saved.preferredSources).isEqualTo(original.preferredSources)
            assertThat(saved.homeSections).isEqualTo(original.homeSections)
            assertThat(saved.enabledScenes).isEqualTo(original.enabledScenes)
        }
    }

    @Test
    fun homeSettingsDoNotExposeStandalonePlanningOrMutateLegacySlots() {
        var saved: MealPlanningPreferences? = null
        composeRule.setContent {
            CampusEatsTheme {
                MealPlanningPreferencesScreen(
                    initial = MealPlanningPreferences(
                        enabledScenes = MealPlanningScene.entries.toSet(),
                        homeSections = MealHomeSection.entries.toSet(),
                        usualMealSlots = setOf(MealSlot.LUNCH, MealSlot.DINNER),
                        preferredSources = MealPlanningSource.entries.toSet(),
                    ),
                    onUpdate = { saved = it },
                    onBack = {},
                )
            }
        }

        // #400: the settings page manages modules, not a separate planner. Preserve existing choices.
        composeRule.onNodeWithTag("meal_home_section_flip_cards").performScrollTo().assertIsDisplayed()
        MealSlot.entries.forEach { slot ->
            composeRule.onNodeWithTag("usual_meal_slot_${slot.name.lowercase()}").assertDoesNotExist()
        }
        composeRule.onNodeWithText("帮我安排", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("meal_preferences_done").performScrollTo().performClick()
        assertThat(saved?.usualMealSlots).containsExactly(MealSlot.LUNCH, MealSlot.DINNER)
    }
}
