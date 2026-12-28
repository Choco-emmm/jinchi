package com.campuseats.ui.meal

import com.campuseats.storage.MealLine
import com.campuseats.storage.MealRecordDraft
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MealListActionTest {
    private val names = mapOf("shop" to "米粉店")
    private val meal = MealRecordDraft(
        merchantId = "shop", paidPriceCents = 300, photoPaths = listOf("私人照片"),
        reviewNote = "整餐评价", items = listOf(MealLine("拌粉", menuItemId = "menu", reviewNote = "私人评价")),
    )

    @Test fun shortcutCarriesOnlyPublicItemIdentity() {
        val item = checkNotNull(meal.listEntry(names))
        assertThat(item.name).isEqualTo("拌粉")
        assertThat(item.recommendationId).isEqualTo("menu")
        assertThat(item.merchantName).isEqualTo("米粉店")
        assertThat(item.reason).isEmpty()
        assertThat(item.priceText).isEmpty()
        assertThat(item.toString()).doesNotContain("私人")
    }

    @Test fun multipleDishesDoNotSelectAnArbitraryDish() {
        val multi = meal.copy(items = meal.items + MealLine("鸡蛋"))
        assertThat(multi.listEntry(names)?.name).isEqualTo("米粉店")
        assertThat(multi.listEntry(emptyMap())).isNull()
        assertThat(meal.copy(gifted = true).listEntry(names)).isNull()
    }
}
