package com.campuseats.ui.components

internal object FoodArtTags {
    const val CANCEL = "cancel_food_art"
    const val STORE = "food_art_store"
    fun image(key: String) = "food_art_$key"
    fun chosen(key: String?) = "chosen_${key ?: "auto"}"
    fun preview(key: String) = "preview_$key"
    fun pick(key: String) = "pick_$key"
    fun ledgerPhoto(recordId: String) = "ledger_photo_$recordId"
    fun quantity(batchId: String) = "pantry_quantity_$batchId"
    fun merchant(batchId: String) = "pantry_merchant_$batchId"
}
