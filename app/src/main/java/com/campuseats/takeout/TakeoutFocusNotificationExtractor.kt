package com.campuseats.takeout

import com.campuseats.notify.NotificationSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 从厂商实况 / 焦点通知扩展负载（如小米 `miui.focus.param` JSON）中提取的结构化文本摘要。
 */
data class FocusNotificationContent(
    val business: String? = null,
    val orderId: String? = null,
    val isCancelled: Boolean = false,
    val title: String? = null,
    val content: String? = null,
    val merchantCandidate: String? = null,
    val aodTitle: String? = null,
    val hintTitle: String? = null,
    val islandTexts: List<String> = emptyList(),
    val combinedText: String = "",
    val diagnosticFields: Map<String, String> = emptyMap(),
)

/**
 * 纯 Kotlin 的实况 / 焦点通知文本提取器（零 Android 依赖）。
 */
object TakeoutFocusNotificationExtractor {

    private val json = Json { ignoreUnknownKeys = true }
    private val hexColorRegex = Regex("^#[0-9A-Fa-f]{3,8}$")
    private val cjkRegex = Regex("[一-龥]")
    private val htmlTagRegex = Regex("</?font[^>]*>", RegexOption.IGNORE_CASE)

    private fun stripHtml(raw: String?): String? =
        raw?.let { htmlTagRegex.replace(it, "").trim() }?.takeIf { it.isNotEmpty() }

    private val skipKeySubstrings = listOf(
        "color", "pic", "icon", "url", "uri", "intent", "action", "bg",
        "timeout", "enable", "property", "pkg", "token", "sign",
    )

    private val humanTextKeyNames = setOf(
        "title", "subtitle", "extratitle", "content", "subcontent", "text",
        "aodtitle", "desc", "label", "summary", "fronttitle", "backtitle",
        "narrowfont", "status", "state",
    )

    private val genericPlaceholders = setOf(
        "您的外卖订单正在进行中",
        "您可前往订单详情页查看具体进展",
    )

    fun extract(rawPayload: String?): FocusNotificationContent? {
        val trimmed = rawPayload?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
        val jsonObj = element as? JsonObject ?: return FocusNotificationContent(
            combinedText = trimmed.take(512),
            diagnosticFields = mapOf("raw" to trimmed.take(256)),
        )

        val root = (jsonObj["param_v2"] as? JsonObject)
            ?: (jsonObj["param_v1"] as? JsonObject)
            ?: jsonObj

        val business = root.stringOrNull("business")
        val orderId = root.stringOrNull("orderId")
            ?: root.stringOrNull("order_id")
            ?: root.stringOrNull("bizId")
        val isCancelled = (root["cancel"] as? JsonPrimitive)?.booleanOrNull == true

        val baseInfo = root.objOrNull("baseInfo")
        val highlightInfo = root.objOrNull("highlightInfo")
        val chatInfo = root.objOrNull("chatInfo")
        val hintInfo = root.objOrNull("hintInfo")

        val title = stripHtml(
            baseInfo?.stringOrNull("title")
                ?: highlightInfo?.stringOrNull("title")
                ?: chatInfo?.stringOrNull("title")
                ?: root.stringOrNull("title"),
        )
        val content = stripHtml(
            baseInfo?.stringOrNull("content")
                ?: highlightInfo?.stringOrNull("subContent")
                ?: chatInfo?.stringOrNull("content")
                ?: root.stringOrNull("content"),
        )
        val merchantCandidate = listOfNotNull(
            stripHtml(baseInfo?.stringOrNull("subContent")),
            stripHtml(root.stringOrNull("content")),
            stripHtml(baseInfo?.stringOrNull("content")),
        ).firstNotNullOfOrNull { extractMerchantCandidate(it) }
        val hintTitle = stripHtml(
            hintInfo?.stringOrNull("title")
                ?: hintInfo?.stringOrNull("content"),
        )
        val aodTitle = stripHtml(root.stringOrNull("aodTitle"))

        val diagnosticFields = linkedMapOf<String, String>()
        if (business != null) diagnosticFields["business"] = business.take(120)
        if (orderId != null) diagnosticFields["orderId"] = orderId.take(120)
        if (root.containsKey("cancel")) diagnosticFields["cancel"] = isCancelled.toString()

        val walkedTexts = mutableListOf<String>()
        walk(
            element = root,
            path = "",
            depth = 0,
            diagnosticFields = diagnosticFields,
            walkedTexts = walkedTexts,
        )

        val explicitSet = listOfNotNull(title, content, hintTitle, aodTitle)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val distinctWalked = walkedTexts.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val islandTexts = distinctWalked.filterNot { it in explicitSet }
        val combinedParts = buildList {
            listOfNotNull(title, content, hintTitle, aodTitle)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { add(it) }
            addAll(distinctWalked)
        }.distinct()

        return FocusNotificationContent(
            business = business,
            orderId = orderId,
            isCancelled = isCancelled,
            title = title,
            content = content,
            merchantCandidate = merchantCandidate,
            aodTitle = aodTitle,
            hintTitle = hintTitle,
            islandTexts = islandTexts,
            combinedText = combinedParts.joinToString(" "),
            diagnosticFields = diagnosticFields,
        )
    }

