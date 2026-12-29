package com.campuseats.campus

import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.ListRecommendation

internal enum class HitKind(val label: String) { SHOP("商家"), PLACE("场所"), DISH("单品") }
internal data class ReadingHit(val work: CatalogWork, val kind: HitKind, val title: String, val key: String, val detail: String)

internal fun CatalogWork.isGroupList() = items.any { it.supplyMode == "CAMPUS_GROUP_MEAL" } ||
    listOf("团餐", "拼饭", "小饭桌").any { name.contains(it) }

internal fun CatalogWork.searchEntries(query: String): List<ReadingHit> = buildList {
    if (query.isBlank()) return@buildList
    val terms = DiscoveryTerms(query)
    val area = listOfNotNull(school, campus, region) + scopeTargets.orEmpty().flatMap { listOf(it.school, it.campus) }
    val byId = items.associateBy { it.id }
    for (shop in merchants) {
        val entry = byId[shop.id]
        val places = listOfNotNull(entry?.canteen, entry?.floor, entry?.stall)
        val fields = listOf(shop.name) + entry?.aliases.orEmpty() + places + area +
            listOfNotNull(entry?.ruleNote, entry?.publicIntro, "团餐".takeIf { entry?.supplyMode == "CAMPUS_GROUP_MEAL" })
        val key = "shop:" + shop.id
        val shopMatches = terms.matches(fields)
        if (shopMatches) {
            val kind = if (entry?.entryKind == ENTRY_KIND_PLACE) HitKind.PLACE else HitKind.SHOP
            add(ReadingHit(this@searchEntries, kind, shop.name, key, places.joinToString(" · ")))
        }
        val dish = entry?.recommendedDish ?: continue
        val dishFields = listOf(dish.name, dish.location, dish.reason)
        if ((!shopMatches || terms.matches(dishFields, dish.price, dish.mealPeriods)) &&
            terms.matches(fields + dishFields, dish.price, dish.mealPeriods)) {
            add(ReadingHit(this@searchEntries, HitKind.DISH, dish.name, key,
                listOf(shop.name, dish.price).filter { it.isNotBlank() }.joinToString(" · ")))
        }
    }
    for (rec in recommendations) {
        val fields = listOf(rec.name, rec.reason, rec.placeName)
        if (!terms.matches(fields + area + rec.merchantName, rec.priceText)) continue
        val kind = if (rec.kind == ListRecommendation.KIND_ITEM) HitKind.DISH else HitKind.PLACE
        if (kind == HitKind.DISH && terms.matches(listOf(rec.merchantName)) && !terms.matches(fields, rec.priceText)) continue
        add(ReadingHit(this@searchEntries, kind, rec.name, "rec:" + rec.id,
            listOf(rec.merchantName, rec.placeName, rec.priceText).filter { it.isNotBlank() }.joinToString(" · ")))
    }
}

internal fun CatalogWork.matchesTitle(query: String): Boolean =
    DiscoveryTerms(query).matches(listOf(name, author, note, school, campus, region.orEmpty()))

internal fun CatalogEntry.readingRules(location: SavedHomeLocation): List<String> {
    val campus = (location as? SavedHomeLocation.Campus)?.selection
    val rules = if (campus?.campus.isNullOrBlank()) campusDeliveryRules else campusDeliveryRules.filter {
        it.key == CampusDeliveryKey.of(campus!!.school, campus.campus.orEmpty())
    }
    return buildList {
        if (campusDeliveryRules.isEmpty()) {
            addAll(bookingWindowRules.map { com.campuseats.storage.describeRule(it) })
            if (pickupPoints.isNotEmpty()) add("取餐 · " + pickupPoints.joinToString("、"))
        } else {
            rules.forEach { rule ->
                add(rule.displayLabel())
                if (rule.cutoffText.isNotBlank()) add(rule.cutoffText)
                addAll(rule.bookingWindowRules.map { com.campuseats.storage.describeRule(it) })
                if (rule.pickupPoints.isNotEmpty()) add("取餐 · " + rule.pickupPoints.joinToString("、"))
                if (rule.ruleNote.isNotBlank()) add(rule.ruleNote)
            }
        }
    }
}
