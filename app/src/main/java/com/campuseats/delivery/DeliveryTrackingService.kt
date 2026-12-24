package com.campuseats.delivery

import com.campuseats.reminder.GroupBuyReminderMessage
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.WatchSourceRepository

/**
 * 一条配送通知在本场的归类结果：落库后的活动身份与本地分类判定。
 */
data class DeliveryEvaluation(
    val activityId: String,
    val classification: DeliveryClassification,
)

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
     * 评估一条配送通知并把证据落库；返回本地分类结果。
     *
     * @param sourceId 来源会话标识；为空或来源不存在时返回 null，不跟踪。
     * @param notice 通知正文 / 发送人 / 附件形态。
     */
    suspend fun evaluate(sourceId: String?, notice: DeliveryNotice): DeliveryEvaluation? {
        val key = sourceId?.takeIf { it.isNotBlank() } ?: return null
        val source = when (val match = watchSources.resolveBound(key)) {
            is BoundSourceMatch.Bound -> match.source
            else -> return null
        }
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
        return DeliveryEvaluation(activityId = activity.id, classification = classification)
    }

    /**
     * 评估、落库，并在命中本人点位的将到 / 已到证据时经提醒端口即时通知本人。
     * 其他点位、纯图片、歧义与未跟团均不提醒；原通知是否保留由分类结果决定，调用方不得收起。
     *
     * @param reminderPort 提醒接缝；未注入时只落库不打扰。
     */
    suspend fun handleDeliveryNotice(
        sourceKey: String?,
        notice: DeliveryNotice,
        reminderPort: GroupBuyReminderPort,
    ): DeliveryEvaluation? {
        val evaluation = evaluate(sourceKey, notice) ?: return null
        val classification = evaluation.classification
        if (classification.remindUser) {
            reminderPort.notifyNow(buildReminderMessage(evaluation.activityId, classification))
        }
        return evaluation
    }

    private fun buildReminderMessage(
        activityId: String,
        classification: DeliveryClassification,
    ): GroupBuyReminderMessage {
        val alias = classification.matchedAlias
        val stageText = classification.stage.displayName
        val body = if (alias.isNullOrBlank()) {
            "$stageText"
        } else {
            "$alias · $stageText"
        }
        return GroupBuyReminderMessage(
            id = "delivery:$activityId:${classification.stage.name}:${classification.matchedPointId.orEmpty()}",
            title = "配送提醒",
            body = body,
            activityIds = listOf(activityId),
            payload = mapOf(
                "stage" to classification.stage.name,
                "pointId" to classification.matchedPointId.orEmpty(),
            ),
        )
    }
}
