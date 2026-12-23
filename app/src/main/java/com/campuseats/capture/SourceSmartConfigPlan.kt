package com.campuseats.capture

import com.campuseats.parser.OrderStatusKeywords
import com.campuseats.parser.ParseMode
import com.campuseats.parser.SourceTriggerPolicy
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import com.campuseats.storage.hasSameBusinessSemantics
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
    /** 近期小程序卡片 / 链接 / 图片开团消息未命中触发条件时建议新增的附件载体。 */
    val addTriggerAttachments: List<TriggerAttachmentKind> = emptyList(),
    /** 仅发开团通知且未命中触发条件时建议新增的发送人。 */
    val addTriggerSenders: List<String> = emptyList(),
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
            val changedFields = previous.singleOrNull()?.let { old -> changedBookingWindowFields(old, window) }.orEmpty()
            val suggestion = if (changedFields.isNotEmpty()) {
                changedFields.joinToString("；") { (label, before, after) -> "${window.slot.displayName}$label $before → $after" }
            } else window.describeRule() + " · " + window.repeat.describeRepeat(window.weekDays, window.monthDays)
            val reason = if (original == null) "根据近期通知推测，请核对后应用" else null
            add(SourceSmartConfigItem(window.id, "预订窗口", suggestion, original, reason))
        }
        sourceSuggestion?.let {
            add(SourceSmartConfigItem("source", "触发与解析方式", it.describe(), source.settings().describe(), it.reason))
        }
        addOpenKeywords.forEach { add(SourceSmartConfigItem("open:$it", "新增开团词", it)) }
        addBlockKeywords.forEach { add(SourceSmartConfigItem("block:$it", "新增屏蔽词", it)) }
        addTriggerAttachments.forEach {
            add(SourceSmartConfigItem("attach:${it.name}", "新增附件载体", it.displayName))
        }
        addTriggerSenders.forEach {
            add(SourceSmartConfigItem("sender:$it", "新增发送人", it))
        }
        ruleNote?.let {
            add(SourceSmartConfigItem("note", "发团规律说明", it, merchant.ruleNote?.takeIf(String::isNotBlank)))
        }
    }
}

private fun changedBookingWindowFields(
    old: BookingWindowRule,
    next: BookingWindowRule,
): List<Triple<String, String, String>> = buildList {
    if (old.openMinuteOfDay != next.openMinuteOfDay) add(Triple("开订", old.openMinuteOfDay.timeText(), next.openMinuteOfDay.timeText()))
    if (old.cutoffMinuteOfDay != next.cutoffMinuteOfDay) add(Triple("截单", old.cutoffMinuteOfDay.timeText(), next.cutoffMinuteOfDay.timeText()))
    if (old.pickupMinuteOfDay != next.pickupMinuteOfDay) add(Triple("取餐", old.pickupMinuteOfDay?.timeText() ?: "未设", next.pickupMinuteOfDay?.timeText() ?: "未设"))
    if (old.openDayOffset != next.openDayOffset) add(Triple("开订日期", "提前${old.openDayOffset}天", "提前${next.openDayOffset}天"))
    if (old.cutoffDayOffset != next.cutoffDayOffset) add(Triple("截单日期", "提前${old.cutoffDayOffset}天", "提前${next.cutoffDayOffset}天"))
    if (old.repeat != next.repeat || old.repeat == BookingRepeat.WEEKLY && old.weekDays.toSet() != next.weekDays.toSet() ||
        old.repeat == BookingRepeat.MONTHLY && old.monthDays.toSet() != next.monthDays.toSet()) {
        add(Triple("重复周期", old.repeat.describeRepeat(old.weekDays, old.monthDays), next.repeat.describeRepeat(next.weekDays, next.monthDays)))
    }
}

private fun Int.timeText(): String = "%02d:%02d".format(this / 60, this % 60)
private fun Int?.timeText(): String = this?.timeText() ?: "未设"
private fun BookingRepeat.describeRepeat(weekDays: List<Int>, monthDays: List<Int>): String = when (this) {
    BookingRepeat.DAILY -> "每天"
    BookingRepeat.WEEKLY -> "每周 ${weekDays.joinToString("、")}"
    BookingRepeat.MONTHLY -> "每月 ${monthDays.joinToString("、")}日"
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
    val repeat = if ("repeat" !in this) BookingRepeat.DAILY else
        BookingRepeat.entries.find { it.name == this["repeat"].text()?.uppercase() } ?: return null
    fun days(key: String, max: Int) = array(key).mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        .filter { it in 1..max }.distinct().sorted()
    val week = if (repeat == BookingRepeat.WEEKLY) days("weekDays", 7).ifEmpty { return null } else emptyList()
    val month = if (repeat == BookingRepeat.MONTHLY) days("monthDays", 31).ifEmpty { return null } else emptyList()
    return BookingWindowRule(
        repeat = repeat, weekDays = week, monthDays = month,
        id = UUID.randomUUID().toString(),
        slot = CampusMealSlot.fromName(this["slot"].text()?.uppercase()) ?: return null,
        openMinuteOfDay = number("openMinuteOfDay")?.takeIf { it in 0..1439 } ?: return null,
        cutoffMinuteOfDay = number("cutoffMinuteOfDay")?.takeIf { it in 0..1439 } ?: return null,
        pickupMinuteOfDay = pickup,
        openDayOffset = offset,
        cutoffDayOffset = cutoffOffset,
    ).takeIf { it.validatePickupAfterCutoff() == null }
}

