package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** B18（issue #512）校园日历归场分组模型测试。 */
class CampusMealCalendarTest {

    private fun activity(
        id: String,
        day: Long? = null,
        slot: CampusMealSlot? = null,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        isClosed: Boolean = false,
        mode: GroupBuyActivityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        summary: String = "测试团",
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m1",
        activityMode = mode,
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = isClosed,
        disposition = disposition,
        manuallyEdited = false,
        createdAtEpochMillis = 0,
        updatedAtEpochMillis = 0,
        mealDateEpochDay = day,
        mealSlot = slot,
    )

    @Test
    fun unhandledActivitiesUseBookingStageForCalendarStatus() {
        val unknown = activity("unknown", 0, CampusMealSlot.LUNCH)
        val open = unknown.copy(id = "open", openAtEpochMillis = 10, cutoffAtEpochMillis = 30)
        val model = CampusMealCalendar.build(
            listOf(open, unknown, open.copy(id = "later", openAtEpochMillis = 25), open.copy(id = "past", cutoffAtEpochMillis = 15)),
            nowEpochMillis = 20,
            zoneId = java.time.ZoneOffset.UTC,
        )
        assertThat(model.known.single().items.map { it.status }).containsExactly(
            CampusCalendarStatus.BOOKABLE, CampusCalendarStatus.PENDING,
            CampusCalendarStatus.UPCOMING, CampusCalendarStatus.CUTOFF,
        ).inOrder()
    }

    @Test
    fun `same meal groups together with joined and other counts`() {
        val day = 100L
        val a = activity("a", day, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.JOINED)
        val b = activity("b", day, CampusMealSlot.LUNCH, disposition = GroupBuyDisposition.PENDING)
        val model = CampusMealCalendar.build(listOf(a, b), nowEpochMillis = 0L)

        assertThat(model.known).hasSize(1)
        val group = model.known.single()
        assertThat(group.joinedCount).isEqualTo(1)
        assertThat(group.otherCount).isEqualTo(1)
        assertThat(group.items).hasSize(2)
    }

    @Test
    fun `known date with null slot is grouped as slot pending`() {
        val day = 100L
        val a = activity("a", day, null)
        val model = CampusMealCalendar.build(listOf(a), nowEpochMillis = 0L)

        assertThat(model.known).hasSize(1)
        assertThat(model.known.single().slot).isNull()
        assertThat(model.known.single().dayEpochDay).isEqualTo(day)
    }

    @Test
    fun `null date activities land in date pending bucket`() {
        val a = activity("a", null, CampusMealSlot.LUNCH)
        val b = activity("b", null, null)
        val model = CampusMealCalendar.build(listOf(a, b), nowEpochMillis = 0L)

        assertThat(model.known).isEmpty()
        assertThat(model.datePending.sumOf { it.items.size }).isEqualTo(2)
    }

    @Test
    fun `online group buy and history are excluded`() {
        val online = activity("online", 100L, CampusMealSlot.LUNCH, mode = GroupBuyActivityMode.ONLINE_GROUP_BUY)
        val history = activity("history", 101L, CampusMealSlot.LUNCH, isClosed = true)
        val model = CampusMealCalendar.build(listOf(online, history), nowEpochMillis = 0L, isHistory = { it.isClosed })

        assertThat(model.totalCount).isEqualTo(0)
    }

    @Test
    fun `picker window is today through today plus six days`() {
        assertThat(CampusMealCalendar.isWithinPicker(100, 100)).isTrue()
        assertThat(CampusMealCalendar.isWithinPicker(106, 100)).isTrue()
        assertThat(CampusMealCalendar.isWithinPicker(99, 100)).isFalse()
        assertThat(CampusMealCalendar.isWithinPicker(107, 100)).isFalse()
    }

    @Test
    fun `filterByDay keeps only selected day and leaves date pending intact`() {
        val d100 = activity("d100", 100L, CampusMealSlot.LUNCH)
        val d101 = activity("d101", 101L, CampusMealSlot.LUNCH)
        val pending = activity("pending", null, null)
        val model = CampusMealCalendar.build(listOf(d100, d101, pending), nowEpochMillis = 0L)

        val filtered = CampusMealCalendar.filterByDay(model, 100L)
        assertThat(filtered.known).hasSize(1)
        assertThat(filtered.datePending.sumOf { it.items.size }).isEqualTo(1)
    }
}
