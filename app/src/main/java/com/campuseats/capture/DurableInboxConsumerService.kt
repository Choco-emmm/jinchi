package com.campuseats.capture

import com.campuseats.core.Clock
import com.campuseats.core.VisionEnvironment
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.parser.ParseMode
import com.campuseats.notify.DismissAttempt
import com.campuseats.notify.DismissStatus
import com.campuseats.notify.NotificationCollapseCoordinator
import com.campuseats.notify.HostedBatchMessage
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.notify.NotificationChannelPolicy
import com.campuseats.notify.NotificationCaptureSink
import com.campuseats.notify.PersonalMentionNotifier
import com.campuseats.notify.NotificationDismissPort
import com.campuseats.notify.NotificationDismissRequest
import com.campuseats.notify.NotificationInboxEnqueuer
import com.campuseats.notify.NoOpNotificationDismissPort
import com.campuseats.reminder.GroupBuyReminderGate
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.reminder.NoOpGroupBuyReminderPort
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSource
import com.campuseats.storage.WatchSourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 持久化收件箱消费段编排：拉取到点条目 → 回喂既有捕获链路 → 成功落库 / 退避重试 / 超限降级本地兜底。
 *
 * 恢复语义：进程重启后 [recover] 把悬挂 `PROCESSING` 重置回 `PENDING` 并清理过期原文，
 * 未完成条目随首轮扫描自动续跑；断网 / 超时 / 429 按指数退避重试，超过上限标记 `FAILED`
 * 并无感降级本地规则识别兜底，不丢消息、不崩。
 */
