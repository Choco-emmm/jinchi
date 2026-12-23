package com.campuseats.capture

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
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import kotlinx.coroutines.CancellationException

/**
 * 从老板发来的文字或截图中核对提取出的联系人草稿。
 * 所有字段都来自材料或用户手工修正，解析器不会凭空补值。
 */
data class ContactExtractionCandidate(
    val wechatId: String = "",
    val phone: String = "",
    val joinInstructions: String = "",
    val hasQrHint: Boolean = false,
) {
    fun isEmpty(): Boolean = wechatId.isBlank() && phone.isBlank() && joinInstructions.isBlank()
    val hasContact: Boolean get() = wechatId.isNotBlank() || phone.isNotBlank()
}

data class ContactExtractionResult(
    val candidates: List<ContactExtractionCandidate>,
    val sourceText: String = "",
) {
    val hasQrHint: Boolean get() = candidates.any { it.hasQrHint }
}

/** 纯本地提取：支持一段或多段文本、一个或多个人的微信号/电话/入群说明；读不清时不猜。 */
object ContactExtractionParser {
    private val wechatLabeled = Regex(
        """(?:微信号?|微信|v信)\s*[:：]?\s*([A-Za-z][-_A-Za-z0-9]{4,29})|(?<![A-Za-z])(?:wechat|weixin|vx|wx)(?![A-Za-z])\s*[:：]\s*([A-Za-z][-_A-Za-z0-9]{4,29})""",
        RegexOption.IGNORE_CASE,
    )
    private val wxidPattern = Regex("""(wxid_[A-Za-z0-9_-]{5,40})""")
    private val phonePattern = Regex("""(?<!\d)(?:\+?86[-\s]?)?(1[3-9]\d{9})(?!\d)""")
    private val blockSplit = Regex("""\n\s*(?:联系人\s*[一二三四五六七八九十\d]*\s*[:：]?|\d+[.、)]\s*)\s*|\n\s*\n+""")
    private val instructionWords = Regex("""进群|入群|拉群|群主|邀请|备注|加我|私聊|联系|扫码|二维码""")

    fun parse(raw: String): ContactExtractionResult {
        val text = normalize(raw)
        if (text.isBlank()) return ContactExtractionResult(emptyList(), raw)
        val blocks = text.split(blockSplit).map { it.trim() }.filter { it.isNotBlank() }
            .ifEmpty { listOf(text) }
        val candidates = mutableListOf<ContactExtractionCandidate>()
        blocks.forEach { block ->
            val wechats = linkedSetOf<String>()
            wechatLabeled.findAll(block).forEach {
                val value = it.groupValues[1].ifBlank { it.groupValues[2] }.trim()
                if (value.isNotBlank()) wechats += value
            }
            wxidPattern.findAll(block).forEach { wechats += it.groupValues[1].trim() }
            val phones = linkedSetOf<String>()
            phonePattern.findAll(block).forEach { phones += it.groupValues[1] }
            val instructions = block.lineSequence()
                .map { it.trim() }
                .mapNotNull { line ->
                    val match = instructionWords.find(line) ?: return@mapNotNull null
                    line.substring(match.range.first).trim().trimStart('，', ',', '。', '；', ';')
                }
                .filter { it.isNotBlank() }
                .joinToString("；")
                .take(500)
            val hasQrHint = block.contains("二维码") || block.contains("扫码")
            val count = maxOf(wechats.size, phones.size)
            if (count == 0) {
                if (instructions.isNotBlank() || hasQrHint) {
                    candidates += ContactExtractionCandidate(
                        joinInstructions = instructions,
                        hasQrHint = hasQrHint,
                    )
                }
            } else {
                val wechatList = wechats.toList()
                val phoneList = phones.toList()
                for (index in 0 until count) {
                    val wechat = wechatList.getOrElse(index) { "" }
                    val phone = phoneList.getOrElse(index) { "" }
                    if (wechat.isBlank() && phone.isBlank()) continue
                    candidates += ContactExtractionCandidate(
                        wechatId = wechat,
                        phone = phone,
                        joinInstructions = instructions,
                        hasQrHint = hasQrHint,
                    )
                }
            }
        }
        return ContactExtractionResult(candidates, raw)
    }

