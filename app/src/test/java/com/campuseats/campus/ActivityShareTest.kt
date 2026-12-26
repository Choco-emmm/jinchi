package com.campuseats.campus

import com.campuseats.storage.*
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Test

class ActivityShareTest {
    private val sharedAt = 1760000000L
    private val minute = 60000L
    private val now = sharedAt * 1000 + 20 * minute
    private val original = GroupBuyActivity(
        id = "local-activity", merchantId = "local-shop", channelEntryId = "local-chat",
        openAtEpochMillis = null, cutoffAtEpochMillis = sharedAt * 1000 + 90 * minute, cutoffIsEstimated = false,
        pickupAtEpochMillis = null, summary = "聊天原文", isClosed = false, disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = false, mealDateEpochDay = 20372, mealSlot = CampusMealSlot.BREAKFAST,
        createdAtEpochMillis = sharedAt * 1000, updatedAtEpochMillis = sharedAt * 1000,
        providedPickupPointIds = listOf("p"), actualPickupPointId = "personal", pickupNote = "私人备注",
        pickupPointRaw = "微信群原文", bookingKey = "内部接龙号",
    )
    private val snapshot = original.forActivityShare("早餐铺", mapOf("p" to "三饭", "personal" to "南门"))
    private val preview = ActivityPreview(snapshot, sharedAt, sharedAt + 86400, RULE_PACK_VERSION, AppVersion.current)

    @Test fun noRawChatIdentityOrPersonalSelectionIsSent() {
        val encoded = Json.encodeToJsonElement(snapshot).toString()
        listOf("local-", "私人备注", "原文", "南门", "内部接龙号", "JOINED").forEach {
            assertThat(encoded).doesNotContain(it)
        }
        assertThat(encoded).contains("三饭")
        assertThat(encoded).contains("BREAKFAST")
        assertThat(original.copy(cutoffIsEstimated = true).forActivityShare("早餐铺", emptyMap()).cutoff).isNull()
        val guessed = original.copy(timeSource = TimeSource.HISTORY).forActivityShare("早餐铺", emptyMap())
        assertThat(guessed.mealDay).isNull()
        assertThat(guessed.slot).isNull()
        assertThat(guessed.cutoff).isNull()
    }

    @Test fun newerBreakfastClosureOnlyAppliesToUnambiguousMatchingSession() {
        val stop = original.copy(updatedAtEpochMillis = sharedAt * 1000 + 10 * minute, bookingState = BookingState.CLOSED)
        assertThat(preview.status(now, original.merchantId, listOf(stop))).contains("已截单")
        listOf(emptyList(), listOf(stop, stop.copy(id = "second")), listOf(stop.copy(merchantId = "other")),
            listOf(stop.copy(mealSlot = CampusMealSlot.LUNCH)), listOf(stop.copy(mealDateEpochDay = 20373)),
            listOf(stop.copy(updatedAtEpochMillis = sharedAt * 1000 - minute)), listOf(stop.copy(timeSource = TimeSource.HISTORY))
        ).forEach { local ->
            assertThat(preview.status(now, original.merchantId, local)).contains("核实")
        }
        assertThat(preview.status(now, null, listOf(stop))).contains("核实")
        assertThat(preview.status(checkNotNull(snapshot.cutoff), null, emptyList())).isEqualTo("已截单")
    }
}
