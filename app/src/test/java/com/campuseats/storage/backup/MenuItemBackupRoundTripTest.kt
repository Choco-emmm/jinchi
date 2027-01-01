package com.campuseats.storage.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.MenuItemDraft
import com.campuseats.storage.MenuItemVariantDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #560 个人备份往返：单品档案（名称 / 别名 / 规格 / 参考价历史）随全量备份保留；
 * 旧备份缺 menuItems 字段按空列表兼容；合并路径按商家 id 映射，缺失商家不落地。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MenuItemBackupRoundTripTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sourceDb: CampusEatsDatabase
    private lateinit var targetDb: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var sourceService: BackupService
    private lateinit var targetService: BackupService

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        sourceDb = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries().build()
        targetDb = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries().build()
        clock = FakeClock(1_760_000_000_000L)
        sourceService = BackupService(sourceDb, clock, MerchantRepository(sourceDb, clock))
        targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
    }

    @Test
    fun mealBatchSurvivesRestoreAndCanBeReturnedExactlyOnce() = runTest {
        val mid = MerchantRepository(sourceDb, clock).createMerchant(
            MerchantDraft(name = "面包店", supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        ).merchant.id
        val batch = com.campuseats.storage.PantryRepository(sourceDb, clock).upsert(
            com.campuseats.storage.PantryItemDraft(
                merchantId = mid, itemName = "面包", quantity = 2, unit = "个",
                storageType = com.campuseats.storage.PantryStorageType.FREEZER,
            ),
        )
        val meal = com.campuseats.storage.MealRecordRepository(sourceDb, clock).upsert(
            com.campuseats.storage.MealRecordDraft(items = listOf(
                com.campuseats.storage.MealLine("面包", merchantId = mid, pantryBatchId = batch.id, reviewNote = "松软",
                    placeNameSnapshot = "三饭 · 二楼 · 面包店"),
                com.campuseats.storage.MealLine("牛奶", paidPriceCents = 500L),
            )),
        )
        val backup = sourceService.decode(sourceService.encode(sourceService.exportFull()))
        targetService.importFull(backup, FullImportMode.RESTORE, DirectoryBackupFileStore(File(tempFolder.root, "target")))
        val restored = com.campuseats.storage.MealRecordRepository(targetDb, clock)
        assertThat(restored.allRecords().single().items).isEqualTo(meal.items)
        assertThat(targetDb.pantryItemDao().getById(batch.id)?.quantity).isEqualTo(1)
        restored.delete(meal.id)
        assertThat(targetDb.pantryItemDao().getById(batch.id)?.quantity).isEqualTo(2)
    }

    @Test
    fun fullBackup_roundTripsItem_variants_andPriceHistory() = runTest {
        val sourceMerchants = MerchantRepository(sourceDb, clock)
        val sourceItems = com.campuseats.storage.MenuItemRepository(sourceDb, clock)
        val merchant = sourceMerchants.createMerchant(
            MerchantDraft(name = "泰岛蛋", supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        )
        val entry = sourceItems.upsert(
            MenuItemDraft(
                merchantId = merchant.merchant.id,
                name = "泰式打抛饭",
                aliases = listOf("打抛饭"),
                referencePriceCents = 1200,
                variants = listOf(MenuItemVariantDraft(name = "中份", referencePriceCents = 1200)),
            ),
        )
        sourceItems.setReferencePrice(entry.item.id, 1300)

        val encoded = sourceService.encode(sourceService.exportFull())
        val decoded = sourceService.decode(encoded)
        assertThat(decoded.menuItems).hasSize(1)

        targetService.importFull(decoded, FullImportMode.RESTORE, DirectoryBackupFileStore(File(tempFolder.root, "target")))

        val items = targetDb.menuItemDao().getAll()
        assertThat(items).hasSize(1)
        val restored = items.single()
        assertThat(restored.name).isEqualTo("泰式打抛饭")
        assertThat(restored.aliases).containsExactly("打抛饭")
        assertThat(restored.referencePriceCents).isEqualTo(1300)
        assertThat(targetDb.menuItemVariantDao().getAll()).hasSize(1)
        // 建档 1200 + 规格 1200 + 调价 1300 三条历史。
        assertThat(targetDb.menuItemPriceHistoryDao().getAll()).hasSize(3)
    }

    @Test
    fun mergeFull_attachesItemToMappedMerchant() = runTest {
        val sourceMerchants = MerchantRepository(sourceDb, clock)
        val sourceItems = com.campuseats.storage.MenuItemRepository(sourceDb, clock)
        val sourceMerchant = sourceMerchants.createMerchant(
            MerchantDraft(name = "甲店", supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        )
        sourceItems.upsert(MenuItemDraft(merchantId = sourceMerchant.merchant.id, name = "招牌饭"))

        val targetMerchants = MerchantRepository(targetDb, clock)
        val targetMerchant = targetMerchants.createMerchant(
            MerchantDraft(name = "乙店", supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        )
        // 目标库先放一条同名商家占位，合并时按商家 id 映射；这里直接解码后 MERGE，
        // 源商家 id 在目标缺失，单品不落地，避免外键悬空。
        val decoded = sourceService.decode(sourceService.encode(sourceService.exportFull()))
        targetService.importFull(decoded, FullImportMode.MERGE, DirectoryBackupFileStore(File(tempFolder.root, "merge")))

        // 目标库缺失源商家时，合并会补入源商家，并把单品挂到映射后的新商家上。
        val restoredItems = targetDb.menuItemDao().getAll()
        assertThat(restoredItems).hasSize(1)
        assertThat(restoredItems.single().merchantId).isNotEqualTo(targetMerchant.merchant.id)
        assertThat(targetMerchants.getMerchant(targetMerchant.merchant.id)).isNotNull()
        assertThat(targetMerchants.getMerchant(restoredItems.single().merchantId)).isNotNull()
    }

    @Test
    fun legacyBackupWithoutMenuItems_decodesWithEmptyList() = runTest {
        val legacyJson = """
            {
              "schemaVersion": ${sourceService.exportFull().schemaVersion},
              "mode": "FULL",
              "exportedAtEpochMillis": 1,
              "merchants": [{
                "id": "m-1", "name": "西苑", "aliases": [], "supplyMode": "ON_SITE",
                "venueKind": "GENERIC", "stance": "TO_EXPLORE", "groupIds": []
              }]
            }
        """.trimIndent()

        val decoded = sourceService.decode(legacyJson)
        assertThat(decoded.menuItems).isEmpty()

        targetService.importFull(decoded, FullImportMode.MERGE, DirectoryBackupFileStore(File(tempFolder.root, "legacy")))
        assertThat(targetDb.menuItemDao().getAll()).isEmpty()
    }
}
