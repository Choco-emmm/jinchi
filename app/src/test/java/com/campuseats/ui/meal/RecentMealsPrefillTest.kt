package com.campuseats.ui.meal

import com.campuseats.storage.MealLine
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.TestFixtures.mealRecord
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecentMealsPrefillTest {
    @Test
    fun repeatOnlyCarriesNamesAndLiveMerchant() {
        val old = mealRecord(
            merchantId = "shop", mealSlot = MealSlot.LUNCH, couponNote = "满减",
            reviewNote = "喜欢", photoPaths = listOf("old.jpg"), paidPriceCents = 1900L,
        ).copy(items = listOf(MealLine(
            name = " 面 ", consumeId = "stock", consumeValueCents = 200L,
            paidPriceCents = 900L, sentiment = MealSentiment.BAD, reviewNote = "咸",
        )))
        assertThat(old.repeatDraft(setOf("shop"))).isEqualTo(
            MealRecordDraft(merchantId = "shop", itemNames = listOf("面"), items = listOf(MealLine("面"))),
        )
        assertThat(old.repeatDraft(emptySet()).merchantId).isNull()
    }

    @Test
    fun missingFieldsAllowManualEntryAndLegacyNamesRemainEditable() {
        val old = mealRecord(merchantId = null, eatenAtEpochMillis = null, itemNames = emptyList())
        assertThat(old.repeatDraft(emptySet())).isEqualTo(MealRecordDraft())
        val legacy = old.copy(itemNames = listOf("粥/蛋、粥"), merchantNameSnapshot = "小店")
        val draft = legacy.repeatDraft(emptySet())
        assertThat(draft.itemNames).containsExactly("粥", "蛋").inOrder()
        assertThat(draft.merchantNameSnapshot).isEqualTo("小店")
    }

    @Test
    fun recentUsesCreationWhenUntimedAndFrequencyCountsMeals() {
        val first = mealRecord(id = "1", eatenAtEpochMillis = 10L, itemNames = listOf("粥", "饭"))
        val second = first.copy(id = "2", eatenAtEpochMillis = 20L, items = listOf(MealLine("饭")))
        val third = first.copy(id = "3", eatenAtEpochMillis = null, createdAtEpochMillis = 30L)
        val records = listOf(first, second, third, first.copy(gifted = true), first.copy(eatenAtEpochMillis = 99L))
        assertThat(recentMeals(records, 40L)).containsExactly(third, second, first).inOrder()
        assertThat(MealSuggestions.from(emptyList(), records, 40L)).containsExactly("饭", "粥").inOrder()
    }
}
