package com.campuseats.foodart

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class FoodArtTest {
    @Test
    fun recognizedSpecRespectsFullNameFlavorAndManualChoice() {
        val input = FoodArtInput(item = "青苹果", recognizedSpec = "青苹果米堡")
        assertEquals("food_b02_apple", resolveFoodArt(input).id)
        assertEquals("food_g01_plate", resolveFoodArt(input.copy(item = "芒果")).id)
        assertEquals("food_b06_whole", resolveFoodArt(input.copy(item = "全麦吐司")).id)
        assertEquals("food_b03_blueberry", resolveFoodArt(input.copy(itemChoice = "food_b03_blueberry")).id)
    }

    @Serializable
    private data class Case(val input: FoodArtInput, val expected: FoodArt)

    @Test
    fun launchExamplesResolveTypeKeyAndSource() {
        val snapshot = checkNotNull(javaClass.getResource("/food-art-cases.json")).readText()
        val cases = Json.decodeFromString<List<Case>>(snapshot)
        assertEquals(103, cases.size)
        for ((input, expected) in cases) {
            assertEquals(input.toString(), expected, resolveFoodArt(input))
        }
    }

    @Test
    fun multipleDishesCannotSupplyEachOthersFlavor() {
        val menu = FoodArtInput(dish = "抹茶布丁\n海盐卷")
        assertEquals(FoodArt(null, "food_g01_plate", FoodArtSource.FALLBACK), resolveFoodArt(menu))
        assertEquals(
            FoodArt("米堡", "food_b02_apple", FoodArtSource.ITEM),
            resolveFoodArt(menu.copy(item = "青苹果米堡", dish = "抹茶海盐卷")),
        )
    }
}
