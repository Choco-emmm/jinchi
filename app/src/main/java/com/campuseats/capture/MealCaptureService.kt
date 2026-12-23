package com.campuseats.capture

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
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.ChannelEntryDraft
import kotlinx.coroutines.flow.first

/**
 * 一张订单卡片 + 是否命中已有商家。
 */
data class MealCaptureCandidate(
    val order: ParsedBillOrder,
    val matchedMerchant: MerchantProfile?,
)

data class MealCaptureResult(
    val rawText: String,
    val candidates: List<MealCaptureCandidate>,
    val warnings: List<String>,
    /** 保留字段兼容旧调用；本地 OCR 已移除，不再产生回退提示。 */
    val fallbackHint: String? = null,
    val fromAi: Boolean = false,
) {
    val selectable: List<MealCaptureCandidate> get() = candidates.filter { it.order.selectable }
    val needsSelection: Boolean get() = selectable.size > 1
    val needsMerchantBinding: Boolean get() = selectable.isNotEmpty() && selectable.all { it.matchedMerchant == null }
}

/**
 * 截屏识别 → 账单解析 → 商家匹配的业务编排。图片内容识别只由用户授权的视觉模型完成，
 * 失败如实反馈，不回退本地 OCR；粘贴文本的本地规则解析保持离线可用。
 */
class MealCaptureService(
    private val merchants: MerchantRepository,
    private val clock: Clock,
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val l2Client: L2ParserClient? = null,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
) {
    suspend fun analyze(imageUri: String): Result<MealCaptureResult> {
        val env = resolveVision?.invoke()
            ?: VisionEnvironment(visionEnabled = false, configured = false, support = VisionSupport.UNKNOWN, isOnline = false)
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.EntryHidden -> Result.failure(VisionEntryDisabledException(com.campuseats.core.VisionEntryDisabledReason.NOT_ENABLED))

            VisionDecision.DirectUpload -> parseImage(imageUri).withFriendlyError()
        }
    }

    /**
     * 文本粘贴记一餐：复用同一套账单规则与商家匹配，不发起 OCR / AI 请求。
     * 供智能捕获路由在文本输入落到「用餐记录」类型时调用。
     */
    suspend fun analyzeText(rawText: String): Result<MealCaptureResult> {
        if (rawText.isBlank()) {
            return Result.failure(IllegalArgumentException("没有可解析的账单文本"))
        }
        val parsed = BillParser.parse(rawText)
        val all = merchants.observeMerchants().first()
        val candidates = parsed.orders.map { order ->
            MealCaptureCandidate(order = order, matchedMerchant = matchMerchant(order.merchantName, all))
        }
        return Result.success(
            MealCaptureResult(rawText = rawText, candidates = candidates, warnings = parsed.warnings),
        )
    }

    private suspend fun parseImage(imageUri: String): Result<MealCaptureResult> {
        val client = l2Client ?: return Result.failure(IllegalStateException("AI 客户端未装配"))
        val dataUrl = readVisionImage(imageUri, imageDataUrlProvider)
            ?: return Result.failure(IllegalStateException("图片读取失败"))
        val parsed = runCatching {
            val result = client.parse(
                ParseInput(
                    systemPrompt = MEAL_SYSTEM_PROMPT,
                    imageUri = dataUrl,
                    text = "",
                    module = AiModule.VISION,
                ),
            )
            BillParser.parse(result.getOrThrow())
        }.getOrElse { return Result.failure(it) }
        val all = merchants.observeMerchants().first()
        val candidates = parsed.orders.map { order ->
            MealCaptureCandidate(order = order, matchedMerchant = matchMerchant(order.merchantName, all))
        }
        return Result.success(
            MealCaptureResult(fromAi = true, rawText = "", candidates = candidates, warnings = parsed.warnings),
        )
    }

    private fun Result<MealCaptureResult>.withFriendlyError(): Result<MealCaptureResult> {
        if (isSuccess) return this
        val error = exceptionOrNull() ?: return this
        if (error is kotlinx.coroutines.CancellationException) throw error
        if (error is VisionEntryDisabledException || error.message == "图片读取失败" || error.message == "AI 客户端未装配") {
            return this
        }
        return Result.failure(IllegalStateException(visionErrorMessage(error), error))
    }

    suspend fun rememberAlias(merchantId: String, alias: String) {
        val cleaned = alias.trim()
        if (cleaned.isEmpty()) return
        val existing = merchants.observeMerchant(merchantId).first() ?: return
        if (existing.merchant.aliases.any { normalize(it) == normalize(cleaned) }) return
        if (normalize(existing.merchant.name) == normalize(cleaned)) return
        merchants.updateMerchant(
            MerchantDraft(
                id = existing.merchant.id,
                name = existing.merchant.name,
                aliases = existing.merchant.aliases + cleaned,
                supplyMode = existing.merchant.supplyMode,
                stance = existing.merchant.stance,
                noteUrl = existing.merchant.noteUrl,
                groupIds = existing.groups.map { it.id }.toSet(),
                channels = existing.channels.map { entry ->
                    ChannelEntryDraft(
                        id = entry.id,
                        platform = entry.platform,
                        label = entry.label,
                        rawTarget = entry.rawTarget,
                        isPreferred = entry.isPreferred,
                    )
                },
            )
        )
    }

    fun toDraft(
        order: ParsedBillOrder,
        merchantId: String,
        sourcePhotoUri: String? = null,
    ): MealRecordDraft = MealRecordDraft(
        merchantId = merchantId,
        itemNames = order.itemNames,
        paidPriceCents = order.paidPriceCents,
        couponNote = order.couponNote,
        eatenAtEpochMillis = clock.nowEpochMillis(),
        sourcePhotoUri = sourcePhotoUri?.takeIf { it.isNotBlank() },
    )

    fun matchMerchant(name: String, all: List<MerchantProfile>): MerchantProfile? {
        if (name.isBlank()) return null
        val target = normalize(name)
        val targetBase = baseName(name)
        return all.firstOrNull { profile ->
            normalize(profile.merchant.name) == target ||
                baseName(profile.merchant.name) == targetBase ||
                profile.merchant.aliases.any { alias -> normalize(alias) == target || baseName(alias) == targetBase }
        }
    }

    companion object {
        private const val MEAL_SYSTEM_PROMPT =
            "从外卖小票 / 账单 / 团购详情截图中提取商家、实付价、优惠、品名与数量。" +
                "严格按标签逐行输出，不要解释、不要用 Markdown：\n" +
                "商家：店铺名（看不清就不写这一行）\n" +
                "实付：仅数字，如 3.9（图中价格 / 到手价 / 合计都可以；没有价格就不写这一行）\n" +
                "品名：品名1、品名2（不含数量与规格）\n" +
                "数量：如 1 件（可选）\n" +
                "不要编造价格、数量或商家名。"

        /** 归一化店名：清洗重复分店后缀、统一全角括号、去掉空白与常见分隔符、小写。 */
        fun normalize(raw: String): String = BillParser.cleanMerchantName(raw)
            .replace('（', '(')
            .replace('）', ')')
            .lowercase()
            .filterNot { it.isWhitespace() || it == '·' || it == '-' || it == '_' || it == '|' }

        /** 去掉括号分店后缀后的主体名，用于「商家X」与「商家X(分店A)」互相命中。 */
        fun baseName(raw: String): String = normalize(BillParser.cleanMerchantName(raw).substringBefore('('))
    }
}