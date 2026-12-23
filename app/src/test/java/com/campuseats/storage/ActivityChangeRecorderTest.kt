package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B29 纯规则：本场变动 diff 只在状态真正变化时出事件；终态之后迟到的 diff 不回补；
 * 去重指纹不含时刻，同一事实重复到达不会产生第二条。
 */
class ActivityChangeRecorderTest {

    private fun act(
        id: String = "a-1",
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        isClosed: Boolean = false,
        actualPointId: String? = null,
        pickupNote: String? = null,
        deliveryStart: Long? = null,
        deliveryEnd: Long? = null,
        pickupAt: Long? = null,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m-1",
        channelEntryId = null,
        openAtEpochMillis = 1_760_000_000_000L,
        cutoffAtEpochMillis = 1_760_000_360_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = pickupAt,
        summary = "今日团餐",
        isClosed = isClosed,
        disposition = disposition,
        manuallyEdited = false,
        actualPickupPointId = actualPointId,
        pickupNote = pickupNote,
        deliveryStartEpochMillis = deliveryStart,
        deliveryEndEpochMillis = deliveryEnd,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    @Test
    fun joinEmitsJoinedPointAndNoteEvents() {
        val previous = act()
        val current = act(
            disposition = GroupBuyDisposition.JOINED,
            actualPointId = "pp-2",
            pickupNote = "12点取",
        )

        val events = ActivityChangeRecorder.diff(previous, current, 2_000L, ChangeEvidenceSource.MANUAL)

        assertThat(events.map { it.kind }).containsExactly(
            ActivityChangeKind.JOINED,
            ActivityChangeKind.PICKUP_POINT_CHANGED,
            ActivityChangeKind.NOTE_CHANGED,
        )
        assertThat(events.first { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }.pointId)
            .isEqualTo("pp-2")
    }

    @Test
    fun terminalActivitySuppressesLaterDiff() {
        val previous = act(disposition = GroupBuyDisposition.SKIPPED)
        val current = act(disposition = GroupBuyDisposition.SKIPPED, actualPointId = "pp-1")

        assertThat(ActivityChangeRecorder.diff(previous, current, 3_000L, ChangeEvidenceSource.MANUAL))
            .isEmpty()
    }

    @Test
    fun terminalAfterCompletionSuppressesLaterDiff() {
        val previous = act(pickupAt = 9_000L)
        val current = act(pickupAt = 9_000L, actualPointId = "pp-1")

        assertThat(ActivityChangeRecorder.diff(previous, current, 9_100L, ChangeEvidenceSource.MANUAL))
            .isEmpty()
    }

    @Test
    fun laterDeliveryEmitsDelayOnlyWhenPriorTimeExists() {
        val previous = act(deliveryStart = 1_000L, deliveryEnd = 1_200L)
        val current = act(deliveryStart = 2_000L, deliveryEnd = 2_200L)

        val events = ActivityChangeRecorder.diff(previous, current, 2_100L, ChangeEvidenceSource.CAPTURED)
        assertThat(events.map { it.kind }).containsExactly(ActivityChangeKind.DELIVERY_DELAYED)

        // 首次从空补到具体时刻不算延迟。
        val fromNull = ActivityChangeRecorder.diff(act(), act(deliveryStart = 2_000L), 2_100L, ChangeEvidenceSource.CAPTURED)
        assertThat(fromNull).isEmpty()
    }

    @Test
    fun skipEmitsCancel() {
        val previous = act(disposition = GroupBuyDisposition.PENDING)
        val current = act(disposition = GroupBuyDisposition.SKIPPED)

        val events = ActivityChangeRecorder.diff(previous, current, 4_000L, ChangeEvidenceSource.MANUAL)
        assertThat(events.map { it.kind }).containsExactly(ActivityChangeKind.CANCELED)
    }

    @Test
    fun fingerprintIsStableAcrossRecordedTimes() {
        val one = ActivityChangeEvent(
            id = "e-1", activityId = "a-1", kind = ActivityChangeKind.JOINED,
            recordedAtEpochMillis = 1_000L,
        )
        val two = one.copy(id = "e-2", recordedAtEpochMillis = 9_999L)

        assertThat(one.fingerprint()).isEqualTo(two.fingerprint())
    }
}
