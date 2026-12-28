package com.campuseats.ui.lists

import com.campuseats.campus.containsFavorite
import com.campuseats.campus.privateListRecommendation
import com.campuseats.storage.MealRecord

/** 不在草稿里存用餐记录、照片、日期或评论引用，仅在编辑时用本机稳定标识查询。 */
internal sealed interface ReviewSubject {
    data class Merchant(val id: String) : ReviewSubject
    data class Item(val id: String) : ReviewSubject
    data class Place(val id: String) : ReviewSubject
}

internal data class ReviewExcerpt(val time: Long, val text: String)

internal fun List<MealRecord>.reviewsFor(subject: ReviewSubject?): List<ReviewExcerpt> {
    if (subject == null) return emptyList()
    return filterNot { it.gifted }.flatMap { record ->
        val notes = when (subject) {
            is ReviewSubject.Item -> record.items.filter { it.menuItemId == subject.id }.map { it.reviewNote }
            is ReviewSubject.Merchant -> listOfNotNull(record.reviewNote.takeIf { record.merchantId == subject.id })
            is ReviewSubject.Place -> listOfNotNull(record.reviewNote.takeIf { record.placeId == subject.id })
        }
        notes.mapNotNull { note ->
            note?.trim()?.takeIf { it.isNotEmpty() }?.let {
                ReviewExcerpt(record.eatenAtEpochMillis ?: record.createdAtEpochMillis, it)
            }
        }
    }.sortedByDescending { it.time }
}

internal data class PersonalRow(
    val key: String,
    val title: String,
    val subtitle: String,
    val inDraft: Boolean,
    val checked: Boolean,
    val selection: AddRecommendationState.() -> AddRecommendationState,
)

internal fun AddRecommendationState.togglePersonal(row: PersonalRow): AddRecommendationState =
    if (row.inDraft) this else row.selection(this)

internal fun AddRecommendationState.visiblePersonalRows(): List<PersonalRow> {
    val merchantsById = catalog?.choices.orEmpty().associateBy { it.id }
    val itemsById = menuItems.associateBy { it.id }
    val placesById = places.associateBy { it.id }
    val rows = linkedMapOf<String, PersonalRow>()
    fun addLocal(type: String, id: String): Boolean {
        val key = "$type:$id"
        if (key in rows) return true
        rows[key] = when (type) {
            "merchant" -> {
                val shop = merchantsById[id] ?: return false
                PersonalRow(key, shop.merchant.name, "商家", isMerchantInDraft(shop), id in selectedMerchantIds) {
                    toggleMerchant(id)
                }
            }
            "place" -> {
                val place = placesById[id] ?: return false
                PersonalRow(key, place.name, parentCanteenName(place) ?: "场所", isPlaceInDraft(place), id in selectedPlaceIds) {
                    togglePlace(id)
                }
            }
            "item" -> {
                val item = itemsById[id] ?: return false
                val source = merchantNameFor(item).ifBlank { placeNameFor(item) }
                PersonalRow(key, item.name, listOf("单品", source).filter(String::isNotBlank).joinToString(" · "),
                    isMenuItemInDraft(item), id in selectedMenuItemIds) { toggleMenuItem(id) }
            }
            else -> return false
        }
        return true
    }
    when (activeSource) {
        AddRecommendationSource.FAVORITES -> favorites.forEach { saved ->
            if (saved.workId.startsWith("local:") && addLocal(saved.workId.removePrefix("local:"), saved.recommendationId)) {
                return@forEach
            }
            val rec = saved.privateListRecommendation()
            val key = "saved:${rec.id}"
            val existing = existingDraft.containsFavorite(saved)
            rows[key] = PersonalRow(key, saved.name, saved.workName, existing, rec.id in selectedFavoriteIds) {
                copy(selectedFavoriteIds = if (rec.id in selectedFavoriteIds) selectedFavoriteIds - rec.id else selectedFavoriteIds + rec.id)
            }
        }
        AddRecommendationSource.RECENT -> records.asSequence().filterNot { it.gifted }
            .sortedByDescending { it.eatenAtEpochMillis ?: it.createdAtEpochMillis }
            .forEach { meal ->
                meal.merchantId?.let { addLocal("merchant", it) }
                meal.placeId?.let { addLocal("place", it) }
                meal.items.forEach { line ->
                    line.merchantId?.let { addLocal("merchant", it) }
                    line.menuItemId?.let { addLocal("item", it) }
                }
            }
        else -> Unit
    }
    val query = searchQuery.trim()
    return rows.values.filter { it.title.contains(query, true) || it.subtitle.contains(query, true) }
}

internal fun AddRecommendationState.setPersonalSelection(selected: Boolean): AddRecommendationState =
    visiblePersonalRows().filter { !it.inDraft && it.checked != selected }
        .fold(this) { state, row -> state.togglePersonal(row) }
