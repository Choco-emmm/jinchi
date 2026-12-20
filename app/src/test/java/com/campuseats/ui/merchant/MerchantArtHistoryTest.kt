package com.campuseats.ui.merchant

import com.campuseats.foodart.FoodArtSource
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.resolveFoodArt
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.testutil.TestFixtures
import org.junit.Assert.assertEquals
import org.junit.Test

class MerchantArtHistoryTest {
    @Test
    fun importedBatchesAndOrderVoteOnceAndUnknownMealsStayInDenominator() {
        val order = GroupBuyOrder(
            id = "order", activityId = "activity", items = listOf(GroupBuyOrderItem("蓝莓贝果", 5)),
            totalPaidCents = null, totalManuallyOverridden = false, shipDateEpochDay = null,
            courier = null, origin = null, createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
        )
        val batch = PantryItem(
            id = "one", merchantId = "shop", itemName = "蓝莓贝果", quantity = 2, unit = "个",
            storageType = PantryStorageType.FREEZER, producedOnEpochDay = null, expiresOnEpochDay = null,
            referencePriceCents = null, sourceOrderId = order.id, note = null, depletedAtEpochMillis = null,
            createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
        )
        val screenshot = List(3) {
            batch.copy(id = "row$it", sourceOrderId = null, sourceScreenshotHash = "a".repeat(64))
        }
        fun screenshotArt(rows: List<PantryItem>): FoodArtSource {
            val votes = merchantArtHistory(emptyMap(), emptyList(), rows, emptyList()).getValue("shop")
            return resolveFoodArt(FoodArtInput(merchantView = true, merchantId = "shop", history = votes)).source
        }
        assertEquals(FoodArtSource.FALLBACK, screenshotArt(screenshot))
        val independent = screenshot.mapIndexed { i, row -> row.copy(sourceScreenshotHash = "$i".repeat(64)) }
        assertEquals(FoodArtSource.HISTORY, screenshotArt(independent))

        fun input(vararg meals: String): FoodArtInput {
            val history = merchantArtHistory(
                mapOf("activity" to "shop"), listOf(order),
                listOf(batch, batch.copy(id = "two"), batch.copy(id = "three", sourceOrderId = null)),
                meals.mapIndexed { index, name ->
                    TestFixtures.mealRecord(id = "meal$index", merchantId = "shop", itemNames = listOf(name))
                } + TestFixtures.mealRecord(merchantId = "other", itemNames = listOf("贝果")),
            )
            return FoodArtInput(merchantId = "shop", merchantView = true, history = history.getValue("shop"))
        }
        assertEquals(listOf("蓝莓贝果", "蓝莓贝果"), input().history)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(input()).source)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(input("素贝", "111")).source)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(input("吐司", "吐司")).source)
        val dominant = input("素贝", "贝果", "111")
        assertEquals(FoodArtSource.HISTORY, resolveFoodArt(dominant).source)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(dominant.copy(merchantView = false)).source)
        assertEquals("吐司", resolveFoodArt(dominant.copy(merchantView = false, item = "厚切吐司")).type)
        val named = dominant.copy(merchant = "吐司工坊")
        assertEquals("food_b06_toast_thick_square", resolveFoodArt(named).id)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(named.copy(aliases = listOf("素贝"))).source)
        assertEquals(FoodArtSource.FALLBACK, resolveFoodArt(dominant.copy(merchant = "吐司与贝果")).source)
    }
}
