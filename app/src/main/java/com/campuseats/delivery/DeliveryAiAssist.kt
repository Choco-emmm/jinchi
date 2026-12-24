package com.campuseats.delivery

import com.campuseats.storage.WatchSource

/**
 * 一次配送 AI 辅助所处的本场上下文（B31）。
 *
 * 只携带本地已有的活动 / 来源 / 候选点信息，不携带订单、固定间隔或他处送达结果。
 */
data class DeliveryAssistContext(
    val activityId: String,
    val sourceKey: String?,
    val merchantId: String,
    val joined: Boolean,
    val candidatePointIds: List<String>,
)

/**
 * AI 辅助的提取结果：仅把口语 / 多条上下文归一为规范正文供本地规则二次分类。
 *
 * AI 不直接给出到餐提醒或点位判定；所有到餐 / 点位结论仍由本地证据规则复核。
 */
data class DeliveryAssistResult(
    val normalizedText: String,
)

/**
 * 配送链路 AI 辅助接缝（ADR-0002 外发边界）。
 *
 * 实现方只在 [DeliveryAiGate] 放行时被调用；关闭、失败、撤权或切换模型都不改变已落库事件。
 */
interface DeliveryAiAssistPort {
    /**
     * 辅助提取配送正文；返回归一化后的文本。
     * 无法提取或模型失败时返回 null，编排层沿用本地规则结果。
     */
    suspend fun assist(notice: DeliveryNotice, context: DeliveryAssistContext): DeliveryAssistResult?
}

/** 不做任何模型调用的空实现；默认装配，保证纯本地链路零外发。 */
object NoOpDeliveryAiAssistPort : DeliveryAiAssistPort {
    override suspend fun assist(notice: DeliveryNotice, context: DeliveryAssistContext): DeliveryAssistResult? = null
}

/**
 * 配送 AI 权限解析接缝：把偏好、逐来源授权、模型配置与联网状态解析为 [DeliveryAiGateDecision]。
 *
 * 编排层只依赖本接口；单测用 Fake 直接返回放行 / 拒绝结果。
 */
interface DeliveryAiPermissionResolver {
    suspend fun evaluate(source: WatchSource): DeliveryAiGateDecision
}
