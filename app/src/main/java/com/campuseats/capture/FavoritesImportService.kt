package com.campuseats.capture

import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledReason
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.core.VisionSupport
import com.campuseats.core.readVisionImage
import com.campuseats.core.visionErrorMessage
import com.campuseats.parser.AiModule
import com.campuseats.parser.ByokConfig
import com.campuseats.parser.L2NotConfiguredException
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.parser.Redactor
import com.campuseats.parser.SecretStore
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * 美团 / 淘宝闪购收藏页截图的批量导入编排（ADR-0007，修订于 ADR-0028）。
 *
 * 图片内容识别只由用户授权的视觉模型完成：模型直出结构化商家候选（名称 / 置信度 / 证据 / 平台），
 * 本地只做规范化、去重、噪音兜底与库内匹配；失败如实反馈，不回退本地 OCR。
 * 默认按「待探」批量入库并挂载对应平台渠道入口，命中同名商家时补充入口而不是新建，
 * 且保留库内商家原印象，不被导入决定覆盖。
 */
class FavoritesImportService(
    private val merchants: MerchantRepository,
    private val preferences: UserPreferencesRepository,
    private val secretStore: SecretStore,
    private val l2Client: L2ParserClient,
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
) {

    suspend fun analyze(imageUris: List<String>): Result<FavoritesImportAnalysis> {
        if (imageUris.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先选择收藏页截图"))
        }
        val env = resolveVision?.invoke()
            ?: VisionEnvironment(visionEnabled = false, configured = false, support = VisionSupport.UNKNOWN, isOnline = false)
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.EntryHidden ->
                Result.failure(VisionEntryDisabledException(VisionEntryDisabledReason.NOT_ENABLED))

            VisionDecision.DirectUpload -> parseImages(imageUris)
        }
    }

    private suspend fun parseImages(imageUris: List<String>): Result<FavoritesImportAnalysis> {
        val analyses = mutableListOf<FavoritesImportAnalysis>()
        val readWarnings = mutableListOf<String>()
        imageUris.forEachIndexed { index, uri ->
            kotlin.coroutines.coroutineContext.ensureActive()
            val dataUrl = readVisionImage(uri, imageDataUrlProvider)
            if (dataUrl == null) {
                readWarnings += "第 ${index + 1} 张截图读取失败，已跳过"
                return@forEachIndexed
            }
            val request = ParseInput(
                systemPrompt = FAVORITES_SYSTEM_PROMPT,
                imageUri = dataUrl,
                text = "",
                module = AiModule.VISION,
            )
            val response = runCatching { l2Client.parse(request).getOrThrow() }.getOrElse { error ->
                if (error is CancellationException) throw error
                return Result.failure(IllegalStateException(visionErrorMessage(error), error))
            }
            val parsed = FavoritesImportParser.parseAiJson(response)
                ?: return Result.failure(IllegalStateException("AI 未返回可识别的收藏商家结构，请重试或继续手动录入"))
            analyses += parsed
        }
        if (analyses.isEmpty()) {
            return Result.failure(IllegalStateException(readWarnings.joinToString("；").ifBlank { "图片读取失败，请重试或继续手动录入" }))
        }
        val merged = FavoritesImportParser.merge(analyses)
        return Result.success(merged.copy(warnings = (readWarnings + merged.warnings).distinct()))
    }

    /** 用库内商家名称与别名给出「合并补充平台入口」建议，并保留 AI 置信度 / 证据。 */
    suspend fun buildPreview(analysis: FavoritesImportAnalysis): List<FavoritesImportPreviewItem> {
        val existing = merchants.observeMerchants().first()
        return analysis.candidates.map { candidate ->
            val normalized = FavoritesImportParser.normalizeName(candidate.name)
            val match = existing.firstOrNull { profile ->
                FavoritesImportParser.normalizeName(profile.merchant.name) == normalized ||
                    profile.merchant.aliases.any {
                        FavoritesImportParser.normalizeName(it) == normalized
                    }
            }
            FavoritesImportPreviewItem(
                key = "${candidate.platform?.name ?: "UNKNOWN"}|$normalized|${UUID.randomUUID()}",
                name = candidate.name,
                platform = candidate.platform,
                existingMerchantId = match?.merchant?.id,
                existingMerchantName = match?.merchant?.name,
                existingStance = match?.merchant?.stance,
                confidence = candidate.confidence,
                evidence = candidate.evidence,
            )
        }
    }

    /**
     * 批量落库：勾选项按决定新建或合并；未勾选与空名计入跳过。
     * 保存前重新按规范化店名查重，避免预览页停留期间库内新增同名商家造成重复建档。
     */
    suspend fun save(decisions: List<FavoritesImportDecision>): FavoritesImportSummary {
        var created = 0
        var merged = 0
        var skipped = 0
        for (decision in decisions) {
            val name = decision.name.trim()
            val platform = decision.platform
            if (!decision.selected || name.isEmpty() || platform == null) {
                skipped += 1
                continue
            }
            val target = decision.mergeIntoMerchantId ?: findExisting(name)?.merchant?.id
            if (target != null) {
                val changed = attachChannel(target, name, platform)
                if (changed) merged += 1 else skipped += 1
            } else {
                createMerchant(name, platform, decision)
                created += 1
            }
        }
        return FavoritesImportSummary(created = created, merged = merged, skipped = skipped)
    }

    /** 可选 AI 文本辅助：先本地脱敏再请求；独立受文字解析开关与模型配置约束，不发任何图片。 */
    suspend fun assistWithAi(rawText: String, platformHint: FavoritesPlatform?): Result<List<FavoritesCandidate>> {
        val prefs = preferences.observePreferences().first()
        val config = ByokConfig(
            baseUrl = prefs.l2BaseUrl.trim(),
            modelName = prefs.l2ModelName.trim(),
            apiKey = secretStore.read(),
        )
        if (!prefs.aiTextParseEnabled) {
            return Result.failure(IllegalStateException("AI 文字解析已关闭，可在 AI 设置中开启"))
        }
        if (!config.isConfigured) {
            return Result.failure(L2NotConfiguredException("尚未配置 AI 辅助解析端点、模型名或 API Key"))
        }
        if (rawText.isBlank()) {
            return Result.failure(IllegalArgumentException("没有可解析的截图文本"))
        }
        val redaction = if (prefs.aiRedactBeforeSend) Redactor.redact(rawText) else null
        val outboundText = redaction?.redactedText ?: rawText
        return l2Client.parse(
            ParseInput(
                text = outboundText,
                systemPrompt = FAVORITES_TEXT_SYSTEM_PROMPT,
                module = AiModule.MANUAL_TEXT,
                redacted = prefs.aiRedactBeforeSend,
            )
        ).mapCatching { content ->
            (FavoritesImportParser.parseAiJson(content, fallbackPlatform = platformHint)
                ?: throw IllegalStateException("AI 未返回可识别的商家结构，请重试或继续手填")).candidates
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                if (error is CancellationException) throw error
                Result.failure(IllegalStateException(visionErrorMessage(error), error))
            },
        )
    }

    private suspend fun createMerchant(name: String, platform: FavoritesPlatform, decision: FavoritesImportDecision) {
        merchants.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.DELIVERY,
                stance = decision.stance,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = platform.channelPlatform,
                        label = name,
                        rawTarget = name,
                        isPreferred = true,
                    )
                ),
            )
        )
    }

    private suspend fun attachChannel(
        merchantId: String,
        name: String,
        platform: FavoritesPlatform,
    ): Boolean {
        val existing = merchants.observeMerchant(merchantId).first() ?: return false
        val channelPlatform = platform.channelPlatform
        val normalizedName = FavoritesImportParser.normalizeName(name)
        val alreadyLinked = existing.channels.any { channel ->
            channel.platform == channelPlatform &&
                FavoritesImportParser.normalizeName(channel.rawTarget) == normalizedName
        }
        if (alreadyLinked) return false

        val draft = MerchantDraft(
            id = existing.merchant.id,
            name = existing.merchant.name,
            aliases = existing.merchant.aliases,
            supplyMode = existing.merchant.supplyMode,
            stance = existing.merchant.stance,
            noteUrl = existing.merchant.noteUrl,
            notes = existing.merchant.notes,
            groupIds = existing.groups.map { it.id }.toSet(),
            channels = existing.channels.map { channel ->
                ChannelEntryDraft(
                    id = channel.id,
                    platform = channel.platform,
                    label = channel.label,
                    rawTarget = channel.rawTarget,
                    isPreferred = channel.isPreferred,
                )
            } + ChannelEntryDraft(
                platform = channelPlatform,
                label = name,
                rawTarget = name,
                isPreferred = existing.preferredChannel == null,
            ),
        )
        merchants.updateMerchant(draft)
        return true
    }

    private suspend fun findExisting(name: String): MerchantProfile? {
        val normalized = FavoritesImportParser.normalizeName(name)
        return merchants.observeMerchants().first().firstOrNull { profile ->
            FavoritesImportParser.normalizeName(profile.merchant.name) == normalized ||
                profile.merchant.aliases.any { FavoritesImportParser.normalizeName(it) == normalized }
        }
    }

    companion object {
        val FAVORITES_SYSTEM_PROMPT = """
            你是美团 / 淘宝闪购店铺收藏清单的解析器。输入是一张收藏页截图。
            只输出一个 JSON 对象，不要解释、不要 Markdown：
            {"platform":"MEITUAN|TAOBAO_SHANGOU|null","merchants":[{"name":"店名原文","confidence":0.0,"evidence":"图中位置或上下文"}]}
            规则：
            1. 只输出图中真实存在的店铺；看不清或不确定就省略，绝不编造店名、价格、距离或评分。
            2. 不把满减、折扣、优惠券、起送、配送费、距离、评分、销量、营业时间、导航、分类标签、按钮文字、榜单标签、品牌标签当成店名。
            3. 平台无法确定就填 null，不要猜。每行一个商家，保留图中原文店名，不改写、不补全。
            4. confidence 为 0 到 1 的小数，表示你确认这是真实店名的把握。
        """.trimIndent()

        val FAVORITES_TEXT_SYSTEM_PROMPT = """
            你是收藏商家清单的解析器：输入是用户主动粘贴的收藏清单脱敏文本。
            只输出一个 JSON 对象，不要解释、不要 Markdown：
            {"platform":"MEITUAN|TAOBAO_SHANGOU|null","merchants":[{"name":"店名原文","confidence":0.0,"evidence":"原文依据"}]}
            只输出真实存在的店铺；满减、折扣、券、起送、配送、距离、评分、销量、营业时间、导航、分类标签、按钮文字都不是店名。平台不确定填 null，不要编造。
        """.trimIndent()
    }
}