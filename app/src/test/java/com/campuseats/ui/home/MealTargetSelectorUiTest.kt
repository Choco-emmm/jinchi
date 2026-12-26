package com.campuseats.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class MealTargetSelectorUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 22).toEpochDay()

    private fun top(tag: String): Float =
        composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun pickerBrowsesSevenDaysInOneSlotRowAndOnlyCommitsWhenSlotTapped() {
        var picked: HomeMeal? = null
        composeRule.setThemedContent {
            MealTargetPickerContent(
                title = "想选哪一餐？",
                todayEpochDay = today,
                selected = HomeMeal(today, MealSlot.LUNCH),
                availableSlots = listOf(
                    MealSlot.BREAKFAST,
                    MealSlot.LUNCH,
                    MealSlot.DINNER,
                    MealSlot.LATE_NIGHT,
                ),
                tagPrefix = "meal_target",
                onSelect = { picked = it },
            )
        }

        (0L..6L).forEach { offset ->
            composeRule.onNodeWithTag("meal_target_date_$offset").assertIsDisplayed()
        }
        listOf("breakfast", "lunch", "dinner", "late_night").forEach { slot ->
            composeRule.onNodeWithTag("meal_target_slot_$slot").assertExists()
        }

        val dateTop = top("meal_target_date_0")
        assertThat(top("meal_target_date_6")).isEqualTo(dateTop)
        val slotTop = top("meal_target_slot_breakfast")
        assertThat(top("meal_target_slot_lunch")).isEqualTo(slotTop)
        assertThat(top("meal_target_slot_dinner")).isEqualTo(slotTop)
        assertThat(top("meal_target_slot_late_night")).isEqualTo(slotTop)
        assertThat(dateTop).isLessThan(slotTop)

        composeRule.onNodeWithText("12月22日 · 今天").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_target_date_3").performClick()
        composeRule.waitForIdle()
        assertThat(picked).isNull()
        composeRule.onNodeWithText("12月25日 · 周五").assertIsDisplayed()

        composeRule.onNodeWithTag("meal_target_slot_late_night").performClick()
        assertThat(picked).isEqualTo(HomeMeal(today + 3, MealSlot.LATE_NIGHT))
    }

    @Test
    fun pickerOnlyShowsAllOptionForBookableFilter() {
        var showAll by mutableStateOf(false)
        var allClicks = 0
        composeRule.setThemedContent {
            if (!showAll) {
                MealTargetPickerContent(
                    title = "想选哪一餐？",
                    todayEpochDay = today,
                    selected = HomeMeal(today, MealSlot.LUNCH),
                    availableSlots = listOf(MealSlot.LUNCH, MealSlot.LATE_NIGHT),
                    tagPrefix = "meal_target",
                    onSelect = {},
                )
            } else {
                MealTargetPickerContent(
                    title = "筛选校园团餐",
                    todayEpochDay = today,
                    selected = null,
                    availableSlots = listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
                    tagPrefix = "bookable",
                    showAll = true,
                    onSelect = {},
                    onShowAll = { allClicks += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("meal_target_all").assertDoesNotExist()
        composeRule.runOnIdle { showAll = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bookable_all").assertIsDisplayed().performClick()
        assertThat(allClicks).isEqualTo(1)
        composeRule.onNodeWithTag("bookable_slot_breakfast").assertExists()
        composeRule.onNodeWithTag("bookable_slot_lunch").assertExists()
        composeRule.onNodeWithTag("bookable_slot_dinner").assertExists()
        composeRule.onNodeWithTag("bookable_slot_late_night").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h800dp")
    fun narrowFilterKeepsAllAndThreeMealsInTwoEqualRows() {
        var picked: HomeMeal? = null
        composeRule.setThemedContent {
            MealTargetPickerContent(
                title = "筛选校园团餐",
                todayEpochDay = today,
                selected = null,
                availableSlots = listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
                tagPrefix = "bookable",
                showAll = true,
                onSelect = { picked = it },
                onShowAll = {},
            )
        }
        assertThat(top("bookable_all")).isEqualTo(top("bookable_slot_breakfast"))
        assertThat(top("bookable_slot_lunch")).isGreaterThan(top("bookable_all"))
        assertThat(top("bookable_slot_dinner")).isEqualTo(top("bookable_slot_lunch"))
        composeRule.onNodeWithTag("bookable_slot_dinner").assertIsDisplayed().performClick()
        assertThat(picked).isEqualTo(HomeMeal(today, MealSlot.DINNER))
    }
}
