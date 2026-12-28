package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.ui.home.HomeMeal
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** B18（issue #512）校园日历视图 UI 验收：分组、数量、待定、超范围、翻牌回调。 */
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

    private val picked = mutableListOf<HomeMeal>()

    private fun mount(activities: List<GroupBuyActivity>) {
        picked.clear()
        rule.setScrollableThemedContent {
            CampusMealCalendarView(
                activities = activities,
                merchantNames = emptyMap(),
                todayEpochDay = today,
                zoneId = zone,
                nowEpochMillis = LocalDate.ofEpochDay(today).atStartOfDay(zone).toInstant().toEpochMilli(),
                onOpenActivity = {},
                onPickMeal = { picked.add(it) },
            )
        }
    }

    @Test
    fun `same meal shows joined and other counts`() {
        val a = activity("a", today, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.JOINED)
        val b = activity("b", today, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.PENDING)
        mount(listOf(a, b))

        rule.onNodeWithText("已跟 1 · 其他 1").assertIsDisplayed()
    }

    @Test
    fun `browsing chips do not commit target, pick button returns day and slot`() {
        val a = activity("a", today, CampusMealSlot.LUNCH)
        mount(listOf(a))

        // 浏览「明天」不触发翻牌回调；切回全部后本场仍在，再点「去翻这顿」才提交。
        rule.onNodeWithTag("calendar_quick_明天").performClick()
        assertThat(picked).isEmpty()
        rule.onNodeWithTag("calendar_quick_all").performClick()

        rule.onNodeWithTag("calendar_pick_a", useUnmergedTree = true).performClick()
        assertThat(picked).containsExactly(HomeMeal(today, MealSlot.LUNCH))
    }

    @Test
    fun `date pending activities are grouped separately and cannot be picked`() {
        val pending = activity("pending", null, CampusMealSlot.LUNCH)
        mount(listOf(pending))

        rule.onNodeWithTag("calendar_date_pending_header").assertIsDisplayed()
        rule.onNodeWithTag("calendar_pick_pending").assertIsNotEnabled()
        assertThat(picked).isEmpty()
    }

    @Test
    fun `out of range day is labeled and pick button disabled`() {
        val far = activity("far", today + 10, CampusMealSlot.DINNER)
        mount(listOf(far))

        // 默认只展示「今天」，切到「全部」后超出可选窗口的场次才会出现并标注。
        rule.onNodeWithTag("calendar_quick_all").performClick()
        rule.onNodeWithTag("calendar_out_of_range_far", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("calendar_pick_far", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `quick filter narrows visible day`() {
        val todayA = activity("today", today, CampusMealSlot.BREAKFAST)
        val tomorrow = activity("tomorrow", today + 1, CampusMealSlot.LUNCH)
        mount(listOf(todayA, tomorrow))

        rule.onNodeWithTag("calendar_quick_今天").performClick()
        rule.onNodeWithTag("calendar_card_today").assertIsDisplayed()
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
        rule.onNodeWithTag("calendar_card_today").assertIsDisplayed()
        rule.onNodeWithTag("calendar_card_later").assertDoesNotExist()
        rule.onNodeWithTag("calendar_mode_MONTH").performClick()
        rule.onNodeWithTag("calendar_card_later").assertExists()
        rule.onNodeWithTag("calendar_card_next").assertDoesNotExist()
        rule.onNodeWithTag("calendar_quick_all").performClick()
        rule.onNodeWithTag("calendar_card_next").assertExists()
        assertThat(picked).isEmpty()
    }
}