class DurableInboxConsumerService(
    private val inbox: DurableInboxRepository,
    private val sink: NotificationCaptureSink,
    private val scheduler: DurableInboxScheduler,
    private val clock: Clock,
    private val auditRepository: CaptureAuditLogRepository,
    /** 发团来源绑定判定接缝：识别已绑定且开启 AI 托管的来源，走批次托管链路。 */
    private val watchSources: WatchSourceRepository? = null,
    /** 独立 AI 能力开关：群消息识别 / 托管全局关时回退本地规则，并继续按逐来源授权叠加。 */
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val backoffBaseMillis: Long = DEFAULT_BACKOFF_BASE_MILLIS,
    private val backoffMaxMillis: Long = DEFAULT_BACKOFF_MAX_MILLIS,
    /** 配送通知跟踪编排（B30）：纯履约到货 / 存柜通知归类到本场已跟团活动并落进展记录。 */
    private val deliveryTrackingService: DeliveryTrackingService? = null,
    /** 到餐提醒接缝；命中本人点位将到 / 已到证据时即时通知本人。 */
    private val groupBuyReminderPort: GroupBuyReminderPort = NoOpGroupBuyReminderPort,
    /** 群消息托管偏好读取接缝：供持久化收件箱消费成功后按逐群档位执行精确自动收起。 */
    private val preferences: UserPreferencesRepository? = null,
    /** 系统通知精确收起端口；默认空实现，原通知保留。 */
    dismissPort: NotificationDismissPort = NoOpNotificationDismissPort,
) : NotificationInboxEnqueuer {
    private val processing = Mutex()

    private val mentions = PersonalMentionNotifier(preferences, watchSources, groupBuyReminderPort)
    private val collapseCoordinator = NotificationCollapseCoordinator(preferences, watchSources, dismissPort)

    private data class PendingDismissTarget(
        val request: NotificationDismissRequest,
        val isFolded: Boolean,
        val isGroupSummary: Boolean,
        val entryResult: NotificationCollapseCoordinator.EntryResult?,
    )

    private val pendingDismissTargets = ConcurrentHashMap<String, PendingDismissTarget>()

    /** 采集段入队：写持久化队列并暂存当次会话精确收起元数据，触发防抖扫描；不等网络 / 模型响应。 */
    override suspend fun enqueue(request: InboxEnqueueRequest) {
        val entry = inbox.enqueue(request)
        if (entry.status != InboxStatus.PENDING) return
        val pkg = request.notificationPackage
        val key = request.notificationKey
        val nid = request.notificationId
        if (pkg != null && key != null && nid != null) {
            if (pendingDismissTargets.size >= MAX_PENDING_DISMISS) {
                pendingDismissTargets.clear()
            }
            val target = NotificationDismissRequest(
                pkg, key, request.notificationTag, nid, request.postTimeMillis, request.listenerSession,
                conversationEvidence = request.conversationEvidence,
            )
            val result = collapseCoordinator.maybeCollapseMutedEntry(
                request.sourceKey, target, request.isFolded, request.isGroupSummary,
            )
            // 收起确认可能早于消费，先落脱敏记录，再按收件箱 id 补解析结果。
            val attempt = result?.collapse?.first
            if (result != null && !result.repeated &&
                (attempt?.status == DismissStatus.CONFIRMED || attempt?.status == DismissStatus.REQUESTED)
            ) {
                auditRepository.record(
                    sourceName = null,
                    channelId = null,
                    title = request.sourceKey,
                    bodyPreview = request.text,
                    outcome = "Notification",
                    cleaned = false,
                    dismissAttempt = attempt,
                    inboxEntryId = entry.id,
                )
            }
            pendingDismissTargets.putIfAbsent(entry.id, PendingDismissTarget(
                request = target,
                entryResult = result,
                isGroupSummary = request.isGroupSummary,
                isFolded = request.isFolded,
            ))
        }
        scheduler.scheduleScan(ENQUEUE_DEBOUNCE_MILLIS)
        // 折叠与摘要标志仅在入队时可用，重试解析时不再推断。
        if (!request.isOwnMessage && !request.isGroupSummary && entry.merchantId != null &&
            (pkg == null || (key != null && pkg == NotificationChannelPolicy.WECHAT_PACKAGE))
        ) {
            mentions.onMessage(
                request.sourceKey, request.text, request.isFolded, key ?: request.messageId,
                request.postTimeMillis ?: entry.receivedAt,
            )
        }
    }

    /** 进程启动恢复：悬挂条目回 `PENDING`、清理过期原文，触发首轮扫描。 */
    suspend fun recover() = processing.withLock {
        inbox.recover()
        scheduler.recoverAndSchedule()
    }

    /** 暴露给日志页的收件箱观察流（待处理 / 重试 / 失败条目）。 */
    fun observeInbox(): Flow<List<DurableInboxEntry>> = inbox.observeAll()

    /** 单条重新解析：重置回 `PENDING` 并立即触发消费扫描。 */
    suspend fun resubmit(id: String) = processing.withLock {
        preferences?.markReminderResubmission(id, inbox.observeAll().first().mapTo(mutableSetOf()) { it.id })
        inbox.resetPending(id)
        scheduler.scheduleScan(IMMEDIATE_SCAN_MILLIS)
    }

    /** 拉取到点批次：已绑定 AI 托管来源按来源聚合走批次托管链路，其余逐条回喂既有捕获链路；单条失败被隔离，不影响其余条目。 */
    suspend fun processDue() = processing.withLock {
        val now = clock.nowEpochMillis()
        inbox.purgeExpired(now)
        val due = inbox.nextDue(now)
        val bySource = due.groupBy { it.sourceKey }
        bySource.values.forEach { entries ->
            val watch = currentSource(entries.first().sourceKey)
            val env = resolveVision?.invoke()
            val aiAllowedBySettings = env?.let { environment ->
                environment.groupMessageEnabled &&
                    (watch?.parseMode != ParseMode.AI_HOSTED || environment.hostingEnabled)
            } ?: true
            if (watch?.parseMode?.usesAi == true && aiAllowedBySettings && !watch.needsAiReview) {
                runHostedBatch(entries, now, watch)
            } else {
                entries.forEach { processOne(it) }
            }
        }
        val finishedAt = clock.nowEpochMillis()
        inbox.nextScanAt(finishedAt)?.let {
            scheduler.scheduleScan((it - finishedAt).coerceAtLeast(IMMEDIATE_SCAN_MILLIS))
        }
    }

    private suspend fun currentSource(sourceKey: String): WatchSource? =
        (watchSources?.resolveBound(sourceKey) as? BoundSourceMatch.Bound)?.source

    private fun DurableInboxEntry.belongsTo(watch: WatchSource?): Boolean =
        expiresAt > clock.nowEpochMillis() && merchantId == watch?.merchantId &&
            (watch == null || receivedAt >= watch.createdAtEpochMillis)

    private suspend fun ingestLocal(entry: DurableInboxEntry): GroupBuyCaptureOutcome {
        val watch = currentSource(entry.sourceKey)
        if (watchSources != null && !entry.belongsTo(watch)) return GroupBuyCaptureOutcome.Ignored
        return withManagedOpenReminder { sink.ingestQueuedNotification(entry, watch?.id) }
    }

    /**
     * 配送进展归并（B30）：纯履约通知交给配送跟踪服务归类落库。队列条目不单独携带发送人昵称，
     * 从正文开头「昵称：」前缀解析可读发送人（解析不到则为 null，按不限制发送人处理）；
     * 失败原因写入审计，不影响退避重试与既有捕获链路。
     */
    private suspend fun recordDeliveryProgress(entry: DurableInboxEntry): String? {
        return deliveryTrackingService?.recordMessage(entry.sourceKey, entry.rawBody, entry.receivedAt, groupBuyReminderPort)
    }

    /**
     * 托管批次落地：拼接来源近 30 分钟内最多 8 条未过期历史消息作为上下文，连同本次新消息
     * 一次性交给托管执行链路按顺序执行 `actions[]`。批次成功后整批标记完成；失败按既有
     * 退避 / 超限降级策略逐条隔离处理，不丢消息。
     */
    private suspend fun runHostedBatch(entries: List<DurableInboxEntry>, now: Long, watch: WatchSource) {
        val sourceKey = entries.first().sourceKey
        // 无绑定、改绑或重新绑定前收到的正文不能借用新来源的授权。
        val (current, stale) = entries.partition { it.belongsTo(watch) }
        stale.forEach { inbox.markDone(it.id) }
        if (current.isEmpty()) return
        val history = inbox.listRecentBySource(sourceKey, now)
            .filter { it.belongsTo(watch) }
            .map { it.toMessage() }
        val request = HostedBatchRequest(
            sourceKey = sourceKey,
            expectedSourceId = watch.id,
            current = current.map { it.toMessage() },
            history = history,
        )
        current.forEach { inbox.markProcessing(it.id) }
        val result = try {
            withManagedOpenReminder { sink.ingestHostedBatchWithResults(request) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            current.forEach { handleFailure(it, t) }
            return
        }
        val created = (result.outcome as? GroupBuyCaptureOutcome.AutoPromoted)?.createdCount ?: 0
        for (entry in current) {
            if (entry.id in result.failedMessageIds) {
                // 已精确定位写入失败，保留这一条供手动重试，不立即重放整个批次。
                pendingDismissTargets.remove(entry.id)
                inbox.markFailed(entry.id)
                writeAudit(entry, null, "本批新增 $created 场，本条保存失败。请在待处理队列点重新解析。")
            } else {
                inbox.markDone(entry.id)
                val outcome = result.byMessage[entry.id] ?: result.outcome
                if (outcome == GroupBuyCaptureOutcome.FulfillmentIgnored) {
                    pendingDismissTargets.remove(entry.id)
                    val failure = recordDeliveryProgress(entry)
                    writeAudit(entry, outcome, rejectReason = failure?.let { "配送处理失败：$it" })
                } else {
                    if (outcome is GroupBuyCaptureOutcome.AutoPromoted && outcome.createdCount > 0) {
                        if (entry.retryCount == 0 && preferences != null) {
                            GroupBuyReminderGate.notifyCreated(
                                outcome, preferences, groupBuyReminderPort, entry.id, clock.nowEpochMillis(),
                            )
                        }
                        outcome.activities.firstOrNull()?.id?.let { firstId ->
                            runCatching { preferences?.recordFirstCapturedGroupBuyActivity(firstId) }
                        }
                    }
                    val (attempt, collapseReason) = maybeCollapse(entry, outcome)
                    writeAudit(entry, outcome, rejectReason = collapseReason, attempt = attempt)
                }
            }
        }
    }

    private suspend fun processOne(entry: DurableInboxEntry) {
        inbox.markProcessing(entry.id)
        try {
            val outcome = ingestLocal(entry)
            when (outcome) {
                GroupBuyCaptureOutcome.Ignored -> {
                    pendingDismissTargets.remove(entry.id)
                    auditRepository.completeInboxAudit(entry.id, "Ignored", null, null, null, null, null)
                    inbox.markDone(entry.id)
                    return
                }
                GroupBuyCaptureOutcome.FulfillmentIgnored -> {
                    pendingDismissTargets.remove(entry.id)
                    val failure = recordDeliveryProgress(entry)
                    writeAudit(entry, outcome, rejectReason = failure?.let { "配送处理失败：$it" } ?: "纯履约到货 / 存柜通知")
                }
                else -> {
                    if (outcome is GroupBuyCaptureOutcome.AutoPromoted && outcome.createdCount > 0) {
                        if (entry.retryCount == 0 && preferences != null) {
                            GroupBuyReminderGate.notifyCreated(
                                outcome, preferences, groupBuyReminderPort, entry.id, clock.nowEpochMillis(),
                            )
                        }
                        outcome.activities.firstOrNull()?.id?.let { firstId ->
                            runCatching { preferences?.recordFirstCapturedGroupBuyActivity(firstId) }
                        }
                    }
                    val (attempt, collapseReason) = maybeCollapse(entry, outcome)
                    writeAudit(entry, outcome, rejectReason = collapseReason, attempt = attempt)
                }
            }
            inbox.markDone(entry.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            handleFailure(entry, t)
        }
    }

    private suspend fun maybeCollapse(
        entry: DurableInboxEntry,
        outcome: GroupBuyCaptureOutcome?,
    ): Pair<DismissAttempt?, String?> {
        val target = pendingDismissTargets.remove(entry.id) ?: return null to null
        target.entryResult?.let { return it.collapse }
        return collapseCoordinator.maybeCollapse(
            entry.sourceKey, outcome, target.request, target.isFolded, target.isGroupSummary,
        )
    }

    private suspend fun handleFailure(entry: DurableInboxEntry, t: Throwable) {
        if (RetryPolicy.isRetryable(t) && entry.retryCount < maxRetries) {
            val retryCount = entry.retryCount + 1
            val nextAt = clock.nowEpochMillis() + backoffMillis(retryCount)
            inbox.markRetry(entry.id, retryCount, nextAt)
            return
        }
        // 超限或不可重试：标记 FAILED，降级本地规则兜底再跑一次，不丢消息。
        pendingDismissTargets.remove(entry.id)
        inbox.markFailed(entry.id)
        val fallbackOutcome = try {
            ingestLocal(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        writeAudit(entry, fallbackOutcome, rejectReason = t.message)
    }

    private suspend fun writeAudit(
        entry: DurableInboxEntry,
        outcome: GroupBuyCaptureOutcome?,
        rejectReason: String?,
        attempt: DismissAttempt? = null,
    ) {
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
        val outcomeLabel = outcome?.auditOutcome ?: FAILED_OUTCOME
        if (auditRepository.completeInboxAudit(
                entry.id, outcomeLabel, leadId, activityId, rejectReason, hit?.keyword, hit?.origin?.name,
            )
        ) return
        if (outcome == GroupBuyCaptureOutcome.Ignored &&
            attempt?.status != DismissStatus.REQUESTED && attempt?.status != DismissStatus.CONFIRMED
        ) return
        auditRepository.record(
            sourceName = null,
            channelId = null,
            title = entry.sourceKey,
            bodyPreview = entry.rawBody.takeUnless { outcome == GroupBuyCaptureOutcome.Ignored },
            outcome = outcomeLabel,
            cleaned = false,
            dismissAttempt = attempt,
            leadId = leadId,
            activityId = activityId,
            rejectReason = rejectReason,
            hitKeyword = hit?.keyword,
            hitOrigin = hit?.origin?.name,
        )
    }

    /** 指数退避：base · 2^(retryCount-1)，封顶 [backoffMaxMillis]。 */
    private fun backoffMillis(retryCount: Int): Long {
        val shift = (retryCount - 1).coerceIn(0, 10)
        return (backoffBaseMillis * (1L shl shift)).coerceAtMost(backoffMaxMillis)
    }

    private fun DurableInboxEntry.toMessage(): HostedBatchMessage = HostedBatchMessage(
        id = id,
        text = rawBody,
        epochMillis = receivedAt,
        channelTarget = channelTarget,
        isOwnMessage = isOwnMessage,
        expiresAt = expiresAt,
    )

    companion object {
        const val DEFAULT_MAX_RETRIES = 3
        const val DEFAULT_BACKOFF_BASE_MILLIS = 5_000L
        const val DEFAULT_BACKOFF_MAX_MILLIS = 5 * 60_000L
        const val ENQUEUE_DEBOUNCE_MILLIS = 1_000L
        const val IMMEDIATE_SCAN_MILLIS = 0L
        const val FAILED_OUTCOME = "Failed"
        const val UNKNOWN_OUTCOME = "Unknown"
        private const val MAX_PENDING_DISMISS = 256
    }
}
