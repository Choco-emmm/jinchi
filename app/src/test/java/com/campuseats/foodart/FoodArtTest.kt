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

    @Test
    fun subeiBagelsWithParentheticalNotesOrDrinkFlavorsResolveToBagel() {
        val cases = listOf(
            "海苔洋葱素贝" to "food_b03_bagel_plain",
            "全麦黑芝麻素贝" to "food_b03_sesame",
            "桑葚肉桂无花果素贝（生重100+20）" to "food_b03_bagel_plain",
            "玫瑰紫米贝果(易空包、少量馅料)" to "food_b03_bagel_plain",
            "粉红胡椒草莓白玉兰碱水米贝果（粉红胡椒属漆树科，部分对…" to "food_b03_bagel_plain",
            "桂花拿铁素贝果" to "food_b03_bagel_plain",
            "蓝莓酸奶贝果" to "food_b03_blueberry",
        )
        for ((item, expectedId) in cases) {
            assertEquals(item, FoodArt("贝果", expectedId, FoodArtSource.ITEM), resolveFoodArt(FoodArtInput(item = item)))
        }
        assertEquals(
            FoodArt(null, "food_g01_plate", FoodArtSource.FALLBACK),
            resolveFoodArt(FoodArtInput(item = "贝果+吐司")),
        )
    }
}
