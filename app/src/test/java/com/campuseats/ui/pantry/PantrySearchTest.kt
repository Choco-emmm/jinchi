package com.campuseats.ui.pantry

import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PantrySearchTest {

    private val bakery = PantryMerchantSearchInfo(
        name = "山谷面包房",
        aliases = listOf("旧名麦香坊", "Valley Bakery"),
    )
    private val merchants = mapOf("bakery" to bakery)
    private val bakeryItem = pantryItem("bakery-item", "原味贝果", merchantId = "bakery")
    private val privateItem = pantryItem(
        id = "private-item",
        name = "核桃",
        sourceLabel = "老家寄的",
    )
    private val unrelatedItem = pantryItem("unrelated-item", "燕麦", merchantId = "other")

    @Test
    fun filtersByItemMerchantAliasAndPrivateSource() {
        val items = listOf(bakeryItem, privateItem, unrelatedItem)

        assertThat(filterPantryItems(items, "贝果", merchants)).containsExactly(bakeryItem)
        assertThat(filterPantryItems(items, "山谷面包房", merchants)).containsExactly(bakeryItem)
        assertThat(filterPantryItems(items, "麦香坊", merchants)).containsExactly(bakeryItem)
        assertThat(filterPantryItems(items, "老家寄的", merchants)).containsExactly(privateItem)
        assertThat(filterPantryItems(items, "私人来源", merchants)).containsExactly(privateItem)
    }

    @Test
    fun trimsQueryIgnoresCaseAndReturnsEachMatchingBatchOnce() {
        val sameBatch = bakeryItem.copy(itemName = "Valley Bakery 贝果")

        assertThat(filterPantryItems(listOf(sameBatch), "  valley ", merchants))
            .containsExactly(sameBatch)
    }

    @Test
    fun blankAndUnmatchedQueriesPreserveExpectedLists() {
        val items = listOf(bakeryItem, privateItem)

        assertThat(filterPantryItems(items, "  ", merchants)).containsExactlyElementsIn(items).inOrder()
        assertThat(filterPantryItems(items, "不存在", merchants)).isEmpty()
    }

    private fun pantryItem(
        id: String,
        name: String,
        merchantId: String? = null,
        sourceLabel: String? = null,
    ) = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = name,
        quantity = 1,
        unit = "份",
        storageType = PantryStorageType.FRIDGE,
        producedOnEpochDay = null,
        expiresOnEpochDay = null,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )
}
