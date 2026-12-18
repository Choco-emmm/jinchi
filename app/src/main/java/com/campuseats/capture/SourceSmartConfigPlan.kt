package com.campuseats.capture

import com.campuseats.parser.ParseMode
import com.campuseats.parser.SourceTriggerPolicy
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import kotlinx.serialization.json.*
import java.util.UUID

data class SourceSuggestion(
    val triggerMode: TriggerMode,
    val triggerAtAll: Boolean,
    val parseMode: ParseMode,
    val reason: String,
) {
    fun describe(): String = buildList {
        add(triggerMode.displayName)
        if (triggerMode == TriggerMode.CONDITIONAL && triggerAtAll) add("@所有人")
        add(parseMode.displayName)
    }.joinToString(" · ")
}

internal fun WatchSource.settings() = SourceSuggestion(triggerMode, triggerAtAll, parseMode, "")

data class SourceSmartConfigItem(
    val id: String,
    val title: String,
    val suggestion: String,
    val original: String? = null,
    val reason: String? = null,
) {
    val hasConflict: Boolean get() = original != null
    val defaultSelected: Boolean get() = !hasConflict
}

class SourceSmartConfigPlan internal constructor(
    internal val merchant: Merchant,
    internal val source: WatchSource,
    val bookingWindows: List<BookingWindowRule>,
    val sourceSuggestion: SourceSuggestion?,
    val addOpenKeywords: List<String>,
    val addBlockKeywords: List<String>,
    val ruleNote: String?,
) {
    val items: List<SourceSmartConfigItem> = buildList {
        bookingWindows.forEach { window ->
            val previous = merchant.bookingWindowRules.filter { it.slot == window.slot }
            val original = previous.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                it.describeRule() + when (it.repeat) {
                    BookingRepeat.DAILY -> ""
                    BookingRepeat.WEEKLY -> " 每周 ${it.weekDays}"
                    BookingRepeat.MONTHLY -> " 每月 ${it.monthDays}"
                }
            }
            add(SourceSmartConfigItem(window.id, "预订窗口", window.describeRule(), original))
        }
        sourceSuggestion?.let {
            add(SourceSmartConfigItem("source", "触发与解析方式", it.describe(), source.settings().describe(), it.reason))
        }
        addOpenKeywords.forEach { add(SourceSmartConfigItem("open:$it", "新增开团词", it)) }
        addBlockKeywords.forEach { add(SourceSmartConfigItem("block:$it", "新增屏蔽词", it)) }
        ruleNote?.let {
            add(SourceSmartConfigItem("note", "发团规律说明", it, merchant.ruleNote?.takeIf(String::isNotBlank)))
        }
    }
}

