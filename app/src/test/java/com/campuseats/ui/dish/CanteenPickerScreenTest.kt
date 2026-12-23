package com.campuseats.ui.dish

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.CanteenDishOption
import com.campuseats.storage.CanteenSelection
import com.campuseats.storage.CanteenStallOption
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class CanteenPickerScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingStallFiltersDishesAndOpensDishDetail() {
        val selection = CanteenSelection(
            canteenId = "c1",
            canteenName = "三饭",
            canteenLabel = "三饭",
            stalls = listOf(
                CanteenStallOption("s1", "泰岛蛋", "merchant-thai", "二楼", listOf("泰式打抛饭")),
                CanteenStallOption("s2", "西北面", null, null, listOf("肉夹馍")),
            ),
            dishes = listOf(
                CanteenDishOption("泰式打抛饭", "s1", "merchant-thai", "泰岛蛋", 1800, timesEaten = 2),
                CanteenDishOption("肉夹馍", "s2", null, "西北面", 1200, timesEaten = 1),
            ),
        )
        val opened = mutableListOf<Pair<String, String?>>()
        val openedPlace = mutableListOf<String>()

        composeRule.setThemedContent {
            CanteenPickerScreen(
                selection = selection,
                onBack = {},
                onOpenDish = { name, merchantId -> opened += name to merchantId },
                onOpenPlace = { id -> openedPlace += id },
            )
        }

        composeRule.onNodeWithTag("canteen_picker_title").assertIsDisplayed()
        composeRule.onNodeWithText("菜品（2）").assertIsDisplayed()

        // 选档口后只看该档口菜品。
        composeRule.onNodeWithTag("canteen_stall_s1").performClick()
        composeRule.onNodeWithText("菜品（1） · 泰岛蛋").assertIsDisplayed()
        composeRule.onNodeWithText("肉夹馍").assertDoesNotExist()

        composeRule.onNodeWithTag("canteen_dish_0").performClick()
        assertThat(opened).containsExactly("泰式打抛饭" to "merchant-thai")

        // 档口详情进入场所页。
        composeRule.onNodeWithTag("canteen_stall_open_s1").performClick()
        assertThat(openedPlace).containsExactly("s1")

        // 切回全部档口。
        composeRule.onNodeWithTag("canteen_stall_ALL").performClick()
        composeRule.onNodeWithText("菜品（2）").assertIsDisplayed()
    }

    @Test
    fun emptyCanteenShowsGuidance() {
        val selection = CanteenSelection("c1", "三饭", "三饭", emptyList(), emptyList())
        composeRule.setThemedContent {
            CanteenPickerScreen(selection = selection, onBack = {}, onOpenDish = { _, _ -> }, onOpenPlace = {})
        }
        composeRule.onNodeWithTag("canteen_picker_empty").assertIsDisplayed()
    }
}
