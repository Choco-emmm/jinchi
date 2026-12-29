package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.CaptureLeadStatus
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.testutil.setScrollableThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * B17 · 开团列表与待核实 UI 验收：我跟的分组、单类型隐藏筛选、待核实两级分组与批量丢弃、
 * 校园待取餐主操作。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class B17GroupListUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private var discardedLeadIds: MutableList<String> = mutableListOf()

    private fun merchantProfile(id: String, name: String, supplyMode: SupplyMode): MerchantProfile {
        val merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val channel = ChannelEntry(
            id = "ch-$id",
            merchantId = id,
            platform = ChannelPlatform.WECHAT_GROUP,
            label = "群接龙",
            rawTarget = "campus-eats://group/$id",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        return MerchantProfile(merchant = merchant, channels = listOf(channel), groups = emptyList())
    }

    private fun activity(
        id: String,
        mode: GroupBuyActivityMode,
        disposition: GroupBuyDisposition,
        bookingState: BookingState,
        openAt: Long?,
        cutoffAt: Long? = null,
        pickupAt: Long? = null,
        summary: String = "双拼 13.8 元",
        timeSource: TimeSource = TimeSource.MANUAL,
        mealDateEpochDay: Long? = null,
        mealSlot: CampusMealSlot? = null,
        isClosed: Boolean = false,
        manuallyEdited: Boolean = true,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m-$id",
        activityMode = mode,
        channelEntryId = "ch-m-$id",
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = cutoffAt,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = pickupAt,
        summary = summary,
        isClosed = isClosed,
        disposition = disposition,
        bookingState = bookingState,
        timeSource = timeSource,
        mealDateEpochDay = mealDateEpochDay,
        mealSlot = mealSlot,
        manuallyEdited = manuallyEdited,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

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

    private fun mount(
        activities: List<GroupBuyActivity>,
        leads: List<CaptureLead> = emptyList(),
        ordersByActivity: Map<String, List<GroupBuyOrder>> = emptyMap(),
        initialSegment: com.campuseats.storage.ActivityListSegment = com.campuseats.storage.ActivityListSegment.BOOKABLE,
        merchants: List<MerchantProfile> = emptyList(),
    ) {
        discardedLeadIds = mutableListOf()
        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = activities,
                leads = leads,
                merchants = merchants,
                zoneId = zone,
                nowEpochMillis = now,
                initialSegment = initialSegment,
                ordersByActivity = ordersByActivity,
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onDiscardLeads = { discardedLeadIds.addAll(it) },
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
            )
        }
    }

    @Test
    fun joinedSegment_groupsAwaitingPickupAndReceipt() {
        val pickup = activity(
            "pickup", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.JOINED,
            BookingState.ACCEPTING, openAt = now - 3_600_000L, pickupAt = now + 3_600_000L,
            summary = "校园午餐待取餐",
        )
        val receiptOrder = GroupBuyOrder(
            id = "o-1",
            activityId = "receipt",
            items = listOf(GroupBuyOrderItem("贝果", 2, 900)),
            totalPaidCents = null,
            totalManuallyOverridden = false,
            shipDateEpochDay = null,
            courier = null,
            origin = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val receipt = activity(
            "receipt", GroupBuyActivityMode.ONLINE_GROUP_BUY, GroupBuyDisposition.JOINED,
            BookingState.ACCEPTING, openAt = now - 3_600_000L, summary = "线上团购待收货",
        )

        mount(
            activities = listOf(pickup, receipt),
            ordersByActivity = mapOf(receipt.id to listOf(receiptOrder)),
            merchants = listOf(
                merchantProfile("pickup", "校园馆", SupplyMode.CAMPUS_GROUP_MEAL),
                merchantProfile("receipt", "线上店", SupplyMode.ONLINE_BAKERY),
            ),
        )

        rule.onNodeWithTag("segment_JOINED").performScrollTo().performClick()

        rule.onNodeWithText("待取餐").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("待收货").performScrollTo().assertIsDisplayed()
        // 已跟团卡片主操作统一展示「已跟团」入口。
        rule.onNodeWithTag("card_main_joined_pickup").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("card_main_joined_receipt").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun singleMode_hidesTypeFilter() {
        val campus = activity(
            "c1", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.ACCEPTING, openAt = now - 3_600_000L,
        )
        mount(listOf(campus))
        // 仅校园团餐：类型切换隐藏。
        rule.onNodeWithTag("group_filter_toggle").performScrollTo().performClick()
        rule.onNodeWithTag("filter_mode_ALL").assertDoesNotExist()
    }

    @Test
    fun mixedMode_showsTypeFilter() {
        val campus = activity(
            "c1", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.ACCEPTING, openAt = now - 3_600_000L,
        )
        val online = activity(
            "o1", GroupBuyActivityMode.ONLINE_GROUP_BUY, GroupBuyDisposition.PENDING,
            BookingState.ACCEPTING, openAt = now - 3_600_000L,
        )
        mount(listOf(campus, online))
        // 两类都出现：类型切换可见。
        rule.onNodeWithTag("group_filter_toggle").performScrollTo().performClick()
        rule.onNodeWithTag("filter_mode_ALL").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun pendingSegment_groupsNewMessagesSupplementAndNewActivity_batchDiscard() {
        val supplement = activity(
            "supplement", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.UNKNOWN, openAt = null,
            timeSource = TimeSource.AI,
            mealDateEpochDay = LocalDate.of(2025, 10, 10).toEpochDay(),
            mealSlot = CampusMealSlot.LUNCH,
            manuallyEdited = false,
            summary = "等群里补充时间",
        )
        val pendingNew = activity(
            "new-pending", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.UNKNOWN, openAt = null, summary = "信息不全待核实",
        )

        mount(
            activities = listOf(supplement, pendingNew),
            leads = listOf(lead("lead-1", "双拼 13.8 元 18:00"), lead("lead-2", "贝果 9.9 元")),
            initialSegment = com.campuseats.storage.ActivityListSegment.PENDING_VERIFICATION,
        )

        // 待核实页面直接上下浏览消息卡片，通过「多选」切换勾选与批量忽略。
        rule.onNodeWithText("待核实消息").assertIsDisplayed()
        rule.onNodeWithText("待补资料").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("待核实活动").performScrollTo().assertIsDisplayed()

        rule.onNodeWithTag("lead_multi").performScrollTo().performClick()
        rule.onNodeWithTag("lead_select_0").performScrollTo().performClick()
        rule.onNodeWithTag("lead_select_1").performScrollTo().performClick()
        rule.onNodeWithTag("lead_batch_bar").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("lead_batch_discard").performScrollTo().performClick()

        assertThat(discardedLeadIds).containsExactly("lead-1", "lead-2")
    }

    @Test
    fun bookableSegment_showsTodayCutoffSection_fromFullFilteredActivities() {
        val bookable = activity(
            "open-1", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.ACCEPTING, openAt = now - 7_200_000L, cutoffAt = now + 3_600_000L,
            mealDateEpochDay = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay(),
            mealSlot = CampusMealSlot.DINNER,
            summary = "晚餐可订",
        )
        val cutoffToday = activity(
            "cut-1", GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyDisposition.PENDING,
            BookingState.CLOSED, openAt = now - 7_200_000L, cutoffAt = now - 600_000L,
            mealDateEpochDay = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay(),
            mealSlot = CampusMealSlot.LUNCH,
            summary = "午餐已截单",
        ).copy(cutoffIsEstimated = true)

        mount(
            activities = listOf(bookable, cutoffToday),
            merchants = listOf(
                merchantProfile("open-1", "晚餐馆", SupplyMode.CAMPUS_GROUP_MEAL),
                merchantProfile("cut-1", "米里食堂", SupplyMode.CAMPUS_GROUP_MEAL),
            ),
        )

        rule.onNodeWithTag("groupbuy_today_cutoff_section").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("今日已截单 1 场").assertIsDisplayed()
        rule.onNodeWithTag("groupbuy_today_cutoff_toggle").performClick()
        rule.onNodeWithTag("groupbuy_edit_rule_cut-1").assertIsDisplayed()
    }

    @Test
    fun closedJoinedWithUnfinishedOrder_staysVisibleInJoined() {
        // 已截单但仍有待收订单：不沉入历史，继续留在我跟的。
        val receiptOrder = GroupBuyOrder(
            id = "o-9",
            activityId = "cutoff-joined",
            items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
            totalPaidCents = null,
            totalManuallyOverridden = false,
            shipDateEpochDay = null,
            courier = null,
            origin = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val cutoffJoined = activity(
            "cutoff-joined", GroupBuyActivityMode.ONLINE_GROUP_BUY, GroupBuyDisposition.JOINED,
            BookingState.CLOSED, openAt = now - 3_600_000L, cutoffAt = now - 3_600_000L,
            summary = "已截单待收货",
        )

        mount(
            activities = listOf(cutoffJoined),
            ordersByActivity = mapOf(cutoffJoined.id to listOf(receiptOrder)),
            initialSegment = com.campuseats.storage.ActivityListSegment.JOINED,
        )

        rule.onNodeWithText("待收货").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("card_main_joined_cutoff-joined").performScrollTo().assertIsDisplayed()
    }
}
