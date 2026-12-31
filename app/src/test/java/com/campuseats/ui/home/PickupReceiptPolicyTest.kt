package com.campuseats.ui.home

import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChangeEvidenceSource
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Test

internal fun receiptMeal(now: Long, eta: Long?, id: String = "a") =
    PendingPickupEntry.CampusActivityEntry(
        activity = GroupBuyActivity(
            id = id,
            merchantId = "m-$id",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = null,
            openAtEpochMillis = null,
            cutoffAtEpochMillis = now,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = eta,
            actualPickupPointId = "south",
            summary = "",
            isClosed = false,
            disposition = GroupBuyDisposition.JOINED,
            manuallyEdited = false,
            mealDateEpochDay = now / 86_400_000L,
            mealSlot = CampusMealSlot.LUNCH,
            bookingState = BookingState.ACCEPTING,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        merchantName = "食堂$id",
    )

internal fun receiptTakeout(now: Long) = TakeoutOrder(
    id = "a",
    platform = ChannelPlatform.MEITUAN,
    platformOrderId = null,
    merchantName = "面馆",
    status = TakeoutOrderStatus.AWAITING_PICKUP,
    createdAtEpochMillis = now,
    updatedAtEpochMillis = now,
)

class PickupReceiptPolicyTest {
    private val clock = FakeClock()
    private val now = clock.nowEpochMillis()
    private val meal = receiptMeal(now, now + 31 * 60_000L)

    private fun state(evidence: PickupEvidence = PickupEvidence()) =
        pickupReceipts(listOf(meal), emptyList(), false, clock.nowEpochMillis(), evidence, clock.zoneId()) {
            if (it == "north") "北门" else null
        }.single()

    @Test
    fun expandsAtExactlyThirtyMinutesAndNeverInfersArrival() {
        assertThat(state().compact).isTrue()
        clock.advanceByMillis(60_000)
        assertThat(state().compact).isFalse()
        clock.advanceByMillis(30 * 60_000L)
        assertThat(state().compact).isFalse()
        clock.advanceByMillis(1)
        assertThat(state().compact).isFalse()
        assertThat(state().arrived).isFalse()
    }

    @Test
    fun distantReceiptsAreChronologicalAndKeepTheirOwnPickupPoint() {
        val later = receiptMeal(now, now + 120 * 60_000L, "later")
        val rows = pickupReceipts(listOf(later, meal), emptyList(), false, now) {
            if (it == "south") "南门" else null
        }
        assertThat(rows.map { it.key }).containsExactly("campus-a", "campus-later").inOrder()
        assertThat(rows.first().pointName).isEqualTo("南门")
        assertThat(rows.first().compact).isTrue()
    }

    @Test
    fun unknownTimeStaysVisible() {
        val row = pickupReceipts(listOf(receiptMeal(now, null)), emptyList(), false, now).single()
        assertThat(row.compact).isFalse()
        assertThat(row.arrived).isFalse()
    }

    @Test
    fun unreadChangeKeepsEvidenceAndPriorPointFromHistory() {
        val old = ActivityChangeEvent("old", "a", ActivityChangeKind.PICKUP_POINT_CHANGED, now - 1, pointId = "north")
        val point = old.copy(id = "new", recordedAtEpochMillis = now, pointId = "south")
        val delay = ActivityChangeEvent(
            "delay", "a", ActivityChangeKind.DELIVERY_DELAYED, now,
            ChangeEvidenceSource.CAPTURED, "推迟十分钟",
        )
        val evidence = PickupEvidence(listOf(point, old, delay), setOf("new"))
        assertThat(state(evidence).compact).isFalse()
        assertThat(state(evidence).previousPoint).isEqualTo("北门")
        val delayed = state(evidence.copy(unreadChangeIds = setOf("delay")))
        assertThat(delayed.compact).isFalse()
        assertThat(delayed.changes).containsExactly(delay)
        assertThat(state(evidence.copy(unreadChangeIds = emptySet())).compact).isTrue()
    }

    @Test
    fun requiresExplicitArrivalAtChosenPointInSameActivityAndSchool() {
        val arrival = DeliveryEvent(
            "d", "a", DeliveryStage.ARRIVED, "south", null, null,
            DeliveryEvidenceKind.TEXT, "南门到了", null, now,
        )
        fun row(event: DeliveryEvent, own: Boolean = true) =
            state(PickupEvidence(deliveries = listOf(PickupDelivery(event, own))))
        assertThat(row(arrival).arrived).isTrue()
        assertThat(row(arrival).compact).isFalse()
        assertThat(row(arrival, false).compact).isTrue()
        assertThat(row(arrival.copy(activityId = "b")).arrived).isFalse()
        assertThat(row(arrival.copy(pointId = "north")).arrived).isFalse()
        assertThat(row(arrival.copy(pointId = null)).arrived).isFalse()
        assertThat(row(arrival.copy(stage = DeliveryStage.NEAR)).arrived).isFalse()
        assertThat(row(arrival.copy(evidenceKind = DeliveryEvidenceKind.AMBIGUOUS)).arrived).isFalse()
    }

    private fun event(
        stage: DeliveryStage,
        point: String? = null,
        at: Long = now,
        detail: String? = null,
        kind: DeliveryEvidenceKind = DeliveryEvidenceKind.TEXT,
    ) = DeliveryEvent("$stage-$at", "a", stage, point, null, null, kind, detail, null, at)

    private fun withEvents(vararg events: DeliveryEvent) =
        state(PickupEvidence(deliveries = events.map { PickupDelivery(it, true) }))

    @Test
    fun timelineKeepsFirstOccurrenceOfEachFactAndOnlyShowsThisMealNewestFirst() {
        val departure = event(DeliveryStage.EN_ROUTE, at = now - 2)
        val other = event(DeliveryStage.ARRIVED, "north", now - 1)
        val arrival = event(DeliveryStage.ARRIVED, "south", detail = "放在门口桌子上", kind = DeliveryEvidenceKind.IMAGE_WITH_TEXT)
        val duplicate = departure.copy(id = "again", recordedAtEpochMillis = now + 1)
        val row = withEvents(other, arrival, departure, duplicate, other.copy(activityId = "b", pointId = "west"))
        assertThat(row.timeline.map { it.time }).containsExactly(now, now - 1, now - 2).inOrder()
        assertThat(row.timeline.map { it.label }).containsExactly("已送达我的取餐点", "已送达北门", "商家已出发").inOrder()
        assertThat(row.timeline.first().detail).isEqualTo("放在门口桌子上")
        assertThat(row.timeline.map { it.ownPoint }).containsExactly(true, false, false).inOrder()
        assertThat(row.stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(row.arrived).isTrue()
    }

    @Test
    fun otherPointDeliveryCannotOverrideDepartureOrClaimArrival() {
        val other = event(DeliveryStage.ARRIVED, "north")
        assertThat(withEvents(other).compact).isTrue()
        val row = withEvents(event(DeliveryStage.EN_ROUTE, at = now - 1), other)
        assertThat(row.stage).isEqualTo(DeliveryStage.EN_ROUTE)
        assertThat(row.compact).isFalse()
        assertThat(row.arrived).isFalse()
        assertThat(row.timeline.first().label).isEqualTo("已送达北门")
        assertThat(withEvents(event(DeliveryStage.NEAR, "south")).stage).isEqualTo(DeliveryStage.NEAR)
    }

    @Test
    fun imageAndAmbiguousMessagesAreCluesOnly() {
        val row = withEvents(
            event(DeliveryStage.ARRIVED, "south", now - 1, "到南门", DeliveryEvidenceKind.IMAGE_ONLY),
            event(DeliveryStage.CANCELLED, "south", kind = DeliveryEvidenceKind.AMBIGUOUS),
        )
        assertThat(row.compact).isTrue()
        assertThat(row.stage).isNull()
        assertThat(row.timeline.map { it.stage }).containsExactly(DeliveryStage.PENDING, DeliveryStage.UNKNOWN).inOrder()
        assertThat(row.timeline.any { it.ownPoint }).isFalse()
        assertThat(row.timeline.last().detail).isNull()
        assertThat(row.timeline.last().label).contains("图片")
    }

    @Test
    fun delayPreservesOriginalAndNeverBorrowsOtherPointsTime() {
        val delay = event(DeliveryStage.DELAYED, detail = "晚到15分钟")
        val other = event(DeliveryStage.DELAYED, "north", now + 1, "延迟60分钟")
        val row = withEvents(other, delay)
        assertThat(row.stage).isEqualTo(DeliveryStage.DELAYED)
        assertThat(row.compact).isFalse()
        assertThat(row.previousEta).isEqualTo(meal.activity.pickupAtEpochMillis)
        assertThat(row.eta).isEqualTo(now + 46 * 60_000L)
        val unclear = withEvents(delay.copy(detail = "路上堵车"))
        assertThat(unclear.eta).isEqualTo(meal.activity.pickupAtEpochMillis)
        assertThat(unclear.previousEta).isNull()
    }

    @Test
    fun cancellationKeepsTheOrderAndLateProgressDoesNotReopenIt() {
        val cancelled = event(DeliveryStage.CANCELLED, "south")
        val row = withEvents(cancelled, event(DeliveryStage.EN_ROUTE, at = now + 1))
        assertThat(row.stage).isEqualTo(DeliveryStage.CANCELLED)
        assertThat(row.entry).isEqualTo(meal)
        assertThat(row.compact).isFalse()
        assertThat(row.arrived).isFalse()
        assertThat(withEvents(cancelled.copy(pointId = "north")).stage).isNull()
    }

    @Test
    fun switchAndTerminalStatesOnlyFilterTakeout() {
        val order = receiptTakeout(now)
        val pending = order.copy(id = "b", status = TakeoutOrderStatus.PENDING_DELIVERY)
        val orders = listOf(order, pending, order.copy(id = "c", status = TakeoutOrderStatus.PICKED_UP))
        val evidence = PickupEvidence(takeoutEtaByOrderId = mapOf("a" to now + 3_600_000, "b" to now + 3_600_000))
        fun rows(enabled: Boolean) = pickupReceipts(listOf(meal), orders, enabled, now, evidence)
        assertThat(rows(true).map { it.key }).containsExactly("campus-a", "takeout-a", "takeout-b")
        assertThat(rows(true).single { it.order == order }.compact).isFalse()
        assertThat(rows(true).single { it.order == pending }.compact).isTrue()
        assertThat(rows(false).single().entry).isEqualTo(meal)
    }
}
