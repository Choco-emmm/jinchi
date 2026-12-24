package com.campuseats.storage.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.CampusFollowStore
import com.campuseats.campus.CatalogDelivery
import com.campuseats.campus.FollowMode
import com.campuseats.campus.FollowScope
import com.campuseats.campus.FollowScopeKind
import com.campuseats.campus.FollowedDish
import com.campuseats.campus.FollowedList
import com.campuseats.campus.Submission
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupFollowAndCatalogRoundTripTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sourceDb: CampusEatsDatabase
    private lateinit var targetDb: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var sourceMerchants: MerchantRepository
    private lateinit var targetMerchants: MerchantRepository
    private lateinit var sourceFollows: CampusFollowStore
    private lateinit var targetFollows: CampusFollowStore
    private lateinit var store: DirectoryBackupFileStore

    private fun newInMemoryDb(): CampusEatsDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @Before
    fun setUp() {
        sourceDb = newInMemoryDb()
        targetDb = newInMemoryDb()
        clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
        sourceMerchants = MerchantRepository(sourceDb, clock)
        targetMerchants = MerchantRepository(targetDb, clock)
        sourceFollows = CampusFollowStore(File(tempFolder.root, "source-follows"))
        targetFollows = CampusFollowStore(File(tempFolder.root, "target-follows"))
        store = DirectoryBackupFileStore(File(tempFolder.root, "snapshots"))
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
    }

    private fun seedFollowedList(): FollowedList {
        val baseline = CatalogDelivery(
            id = "work-1",
            contentVersion = 8,
            updated = 1_760_000_000L,
            entryIds = listOf("e1", "e2"),
            content = Submission(
                school = "大学",
                campus = "东区",
                name = "食堂合集",
                author = "作者甲",
                note = "说明",
                merchants = listOf(
                    RulePackMerchant(name = "老张轻食", supplyMode = "CAMPUS_GROUP_MEAL"),
                ),
                schemaVersion = RULE_PACK_VERSION,
                senderAppVersion = AppVersion.current,
            ),
        )
        return FollowedList(
            workId = "work-1",
            name = "食堂合集",
            school = "大学",
            campus = "东区",
            author = "作者甲",
            adoptedVersion = 8,
            followedAtEpochMillis = clock.nowEpochMillis(),
            baseline = baseline,
            mode = FollowMode.FOLLOW_AND_IMPORT,
            scope = FollowScope(FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf("e1")),
            skippedVersions = listOf(7),
            endedEntries = listOf("e2"),
            endedDishes = listOf(FollowedDish("e1", "某单品")),
        )
    }

    private fun seedCatalogImport(merchantId: String) = CatalogImport(
        workId = "work-1",
        entryId = "e1",
        merchantId = merchantId,
        contentVersion = 8,
        school = "大学",
        campus = "东区",
        name = "老张轻食",
        author = "作者甲",
        snapshot = "张三 第8版规则",
    )

    private fun sourceService() = BackupService(
        sourceDb, clock, merchants = sourceMerchants, followStore = sourceFollows,
    )

    private fun targetService() = BackupService(
        targetDb, clock, merchants = targetMerchants, followStore = targetFollows,
    )

    @Test
    fun fullBackupRoundTripsFollowedListsAndCatalogImportsOnRestore() = runTest {
        sourceMerchants.createMerchant(
            MerchantDraft(id = "m-local", name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        sourceFollows.save(seedFollowedList())
        sourceDb.catalogImportDao().save(listOf(seedCatalogImport("m-local")))

        val file = sourceService().exportFull()
        assertThat(file.followedLists).hasSize(1)
        assertThat(file.catalogImports).hasSize(1)

        // 经 JSON 编码 / 解码往返后再落地，验证追更清单图可被备份序列化器完整往返。
        val text = sourceService().encode(file)
        val decoded = targetService().decode(text)
        targetService().importFull(decoded, FullImportMode.RESTORE, store)

        val restoredFollow = targetFollows.list().single()
        assertThat(restoredFollow.workId).isEqualTo("work-1")
        assertThat(restoredFollow.mode).isEqualTo(FollowMode.FOLLOW_AND_IMPORT)
        assertThat(restoredFollow.scope.kind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
        assertThat(restoredFollow.scope.entryIds).containsExactly("e1")
        assertThat(restoredFollow.skippedVersions).containsExactly(7)
        assertThat(restoredFollow.endedEntries).containsExactly("e2")
        assertThat(restoredFollow.endedDishes).containsExactly(FollowedDish("e1", "某单品"))
        assertThat(restoredFollow.adoptedVersion).isEqualTo(8)

        val restoredImport = targetDb.catalogImportDao().all().single()
        assertThat(restoredImport.workId).isEqualTo("work-1")
        assertThat(restoredImport.entryId).isEqualTo("e1")
        assertThat(restoredImport.merchantId).isEqualTo("m-local")
        assertThat(restoredImport.contentVersion).isEqualTo(8)
        assertThat(restoredImport.author).isEqualTo("作者甲")
        assertThat(restoredImport.snapshot).isEqualTo("张三 第8版规则")
    }

    @Test
    fun repeatedImportOfSameBackup_doesNotDuplicateFollowsOrCatalogImports() = runTest {
        sourceMerchants.createMerchant(
            MerchantDraft(id = "m-local", name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        sourceFollows.save(seedFollowedList())
        sourceDb.catalogImportDao().save(listOf(seedCatalogImport("m-local")))

        val file = sourceService().exportFull()
        val target = targetService()

        target.importFull(file, FullImportMode.RESTORE, store)
        target.importFull(file, FullImportMode.MERGE, store)
        target.importFull(file, FullImportMode.MERGE, store)

        assertThat(targetFollows.list()).hasSize(1)
        assertThat(targetDb.catalogImportDao().all()).hasSize(1)
    }

    @Test
    fun exportTemplate_stripsFollowListsAndCatalogImports() = runTest {
        sourceMerchants.createMerchant(
            MerchantDraft(id = "m-local", name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        sourceFollows.save(seedFollowedList())
        sourceDb.catalogImportDao().save(listOf(seedCatalogImport("m-local")))

        val template = sourceService().exportTemplate()
        assertThat(template.followedLists).isEmpty()
        assertThat(template.catalogImports).isEmpty()

        val encoded = sourceService().encode(template)
        assertThat(encoded).doesNotContain("work-1")
        assertThat(encoded).doesNotContain("作者甲")
    }

    @Test
    fun legacyBackupWithoutFollowAndCatalogFields_decodesToEmptyAndImportsSafely() = runTest {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": []
            }
        """.trimIndent()
        val service = targetService()
        val decoded = service.decode(legacyJson)
        assertThat(decoded.followedLists).isEmpty()
        assertThat(decoded.catalogImports).isEmpty()

        service.importFull(decoded, FullImportMode.MERGE, store)
        assertThat(targetFollows.list()).isEmpty()
        assertThat(targetDb.catalogImportDao().all()).isEmpty()
    }
}
