package com.campuseats.capture

import com.campuseats.parser.GroupBuyTimeParser
import java.time.LocalDate

/** 归一预订标识；线上团购另可用消息明示的接龙日期归场，不推算用餐日或餐段。 */
internal object BookingIdentityKey {

    fun forRelayDate(date: LocalDate): String = "接龙日期:$date"

    fun onlineRelay(text: String, receivedDay: LocalDate): String? =
        fromText(text) ?: GroupBuyTimeParser.onlineRelayDate(text, receivedDay)?.let(::forRelayDate)

    /** 从分享文本提取预订标识；无链接 / 口令 / 小程序 token 时返回 null。 */
    fun fromText(text: String?): String? {
        val candidate = ShareTextParser.parse(text.orEmpty()).firstOrNull() ?: return null
        val target = normalizeTarget(candidate.rawTarget) ?: return null
        return "${candidate.platform.name}:$target"
    }

    private fun normalizeTarget(rawTarget: String): String? {
        val target = rawTarget.trim().lowercase().replace(Regex("\\s+"), " ")
        return target.ifBlank { null }
    }
}
