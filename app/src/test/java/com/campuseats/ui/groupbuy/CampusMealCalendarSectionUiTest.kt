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
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setScrollableThemedContent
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
class CampusMealCalendarSectionUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.now(zone).toEpochDay()

    private var pickedDay: Long? = null
    private var pickedSlot: MealSlot? = null
    private var picks = 0

    private fun merchantProfile(): MerchantProfile {
        val merchant = Merchant(
            id = "m1",
            name = "校园馆",
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        return MerchantProfile(merchant = merchant, channels = emptyList(), groups = emptyList())
    }

    @Test
    fun calendarToggle_browseDoesNotPick_pickReturnsDayAndSlot() {
        val activity = GroupBuyActivity(
            id = "a1",
            merchantId = "m1",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = null,
            openAtEpochMillis = null,
            cutoffAtEpochMillis = null,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = null,
            summary = "午餐接龙",
            isClosed = false,
            disposition = GroupBuyDisposition.WATCHING,
            manuallyEdited = false,
            bookingState = BookingState.ACCEPTING,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
            mealDateEpochDay = today,
            mealSlot = CampusMealSlot.LUNCH,
        )

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(activity),
                leads = emptyList(),
                merchants = listOf(merchantProfile()),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toInt(),
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
                onPickCampusMeal = { day, slot ->
                    pickedDay = day
                    pickedSlot = slot
                    picks++
                },
            )
        }

        // 列表 / 日历切换：进入日历视图。
        rule.onNodeWithTag("group_calendar_open").performScrollTo().performClick()
        rule.onNodeWithTag("calendar_quick_今天").performScrollTo().assertIsDisplayed()

        // 浏览快捷日（明天 / 全部）只改内部过滤，不回写翻牌目标。
        rule.onNodeWithTag("calendar_quick_明天").performScrollTo().performClick()
        assertThat(picks).isEqualTo(0)
        rule.onNodeWithTag("calendar_quick_all").performScrollTo().performClick()

        // 校园、线上和列表互斥，首次翻月直接跳到下一个月，离开再回来仍保留。
        rule.onNodeWithTag("group_view_calendar").performScrollTo().performClick()
        rule.onNodeWithTag("calendar_quick_今天").assertDoesNotExist()
        rule.onNodeWithTag("online_cal_next").performScrollTo().performClick()
        val next = LocalDate.ofEpochDay(today).plusMonths(1)
        val monthLabel = "${next.year}年${next.monthValue}月"
        rule.onNodeWithText(monthLabel).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("group_view_list").performScrollTo().performClick()
        rule.onNodeWithTag("online_cal_next").assertDoesNotExist()
        rule.onNodeWithTag("activity_search").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("group_calendar_open").performScrollTo().performClick()
        rule.onNodeWithTag("group_view_calendar").performScrollTo().performClick()
        rule.onNodeWithText(monthLabel).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("section_view_calendar").performScrollTo().performClick()
        rule.onNodeWithTag("online_cal_next").assertDoesNotExist()
        assertThat(picks).isEqualTo(0)

        // 只有点「去翻这顿」才把日期与餐段交回宿主。
        rule.onNodeWithTag("calendar_pick_a1", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        assertThat(picks).isEqualTo(1)
        assertThat(pickedDay).isEqualTo(today)
        assertThat(pickedSlot).isEqualTo(MealSlot.LUNCH)
    }
}
