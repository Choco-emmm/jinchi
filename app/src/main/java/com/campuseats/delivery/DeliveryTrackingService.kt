package com.campuseats.delivery

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.campuseats.reminder.GroupBuyReminderMessage
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.WatchSource
import com.campuseats.storage.WatchSourceRepository

/**
 * 一条配送通知在本场的归类结果：落库后的活动身份与本地分类判定。
 */
data class DeliveryEvaluation(
    val activityId: String,
    val classification: DeliveryClassification,
)

/**
 * 配送通知跟踪编排（B30 / B31）：把一条到达已绑定来源的配送通知归类到本场已跟团活动，
 * 按本人实选点与本场其他点判断提醒 / 保留，并把证据落库为配送进展记录。
 *
 * 编排层只做定位、组装上下文与落库；阶段 / 点位 / 图片保护判定全部在纯规则分类器内完成。
 * 本服务不回写活动阶段、不标记取餐完成；没有已跟团活动时不归属、不落库。
 *
 * B31 边界：
 * - 本地规则优先；AI 只在 [DeliveryAiGate] 放行时辅助把口语 / 多条上下文归一为规范文本，
 *   到餐与点位结论仍由本地证据规则复核；关闭、失败、撤权或切换模型都保留已落库事件；
 * - 不凭订单、固定间隔、他处送达推断本人到餐；不生成虚假定位或精确倒计时；
 * - 同场按点位和配送阶段分别去重，静默进展不消耗提醒。
 */
