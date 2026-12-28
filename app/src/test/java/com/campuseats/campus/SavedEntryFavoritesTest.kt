package com.campuseats.campus

import com.campuseats.storage.MerchantStance
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SavedEntryFavoritesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun open() = SavedEntryFavoriteStore(File(folder.root, "saved"))

    private fun entry(kind: SavedEntryKind = SavedEntryKind.MERCHANT, source: String = "a") =
        SavedEntryFavorite(SavedEntryKey(kind, source, "42"), "小面", "食单 $source")

    @Test
    fun stableCodesAndLabels() {
        assertEquals(
            listOf("MERCHANT", "PLACE", "STALL", "ITEM"),
            SavedEntryKind.entries.map { Json.encodeToString(it).trim('"') },
        )
        assertEquals(
            listOf("WANT_TO_TRY", "OKAY", "LIKE", "AVOID"),
            SavedEntryTaste.entries.map { Json.encodeToString(it).trim('"') },
        )
        assertEquals(listOf("想尝试", "一般", "喜欢", "避雷"), SavedEntryTaste.entries.map { it.displayName })
    }

    @Test
    fun allKindsReopenOfflineWithVisibleSourceAndNoImplicitTaste() = runBlocking {
        val entries = SavedEntryKind.entries.map { entry(it) }
        entries.forEach { item ->
            repeat(2) { open().add(item) }
            assertNull(open().taste(item.key))
        }
        assertEquals(entries, open().list())
    }

    @Test
    fun changingTasteAndRemovingFavoriteAreIndependent() = runBlocking {
        val item = entry(SavedEntryKind.ITEM)
        val store = open()
        store.add(item)
        for (taste in SavedEntryTaste.entries) {
            store.setTaste(item.key, taste)
            assertTrue(open().isFavorite(item.key))
            assertEquals(taste, open().taste(item.key))
        }
        repeat(2) { store.remove(item.key) }
        assertFalse(open().isFavorite(item.key))
        assertEquals(SavedEntryTaste.AVOID, open().taste(item.key))
        store.setTaste(item.key, SavedEntryTaste.LIKE)
        assertFalse(open().isFavorite(item.key))
        store.add(item)
        assertEquals(SavedEntryTaste.LIKE, open().taste(item.key))
    }

    @Test
    fun legacyFavoriteUsesOneScoringStanceAndNeverReplaysAfterClearing() = runBlocking {
        val item = entry()
        val legacy = MerchantStance.FAVORITE
        repeat(3) { open().migrateLegacyFavorite(item, legacy) }
        assertEquals(listOf(item), open().list())
        assertEquals(SavedEntryTaste.LIKE, open().taste(item.key))
        assertEquals(legacy, open().recommendationStance(item.key, legacy))
        open().remove(item.key)
        open().migrateLegacyFavorite(item, legacy)
        assertFalse(open().isFavorite(item.key))
        assertEquals(legacy, open().recommendationStance(item.key, legacy))
        open().setTaste(item.key, null)
        open().migrateLegacyFavorite(item, legacy)
        assertTrue(open().list().isEmpty())
        assertNull(open().taste(item.key))
        assertEquals(MerchantStance.NEUTRAL, open().recommendationStance(item.key, legacy))
    }

    @Test
    fun migrationSkipsNonFavoritesAndRespectsNewerTaste() = runBlocking {
        val item = entry()
        open().migrateLegacyFavorite(item, MerchantStance.NEUTRAL)
        assertTrue(open().list().isEmpty())
        assertNull(open().taste(item.key))
        open().setTaste(item.key, SavedEntryTaste.AVOID)
        open().migrateLegacyFavorite(item, MerchantStance.FAVORITE)
        assertTrue(open().isFavorite(item.key))
        assertEquals(MerchantStance.AVOID, open().recommendationStance(item.key, MerchantStance.FAVORITE))
    }

    @Test
    fun sameNameAndIdFromDifferentSourcesStaySeparate() = runBlocking {
        val first = entry()
        val second = entry(source = "b")
        open().add(first)
        open().add(second)
        open().setTaste(first.key, SavedEntryTaste.OKAY)
        open().remove(first.key)
        assertEquals(listOf(second), open().list())
        assertNull(open().taste(second.key))
        assertEquals(SavedEntryTaste.OKAY, open().taste(first.key))
    }

    @Test
    fun deletingLocalMerchantAndPlaceLeavesSnapshotsReadable() = runBlocking {
        val local = folder.newFolder("local")
        val entries = listOf(SavedEntryKind.MERCHANT, SavedEntryKind.PLACE).map { kind ->
            val source = File(local, kind.name)
            source.writeText("小面")
            val snapshot = entry(kind, "local").copy(name = source.readText())
            open().add(snapshot)
            assertTrue(source.delete())
            snapshot
        }
        assertTrue(local.delete())
        assertEquals(entries, open().list())
    }
}
