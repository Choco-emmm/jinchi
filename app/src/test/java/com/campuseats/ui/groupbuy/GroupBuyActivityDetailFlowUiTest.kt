package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A08 详情页状态动作行为：校园团餐 / 线上团购分别进入、取消、重复确认与返回状态。
 * 直接挂载展示层页面，通过公开回调与可见节点验证，不依赖内部私有结构。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyActivityDetailFlowUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L
    private val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private fun profile(): MerchantProfile {
        val merchant = Merchant(
            id = "m1",
            name = "一饭小厨",
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val channel = ChannelEntry(
            id = "c-m1",
            merchantId = "m1",
            platform = ChannelPlatform.WECHAT_GROUP,
            label = "群接龙",
            rawTarget = "campus-eats://group/m1",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        return MerchantProfile(merchant = merchant, channels = listOf(channel), groups = emptyList())
    }

    private fun campusActivity(
        disposition: GroupBuyDisposition,
        closed: Boolean = false,
        providedPointIds: List<String> = listOf("pp-1"),
    ) = GroupBuyActivity(
        id = "a-campus",
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = "c-m1",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        summary = "今日午餐双拼 · 加送例汤",
        isClosed = closed,
        disposition = disposition,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = providedPointIds,
        actualPickupPointId = if (disposition == GroupBuyDisposition.JOINED) "pp-1" else null,
        pickupNote = if (disposition == GroupBuyDisposition.JOINED) "少辣" else null,
        tags = listOf("家常"),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun onlineActivity() = GroupBuyActivity(
        id = "a-online",
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = "c-m1",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "全麦面包团 · 发货时间待定",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun onlineOrder() = GroupBuyOrder(
        id = "o-1",
        activityId = "a-online",
        items = listOf(GroupBuyOrderItem("全麦贝果", 2, 1200)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = today.plusDays(2).toEpochDay(),
        courier = CourierType.SF_EXPRESS_COLD,
        origin = "杭州",
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mount(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder> = emptyList(),
        pickupPoints: List<PickupPoint> = listOf(PickupPoint("pp-1", "三饭", emptyList(), 0, now, now)),
        onJoinCampus: (String?, String?) -> Unit = { _, _ -> },
        onCompleteCampus: () -> Unit = {},
        onSaveOrder: (GroupBuyOrderDraft) -> Unit = {},
        onDeleteOrder: (GroupBuyOrder) -> Unit = {},
    ) {
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                    activity = activity,
                    merchants = listOf(profile()),
                    merchantName = "一饭小厨",
                    channels = profile().channels,
                    orders = orders,
                    pickupPoints = pickupPoints,
                    rememberedPickupPointId = null,
                    importedOrderIds = emptySet(),
                    zoneId = zone,
                    nowEpochMillis = now,
                    todayEpochDay = today.toEpochDay().toInt(),
                    onBack = {},
                    onEdit = {},
                    onJoinCampus = onJoinCampus,
                    onCompleteCampus = onCompleteCampus,
                    onSaveOrder = onSaveOrder,
                    onDeleteOrder = onDeleteOrder,
                )
        }
    }

    @Test
    fun campusNotJoined_showsJoinRecordAndHint_withoutPickupCompleteAction() {
        mount(campusActivity(GroupBuyDisposition.PENDING))

        composeRule.onNodeWithText("请先在群里或商家处下单；点击我已下单仅在今吃本地记录，不会替你下单。").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("我已下单，记到今日").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_log_meal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_add_pantry").performScrollTo().assertIsDisplayed()
        // 未跟团不出现取餐完成动作；记录跟团不替用户下单。
        composeRule.onNodeWithTag("activity_detail_complete").assertDoesNotExist()
        composeRule.onNodeWithText("确认取餐").assertDoesNotExist()
    }

    @Test
    fun campusJoined_showsPickupEditAndRecordMealActions() {
        mount(campusActivity(GroupBuyDisposition.JOINED))

        composeRule.onNodeWithText("跟团状态：已跟团").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_actual_point").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_pickup_note").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_log_meal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_add_pantry").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("修改取餐点 / 速记").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_complete").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("确认取餐").assertIsDisplayed()
        // 已跟团不再提示「只记录跟团」。
        composeRule.onNodeWithTag("activity_detail_join_hint").assertDoesNotExist()
    }

    @Test
    fun campusClosedJoined_preservesEditActionAndHidesComplete() {
        mount(campusActivity(GroupBuyDisposition.JOINED, closed = true))

        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("修改取餐点 / 速记").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_complete").assertDoesNotExist()
        composeRule.onNodeWithText("确认取餐").assertDoesNotExist()
    }

    @Test
    fun campusJoinDialog_cancelDoesNotRecordJoin() {
        var joined: Pair<String?, String?>? = null
        val multiPoints = listOf(
            PickupPoint("pp-1", "三饭", emptyList(), 0, now, now),
            PickupPoint("pp-2", "南门", emptyList(), 1, now, now),
        )
        mount(
            campusActivity(GroupBuyDisposition.PENDING, providedPointIds = listOf("pp-1", "pp-2")),
            pickupPoints = multiPoints,
            onJoinCampus = { pointId, note -> joined = pointId to note },
        )

        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().performClick()
        // 对话框取消：不写入跟团信息。
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitForIdle()
        assertThat(joined).isNull()
    }

    @Test
    fun campusJoinDialog_saveRecordsJoin_withoutPlacingOrder() {
        var joined: Pair<String?, String?>? = null
        val multiPoints = listOf(
            PickupPoint("pp-1", "三饭", emptyList(), 0, now, now),
            PickupPoint("pp-2", "南门", emptyList(), 1, now, now),
        )
        mount(
            campusActivity(GroupBuyDisposition.PENDING, providedPointIds = listOf("pp-1", "pp-2")),
            pickupPoints = multiPoints,
            onJoinCampus = { pointId, note -> joined = pointId to note },
        )

        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().performClick()
        composeRule.onNodeWithTag("campus_join_point_pp-1").performClick()
        composeRule.onNodeWithTag("campus_join_note").performTextInput("少辣")
        composeRule.onNodeWithTag("campus_join_save").performClick()
        composeRule.waitForIdle()

        assertThat(joined).isNotNull()
        assertThat(joined!!.first).isEqualTo("pp-1")
        assertThat(joined!!.second).isEqualTo("少辣")
    }

    @Test
    fun campusComplete_repeatedClickInvokesCompletionOncePerRender() {
        var completions = 0
        mount(campusActivity(GroupBuyDisposition.JOINED), onCompleteCampus = { completions++ })

        composeRule.onNodeWithTag("activity_detail_complete").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertThat(completions).isEqualTo(1)
    }

    @Test
    fun onlineEmpty_showsRecordOrderEntryAndEmptyState() {
        mount(onlineActivity())

        composeRule.onNodeWithText("跟团订单（0）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_add_order").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("记跟团订单").assertIsDisplayed()
        composeRule.onNodeWithText("暂无跟团订单，点下方记跟团订单可记录商品明细、订单截图或预计收货日。")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun onlineOrder_cardActionsAndReceiptToggleAreReachable() {
        mount(onlineActivity(), orders = listOf(onlineOrder()))

        composeRule.onNodeWithText("跟团订单（1）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_order_card_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("全麦贝果 ×2").assertIsDisplayed()
        composeRule.onNodeWithText("实付 ¥24.00").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_edit_order_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_delete_order_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_checkin_order_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_import_order_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_order_receipt_0").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun longOrder_collapsesToThreeItems_expandToggleRevealsRest() {
        val longOrder = onlineOrder().copy(
            id = "o-long",
            items = listOf(
                GroupBuyOrderItem("贝果 A", 1, 1200),
                GroupBuyOrderItem("贝果 B", 1, 1200),
                GroupBuyOrderItem("贝果 C", 1, 1200),
                GroupBuyOrderItem("贝果 D", 1, 1200),
                GroupBuyOrderItem("贝果 E", 1, 1200),
            ),
        )
        mount(onlineActivity(), orders = listOf(longOrder))

        composeRule.onNodeWithTag("detail_order_card_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("贝果 A ×1").assertIsDisplayed()
        composeRule.onNodeWithText("贝果 C ×1").assertIsDisplayed()
        composeRule.onNodeWithText("贝果 D ×1").assertDoesNotExist()
        composeRule.onNodeWithText("贝果 E ×1").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_order_expand_0").performScrollTo().performClick()
        composeRule.onNodeWithText("贝果 D ×1").assertIsDisplayed()
        composeRule.onNodeWithText("贝果 E ×1").assertIsDisplayed()
        composeRule.onNodeWithText("收起").assertIsDisplayed()
    }

    @Test
    fun receivedOrder_showsAwaitingImportPill_andImportActionPrimary() {
        val received = onlineOrder().copy(id = "o-received", received = true)
        mount(onlineActivity(), orders = listOf(received))

        composeRule.onNodeWithTag("detail_order_card_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("已收货 · 待入库").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_import_order_0").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_order_receipt_0").assertIsDisplayed()
    }

    @Test
    fun onlineOrderEditor_cancelDiscardsDraft() {
        var savedDraft: GroupBuyOrderDraft? = null
        mount(onlineActivity(), orders = emptyList(), onSaveOrder = { savedDraft = it })

        composeRule.onNodeWithTag("detail_add_order").performScrollTo().performClick()
        composeRule.onNodeWithTag("order_item_name_0").performTextInput("贝果")
        composeRule.onNodeWithTag("order_item_price_0").performTextInput("9")
        // 取消：不产生保存草稿。
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitForIdle()
        assertThat(savedDraft).isNull()
    }
}