private fun JsonObject.sourceSuggestion(currentParseMode: ParseMode): SourceSuggestion? {
    val trigger = TriggerMode.entries.find { it.name == this["triggerMode"].text()?.uppercase() } ?: return null
    val parse = when (this["parseMode"].text()?.uppercase()) {
        "LOCAL_ONLY" -> ParseMode.LOCAL_ONLY
        // 智能配置不能授予后台 AI 托管；若来源已是托管，保留托管而不是误降为智能增强。
        "AI_HOSTED" -> if (currentParseMode == ParseMode.AI_HOSTED) ParseMode.AI_HOSTED else ParseMode.AI_ENHANCED
        "AI_ENHANCED" -> ParseMode.AI_ENHANCED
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
        json.array("bookingWindows").mapNotNull { (it as? JsonObject)?.window() }
            .filter { proposed -> merchant.bookingWindowRules.count { it.slot == proposed.slot } <= 1 }
            .distinctBy { it.slot }
            .filterNot { proposed -> merchant.bookingWindowRules.any { it.hasSameBusinessSemantics(proposed) } }
    } else emptyList()
    val suggestionJson = json["sourceSuggestion"] as? JsonObject
    var suggestion = suggestionJson?.sourceSuggestion(source.parseMode)
    val hasLockedOperatingRules = !merchant.ruleNote.isNullOrBlank() || merchant.bookingWindowRules.isNotEmpty()
    if (hasLockedOperatingRules && source.parseMode.usesAi && suggestion?.parseMode == ParseMode.LOCAL_ONLY) {
        // Smart config supplements manually locked operating rules; it cannot downgrade an AI source.
        suggestion = null
    }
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
    val attachmentAdditions = suggestionJson?.attachmentAdditions(observedMessages, existing.open).orEmpty()
        .filterNot { it in source.triggerAttachments }
    val senderAdditions = suggestionJson?.senderAdditions(observedMessages, existing.open, source.triggerSenders).orEmpty()
    val safeBlockKeywords = json.keywords("addBlockKeywords", existing.block)
        .filterNot { word -> containsProtectedBookingSignal(word) || merchant.ruleNote.orEmpty().contains(word) ||
            (existing.open + existing.stop + openKeywords).any { it.contains(word) || word.contains(it) } }
    val supplementalRuleNote = json["ruleNote"].text().takeUnless { !merchant.ruleNote.isNullOrBlank() }
    return SourceSmartConfigPlan(
        merchant, source, windows, suggestion?.takeUnless { it.copy(reason = "") == source.settings() }, openKeywords,
        safeBlockKeywords, supplementalRuleNote, attachmentAdditions, senderAdditions,
    )
}

private fun JsonObject.attachmentAdditions(
    observedMessages: List<String>,
    configuredOpenWords: List<String>,
): List<TriggerAttachmentKind> {
    if (observedMessages.isEmpty() ||
        observedMessages.none { looksLikeOpenAnnouncement(it, configuredOpenWords) }
    ) return emptyList()
    val kinds = array("addTriggerAttachments").mapNotNull { element ->
        when ((element as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.uppercase()) {
            "MINI_PROGRAM", "MINIPROGRAM", "小程序", "小程序卡片" -> TriggerAttachmentKind.MINI_PROGRAM
            "LINK", "链接" -> TriggerAttachmentKind.LINK
            "IMAGE", "图片" -> TriggerAttachmentKind.IMAGE
            else -> null
        }
    }.distinct()
    return kinds.filter { kind -> observedMessages.any { kind in SourceTriggerPolicy.detectAttachments(it) } }
}

private fun JsonObject.senderAdditions(
    observedMessages: List<String>,
    configuredOpenWords: List<String>,
    existingSenders: List<String>,
): List<String> {
    val observedBySender = observedMessages.mapNotNull { message ->
        SourceTriggerPolicy.senderFromBody(message)?.let { it to message }
    }.groupBy({ it.first }, { it.second })
    return array("addTriggerSenders").mapNotNull { it.text() }
        .map { it.trim() }
        .filter { candidate ->
            candidate.length in 2..12 && candidate.none(Char::isWhitespace) &&
                existingSenders.none { it.equals(candidate, ignoreCase = true) } &&
                observedBySender.entries.any { (sender, messages) ->
                    sender.equals(candidate, ignoreCase = true) &&
                        messages.any { looksLikeOpenAnnouncement(it, configuredOpenWords) } &&
                        messages.none {
                            looksLikeNonOpenAnnouncement(it) && !looksLikeOpenAnnouncement(it, configuredOpenWords)
                        }
                }
        }
        .distinctBy { it.lowercase() }
}

/** Business status signals and delivery routing terms must never become whole-message noise filters, including via a crafted model result. */
internal fun containsProtectedBookingSignal(keyword: String): Boolean =
    listOf("停止接龙", "停止接单", "截单", "截团", "取消", "继续接单", "继续接龙", "重新开放", "开团", "开订", "预订", "停接", "接龙", "截止", "售罄", "开售", "接单")
        .any { keyword.contains(it, ignoreCase = true) } ||
        (OrderStatusKeywords.FULFILLMENT + OrderStatusKeywords.LOGISTICS + OrderStatusKeywords.ORDER_CONFIRMATION)
            .any { keyword.trim().equals(it, ignoreCase = true) }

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
