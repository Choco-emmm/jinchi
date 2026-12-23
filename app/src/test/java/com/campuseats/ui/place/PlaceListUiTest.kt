package com.campuseats.ui.place

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.testutil.setScrollableThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PlaceListUiTest {

    @get:Rule val composeRule = createComposeRule()

    private val canteen = Place(
        id = "c1",
        name = "三饭",
        kind = PlaceKind.CANTEEN,
        campus = "大学城校区",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )
    private val stall = Place(
        id = "s1",
        name = "泰岛蛋",
        kind = PlaceKind.STALL,
        parentCanteenId = "c1",
        campus = "大学城校区",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    fun filterByKindKeepsOnlyMatchingPlaces() {
        composeRule.setScrollableThemedContent {
            PlaceListScreen(places = listOf(canteen, stall), onOpenPlace = {}, onAddPlace = {})
        }

        composeRule.onNodeWithTag("place_list_entry_0").assertIsDisplayed()
        composeRule.onNodeWithTag("place_filter_STALL").performClick()

        composeRule.onNodeWithTag("place_list_entry_0").assertIsDisplayed()
        composeRule.onNodeWithText("三饭").assertDoesNotExist()
    }
}
