package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PantryScreenshotImportRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var orders: GroupBuyOrderRepository
    private lateinit var pantry: PantryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        activities = GroupBuyRepository(database, clock)
        orders = GroupBuyOrderRepository(database, clock)
        pantry = PantryRepository(database, clock)
    }

    @Test
    fun numberedBatchKeepsSpecificationUntilRenamed() = runTest {
        val row = PantryImportRow(
            name = "111", quantityText = "2", unit = "个", priceText = "",
            storageType = PantryStorageType.FREEZER, recognizedSpec = "青苹果米堡",
            sourceScreenshotHash = "a".repeat(64),
        )
        val draft = buildPantryImportDrafts(null, listOf(row)).first.single()
        pantry.importPantryItems(listOf(draft))
        val item = pantry.observeStock().first().single()
        assertThat(item.itemName).isEqualTo("111")
        assertThat(item.sourceScreenshotHash).isEqualTo(row.sourceScreenshotHash)
        assertThat(item.recognizedSpec).isEqualTo("青苹果米堡")
        val edit = draft.copy(id = item.id, recognizedSpec = null, quantity = 1)
        pantry.editStock(item, edit)
        val updated = pantry.observeStock().first().single()
        assertThat(updated.recognizedSpec).isEqualTo("青苹果米堡")
        pantry.editStock(updated, edit.copy(itemName = "112"))
        assertThat(pantry.observeStock().first().single().recognizedSpec).isNull()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun setupMerchantActivityAndOrder(): Triple<MerchantProfile, GroupBuyActivity, GroupBuyOrder> {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "线上面包房",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "冷冻贝果团",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("原味贝果", quantity = 2, unitPriceCents = 1200),
                    GroupBuyOrderItem("碱水面包", quantity = 3, unitPriceCents = 1500),
                ),
                notes = "切 6 片",
            ),
        )
        return Triple(merchant, activity, order)
    }

    @Test
    fun importBatch_persistsAllSelectedUnderMerchant_withoutOrderLinks() = runTest {
        val (merchant, _, order) = setupMerchantActivityAndOrder()
        val drafts = listOf(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "原味贝果",
                quantity = 2,
                unit = "份",
                storageType = PantryStorageType.FREEZER,
                referencePriceCents = 1200,
            ),
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "碱水面包",
                quantity = 3,
                unit = "袋",
                storageType = PantryStorageType.FRIDGE,
                producedOnEpochDay = 19_000,
                expiresOnEpochDay = 19_020,
                referencePriceCents = 1500,
            ),
        )

        val imported = pantry.importPantryItems(drafts)

        assertThat(imported).hasSize(2)
        assertThat(imported.map { it.merchantId }.toSet()).containsExactly(merchant.merchant.id)
        // 截图批量入库不回填来源订单，也不写备注。
        assertThat(imported.all { it.sourceOrderId == null }).isTrue()
        assertThat(imported.all { it.note == null }).isTrue()
        val byName = imported.associateBy { it.itemName }
        assertThat(byName["原味贝果"]!!.quantity).isEqualTo(2)
        assertThat(byName["碱水面包"]!!.producedOnEpochDay).isEqualTo(19_000)
        assertThat(byName["碱水面包"]!!.expiresOnEpochDay).isEqualTo(19_020)

        // 原跟团订单记录不被入库流程反向修改。
        val orderAfter = requireNotNull(orders.getOrder(order.id))
        assertThat(orderAfter).isEqualTo(order)
    }

    @Test
    fun importBatch_allOrNothing_rollsBackWhenAnyRowInvalid() = runTest {
        val (merchant, _, _) = setupMerchantActivityAndOrder()
        val drafts = listOf(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "有效贝果",
                quantity = 2,
                unit = "份",
                storageType = PantryStorageType.FREEZER,
            ),
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "   ",
                quantity = 1,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importPantryItems(drafts) }
        }

        // 校验失败不产生任何部分入库。
        assertThat(pantry.observeAll().first()).isEmpty()
    }

    @Test
    fun importBatch_rejectsEmptyDrafts() = runTest {
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importPantryItems(emptyList()) }
        }
    }

    @Test
    fun importBatch_rejectsUnknownMerchant() = runTest {
        val drafts = listOf(
            PantryItemDraft(
                merchantId = "missing-merchant",
                itemName = "贝果",
                quantity = 1,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importPantryItems(drafts) }
        }
        assertThat(pantry.observeAll().first()).isEmpty()
    }

    @Test
    fun importBatch_rejectsMixedPrivateSources() = runTest {
        val row = PantryItemDraft(itemName = "奶", quantity = 1, unit = "瓶", storageType = PantryStorageType.FRIDGE)
        val drafts = listOf(row, row.copy(sourceLabel = "家里寄来"))
        assertThat(runCatching { pantry.importPantryItems(drafts) }.isFailure).isTrue()
        assertThat(pantry.observeAll().first()).isEmpty()
    }
    @Test
    fun importBatch_rejectsMixedMerchants() = runTest {
        val (merchant, _, _) = setupMerchantActivityAndOrder()
        val other = merchants.createMerchant(
            MerchantDraft(name = "另一家", supplyMode = SupplyMode.RETAIL_BRAND, channels = emptyList()),
        )
        val drafts = listOf(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "A 的货",
                quantity = 1,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
            PantryItemDraft(
                merchantId = other.merchant.id,
                itemName = "B 的货",
                quantity = 1,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importPantryItems(drafts) }
        }
        assertThat(pantry.observeAll().first()).isEmpty()
    }

    @Test
    fun importBatch_producedOnly_savesWithoutExpiryAndIsNotUrgent() = runTest {
        val (merchant, _, _) = setupMerchantActivityAndOrder()
        val today = clock.today().toEpochDay().toInt()
        val drafts = listOf(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "只记生产的面包",
                quantity = 1,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
                producedOnEpochDay = today - 2,
                expiresOnEpochDay = null,
            ),
        )

        val imported = pantry.importPantryItems(drafts)

        val item = imported.single()
        assertThat(item.expiresOnEpochDay).isNull()
        assertThat(item.freshness(today)).isEqualTo(PantryFreshness.NO_EXPIRY)
        // 无到期日绝不进入临期 / 过期提醒汇总。
        assertThat(pantry.observeUrgentStock().first()).isEmpty()
    }

    @Test
    fun importBatch_leavesActivityDispositionAndNotesUntouched() = runTest {
        val (merchant, activity, order) = setupMerchantActivityAndOrder()
        val activityBefore = requireNotNull(activities.getActivity(activity.id))
        val orderBefore = requireNotNull(orders.getOrder(order.id))

        pantry.importPantryItems(
            listOf(
                PantryItemDraft(
                    merchantId = merchant.merchant.id,
                    itemName = "入库面包",
                    quantity = 1,
                    unit = "份",
                    storageType = PantryStorageType.FRIDGE,
                ),
            ),
        )

        assertThat(requireNotNull(activities.getActivity(activity.id))).isEqualTo(activityBefore)
        assertThat(requireNotNull(orders.getOrder(order.id))).isEqualTo(orderBefore)
    }
    @Test
    fun screenshotReplayAfterDatabaseReopenIsRejectedAtomically() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pantry-screenshot-retry-test.db"
        context.deleteDatabase(name)
        suspend fun withReopenedDatabase(block: suspend (CampusEatsDatabase) -> Unit) {
            val reopened = Room.databaseBuilder(context, CampusEatsDatabase::class.java, name)
                .allowMainThreadQueries()
                .build()
            try {
                block(reopened)
            } finally {
                reopened.close()
            }
        }
        val original = PantryItemDraft(
            itemName = "面包", quantity = 1, unit = "份", storageType = PantryStorageType.FRIDGE,
            sourceScreenshotHash = "a".repeat(64),
        )
        val batch = listOf(original, original.copy(itemName = "吐司"))
        try {
            withReopenedDatabase { db ->
                val repository = PantryRepository(db, clock)
                db.openHelper.writableDatabase.execSQL(
                    """CREATE TRIGGER abort_toast BEFORE INSERT ON pantry_items WHEN NEW.itemName='吐司'
                       BEGIN SELECT RAISE(ABORT, 'simulated failure'); END""",
                )
                assertThat(runCatching { repository.importPantryItems(batch) }.isFailure).isTrue()
                assertThat(repository.observeAll().first()).isEmpty()
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER abort_toast")
                val saved = repository.importPantryItems(batch)
                repository.upsert(original.copy(id = saved.first().id, itemName = "校对过", sourceScreenshotHash = null))
                repository.consumeOne(saved.last().id)
            }
            withReopenedDatabase { db ->
                val repository = PantryRepository(db, clock)
                val changed = original.copy(sourceScreenshotHash = "b".repeat(64))
                val replay = runCatching { repository.importPantryItems(listOf(changed, original)) }
                assertThat(replay.exceptionOrNull()).isInstanceOf(ScreenshotAlreadyImported::class.java)
                assertThat(repository.observeAll().first().map { it.itemName }).containsExactly("校对过", "吐司")
                assertThat(repository.importPantryItems(listOf(changed, original.copy(sourceScreenshotHash = null)))).hasSize(2)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun deletingImportedBatchAllowsReimportingSameScreenshot() = runTest {
        val draft = PantryItemDraft(
            itemName = "蓝莓乳酪布朗尼", quantity = 2, unit = "份",
            storageType = PantryStorageType.FRIDGE, sourceScreenshotHash = "c".repeat(64),
        )
        val saved = pantry.importPantryItems(listOf(draft)).single()
        assertThat(runCatching { pantry.importPantryItems(listOf(draft)) }.exceptionOrNull())
            .isInstanceOf(ScreenshotAlreadyImported::class.java)

        pantry.delete(saved.id)
        val reimported = pantry.importPantryItems(listOf(draft)).single()
        assertThat(reimported.id).isNotEqualTo(saved.id)
        assertThat(reimported.itemName).isEqualTo("蓝莓乳酪布朗尼")
    }

    @Test
    fun deletingOneItemOfMultiItemScreenshotStillBlocksReimportUntilAllItemsDeleted() = runTest {
        val hash = "d".repeat(64)
        val brownie = PantryItemDraft(
            itemName = "蓝莓乳酪布朗尼", quantity = 2, unit = "份",
            storageType = PantryStorageType.FRIDGE, sourceScreenshotHash = hash,
        )
        val toast = brownie.copy(itemName = "黄油吐司", quantity = 1)
        val saved = pantry.importPantryItems(listOf(brownie, toast)).associateBy { it.itemName }

        // 同一张截图录入多个商品时，只删其中一个，其他在库条目仍带着指纹，继续阻止重复识别。
        pantry.delete(saved.getValue("蓝莓乳酪布朗尼").id)
        assertThat(runCatching { pantry.importPantryItems(listOf(brownie, toast)) }.exceptionOrNull())
            .isInstanceOf(ScreenshotAlreadyImported::class.java)
        assertThat(pantry.observeAll().first().map { it.itemName }).containsExactly("黄油吐司")

        // 这张截图对应的条目全部删完，指纹才真正释放，允许重新识别同一张截图。
        pantry.delete(saved.getValue("黄油吐司").id)
        val reimported = pantry.importPantryItems(listOf(brownie, toast))
        assertThat(reimported.map { it.itemName }).containsExactly("蓝莓乳酪布朗尼", "黄油吐司")
    }

    @Test
    fun failedOrderCanRetryButDoubleSubmitDoesNotAddStock() = runTest {
        val (merchant, _, order) = setupMerchantActivityAndOrder()
        val row = PantryItemDraft(merchantId = merchant.merchant.id, itemName = "奶", quantity = 2, unit = "瓶", storageType = PantryStorageType.FRIDGE)
        val invalid = listOf(row, row.copy(itemName = ""))
        assertThat(runCatching { pantry.importOrderItems(order.id, invalid) }.isFailure).isTrue()
        assertThat(pantry.observeAll().first()).isEmpty()
        val valid = listOf(row, row.copy(itemName = "茶"))
        repeat(2) { pantry.importOrderItems(order.id, valid) }
        assertThat(pantry.observeAll().first().map { it.itemName }).containsExactly("奶", "茶")
    }
}
