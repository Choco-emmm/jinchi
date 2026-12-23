package com.campuseats.storage.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.PlaceRepository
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
 * C01（#559）个人备份往返：场所、档口归属、挂靠商家与用餐记录的场所引用随全量备份保留；
 * 旧备份缺少 places / placeId 字段时按缺省兼容，不崩溃、不凭文本猜测归属。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaceBackupRoundTripTest {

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
    fun fullBackup_roundTripsPlaces_parentLinks_merchantLinks_andMealPlaceRefs() = runTest {
        val sourceMerchants = MerchantRepository(sourceDb, clock)
        val sourcePlaces = PlaceRepository(sourceDb, clock)
        val sourceMeals = MealRecordRepository(sourceDb, clock)

        val canteen = sourcePlaces.upsert(
            PlaceDraft(name = "三饭", kind = PlaceKind.CANTEEN, campus = "大学城校区", school = "广东工业大学"),
        )
        val merchant = sourceMerchants.createMerchant(
            MerchantDraft(
                name = "泰岛蛋档",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
            ),
        )
        val stall = sourcePlaces.upsert(
            PlaceDraft(
                name = "泰岛蛋",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
                merchantId = merchant.merchant.id,
                campus = "大学城校区",
                school = "广东工业大学",
            ),
        )
        sourceMeals.upsert(MealRecordDraft(itemNames = listOf("套餐"), paidPriceCents = 1200, placeId = canteen.id))
        sourceMeals.upsert(MealRecordDraft(itemNames = listOf("蛋"), paidPriceCents = 1500, placeId = stall.id))

        val encoded = sourceService.encode(sourceService.exportFull())
        val decoded = sourceService.decode(encoded)
        targetService.importFull(decoded, FullImportMode.RESTORE, DirectoryBackupFileStore(File(tempFolder.root, "target")))

        val targetPlaces = targetDb.placeDao().getAll().map { it.toDomain() }
        assertThat(targetPlaces.map { it.name }).containsExactly("三饭", "泰岛蛋")
        val restoredCanteen = targetPlaces.first { it.kind == PlaceKind.CANTEEN }
        val restoredStall = targetPlaces.first { it.kind == PlaceKind.STALL }
        assertThat(restoredStall.parentCanteenId).isEqualTo(restoredCanteen.id)
        assertThat(restoredStall.merchantId).isNotNull()

        val targetMeals = targetDb.mealRecordDao().getAllRecords().map { it.toDomain() }
        assertThat(targetMeals.map { it.placeId }.toSet())
            .containsExactly(restoredCanteen.id, restoredStall.id)
    }

    @Test
    fun legacyBackupWithoutPlacesAndPlaceIds_restoresSafely() = runTest {
        // 旧备份：商家与用餐记录均不带 placeId，也没有 places 段。
        val legacyJson = """
            {
              "schemaVersion": ${sourceService.exportFull().schemaVersion},
              "mode": "FULL",
              "exportedAtEpochMillis": 1,
              "merchants": [{
                "id": "m-1", "name": "西苑", "aliases": [], "supplyMode": "ON_SITE",
                "venueKind": "GENERIC", "stance": "TO_EXPLORE", "groupIds": []
              }],
              "meals": [{
                "id": "meal-1", "merchantId": "m-1", "eatenAtEpochMillis": 1,
                "itemNames": ["粉"], "paidPriceCents": 1200, "excludeFromTasteProfile": false
              }]
            }
        """.trimIndent()

        val decoded = sourceService.decode(legacyJson)
        targetService.importFull(decoded, FullImportMode.MERGE, DirectoryBackupFileStore(File(tempFolder.root, "legacy")))

        val targetPlaces = targetDb.placeDao().getAll()
        assertThat(targetPlaces).isEmpty()
        val targetMeals = targetDb.mealRecordDao().getAllRecords()
        assertThat(targetMeals.single().placeId).isNull()
    }
}
