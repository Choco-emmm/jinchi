package com.campuseats.ui.pantry

import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryItem

/** The merchant fields that can be searched together with a pantry batch. */
internal data class PantryMerchantSearchInfo(
    val name: String,
    val aliases: List<String>,
)

/** Filters batches without changing their order, identity, or stored data. */
internal fun filterPantryItems(
    items: List<PantryItem>,
    query: String,
    merchants: Map<String, PantryMerchantSearchInfo>,
): List<PantryItem> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return items

    return items.filter { item ->
        val merchant = item.merchantId?.let(merchants::get)
        val searchableText = buildList {
            add(item.itemName)
            merchant?.let {
                add(it.name)
                addAll(it.aliases)
            }
            item.sourceLabel?.let(::add)
            if (item.merchantId == null) add(PRIVATE_SOURCE_FALLBACK)
        }
        searchableText.any { it.contains(normalizedQuery, ignoreCase = true) }
    }
}
