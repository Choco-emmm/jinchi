package com.campuseats.capture

import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionMode
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.core.VisionSupport
import com.campuseats.core.readVisionImage
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput

/** 菜单截图识别结果：AI 输出「菜名 ¥价格」行；本地仅回退 OCR 文本，交给用户手动整理。 */
data class MenuRecognition(
    val text: String,
    val fromAi: Boolean,
    val notice: String? = null,
)

/**
 * 商家轻量「本期菜单」截图识别：AI 档从菜单图提取菜名与价格；离线 / 失败回退只做 OCR 文本兜底。
 * 只复用既有识图三档决策与 OCR / L2 接缝，不做本地菜名价格规则解析。
 */
class MenuRecognitionService(
    private val ocrEngine: OcrEngine,
    private val l2Client: L2ParserClient? = null,
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
) {
    suspend fun recognize(imageUri: String): Result<MenuRecognition> {
        val env = resolveVision?.invoke()
            ?: VisionEnvironment(VisionMode.OFFLINE_ONLY, configured = false, VisionSupport.UNKNOWN, isOnline = false)
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.OfflineOcr -> localFallback(
                imageUri = imageUri,
                notice = "已使用本地文字识别，可手动整理菜名和价格",
            )

            is VisionDecision.DirectUpload -> recognizeWithAi(imageUri, fallback = decision.fallbackToOffline)
        }
    }

    private suspend fun recognizeWithAi(imageUri: String, fallback: Boolean): Result<MenuRecognition> {
        val client = l2Client
        if (client == null) {
            return if (fallback) {
                localFallback(imageUri, "AI 客户端未装配，已回退本地文字识别，可手动整理")
            } else {
                Result.failure(IllegalStateException("AI 客户端未装配"))
            }
        }
        val dataUrl = readVisionImage(imageUri, imageDataUrlProvider)
            ?: return Result.failure(IllegalStateException("图片读取失败"))
        val aiResult = runCatching {
            client.parse(
                ParseInput(
                    systemPrompt = MENU_SYSTEM_PROMPT,
                    imageUri = dataUrl,
                    text = "",
                    module = AiModule.VISION,
                ),
            ).getOrThrow()
        }
        aiResult.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        val lines = aiResult.getOrNull()?.let(MenuTextParser::parseAiLines).orEmpty()
        if (lines.isNotEmpty()) {
            return Result.success(
                MenuRecognition(
                    text = lines.joinToString("\n"),
                    fromAi = true,
                    notice = "AI 已整理成菜名与参考价，可按需增删修改",
                ),
            )
        }
        if (!fallback) {
            return Result.failure(aiResult.exceptionOrNull() ?: IllegalStateException("AI 未识别到菜单内容"))
        }
        val reason = aiResult.exceptionOrNull()?.localFallbackReason() ?: "AI 不可用，已回退本地文字识别"
        return localFallback(imageUri, "$reason，可手动整理菜名和价格")
    }

    private suspend fun localFallback(imageUri: String, notice: String): Result<MenuRecognition> {
        val recognized = runCatching { ocrEngine.recognizeText(imageUri) }
            .getOrElse { return Result.failure(it) }
        val text = recognized.getOrElse { return Result.failure(it) }
        val lines = MenuTextParser.localLines(text)
        if (lines.isEmpty()) return Result.failure(IllegalStateException("未识别到菜单文字"))
        return Result.success(
            MenuRecognition(
                text = lines.joinToString("\n"),
                fromAi = false,
                notice = notice,
            ),
        )
    }

    companion object {
        private const val MAX_MENU_LINES = 40

        private const val MENU_SYSTEM_PROMPT =
            "你是菜单整理助手。只从这张菜单截图中提取菜名与价格，每行一道菜，格式「菜名 ¥价格」；" +
                "没有看到价格就只写菜名。保留图中原文菜名，不要编造、不要补充说明、不要 Markdown 代码块，最多 40 行。"
    }
}

/** 纯文本规整：AI 输出清洗成菜单行；本地 OCR 只取非空行，不猜菜名或价格。 */
internal object MenuTextParser {

    fun parseAiLines(raw: String): List<String> =
        raw.lineSequence()
            .map(::cleanLine)
            .filter { line -> line.isNotEmpty() && !line.startsWith("```") }
            .map(::stripBullet)
            .filter { it.isNotEmpty() }
            .distinct()
            .take(40)
            .toList()

    fun localLines(raw: String): List<String> =
        raw.lineSequence()
            .map(::cleanLine)
            .filter { it.isNotEmpty() }
            .distinct()
            .take(40)
            .toList()

    private fun cleanLine(raw: String): String =
        raw.trim().removePrefix("\uFEFF").trimEnd('`').trim()

    private fun stripBullet(line: String): String =
        line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
}