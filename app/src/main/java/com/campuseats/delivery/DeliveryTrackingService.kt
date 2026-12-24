package com.campuseats.delivery

import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.WatchSourceRepository

/**
 * 配送通知跟踪编排（B30）：把一条到达已绑定来源的配送通知归类到本场已跟团活动，
 * 按本人实选点与本场其他点判断提醒 / 保留，并把证据落库为配送进展记录。
 *
 * 编排层只做定位、组装上下文与落库；阶段 / 点位 / 图片保护判定全部在纯规则分类器内完成。
 * 本服务不回写活动阶段、不标记取餐完成；没有已跟团活动时不归属、不落库。
 */
class DeliveryTrackingService(
    private val activities: GroupBuyRepository,
    private val watchSources: WatchSourceRepository,
    private val pickupPoints: PickupPointRepository,
) {
    /**
     * 评估一条配送通知；返回本地分类结果。
     *
     * @param sourceId 来源会话标识；为空或来源不存在时返回 null，不跟踪。
     * @param notice 通知正文 / 发送人 / 附件形态。
     */
    suspend fun evaluate(sourceId: String?, notice: DeliveryNotice): DeliveryClassification? {
        val source = sourceId?.let { watchSources.get(it) } ?: return null
        val activity = activities.findActiveJoinedCampusActivity(source.merchantId) ?: return null

        val pointsById = pickupPoints.listAll().associateBy { it.id }
        val offered = activity.offeredPickupPointIds.mapNotNull { pointsById[it] }
        val ownPoint = offered.firstOrNull { it.id == activity.actualPickupPointId }
        val otherPoints = offered.filterNot { it.id == ownPoint?.id }
        val target = DeliveryTarget(joined = true, ownPoint = ownPoint, otherPoints = otherPoints)

        val classification = DeliveryNoticeClassifier.classify(
            notice = notice,
            target = target,
            convention = source.deliveryConvention,
        )

        activities.recordDeliveryEvent(
            activityId = activity.id,
            classification = classification,
            sourceKey = sourceId,
            senderName = notice.senderName,
            detail = notice.body,
        )
        return classification
    }
}
