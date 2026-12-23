package com.campuseats.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MealGuideArtTest {
    @Test
    fun tasteLikeOptionsEachUseDistinctIllustration() {
        assertEquals(likeOptions.toSet(), likeOptionArts.keys)
        assertEquals(likeOptions.size, likeOptionArts.values.toSet().size)
    }

    @Test
    fun tasteTabooOptionsEachUseDistinctIllustration() {
        assertEquals(tabooOptions.toSet(), tabooOptionArts.keys)
        assertEquals(tabooOptions.size, tabooOptionArts.values.toSet().size)
    }

    @Test
    fun budgetOptionsEachUseDistinctIllustration() {
        assertEquals(budgetOptions.map { it.first }.toSet(), budgetOptionArts.keys)
        assertEquals(budgetOptions.size, budgetOptionArts.values.toSet().size)
    }

    @Test
    fun onboardingOptionArtsDoNotReuseTheSamePlaceholderAcrossPages() {
        val allArts = likeOptionArts.values + tabooOptionArts.values + budgetOptionArts.values
        assertTrue(allArts.all { it != 0 })
        assertTrue(likeOptionArts.values.any { it !in tabooOptionArts.values })
        assertTrue(budgetOptionArts.values.any { it !in likeOptionArts.values })
    }
}