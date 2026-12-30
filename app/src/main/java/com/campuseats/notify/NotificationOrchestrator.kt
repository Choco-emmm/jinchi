package com.campuseats.notify

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.capture.withManagedOpenReminder
import com.campuseats.core.Clock
import com.campuseats.core.SystemClock
import com.campuseats.reminder.GroupBuyReminderGate
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.reminder.NoOpGroupBuyReminderPort
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.takeout.NoOpTakeoutDiagnosticRecorder
import com.campuseats.takeout.TakeoutDiagnosticRecorder
import com.campuseats.takeout.TakeoutOrderService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * 一条通知经过监听管线后的处理结果。
 */
data class NotificationHandleResult(
    val decision: ChannelDecision,
    val outcome: GroupBuyCaptureOutcome?,
)

/**
 * 通知监听编排：渠道策略判定 → 本地规则识别入库 → 捕获日志。
 *
 * 隐私边界：
 * 1. 非目标应用、用户屏蔽来源与不可监听渠道直接静默丢弃，不留任何日志；
 * 2. 命中开团 / 接龙 / 截单特征的消息才落「捕获线索」，普通私聊连同正文一起丢弃；
 * 3. 健康卡只存通知时间、来源 App、正文长度与存在性标志，标题 / 正文 / 群名不落盘；
 * 4. 已绑定群可独立屏蔽原通知，默认仍按托管设置在捕获成功后精确收起。
 */
