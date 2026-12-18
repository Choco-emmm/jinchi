package com.campuseats.recommend

import com.campuseats.storage.MealSlot
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MealAiDeckTest {
    private val lunch = MealAiTarget(20800, MealSlot.LUNCH)
    private val dinner = lunch.copy(slot = MealSlot.DINNER)
    private val early = MealAiOption("shop", "early", 100L)
    private val late = MealAiOption("shop", "late", 200L)

    @Test
    fun lateLunchNeverReplacesDinnerAndCacheCannotReviveExpiredSession() = runTest {
        var now = 99L
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val deck = MealAiDeck { now }
        val pending = async {
            deck.request(lunch, "light", true, { listOf(early, late) }) { options ->
                calls++
                assertThat(options).containsExactly(early, late)
                gate.await()
                listOf(early, late)
            }
        }
        testScheduler.runCurrent()
        assertThat(calls).isEqualTo(1)
        val other = MealAiOption("other", null, null)
        deck.request(dinner, "", true, { listOf(other) }) { calls++; listOf(other) }
        now = 100L
        gate.complete(Unit)
        pending.await()
        assertThat(deck.current(dinner, listOf(other))).containsExactly(other)
        assertThat(deck.current(lunch, listOf(early, late))).containsExactly(late)
        deck.local(lunch)
        assertThat(deck.current(lunch, listOf(early, late))).isEmpty()
        deck.request(lunch, "light", true, { listOf(early, late) }) { error("cached") }
        assertThat(deck.current(lunch, listOf(early, late))).containsExactly(late)
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun deniedInvalidOrOfflineRequestsKeepLastSuccessAndAllowLocalUse() = runTest {
        val deck = MealAiDeck { 99L }
        val pool = { listOf(early) }
        deck.request(lunch, "", true, pool) { listOf(early) }
        assertThat(deck.request(lunch, "denied", false, pool) { throw AssertionError() }).isFalse()
        assertThat(deck.request(lunch, "other", true, pool) { listOf(late) }).isFalse()
        assertThat(deck.request(lunch, "offline", true, pool) { throw java.io.IOException() }).isFalse()
        assertThat(deck.current(lunch, pool())).isEmpty()
        assertThat(deck.request(lunch, "", true, pool) { throw AssertionError() }).isTrue()
        assertThat(deck.current(lunch, pool())).containsExactly(early)
        assertThat(deck.current(lunch, emptyList())).isEmpty()
    }
    @Test
    fun comparisonResponseThatArrivesAfterItsLastOptionExpiresIsDiscarded() = runTest {
        var now = 99L
        var available = listOf(early)
        val gate = CompletableDeferred<Unit>()
        val deck = MealAiDeck { now }
        val pending = async {
            deck.request(lunch, "compare", true, { available }) {
                gate.await()
                listOf(early)
            }
        }
        testScheduler.runCurrent()
        now = 100L
        available = emptyList()
        gate.complete(Unit)
        assertThat(pending.await()).isFalse()
        assertThat(deck.current(lunch, available)).isEmpty()
    }

}
