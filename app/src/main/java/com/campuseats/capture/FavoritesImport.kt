package com.campuseats.capture

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantStance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 收藏清单截图可识别的平台（ADR-0007 / ADR-0028）：美团与淘宝闪购；
 * 平台不明时保持 null，不根据截图里的模糊词猜测。
 */
enum class FavoritesPlatform(
    val displayName: String,
    val channelPlatform: ChannelPlatform,
) {
    MEITUAN("美团", ChannelPlatform.MEITUAN),
    TAOBAO_SHANGOU("淘宝闪购", ChannelPlatform.TAOBAO_SHANGOU)
}

data class FavoritesCandidate(
    val name: String,
    val platform: FavoritesPlatform?,
    /** 视觉模型给出的候选置信度（0..1）；缺失或不可解析按低可信处理。 */
    val confidence: Float = 0f,
    /** 可选的图中位置 / 上下文证据，供人工复核。 */
    val evidence: String = "",
)

data class FavoritesImportAnalysis(
    val candidates: List<FavoritesCandidate>,
    val warnings: List<String>,
    val rawText: String,
    /** 保留字段兼容旧调用；本地 OCR 已移除，不再产生回退提示。 */
    val fallbackHint: String? = null,
    val fromAi: Boolean = false,
)

/**
 * 预览条目：命中库内商家时给出「合并补充平台入口」建议。
 * 默认只勾选「库内未命中且高可信、平台明确」的安全新增候选。
 */
data class FavoritesImportPreviewItem(
    val key: String,
    val name: String,
    val platform: FavoritesPlatform?,
    val existingMerchantId: String? = null,
    val existingMerchantName: String? = null,
    val existingStance: MerchantStance? = null,
    val confidence: Float = 1f,
    val evidence: String = "",
) {
    val mergeSuggestion: Boolean get() = existingMerchantId != null
    val lowConfidence: Boolean get() = confidence < SAFE_CONFIDENCE
    val defaultSelected: Boolean get() = existingMerchantId == null && platform != null && !lowConfidence

    companion object {
        const val SAFE_CONFIDENCE = 0.7f
    }
}

/**
 * 用户在预览页确认后的单条决定：勾选、改名、合并对象或新建。
 * [stance] 只作用于新建商家；命中库内同名商家合并时，原印象保持不变。
 */
data class FavoritesImportDecision(
    val item: FavoritesImportPreviewItem,
    val selected: Boolean,
    val name: String,
    val mergeIntoMerchantId: String?,
    val stance: MerchantStance = MerchantStance.TO_EXPLORE,
    /** 最终平台：默认沿用 AI 识别结果，平台不明时可在预览页由用户手动选择。 */
    val platform: FavoritesPlatform? = item.platform,
)

data class FavoritesImportSummary(
    val created: Int,
    val merged: Int,
    val skipped: Int,
) {
    val total: Int get() = created + merged
}

/**
 * 收藏页截图的本地后置处理：只做规范化、去重与噪音兜底，不再逐行正则抽取店名。
 * 候选店名由视觉模型直出结构化 JSON（ADR-0028）；纯文本辅助解析同样复用该协议。
 */
object FavoritesImportParser {

    private val CJK = Regex("[\\u4e00-\\u9fa5]")
    private val PURE_NUMBER = Regex("""^[\d\s.:：\-/%¥￥+*()（）]+$""")
    private val RATING_ONLY = Regex("""^\d(\.\d)?\s*分?$""")
    private val SALES_LINE = Regex("""^(月售|已售|售)\s*\d+.*$""")
    private val DISTANCE_LINE = Regex("""^\d+(\.\d+)?\s*(km|m|公里|米)$""", RegexOption.IGNORE_CASE)
    private val PRICE_LINE = Regex("""^(人均|起送|配送).*$""")
    private val PROMO_LINE = Regex(""".*(满\d+减\d+|\d+(\.\d+)?折|\d+元(券|红包|无门槛|代金券)|\d+分钟).*""")
    private val TIME_RANGE = Regex("""^\d{1,2}:\d{2}\s*[-~至]\s*\d{1,2}:\d{2}.*$""")
    private val RATING_MIXED = Regex("""^\d\.\d\s*分.*$""")

