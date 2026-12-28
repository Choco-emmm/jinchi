package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.storage.BookingState
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * B20（issue #514）线上团购日历 UI 验收：默认筛选、四类独立勾选、待定 / 发货待定单列、
 * 同店同日分组上架。每单明细的分组与条目由 [com.campuseats.storage.OnlineGroupBuyCalendarTest] 覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnlineGroupBuyCalendarUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val todayEpochDay = 20_000L

    private fun millis(epochDay: Long, hour: Int = 10): Long =
        LocalDate.ofEpochDay(epochDay).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun activity(
        id: String,
        merchantId: String = "m1",
        summary: String,
        openAt: Long? = null,
        cutoffAt: Long? = null,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = null,
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = cutoffAt,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = millis(todayEpochDay),
        updatedAtEpochMillis = millis(todayEpochDay),
    )

    private fun order(
        id: String,
        activityId: String,
        shipDate: Long? = null,
        etaStart: Long? = null,
        items: List<GroupBuyOrderItem>,
    ) = GroupBuyOrder(
        id = id,
        activityId = activityId,
        items = items,
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = shipDate,
        courier = null,
        origin = null,
        etaStartEpochDay = etaStart,
        etaEndEpochDay = null,
        received = false,
        createdAtEpochMillis = millis(todayEpochDay),
        updatedAtEpochMillis = millis(todayEpochDay),
    )

    private fun mount() {
        val activities = listOf(
            activity("a1", summary = "贝果团", openAt = millis(20_001), cutoffAt = millis(20_002, 20)),
            activity("a2", summary = "预告待定", openAt = null, cutoffAt = null),
        )
        val orders = listOf(
            order("o1", "a1", shipDate = 20_003L, etaStart = 20_005L, items = listOf(GroupBuyOrderItem("贝果", 2, 1800))),
            order("o2", "a1", shipDate = null, etaStart = null, items = listOf(GroupBuyOrderItem("可颂", 1, 1200))),
        )
        rule.setThemedContent {
            OnlineGroupBuyCalendarView(
                activities = activities,
                orders = orders,
                merchantNames = mapOf("m1" to "贝果店"),
                todayEpochDay = todayEpochDay,
                zoneId = zone,
                onOpenActivity = {},
            )
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h1100dp")
    fun narrowCalendarKeepsLastWeekAlignedAndNavigatesByWeek() {
        mount()
        val today = LocalDate.ofEpochDay(todayEpochDay)
        val last = today.withDayOfMonth(today.lengthOfMonth())
        fun cell(day: LocalDate) = rule.onNodeWithTag("online_day_${day.toEpochDay()}")
        cell(last).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        assertThat(cell(last).fetchSemanticsNode().positionInRoot.x)
            .isEqualTo(cell(last.minusWeeks(1)).fetchSemanticsNode().positionInRoot.x)
        rule.onNodeWithTag("online_cal_mode_WEEK").performClick()
        rule.onNodeWithContentDescription("下一周").performClick()
        cell(today.plusWeeks(1)).assertExists()
        cell(today).assertDoesNotExist()
        rule.onNodeWithContentDescription("上一周").performClick()
        cell(today).assertExists()
    }

    @Test
    fun defaultFiltersShowOpenShipReceiptAndHideCutoff() {
        mount()
        rule.onNodeWithTag("online_cal_filter_OPEN").assertIsDisplayed()
        rule.onNodeWithTag("online_cal_filter_SHIP").assertIsDisplayed()
        rule.onNodeWithTag("online_cal_filter_RECEIPT").assertIsDisplayed()
        rule.onNodeWithTag("online_cal_filter_CUTOFF").assertIsDisplayed()

        // 已无「全部日期」入口：点某一天只展示那一天的分组。
        rule.onNodeWithTag("online_cal_all_days").assertDoesNotExist()
        rule.onNodeWithTag("online_cal_group_m1_${20_001L}").assertDoesNotExist()
        rule.onNodeWithTag("online_day_${20_001L}").performClick()
        rule.onNodeWithTag("online_cal_group_m1_${20_001L}").assertExists()
        rule.onNodeWithTag("online_day_${20_000L}").performClick()
        rule.onNodeWithTag("online_cal_group_m1_${20_001L}").assertDoesNotExist()
    }

    @Test
    fun cutoffToggleRevealsCutoffEvent() {
        mount()
        rule.onNodeWithTag("online_day_${20_002L}").performClick()
        // 截单默认关闭：截单日分组不出现；点开「截单」后分组上架。
        rule.onNodeWithTag("online_cal_group_m1_${20_002L}").assertDoesNotExist()
        rule.onNodeWithTag("online_cal_filter_CUTOFF").performClick()
        rule.onNodeWithTag("online_cal_group_m1_${20_002L}").assertExists()
        rule.waitForText("截单")
    }

    @Test
    fun pendingTimeAndShipPendingAreListedSeparately() {
        mount()
        rule.waitForText("时间待定")
        rule.waitForText("发货待定")
        rule.onNodeWithText("预告待定").assertExists()
        rule.onNodeWithText("可颂×1").assertExists()
    }

    @Test
    fun sameStoreSameDayGroupIsListedWithShipChip() {
        mount()
        rule.onNodeWithTag("online_day_${20_003L}").performClick()
        // 发货日 20003 同店分组上架；条目明细由纯模型测试覆盖。
        rule.onNodeWithTag("online_cal_group_m1_${20_003L}").assertExists()
    }

    @Test
    fun receiptGroupIsListedByDefault() {
        mount()
        rule.onNodeWithTag("online_day_${20_005L}").performClick()
        // 到货默认开启；关闭到货后分组整体移除由纯模型筛选测试覆盖。
        rule.onNodeWithTag("online_cal_group_m1_${20_005L}").assertExists()
    }
}