    /**
     * 合成供外卖识别器与诊断采样使用的有效标题和正文。
     * 当焦点通知携带有效文案时，剔除美团固定占位语以免干扰商家名和状态判定。
     */
    fun resolveEffectiveTitleAndBody(snapshot: NotificationSnapshot): Pair<String?, String> {
        val focus = extract(snapshot.liveFocusPayload)
        if (focus == null || focus.combinedText.isBlank()) {
            return snapshot.title to snapshot.resolvableBody
        }
        val effectiveTitle = focus.merchantCandidate?.takeIf { it.isNotBlank() }
            ?: focus.title?.takeIf { it.isNotBlank() }
            ?: snapshot.title
        val fallbackBody = snapshot.resolvableBody.trim()
            .takeUnless { it.isEmpty() || it in genericPlaceholders }
        val parts = listOfNotNull(focus.combinedText.trim().takeIf { it.isNotEmpty() }, fallbackBody)
            .distinct()
        return effectiveTitle to parts.joinToString(" ")
    }

    private val nonMerchantCues = listOf(
        "预计", "送达", "到达", "配送", "接单", "取餐", "取货", "取到",
        "取消", "退款", "祝您", "用餐愉快", "点击", "查看", "详情", "进行中",
        "距您", "分钟", "订单", "请前往", "前往", "外卖柜", "取餐架", "取餐点",
        "备餐", "出餐", "骑手", "已放", "已存", "已送",
    )

    private fun extractMerchantCandidate(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.length in 2..48 } ?: return null
        if (nonMerchantCues.any { text.contains(it) }) return null
        return text
    }

    private fun walk(
        element: JsonElement,
        path: String,
        depth: Int,
        diagnosticFields: MutableMap<String, String>,
        walkedTexts: MutableList<String>,
    ) {
        if (depth > MAX_DEPTH || diagnosticFields.size >= MAX_DIAGNOSTIC_FIELDS) return
        when (element) {
            is JsonObject -> {
                for ((key, value) in element) {
                    if (diagnosticFields.size >= MAX_DIAGNOSTIC_FIELDS) break
                    val lower = key.lowercase()
                    if (shouldSkipKey(lower)) continue
                    val nextPath = if (path.isEmpty()) key else "$path.$key"
                    if (value is JsonPrimitive && value.isString) {
                        val str = stripHtml(value.content).orEmpty()
                        if (shouldKeepString(lower, str)) {
                            diagnosticFields.putIfAbsent(nextPath, str.take(120))
                            if (lower != "business" && lower != "orderid" && lower != "order_id" && lower != "bizid") {
                                walkedTexts += str
                            }
                        }
                    } else if (value is JsonObject || value is JsonArray) {
                        walk(value, nextPath, depth + 1, diagnosticFields, walkedTexts)
                    }
                }
            }
            is JsonArray -> {
                element.forEachIndexed { index, item ->
                    if (diagnosticFields.size >= MAX_DIAGNOSTIC_FIELDS) return
                    val nextPath = "$path[$index]"
                    walk(item, nextPath, depth + 1, diagnosticFields, walkedTexts)
                }
            }
            is JsonPrimitive -> Unit
        }
    }

    private fun shouldSkipKey(lowerKey: String): Boolean {
        if (lowerKey == "narrowfont") return false
        if (lowerKey.contains("font")) return true
        return skipKeySubstrings.any { lowerKey.contains(it) }
    }

    private fun shouldKeepString(lowerKey: String, value: String): Boolean {
        if (value.isBlank()) return false
        if (hexColorRegex.matches(value)) return false
        if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
            return false
        }
        if (value.startsWith("miui.focus.", ignoreCase = true)) return false
        if (value.startsWith("com.", ignoreCase = true)) return false
        return lowerKey in humanTextKeyNames || cjkRegex.containsMatchIn(value)
    }

    private fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    private const val MAX_DEPTH = 8
    private const val MAX_DIAGNOSTIC_FIELDS = 30
}
