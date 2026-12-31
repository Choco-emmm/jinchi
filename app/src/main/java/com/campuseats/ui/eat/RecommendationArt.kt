package com.campuseats.ui.eat

import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.campuseats.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.FoodArtSource
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.LocalFoodArt
import com.campuseats.ui.components.foodArtInput

internal val Recommendation.currentMenu: String?
    get() = when {
        session != null -> session.summary
        profile.merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL -> null
        else -> profile.merchant.menuText
    }?.takeIf { it.isNotBlank() }

@Composable
internal fun RecommendationArt(
    card: Recommendation,
    modifier: Modifier,
    poster: Boolean = false,
) {
    val merchant = card.profile.merchant
    val pantry = card.pantryItem
    val menu = card.currentMenu
    val choices = LocalFoodArt.current
    val exact = pantry?.foodArtInput() ?: menu?.let { FoodArtInput(merchantId = merchant.id, dish = it) }
    val category = FoodArtInput(
        merchantId = merchant.id, merchant = merchant.name, aliases = merchant.aliases, merchantView = true,
    )
    val input = remember(choices, exact, category, poster, pantry != null, card.session != null) {
        when {
            exact != null && choices.resolve(exact).source != FoodArtSource.FALLBACK -> exact
            !poster || pantry != null || choices.resolve(category).source != FoodArtSource.FALLBACK -> category
            // A shop poster can use an illustrated specialty from the shop name.
            // Never split a live menu or infer which dish was ordered.
            else -> {
                val specialty = if (card.session == null) merchant.name.split('&', '＆', '、', '·')
                    .map { FoodArtInput(merchant = it.trim(), merchantView = true) }
                    .firstOrNull { choices.resolve(it).source != FoodArtSource.FALLBACK }
                else null
                specialty ?: posterCategoryArt(merchant.name, menu)
            }
        }
    }
    if (poster && pantry == null && choices.resolve(input).source == FoodArtSource.FALLBACK) {
        Image(painterResource(R.drawable.jubao_pick), contentDescription = null, modifier = modifier)
    } else {
        FoodArtImage(input, modifier)
    }
}

// 只为缺图时的插画选同类基础图，不关联商家 ID，不把插画名写回菜单或用户选图。
internal fun posterCategoryArt(merchantName: String, menu: String?): FoodArtInput {
    val type = menu?.let(::posterCategory) ?: posterCategory(merchantName)
    return FoodArtInput(dish = type.orEmpty())
}

private val mixedMenu = Regex("[+、&/,，;；\\n\\r]|双拼|拼盘|组合|混合装")
private val posterCategories = listOf(
    "鸡腿饭" to "照烧鸡腿饭", "烤鸡饭" to "照烧鸡腿饭",
    "糯米饭" to "白米饭", "炒饭" to "蛋炒饭",
    "饺子" to "水饺", "意面" to "意大利面", "米线" to "汤米线",
    "汉堡" to "芝士汉堡", "鸡腿堡" to "芝士汉堡",
)

private fun posterCategory(name: String): String? {
    if (mixedMenu.containsMatchIn(name.trim())) return null
    val matches = posterCategories.filter { it.first in name }.map { it.second }.distinct()
    if (matches.isNotEmpty()) return matches.singleOrNull()
    return if ("鸡腿" in name || "炸鸡" in name) "炸鸡腿" else null
}
