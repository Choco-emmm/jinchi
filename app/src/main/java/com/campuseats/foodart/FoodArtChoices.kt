package com.campuseats.foodart

import kotlinx.serialization.Serializable

/**
 * 空品名只用于商家代表图。私人来源使用批次 ID，绝不以来源说明匹配。
 * 同一编号可对应多种口味，旧选图缺规格时只匹配同样无规格的商品。
 */
@Serializable
data class FoodArtTarget(
    val merchantId: String?,
    val fullName: String = "",
    val pantryId: String? = null,
    val recognizedSpec: String? = null,
)

@Serializable
data class FoodArtChoice(val target: FoodArtTarget, val pictureKey: String)

fun FoodArtInput.artTarget(): FoodArtTarget? {
    val shop = merchantId?.takeIf(String::isNotBlank)
    if (merchantView) return shop?.let { FoodArtTarget(it) }
    if (item.isBlank() && dish.trim().any { it == '\n' || it == '\r' }) return null
    val name = normalizeFoodName(item.ifBlank { dish })
    if (name.isBlank()) return null
    val spec = recognizedSpec?.let(::normalizeFoodName)?.takeIf { it.isNotBlank() && it != name }
    if (shop != null) return FoodArtTarget(shop, name, recognizedSpec = spec)
    return pantryId?.takeIf(String::isNotBlank)?.let { FoodArtTarget(null, name, it, spec) }
}

class FoodArtChoices(values: List<FoodArtChoice>) {
    private val pictures = values.associate { it.target to it.pictureKey }

    fun selection(input: FoodArtInput): String? =
        input.artTarget()?.let { pictures[it] }?.takeIf { it in foodPictures }

    fun resolve(input: FoodArtInput): FoodArt {
        val key = selection(input) ?: return resolveFoodArt(input)
        return resolveFoodArt(
            if (input.merchantView) input.copy(merchantChoice = key) else input.copy(itemChoice = key),
        )
    }
}
