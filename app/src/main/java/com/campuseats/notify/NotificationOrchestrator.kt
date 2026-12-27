package com.campuseats.notify

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.parser.ParseMode
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.reminder.NoOpGroupBuyReminderPort
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.UserPreferences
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
 * 4. 仅在用户开启托管、确认绑定且成功保存后，才按逐群档位收起被捕获的那一条通知；
 *    私聊、合并、未知来源、模糊取餐消息、保存失败或通知已替换一律保留原通知。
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
    private val watchSources: WatchSourceRepository? = null,
    /** 系统通知收起端口；默认不可用，原通知保留。 */
    private val dismissPort: NotificationDismissPort = NoOpNotificationDismissPort,
    /** 外卖待办编排；注入后美团等平台通知走独立授权链路，不入群团餐收件箱。 */
    private val takeoutService: TakeoutOrderService? = null,
    /** Debug 专属外卖脱敏诊断采样端口；正式版固定为空实现。 */
    private val takeoutDiagnosticRecorder: TakeoutDiagnosticRecorder = NoOpTakeoutDiagnosticRecorder,
    /** 配送通知跟踪编排（B30）：纯履约到货 / 存柜通知归类到本场已跟团活动并落进展记录。 */
    private val deliveryTrackingService: DeliveryTrackingService? = null,
    /** 到餐提醒接缝；命中本人点位将到 / 已到证据时即时通知本人。 */
    private val groupBuyReminderPort: GroupBuyReminderPort = NoOpGroupBuyReminderPort,
) {

    /**
     * 来源级被过滤通知计数（进程内存态）：键为来源 App 包名，与健康卡 [NotificationHealthStatus.sourceAppPackage]
     * 同一口径；不含标题 / 正文 / 群名，仅供诊断过滤效果。
     */
    private val filteredNoiseByPackage = mutableMapOf<String, Int>()

    suspend fun handle(snapshot: NotificationSnapshot): NotificationHandleResult {
        wakeLockPort.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
        return try {
            handleLocked(snapshot)
        } finally {
            wakeLockPort.release()
        }
    }

    private suspend fun handleLocked(snapshot: NotificationSnapshot): NotificationHandleResult {
        // 健康卡只记微信通知的元数据（时间 / 来源 App / 正文长度 / 存在性标志），不记标题、正文、群名。
        healthRecorder.record(snapshot)
        val prefs = preferences.observePreferences().first()
        val notificationPolicy = prefs.toNotificationPolicy()
        val decision = policy.decide(snapshot, notificationPolicy)

        val accepted = decision as? ChannelDecision.Accepted
        if (accepted == null) {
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
                        notificationKey = snapshot.key,
                        notificationTag = snapshot.tag,
                        notificationId = snapshot.id,
                        isFolded = policy.isFolded(snapshot),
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
            sink.ingestNotification(
                groupKey = accepted.sourceKey,
                messageId = snapshot.key,
                text = bodyText,
                epochMillis = snapshot.postTimeMillis,
                channelTarget = accepted.channelTarget,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 写库 / 解析异常：只留失败标记，不落正文，也不触碰系统通知。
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

        // 未命中开团 / 接龙 / 截单特征：静默丢弃，不写线索也不写捕获日志。
        if (outcome == GroupBuyCaptureOutcome.Ignored) {
            recordFilteredNoise(snapshot.packageName)
            return NotificationHandleResult(decision, outcome)
        }
        // 纯履约到货 / 存柜通知：忽略且不新建活动；B30 另归到本场已跟团活动记配送进展，
        // 命中本人点位将到 / 已到才提醒，其余形态保留原通知，不收起、不猜测图内地点。
        if (outcome == GroupBuyCaptureOutcome.FulfillmentIgnored) {
            val deliveryFailure = recordDeliveryProgress(
                accepted.sourceKey, bodyText, snapshot.postTimeMillis,
            )
            auditRepository.record(
                sourceName = accepted.source.name,
                channelId = snapshot.channelId,
                title = accepted.sourceKey,
                bodyPreview = snapshot.text,
                outcome = "Ignored",
                cleaned = false,
                rejectReason = if (deliveryFailure == null) {
                    "纯履约到货 / 存柜通知"
                } else {
                    "纯履约到货 / 存柜通知；配送进展落库失败：$deliveryFailure"
                },
            )
            return NotificationHandleResult(decision, outcome)
        }

        // 托管收起判定：仅在开启、未暂停、档位为自动收起、未合并、识别确定且确认绑定时执行；
        // 收起前再次按通知键 / 包名 / 实例 id 精确匹配，通知已替换或端口不可用则保留原通知。
        val collapse = evaluateCollapse(snapshot, accepted, outcome, notificationPolicy.hosting, prefs)
        var collapsed = false
        val collapseReason: String? = when (collapse) {
            is CollapsePlan.Collapse -> {
                val request = NotificationDismissRequest(
                    packageName = snapshot.packageName,
                    key = snapshot.key,
                    tag = snapshot.tag,
                    id = snapshot.id,
                )
                when (dismissPort.dismiss(request)) {
                    DismissOutcome.DISMISSED -> {
                        collapsed = true
                        "已收起同一条通知"
                    }
                    DismissOutcome.NOT_PRESENT -> "通知已替换或不存在，保留原通知"
                    DismissOutcome.UNAVAILABLE -> "收起端口不可用，保留原通知"
                }
            }
            is CollapsePlan.Skip -> null
        }

        if (outcome is GroupBuyCaptureOutcome.AutoPromoted && outcome.createdCount > 0) {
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
            bodyPreview = snapshot.text,
            outcome = outcome.auditOutcome,
            cleaned = collapsed,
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

    /** 收起计划：[CollapsePlan.Collapse] 满足全部安全条件；[CollapsePlan.Skip] 携带保留原因。 */
    private sealed interface CollapsePlan {
        data object Collapse : CollapsePlan
        data class Skip(val reason: String) : CollapsePlan
    }

    private suspend fun evaluateCollapse(
        snapshot: NotificationSnapshot,
        accepted: ChannelDecision.Accepted,
        outcome: GroupBuyCaptureOutcome,
        hosting: NotificationHostingPolicy,
        prefs: UserPreferences,
    ): CollapsePlan {
        if (!hosting.enabled) return CollapsePlan.Skip("托管未开启，保留原通知")
        if (hosting.paused) return CollapsePlan.Skip("处理已暂停，保留原通知")
        val mode = hosting.modeFor(accepted.sourceKey)
        if (mode != NotificationGroupMode.AUTO_COLLAPSE) {
            return CollapsePlan.Skip("档位 ${mode.name} 不收起，保留原通知")
        }
        if (policy.isFolded(snapshot)) return CollapsePlan.Skip("多条合并通知，保留原通知")
        if (outcome == GroupBuyCaptureOutcome.Ignored ||
            outcome == GroupBuyCaptureOutcome.FulfillmentIgnored
        ) {
            return CollapsePlan.Skip("识别不确定，保留原通知")
        }
        val bound = watchSources?.resolveBound(accepted.sourceKey)
        if (bound !is BoundSourceMatch.Bound || !bound.source.enabled) {
            return CollapsePlan.Skip("未确认绑定，保留原通知")
        }
        // 双层 AI 门禁：全局 AI 群消息开关关闭时任何 AI 来源都不外发 / 不托管；
        // 全局开启后仍按逐来源 parseMode 授权，AI 托管来源还需 AI 托管开关开启。本地规则来源不受此限制。
        val source = bound.source
        if (source.parseMode.usesAi) {
            if (!prefs.aiGroupMessageEnabled) {
                return CollapsePlan.Skip("AI 群消息识别开关未开启，保留原通知")
            }
            if (source.parseMode == ParseMode.AI_HOSTED && !prefs.aiHostingEnabled) {
                return CollapsePlan.Skip("AI 托管开关未开启，保留原通知")
            }
        }
        return CollapsePlan.Collapse
    }

    /** 来源级被过滤通知计数快照（只读）：键为来源 App 包名；诊断过滤效果用，不含标题 / 正文 / 会话名。 */
    fun filteredNoiseCounts(): Map<String, Int> = filteredNoiseByPackage.toMap()

    private fun recordFilteredNoise(packageName: String?) {
        val key = packageName?.trim().orEmpty().ifEmpty { UNKNOWN_NOISE_SOURCE }
        filteredNoiseByPackage[key] = (filteredNoiseByPackage[key] ?: 0) + 1
    }

    companion object {
        const val FAILED_OUTCOME = "Failed"
        const val UNKNOWN_OUTCOME = "Unknown"
        const val WAKE_LOCK_TIMEOUT_MILLIS = 10_000L
        private const val UNKNOWN_NOISE_SOURCE = "unknown"
    }
}
