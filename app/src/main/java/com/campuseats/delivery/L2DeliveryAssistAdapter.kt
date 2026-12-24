package com.campuseats.delivery

import com.campuseats.parser.AiModule
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput

/**
 * 配送 AI 辅助的 L2 适配（B31）：把口语 / 多条上下文交给模型，取回归一化后的规范文本，
 * 再由本地规则二次分类。模型不直接给出到餐提醒或点位结论。
 *
 * 调用前必须已经过 [DeliveryAiGate] 放行；任何失败 / 空结果都返回 null，编排层沿用本地结果。
 */
class L2DeliveryAssistAdapter(
    private val l2: L2ParserClient,
) : DeliveryAiAssistPort {

    override suspend fun assist(
        notice: DeliveryNotice,
        context: DeliveryAssistContext,
    ): DeliveryAssistResult? {
        val content = l2.parse(
            ParseInput(
                text = notice.body,
                module = AiModule.DELIVERY,
                sourceLabel = context.sourceKey,
                systemPrompt = ASSIST_SYSTEM_PROMPT,
            ),
        ).getOrNull() ?: return null
        val normalized = content.trim()
        if (normalized.isBlank()) return null
        return DeliveryAssistResult(normalizedText = normalized)
    }

    private companion object {
        /** 只做信息提取：把口语化 / 多条配送消息整理为一句规范描述，不补充订单、地点或到餐结论。 */
        const val ASSIST_SYSTEM_PROMPT =
            "你是校园团餐配送消息的本地辅助解析器。只把收到的口语化、分多条发送的配送消息整理为一句规范描述，" +
                "保留原文出现的取餐点名称与配送阶段词；不要补充订单、固定间隔、实时定位或精确倒计时，" +
                "不要推断本人是否已到餐。无法判断时返回空。"
    }
}
