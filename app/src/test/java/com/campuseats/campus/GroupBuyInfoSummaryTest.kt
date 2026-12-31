package com.campuseats.campus

import com.campuseats.storage.BookingState
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.ZoneId
import org.junit.Test

class GroupBuyInfoSummaryTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-31T03:00:00Z").toEpochMilli()
    private val minute = 60_000L

    private fun activity(
        id: String = "a1",
        merchantId: String = "m1",
        accepting: Boolean = true,
        openAt: Long? = now - 30 * minute,
        cutoffAt: Long? = now + 60 * minute,
        estimated: Boolean = false,
        pickupAt: Long? = now + 90 * minute,
        closed: Boolean = false,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = "chat-secret",
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = cutoffAt,
        cutoffIsEstimated = estimated,
        pickupAtEpochMillis = pickupAt,
        summary = "内部群 http://secret.example/abc 接龙号 888",
        isClosed = closed,
        disposition = disposition,
        manuallyEdited = false,
        pickupPointRaw = "东区门口",
        bookingState = if (accepting) BookingState.ACCEPTING else BookingState.UNKNOWN,
        createdAtEpochMillis = now - 60 * minute,
        updatedAtEpochMillis = now,
    ).copy(bookingKey = "private-booking-key")

    @Test
    fun acceptingActivityBuildsReadableSummaryWithoutChatIdentity() {
        val text = activity().publicGroupBuyInfo(zone, now)
        assertThat(text).isEqualTo(
            "线上团购 · 正在接单 · 开团 12月31日 10:30 · 截单 12月31日 12:00 · 取餐 12月31日 12:30 · 取餐点 东区门口"
        )
        assertThat(text).doesNotContain("secret")
        assertThat(text).doesNotContain("接龙")
        assertThat(activity(cutoffAt = now + 30 * minute, estimated = true).publicGroupBuyInfo(zone, now))
            .contains("预计截单 12月31日 11:30")
    }

    @Test
    fun upcomingIsLabelledAndPastUnacceptedIsExcluded() {
        val upcoming = activity(accepting = false, openAt = now + 30 * minute, cutoffAt = now + 120 * minute)
        assertThat(upcoming.publicGroupBuyInfo(zone, now)).contains("即将开团")
        val map = groupBuyInfoByMerchant(
            listOf(
                upcoming,
                activity(id = "closed", closed = true),
                activity(id = "skipped", disposition = GroupBuyDisposition.SKIPPED),
                activity(id = "past", accepting = false, openAt = now - 30 * minute),
            ),
            nowMillis = now,
            zoneId = zone,
        )
        assertThat(map.keys).containsExactly("m1")
        assertThat(map.getValue("m1")).contains("即将开团")
    }

    @Test
    fun acceptingPreferredOverUpcomingAndSummaryRespectsLengthLimit() {
        val longPickup = "很长的取餐说明".repeat(60)
        val accepting = activity(id = "accept", cutoffAt = now + 90 * minute)
        val upcoming = activity(id = "upcoming", accepting = false, openAt = now + 20 * minute)
        val map = groupBuyInfoByMerchant(
            listOf(upcoming, accepting.copy(pickupPointRaw = longPickup)),
            nowMillis = now,
            zoneId = zone,
        )
        val text = map.getValue("m1")
        assertThat(text).contains("正在接单")
        assertThat(text.length).isAtMost(240)
    }
}
