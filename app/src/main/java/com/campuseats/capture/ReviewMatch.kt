package com.campuseats.capture

import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.TimeSource

internal enum class MergeField(val label: String) {
    OPEN("开团"), CUTOFF("截单"), DELIVERY("配送开始"), DELIVERY_END("配送结束"), PICKUP("取餐"),
    POINTS("补充取餐点"), SUMMARY("摘要"),
}

internal fun GroupBuyActivity.matchesReview(d: GroupBuyActivityDraft): Boolean {
    if (merchantId != d.merchantId || d.activityMode != null && activityMode != d.activityMode) return false
    if (bookingKey != null && d.bookingKey != null && bookingKey != d.bookingKey) return false
    if (activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY) {
        return bookingKey != null && bookingKey == d.bookingKey
    }
    return mealDateEpochDay != null && mealDateEpochDay == d.mealDateEpochDay &&
        mealSlot != null && mealSlot == d.mealSlot
}

internal data class ReviewMatch(val old: GroupBuyActivity, val incoming: GroupBuyActivityDraft) {
    private val points = (old.offeredPickupPointIds + listOfNotNull(old.actualPickupPointId) +
        incoming.providedPickupPointIds + listOfNotNull(incoming.pickupPointId)).distinct()

    val changes = buildMap<MergeField, Pair<Any?, Any>> {
        fun add(field: MergeField, before: Any?, after: Any?) {
            if (after != null && before != after) put(field, before to after)
        }
        add(MergeField.OPEN, old.openAtEpochMillis, incoming.openAtEpochMillis)
        add(MergeField.CUTOFF, old.cutoffAtEpochMillis, incoming.cutoffAtEpochMillis)
        add(MergeField.DELIVERY, old.deliveryStartEpochMillis, incoming.deliveryStartEpochMillis)
        add(MergeField.DELIVERY_END, old.deliveryEndEpochMillis, incoming.deliveryEndEpochMillis)
        add(MergeField.PICKUP, old.pickupAtEpochMillis, incoming.pickupAtEpochMillis)
        add(MergeField.POINTS, old.offeredPickupPointIds.takeIf { it.isNotEmpty() }, points.takeIf { it.isNotEmpty() })
        add(MergeField.SUMMARY, old.summary.ifBlank { null }, incoming.summary.trim().ifBlank { null })
    }
    val defaults = changes.filterValues { it.first == null }.keys

    fun merged(selected: Set<MergeField>): GroupBuyActivityDraft {
        require(changes.keys.containsAll(selected))
        val draft = GroupBuyActivityDraft(
            id = old.id, merchantId = old.merchantId, activityMode = old.activityMode,
            channelEntryId = old.channelEntryId, customEntry = old.customEntry,
            openAtEpochMillis = if (MergeField.OPEN in selected) incoming.openAtEpochMillis else old.openAtEpochMillis,
            cutoffAtEpochMillis = if (MergeField.CUTOFF in selected) incoming.cutoffAtEpochMillis else old.cutoffAtEpochMillis,
            cutoffIsEstimated = if (MergeField.CUTOFF in selected) incoming.cutoffIsEstimated else old.cutoffIsEstimated,
            deliveryStartEpochMillis = if (MergeField.DELIVERY in selected) incoming.deliveryStartEpochMillis else old.deliveryStartEpochMillis,
            deliveryEndEpochMillis = if (MergeField.DELIVERY_END in selected) incoming.deliveryEndEpochMillis else old.deliveryEndEpochMillis,
            pickupAtEpochMillis = if (MergeField.PICKUP in selected) incoming.pickupAtEpochMillis else old.pickupAtEpochMillis,
            summary = if (MergeField.SUMMARY in selected) incoming.summary else old.summary,
            isClosed = old.isClosed, disposition = old.disposition, tags = old.tags,
            openLeadMinutesOverride = old.openLeadMinutesOverride, cutoffLeadMinutesOverride = old.cutoffLeadMinutesOverride,
            pickupPointId = old.pickupPointId ?: points.firstOrNull()?.takeIf { MergeField.POINTS in selected },
            pickupPointRaw = old.pickupPointRaw,
            providedPickupPointIds = if (MergeField.POINTS in selected) points else old.providedPickupPointIds,
            actualPickupPointId = old.actualPickupPointId, pickupNote = old.pickupNote,
            mealSlot = old.mealSlot, mealDateEpochDay = old.mealDateEpochDay,
            bookingKey = old.bookingKey ?: incoming.bookingKey, bookingState = old.bookingState,
            followed = old.followed, reminderAtEpochMillis = old.reminderAtEpochMillis,
            timeSource = if (selected.any { it != MergeField.POINTS && it != MergeField.SUMMARY }) TimeSource.MANUAL else old.timeSource,
        )
        require(listOfNotNull(draft.openAtEpochMillis, draft.cutoffAtEpochMillis, draft.pickupAtEpochMillis)
            .zipWithNext().all { (a,b) -> a <= b } &&
            (draft.deliveryEndEpochMillis == null || draft.deliveryStartEpochMillis != null) &&
            (draft.deliveryStartEpochMillis == null || draft.pickupAtEpochMillis != null &&
                listOfNotNull(draft.deliveryStartEpochMillis, draft.deliveryEndEpochMillis, draft.pickupAtEpochMillis)
                    .zipWithNext().all { (a, b) -> a <= b })) { "合并后的时间冲突，请调整勾选项" }
        return draft
    }
}
