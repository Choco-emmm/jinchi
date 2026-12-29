package com.campuseats.delivery

import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.GroupBuyActivity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class DeliveryWindow(val start: Long, val end: Long, val eta: Long?) {
    operator fun contains(time: Long) = time >= start && time < end
}

private const val TWO_HOURS = 7_200_000L
private val revisedTime = Regex("""(?<![0-9])([01]?[0-9]|2[0-3])[:：点时]([0-5][0-9])?(?![0-9])""")
private val postponement = Regex("""(?:延迟|推迟|晚到?|延后)\s*([0-9]{1,3})\s*分钟""")

internal fun GroupBuyActivity.deliveryWindow(events: List<DeliveryEvent>, zone: ZoneId): DeliveryWindow? {
    val original = pickupAtEpochMillis ?: deliveryEndEpochMillis
    val day = mealDateEpochDay?.let { LocalDate.ofEpochDay(it) }
        ?: (original ?: cutoffAtEpochMillis ?: openAtEpochMillis)?.let {
            Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
        } ?: return null
    val hours = when (mealSlot) {
        CampusMealSlot.BREAKFAST -> 5 to 10
        CampusMealSlot.LUNCH -> 10 to 13
        CampusMealSlot.DINNER -> 13 to 21
        else -> 0 to 24
    }
    val midnight = day.atStartOfDay(zone)
    fun at(hour: Int) = midnight.plusHours(hour.toLong()).toInstant().toEpochMilli()
    var eta = original
    for (event in events.sortedBy { it.recordedAtEpochMillis }) {
        if (event.stage != DeliveryStage.DELAYED) continue
        val body = event.detail.orEmpty()
        val time = revisedTime.findAll(body).lastOrNull()
        val minutes = postponement.find(body)?.groupValues?.get(1)?.toLong()
        val revised = when {
            time != null -> {
                val hour = time.groupValues[1].toInt()
                val evening = mealSlot == CampusMealSlot.DINNER && hour in 1..11
                at(if (evening) hour + 12 else hour) + (time.groupValues[2].toLongOrNull() ?: 0L) * 60_000L
            }
            minutes != null -> (original ?: event.recordedAtEpochMillis) + minutes * 60_000L
            else -> continue
        }
        if (revised > (eta ?: event.recordedAtEpochMillis)) eta = revised
    }
    return DeliveryWindow(
        deliveryStartEpochMillis ?: original?.minus(TWO_HOURS) ?: at(hours.first),
        eta?.let { minOf(it + TWO_HOURS, at(hours.second)) } ?: at(hours.second),
        eta,
    )
}
