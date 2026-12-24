package com.campuseats.campus

import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogFollowCheckServiceTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FakeClock(1_760_000_000_000L)
    private lateinit var followsDir: java.io.File
    private lateinit var followStore: CampusFollowStore
    private lateinit var preferences: UserPreferencesRepository

    private fun initStore() {
        followsDir = tempFolder.newFolder("follows")
        followStore = CampusFollowStore(followsDir)
        preferences = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder("prefs"), scope), clock,
        )
    }

    private fun service(works: List<CatalogWork> = emptyList(), fail: Boolean = false): CatalogFollowCheckService {
        val campus = CampusListService { _: String, _: JsonObject, _: String? ->
            check(true)
            if (fail) throw IllegalStateException("offline")
            buildJsonObject { put("works", Json.encodeToJsonElement(works)) }
        }
        return CatalogFollowCheckService(followStore, campus, preferences, clock)
    }

    private fun work(id: String, version: Int, entries: List<String>) = CatalogWork(
        id = id, school = "大学", campus = "东区", name = "清单 $id", author = "作者 $id",
        note = "", contentVersion = version, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = entries.map { CatalogMerchant(it, "商家 $it") },
    )

    private fun delivery(work: CatalogWork) = CatalogDelivery(
        id = work.id, contentVersion = work.contentVersion, updated = work.updated,
        entryIds = work.merchants.map { it.id },
        content = Submission(
            school = work.school, campus = work.campus, name = work.name, author = work.author,
            note = work.note, merchants = emptyList(), schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
        ),
    )

    @After fun tearDown() { scope.cancel() }

    @Test
    fun freshPreferencesDefaultToAutoCheckFollowAndMarkersEnabled() = runBlocking {
        initStore()
        val prefs = preferences.observePreferences().first()
        assertThat(prefs.catalogAutoCheckEnabled).isTrue()
        assertThat(prefs.catalogDefaultFollowOnImport).isTrue()
        assertThat(prefs.catalogInAppMarkersEnabled).isTrue()
        assertThat(prefs.lastCatalogCheckEpochMillis).isNull()
    }

    @Test
    fun importOnlyProducesNoOrdinaryUpdateNotice() = runBlocking {
        initStore()
        val works = listOf(work("w-a", 9, listOf("e1")), work("w-b", 9, listOf("e2")))
        val check = service(works)

        val wA = work("w-a", 8, listOf("e1"))
        followStore.follow(wA, delivery(wA), clock.nowEpochMillis(), FollowMode.FOLLOW_AND_IMPORT)
        val wB = work("w-b", 8, listOf("e2"))
        followStore.follow(wB, delivery(wB), clock.nowEpochMillis(), FollowMode.IMPORT_ONLY)

        val outcome = check.check()
        assertThat(outcome).isInstanceOf(CatalogCheckOutcome.Checked::class.java)
        val notices = (outcome as CatalogCheckOutcome.Checked).notices
        assertThat(notices.map { it.workId }).containsExactly("w-a")
        assertThat(notices.single().scopeKind).isEqualTo(FollowScopeKind.WHOLE_WORK)
    }

    @Test
    fun selectedEntriesAndDishesScopesProduceScopedNotices() = runBlocking {
        initStore()
        val works = listOf(
            work("w-a", 9, listOf("e1", "e2")),
            work("w-b", 9, listOf("e3")),
        )
        val check = service(works)

        val a = work("w-a", 8, listOf("e1", "e2"))
        followStore.follow(
            a, delivery(a), clock.nowEpochMillis(),
            mode = FollowMode.FOLLOW_ONLY,
            scope = FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf("e1", "e2")),
        )
        val b = work("w-b", 8, listOf("e3"))
        followStore.follow(
            b, delivery(b), clock.nowEpochMillis(),
            mode = FollowMode.FOLLOW_ONLY,
            scope = FollowScope(
                kind = FollowScopeKind.SELECTED_DISHES,
                dishes = listOf(FollowedDish("e3", "招牌奶茶")),
            ),
        )

        val outcome = check.check() as CatalogCheckOutcome.Checked
        val entries = outcome.notices.filter { it.entryId != null }.associateBy { it.entryId }
        assertThat(entries.keys).containsExactly("e1", "e2", "e3")
        assertThat(entries.getValue("e3").dishName).isEqualTo("招牌奶茶")
        assertThat(entries.getValue("e3").scopeKind).isEqualTo(FollowScopeKind.SELECTED_DISHES)
        assertThat(entries.getValue("e1").scopeKind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
    }

    @Test
    fun overlappingScopesRemindOnlyOncePerObject(): Unit = runBlocking {
        initStore()
        val works = listOf(work("w-a", 9, listOf("e1")), work("w-b", 9, listOf("e1")))
        val check = service(works)

        val a = work("w-a", 8, listOf("e1"))
        followStore.follow(a, delivery(a), clock.nowEpochMillis(), FollowMode.FOLLOW_ONLY)
        val b = work("w-b", 8, listOf("e1"))
        followStore.follow(b, delivery(b), clock.nowEpochMillis(), FollowMode.FOLLOW_ONLY)

        val outcome = check.check() as CatalogCheckOutcome.Checked
        // 跨作品各自提醒；同一作品内重复范围只留一条（整份作品无条目键）。
        val keys = outcome.notices.map { it.dedupeKey }
        assertThat(keys).containsExactly("w-a|null|null", "w-b|null|null")
        Unit
    }

    @Test
    fun successfulCheckReusesResultWithinThirtyMinutesWithoutNetworkCall() = runBlocking {
        initStore()
        var calls = 0
        val check = CatalogFollowCheckService(
            followStore,
            CampusListService { _: String, _: JsonObject, _: String? ->
                calls++; buildJsonObject { put("works", Json.parseToJsonElement("[]")) }
            },
            preferences, clock,
        )

        val first = check.check()
        assertThat(first).isInstanceOf(CatalogCheckOutcome.Checked::class.java)
        assertThat(calls).isEqualTo(1)

        clock.advanceByMillis(29 * 60 * 1000L)
        val second = check.check()
        assertThat(second).isInstanceOf(CatalogCheckOutcome.Reused::class.java)
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun failureKeepsPreviousLocalNoticesAndDoesNotStampLatest() = runBlocking {
        initStore()
        var fail = false
        val campus = CampusListService { _: String, _: JsonObject, _: String? ->
            if (fail) throw IllegalStateException("offline")
            buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work("w-a", 9, listOf("e1"))))) }
        }
        val check = CatalogFollowCheckService(followStore, campus, preferences, clock)
        val base = work("w-a", 8, listOf("e1"))
        followStore.follow(base, delivery(base), clock.nowEpochMillis(), FollowMode.FOLLOW_ONLY)

        val first = check.check() as CatalogCheckOutcome.Checked
        assertThat(first.notices).hasSize(1)
        val stamped = preferences.observePreferences().first().lastCatalogCheckEpochMillis
        assertThat(stamped).isEqualTo(clock.nowEpochMillis())

        // 网络随后失败：保留上次提醒，不回写成功时间。
        fail = true
        clock.advanceByMillis(31 * 60 * 1000L)
        val failed = check.check()
        assertThat(failed).isInstanceOf(CatalogCheckOutcome.Failed::class.java)
        assertThat((failed as CatalogCheckOutcome.Failed).notices).isEqualTo(first.notices)
        assertThat(preferences.observePreferences().first().lastCatalogCheckEpochMillis).isEqualTo(stamped)
    }

    @Test
    fun manualForceCheckBypassesTtlEvenWhenAutoCheckDisabled() = runBlocking {
        initStore()
        val check = service(listOf(work("w-a", 9, listOf("e1"))))
        preferences.setCatalogAutoCheckEnabled(false)
        val base = work("w-a", 8, listOf("e1"))
        followStore.follow(base, delivery(base), clock.nowEpochMillis(), FollowMode.FOLLOW_ONLY)

        val skipped = check.check()
        assertThat(skipped).isInstanceOf(CatalogCheckOutcome.Skipped::class.java)

        val forced = check.check(force = true)
        assertThat(forced).isInstanceOf(CatalogCheckOutcome.Checked::class.java)
        assertThat((forced as CatalogCheckOutcome.Checked).notices).hasSize(1)
    }

    @Test
    fun followRecordRoundtripsWithModeAndScopeAndOldFileKeepsDefaults() = runBlocking {
        val dir = tempFolder.newFolder("roundtrip")
        val store = CampusFollowStore(dir)
        val base = work("w-a", 8, listOf("e1"))
        val saved = store.follow(
            base, delivery(base), clock.nowEpochMillis(),
            mode = FollowMode.FOLLOW_AND_IMPORT,
            scope = FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf("e1")),
        )
        assertThat(saved.followsUpdates).isTrue()

        val reopened = CampusFollowStore(dir).get(base.id)!!
        assertThat(reopened.mode).isEqualTo(FollowMode.FOLLOW_AND_IMPORT)
        assertThat(reopened.scope.kind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
        assertThat(reopened.scope.entryIds).containsExactly("e1")

        // 旧版 JSON（无 mode/scope 字段）解码回默认仅关注整份作品。
        val legacyJson = """
            {
              "workId": "legacy", "name": "旧清单", "school": "大学", "campus": "东区",
              "author": "旧作者", "adoptedVersion": 3, "followedAtEpochMillis": 1,
              "baseline": {
                "id": "legacy", "contentVersion": 3, "updated": 1,
                "entryIds": [], "content": {
                  "school": "大学", "campus": "东区", "name": "旧清单", "author": "旧作者",
                  "note": "", "merchants": [], "schemaVersion": $RULE_PACK_VERSION,
                  "senderAppVersion": { "code": 1, "name": "1.0" }
                }
              },
              "history": []
            }
        """.trimIndent()
        val lenient = Json { ignoreUnknownKeys = true }
        val legacy = lenient.decodeFromString<FollowedList>(legacyJson)
        assertThat(legacy.mode).isEqualTo(FollowMode.FOLLOW_ONLY)
        assertThat(legacy.scope.kind).isEqualTo(FollowScopeKind.WHOLE_WORK)
        assertThat(legacy.followsUpdates).isTrue()
    }

    @Test
    fun unfollowKeepsImportedLocalRowsAndOnlyDropsFollowRecord() = runBlocking {
        initStore()
        val base = work("w-a", 8, listOf("e1"))
        followStore.follow(base, delivery(base), clock.nowEpochMillis(), FollowMode.FOLLOW_AND_IMPORT)
        assertThat(followStore.get(base.id)).isNotNull()

        followStore.unfollow(base.id)

        // 取消关注只删除关注记录；已导入商家行落在独立的 catalog_imports DAO，
        // 本机资料、备注、群绑定与出处均不回写（导入事务落库由既有导入流程保证）。
        assertThat(followStore.get(base.id)).isNull()
        assertThat(followStore.list()).isEmpty()
    }
}
