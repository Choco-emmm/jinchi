package com.campuseats.campus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.campuseats.recommend.RecommendationEngine
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantMatcher
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.CustomGroupEntity
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.MerchantGroupCrossRef
import com.campuseats.storage.db.PriceCheckPlanEntity
import com.campuseats.storage.db.toDomain
import com.campuseats.testutil.TestFixtures
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LegacyGroupMigrationTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var db: CampusEatsDatabase
    private val directory by lazy { folder.newFolder("drafts") }
    private val drafts by lazy { CampusListDraftStore(directory) }
    private val store by lazy { LegacyGroupMigrationStore(folder.root) }
    private val scope = CoroutineScope(Dispatchers.IO)
    private val preferences by lazy {
        UserPreferencesRepository(TestFixtures.newTestDataStore(folder.root, scope))
    }
    private fun migrator() = LegacyGroupMigrator(db, drafts, preferences, folder.root)

    @Before
    fun seed() = runBlocking {
        db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        val groups = db.customGroupDao()
        for ((id, order) in listOf("b" to 30, "empty" to 20, "a" to 10)) {
            groups.insertGroup(CustomGroupEntity(id, id, order, 1L))
            db.priceCheckPlanDao().upsert(
                PriceCheckPlanEntity(id, id, 600, 0, id, emptyList(), false, true, null, 1L, 2L),
            )
        }
        val dao = db.merchantDao()
        for (id in listOf("shared", "one", "outside")) {
            dao.insertMerchant(
                MerchantEntity(
                    id = id, name = id, aliases = emptyList(), supplyMode = SupplyMode.DELIVERY,
                    stance = MerchantStance.FAVORITE, noteUrl = null, notes = null, ruleNote = null,
                    lunchBookingWindow = null, dinnerBookingWindow = null, schedule = MerchantSchedule.PERMANENT,
                    openOnEpochDay = null, isArchived = false, deletedAtEpochMillis = null,
                    createdAtEpochMillis = 1L, updatedAtEpochMillis = 2L,
                ),
            )
        }
        dao.insertGroupCrossRefs(
            listOf(MerchantGroupCrossRef("shared", "a"), MerchantGroupCrossRef("shared", "b"),
                MerchantGroupCrossRef("one", "a")),
        )
    }

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    @Test
    fun preservesNamesOrderEmptyGroupsAndMultipleMemberships() = runBlocking {
        // 仅在此内存库模拟没有名称唯一约束的旧数据。
        db.openHelper.writableDatabase.execSQL("DROP INDEX index_custom_groups_name")
        db.customGroupDao().updateGroup(CustomGroupEntity("b", "a", 30, 1L))
        val ids = migrator().migrate()
        val lists = drafts.list()
        assertEquals(3, ids.values.distinct().size)
        assertEquals(listOf(ids["a"], ids["empty"], ids["b"]), lists.map { it.id })
        assertEquals(listOf("a", "empty", "a"), lists.map { it.name })
        assertEquals(listOf(10, 20, 30), lists.map { it.sortOrder })
        assertTrue(lists.all { it.isPrivateList })
        assertEquals(setOf("shared", "one"), lists.first().merchants.keys)
        assertTrue(lists[1].merchants.isEmpty())
        assertEquals(setOf("shared"), lists.last().merchants.keys)
    }

    private suspend fun candidates(group: String, planId: String): List<Set<String>> {
        val profiles = db.merchantDao().getAllMerchants().map {
            requireNotNull(db.merchantDao().getMerchantWithRelations(it.id)).toDomain()
        }
        val matches = profiles.filter { MerchantMatcher.matchesBaseFilter(it, MerchantFilter(groupId = group)) }
        val ranked = RecommendationEngine().rank(
            profiles, emptyMap(), emptyMap(), RecommendationFilters(groupId = group), 0L, 0,
        )
        val plan = requireNotNull(db.priceCheckPlanDao().getById(planId)).toDomain()
        return listOf(
            matches.map { it.merchant.id }.toSet(),
            ranked.map { it.profile.merchant.id }.toSet(),
            profiles.filter(plan::includes).map { it.merchant.id }.toSet(),
        )
    }

    @Test
    fun filtersFlipAndPlansKeepLocalCandidatesEvenWithUnimportedRecommendations() = runBlocking {
        val expected = mapOf("a" to setOf("one", "shared"), "b" to setOf("shared"), "empty" to emptySet())
        val before = expected.keys.associateWith { candidates(it, it) }
        val plans = db.priceCheckPlanDao().getAllPlans()
        val ids = migrator().migrate()
        for (list in drafts.list()) {
            drafts.save(list.copy(recommendations = listOf(ListRecommendation(name = "新品", merchantName = "outside"))))
        }
        for ((group, members) in expected) {
            val target = ids.getValue(group)
            assertEquals(List(3) { members }, before[group])
            assertEquals(target, store.remap(MerchantFilter(groupId = group)).groupId)
            assertEquals(target, store.remap(RecommendationFilters(groupId = group)).groupId)
            assertEquals(plans.single { it.id == group }.copy(groupId = target), db.priceCheckPlanDao().getById(group))
            assertEquals(before[group], candidates(target, group))
            assertEquals(before[group], candidates(group, group))
        }
    }

    @Test
    fun retriesAfterPlanCommitAndRespectsLaterDeletion() = runBlocking {
        val ids = migrator().migrate()
        val plans = db.priceCheckPlanDao().getAllPlans().associateBy { it.id }
        val saved = drafts.list()
        store.write(GroupMigrationState(ids, complete = false))
        assertEquals(ids, migrator().migrate())
        assertEquals(plans, db.priceCheckPlanDao().getAllPlans().associateBy { it.id })
        assertEquals(saved, drafts.list())
        drafts.delete(ids.getValue("a"))
        assertEquals(ids, migrator().migrate())
        assertEquals(saved.filterNot { it.id == ids["a"] }, drafts.list())
    }

    @Test
    fun retriesPartialWriteWithoutReplacingEditsOrExistingDrafts() = runBlocking {
        val original = CampusListDraft(UUID.randomUUID().toString(), "a", "", "", emptyMap())
        val revision = original.copy(id = UUID.randomUUID().toString(), workId = "published")
        drafts.save(original)
        drafts.save(revision)
        val obstacle = directory.resolve(privateListId("empty") + ".json")
        check(obstacle.mkdir())
        val failure = runCatching { migrator().migrate() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(store.mapping().isEmpty())
        assertEquals("a", db.priceCheckPlanDao().getById("a")?.groupId)
        val edited = drafts.list().single { it.id == privateListId("a") }.copy(name = "手动修改")
        drafts.save(edited)
        check(obstacle.delete())
        val ids = migrator().migrate()
        val saved = drafts.list()
        assertEquals(5, saved.size)
        assertTrue(saved.containsAll(listOf(original, revision, edited)))
        assertEquals(setOf("a", "empty", "b"), ids.keys)
        assertTrue(saved.map { it.id }.containsAll(ids.values))
        assertEquals(ids, migrator().migrate())
        assertEquals(saved, drafts.list())
        assertEquals(ids, store.mapping())
        assertEquals(ids["empty"], db.priceCheckPlanDao().getById("empty")?.groupId)
    }
}
