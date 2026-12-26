package com.campuseats.delivery

import com.campuseats.parser.ParseMode

/**
 * 配送 AI 辅助的授权判定输入（B31）。
 *
 * 把偏好、逐来源授权、模型配置与联网状态归一成一份纯判定输入，便于编排层与单测复用。
 */
data class DeliveryAiGateInput(
    /** 全局群消息识别 AI 开关（prefs.aiGroupMessageEnabled）。 */
    val groupMessageEnabled: Boolean,
    /** 全局 AI 托管开关（prefs.aiHostingEnabled）。 */
    val hostingEnabled: Boolean,
    /** 来源逐来源解析方式；纯本地识别不授予 AI 权限。 */
    val sourceMode: ParseMode,
    /** 是否已配置可用的 BYOK 模型端点 / 模型名。 */
    val modelConfigured: Boolean,
    /** 当前是否联网。 */
    val online: Boolean,
    val needsAiReview: Boolean = false,
)

/**
 * 授权判定结果：[allow] 为 true 时才可把配送正文交给模型辅助提取；[reason] 记录拒绝原因。
 */
data class DeliveryAiGateDecision(
    val allow: Boolean,
    val reason: String?,
)

/**
 * 配送链路 AI 门禁（纯 Kotlin，不碰库 / 不发网络）。
 *
 * 边界（spec 第 49、51、56 条）：
 * - 全局群消息 AI 开关关闭：任何来源都不外发；
 * - 来源为纯本地识别：未授予 AI 权限，不走模型；
 * - AI 托管来源还需 AI 托管开关开启；
 * - 未配置模型或离线：不调用模型；
 * - 群消息托管（通知收起 / 静默）只是本地处理档位，本身不授予 AI 权限。
 */
object DeliveryAiGate {

    fun evaluate(input: DeliveryAiGateInput): DeliveryAiGateDecision = when {
        input.needsAiReview ->
            DeliveryAiGateDecision(false, "请先复核此来源的 AI 授权")
        !input.groupMessageEnabled ->
            DeliveryAiGateDecision(false, "AI 群消息识别开关关闭，配送消息按本地规则处理")
        input.sourceMode == ParseMode.LOCAL_ONLY ->
            DeliveryAiGateDecision(false, "来源为纯本地识别，未授权 AI 辅助")
        input.sourceMode == ParseMode.AI_HOSTED && !input.hostingEnabled ->
            DeliveryAiGateDecision(false, "AI 托管开关关闭，配送消息按本地规则处理")
        !input.modelConfigured ->
            DeliveryAiGateDecision(false, "未配置可用模型，配送消息按本地规则处理")
        !input.online ->
            DeliveryAiGateDecision(false, "当前离线，配送消息按本地规则处理")
        else -> DeliveryAiGateDecision(true, null)
    }
}