class NotificationCaptureOrchestrator(
    private val sink: NotificationCaptureSink,
    private val auditRepository: CaptureAuditLogRepository,
    private val preferences: UserPreferencesRepository,
    private val policy: NotificationChannelPolicy = NotificationChannelPolicy(),
    private val wakeLockPort: WakeLockPort = NoOpWakeLockPort,
    private val healthRecorder: NotificationHealthRecorder = NotificationHealthRecorder(preferences),
    /** 持久化收件箱入队接缝；注入后采集段只入队并释放唤醒锁，不等网络 / 模型响应。 */
    private val inboxEnqueuer: NotificationInboxEnqueuer? = null,
    /** 绑定来源解析接缝：用于确认「已绑定且启用」的群；未注入时不收起任何通知。 */
    watchSources: WatchSourceRepository? = null,
    /** 系统通知收起端口；默认不可用，原通知保留。 */
    dismissPort: NotificationDismissPort = NoOpNotificationDismissPort,
    /** 外卖待办编排；注入后美团等平台通知走独立授权链路，不入群团餐收件箱。 */
    private val takeoutService: TakeoutOrderService? = null,
    /** Debug 专属外卖脱敏诊断采样端口；正式版固定为空实现。 */
    private val takeoutDiagnosticRecorder: TakeoutDiagnosticRecorder = NoOpTakeoutDiagnosticRecorder,
    /** 配送通知跟踪编排（B30）：纯履约到货 / 存柜通知归类到本场已跟团活动并落进展记录。 */
    private val deliveryTrackingService: DeliveryTrackingService? = null,
    /** 到餐提醒接缝；命中本人点位将到 / 已到证据时即时通知本人。 */
    private val groupBuyReminderPort: GroupBuyReminderPort = NoOpGroupBuyReminderPort,
    private val clock: Clock = SystemClock(),
) {

    /**
     * 来源级被过滤通知计数（进程内存态）：键为来源 App 包名，与健康卡 [NotificationHealthStatus.sourceAppPackage]
     * 同一口径；不含标题 / 正文 / 群名，仅供诊断过滤效果。
     */
    private val filteredNoiseByPackage = mutableMapOf<String, Int>()

    private val mentions = PersonalMentionNotifier(preferences, watchSources, groupBuyReminderPort)
    private val collapseCoordinator = NotificationCollapseCoordinator(preferences, watchSources, dismissPort)

    suspend fun handle(snapshot: NotificationSnapshot): NotificationHandleResult {
        return wakeLockPort.acquire(WAKE_LOCK_TIMEOUT_MILLIS).use { handleLocked(snapshot) }
    }

    private suspend fun handleLocked(snapshot: NotificationSnapshot): NotificationHandleResult {
        // 健康卡只记微信通知的元数据（时间 / 来源 App / 正文长度 / 存在性标志），不记标题、正文、群名。
        healthRecorder.record(snapshot)
        val prefs = preferences.observePreferences().first()
        val notificationPolicy = prefs.toNotificationPolicy()
        val decision = policy.decide(snapshot, notificationPolicy)

        val accepted = decision as? ChannelDecision.Accepted
        // 已接受的队列消息由入队端处理，渠道过滤掉的群消息仍遵循用户的整群屏蔽。
        val target = NotificationDismissRequest(
            snapshot.packageName, snapshot.key, snapshot.tag, snapshot.id,
            snapshot.systemPostTimeMillis ?: snapshot.postTimeMillis, snapshot.listenerSession,
            conversationEvidence = WechatFoldedEvidenceEvaluator.capture(snapshot),
        )
        val title = snapshot.title?.trim().orEmpty()
        val rejection = (decision as? ChannelDecision.Rejected)?.reason
        val statusNotice = rejection == RejectReason.FULFILLMENT_NOTICE || rejection == RejectReason.ORDER_STATUS_NOTICE
        val filteredMessage = statusNotice || rejection == RejectReason.IGNORED_SOURCE
        val filteredGroup = statusNotice && snapshot.packageName == NotificationChannelPolicy.WECHAT_PACKAGE &&
            title.isNotBlank() && title != NotificationChannelPolicy.WECHAT_SERVICE_NOTICE_TITLE &&
            notificationPolicy.ignoredSources.none { policy.normalize(it) == policy.normalize(title) }
        if (!snapshot.isGroupSummary && (accepted?.source == NotifySource.WECHAT_GROUP || filteredGroup)) {
            val compact = snapshot.text.orEmpty()
            val evidence = when {
                compact.isBlank() -> snapshot.expandedText.orEmpty()
                "[有人@我]" in compact -> policy.stripFoldedPrefix(compact)
                else -> policy.stripFoldedPrefix(snapshot.resolvableBody)
            }
            mentions.onMessage(
                accepted?.sourceKey ?: title, evidence, policy.isFolded(snapshot), snapshot.key,
                snapshot.systemPostTimeMillis ?: snapshot.postTimeMillis,
            )
        }
        val entryResult = if (title != NotificationChannelPolicy.WECHAT_SERVICE_NOTICE_TITLE &&
            (filteredMessage || (accepted?.source == NotifySource.WECHAT_GROUP && inboxEnqueuer == null))
        ) {
            collapseCoordinator.maybeCollapseMutedEntry(title, target, policy.isFolded(snapshot), snapshot.isGroupSummary)
        } else null
        if (entryResult?.repeated == true) return NotificationHandleResult(decision, null)
        val entryAttempt = entryResult?.collapse?.first
        suspend fun recordIgnoredDismissal() {
            val attempt = entryAttempt ?: return
            if (attempt.status != DismissStatus.CONFIRMED && attempt.status != DismissStatus.REQUESTED) return
            auditRepository.record(
                sourceName = NotifySource.WECHAT_GROUP.name,
                channelId = snapshot.channelId,
                title = title,
                bodyPreview = policy.stripFoldedPrefix(snapshot.resolvableBody),
                outcome = "Ignored",
                cleaned = false,
                dismissAttempt = attempt,
            )
        }
        if (accepted == null) {
            recordIgnoredDismissal()
            recordFilteredNoise(snapshot.packageName)
            return NotificationHandleResult(decision, outcome = null)
        }

        // 外卖平台通知：独立授权链路，不进群团餐收件箱，也不混入群词表识别。
        if (accepted.source == NotifySource.TAKEOUT_PLATFORM) {
            runCatching { takeoutDiagnosticRecorder.record(snapshot) }
            takeoutService?.handle(snapshot)
            return NotificationHandleResult(decision, outcome = null)
        }

        // 标题是会话名（群名 / 客服名 / 小程序名），只用于来源标识；
        // 解析入库只取通知正文，避免会话名污染候选商家名提取。
        // 扩展长文本更完整时优先采用，避免折叠摘要截断完整开团详情。
        val bodyText = policy.stripFoldedPrefix(snapshot.resolvableBody)
        val folded = policy.isFolded(snapshot)
        inboxEnqueuer?.let { enqueuer ->
            // 两段式管线采集段：白名单判定通过后毫秒级入队，立即释放唤醒锁；
            // 解析入库由消费段调度完成，本路径不等待网络或大模型响应。
            try {
                enqueuer.enqueue(
                    InboxEnqueueRequest(
                        sourceKey = accepted.sourceKey,
                        messageId = snapshot.key,
                        text = bodyText,
                        epochMillis = snapshot.postTimeMillis,
                        channelTarget = accepted.channelTarget,
                        notificationPackage = snapshot.packageName,
                        notificationKey = snapshot.key.takeIf { accepted.source == NotifySource.WECHAT_GROUP },
                        notificationTag = snapshot.tag,
                        notificationId = snapshot.id,
                        isFolded = folded,
                        isGroupSummary = snapshot.isGroupSummary,
                        postTimeMillis = snapshot.systemPostTimeMillis ?: snapshot.postTimeMillis,
                        listenerSession = snapshot.listenerSession,
                        conversationEvidence = target.conversationEvidence,
                    )
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // 写库 / 入队异常：只留失败审计标记，不落正文，也不触碰系统通知。
                runCatching {
                    auditRepository.record(
                        sourceName = accepted.source.name,
                        channelId = snapshot.channelId,
                        title = accepted.sourceKey,
                        bodyPreview = null,
                        outcome = FAILED_OUTCOME,
                        cleaned = false,
                        rejectReason = t.message,
                    )
                }
                return NotificationHandleResult(decision, outcome = null)
            }
            return NotificationHandleResult(decision, outcome = null)
        }
        val outcome = try {
            withManagedOpenReminder {
                sink.ingestNotification(
                    groupKey = accepted.sourceKey,
                    messageId = snapshot.key,
                    text = bodyText,
                    epochMillis = snapshot.postTimeMillis,
                    channelTarget = accepted.channelTarget,
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 解析异常仅为已跟踪的收起操作保留脱敏摘要。
            runCatching {
                auditRepository.record(
                    sourceName = accepted.source.name,
                    channelId = snapshot.channelId,
                    title = accepted.sourceKey,
                    bodyPreview = bodyText.takeIf { entryAttempt != null },
                    outcome = FAILED_OUTCOME,
                    cleaned = false,
                    dismissAttempt = entryResult?.collapse?.first,
                    rejectReason = t.message,
                )
            }
            return NotificationHandleResult(decision, outcome = null)
        }

        // 普通聊天仅在有收起操作时记录。
        if (outcome == GroupBuyCaptureOutcome.Ignored) {
            recordIgnoredDismissal()
            recordFilteredNoise(snapshot.packageName)
            return NotificationHandleResult(decision, outcome)
        }
        // 纯履约到货 / 存柜通知：忽略且不新建活动；B30 另归到本场已跟团活动记配送进展，
        // 命中本人点位将到 / 已到才提醒，不猜测图内地点。
        if (outcome == GroupBuyCaptureOutcome.FulfillmentIgnored) {
            val deliveryFailure = recordDeliveryProgress(
                accepted.sourceKey, bodyText, snapshot.postTimeMillis,
            )
            auditRepository.record(
                sourceName = accepted.source.name,
                channelId = snapshot.channelId,
                title = accepted.sourceKey,
                bodyPreview = if (entryAttempt != null) bodyText else snapshot.text,
                outcome = "Ignored",
                cleaned = false,
                dismissAttempt = entryResult?.collapse?.first,
                rejectReason = if (deliveryFailure == null) {
                    "纯履约到货 / 存柜通知"
                } else {
                    "纯履约到货 / 存柜通知；配送进展落库失败：$deliveryFailure"
                },
            )
            return NotificationHandleResult(decision, outcome)
        }

        val (attempt, collapseReason) = if (accepted.source == NotifySource.WECHAT_GROUP) {
            entryResult?.collapse ?: collapseCoordinator.maybeCollapse(
                accepted.sourceKey, outcome,
                target,
                isFolded = policy.isFolded(snapshot),
                isGroupSummary = snapshot.isGroupSummary,
            )
        } else {
            null to null
        }

        if (outcome is GroupBuyCaptureOutcome.AutoPromoted && outcome.createdCount > 0) {
            GroupBuyReminderGate.notifyCreated(outcome, preferences, groupBuyReminderPort, nowMillis = clock.nowEpochMillis())
            outcome.activities.firstOrNull()?.id?.let { firstId ->
                runCatching { preferences.recordFirstCapturedGroupBuyActivity(firstId) }
            }
        }
        val leadId = (outcome as? GroupBuyCaptureOutcome.LeadCreated)?.lead?.id
        val activityId = when (outcome) {
            is GroupBuyCaptureOutcome.AutoPromoted -> outcome.activities.firstOrNull()?.id
            is GroupBuyCaptureOutcome.ClosedExisting -> outcome.activities.firstOrNull()?.id
            is GroupBuyCaptureOutcome.CutoffUpdated -> outcome.activity.id
            is GroupBuyCaptureOutcome.DeliveryUpdated -> outcome.activity.id
            else -> null
        }
        val hit = when (outcome) {
            is GroupBuyCaptureOutcome.LeadCreated -> outcome.hit
            is GroupBuyCaptureOutcome.AutoPromoted -> outcome.hit
            else -> null
        }
        auditRepository.record(
            sourceName = accepted.source.name,
            channelId = snapshot.channelId,
            title = accepted.sourceKey,
            bodyPreview = if (attempt != null) bodyText else snapshot.text,
            outcome = outcome.auditOutcome,
            cleaned = false,
            dismissAttempt = attempt,
            leadId = leadId,
            activityId = activityId,
            rejectReason = collapseReason,
            hitKeyword = hit?.keyword,
            hitOrigin = hit?.origin?.name,
        )
        return NotificationHandleResult(decision, outcome)
    }

    /**
     * 配送进展归并：把纯履约通知交给配送跟踪服务归类落库。通知快照不单独携带发送人昵称，
     * 从正文开头「昵称：」前缀解析可读发送人（解析不到则为 null，按不限制发送人处理）；
     * 附件集合为空，纯图片由正文里的图片占位标记识别；异常时返回可写入审计的失败原因，
     * 由调用方保留原通知并在消息记录里留下可见诊断。
     */
    private suspend fun recordDeliveryProgress(
        sourceKey: String,
        bodyText: String,
        epochMillis: Long,
    ): String? {
        return deliveryTrackingService?.recordMessage(sourceKey, bodyText, epochMillis, groupBuyReminderPort)
    }

    /** 来源级被过滤通知计数快照（只读）：键为来源 App 包名；诊断过滤效果用，不含标题 / 正文 / 会话名。 */
    fun filteredNoiseCounts(): Map<String, Int> = synchronized(filteredNoiseByPackage) { filteredNoiseByPackage.toMap() }

    private fun recordFilteredNoise(packageName: String?) {
        val key = packageName?.trim().orEmpty().ifEmpty { UNKNOWN_NOISE_SOURCE }
        synchronized(filteredNoiseByPackage) {
            filteredNoiseByPackage[key] = (filteredNoiseByPackage[key] ?: 0) + 1
        }
    }

    companion object {
        const val FAILED_OUTCOME = "Failed"
        const val UNKNOWN_OUTCOME = "Unknown"
        const val WAKE_LOCK_TIMEOUT_MILLIS = 10_000L
        private const val UNKNOWN_NOISE_SOURCE = "unknown"
    }
}
