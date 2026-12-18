package com.campuseats.storage

import java.time.Instant
import java.time.ZoneId

/** 旧库不含完整通知：只标出同批、同来源、同一配送星期却出现多个日期的矛盾，不删行或迁移订单。 */
internal object OnlineSessionEvidence {
    private val window = Regex("""(?:每次)?开团后(\d{1,3})(小时|天)(?:截单|截团|停止接龙)[。！]?""")
    private val fulfillment = Regex("""(?:周|星期)[一二三四五六日天]\s*(?:配送|自提|取餐|发货)""")
    private val weekday = Regex("(?:周|星期)([一二三四五六日天])")

    internal fun duration(note: String?): Long? {
        val match = window.matchEntire(note.orEmpty().filterNot(Char::isWhitespace)) ?: return null
        val hours = match.groupValues[1].toLong() * if (match.groupValues[2] == "天") 24 else 1
        return hours.takeIf { it in 1..720 }?.times(3_600_000L)
    }

    fun project(
        rows: List<GroupBuyActivity>,
        notes: Map<String, String?>,
        zone: ZoneId,
        continuations: Map<String, Long> = emptyMap(),
    ): List<GroupBuyActivity> {
        val conflicts = mutableSetOf<String>()
        rows.filter { it.timeSource != TimeSource.MANUAL && it.summary.isNotBlank() && it.bookingKey == null }
            .groupBy { Triple(it.merchantId, it.channelEntryId, it.summary.trim()) }.values.forEach { group ->
                if (group.size < 2 || !fulfillment.containsMatchIn(group.first().summary)) return@forEach
                val day = weekday.findAll(group.first().summary).map { it.groupValues[1] }.distinct().singleOrNull() ?: return@forEach
                val expected = "一二三四五六日".indexOf(day.replace('天', '日')) + 1
                val dated = group.mapNotNull { row ->
                    val date = row.mealDateEpochDay?.let(java.time.LocalDate::ofEpochDay)
                        ?: (row.deliveryStartEpochMillis ?: row.pickupAtEpochMillis)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                        ?: return@mapNotNull null
                    row to date
                }
                for ((row, date) in dated) {
                    if (row.manuallyEdited || !row.acceptsReminders || row.followed || row.disposition != GroupBuyDisposition.PENDING) continue
                    val burst = dated.filter { it.first.activityMode == row.activityMode &&
                        kotlin.math.abs(it.first.createdAtEpochMillis - row.createdAtEpochMillis) < 1000 }
                    if (burst.map { it.second }.distinct().size < 2 || burst.all { it.second.dayOfWeek.value == expected }) continue
                    val received = Instant.ofEpochMilli(row.createdAtEpochMillis).atZone(zone).toLocalDate()
                    val supported = received.plusDays(((expected - received.dayOfWeek.value + 7) % 7).toLong())
                    if (date != supported || burst.count { it.second == supported } != 1) conflicts += row.id
                }
            }
        return rows.map { row ->
            if (row.id !in conflicts && row.activityMode != GroupBuyActivityMode.ONLINE_GROUP_BUY) row else row.copy(
                onlineWindowMillis = duration(notes[row.merchantId]).takeIf { row.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY },
                continuedAtEpochMillis = continuations[row.id],
                conflictingRelayEvidence = row.id in conflicts,
            )
        }
    }
}
