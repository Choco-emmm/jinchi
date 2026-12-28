package com.campuseats.ui.eat

import com.campuseats.recommend.Recommendation
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.testutil.TestFixtures.merchantProfile
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal fun posterStock() = PantryItem(
    id = "batch", merchantId = null, itemName = "苹果", quantity = 2, unit = "个",
    storageType = PantryStorageType.FRIDGE, producedOnEpochDay = null,
    expiresOnEpochDay = 101, reminderDaysBefore = 1, referencePriceCents = null,
    sourceOrderId = null, note = null, depletedAtEpochMillis = null,
    createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
)

class FlipFactReasonTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private val empty = Recommendation(merchantProfile(), 1.0, emptyList(), null, null, 0, null)

    private fun Recommendation.fact() = flipFactReason(now, ZoneOffset.UTC)

    @Test fun onlyStrongestEvidenceIsShown() {
        val stock = empty.copy(pantryItem = posterStock())
        val old = stock.copy(lastEatenAtEpochMillis = now - 14 * day)
        val good = old.copy(recentGoodCount = 2)
        assertEquals("临近截单", good.copy(urgentCutoffAtEpochMillis = now + 1_800_000).fact())
        assertEquals("历史好评 · 2 次", good.copy(urgentCutoffAtEpochMillis = now).fact())
        assertEquals("久未光顾 · 已有 14 天", old.fact())
        assertEquals("临期囤货", stock.fact())
    }

    @Test fun insufficientOrStaleEvidenceIsHidden() {
        assertNull(empty.fact())
        assertNull(empty.copy(urgentCutoffAtEpochMillis = now + 1_800_001).fact())
        assertNull(empty.copy(lastEatenAtEpochMillis = now - 14 * day + 1).fact())
        assertNull(empty.copy(pantryItem = posterStock().copy(quantity = 0)).fact())
        assertNull(empty.copy(pantryItem = posterStock().copy(expiresOnEpochDay = 99)).fact())
        assertNull(empty.copy(pantryItem = posterStock()).flipFactReason(Long.MIN_VALUE, ZoneOffset.UTC))
    }

    @Test fun reminderUsesLocalDay() {
        val stock = empty.copy(pantryItem = posterStock())
        assertNull(stock.flipFactReason(now - 1, ZoneOffset.UTC))
        assertEquals("临期囤货", stock.flipFactReason(now - 1, ZoneOffset.ofHours(8)))
    }
}
