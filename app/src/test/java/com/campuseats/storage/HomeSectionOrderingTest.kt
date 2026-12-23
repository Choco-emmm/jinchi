package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeSectionOrderingTest {
    @Test
    fun defaultWithoutUsageOrManualOrderKeepsFlipCardsFirst() {
        val visible = orderHomeSections(
            enabled = MealHomeSection.entries.toSet(),
            savedOrder = emptyList(),
            usage = emptyMap(),
            smart = false,
        )
        assertThat(visible).isEqualTo(MealHomeSection.entries)
        assertThat(visible.first()).isEqualTo(MealHomeSection.FLIP_CARDS)
    }

    @Test
    fun pinOverridesManualPositionAndUnpinRestoresTheUsersSequence() {
        val flip = MealHomeSection.FLIP_CARDS
        val manual = MealHomeSection.entries.filterNot { it == flip }.reversed() + flip
        fun visible(pinned: Boolean) = orderHomeSections(
            enabled = manual.toSet(), savedOrder = manual, usage = emptyMap(),
            smart = false, flipPinned = pinned,
        )
        assertThat(visible(true)).containsExactlyElementsIn(listOf(flip) + manual.dropLast(1)).inOrder()
        assertThat(visible(false)).containsExactlyElementsIn(manual).inOrder()
    }

    @Test
    fun manualOrderWinsAndSmartOrderUsesLocalUsageWithoutEnablingHiddenSections() {
        val enabled = setOf(MealHomeSection.FLIP_CARDS, MealHomeSection.GROUP_OVERVIEW)
        val savedOrder = listOf(MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS)
        val usage = mapOf(MealHomeSection.FLIP_CARDS to 8, MealHomeSection.GROUP_OVERVIEW to 2)

        assertThat(orderHomeSections(enabled, savedOrder, usage, smart = false))
            .isEqualTo(listOf(MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS))
        assertThat(orderHomeSections(enabled, savedOrder, usage, smart = true))
            .isEqualTo(listOf(MealHomeSection.FLIP_CARDS, MealHomeSection.GROUP_OVERVIEW))
    }

    @Test
    fun pinnedFlipCardsStayFirstOnlyWhileEnabled() {
        assertThat(
            orderHomeSections(
                enabled = setOf(MealHomeSection.FLIP_CARDS, MealHomeSection.GROUP_OVERVIEW),
                savedOrder = listOf(MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS),
                usage = emptyMap(),
                smart = true,
                flipPinned = true,
            ),
        ).isEqualTo(listOf(MealHomeSection.FLIP_CARDS, MealHomeSection.GROUP_OVERVIEW))
        assertThat(
            orderHomeSections(
                enabled = setOf(MealHomeSection.GROUP_OVERVIEW),
                savedOrder = listOf(MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS),
                usage = emptyMap(),
                smart = true,
                flipPinned = true,
            ),
        ).isEqualTo(listOf(MealHomeSection.GROUP_OVERVIEW))
    }
}
