package com.campuseats.foodart

import org.junit.Assert.assertEquals
import org.junit.Test

class FoodArtChoicesTest {
    @Test
    fun manualKeyDoesNotEraseSpecOrJoinAdjacentMenuLines() {
        val spec = FoodArtInput(item = "111", recognizedSpec = "吐司", itemChoice = "food_g02_bowl")
        assertEquals("吐司", resolveFoodArt(spec).type)
        val item = FoodArtInput(item = "蓝莓贝果", merchantId = "m")
        val choices = FoodArtChoices(listOf(FoodArtChoice(requireNotNull(item.artTarget()), "food_g02_bowl")))
        assertEquals(FoodArtSource.FALLBACK, choices.resolve(FoodArtInput(merchantId = "m", dish = "蓝莓\n贝果")).source)
    }

    @Test
    fun fullNameAndMerchantScopeChoicesWithoutChangingTypeOrCurrentDish() {
        val item = FoodArtInput(item = "Ａ 蓝莓贝果", merchantId = "a")
        val shop = FoodArtInput(merchantId = "a", merchantView = true, merchant = "吐司")
        val choices = FoodArtChoices(listOf(
            FoodArtChoice(requireNotNull(item.artTarget()), "food_g02_bowl"),
            FoodArtChoice(requireNotNull(shop.artTarget()), "food_b05_ciabatta"),
        ))
        assertEquals(FoodArt("贝果", "food_g02_bowl", FoodArtSource.ITEM_CHOICE), choices.resolve(item.copy(item = "a蓝莓贝果")))
        assertEquals(FoodArtSource.ITEM, choices.resolve(item.copy(merchantId = "b")).source)
        assertEquals(FoodArtSource.ITEM, choices.resolve(item.copy(item = "A红豆贝果")).source)
        assertEquals(FoodArtSource.MERCHANT_CHOICE, choices.resolve(shop).source)
        assertEquals(FoodArtSource.DISH, choices.resolve(FoodArtInput(merchantId = "a", dish = "吐司")).source)
        assertEquals(FoodArtSource.FALLBACK, choices.resolve(item.copy(item = "111")).source)
        val spec = item.copy(item = "111", recognizedSpec = "吐司")
        val corrected = FoodArtChoices(listOf(FoodArtChoice(requireNotNull(spec.artTarget()), "food_g02_bowl")))
        assertEquals("吐司", corrected.resolve(spec).type)
        val apple = spec.copy(recognizedSpec = "青苹果米堡")
        val fruit = FoodArtChoices(listOf(FoodArtChoice(requireNotNull(apple.artTarget()), "food_g02_bowl")))
        assertEquals("food_g02_bowl", fruit.selection(apple.copy(recognizedSpec = "青苹果 米堡")))
        assertEquals(null, fruit.selection(apple.copy(recognizedSpec = "芒果米堡")))
        assertEquals(null, fruit.selection(apple.copy(recognizedSpec = null)))
    }
}
