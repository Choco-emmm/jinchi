package com.campuseats.foodart

import java.text.Normalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

/**
 * itemChoice 已由调用方按商家 ID 与规范化完整品名限定。dish 只接收目标场次明确单菜。
 * history 是同商家按履约去重后的独立品名，未知品名也占分母，仅用于商家代表图。
 */
@Serializable
data class FoodArtInput(
    val item: String = "",
    val dish: String = "",
    val merchant: String = "",
    val aliases: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val itemChoice: String? = null,
    val merchantChoice: String? = null,
    val merchantView: Boolean = false,
    val merchantId: String? = null,
    val recognizedSpec: String? = null,
    val pantryId: String? = null,
)

@Serializable
enum class FoodArtSource {
    @SerialName("item") ITEM,
    @SerialName("dish") DISH,
    @SerialName("merchant") MERCHANT,
    @SerialName("itemChoice") ITEM_CHOICE,
    @SerialName("merchantChoice") MERCHANT_CHOICE,
    @SerialName("recognizedSpec") RECOGNIZED_SPEC,
    @SerialName("fallback") FALLBACK,
    @SerialName("history") HISTORY,
}

@Serializable
data class FoodArt(val type: String?, val id: String, val source: FoodArtSource)

private const val PLATE = "food_g01_plate"
private val bases = foodPictures.values.filter { it.type != null && it.flavor == null }.associateBy { it.type }
private val variants = foodPictures.values.filter { it.flavor != null }.groupBy { it.type }
private val aliases = mapOf(
    "米面包" to listOf("素米", "素米面包"),
    "贝果" to listOf("素贝", "米贝果", "碱水米贝果", "bagel"),
    "馒头" to listOf("加心馒", "夹心馒", "米馒头"),
    "软欧" to listOf("软欧包"),
    "吐司" to listOf("吐司面包"),
    "海盐卷" to listOf("盐面包"),
    "麻糍" to listOf("麻糬"),
    "包子" to listOf("肉包", "菜包"),
    "烧卖" to listOf("烧麦"),
    "牛肉面" to listOf("牛肉拉面"),
    "馄饨" to listOf("云吞"),
    "番茄炒蛋盖饭" to listOf("番茄鸡蛋盖饭"),
    "芝士汉堡" to listOf("芝士牛肉汉堡"),
    "煎饼果子" to listOf("煎饼馃子"),
    "可颂" to listOf("牛角包"),
)
private val terms = foodPictures.values.mapNotNull { it.type }.distinct().flatMap { type ->
    (aliases[type].orEmpty() + type).map { it to type }
}.sortedByDescending { it.first.length }

fun normalizeFoodName(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase().filterNot { it.isWhitespace() }

private val mixed = Regex("[+、&/,;；]|双拼|套餐|拼盘|组合|混合装")
private val parentheticalNotes = Regex("\\([^)]*\\)|\\([^)]*$")
private val flavorModifiers = setOf("拿铁", "酸奶", "柠檬茶", "珍珠奶茶", "冰淇淋", "焦糖布丁", "草莓蛋糕", "沙拉", "白粥")

private fun coreName(name: String): String {
    val normalized = normalizeFoodName(name)
    return normalized.replace(parentheticalNotes, "").ifEmpty { normalized }
}

private fun identify(name: String): String? {
    // 先保留菜单行边界，避免规范化后把上一道菜的口味拼到下一道。
    if (name.trim().any { it == '\n' || it == '\r' }) return null
    val text = coreName(name)
    if (text.isEmpty() || mixed.containsMatchIn(text)) return null
    val matches = matchedTypes(text)
    if (matches.size == 1) return matches.single()
    if (matches.size > 1) {
        val trailing = terms.firstOrNull { (term, type) ->
            type in matches && type !in flavorModifiers && text.endsWith(term)
        }?.second
        if (trailing != null && matches.all { it == trailing || it in flavorModifiers }) {
            return trailing
        }
    }
    return null
}

private fun matchedTypes(normalized: String): Set<String> {
    var text = normalized
    if ("软欧" in text) text = text.replace("麻糍", "").replace("麻薯", "")
    val matches = mutableSetOf<String>()
    for ((term, type) in terms) {
        if (term !in text) continue
        matches.add(type)
        if (matches.size > 2) break
        text = text.replace(term, "")
    }
    return matches
}

private fun picture(type: String, name: String): String {
    val text = coreName(name).replace("乳酪", "奶酪").replace("加心", "夹心")
    val matches = variants[type].orEmpty().filter { it.flavor!! in text }
    val specific = matches.filterNot { it.flavor == "夹心" }.singleOrNull()
    return specific?.key ?: matches.find { it.flavor == "夹心" }?.key ?: bases[type]?.key ?: PLATE
}

fun resolveFoodArt(input: FoodArtInput): FoodArt = with(input) {
    val automatic = automaticFoodArt(input)
    when {
        !merchantView && (item.isNotBlank() || dish.isNotBlank()) &&
            itemChoice != null && itemChoice in foodPictures ->
            automatic.copy(id = itemChoice, source = FoodArtSource.ITEM_CHOICE)
        (merchantView || (item.isBlank() && dish.isBlank())) &&
            merchantChoice != null && merchantChoice in foodPictures ->
            automatic.copy(id = merchantChoice, source = FoodArtSource.MERCHANT_CHOICE)
        else -> automatic
    }
}

private fun automaticFoodArt(input: FoodArtInput): FoodArt = with(input) {
    if (!merchantView) {
        val type = identify(item)
        if (type != null) return FoodArt(type, picture(type, item), FoodArtSource.ITEM)
        identify(dish)?.let { return FoodArt(it, picture(it, dish), FoodArtSource.DISH) }
        // 仅补充编号或规格中的简称，不能覆盖冲突口味、组合或其他未知商品。
        recognizedSpec?.takeIf { spec ->
            val name = normalizeFoodName(item)
            name.isNotEmpty() && (name.all(Char::isDigit) || name in normalizeFoodName(spec))
        }?.let { spec ->
            identify(spec)?.let { return FoodArt(it, picture(it, spec), FoodArtSource.RECOGNIZED_SPEC) }
        }
    }
    val names = aliases + merchant
    // 同一店名内的多个主体也算冲突，不能当成名称未知再用历史覆盖。
    if (merchantView && names.any { matchedTypes(normalizeFoodName(it)).size > 1 }) {
        return FoodArt(null, PLATE, FoodArtSource.FALLBACK)
    }
    val named = names.mapNotNull(::identify).distinct()
    named.singleOrNull()?.let { return FoodArt(null, bases[it]?.key ?: PLATE, FoodArtSource.MERCHANT) }
    if (merchantView && named.isEmpty() && history.size >= 3) {
        val counts = history.mapNotNull(::identify).groupingBy { it }.eachCount()
        val dominant = counts.entries.find { it.value >= 3 && it.value >= history.size * 0.8 }
        bases[dominant?.key]?.let { return FoodArt(null, it.key, FoodArtSource.HISTORY) }
    }
    FoodArt(null, PLATE, FoodArtSource.FALLBACK)
}