    private fun isOnlyContactLine(line: String): Boolean {
        val stripped = wechatLabeled.replace(line, "").replace(wxidPattern, "").replace(phonePattern, "")
            .replace(Regex("""[\s,，;；:：/|、()-]+"""), "")
        return stripped.isEmpty() || stripped.replace(Regex("""(?:微信号?|微信|电话|手机|联系方式)"""), "").isEmpty()
    }

    private fun normalize(raw: String): String = raw
        .replace('\u3000', ' ')
        .replace("：", ":")
        .replace("，", ",")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .trim()
}

/**
 * 联系人提取：手工文本走本地正则；截图只由用户授权的视觉模型转写文字后走同一解析器。
 * 不保留本地 OCR，不写数据库，读不清时不猜。
 */
class ContactExtractionService(
    private val l2Client: L2ParserClient? = null,
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
) {
    fun analyzeText(text: String): Result<ContactExtractionResult> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("请先粘贴或输入老板发来的文字"))
        return Result.success(ContactExtractionParser.parse(text))
    }

    suspend fun analyzeImage(imageUri: String): Result<ContactExtractionResult> {
        val env = resolveVision?.invoke()
            ?: VisionEnvironment(visionEnabled = false, configured = false, support = VisionSupport.UNKNOWN, isOnline = false)
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.EntryHidden ->
                Result.failure(VisionEntryDisabledException(com.campuseats.core.VisionEntryDisabledReason.NOT_ENABLED))

            VisionDecision.DirectUpload -> extractWithAi(imageUri)
        }
    }

    private suspend fun extractWithAi(imageUri: String): Result<ContactExtractionResult> {
        val client = l2Client ?: return Result.failure(IllegalStateException("AI 客户端未装配"))
        val dataUrl = readVisionImage(imageUri, imageDataUrlProvider)
            ?: return Result.failure(IllegalStateException("这张截图读取失败，可以换一张清晰截图或手工填写"))
        val text = runCatching {
            client.parse(
                ParseInput(
                    systemPrompt = CONTACT_SYSTEM_PROMPT,
                    imageUri = dataUrl,
                    text = "",
                    module = AiModule.VISION,
                ),
            ).getOrThrow()
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            return Result.failure(IllegalStateException(visionErrorMessage(error), error))
        }.trim()
        if (text.isBlank()) return Result.failure(IllegalStateException("没有识别到文字，可以换一张清晰截图或手工填写"))
        return Result.success(ContactExtractionParser.parse(text))
    }

    private companion object {
        const val CONTACT_SYSTEM_PROMPT =
            "你是截图文案转写器。逐字提取这张截图中与联系人有关的文字：" +
                "微信号、微信、手机号、电话、入群 / 拉群 / 备注 / 扫码说明、二维码相关文字。" +
                "每段联系人之间空一行，保留原文，不要解释、不要编造、不要补全缺失号码。没有相关内容时输出空。"
    }
}

/**
 * 明确保存动作才写入：默认新增联系人；只有用户显式选中已有联系人时才更正那一条，
 * 不会静默覆盖其他联系人，也不触碰开团活动、发团来源或通知监听绑定。
 */
object ContactExtractionSaver {
    fun buildNew(merchantId: String, candidate: ContactExtractionCandidate): MerchantContact =
        MerchantContact(
            merchantId = merchantId,
            wechatId = candidate.wechatId.trim(),
            phone = candidate.phone.trim(),
            joinInstructions = candidate.joinInstructions.trim(),
        )

    suspend fun saveNew(
        repository: MerchantContactRepository,
        merchantId: String,
        candidate: ContactExtractionCandidate,
        existing: List<MerchantContact>,
    ): Boolean {
        val contact = buildNew(merchantId, candidate)
        if (contact.isEmpty()) return false
        if (existing.any {
                it.wechatId == contact.wechatId && it.phone == contact.phone &&
                    it.joinInstructions == contact.joinInstructions
            }
        ) return false
        repository.save(contact)
        return true
    }

    suspend fun correctExisting(
        repository: MerchantContactRepository,
        existing: MerchantContact,
        candidate: ContactExtractionCandidate,
    ): Boolean {
        if (candidate.isEmpty()) return false
        val updated = existing.copy(
            wechatId = candidate.wechatId.trim(),
            phone = candidate.phone.trim(),
            joinInstructions = candidate.joinInstructions.trim(),
        )
        if (updated.isEmpty()) return false
        repository.save(updated)
        return true
    }
}