class DeliveryTrackingService(
    private val activities: GroupBuyRepository,
    private val watchSources: WatchSourceRepository,
    private val pickupPoints: PickupPointRepository,
    private val aiAssist: DeliveryAiAssistPort = NoOpDeliveryAiAssistPort,
    private val permissionResolver: DeliveryAiPermissionResolver? = null,
    private val deliveryPreferences: suspend () -> UserPreferences = { UserPreferences() },
    private val claimReminder: suspend (String) -> Boolean = { true },
    private val remindersEnabled: suspend () -> Boolean = { true },
) {
    private val estimate = Regex("预计|估计|预估|大约|稍后|将于|分钟后|小时后|ETA", RegexOption.IGNORE_CASE)
    private val allMembers = Regex("全体|所有人|全部订单|本场|整团")
    private val recording = Mutex()
    private val remindedKeys = mutableSetOf<String>()

    private data class Resolved(
        val source: WatchSource,
        val activity: GroupBuyActivity,
        val target: DeliveryTarget,
    )

    /**
     * 评估一条配送通知并把证据落库；返回本地分类结果。
     *
     * @param sourceId 来源会话标识；为空或来源不存在时返回 null，不跟踪。
     * @param notice 通知正文 / 发送人 / 附件形态。
     */
    suspend fun recordMessage(
        key: String?, body: String, time: Long, reminders: GroupBuyReminderPort,
    ): String? = try {
        handleDeliveryNotice(
            sourceKey = key,
            notice = DeliveryNotice(
                body = body,
                senderName = com.campuseats.parser.SourceTriggerPolicy.senderFromBody(body),
                attachments = com.campuseats.parser.SourceTriggerPolicy.detectAttachments(body),
                epochMillis = time,
            ),
            reminderPort = reminders,
        )
        null
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message?.trim()?.take(120)?.takeIf { it.isNotEmpty() } ?: "存储或解析异常"
    }

    suspend fun evaluate(sourceId: String?, notice: DeliveryNotice): DeliveryEvaluation? =
        process(sourceId, notice, null)

    suspend fun handleDeliveryNotice(
        sourceKey: String?,
        notice: DeliveryNotice,
        reminderPort: GroupBuyReminderPort,
    ): DeliveryEvaluation? = process(sourceKey, notice, reminderPort)

    private suspend fun process(
        sourceKey: String?, notice: DeliveryNotice, reminders: GroupBuyReminderPort?,
    ): DeliveryEvaluation? = recording.withLock {
        val resolved = resolve(sourceKey, notice) ?: return@withLock null
        val id = resolved.activity.id
        val classified = classifyResolved(resolved, sourceKey, notice)
        val own = resolved.target.ownPoint
        // 同名取餐点可能分属不同校区，明确标注校区时需要本人点位或别名佐证。
        val campusMatches = "校区" !in notice.body || own != null && (own.aliases + own.name).any {
            "校区" in it && (it.substringBefore("校区") + "校区") in notice.body
        }
        val raw = when {
            classified.stage == DeliveryStage.ARRIVED && estimate.containsMatchIn(notice.body) ->
                classified.copy(
                    stage = DeliveryStage.UNKNOWN, remindUser = false, preserveOriginal = true,
                    reason = "预计时间，尚未确认送达",
                )
            !campusMatches && classified.pointMatch == DeliveryPointMatch.OWN_POINT ->
                classified.copy(
                    pointMatch = DeliveryPointMatch.UNMATCHED, matchedPointId = null, matchedAlias = null,
                    remindUser = false, preserveOriginal = true, reason = "未确认本人校区",
                )
            else -> classified
        }
        val kind = when (raw.stage) {
            DeliveryStage.NEAR -> DeliveryReminderKind.APPROACHING.takeIf { raw.remindUser && own != null }
            DeliveryStage.ARRIVED -> DeliveryReminderKind.ARRIVED.takeIf { raw.remindUser && own != null }
            DeliveryStage.DELAYED, DeliveryStage.CANCELLED -> DeliveryReminderKind.DELAY_CANCEL.takeIf {
                raw.pointMatch == DeliveryPointMatch.OWN_POINT ||
                    (raw.pointMatch == DeliveryPointMatch.UNMATCHED &&
                        (own != null || allMembers.containsMatchIn(notice.body)))
            }
            else -> null
        }
        val key = if (kind == DeliveryReminderKind.DELAY_CANCEL) {
            "$id:${raw.stage.name}"
        } else {
            "$id:${own?.id}:${raw.stage.name}"
        }
        val eligible = kind != null && campusMatches && remindersEnabled() &&
            deliveryPreferences().let { prefs ->
                prefs.groupBuyRemindersMasterEnabled && prefs.deliveryEnabled(kind, resolved.activity.merchantId)
            } && key !in remindedKeys
        recordEvent(id, raw, sourceKey, notice)
        val notify = eligible && claimReminder(key)
        if (notify) remindedKeys.add(key)
        val result = raw.copy(remindUser = notify, preserveOriginal = !notify)
        if (notify) reminders?.notifyNow(buildReminderMessage(id, result))
        DeliveryEvaluation(id, result)
    }

    private suspend fun resolve(sourceId: String?, notice: DeliveryNotice): Resolved? {
        val key = sourceId?.takeIf { it.isNotBlank() } ?: return null
        val source = when (val match = watchSources.resolveBound(key)) {
            is BoundSourceMatch.Bound -> match.source
            else -> return null
        }
        val candidates = activities.deliveryCandidates(source.merchantId, notice.epochMillis)
        if (candidates.size > 1) {
            val pending = DeliveryClassification(
                DeliveryStage.PENDING, DeliveryPointMatch.UNMATCHED, null, null,
                DeliveryEvidenceKind.AMBIGUOUS, false, true, "待确认归属",
            )
            for (candidate in candidates) recordEvent(candidate.id, pending, key, notice)
            return null
        }
        val activity = candidates.singleOrNull() ?: return null

        val pointsById = pickupPoints.listAll().associateBy { it.id }
        val offered = activity.offeredPickupPointIds.mapNotNull { pointsById[it] }
        val ownPoint: PickupPoint? = pointsById[activity.actualPickupPointId]
            ?.takeIf { (activity.offeredPickupPointIds.isEmpty() || it in offered) && it.name != "暂不确定" }
        val otherPoints = offered.filterNot { it.id == ownPoint?.id }
        val target = DeliveryTarget(joined = true, ownPoint = ownPoint, otherPoints = otherPoints)
        return Resolved(source = source, activity = activity, target = target)
    }

    private suspend fun classifyResolved(
        resolved: Resolved,
        sourceId: String?,
        notice: DeliveryNotice,
    ): DeliveryClassification {
        var classification = DeliveryNoticeClassifier.classify(
            notice = notice,
            target = resolved.target,
            convention = resolved.source.deliveryConvention,
        )

        // 本地已得到本人点位到餐结论时无需 AI 介入；纯图片内容不交给模型猜测地点。
        // 其余不确定情形仅在授权放行时由模型归一文本，再交本地规则二次分类。
        // AI 失败 / 撤权 / 切换模型均沿用本地结果，不丢已收到的消息。
        val needsAssist = classification.stage == DeliveryStage.UNKNOWN &&
            resolved.target.ownPoint != null &&
            classification.evidenceKind != DeliveryEvidenceKind.IMAGE_ONLY
        if (needsAssist) {
            classification = tryAssist(notice, sourceId, resolved, classification)
        }
        return classification
    }

    private suspend fun recordEvent(
        activityId: String,
        classification: DeliveryClassification,
        sourceKey: String?,
        notice: DeliveryNotice,
    ) {
        activities.recordDeliveryEvent(
            activityId = activityId,
            classification = classification,
            sourceKey = sourceKey,
            senderName = notice.senderName,
            detail = when {
                classification.evidenceKind == DeliveryEvidenceKind.IMAGE_ONLY -> "送餐图片线索，请进群查看"
                classification.stage == DeliveryStage.PENDING -> "待确认归属 · ${notice.body}"
                else -> notice.body
            },
            recordedAtEpochMillis = notice.epochMillis,
        )
    }

    private suspend fun tryAssist(
        notice: DeliveryNotice,
        sourceKey: String?,
        resolved: Resolved,
        local: DeliveryClassification,
    ): DeliveryClassification {
        val resolver = permissionResolver ?: return local
        val gate = runCatching { resolver.evaluate(resolved.source) }.getOrElse {
            DeliveryAiGateDecision(false, null)
        }
        if (!gate.allow) return local

        val assist = runCatching {
            aiAssist.assist(
                notice = notice,
                context = DeliveryAssistContext(
                    activityId = resolved.activity.id,
                    sourceKey = sourceKey,
                    merchantId = resolved.activity.merchantId,
                    joined = resolved.target.joined,
                    candidatePointIds = resolved.target.otherPoints.map { it.id } +
                        listOfNotNull(resolved.target.ownPoint?.id),
                ),
            )
        }.getOrNull() ?: return local

        val normalized = assist.normalizedText.trim()
        if (normalized.isBlank()) return local

        val enrichedNotice = notice.copy(body = normalized)
        return DeliveryNoticeClassifier.classify(
            notice = enrichedNotice,
            target = resolved.target,
            convention = resolved.source.deliveryConvention,
        )
    }

    private fun buildReminderMessage(
        activityId: String,
        classification: DeliveryClassification,
    ): GroupBuyReminderMessage {
        val alias = classification.matchedAlias
        val stageText = classification.stage.displayName
        val body = if (alias.isNullOrBlank()) {
            stageText
        } else {
            "$alias · $stageText"
        }
        return GroupBuyReminderMessage(
            id = "delivery:$activityId:${classification.stage.name}:${classification.matchedPointId.orEmpty()}",
            title = if (classification.stage == DeliveryStage.CANCELLED) "今吃 · 配送取消或退款，请进群核实" else "配送提醒",
            body = body,
            activityIds = listOf(activityId),
            payload = mapOf(
                "stage" to classification.stage.name,
                "pointId" to classification.matchedPointId.orEmpty(),
            ),
        )
    }
}
