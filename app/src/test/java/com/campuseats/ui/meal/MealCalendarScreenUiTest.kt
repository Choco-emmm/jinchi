package com.campuseats.ui.meal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class MealCalendarScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2025-10-10T12:00:00+08:00").toEpochMilli()

    private fun at(day: Int, hour: Int, minute: Int): Long =
        Instant.parse("2025-10-${day.toString().padStart(2, '0')}T${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}:00+08:00")
            .toEpochMilli()

    private fun record(id: String, day: Int, merchantId: String?, priceCents: Long?) = MealRecord(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        eatenAtEpochMillis = at(day, 12, 0),
        mealSlot = MealSlot.LUNCH,
        itemNames = listOf("双拼"),
        paidPriceCents = priceCents,
        couponNote = null,
        sentiment = null,
        reviewNote = null,
        photoPaths = emptyList(),
        createdAtEpochMillis = at(day, 12, 0),
        updatedAtEpochMillis = at(day, 12, 0),
    )

    private val records = listOf(
        record("r1", 9, "m-a", 1380),
        record("r2", 9, "m-b", 2000),
        record("r3", 8, "m-a", null),
    )
    private val names = mapOf("m-a" to "甜品商家A", "m-b" to "面包商家B")

    @Test
    fun showsMonthGridAndDayDetail() {
        composeRule.setThemedContent {
            MealCalendarScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onCreateRecordForDay = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("饮食日历").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_day_2025-10-09").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_day_2025-10-09").performClick()
        composeRule.onNodeWithTag("calendar_record_r1").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_record_r2").assertIsDisplayed()
    }

    @Test
    fun emptyDayShowsHonestMessage() {
        composeRule.setThemedContent {
            MealCalendarScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onCreateRecordForDay = {},
                onBack = {},
            )
        }

        // 默认选中今天（10-10），当天无记录。
        composeRule.onNodeWithTag("calendar_day_empty").assertIsDisplayed()
    }

    @Test
    fun backfillHoldsSelectedDay() {
        var picked: LocalDate? = null
        composeRule.setThemedContent {
            MealCalendarScreen(
                records = records,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                onEditRecord = {},
                onCreateRecordForDay = { picked = it },
                onBack = {},
            )
        }

        composeRule.onNodeWithTag("calendar_day_2025-10-09").performClick()
        composeRule.onNodeWithTag("calendar_add_for_day").performClick()
        org.junit.Assert.assertEquals(LocalDate.of(2025, 10, 9), picked)
    }
}
