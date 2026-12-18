package com.campuseats.ui.eat

import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.BookableMealActivity
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ExplorationLevel
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MealAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MealDeckTest {
    private fun card(id: String) = Recommendation(
        merchantProfile(id, name = id), 10.0, emptyList(), null, null, 0, null,
    )

    @Test
    fun firstDrawSamplesStrongMatchesAndRespondsToTheMealPreference() {
        val favorite = card("熟店").copy(
            profile = merchantProfile("熟店", "熟店", stance = MerchantStance.FAVORITE),
            score = 38.0,
        )
        val new = card("新店").copy(score = 20.0)
        val pool = listOf(favorite, new, card("刚吃过").copy(score = -25.0))
        fun first(draw: Double, preference: ExplorationLevel = ExplorationLevel.BALANCED): String {
            val deck = MealDeckPolicy(sample = { draw })
            deck.preference = preference
            deck.advance(pool)
            return deck.summary(pool).current!!.merchantName
        }
        val picks = List(100) { first(it / 100.0) }
        assertThat(picks.toSet()).containsExactly("熟店", "新店")
        assertThat(picks.count { it == "熟店" }).isGreaterThan(50)
        assertThat(first(0.99, ExplorationLevel.CAUTIOUS)).isEqualTo("熟店")
        assertThat(first(0.0, ExplorationLevel.ADVENTUROUS)).isEqualTo("新店")
    }

    private fun session(id: String, menu: String, shop: String = id, cutoff: Long? = null) =
        card(shop).copy(
            profile = merchantProfile(shop, shop, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL),
            session = BookableMealActivity(shop, 20500L, CampusMealSlot.LUNCH, id, cutoff = cutoff, summary = menu),
        )

    @Test
    fun laterCardsPreferAnotherMerchantAndCategoryBeforeRepeats() {
        val pool = listOf(
            session("a", "牛肉面", "食堂"), session("b", "炒饭", "食堂"),
            session("c", "鸡丝面"), session("d", "寿司"),
        )
        val deck = MealDeckPolicy(sample = { 0.0 })
        val ids = List(4) {
            deck.advance(pool)
            deck.summary(pool).current!!.activityId
        }
        assertThat(ids).containsExactly("a", "d", "c", "b").inOrder()
    }

    @Test
    fun fourthCardStaysPutWhileNewSessionCanWinLastDrawAndClosedRoundStaysClosed() {
        val deck = MealDeckPolicy(sample = { 0.99 })
        val original = List(5) { card("店$it") }
        repeat(4) { deck.advance(original) }
        val updated = original + session("新开", "午餐")
        val fourth = deck.summary(updated)
        assertThat(fourth.position).isEqualTo(4)
        assertThat(fourth.total).isEqualTo(5)
        assertThat(fourth.current!!.merchantName).isEqualTo("店1")
        deck.previous()
        assertThat(deck.summary(updated).current!!.merchantName).isEqualTo("店2")
        deck.advance(updated)
        assertThat(deck.summary(updated).current).isEqualTo(fourth.current)
        deck.advance(updated)
        assertThat(deck.summary(updated).current!!.activityId).isEqualTo("新开")
        deck.advance(updated)
        assertThat(deck.summary(updated).finished).isTrue()
    }

    @Test
    fun reviewingAShortRoundCannotDealLateArrivalsUntilNextRoundAndKeepsAlternatives() {
        val deck = MealDeckPolicy(sample = { 0.0 })
        val pool = listOf(card("常吃"))
        deck.advance(pool)
        assertThat(deck.advance(pool, keep = true)).isEqualTo(pool.single())
        val expanded = pool + session("后来", "意面")
        deck.previous()
        assertThat(deck.summary(expanded).total).isEqualTo(1)
        deck.advance(expanded)
        assertThat(deck.summary(expanded).current).isNull()
        assertThat(deck.summary(expanded).newAlternatives).isEqualTo(1)
        deck.nextRound()
        deck.advance(expanded)
        assertThat(deck.summary(expanded).current!!.activityId).isEqualTo("后来")
        assertThat(deck.summary(expanded).alternatives).containsExactly("常吃" to null)
    }

    @Test
    fun cutoffIsCheckedEvenBeforeTheNextPoolEmission() {
        val clock = FakeClock(100L)
        val deck = MealDeckPolicy(clock = clock, sample = { 0.0 })
        val pool = listOf(session("早", "早场", "同店", 110L), session("晚", "晚场", "同店", 120L))
        deck.advance(pool)
        deck.advance(pool)
        clock.advanceByMillis(10L)
        deck.previous()
        val review = deck.summary(pool)
        assertThat(review.current!!.activityId).isEqualTo("早")
        assertThat(review.live).isNull()
        assertThat(deck.advance(pool, keep = true)).isNull()
        assertThat(deck.summary(pool).live!!.activityId).isEqualTo("晚")
        assertThat(deck.summary(pool).alternatives).isEmpty()
    }

    @Test
    fun roundCountsOnlyDistinctEligibleCardsAndStopsWithoutCycling() {
        for ((count, expected) in listOf(43 to 5, 3 to 3, 0 to 0)) {
            val deck = MealDeckPolicy(sample = { 0.0 })
            val cards = List(count) { card("店$it") }
            val pool = cards + cards
            assertThat(deck.summary(pool).total).isEqualTo(expected)
            val shown = mutableSetOf<String>()
            repeat(expected) { index ->
                deck.advance(pool)
                val progress = deck.summary(pool)
                assertThat(progress.position).isEqualTo(index + 1)
                assertThat(progress.total).isEqualTo(expected)
                shown += progress.current!!.merchantName
            }
            deck.advance(pool)
            assertThat(deck.summary(pool).current).isNull()
            assertThat(shown).hasSize(expected)
            assertThat(deck.summary(pool).finished).isEqualTo(expected > 0)
        }
    }
    @Test
    fun temporaryTasteHelpAppearsAfterTwoEmptyRoundsAndSkipIsRemembered() {
        val deck = MealDeck()
        deck.finishRound()
        assertThat(deck.roundsWithoutNewAlternatives).isEqualTo(1)
        deck.startNextRound()
        deck.finishRound()
        assertThat(deck.roundsWithoutNewAlternatives).isEqualTo(2)
        deck.dismissGuidance()
        deck.startNextRound()
        deck.finishRound()
        assertThat(deck.guidanceDismissed).isTrue()
        assertThat(deck.roundsWithoutNewAlternatives).isEqualTo(3)
    }

    @Test
    fun addingAnAlternativeResetsTheConsecutiveEmptyRoundCounter() {
        val deck = MealDeck()
        deck.finishRound()
        deck.startNextRound()
        deck.recordNewAlternative()
        deck.finishRound()
        assertThat(deck.roundsWithoutNewAlternatives).isEqualTo(0)
    }

    @Test
    fun comparisonOnlyIncludesSavedCurrentMealOptionsThatRemainBookable() {
        val open = session("open", "本期菜单", "same", cutoff = 110L)
        val closed = session("closed", "旧场菜单", "same", cutoff = 100L)
        val avoided = session("avoided", "避雷场", "avoid", cutoff = 130L).copy(
            profile = merchantProfile("avoid", "avoid", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, stance = MerchantStance.AVOID),
        )
        val saved = listOf("same" to "open", "same" to "closed", "avoid" to "avoided", "other-meal" to null)
        val compared = validMealAlternatives(saved, listOf(open, closed, avoided, card("unsaved")), 100L)
        assertThat(compared).containsExactly(open)
    }

    @Test
    fun comparisonKeepsSameMerchantSessionsDistinctAndRequiresExactActivityKey() {
        val morning = session("morning", "早餐菜单", "same", cutoff = 120L)
        val dinner = session("dinner", "晚餐菜单", "same", cutoff = 120L)
        val compared = validMealAlternatives(
            listOf("same" to "dinner"), listOf(morning, dinner), 100L,
        )
        assertThat(compared).containsExactly(dinner)
    }

    @Test
    fun alternativesAreIsolatedByTargetDateAndMealSlot() {
        val records = listOf(
            MealAlternative(20500L, MealSlot.LUNCH, "today-lunch", null),
            MealAlternative(20501L, MealSlot.LUNCH, "tomorrow-lunch", "lunch-session"),
            MealAlternative(20500L, MealSlot.DINNER, "today-dinner", "dinner-session"),
        )
        assertThat(mealAlternativeKeysForTarget(records, 20501L, MealSlot.LUNCH))
            .containsExactly("tomorrow-lunch" to "lunch-session")
    }

}