private fun JsonElement?.text(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.array(key: String) = (get(key) as? JsonArray).orEmpty()

private fun JsonObject.keywords(key: String, existing: List<String>) =
    array(key).mapNotNull { it.text() }.distinct().filterNot { it in existing }

private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.intOrNull

private fun JsonObject.window(): BookingWindowRule? {
    val offset = if ("openDayOffset" in this) number("openDayOffset") ?: return null else 0
    val cutoffOffset = if ("cutoffDayOffset" in this) number("cutoffDayOffset") ?: return null else 0
    if (offset !in 0..14 || cutoffOffset !in 0..14) return null
    val pickup = number("pickupMinuteOfDay")
    if (this["pickupMinuteOfDay"] != null && this["pickupMinuteOfDay"] != JsonNull &&
        (pickup == null || pickup !in 0..1439)
    ) return null
    return BookingWindowRule(
        id = UUID.randomUUID().toString(),
        slot = CampusMealSlot.fromName(this["slot"].text()?.uppercase()) ?: return null,
        openMinuteOfDay = number("openMinuteOfDay")?.takeIf { it in 0..1439 } ?: return null,
        cutoffMinuteOfDay = number("cutoffMinuteOfDay")?.takeIf { it in 0..1439 } ?: return null,
        pickupMinuteOfDay = pickup,
        openDayOffset = offset,
        cutoffDayOffset = cutoffOffset,
    ).takeIf { it.validatePickupAfterCutoff() == null }
}

private fun JsonObject.sourceSuggestion(): SourceSuggestion? {
    val trigger = TriggerMode.entries.find { it.name == this["triggerMode"].text()?.uppercase() } ?: return null
    val parse = when (this["parseMode"].text()?.uppercase()) {
        "LOCAL_ONLY" -> ParseMode.LOCAL_ONLY
        "AI_ENHANCED", "AI_HOSTED" -> ParseMode.AI_ENHANCED
        else -> return null
    }
    return SourceSuggestion(
        if (parse.usesAi) TriggerMode.CONDITIONAL else trigger,
        (this["triggerAtAll"] as? JsonPrimitive)?.booleanOrNull ?: return null,
        parse, this["reason"].text().orEmpty(),
    )
}

internal fun parseSourceSmartConfig(
    response: String,
    merchant: Merchant,
    source: WatchSource,
    existing: StoredKeywordList,
    observedMessages: List<String> = emptyList(),
): SourceSmartConfigPlan? {
    val body = response.replace(Regex("(?is)<think>.*?</think>"), "")
    val start = body.indexOf('{')
    val end = body.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val json = runCatching { Json.parseToJsonElement(body.substring(start, end + 1)).jsonObject }.getOrNull()
        ?: return null
    val windows = if (merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL) {
        json.array("bookingWindows").mapNotNull { (it as? JsonObject)?.window() }.distinctBy { it.slot }
    } else emptyList()
    var suggestion = (json["sourceSuggestion"] as? JsonObject)?.sourceSuggestion()
    var openKeywords = json.keywords("addOpenKeywords", existing.open)
    if (hasMixedSenderAnnouncements(observedMessages, existing.open)) {
        suggestion = suggestion?.copy(
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = false,
            reason = "同一发送人同时发布开团和配送、取餐或活动消息，建议按开团条件筛选",
        )
        val nonOpenMessages = observedMessages.filter(::looksLikeNonOpenAnnouncement)
        openKeywords = openKeywords.filter { keyword ->
            keyword != "@所有人" && keyword.length in 2..16 &&
                observedMessages.any { it.contains(keyword, ignoreCase = true) && looksLikeOpenAnnouncement(it, existing.open) } &&
                nonOpenMessages.none { it.contains(keyword, ignoreCase = true) }
        }
    }
    return SourceSmartConfigPlan(
        merchant, source, windows, suggestion, openKeywords,
        json.keywords("addBlockKeywords", existing.block), json["ruleNote"].text(),
    )
}

private val nonOpenAnnouncementMarkers = listOf("配送", "取餐", "自提", "抽奖", "促销", "优惠", "活动", "延迟", "地址", "付款", "到货", "发货", "物流", "放假")
private val openAnnouncementMarkers = listOf("开团", "接龙", "预订", "预定", "报名", "开卖", "下单")

private fun looksLikeNonOpenAnnouncement(message: String): Boolean =
    nonOpenAnnouncementMarkers.any { message.contains(it, ignoreCase = true) }

private fun looksLikeOpenAnnouncement(message: String, configuredOpenWords: List<String>): Boolean =
    configuredOpenWords.any { it.isNotBlank() && message.contains(it, ignoreCase = true) } ||
        openAnnouncementMarkers.any { message.contains(it, ignoreCase = true) }

private fun hasMixedSenderAnnouncements(messages: List<String>, configuredOpenWords: List<String>): Boolean =
    messages.mapNotNull { message -> SourceTriggerPolicy.senderFromBody(message)?.let { it to message } }
        .groupBy({ it.first }, { it.second })
        .values.any { senderMessages ->
            val openMessages = senderMessages.filter {
                looksLikeOpenAnnouncement(it, configuredOpenWords) && !looksLikeNonOpenAnnouncement(it)
            }
            val nonOpenMessages = senderMessages.filter {
                looksLikeNonOpenAnnouncement(it) && !looksLikeOpenAnnouncement(it, configuredOpenWords)
            }
            openMessages.isNotEmpty() && nonOpenMessages.isNotEmpty()
        }
