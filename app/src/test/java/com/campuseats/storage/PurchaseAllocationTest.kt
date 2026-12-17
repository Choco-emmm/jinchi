package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PurchaseAllocationTest {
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