    private val NOISE_KEYWORDS = listOf(
        "收藏", "已收藏", "店铺", "商家管理", "综合", "销量", "距离", "评分",
        "起送", "配送", "人均", "优惠", "红包", "神券", "淘宝", "美团", "闪购",
        "搜索", "首页", "我的", "关注", "足迹", "推荐", "全部分类", "附近",
        "全部", "筛选", "排序", "进店", "营业中", "休息中", "满减", "折扣",
        "公告", "评价", "会员", "购物车", "返回", "分享", "收藏夹", "店铺收藏",
        "专送", "蜂鸟", "准时宝", "食安险", "领券", "立减", "买一送一", "打烊",
        "暂停营业", "可预订", "支持自取", "极速退款", "回头客", "回头率", "复购",
        "人气榜", "好评榜", "排行榜", "找相似", "取消收藏", "去逛逛", "逛一逛",
        "已下单", "放心吃", "点评高分", "免配送", "配送费", "打包费", "无门槛",
        "代金券", "再来一单",
    )

    fun detectPlatform(text: String): FavoritesPlatform? {
        val hasMeituan = text.contains("美团")
        val hasTaobao = text.contains("淘宝") || text.contains("闪购")
        return when {
            hasMeituan && !hasTaobao -> FavoritesPlatform.MEITUAN
            hasTaobao && !hasMeituan -> FavoritesPlatform.TAOBAO_SHANGOU
            else -> null
        }
    }

