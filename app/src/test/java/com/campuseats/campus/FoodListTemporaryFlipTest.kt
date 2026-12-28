package com.campuseats.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FoodListTemporaryFlipTest {
    @Test
    fun emptyListOrScopeCannotProduceAPick() {
        for (session in listOf(
            FoodListTemporaryFlip.start(emptyList<String>(), setOf("outside")) { it },
            FoodListTemporaryFlip.start(listOf("hidden"), emptySet()) { it },
        )) {
            assertNull(session.flip().current)
            assertNull(session.choose().tentativePick)
            assertFalse(session.canFlip)
        }
    }

    @Test
    fun cycleContainsOnlyDistinctVisibleListMembersAndPickIsTemporary() {
        val session = FoodListTemporaryFlip.start(
            listOf("m:1", "r:1", "hidden", "m:1"),
            setOf("m:1", "r:1", "outside"),
        ) { it }
        val chosen = session.choose()
        assertNull(session.tentativePick)
        assertEquals(session.current, chosen.tentativePick)
        val next = chosen.flip()
        assertNull(next.tentativePick)
        assertEquals(setOf("m:1", "r:1"), setOf(session.current, next.current))
        assertEquals(session.current, next.flip().current)
    }
}
