package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.testutil.setScrollableThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** B18（issue #512）校园日历视图 UI 验收：分组、数量、待定、浏览切换；卡片只做展示，不再有「去翻这顿」。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CampusMealCalendarUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: Long = LocalDate.of(2026, 12, 24).toEpochDay()

    private fun activity(
        id: String,
        day: Long?,
        slot: CampusMealSlot?,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        summary: String = "双拼 13.8 元",
        isClosed: Boolean = false,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = isClosed,
        disposition = disposition,
        bookingState = BookingState.ACCEPTING,
        manuallyEdited = false,
        createdAtEpochMillis = 0,
        updatedAtEpochMillis = 0,
        mealDateEpochDay = day,
        mealSlot = slot,
    )

    private fun mount(activities: List<GroupBuyActivity>) {
        rule.setScrollableThemedContent {
            CampusMealCalendarView(
                activities = activities,
                merchantNames = emptyMap(),
                todayEpochDay = today,
                zoneId = zone,
                nowEpochMillis = LocalDate.ofEpochDay(today).atStartOfDay(zone).toInstant().toEpochMilli(),
                onOpenActivity = {},
            )
        }
    }

    @Test
    fun `same meal shows joined status and slot count`() {
        val a = activity("a", today, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.JOINED)
        val b = activity("b", today, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.PENDING)
        mount(listOf(a, b))

        rule.onNodeWithTag("calendar_slot_LUNCH").assertIsDisplayed()
        rule.onNodeWithText("午餐 2").assertIsDisplayed()
        rule.onNodeWithText("✓ 已跟团").assertIsDisplayed()
    }

    @Test
    fun `browsing chips switch visible days and cards have no pick button`() {
        val a = activity("a", today, CampusMealSlot.LUNCH)
        mount(listOf(a))

        // 日历只做浏览：切「明天」看空态，切「今天」回到今天场次。
        rule.onNodeWithTag("calendar_quick_明天").performClick()
        rule.onNodeWithTag("calendar_empty").assertIsDisplayed()
        rule.onNodeWithTag("calendar_quick_今天").performClick()
        rule.onNodeWithTag("calendar_card_a").assertExists()

        // 卡片不再提供「去翻这顿」按钮，也不展示「超出可选范围」提示。
        rule.onNodeWithText("去翻这顿").assertDoesNotExist()
        rule.onNodeWithTag("calendar_pick_a", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("超出可选范围").assertDoesNotExist()
    }

    @Test
    fun `date pending activities are grouped separately without pick button`() {
        val pending = activity("pending", null, CampusMealSlot.LUNCH)
        mount(listOf(pending))

        rule.onNodeWithTag("calendar_date_pending_header").assertIsDisplayed()
        rule.onNodeWithTag("calendar_card_pending").assertExists()
        rule.onNodeWithTag("calendar_pick_pending").assertDoesNotExist()
    }

    @Test
    fun `far day card renders without out-of-range hint or pick button`() {
        val far = activity("far", today + 10, CampusMealSlot.DINNER)
        mount(listOf(far))

        // 切到周历/月历浏览远期场次，不展示「超出可选范围」或「去翻这顿」。
        rule.onNodeWithTag("calendar_mode_MONTH").performClick()
        rule.onNodeWithTag("campus_day_${today + 10}").assertDoesNotExist()
        rule.onNodeWithTag("campus_cal_next").performClick()
        rule.onNodeWithTag("campus_day_${today + 10}").performClick()
        rule.onNodeWithTag("calendar_slot_DINNER").performClick()
        rule.onNodeWithTag("calendar_card_far").assertExists()
        rule.onNodeWithText("超出可选范围").assertDoesNotExist()
        rule.onNodeWithTag("calendar_out_of_range_far", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("calendar_pick_far", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `quick filter narrows visible day`() {
        val todayA = activity("today", today, CampusMealSlot.BREAKFAST)
        val tomorrow = activity("tomorrow", today + 1, CampusMealSlot.LUNCH)
        mount(listOf(todayA, tomorrow))

        rule.onNodeWithTag("calendar_quick_今天").performClick()
        rule.onNodeWithTag("calendar_slot_BREAKFAST").performClick()
        rule.onNodeWithTag("calendar_card_today").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("calendar_card_tomorrow").assertDoesNotExist()
    }

    @Test
    fun weekAndMonthReplaceDaySelectionWithoutChangingMeal() {
        // 12 月 24 日周四，28 日跨周，1 月 1 日跨月。
        mount(listOf(
            activity("today", today, CampusMealSlot.LUNCH),
            activity("later", today + 4, CampusMealSlot.LUNCH),
            activity("next", today + 8, CampusMealSlot.LUNCH),
        ))
        rule.onNodeWithTag("calendar_quick_明天").performClick()
        rule.onNodeWithTag("calendar_empty").assertIsDisplayed()
        rule.onNodeWithTag("calendar_mode_WEEK").performClick()
        rule.onNodeWithTag("campus_day_$today").performClick()
        rule.onNodeWithTag("calendar_card_today").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("calendar_card_later").assertDoesNotExist()
        rule.onNodeWithTag("calendar_mode_MONTH").performScrollTo().performClick()
        rule.onNodeWithTag("campus_day_${today + 4}").performScrollTo().performClick()
        rule.onNodeWithTag("calendar_card_later").assertExists()
        rule.onNodeWithTag("calendar_card_next").assertDoesNotExist()
        rule.onNodeWithTag("campus_cal_next").performClick()
        rule.onNodeWithTag("campus_day_${today + 8}").performClick()
        rule.onNodeWithTag("calendar_card_next").assertExists()
    }
}
