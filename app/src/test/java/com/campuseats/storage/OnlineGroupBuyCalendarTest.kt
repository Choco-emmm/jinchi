package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * B20（issue #514）线上团购日历纯派生层测试：
 * 事件归并、四类筛选默认值、待定时间不补零点、发货日未知单列、取消 / 入库剔除、去重与分组。
 */
class OnlineGroupBuyCalendarTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val todayEpochDay = 20_000L

    private fun millis(epochDay: Long, hour: Int = 10): Long =
        LocalDate.ofEpochDay(epochDay).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun activity(
        id: String,
        merchantId: String = "m1",
        mode: GroupBuyActivityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        summary: String = "贝果团",
        openAt: Long? = null,
        cutoffAt: Long? = null,
        closed: Boolean = false,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = mode,
        channelEntryId = null,
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = cutoffAt,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = closed,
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
        etaEnd: Long? = null,
        received: Boolean? = null,
        items: List<GroupBuyOrderItem> = listOf(GroupBuyOrderItem("贝果", 2, 1800)),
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
        etaEndEpochDay = etaEnd,
        received = received,
        createdAtEpochMillis = millis(todayEpochDay),
        updatedAtEpochMillis = millis(todayEpochDay),
    )

    @Test
    fun defaultEnabledTypesHighlightOpenShipReceiptOnly() {
        assertThat(OnlineGroupBuyCalendar.DEFAULT_ENABLED_TYPES)
            .containsExactly(
                OnlineCalendarEventType.OPEN,
                OnlineCalendarEventType.SHIP,
                OnlineCalendarEventType.RECEIPT,
            )
        assertThat(OnlineCalendarEventType.CUTOFF.defaultOn).isFalse()
    }

    @Test
    fun mergesActivityOpenCutoffAndOrderShipReceiptIntoKnownGroups() {
        val activities = listOf(
            activity("a1", openAt = millis(20_001), cutoffAt = millis(20_002, 20)),
        )
        val orders = listOf(
            order("o1", "a1", shipDate = 20_003L, etaStart = 20_005L, etaEnd = 20_006L),
        )

        val model = OnlineGroupBuyCalendar.build(activities, orders, mapOf("m1" to "贝果店"), todayEpochDay, zone)

        val byDay = model.known.associate { it.dayEpochDay to it }
        assertThat(byDay.keys).containsExactly(20_001L, 20_002L, 20_003L, 20_005L)

        val openEvent = byDay.getValue(20_001L).events.single()
        assertThat(openEvent.type).isEqualTo(OnlineCalendarEventType.OPEN)
        assertThat(openEvent.epochMillis).isEqualTo(millis(20_001))

        val cutoffEvent = byDay.getValue(20_002L).events.single()
        assertThat(cutoffEvent.type).isEqualTo(OnlineCalendarEventType.CUTOFF)

        val shipEvent = byDay.getValue(20_003L).events.single()
        assertThat(shipEvent.type).isEqualTo(OnlineCalendarEventType.SHIP)
        assertThat(shipEvent.orderId).isEqualTo("o1")
        assertThat(shipEvent.orderItems.single().name).isEqualTo("贝果")

        val receiptEvent = byDay.getValue(20_005L).events.single()
        assertThat(receiptEvent.type).isEqualTo(OnlineCalendarEventType.RECEIPT)
        assertThat(receiptEvent.etaEndEpochDay).isEqualTo(20_006L)
    }

    @Test
    fun unknownTimeKeepsNullAndLandsPendingWithoutMidnight() {
        val activities = listOf(
            activity("a2", openAt = null, cutoffAt = null, summary = "预告待定"),
        )

        val model = OnlineGroupBuyCalendar.build(activities, emptyList(), emptyMap(), todayEpochDay, zone)

        assertThat(model.known).isEmpty()
        val pending = model.pendingTime.single()
        assertThat(pending.type).isEqualTo(OnlineCalendarEventType.OPEN)
        assertThat(pending.epochDay).isNull()
        assertThat(pending.epochMillis).isNull()
        assertThat(pending.summary).isEqualTo("预告待定")
    }

    @Test
    fun unknownShipDateOrderIsListedSeparately() {
        val activities = listOf(activity("a1", openAt = millis(20_001)))
        val orders = listOf(
            order("o1", "a1", shipDate = null, etaStart = null, etaEnd = null),
        )

        val model = OnlineGroupBuyCalendar.build(activities, orders, emptyMap(), todayEpochDay, zone)

        assertThat(model.known.none { it.events.any { e -> e.orderId == "o1" } }).isTrue()
        val pending = model.shipPending.single()
        assertThat(pending.type).isEqualTo(OnlineCalendarEventType.SHIP)
        assertThat(pending.epochDay).isNull()
        assertThat(pending.epochMillis).isNull()
        assertThat(pending.orderId).isEqualTo("o1")
    }

    @Test
    fun sameStoreSameDayGroupsExpandableToPerOrder() {
        val activities = listOf(activity("a1", openAt = millis(20_001)))
        val orders = listOf(
            order("o1", "a1", shipDate = 20_003L, items = listOf(GroupBuyOrderItem("贝果", 2))),
            order("o2", "a1", shipDate = 20_003L, items = listOf(GroupBuyOrderItem("可颂", 1))),
        )

        val model = OnlineGroupBuyCalendar.build(activities, orders, mapOf("m1" to "贝果店"), todayEpochDay, zone)

        val shipGroup = model.known.first { it.dayEpochDay == 20_003L }
        assertThat(shipGroup.events.map { it.orderId }).containsExactly("o1", "o2")
        assertThat(shipGroup.merchantName).isEqualTo("贝果店")
    }

    @Test
    fun campusClosedAndImportedOrdersAreExcluded() {
        val activities = listOf(
            activity("campus", mode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL, openAt = millis(20_001)),
            activity("closed", closed = true, openAt = millis(20_001)),
            activity("online", openAt = millis(20_001)),
        )
        val orders = listOf(
            order("imported", "online", shipDate = 20_003L),
            order("received", "online", shipDate = 20_003L, received = true),
        )

        val model = OnlineGroupBuyCalendar.build(
            activities, orders, emptyMap(), todayEpochDay, zone, importedOrderIds = setOf("imported"),
        )

        assertThat(model.known.flatMap { it.events }.map { it.activityId })
            .containsExactly("online")
        assertThat(model.shipPending).isEmpty()
    }

    @Test
    fun filterHidesDisabledTypesAndDropsEmptyGroups() {
        val activities = listOf(
            activity("a1", openAt = millis(20_001), cutoffAt = millis(20_002)),
        )
        val orders = listOf(
            order("o1", "a1", shipDate = 20_003L, etaStart = 20_005L),
            order("o2", "a1", shipDate = null),
        )

        val model = OnlineGroupBuyCalendar.build(activities, orders, emptyMap(), todayEpochDay, zone)
        val filtered = OnlineGroupBuyCalendar.applyFilter(model, OnlineGroupBuyCalendar.DEFAULT_ENABLED_TYPES)

        val types = filtered.known.flatMap { it.events.map { e -> e.type } }.toSet()
        assertThat(types).containsExactly(OnlineCalendarEventType.OPEN, OnlineCalendarEventType.SHIP, OnlineCalendarEventType.RECEIPT)
        assertThat(filtered.known.none { it.events.any { e -> e.type == OnlineCalendarEventType.CUTOFF } }).isTrue()
        // 发货待定订单仍单列（SHIPPING 属于默认高亮类型）。
        assertThat(filtered.shipPending.map { it.orderId }).containsExactly("o2")

        val none = OnlineGroupBuyCalendar.applyFilter(model, emptySet())
        assertThat(none.known).isEmpty()
        assertThat(none.pendingTime).isEmpty()
        assertThat(none.shipPending).isEmpty()
    }

    @Test
    fun pastEventsBeforeTodayAreNotScheduled() {
        val activities = listOf(
            activity("past", openAt = millis(todayEpochDay - 2), cutoffAt = millis(todayEpochDay - 1)),
        )
        val model = OnlineGroupBuyCalendar.build(activities, emptyList(), emptyMap(), todayEpochDay, zone)
        assertThat(model.known).isEmpty()
        assertThat(model.pendingTime).isEmpty()
    }

    @Test
    fun predictedSessionIsEmittedWithEstimatedFlagAndNoOrder() {
        val predicted = listOf(
            PredictedSession(
                merchantId = "m1",
                epochDay = todayEpochDay + 3,
                status = PredictionStatus.PREDICTED,
                openMinuteOfDay = 10 * 60,
            ),
        )

        val model = OnlineGroupBuyCalendar.build(
            activities = emptyList(),
            orders = emptyList(),
            merchantNames = mapOf("m1" to "线上贝果"),
            todayEpochDay = todayEpochDay,
            zoneId = zone,
            predictedSessions = predicted,
        )

        val events = model.known.flatMap { it.events }
        assertThat(events).hasSize(1)
        val event = events.first()
        assertThat(event.type).isEqualTo(OnlineCalendarEventType.OPEN)
        assertThat(event.predicted).isTrue()
        assertThat(event.estimated).isTrue()
        assertThat(event.canceled).isFalse()
        assertThat(event.summary).isEqualTo("线上贝果")
        // 预计场次不产生下单 / 收货事件。
        assertThat(model.shipPending).isEmpty()
    }

    @Test
    fun confirmedPredictionIsNotDuplicatedAlongsideExistingActivity() {
        val monday = todayEpochDay + 3
        val activities = listOf(activity("a1", openAt = millis(monday)))
        val predicted = listOf(
            PredictedSession(
                merchantId = "m1",
                epochDay = monday,
                status = PredictionStatus.CONFIRMED,
                openMinuteOfDay = 10 * 60,
            ),
        )

        val model = OnlineGroupBuyCalendar.build(
            activities = activities,
            orders = emptyList(),
            merchantNames = mapOf("m1" to "线上贝果"),
            todayEpochDay = todayEpochDay,
            zoneId = zone,
            predictedSessions = predicted,
        )

        val events = model.known.flatMap { it.events }
        assertThat(events.map { it.activityId }).containsExactly("a1")
        assertThat(events.none { it.predicted }).isTrue()
    }

    @Test
    fun canceledCycleIsMarkedSeparatelyFromPrediction() {
        val canceled = listOf(
            PredictedSession(
                merchantId = "m1",
                epochDay = todayEpochDay + 2,
                status = PredictionStatus.CANCELED,
            ),
        )

        val model = OnlineGroupBuyCalendar.build(
            activities = emptyList(),
            orders = emptyList(),
            merchantNames = mapOf("m1" to "线上贝果"),
            todayEpochDay = todayEpochDay,
            zoneId = zone,
            predictedSessions = canceled,
        )

        val event = model.known.flatMap { it.events }.single()
        assertThat(event.canceled).isTrue()
        assertThat(event.predicted).isFalse()
    }
}
