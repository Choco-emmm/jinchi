package com.campuseats.ui.eat

import com.campuseats.recommend.BookableMealActivity
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MealSlot
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneOffset

class FlipSessionPersistenceTest {
    private val store = FlipSessionStore()
    private val deck = store.deck(20500L, MealSlot.LUNCH)
    private fun card(id: String) = Recommendation(
        merchantProfile(id, name = id), 10.0, emptyList(), null, null, 0, null,
    )

    @Test
    fun sameTargetRestoresAllFieldsAndOtherTargetsStartClean() {
        deck.history = listOf(card("甲"), card("乙"))
        deck.cursor = 0
        deck.kept = deck.history.take(1)
        deck.preference = "尝新"
        deck.source = SupplyMode.DELIVERY
        deck.filters = RecommendationFilters(groupId = "常点")
        for (other in listOf(
            store.deck(20501L, MealSlot.LUNCH, deck),
            store.deck(20500L, MealSlot.DINNER, deck),
        )) {
            assertThat(other.history).isEmpty()
            assertThat(other.kept).isEmpty()
            assertThat(other.cursor).isEqualTo(-1)
            assertThat(other.source).isNull()
            assertThat(other.preference).isEqualTo("均衡")
            assertThat(other.filters).isEqualTo(RecommendationFilters())
        }
        val restored = store.deck(20500L, MealSlot.LUNCH)
        assertThat(restored).isSameInstanceAs(deck)
        assertThat(restored.history[restored.cursor].merchantName).isEqualTo("甲")
        assertThat(restored.kept).containsExactly(restored.history.first())
        assertThat(restored.filters.groupId).isEqualTo("常点")
        val host = MealDeck()
        assertThat(store.deck(20500L, MealSlot.LUNCH, host)).isSameInstanceAs(host)
        assertThat(host.preference).isEqualTo("尝新")
        assertThat(host.source).isEqualTo(SupplyMode.DELIVERY)
        assertThat(host.filters).isEqualTo(restored.filters)
        assertThat(host.kept).isEqualTo(restored.kept)
        assertThat(host.history[host.cursor]).isEqualTo(restored.history.first())
    }

    @Test
    fun homeLabelResolvesRelativeToLocalDayIncludingYearBoundary() {
        val now = java.time.LocalDate.of(2026, 12, 31).toEpochDay()
        fun target(label: String, day: Long) =
            homeFlipTarget(label, "午餐", day * 86400000L, ZoneOffset.UTC)
        assertThat(target("明天午餐", now)).isEqualTo(target("今天午餐", now + 1))
        assertThat(target("1月2日午餐", now)).isEqualTo((now + 2) to MealSlot.LUNCH)
    }

    @Test
    fun arrivalsWaitBehindOpeningPoolAndRemainOrderedAcrossUpdates() {
        val (a, b, c, d) = listOf("甲", "乙", "丙", "丁").map(::card)
        deck.history = listOf(a)
        deck.cursor = 0
        fun update(vararg cards: Recommendation) = deck.reconcile(cards.toList(), cards.toList())
        update(a, b)
        update(c, a, b)
        update(d, b, c, a, c)
        assertThat(deck.history.single()).isEqualTo(a)
        assertThat(deck.queue.choices(listOf(d, c, b))).containsExactly(b)
        assertThat(deck.queue.choices(listOf(d, c))).containsExactly(c)
        update(d, a)
        assertThat(deck.queue.choices(listOf(d))).containsExactly(d)
        deck.finishRound()
        deck.startNextRound()
        assertThat(deck.cursor).isEqualTo(-1)
        assertThat(deck.history).isEmpty()
        assertThat(deck.queue.choices(listOf(d, a))).containsExactly(d, a)
    }

    @Test
    fun expiryAndRemovalRepairCursorWithoutDroppingLiveAlternatives() {
        val expired = card("早场").copy(
            session = BookableMealActivity("早场", 20500L, CampusMealSlot.LUNCH, "早", cutoff = 100L, summary = "饭"),
        )
        val live = card("晚场")
        val removed = card("撤下")
        deck.history = listOf(expired, removed, live)
        deck.kept = deck.history
        deck.cursor = 1
        val valid = listOf(expired, live).eligibleFlipCards(100L)
        deck.reconcile(valid, valid)
        assertThat(deck.history[deck.cursor]).isEqualTo(live)
        assertThat(deck.kept).containsExactly(live)
        deck.reconcile(emptyList(), emptyList())
        assertThat(deck.cursor).isEqualTo(-1)
        assertThat(deck.kept).isEmpty()
    }
}
