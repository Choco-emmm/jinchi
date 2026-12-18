package com.campuseats.notify

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.storage.DurableInboxEntry

/** 托管批次内的单条消息快照：消费段从持久化收件箱取出后原样回喂托管执行链路。 */
data class HostedBatchMessage(
    val id: String,
    val text: String,
    val epochMillis: Long,
    val channelTarget: String?,
    val isOwnMessage: Boolean,
    val expiresAt: Long = Long.MAX_VALUE,
)

/** 一次托管批次：本次待处理新消息 + 窗口内历史上下文（ADR-0017 来源级滑动窗口）。 */
data class HostedBatchRequest(
    val sourceKey: String,
    val current: List<HostedBatchMessage>,
    val history: List<HostedBatchMessage>,
    /** 队列读取后若同名群已被重新绑定，丢弃旧请求。 */
    val expectedSourceId: String? = null,
)

/** 批次主要结果供主动重跑使用，队列按消息单独记录外发判断和本地配送更新。 */
data class HostedBatchResult(
    val outcome: GroupBuyCaptureOutcome,
    val byMessage: Map<String, GroupBuyCaptureOutcome> = emptyMap(),
    /** 已按原文定位的落库失败，不让成功的同批消息跟着重跑。 */
    val failedMessageIds: Set<String> = emptySet(),
)

/**
 * 通知入库管线接缝：监听编排层只依赖本接口，便于在测试中替换为抛异常的 Fake，
 * 验证「写库失败时绝不清通知」红线。生产实现为 [com.campuseats.capture.GroupBuyCaptureService]。
 */
interface NotificationCaptureSink {
    suspend fun ingestNotification(
        groupKey: String,
        messageId: String,
        text: String,
        epochMillis: Long,
        channelTarget: String? = null,
        /** 消息由用户自己发出；监听链路回传前默认 false。 */
        isOwnMessage: Boolean = false,
    ): GroupBuyCaptureOutcome

    /** 消费队列时，同名来源若在读取后换绑，不能继续使用之前选出的正文。 */
    suspend fun ingestQueuedNotification(entry: DurableInboxEntry, expectedWatchSourceId: String?): GroupBuyCaptureOutcome =
        ingestNotification(entry.sourceKey, entry.id, entry.rawBody, entry.receivedAt, entry.channelTarget, entry.isOwnMessage)

    /**
     * 托管批次落地：按来源聚合本次新消息与滑动上下文，单次执行 `actions[]` 多动作。
     * 默认忽略；生产实现组装画像、进行中活动摘要并顺序落地动作。
     */
    suspend fun ingestHostedBatch(request: HostedBatchRequest): GroupBuyCaptureOutcome =
        GroupBuyCaptureOutcome.Ignored

    suspend fun ingestHostedBatchWithResults(request: HostedBatchRequest): HostedBatchResult =
        HostedBatchResult(ingestHostedBatch(request))
}
