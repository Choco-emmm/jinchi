package com.campuseats.recommend

import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.PantryItem
import com.campuseats.storage.expiryRelativeLabel
import java.time.ZoneId

internal data class JubaoAdvice(val id: String, val message: String)

internal fun jubaoProactiveAdvice(
    stock: List<PantryItem>,
    activities: List<GroupBuyActivity>,
    favorites: Set<String>,
    merchantNames: Map<String, String>,
    pickups: List<GroupBuyActivity>,
    pointName: (String?) -> String?,
    now: Long,
    zone: ZoneId,
    today: Long,
    dismissed: Set<String>,
): JubaoAdvice? {
    val item = stock.filter {
        val days = it.expiresOnEpochDay?.toLong()?.minus(today) ?: return@filter false
        !it.isDepleted && it.id.isNotBlank() && it.itemName.isNotBlank() &&
            days in 0L..it.reminderDaysBefore.toLong() && "stock:${it.id}" !in dismissed
    }.minWithOrNull(compareBy({ it.expiresOnEpochDay }, { it.id }))
    if (item != null) {
        val expiry = expiryRelativeLabel(item.daysUntilExpiry(today.toInt()))
        return JubaoAdvice("stock:${item.id}", "${item.itemName}${expiry}，这顿可以先吃它")
    }

    // 同一场开团只提示一次，即使它同时符合收藏和顺路两种理由。
    val available = activities.filter {
        it.id.isNotBlank() && "group:${it.id}" !in dismissed &&
            !merchantNames[it.merchantId].isNullOrBlank() &&
            !it.isClosed && it.disposition != GroupBuyDisposition.JOINED &&
            (it.cutoffAtEpochMillis == null || it.cutoffAtEpochMillis > now) &&
            (it.pickupAtEpochMillis == null || it.pickupAtEpochMillis > now) &&
            (HomeGroupSummary.isHomeBookable(it, now, zone) ||
                HomeGroupSummary.isHomeOnlineOverview(it, now, zone))
    }.sortedWith(compareBy({ it.cutoffAtEpochMillis ?: Long.MAX_VALUE }, { it.id }))
    available.firstOrNull { it.merchantId in favorites }?.let {
        return JubaoAdvice("group:${it.id}", "你收藏的${merchantNames.getValue(it.merchantId)}正在开团，现在可订")
    }

    // 只认本人实选点，不能把提供列表的第一项或原文当作已选地点。
    for (offer in available) {
        if (!HomeGroupSummary.isHomeBookable(offer, now, zone)) continue
        val day = HomeGroupSummary.displayMealDate(offer, zone)?.toEpochDay() ?: continue
        if (day < today || offer.mealSlot == null) continue
        for (pickup in pickups) {
            if (!HomeGroupSummary.isPendingCampusPickup(pickup) || pickup.id == offer.id ||
                pickup.mealSlot != offer.mealSlot ||
                HomeGroupSummary.displayMealDate(pickup, zone)?.toEpochDay() != day
            ) continue
            val point = pickup.actualPickupPointId?.takeIf { it.isNotBlank() } ?: continue
            if (pickup.offeredPickupPointIds.isNotEmpty() && point !in pickup.offeredPickupPointIds) continue
            if (point !in offer.offeredPickupPointIds) continue
            val name = pointName(point)?.takeIf { it.isNotBlank() } ?: continue
            val shop = merchantNames.getValue(offer.merchantId)
            return JubaoAdvice("group:${offer.id}", "${shop}现在可订，也能在${name}顺路取餐")
        }
    }
    return null
}
