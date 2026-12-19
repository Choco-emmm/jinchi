package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PurchaseAllocationTest {
    @Test
    fun subtotalUsesOriginalPurchaseQuantityWhenOnlyOneItemIsStored() {
        val row = PantryImportRow(
            name = "吐司", quantityText = "1", unit = "条", priceText = "16.00",
            storageType = PantryStorageType.FREEZER, purchasedText = "2", priceIsTotal = true,
        )
        val draft = buildPantryImportDrafts(null, listOf(row)).first.single()
        assertThat(draft.quantity).isEqualTo(1)
        assertThat(draft.referencePriceCents).isEqualTo(800L)
        val edited = row.copy(priceText = "7.50", priceIsTotal = false)
        assertThat(buildPantryImportDrafts(null, listOf(edited)).first.single().referencePriceCents).isEqualTo(750L)
        assertThat(buildPantryImportDrafts(null, listOf(row.copy(purchasedText = "0"))).first).isEmpty()
        assertThat(buildPantryImportDrafts(null, listOf(row.copy(priceText = "-1"))).first).isEmpty()
    }

    @Test
    fun totalPriceModeSyncsPurchasedUpWhenQuantityGrowsAndKeepsLargerOriginalWhenShrinking() {
        val row = PantryImportRow(
            name = "芝麻庞多米", quantityText = "1", unit = "份", priceText = "25.00",
            storageType = PantryStorageType.FREEZER, purchasedText = "1", priceIsTotal = true,
        )
        val grown = row.withQuantityText("4")
        assertThat(grown.quantityText).isEqualTo("4")
        assertThat(grown.purchasedText).isEqualTo("4")
        val draft = buildPantryImportDrafts(null, listOf(grown)).first.single()
        assertThat(draft.quantity).isEqualTo(4)
        assertThat(draft.purchasedQuantity).isEqualTo(4)
        assertThat(draft.allocatedPaidCents).isEqualTo(2500L)
        assertThat(draft.referencePriceCents).isEqualTo(625L)

        val shrunk = grown.withQuantityText("2")
        assertThat(shrunk.quantityText).isEqualTo("2")
        assertThat(shrunk.purchasedText).isEqualTo("4")
        assertThat(buildPantryImportDrafts(null, listOf(shrunk)).first.single().referencePriceCents).isEqualTo(625L)

        val unitPriceMode = row.copy(priceIsTotal = false)
        assertThat(unitPriceMode.withQuantityText("4").purchasedText).isEqualTo("1")
    }

    @Test
    fun wholeOrderDiscountUsesOriginalLineTotalsAndPurchasedCount() {
        val lines = listOf(PurchaseLine(2, 2000), PurchaseLine(1, 1500), PurchaseLine(1, 1500))
        val split = requireNotNull(allocatePurchase(lines, 4000))
        assertThat(split.map { it.paidCents }).containsExactly(1600L, 1200L, 1200L).inOrder()
        assertThat(split.first().unitCents).isEqualTo(800L)
    }

    @Test
    fun unknownPriceNeedsExplicitPerPieceConsentAndKnownZeroIsNotUnknown() {
        val unknown = listOf(PurchaseLine(2, null), PurchaseLine(1, null))
        assertThat(allocatePurchase(unknown, 1000)).isNull()
        val split = requireNotNull(allocatePurchase(unknown, 1000, byPiece = true))
        assertThat(split.map { it.paidCents }).containsExactly(667L, 333L).inOrder()
        assertThat(split.first().unitCents).isEqualTo(334L)
        val zero = requireNotNull(allocatePurchase(listOf(PurchaseLine(1, 0), PurchaseLine(1, 100)), 99))
        assertThat(zero.map { it.paidCents }).containsExactly(0L, 99L).inOrder()
    }

    @Test
    fun equalRemaindersUseStableRowOrderWithoutOverflow() {
        val split = requireNotNull(allocatePurchase(List(3) { PurchaseLine(1, Long.MAX_VALUE) }, 101))
        assertThat(split.map { it.paidCents }).containsExactly(34L, 34L, 33L).inOrder()
        assertThat(split.sumOf { it.paidCents }).isEqualTo(101L)
    }
}
