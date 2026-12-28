package com.campuseats.ui.eat

import com.campuseats.recommend.Recommendation
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.PantryFreshness
import java.time.Instant
import java.time.ZoneId

private const val DAY_MILLIS = 86_400_000L

internal fun Recommendation.flipFactReason(nowEpochMillis: Long, zone: ZoneId): String? {
    val timed = nowEpochMillis != Long.MIN_VALUE
    val cutoff = session?.cutoff ?: urgentCutoffAtEpochMillis
    if (timed && cutoff != null && cutoff > nowEpochMillis &&
        cutoff - nowEpochMillis in 1L..GroupBuyRepository.URGENT_WINDOW_MILLIS
    ) return "临近截单"

    if (recentGoodCount > 0) return "历史好评 · ${recentGoodCount} 次"
    val last = lastEatenAtEpochMillis
    if (timed && last != null && last < nowEpochMillis && nowEpochMillis - last >= 14 * DAY_MILLIS) {
        return "久未光顾 · 已有 ${(nowEpochMillis - last) / DAY_MILLIS} 天"
    }

    val stock = pantryItem ?: return null
    if (!timed || stock.isDepleted) return null
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zone).toLocalDate().toEpochDay()
    return "临期囤货".takeIf { stock.freshness(today.toInt()) == PantryFreshness.EXPIRING }
}
