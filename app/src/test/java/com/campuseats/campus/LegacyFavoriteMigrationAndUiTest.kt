package com.campuseats.campus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.recommend.RecommendationEngine
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.merchant.SavedEntryActions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyFavoriteMigrationAndUiTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun open() = SavedEntryFavoriteStore(folder.root)
    private val local = localMerchantFavorite("m", "小面")

    private fun withLegacy(block: suspend (CampusEatsDatabase) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), CampusEatsDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            db.merchantDao().insertMerchant(
                MerchantEntity(
                    id = "m", name = "小面", aliases = emptyList(), supplyMode = SupplyMode.DELIVERY,
                    stance = MerchantStance.FAVORITE, noteUrl = null, notes = null, ruleNote = null,
                    lunchBookingWindow = null, dinnerBookingWindow = null, schedule = MerchantSchedule.PERMANENT,
                    openOnEpochDay = null, isArchived = false, deletedAtEpochMillis = null,
                    createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
                ),
            )
            block(db)
        } finally {
            db.close()
        }
    }

    @Test
    fun restartKeepsOneStarAndOneLikeWeight() = withLegacy { db ->
        val profiles = listOf(TestFixtures.merchantProfile(id = "m", stance = MerchantStance.FAVORITE))
        fun rank(input: List<com.campuseats.storage.MerchantProfile>) = RecommendationEngine().rank(
            input, emptyMap(), emptyMap(), RecommendationFilters(), TestFixtures.DEFAULT_NOW_EPOCH_MILLIS, 0,
        )
        val before = rank(profiles).single()
        repeat(2) {
            val store = open()
            LegacyFavoriteMigrator(db, store).migrate()
            assertEquals(listOf(local), store.list())
            assertEquals(SavedEntryTaste.LIKE, store.taste(local.key))
            val after = rank(store.recommendationProfiles(profiles)).single()
            assertEquals(before.score, after.score, 0.0)
            assertEquals(1, after.reasons.count { it == RecommendationReason.Favorite })
        }
        open().remove(local.key)
        open().setTaste(local.key, null)
        LegacyFavoriteMigrator(db, open()).migrate()
        assertFalse(open().isFavorite(local.key))
        assertEquals(MerchantStance.NEUTRAL, open().recommendationStance(local.key, MerchantStance.FAVORITE))
        open().setLocalTaste("m", SavedEntryTaste.AVOID)
        assertTrue(rank(open().recommendationProfiles(profiles)).isEmpty())
    }

    @Test
    fun newLikeDoesNotBecomeStarOnRestart() = withLegacy { db ->
        open().setLocalTaste("m", SavedEntryTaste.LIKE)
        LegacyFavoriteMigrator(db, open()).migrate()
        assertFalse(open().isFavorite(local.key))
        assertEquals(SavedEntryTaste.LIKE, open().taste(local.key))
    }

    @Test
    fun hardDeleteLeavesOfflineSnapshot() = withLegacy { db ->
        LegacyFavoriteMigrator(db, open()).migrate()
        db.merchantDao().hardDeleteMerchant("m")
        assertTrue(db.merchantDao().getAllMerchants().isEmpty())
        assertEquals(listOf(local), open().list())
    }

    @Test
    fun offlineReopenSeparatesKindsAndSources() = runBlocking {
        val entries = SavedEntryKind.entries.flatMap { kind ->
            listOf("a", "b").map { source ->
                SavedEntryFavorite(SavedEntryKey(kind, source, "42"), "小面", "食单 $source")
            }
        }
        entries.forEach { open().add(it) }
        assertEquals(entries, open().list())
        open().remove(entries.first().key)
        assertEquals(entries.drop(1), open().list())
    }

    @Test
    fun itemStarAndFourTasteChoicesAreIndependent() {
        val store = open()
        val item = SavedEntryFavorite(SavedEntryKey(SavedEntryKind.ITEM, "a", "42"), "小面", "午餐")
        compose.setContent { SavedEntryActions(store, item) }
        compose.waitForNode(hasText("☆ 收藏"))
        compose.onNodeWithTag("saved_entry_star").performClick()
        compose.waitForNode(hasText("★ 已收藏"))
        assertNull(runBlocking { store.taste(item.key) })
        SavedEntryTaste.entries.forEach { taste ->
            compose.onNodeWithText(taste.displayName).performClick()
            compose.waitForNode(hasText(taste.displayName) and isSelected())
            compose.onNodeWithTag("saved_entry_star").assertIsSelected()
            assertEquals(taste, runBlocking { open().taste(item.key) })
        }
        compose.onNodeWithTag("saved_entry_star").performClick()
        compose.waitForNode(hasText("☆ 收藏"))
        assertEquals(SavedEntryTaste.AVOID, runBlocking { open().taste(item.key) })
    }

    @Test
    fun merchantImpressionHidesDuplicateFavoriteChipAndKeepsTasteChoices() {
        val store = open()
        val item = localMerchantFavorite("m", "小面")
        compose.setContent { SavedEntryActions(store, item, showFavoriteChip = false) }
        compose.waitForNode(hasText("喜欢"))
        compose.onNodeWithTag("saved_entry_star").assertDoesNotExist()
        SavedEntryTaste.entries.forEach { taste ->
            compose.onNodeWithText(taste.displayName).assertExists()
        }
    }
}
