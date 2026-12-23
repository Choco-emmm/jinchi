package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId

/**
 * B17 · 开团列表与待核实：我跟的分组、待核实两级分组、类型可用形态纯函数测试。
 *
 * 口径（spec 22/23/26/29）：
 * - 我跟的收纳未归档的已跟团活动；已截单但仍有待取餐 / 待收货的场次继续可见；
 * - 待核实区分「等待群里补充资料」与「新识别 / 信息不全」；
 * - 仅出现一类活动形态时类型筛选隐藏。
 */
class ActivityListJoinedTest {

    private val now = 1_760_000_000_000L
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun activity(
        id: String,
        merchantId: String = "m-1",
        activityMode: GroupBuyActivityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        openAt: Long? = null,
        cutoffAt: Long? = null,
        pickupAt: Long? = null,
        isClosed: Boolean = false,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        bookingState: BookingState = BookingState.UNKNOWN,
        timeSource: TimeSource = TimeSource.MANUAL,
        mealDateEpochDay: Long? = null,
        mealSlot: CampusMealSlot? = null,
        manuallyEdited: Boolean = true,
        summary: String = "双拼 13.8 元",
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = activityMode,
        channelEntryId = null,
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

    private fun order(id: String, activityId: String, received: Boolean? = null) = GroupBuyOrder(
        id = id,
        activityId = activityId,
        items = listOf(GroupBuyOrderItem("贝果", 2, 900)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = null,
        courier = null,
        origin = null,
        received = received,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun partition(
        activities: List<GroupBuyActivity>,
        ordersByActivity: Map<String, List<GroupBuyOrder>> = emptyMap(),
        importedOrderIds: Set<String> = emptySet(),
    ) = ActivityListAssembler.partition(
        activities = activities,
        ordersByActivity = ordersByActivity,
        importedOrderIds = importedOrderIds,
        nowMillis = now,
        zone = zone,
    )

    @Test
    fun joinedBucket_keepsJoinedActiveSessions_notHistory() {
        val campusJoined = activity(
            "campus-joined", disposition = GroupBuyDisposition.JOINED,
            cutoffAt = now, bookingState = BookingState.CLOSED,
        )
        val onlineJoined = activity(
            "online-joined", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            disposition = GroupBuyDisposition.JOINED, cutoffAt = now,
        )
        // 已跟团但已结束：沉入历史，不留在我跟的。
        val endedJoined = activity(
            "ended-joined", disposition = GroupBuyDisposition.JOINED, isClosed = true,
        )

        val bucket = partition(listOf(campusJoined, onlineJoined, endedJoined))

        assertThat(bucket.joined.map { it.id }).containsExactly("campus-joined", "online-joined")
        assertThat(bucket.history.map { it.id }).containsExactly("ended-joined")
    }

    @Test
    fun joinedGroups_splitAwaitingPickup_receipt_andOther() {
        val awaitingPickup = activity(
            "pickup", disposition = GroupBuyDisposition.JOINED,
            pickupAt = now + 3_600_000L,
        )
        val awaitingReceipt = activity(
            "receipt", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            disposition = GroupBuyDisposition.JOINED, cutoffAt = now - 3_600_000L,
        )
        val receiptOrders = listOf(order("o-1", awaitingReceipt.id))
        // 线上已跟团但订单已收货入库：归其他已跟团，不再待收货。
        val receivedOnline = activity(
            "received", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            disposition = GroupBuyDisposition.JOINED, cutoffAt = now - 3_600_000L,
        )
        val receivedOrders = listOf(order("o-2", receivedOnline.id, received = true))

        val grouped = ActivityListAssembler.groupJoined(
            activities = listOf(awaitingPickup, awaitingReceipt, receivedOnline),
            ordersByActivity = mapOf(
                awaitingReceipt.id to receiptOrders,
                receivedOnline.id to receivedOrders,
            ),
            importedOrderIds = setOf("o-2"),
            nowMillis = now,
            zone = zone,
        )

        assertThat(grouped.awaitingPickup.map { it.id }).containsExactly("pickup")
        assertThat(grouped.awaitingReceipt.map { it.id }).containsExactly("receipt")
        assertThat(grouped.other.map { it.id }).containsExactly("received")
    }

    @Test
    fun pendingSplit_separatesSupplementFromNew() {
        // AI 已定位场次、只缺本期时间：待补资料。
        val supplement = activity(
            "supplement", timeSource = TimeSource.AI, bookingState = BookingState.UNKNOWN,
            mealDateEpochDay = 20_500, mealSlot = CampusMealSlot.LUNCH,
            manuallyEdited = false,
        )
        // 三时间全空、未确认意图：新识别、信息不全。
        val pendingNew = activity("new-pending")

        val bucket = partition(listOf(supplement, pendingNew))

        assertThat(bucket.pendingSupplement.map { it.id }).containsExactly("supplement")
        assertThat(bucket.pendingNew.map { it.id }).containsExactly("new-pending")
        assertThat(bucket.pending.map { it.id }).containsExactly("supplement", "new-pending")
    }

    @Test
    fun availableModes_reflectsPresentActivityModes() {
        val campus = activity("c", activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL)
        val online = activity("o", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY)

        assertThat(ActivityListFilter.availableModes(listOf(campus, online)))
            .containsExactly(GroupBuyActivityMode.CAMPUS_GROUP_MEAL, GroupBuyActivityMode.ONLINE_GROUP_BUY)
        assertThat(ActivityListFilter.availableModes(listOf(campus)))
            .containsExactly(GroupBuyActivityMode.CAMPUS_GROUP_MEAL)
        assertThat(ActivityListFilter.availableModes(emptyList())).isEmpty()
    }

    @Test
    fun cutoffJoinedWithUnfinishedOrder_staysVisible_notHistory() {
        // 已截单但仍有待收订单：按归档规则不沉入历史，仍在我跟的。
        val joined = activity(
            "joined-cutoff", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            disposition = GroupBuyDisposition.JOINED, cutoffAt = now - 3_600_000L,
        )
        val orders = listOf(order("o-1", joined.id))

        val bucket = partition(listOf(joined), ordersByActivity = mapOf(joined.id to orders))

        assertThat(bucket.history).isEmpty()
        assertThat(bucket.joined.map { it.id }).containsExactly("joined-cutoff")
        val grouped = ActivityListAssembler.groupJoined(
            listOf(joined), mapOf(joined.id to orders), emptySet(), now, zone,
        )
        assertThat(grouped.awaitingReceipt.map { it.id }).containsExactly("joined-cutoff")
    }
}
