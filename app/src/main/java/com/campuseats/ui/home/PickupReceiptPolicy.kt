package com.campuseats.ui.home

import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.delivery.deliveryWindow
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus
import java.time.ZoneId

/** DeliveryEvent 本身不含学校信息，归属不明时传 false。 */
data class PickupDelivery(val event: DeliveryEvent, val confirmedOwnSchool: Boolean)

data class PickupEvidence(
    val changes: List<ActivityChangeEvent> = emptyList(),
    val unreadChangeIds: Set<String> = emptySet(),
    val previousPointNamesByChangeId: Map<String, String> = emptyMap(),
    val deliveries: List<PickupDelivery> = emptyList(),
    val takeoutEtaByOrderId: Map<String, Long> = emptyMap(),
)

internal data class PickupProgress(
    val time: Long,
    val label: String,
    val detail: String?,
    val stage: DeliveryStage,
    val ownPoint: Boolean,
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
    val timeline: List<PickupProgress> = emptyList(),
    val stage: DeliveryStage? = null,
    val previousEta: Long? = null,
)

private val DeliveryEvent.hasText: Boolean
    get() = evidenceKind == DeliveryEvidenceKind.TEXT || evidenceKind == DeliveryEvidenceKind.IMAGE_WITH_TEXT

private fun PickupDelivery.progress(
    point: String?,
    pointName: String?,
    pickupPointName: (String?) -> String?,
): PickupProgress {
    val own = event.hasText && confirmedOwnSchool && !point.isNullOrBlank() && point == event.pointId
    val stage = when {
        event.evidenceKind == DeliveryEvidenceKind.IMAGE_ONLY -> DeliveryStage.UNKNOWN
        event.evidenceKind == DeliveryEvidenceKind.AMBIGUOUS -> DeliveryStage.PENDING
        else -> event.stage
    }
    val location = when {
        own -> pointName
        event.pointId == null -> null
        else -> pickupPointName(event.pointId)
    }?.takeIf(String::isNotBlank) ?: event.matchedAlias?.takeIf(String::isNotBlank)
    val destination = location ?: if (own) "我的取餐点" else "其他取餐点"
    val label = when (stage) {
        DeliveryStage.EN_ROUTE -> "商家已出发"
        DeliveryStage.NEAR -> if (event.pointId == null) "即将送达，地点待确认" else "即将送达$destination"
        DeliveryStage.ARRIVED -> if (event.pointId == null) "收到送达消息，地点待确认" else "已送达$destination"
        DeliveryStage.DELAYED -> if (event.pointId == null || own) "配送延迟" else "${destination}配送延迟"
        DeliveryStage.CANCELLED -> if (event.pointId == null || own) "取消或退款通知" else "${destination}取消或退款通知"
        DeliveryStage.PENDING -> "配送消息待确认"
        DeliveryStage.UNKNOWN -> if (event.evidenceKind == DeliveryEvidenceKind.IMAGE_ONLY) "收到送餐图片，请进群查看" else "配送进展待确认"
    }
    val detail = when {
        event.evidenceKind == DeliveryEvidenceKind.IMAGE_ONLY -> null
        stage == DeliveryStage.PENDING -> event.detail?.removePrefix("待确认归属 · ")
        stage == DeliveryStage.ARRIVED && !own && event.pointId != null -> "仅记录进展，未确认是我的取餐点"
        else -> event.detail
    }?.trim()?.takeIf { it.isNotEmpty() && it != label }
    return PickupProgress(event.recordedAtEpochMillis, label, detail, stage, own)
}

// 出发、延迟与取消可针对整场。将到、送达必须命中本人实际取餐点。
private fun PickupDelivery.appliesTo(point: String?): Boolean {
    if (!confirmedOwnSchool || !event.hasText) {
        return false
    }
    val own = !point.isNullOrBlank() && point == event.pointId
    return when (event.stage) {
        DeliveryStage.NEAR, DeliveryStage.ARRIVED -> own
        DeliveryStage.EN_ROUTE, DeliveryStage.DELAYED, DeliveryStage.CANCELLED -> own || event.pointId == null
        DeliveryStage.UNKNOWN, DeliveryStage.PENDING -> false
    }
}

internal fun pickupReceipts(
    entries: List<PendingPickupEntry>,
    orders: List<TakeoutOrder>,
    takeoutEnabled: Boolean,
    nowEpochMillis: Long,
    evidence: PickupEvidence = PickupEvidence(),
    zoneId: ZoneId = ZoneId.systemDefault(),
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
        val pointName = when (entry) {
            is PendingPickupEntry.CampusActivityEntry -> entry.actualPickupPoint?.name ?: pickupPointName(point)
            is PendingPickupEntry.LegacyOrderEntry -> entry.pickupPoint?.name ?: pickupPointName(point)
                ?: entry.order.pickupPointRaw ?: entry.activity?.pickupPointRaw
        }?.takeIf(String::isNotBlank)
        val deliveries = evidence.deliveries.filter { it.event.activityId == activity?.id }
            .sortedBy { it.event.recordedAtEpochMillis }
            .distinctBy { it.event.fingerprint() }
            .asReversed()
        val relevant = deliveries.filter { it.appliesTo(point) }.map { it.event }
        // 已确认到餐后，途中的补发消息不应重新把本人状态改回配送中。
        val stage = relevant.firstOrNull { it.stage == DeliveryStage.ARRIVED || it.stage == DeliveryStage.CANCELLED }
            ?.stage ?: relevant.firstOrNull()?.stage
        val arrived = stage == DeliveryStage.ARRIVED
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
        val original = activity?.pickupAtEpochMillis ?: activity?.deliveryEndEpochMillis
        val eta = if (relevant.any { it.stage == DeliveryStage.DELAYED }) {
            activity?.deliveryWindow(relevant, zoneId)?.eta ?: original
        } else original
        add(
            PickupReceipt(
                key, entry.merchantName, eta, arrived, unread, previous,
                compact = distant(eta) && stage == null && unread.isEmpty(),
                pointName = pointName,
                entry = entry,
                timeline = deliveries.map { it.progress(point, pointName, pickupPointName) },
                stage = stage,
                previousEta = original?.takeIf { it != eta },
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
