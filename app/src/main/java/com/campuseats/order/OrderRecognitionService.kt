package com.campuseats.order

import com.campuseats.core.Clock
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.core.VisionSupport
import com.campuseats.core.readVisionImage
import com.campuseats.core.visionErrorMessage
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.parser.Redactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 订单截图识别失败：保留原文件，不写库；UI 只提示识别失败，不回显 Key。 */
class OrderScreenshotParseFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 跟团订单截图识别：图片内容识别只由用户授权的视觉模型完成，失败如实反馈，
 * 不回退本地 OCR；脱敏文本的本地规则解析仍可离线使用。
 */
class OrderRecognitionService(
    private val l2Client: L2ParserClient,
    private val clock: Clock,
    private val resolveVision: suspend () -> VisionEnvironment,
    /** 把本地图片转成 data URL；Android 实现读私有文件并压缩。 */
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
    private val imageDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {

    /** 同一张截图的去重和识别共用图片调度器。 */
    internal suspend fun fingerprint(imagePath: String): String? =
        com.campuseats.capture.screenshotFingerprint(imagePath, imageDispatcher)

    suspend fun recognize(imagePath: String): Result<OrderRecognition> {
        val env = resolveVision()
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.EntryHidden ->
                Result.failure(VisionEntryDisabledException(com.campuseats.core.VisionEntryDisabledReason.NOT_ENABLED))

            VisionDecision.DirectUpload -> parseImage(imagePath)
        }
    }

    /** 手动对脱敏文本走 AI 辅助解析；受独立文字解析开关约束，不读取、不回显 API Key。 */
    suspend fun parseRedactedText(redactedText: String): Result<OrderPrefill> {
        val env = resolveVision()
        if (!env.textParseEnabled) {
            return Result.failure(IllegalStateException("AI 文字解析已关闭，可在 AI 设置中开启"))
        }
        if (!env.configured) return Result.failure(IllegalStateException("尚未配置 AI 解析，请先在 AI 设置中完成配置或继续手填"))
        return runCatching {
            val result = l2Client.parse(
                ParseInput(
                    systemPrompt = ORDER_SYSTEM_PROMPT,
                    text = redactedText,
                    module = AiModule.MANUAL_TEXT,
                ),
            )
            OrderAiResultParser.parse(result.getOrThrow(), clock.today())
                ?: throw IllegalStateException("AI 没有返回可识别的订单字段")
        }.recoverCatching { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            throw IllegalStateException(visionErrorMessage(error), error)
        }
    }

    /** 纯文本离线本地规则解析：不发起 OCR / AI，供智能捕获路由文本输入落到订单类型时复用。 */
    suspend fun parseOfflineText(text: String): Result<OrderRecognition> = withContext(Dispatchers.IO) {
        val prefill = OrderOfflineParser.parse(text, clock.today())
        Result.success(
            OrderRecognition(
                imagePath = "",
                rawText = text,
                redactedText = text,
                redactedFieldCount = 0,
                offline = prefill,
            ),
        )
    }

    private suspend fun parseImage(imagePath: String): Result<OrderRecognition> = withContext(imageDispatcher) {
        val dataUrl = readVisionImage(imagePath, imageDataUrlProvider)
            ?: return@withContext Result.failure(OrderScreenshotParseFailure("图片读取失败"))
        val aiResult = runCatching {
            val result = l2Client.parse(
                ParseInput(
                    systemPrompt = ORDER_SYSTEM_PROMPT,
                    imageUri = dataUrl,
                    text = VISION_PROMPT,
                    module = AiModule.VISION,
                ),
            )
            OrderAiResultParser.parse(result.getOrThrow(), clock.today())
        }
        aiResult.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        val prefill = aiResult.getOrElse {
            return@withContext Result.failure(OrderScreenshotParseFailure(visionErrorMessage(it), it))
        } ?: return@withContext Result.failure(OrderScreenshotParseFailure("AI 没有返回可识别的订单字段，请重试或继续手填"))
        Result.success(
            OrderRecognition(
                imagePath = imagePath,
                rawText = "",
                redactedText = "",
                redactedFieldCount = 0,
                offline = OrderPrefill(),
                aiPrefill = prefill,
            ),
        )
    }

    companion object {
        /** 订单识别专用系统提示：必须压过客户端的通用标签行提示，避免输出非 JSON。 */
        const val ORDER_SYSTEM_PROMPT =
            "你是团购订单截图解析器。只输出一个 JSON 对象，不要 Markdown、不要解释。" +
                "字段：items 数组（每项 name、quantity、unitPriceCents 整数分）、totalPaidCents（整数分）、" +
                "shipDate（yyyy-MM-dd）、courier（顺丰特快/冷链、中通、圆通、韵达、京东、普通快递之一）、origin、merchantName。" +
                "name 只保留简洁品名和原有重量或规格，去掉【】[]「」『』外括号、促销标签和末尾营销描述。" +
                "仅当同一商品的规格原文明确写出食物类型，可在该项附 specText（逐字摘录）、foodType 和明确的 flavor（口味）。" +
                "规格须为类型或口味紧接类型，不得根据店名、其他商品或配图推测，不确定就省略。" +
                "shipDate 只填发货/发出/寄出日期；截单、开团、取餐时间不要填进 shipDate。" +
                "文本或截图里出现快递公司名（中通、圆通、韵达、顺丰、京东等）时填 courier，只写公司名也要填。" +
                "merchantName 只填截图明确标出的商家/店铺名称，不能把商品名、平台名或收货人当商家；只使用截图明确出现的信息，看不清或没有的字段直接省略，严禁猜测或编造。"

        const val VISION_PROMPT =
            "请识别这张团购订单截图，只输出 JSON：{\"items\":[{\"name\":\"品名\",\"quantity\":1," +
                "\"unitPriceCents\":1800}],\"totalPaidCents\":3600,\"shipDate\":\"2025-10-10\"," +
                "\"courier\":\"顺丰特快/冷链\",\"origin\":\"杭州\",\"merchantName\":\"商家名称\"}。" +
                "merchantName 仅在截图明确出现商家或店铺名称时填写，不要用商品名或平台名代替。截图没写的字段请省略，绝不猜测或编造。"
    }
}
