package com.campuseats.campus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingShareCodesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun interruptedOpenSurvivesRestartWithoutSavingClipboardOrDuplicateEntries() = runBlocking {
        val dir = temp.newFolder()
        val store = PendingShareCodes(dir)
        val code = "S" + "x".repeat(22)
        assertTrue(runCatching { store.retain(shareMessage(code)) }.isFailure)
        store.retain(code)
        store.retain(code)
        assertEquals(code, dir.listFiles()!!.single().readText())
        val restarted = PendingShareCodes(dir)
        assertEquals(listOf(code), restarted.entries())
        val other = code.uppercase()
        restarted.retain(other)
        restarted.discard(code)
        restarted.discard(code)
        assertEquals(listOf(other), store.entries())
        restarted.discard(other)
        assertTrue(store.entries().isEmpty())
    }
}
