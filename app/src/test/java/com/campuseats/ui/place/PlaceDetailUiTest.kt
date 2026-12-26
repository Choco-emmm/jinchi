package com.campuseats.ui.place

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PlaceDetailUiTest {

    @get:Rule val composeRule = createComposeRule()

    private fun canteen(id: String = "c1", name: String = "三饭") = Place(
        id = id,
        name = name,
        kind = PlaceKind.CANTEEN,
        school = "广东工业大学",
        campus = "大学城校区",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    private fun stall(id: String, name: String, parentCanteenId: String) = Place(
        id = id,
        name = name,
        kind = PlaceKind.STALL,
        parentCanteenId = parentCanteenId,
        campus = "大学城校区",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h1200dp")
    fun narrowScreenCanSelectLastFloor() {
        val canteen = canteen()
        val stalls = (1..6).map {
            stall("s$it", "档口$it", canteen.id).copy(floor = "第${it}层")
        }
        composeRule.setThemedContent {
            PlaceDetailScreen(
                place = canteen,
                stalls = stalls,
                records = emptyList(),
                parentName = null,
                zoneId = ZoneId.of("Asia/Shanghai"),
                onOpenPlace = {},
                onAddStall = {},
                onPickStall = {},
                onEdit = {},
                onAddRecord = {},
            )
        }

        composeRule.onNodeWithTag("place_floor_第6层").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("档口6").assertIsDisplayed()
        composeRule.onNodeWithText("档口1").assertDoesNotExist()
    }

    @Test
    fun canteenShowsStallsPickEntryAndAddStall() {
        val canteen = canteen()
        val stalls = listOf(stall("s1", "泰岛蛋", canteen.id))
        composeRule.setThemedContent {
            PlaceDetailScreen(
                place = canteen,
                stalls = stalls,
                records = emptyList(),
                parentName = null,
                zoneId = ZoneId.of("Asia/Shanghai"),
                onOpenPlace = {},
                onAddStall = {},
                onPickStall = {},
                onEdit = {},
                onAddRecord = {},
            )
        }

        composeRule.onNodeWithTag("place_header").assertIsDisplayed()
        composeRule.onNodeWithTag("place_stalls_section").assertIsDisplayed()
        composeRule.onNodeWithTag("place_stall_entry_0").assertIsDisplayed()
        composeRule.onNodeWithTag("place_add_stall").assertIsDisplayed()
        // 食堂场所页提供「按档口选菜」入口。
        composeRule.onNodeWithTag("place_pick_stall").assertIsDisplayed()
    }

    @Test
    fun stallHidesStallPartitionAndShowsParentCanteen() {
        val canteen = canteen()
        val stall = stall("s1", "泰岛蛋", canteen.id)
        composeRule.setThemedContent {
            PlaceDetailScreen(
                place = stall,
                stalls = emptyList(),
                records = emptyList(),
                parentName = canteen.name,
                zoneId = ZoneId.of("Asia/Shanghai"),
                onOpenPlace = {},
                onAddStall = {},
                onPickStall = {},
                onEdit = {},
                onAddRecord = {},
            )
        }

        composeRule.onNodeWithTag("place_header").assertIsDisplayed()
        // 档口场所页不再出现「档口」分区。
        composeRule.onNodeWithTag("place_stalls_section").assertDoesNotExist()
        composeRule.onNodeWithTag("place_stall_entry_0").assertDoesNotExist()
    }
}
