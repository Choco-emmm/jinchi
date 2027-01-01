package com.campuseats.storage

/** 逐项场所优先。无场所的其他商家、独立囤货不继承整餐地点。 */
internal fun MealRecord.locationOf(line: MealLine): String? =
    line.placeId ?: placeId.takeIf {
        sourceOf(line) == merchantId && (line.merchantNameSnapshot == null || line.merchantId != null) &&
            line.consumeId == null && line.pantryBatchId == null
    }

/** 仅用于场所阅读。跨地点只保留当地明细，不能把整餐实付及评价重复归给每家店。 */
internal fun MealRecord.forPlaceScope(placeIds: Set<String>, merchantIds: Set<String> = emptySet()): MealRecord? {
    fun matches(place: String?, merchant: String?) =
        if (place != null) place in placeIds else merchant in merchantIds
    if (items.isEmpty()) return takeIf { matches(placeId, merchantId) }
    val local = items.filter { matches(locationOf(it), sourceOf(it)) }
    if (local.isEmpty()) return null
    val full = local.size == items.size
    val seller = local.map(::sourceOf).distinct().singleOrNull()
    val location = local.map(::locationOf).distinct().singleOrNull()
    val lines = local.map { it.copy(merchantId = sourceOf(it), placeId = locationOf(it)) }
    return copy(
        items = lines, itemNames = lines.map { it.name }.distinct(),
        merchantId = seller, placeId = location,
        merchantNameSnapshot = if (seller == merchantId) merchantNameSnapshot else lines.firstOrNull()?.merchantNameSnapshot,
        stall = lines.map { it.stall }.distinct().singleOrNull() ?: stall.takeIf { location != null && location == placeId },
        paidPriceCents = if (full) paidPriceCents else lines.mapNotNull { it.paidPriceCents }.takeIf { it.isNotEmpty() }?.sum(),
        sentiment = sentiment.takeIf { full }, reviewNote = reviewNote.takeIf { full },
        couponNote = couponNote.takeIf { full }, channelEntryId = channelEntryId.takeIf { full && seller == merchantId },
    )
}

internal fun Place.mealLabel(parent: Place?) = listOfNotNull(
    school ?: parent?.school, campus ?: parent?.campus, parent?.name, floor,
    stallNumber?.let { "${it}号" }, name,
).filter { it.isNotBlank() }.distinct().joinToString(" · ")
