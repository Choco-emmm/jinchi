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
        assertEquals("fallback", choices.resolve(FoodArtInput(merchantId = "m", dish = "蓝莓\n贝果")).source)
    }

    @Test
    fun fullNameAndMerchantScopeChoicesWithoutChangingTypeOrCurrentDish() {
        val item = FoodArtInput(item = "Ａ 蓝莓贝果", merchantId = "a")
        val shop = FoodArtInput(merchantId = "a", merchantView = true, merchant = "吐司")
        val choices = FoodArtChoices(listOf(
            FoodArtChoice(requireNotNull(item.artTarget()), "food_g02_bowl"),
            FoodArtChoice(requireNotNull(shop.artTarget()), "food_b05_ciabatta"),
        ))
        assertEquals(FoodArt("贝果", "food_g02_bowl", "itemChoice"), choices.resolve(item.copy(item = "a蓝莓贝果")))
        assertEquals("item", choices.resolve(item.copy(merchantId = "b")).source)
        assertEquals("item", choices.resolve(item.copy(item = "A红豆贝果")).source)
        assertEquals("merchantChoice", choices.resolve(shop).source)
        assertEquals("dish", choices.resolve(FoodArtInput(merchantId = "a", dish = "吐司")).source)
        assertEquals("fallback", choices.resolve(item.copy(item = "111")).source)
        val spec = item.copy(item = "111", recognizedSpec = "吐司")
        val corrected = FoodArtChoices(listOf(FoodArtChoice(requireNotNull(spec.artTarget()), "food_g02_bowl")))
        assertEquals("吐司", corrected.resolve(spec).type)
    }
}
