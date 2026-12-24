package com.campuseats.notify

import com.campuseats.capture.SourceConfigCheckupEvaluator
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.WatchSource

/**
 * 全局连接 / 授权状态（spec 第 134 条）。后台保活受限作为独立提示项，不改变监听是否连接。
 */
enum class MessageConnectionState {
    /** 通知使用权已授予且监听服务已连接。 */
    CONNECTED,

    /** 通知使用权尚未授予，需要进入系统设置授权。 */
    PERMISSION_MISSING,

    /** 已授权但监听服务断连，提供修复 / 重连入口。 */
    LISTENER_DISCONNECTED,
}

/**
 * 单条发团来源的排查分类（spec 第 35、52、127 条）。
 *
 * 分类只陈述本机可确认的事实：未收到、没有可读正文、无法匹配本场互不混淆；
 * 没有样本时显示「等待首次消息」，不从消息缺失推断商家是否出发或用户是否关注。
 */
enum class SourceDiagnosis {
    /** 绑定不久、窗口内还没有任何样本：等待首次消息。 */
    WAITING_FIRST,

    /** 绑定已满一天，保留窗口内未收到该来源的任何通知。 */
    NOT_RECEIVED,

    /** 收到通知但正文不可读（空白 / 仅占位），无法交给规则识别。 */
    NO_READABLE_BODY,

    /** 有可读正文，但识别后未匹配本场（被规则过滤 / 未形成活动或线索）。 */
    CANNOT_MATCH_ACTIVITY,

    /** 已有可识别结论：生成活动、并入已有场次、形成线索或更新配送 / 截单。 */
    MATCHED,

    /** 来源已停用：仅展示现状，不参与排查建议。 */
    DISABLED,
}

/** 一条来源的健康排查行；不含标题、正文或群名等消息内容。 */
data class SourceHealthRow(
    val sourceId: String,
    val merchantId: String,
    val sourceName: String,
    val enabled: Boolean,
    val diagnosis: SourceDiagnosis,
    /** 窗口内到达条数（含会被过滤的消息，不含自己发出与已过期条目）。 */
    val arrivalCount: Int,
    /** 最近一次收到通知的时间（epoch 毫秒）；无样本为 null。 */
    val latestReceivedAt: Long?,
    /** 最近一次被识别 / 处理的时间（epoch 毫秒）；无处理记录为 null。 */
    val latestRecognizedAt: Long?,
    /** 最近一条审计结果的稳定标识；无可展示结果为 null。 */
    val latestOutcome: String?,
    /** 保留 / 忽略原因（脱敏审计摘要）；无原因为 null。 */
    val retainReason: String?,
)

/** 消息与提醒集中健康视图的只读聚合结果。 */
data class MessageHealthOverview(
    val connection: MessageConnectionState,
    /** 后台电池优化是否已豁免；false 仅作为后台限制提示。 */
    val batteryOptimizationIgnored: Boolean,
    /** 全局托管是否处于暂停状态。 */
    val hostingPaused: Boolean,
    val latestGlobalReceivedAt: Long?,
    val latestGlobalRecognizedAt: Long?,
    val failedCount: Int,
    val processingCount: Int,
    val sources: List<SourceHealthRow>,
) {
    /** 是否存在任何本机样本；无样本时界面展示「等待首次消息」。 */
    val hasAnySample: Boolean
        get() = latestGlobalReceivedAt != null

    /** 是否有来源需要微信侧送达指引（仅「未收到」触发；已有普通消息的来源不重复设置）。 */
    val needsFollowGuidance: Boolean
        get() = sources.any { it.diagnosis == SourceDiagnosis.NOT_RECEIVED }

    /** 是否已有可读正文的普通消息到达；为 true 时不再提示重复设置特别关注。 */
    val hasOrdinaryMessage: Boolean
        get() = sources.any { it.arrivalCount > 0 && it.diagnosis != SourceDiagnosis.NO_READABLE_BODY }
}

/**
 * B36 消息与提醒排查：纯本地、只读、零模型凭证。
 *
 * 输入现有偏好 / 来源 / 收件箱 / 审计日志 / 健康元数据，派生出集中健康视图所需的分类与时间；
 * 不修改任何配置，不读取微信关注名单，也不从消息缺失推断商家是否出发。
 */
object MessageHealthDiagnostics {

