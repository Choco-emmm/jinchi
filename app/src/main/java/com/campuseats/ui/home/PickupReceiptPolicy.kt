package com.campuseats.ui.home

import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus

/** DeliveryEvent 本身不含学校信息，归属不明时传 false。 */
data class PickupDelivery(val event: DeliveryEvent, val confirmedOwnSchool: Boolean)

data class PickupEvidence(
    val changes: List<ActivityChangeEvent> = emptyList(),
    val unreadChangeIds: Set<String> = emptySet(),
    val previousPointNamesByChangeId: Map<String, String> = emptyMap(),
    val deliveries: List<PickupDelivery> = emptyList(),
    val takeoutEtaByOrderId: Map<String, Long> = emptyMap(),
)

internal data class PickupReceipt(
    val key: String,
    val merchant: String,
    val eta: Long?,
    val arrived: Boolean,
    val changes: List<ActivityChangeEvent>,
    val previousPoint: String?,
    val compact: Boolean,
    val entry: PendingPickupEntry? = null,
    val order: TakeoutOrder? = null,
    val pointName: String? = null,
)

internal fun pickupReceipts(
    entries: List<PendingPickupEntry>,
    orders: List<TakeoutOrder>,
    takeoutEnabled: Boolean,
    nowEpochMillis: Long,
    evidence: PickupEvidence = PickupEvidence(),
    pickupPointName: (String?) -> String? = { null },
): List<PickupReceipt> = buildList<PickupReceipt> {
    // nowEpochMillis 为 0 表示调用方没给时钟（与首页其它「0 即未知」约定一致），无从判断远近，不做折叠。
    fun distant(eta: Long?) = nowEpochMillis > 0L && eta != null && eta - nowEpochMillis > 30 * 60_000L

    for (entry in entries) {
        val activity = entry.activity
        val key = when (entry) {
            is PendingPickupEntry.CampusActivityEntry -> "campus-${entry.activity.id}"
            is PendingPickupEntry.LegacyOrderEntry -> "legacy-${entry.order.id}"
        }
        val point = when (entry) {
            is PendingPickupEntry.CampusActivityEntry -> entry.activity.actualPickupPointId
            is PendingPickupEntry.LegacyOrderEntry -> entry.order.pickupPointId
        }
        val arrived = !point.isNullOrBlank() && evidence.deliveries.any { delivery ->
            val event = delivery.event
            delivery.confirmedOwnSchool && event.activityId == activity?.id &&
                event.pointId == point && event.stage == DeliveryStage.ARRIVED &&
                (event.evidenceKind == DeliveryEvidenceKind.TEXT ||
                    event.evidenceKind == DeliveryEvidenceKind.IMAGE_WITH_TEXT)
        }
        val history = evidence.changes.filter { it.activityId == activity?.id }
        val unread = history.filter {
            it.id in evidence.unreadChangeIds &&
                (it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED ||
                    it.kind == ActivityChangeKind.DELIVERY_DELAYED)
        }.sortedByDescending { it.recordedAtEpochMillis }
        val pointChange = unread.firstOrNull { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }
        val previous = pointChange?.let { change ->
            evidence.previousPointNamesByChangeId[change.id] ?: history.filter { prior ->
                prior.kind == ActivityChangeKind.PICKUP_POINT_CHANGED &&
                    prior.recordedAtEpochMillis < change.recordedAtEpochMillis
            }.maxByOrNull { prior -> prior.recordedAtEpochMillis }?.pointId?.let(pickupPointName)
        }
        val eta = activity?.pickupAtEpochMillis
        add(
            PickupReceipt(
                key, entry.merchantName, eta, arrived, unread, previous,
                compact = distant(eta) && !arrived && unread.isEmpty(),
                pointName = when (entry) {
                    is PendingPickupEntry.CampusActivityEntry -> entry.actualPickupPoint?.name ?: pickupPointName(point)
                    is PendingPickupEntry.LegacyOrderEntry -> entry.pickupPoint?.name ?: pickupPointName(point)
                        ?: entry.order.pickupPointRaw ?: entry.activity?.pickupPointRaw
                }?.takeIf(String::isNotBlank),
                entry = entry,
            ),
        )
    }
    if (takeoutEnabled) for (order in orders) {
        if (order.isTerminal) continue
        val arrived = order.status == TakeoutOrderStatus.AWAITING_PICKUP || order.droppedAtEpochMillis != null
        val eta = evidence.takeoutEtaByOrderId[order.id]
        add(
            PickupReceipt(
                "takeout-${order.id}", order.merchantName ?: "外卖订单", eta, arrived, emptyList(), null,
                compact = distant(eta) && !arrived,
                pointName = order.pickupPointRaw?.takeIf(String::isNotBlank),
                order = order,
            ),
        )
    }
}.sortedWith(compareBy<PickupReceipt> { it.compact }.thenBy { if (it.compact) it.eta else null })