    /**
     * 解析视觉模型返回的结构化 JSON：
     * `{"platform":"MEITUAN|TAOBAO_SHANGOU|null","merchants":[{"name":"...","confidence":0.9,"evidence":"..."}]}`。
     * 宽容处理 Markdown 代码块与首尾解释；结构不可用时返回 null，由调用方按失败处理，绝不回退 OCR。
     */
    fun parseAiJson(raw: String, fallbackPlatform: FavoritesPlatform? = null): FavoritesImportAnalysis? {
        val content = raw.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root = runCatching {
            Json.parseToJsonElement(content.substring(start, end + 1)) as? JsonObject
        }.getOrNull() ?: return null
        val platform = parsePlatform(root["platform"], fallbackPlatform)
        val merchants = root["merchants"] as? JsonArray ?: return null
        val warnings = mutableListOf<String>()
        val candidates = LinkedHashMap<String, FavoritesCandidate>()
        merchants.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val name = (item["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (!isStoreName(name)) return@forEach
            val itemPlatform = parsePlatform(item["platform"], platform)
            val confidence = (item["confidence"] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull()
                ?.coerceIn(0f, 1f) ?: 0f
            val evidence = (item["evidence"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val key = "${itemPlatform?.name ?: "UNKNOWN"}|${normalizeName(name)}"
            if (key !in candidates) {
                candidates[key] = FavoritesCandidate(
                    name = name,
                    platform = itemPlatform,
                    confidence = confidence,
                    evidence = evidence,
                )
            }
        }
        if (platform == null && candidates.values.any { it.platform == null }) {
            warnings += "未识别出平台，可在预览页为候选确认平台"
        }
        if (candidates.isEmpty()) {
            warnings += "没有提取到可信商家，可重试或手动录入"
        }
        return FavoritesImportAnalysis(
            candidates = candidates.values.toList(),
            warnings = warnings,
            rawText = raw,
            fromAi = true,
        )
    }

    private fun parsePlatform(element: kotlinx.serialization.json.JsonElement?, fallback: FavoritesPlatform?): FavoritesPlatform? {
        val raw = (element as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase()
        return when (raw) {
            "MEITUAN", "美团" -> FavoritesPlatform.MEITUAN
            "TAOBAO_SHANGOU", "TAOBAO", "淘宝闪购", "闪购" -> FavoritesPlatform.TAOBAO_SHANGOU
            else -> fallback
        }
    }

    /** 合并多张截图的解析结果：跨图按「平台 + 规范化店名」去重，保留更高置信度。 */
    fun merge(analyses: List<FavoritesImportAnalysis>): FavoritesImportAnalysis {
        val merged = LinkedHashMap<String, FavoritesCandidate>()
        val warnings = mutableListOf<String>()
        analyses.forEach { analysis ->
            warnings += analysis.warnings
            analysis.candidates.forEach { candidate ->
                val key = "${candidate.platform?.name ?: "UNKNOWN"}|${normalizeName(candidate.name)}"
                val existing = merged[key]
                if (existing == null || candidate.confidence > existing.confidence) {
                    merged[key] = candidate
                }
            }
        }
        return FavoritesImportAnalysis(
            candidates = merged.values.toList(),
            warnings = warnings.distinct(),
            rawText = analyses.joinToString("\n---\n") { it.rawText },
            fromAi = analyses.any { it.fromAi },
        )
    }

    /** 模型输出兜底过滤：精确排除满减 / 导航 / 分类等标签噪音，避免再次默认全选脏数据。 */
    fun isStoreName(raw: String): Boolean {
        val line = cleanLine(raw)
        if (line.length < 2 || line.length > 24) return false
        if (PURE_NUMBER.matches(line) || RATING_ONLY.matches(line) || RATING_MIXED.matches(line)) return false
        if (SALES_LINE.matches(line) || DISTANCE_LINE.matches(line) || PRICE_LINE.matches(line)) return false
        if (PROMO_LINE.matches(line) || TIME_RANGE.matches(line)) return false
        if (NOISE_KEYWORDS.any { line.contains(it) }) return false
        val cjkCount = CJK.findAll(line).count()
        if (cjkCount < 2) return false
        val digits = line.count { it.isDigit() }
        if (digits >= 4 && cjkCount <= 3) return false
        return true
    }

    /** 纯文本辅助解析（兼容旧文本导入测试）：逐行抽取候选店名并做同一套噪音过滤。 */
    fun parse(texts: List<String>, platformHint: FavoritesPlatform? = null): FavoritesImportAnalysis {
        val warnings = mutableListOf<String>()
        if (texts.isEmpty()) {
            return FavoritesImportAnalysis(emptyList(), listOf("没有可解析的截图文本"), "")
        }
        val candidates = LinkedHashMap<String, FavoritesCandidate>()
        texts.forEach { text ->
            val platform = platformHint ?: detectPlatform(text)
            extractNames(text).forEach { name ->
                val key = "${platform?.name ?: "UNKNOWN"}|${normalizeName(name)}"
                if (key !in candidates) {
                    candidates[key] = FavoritesCandidate(name = name, platform = platform, confidence = 1f)
                }
            }
        }
        if (candidates.isEmpty()) {
            warnings += "没有提取到候选店名，可手动改名或重试"
        }
        return FavoritesImportAnalysis(
            candidates = candidates.values.toList(),
            warnings = warnings,
            rawText = texts.joinToString("\n---\n"),
        )
    }

    /** 逐行抽取候选店名，过滤评分、月售、距离、按钮与平台名称等噪声行。 */
    fun extractNames(text: String): List<String> {
        val names = mutableListOf<String>()
        text.split('\n', '｜', '|').forEach { rawLine ->
            val cleaned = cleanLine(rawLine)
            if (isStoreName(cleaned)) names += cleaned
        }
        return names
    }

    private fun cleanLine(raw: String): String {
        var line = raw.trim()
        while (line.isNotEmpty() && line.first() in "·•-—*|>#") {
            line = line.drop(1).trim()
        }
        line = line.trimEnd('…', '.', '。', ',', '，')
        return line.trim()
    }

    /** 规范化店名用于跨平台去重与库内同名合并：只保留中文、字母与数字。 */
    fun normalizeName(raw: String): String =
        raw.trim().lowercase().filter { it.isLetterOrDigit() }
}