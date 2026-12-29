package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.storage.*
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CampusMealCalendarMatrixUiTest {
    @get:Rule val rule = createComposeRule()
    private val monday = LocalDate.of(2026, 12, 28).toEpochDay()
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun weekHasEightColumnsAndMovesHighlightAcrossEmptyCellsAndHeaders() {
        val dinner = GroupBuyActivity(
            id = "dinner", merchantId = "shop", activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = null, openAtEpochMillis = null, cutoffAtEpochMillis = null,
            cutoffIsEstimated = false, pickupAtEpochMillis = null, summary = "晚饭",
            isClosed = false, disposition = GroupBuyDisposition.JOINED, manuallyEdited = false,
            bookingState = BookingState.ACCEPTING, createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
            mealDateEpochDay = monday + 1, mealSlot = CampusMealSlot.DINNER,
        )
        rule.setScrollableThemedContent {
            CampusMealCalendarView(listOf(dinner), emptyMap(), monday, zone, {}, nowEpochMillis = 0)
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        tag("calendar_mode_WEEK").performClick()
        val width = tag("calendar_matrix").fetchSemanticsNode().size.width
        repeat(7) { index ->
            val day = monday + index
            val column = tag("calendar_column_$day").fetchSemanticsNode()
            assertThat(column.size.width.toFloat()).isWithin(1f).of(width / 8f)
            val header = tag("campus_day_$day").fetchSemanticsNode()
            var height = header.size.height
            CampusMealSlot.entries.forEach { meal ->
                val cell = tag("calendar_cell_${day}_${meal.name}").fetchSemanticsNode()
                assertThat(cell.positionInRoot.x).isEqualTo(header.positionInRoot.x)
                height += cell.size.height
            }
            assertThat(height).isEqualTo(column.size.height)
        }
        tag("calendar_column_$monday").assertIsSelected()
        tag("calendar_cell_${monday}_LUNCH").assertIsSelected()
        tag("calendar_cell_${monday + 1}_DINNER").performClick().assertIsSelected()
        tag("calendar_column_$monday").assertIsNotSelected()
        tag("calendar_column_${monday + 1}").assertIsSelected()
        tag("calendar_slot_DINNER").assertIsSelected()
        tag("calendar_card_dinner").assertExists()
        tag("campus_day_${monday + 5}").performClick()
        tag("calendar_cell_${monday + 5}_DINNER").assertIsSelected()
        tag("calendar_column_${monday + 1}").assertIsNotSelected()
        tag("calendar_card_dinner").assertDoesNotExist()
        tag("calendar_mode_NEAR").performClick()
        tag("calendar_quick_今天").assertIsSelected()
    }

    @Test
    fun switchingSectionsRestoresDateMealModeAndFilters() {
        rule.setThemedContent {
            GroupBuyCalendarScreen(emptyList(), emptyList(), emptyMap(), monday, 0, zone, {}, {}, preferOnline = true)
        }
        rule.onNodeWithTag("online_cal_filter_CUTOFF").performClick()
        rule.onNodeWithTag("online_cal_mode_WEEK").performClick()
        rule.onNodeWithTag("online_day_${monday + 2}").performClick()
        rule.onNodeWithText("校园团餐").performClick()
        rule.onNodeWithTag("calendar_mode_WEEK").performClick()
        rule.onNodeWithTag("calendar_cell_${monday + 1}_BREAKFAST").performClick()
        rule.onNodeWithText("线上团购").performClick()
        rule.onNodeWithTag("online_day_${monday + 2}").assertIsSelected()
        rule.onNodeWithTag("online_cal_filter_CUTOFF").assertIsOn()
        rule.onNodeWithText("回今天").performClick()
        rule.onNodeWithTag("online_day_$monday").assertIsSelected()
        rule.onNodeWithText("校园团餐").performClick()
        rule.onNodeWithTag("calendar_cell_${monday + 1}_BREAKFAST").assertIsSelected()
    }
}
