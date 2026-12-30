package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.CaptureLeadStatus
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

/**
 * 开团与线索收件箱 + 统一日历 UX 验收：
 * 待核实消息以独立纵向卡片展示（不再有顶部折叠双轨收件箱）；
 * 日历内「团餐 / 线上团购」统一分段切换；两个日历默认都落在「今天」，线上日历不再有「全部日期」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyInboxAndCalendarUxTest {

    @get:Rule
    val rule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L
    private val today: Long = LocalDate.of(2026, 12, 24).toEpochDay()

    private fun lead(id: String, rawText: String) = CaptureLead(
        id = id,
        source = CaptureLeadSource.NOTIFICATION,
        rawText = rawText,
        imageUri = null,
        merchantId = null,
        candidateMerchantName = rawText,
        status = CaptureLeadStatus.PENDING,
        slots = emptyList(),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun campusActivity(
        id: String,
        day: Long,
        slot: CampusMealSlot = CampusMealSlot.LUNCH,
        summary: String = "双拼 13.8 元",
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
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        bookingState = BookingState.ACCEPTING,
        manuallyEdited = false,
        createdAtEpochMillis = 0,
        updatedAtEpochMillis = 0,
        mealDateEpochDay = day,
        mealSlot = slot,
    )

    private fun millis(epochDay: Long, hour: Int = 10): Long =
        LocalDate.ofEpochDay(epochDay).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun onlineActivity(
        id: String,
        merchantId: String,
        summary: String,
        openAt: Long,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = null,
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        bookingState = BookingState.ACCEPTING,
        manuallyEdited = true,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mountSection(
        leads: List<CaptureLead> = emptyList(),
        initialSegment: ActivityListSegment = ActivityListSegment.BOOKABLE,
        todayEpochDay: Int = today.toInt(),
    ) {
        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = emptyList(),
                leads = leads,
                merchants = emptyList(),
                zoneId = zone,
                nowEpochMillis = now,
                initialSegment = initialSegment,
                todayEpochDay = todayEpochDay,
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
            )
        }
    }

    @Test
    fun leadInbox_standaloneInPending_showsCardsDirectly_notInBookable() {
        mountSection(leads = listOf(lead("l-1", "双拼 13.8 元 18:00"), lead("l-2", "贝果 9.9 元")))

        // 可订分段不再展示顶部折叠收件箱或线索卡片。
        rule.onNodeWithTag("lead_inbox_toggle").assertDoesNotExist()
        rule.onNodeWithTag("lead_card_0").assertDoesNotExist()
        rule.onNodeWithTag("lead_card_1").assertDoesNotExist()

        // 切到待核实分段：直接展示独立「待核实消息」纵向卡片。
        rule.onNodeWithTag("segment_PENDING_VERIFICATION").performScrollTo().performClick()
        rule.onNodeWithText("待核实消息").assertIsDisplayed()
        rule.onNodeWithTag("lead_inbox_toggle").assertDoesNotExist()
        rule.onNodeWithTag("lead_card_0").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("lead_card_1").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun leadInbox_persistsAcrossSegmentSwitch_withoutCollapsedToggle() {
        mountSection(leads = listOf(lead("l-1", "双拼 13.8 元 18:00")))

        rule.onNodeWithTag("segment_PENDING_VERIFICATION").performScrollTo().performClick()
        rule.onNodeWithTag("lead_inbox_toggle").assertDoesNotExist()
        rule.onNodeWithTag("lead_card_0").performScrollTo().assertIsDisplayed()

        // 切回可订分段后隐藏，再切回待核实分段仍直接展示。
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithTag("segment_BOOKABLE").performScrollTo().performClick()
        rule.onNodeWithTag("lead_card_0").assertDoesNotExist()
        rule.onNodeWithTag("segment_PENDING_VERIFICATION").performScrollTo().performClick()
        rule.onNodeWithTag("lead_card_0").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun leadInbox_initialPendingVerificationSegment_showsStandaloneCardsDirectly() {
        mountSection(
            leads = listOf(lead("l-1", "双拼 13.8 元 18:00")),
            initialSegment = ActivityListSegment.PENDING_VERIFICATION,
        )

        rule.onNodeWithText("待核实消息").assertIsDisplayed()
        rule.onNodeWithTag("lead_inbox_toggle").assertDoesNotExist()
        rule.onNodeWithTag("lead_card_0").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun leadInbox_hiddenWhenNoLeads() {
        mountSection(leads = emptyList())

        rule.onNodeWithTag("lead_inbox_toggle").assertDoesNotExist()
        rule.onNodeWithTag("lead_inbox_bar").assertDoesNotExist()
    }

    @Test
    fun unifiedCalendarToggle_showsGroupMealAndOnlineLabels_andSwitchesViews() {
        mountSection()

        // 列表里只有统一的「日历」入口。
        rule.onNodeWithTag("group_calendar_open").performScrollTo().performClick()
        rule.onNodeWithTag("group_view_list").performScrollTo().assertIsDisplayed().assert(hasText("返回列表"))

        // 分段标签是「团餐 / 线上团购」，不再出现旧的两套日历名。
        rule.onNodeWithTag("section_view_calendar").performScrollTo().assertIsSelected().assert(hasText("团餐"))
        rule.onNodeWithTag("group_view_calendar").performScrollTo().assertIsNotSelected().assert(hasText("线上团购"))
        rule.onNodeWithText("团餐日历").assertDoesNotExist()
        rule.onNodeWithText("团购日历").assertDoesNotExist()

        // 默认团餐视图。
        rule.onNodeWithTag("calendar_quick_今天").performScrollTo().assertIsDisplayed()

        // 切到线上团购：线上日历出现，团餐内容消失。
        rule.onNodeWithTag("group_view_calendar").performScrollTo().performClick()
        rule.onNodeWithTag("group_view_calendar").assertIsSelected()
        rule.onNodeWithTag("section_view_calendar").assertIsNotSelected()
        rule.onNodeWithTag("online_cal_mode_MONTH").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("calendar_quick_今天").assertDoesNotExist()
        rule.onNodeWithText("全部日期").assertDoesNotExist()

        // 切回团餐：分段互斥，内容回到校园日历。
        rule.onNodeWithTag("section_view_calendar").performScrollTo().performClick()
        rule.onNodeWithTag("section_view_calendar").assertIsSelected()
        rule.onNodeWithTag("calendar_quick_今天").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("online_cal_mode_MONTH").assertDoesNotExist()

        // 「返回列表」仍回到列表视图。
        rule.onNodeWithTag("group_view_list").performScrollTo().performClick()
        rule.onNodeWithTag("segment_BOOKABLE").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("group_view_calendar").assertDoesNotExist()
    }

    @Test
    fun campusMealCalendar_defaultsToToday() {
        rule.setScrollableThemedContent {
            CampusMealCalendarView(
                activities = listOf(
                    campusActivity("today", today, summary = "今日午餐"),
                    campusActivity("tomorrow", today + 1, summary = "明日午餐"),
                ),
                merchantNames = emptyMap(),
                todayEpochDay = today,
                zoneId = zone,
                onOpenActivity = {},
                nowEpochMillis = millis(today),
            )
        }

        // 首次打开「今天」已选中，只展示今天场次。
        rule.onNodeWithTag("calendar_quick_今天").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("calendar_card_today").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("calendar_card_tomorrow").assertDoesNotExist()

        // 近三天切换日期时只显示对应餐次。
        rule.onNodeWithTag("calendar_quick_明天").performScrollTo().performClick()
        rule.onNodeWithTag("calendar_card_tomorrow").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onlineCalendar_defaultsToToday_andHasNoAllDaysChip() {
        rule.setScrollableThemedContent {
            OnlineGroupBuyCalendarView(
                activities = listOf(
                    onlineActivity("today", "m-today", "今日开团", millis(today)),
                    onlineActivity("tomorrow", "m-tomorrow", "明日开团", millis(today + 1)),
                ),
                orders = emptyList(),
                merchantNames = mapOf(
                    "m-today" to "今日贝果店",
                    "m-tomorrow" to "明日吐司店",
                ),
                todayEpochDay = today,
                zoneId = zone,
                onOpenActivity = {},
            )
        }

        // 从今天起连续列出后续日程。
        rule.onNodeWithTag("online_day_$today").assertIsSelected()
        rule.onNodeWithText("今日贝果店").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("明日吐司店").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("online_cal_all_days").assertDoesNotExist()
        rule.onNodeWithText("全部日期").assertDoesNotExist()

        // 选中明天后排除今天。
        rule.onNodeWithTag("online_day_${today + 1}").performScrollTo().performClick()
        rule.onNodeWithTag("online_day_${today + 1}").assertIsSelected()
        rule.onNodeWithTag("online_day_$today").assertIsNotSelected()
        rule.onNodeWithText("明日吐司店").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("今日贝果店").assertDoesNotExist()
    }
}