    /** 视为「已识别 / 已匹配本场」的审计结果标识。 */
    private val RECOGNIZED_OUTCOMES = setOf(
        "AutoPromoted",
        "ExistingActivity",
        "LeadCreated",
        "ClosedExisting",
        "CutoffUpdated",
        "DeliveryUpdated",
    )

    fun evaluate(
        permissionGranted: Boolean,
        listenerConnected: Boolean,
        batteryOptimizationIgnored: Boolean,
        hostingPaused: Boolean,
        sources: List<WatchSource>,
        inboxEntries: List<DurableInboxEntry>,
        auditLogs: List<CaptureAuditLog>,
        healthStatus: NotificationHealthStatus,
        nowMillis: Long,
    ): MessageHealthOverview {
        val connection = when {
            !permissionGranted -> MessageConnectionState.PERMISSION_MISSING
            !listenerConnected -> MessageConnectionState.LISTENER_DISCONNECTED
            else -> MessageConnectionState.CONNECTED
        }

        val rows = sources.map { source ->
            evaluateSource(source, inboxEntries, auditLogs, nowMillis)
        }

        val latestReceived = rows.mapNotNull { it.latestReceivedAt }.maxOrNull()
        val latestRecognized = rows.mapNotNull { it.latestRecognizedAt }.maxOrNull()

        return MessageHealthOverview(
            connection = connection,
            batteryOptimizationIgnored = batteryOptimizationIgnored,
            hostingPaused = hostingPaused,
            latestGlobalReceivedAt = latestReceived,
            latestGlobalRecognizedAt = latestRecognized,
            failedCount = inboxEntries.count { it.status == InboxStatus.FAILED },
            processingCount = inboxEntries.count {
                it.status == InboxStatus.PENDING || it.status == InboxStatus.PROCESSING
            },
            sources = rows,
        )
    }

    private fun evaluateSource(
        source: WatchSource,
        inboxEntries: List<DurableInboxEntry>,
        auditLogs: List<CaptureAuditLog>,
        nowMillis: Long,
    ): SourceHealthRow {
        val arrivals = SourceConfigCheckupEvaluator.arrivals(source, inboxEntries, nowMillis)
        val sourceAudits = auditLogs
            .filter { BoundSourceMatcher.normalizeName(it.sourceName ?: "") ==
                BoundSourceMatcher.normalizeName(source.sourceName) }
            .sortedByDescending { it.createdAtEpochMillis }
        val latestAudit = sourceAudits.firstOrNull()

        if (!source.enabled) {
            return SourceHealthRow(
                sourceId = source.id,
                merchantId = source.merchantId,
                sourceName = source.sourceName,
                enabled = false,
                diagnosis = SourceDiagnosis.DISABLED,
                arrivalCount = arrivals.size,
                latestReceivedAt = arrivals.maxByOrNull { it.receivedAt }?.receivedAt,
                latestRecognizedAt = latestAudit?.createdAtEpochMillis,
                latestOutcome = latestAudit?.outcome,
                retainReason = latestAudit?.rejectReason,
            )
        }

        val boundAge = nowMillis - source.createdAtEpochMillis
        val diagnosis = when {
            arrivals.isEmpty() -> {
                if (boundAge >= SourceConfigCheckupEvaluator.ZERO_ARRIVAL_MIN_AGE_MILLIS) {
                    SourceDiagnosis.NOT_RECEIVED
                } else {
                    SourceDiagnosis.WAITING_FIRST
                }
            }
            arrivals.all { it.rawBody.isBlank() } -> SourceDiagnosis.NO_READABLE_BODY
            latestAudit == null -> SourceDiagnosis.CANNOT_MATCH_ACTIVITY
            latestAudit.outcome in RECOGNIZED_OUTCOMES -> SourceDiagnosis.MATCHED
            else -> SourceDiagnosis.CANNOT_MATCH_ACTIVITY
        }

        return SourceHealthRow(
            sourceId = source.id,
            merchantId = source.merchantId,
            sourceName = source.sourceName,
            enabled = true,
            diagnosis = diagnosis,
            arrivalCount = arrivals.size,
            latestReceivedAt = arrivals.maxByOrNull { it.receivedAt }?.receivedAt,
            latestRecognizedAt = latestAudit?.createdAtEpochMillis,
            latestOutcome = latestAudit?.outcome,
            retainReason = latestAudit?.rejectReason,
        )
    }
}
