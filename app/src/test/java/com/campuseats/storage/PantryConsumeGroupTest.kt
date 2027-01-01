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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B23（#517）连续扣减与整组撤销：跨批默认 EFEF 选批、手选覆盖、整组撤销恢复两批基线、
 * 改数原因落库、赠送 / 丢弃不写用餐记录、失败无负库存与部分扣减、快照跨仓库实例可恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PantryConsumeGroupTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var pantry: PantryRepository
    private lateinit var meals: MealRecordRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        pantry = PantryRepository(database, clock)
        meals = MealRecordRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun merchant(): String {
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "吐司店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        return profile.merchant.id
    }

    private fun draft(
        merchantId: String?,
        itemName: String,
        id: String,
        quantity: Int,
        expiresOn: Int?,
    ): PantryItemDraft = PantryItemDraft(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        quantity = quantity,
        unit = "袋",
        storageType = PantryStorageType.FREEZER,
        producedOnEpochDay = null,
        expiresOnEpochDay = expiresOn,
        reminderDaysBefore = 7,
    )

    @Test
    fun mixedMealRestoresOnlyItsOwnQuantityAndRetriesOnce() = runTest {
        val mid = merchant()
        val batch = pantry.upsert(draft(mid, "贝果", "bread", 4, null).copy(
            purchasedQuantity = 4, allocatedPaidCents = 1000L,
        ))
        val line = MealLine("贝果", merchantId = mid, pantryBatchId = batch.id, quantity = 2)
        val fresh = MealLine("贝果", merchantId = mid, paidPriceCents = 500L)
        val purchase = MealRecordDraft(items = listOf(line, fresh), submissionId = "mixed", paidPriceCents = 500L)
        val saved = meals.upsert(purchase)
        assertThat(meals.upsert(purchase).id).isEqualTo(saved.id)
        assertThat(stock(batch.id).quantity).isEqualTo(2)
        assertThat(saved.items.first().consumeValueCents).isEqualTo(500L)
        assertThat(saved.items.last().consumeId).isNull()
        val edit = purchase.copy(id = saved.id, items = listOf(saved.items.first().copy(quantity = 1), fresh))
        meals.upsert(edit)
        assertThat(stock(batch.id).quantity).isEqualTo(3)
        pantry.consumeOne(batch.id)
        meals.delete(saved.id)
        assertThat(stock(batch.id).quantity).isEqualTo(3)
        assertThat(meals.allRecords()).isEmpty()
    }

    @Test
    fun secondBatchShortageRollsBackMealAndFirstBatch() = runTest {
        val mid = merchant()
        val a = pantry.upsert(draft(mid, "吐司", "toast", 2, null))
        val b = pantry.upsert(draft(mid, "牛奶", "milk", 1, null))
        val request = MealRecordDraft(items = listOf(
            MealLine("吐司", merchantId = mid, pantryBatchId = a.id),
            MealLine("牛奶", merchantId = mid, pantryBatchId = b.id, quantity = 2),
        ))
        assertThat(runCatching { meals.upsert(request) }.exceptionOrNull()?.message).contains("牛奶")
        assertThat(stock(a.id).quantity).isEqualTo(2)
        assertThat(stock(b.id).quantity).isEqualTo(1)
        assertThat(meals.allRecords()).isEmpty()
    }

    @Test
    fun discountAndWholeMealReviewAreNotCopiedToStores() = runTest {
        val first = merchant()
        val second = merchants.createMerchant(MerchantDraft(
            name = "茶铺", supplyMode = SupplyMode.ON_SITE, channels = emptyList(),
        )).merchant.id
        val saved = meals.upsert(MealRecordDraft(merchantId = first, paidPriceCents = 1500L, reviewNote = "一餐",
            items = listOf(MealLine("饭", merchantId = first, paidPriceCents = 1200L),
                MealLine("茶", merchantId = second, paidPriceCents = 600L), MealLine("冰", merchantId = second, paidPriceCents = 0))))
        val tea = meals.observeRecords(second).first().single()
        assertThat(tea.itemNames).containsExactly("茶", "冰")
        assertThat(tea.reviewNote).isNull()
        assertThat(tea.paidPriceCents).isEqualTo(600L)
        val review = MealReviewAggregator.summarize(listOf(saved), ReviewPeriod.MONTH, clock.nowEpochMillis(),
            clock.zoneId(), mapOf(first to "饭店", second to "茶铺"))
        assertThat(review.merchants.map { it.count }).containsExactly(1, 1)
        assertThat(review.mealSpentCents).isEqualTo(1500L)
        assertThat(saved.lineDifferenceCents).isEqualTo(-300L)
        assertThat(review.merchants.map { it.knownLineTotalCents }).containsExactly(1200L, 600L)
    }

    @Test
    fun independentPurchaseReceivesOnlyOnceAndRollsBackLastReceipt() = runTest {
        val order = pantry.buy("面包店", listOf(DirectPurchaseLine("贝果", 3), DirectPurchaseLine("可颂", 2)), 5000, false)
        val partial = pantry.receive(order, listOf(2, 2))
        assertThat(runCatching { pantry.receive(order, listOf(2, 2)) }.isFailure).isTrue()
        clock.advanceByMillis(1)
        val full = pantry.receive(partial, listOf(1, 0))
        assertThat(full.pending).isFalse()
        pantry.undoReceipt(full)
        assertThat(pantry.observeAll().first().sumOf { it.quantity }).isEqualTo(4)
        assertThat(pantry.observePurchases().first().single()).isEqualTo(partial)
        val summary = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.MONTH,
            clock.nowEpochMillis(), clock.zoneId(), emptyMap(), pantry = pantry.observeAll().first(), direct = listOf(partial))
        assertThat(summary.spentCents).isEqualTo(5000L)
    }

    @Test
    fun consumedLinesResolveOnlyWithinSourceAndKeepExactBatchValueSeparateFromSpending() = runTest {
        val mid = merchant()
        val menu = com.campuseats.storage.db.MenuItemEntity(
            id = "menu", merchantId = mid, placeId = null, name = "原味贝果", aliases = listOf("贝果"),
            referencePriceCents = 1900L, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        )
        database.menuItemDao().insert(menu)
        val batch = pantry.upsert(draft(mid, "贝果", "a", 3, null).copy(
            purchasedQuantity = 3, allocatedPaidCents = 1000L, referencePriceCents = 333L,
        ))
        repeat(3) { pantry.consumeOne(batch.id) }
        val ids = List(3) { batch.id }
        val lines = pantry.linesForConsumption(ids)
        assertThat(lines.map { it.menuItemId }).containsExactly("menu", "menu", "menu")
        assertThat(lines.map { it.consumeValueCents }).containsExactly(334L, 333L, 333L)
        assertThat(lines.all { it.paidPriceCents == null }).isTrue()
        val record = meals.upsert(MealRecordDraft(merchantId = mid, items = lines))
        assertThat(record.paidPriceCents).isNull()
        assertThat(pantry.linesForConsumption(ids)).isEmpty()
        assertThat(stock(batch.id).quantity).isEqualTo(0)
        val summary = MealReviewAggregator.summarize(
            listOf(record), ReviewPeriod.MONTH, clock.nowEpochMillis(), clock.zoneId(), emptyMap(),
            pantry = pantry.observeAll().first(),
        )
        assertThat(summary.spentCents).isEqualTo(1000L)
        assertThat(summary.consumedValueCents).isEqualTo(1000L)

        database.menuItemDao().insert(menu.copy(id = "different", name = "巧克力贝果"))
        val free = pantry.upsert(draft(mid, "贝果", "b", 1, null).copy(referencePriceCents = 0L))
        val unknown = pantry.upsert(draft(null, "原味贝果", "c", 1, null).copy(sourceLabel = "家里"))
        pantry.consumeOne(free.id)
        pantry.consumeOne(unknown.id)
        val other = pantry.linesForConsumption(listOf(free.id, unknown.id))
        assertThat(other).hasSize(2)
        assertThat(other.all { it.menuItemId == null }).isTrue()
        assertThat(other.first().consumeValueCents).isEqualTo(0L)
        assertThat(other.last().consumeValueCents).isNull()
    }

    @Test
    fun partialMealKeepsReviewAfterUndo() = runTest {
        val mid = merchant()
        val a = pantry.upsert(draft(mid, "贝果", "a", quantity = 5, expiresOn = null))
        val b = pantry.upsert(draft(mid, "可颂", "b", quantity = 2, expiresOn = null))
        pantry.consumeOne(a.id)
        pantry.consumeOne(b.id)
        val lines = pantry.linesForConsumption(listOf(a.id))
        val record = meals.upsert(com.campuseats.storage.MealRecordDraft(
            merchantId = mid, items = lines, reviewNote = "好吃",
        ))
        assertThat(stock("a").quantity).isEqualTo(4)
        assertThat(pantry.undoRound(listOf(a.id, b.id))).isTrue()
        assertThat(stock("a").quantity).isEqualTo(5)
        assertThat(stock("b").quantity).isEqualTo(2)
        val after = meals.allRecords().single { it.id == record.id }
        assertThat(after.reviewNote).isEqualTo("好吃")
        assertThat(after.items.single().consumeId).isNull()
    }

    @Test
    fun undoDoesNotResurrectYesterday() = runTest {
        val item = pantry.upsert(draft(merchant(), "贝果", "a", quantity = 5, expiresOn = null))
        pantry.consumeFromGroup(listOf(item), null)
        clock.advanceByMillis(86400000)
        pantry.consumeFromGroup(listOf(item), null)
        assertThat(pantry.undoPantryGroup(item.id)).isTrue()
        assertThat(stock("a").quantity).isEqualTo(4)
    }

    @Test
    fun `group consume defaults to earliest expiring non-expired batch`() = runTest {
        val mid = merchant()
        val today = clock.today().toEpochDay().toInt()
        val early = pantry.upsert(draft(mid, "贝果", "a", quantity = 3, expiresOn = today + 1))
        val late = pantry.upsert(draft(mid, "贝果", "b", quantity = 3, expiresOn = today + 3))

        pantry.consumeFromGroup(listOf(early, late), preferredItemId = null)

        assertThat(stock("a").quantity).isEqualTo(2)
        assertThat(stock("b").quantity).isEqualTo(3)
    }

    @Test
    fun `group consume skips expired batch and picks next fresh one`() = runTest {
        val mid = merchant()
        val today = clock.today().toEpochDay().toInt()
        val expired = pantry.upsert(draft(mid, "贝果", "a", quantity = 2, expiresOn = today - 1))
        val fresh = pantry.upsert(draft(mid, "贝果", "b", quantity = 3, expiresOn = today + 3))

        pantry.consumeFromGroup(listOf(expired, fresh), preferredItemId = null)

        assertThat(stock("a").quantity).isEqualTo(2)
        assertThat(stock("b").quantity).isEqualTo(2)
    }

    @Test
    fun `group consume preferred batch overrides EFEF default`() = runTest {
        val mid = merchant()
        val today = clock.today().toEpochDay().toInt()
        val early = pantry.upsert(draft(mid, "贝果", "a", quantity = 3, expiresOn = today + 1))
        val late = pantry.upsert(draft(mid, "贝果", "b", quantity = 3, expiresOn = today + 3))

        pantry.consumeFromGroup(listOf(early, late), preferredItemId = late.id)

        assertThat(stock("a").quantity).isEqualTo(3)
        assertThat(stock("b").quantity).isEqualTo(2)
    }

    @Test
    fun `group undo restores both batches to baseline after cross-batch decrements`() = runTest {
        val mid = merchant()
        val today = clock.today().toEpochDay().toInt()
        val early = pantry.upsert(draft(mid, "贝果", "a", quantity = 1, expiresOn = today + 1))
        val late = pantry.upsert(draft(mid, "贝果", "b", quantity = 3, expiresOn = today + 3))

        // 连减两次跨两批：先扣最早到期批至归零，第二次落到第二批。
        pantry.consumeFromGroup(listOf(early, late), preferredItemId = null)
        pantry.consumeFromGroup(listOf(early, late), preferredItemId = null)
        assertThat(stock("a").quantity).isEqualTo(0)
        assertThat(stock("b").quantity).isEqualTo(2)

        assertThat(pantry.undoPantryGroup(early.id)).isTrue()

        val restored = pantry.observeAll().first()
        assertThat(restored.single { it.id == "a" }.quantity).isEqualTo(1)
        assertThat(restored.single { it.id == "b" }.quantity).isEqualTo(3)
        assertThat(restored.single { it.id == "a" }.depletedAtEpochMillis).isNull()
        assertThat(restored.single { it.id == "a" }.lastAdjustReason).isNull()
    }

    @Test
    fun `undoing a partial consumption retains an earlier adjustment reason`() = runTest {
        val item = pantry.upsert(draft(merchant(), "牛奶", "m", quantity = 3, expiresOn = null))
        pantry.adjustQuantity(item, newQuantity = 2, reason = PantryConsumeReason.GIFTED)
        pantry.consumeOne(item.id)
        assertThat(pantry.undoLastConsumption(item.id)).isTrue()
        assertThat(stock("m").quantity).isEqualTo(2)
        assertThat(stock("m").lastAdjustReason).isEqualTo(PantryConsumeReason.GIFTED)
    }

    @Test
    fun `adjust gifted or discarded records reason and writes no meal record`() = runTest {
        val mid = merchant()
        val item = pantry.upsert(draft(mid, "牛奶", "m", quantity = 4, expiresOn = null))

        val gifted = pantry.adjustQuantity(item, newQuantity = 2, reason = PantryConsumeReason.GIFTED)
        assertThat(gifted.quantity).isEqualTo(2)
        assertThat(gifted.consumedQuantity).isEqualTo(2L)
        assertThat(gifted.lastAdjustReason).isEqualTo(PantryConsumeReason.GIFTED)
        assertThat(PantryConsumeReason.GIFTED.recordsMeal).isFalse()

        val current = stock("m")
        val discarded = pantry.adjustQuantity(current, newQuantity = 1, reason = PantryConsumeReason.DISCARDED)
        assertThat(discarded.lastAdjustReason).isEqualTo(PantryConsumeReason.DISCARDED)
        assertThat(PantryConsumeReason.DISCARDED.recordsMeal).isFalse()

        // 赠送 / 丢弃路径不经过用餐记录仓库；断言结束后仍无任何用餐记录写入。
        assertThat(meals.allRecords()).isEmpty()
    }

    @Test
    fun `adjust eaten reason marks meal-eligible`() = runTest {
        val mid = merchant()
        val item = pantry.upsert(draft(mid, "牛奶", "m", quantity = 3, expiresOn = null))

        val eaten = pantry.adjustQuantity(item, newQuantity = 1, reason = PantryConsumeReason.EATEN)
        assertThat(eaten.lastAdjustReason).isEqualTo(PantryConsumeReason.EATEN)
        assertThat(PantryConsumeReason.EATEN.recordsMeal).isTrue()
    }

    @Test
    fun `adjust allows zero rejects negative and stale draft without partial stock change`() = runTest {
        val mid = merchant()
        val item = pantry.upsert(draft(mid, "牛奶", "m", quantity = 4, expiresOn = null))

        assertThat(runCatching { pantry.adjustQuantity(item, -1, PantryConsumeReason.ADJUSTED) }.isFailure).isTrue()

        // 先扣减一份：再传入扣减前的旧快照属于陈旧草稿，事务内应拒绝且不改动现货。
        pantry.consumeOne(item.id)
        assertThat(runCatching { pantry.adjustQuantity(item, 2, PantryConsumeReason.ADJUSTED) }.isFailure).isTrue()

        val current = stock("m")
        assertThat(current.quantity).isEqualTo(3)
        assertThat(current.consumedQuantity).isEqualTo(1L)

        // #672 允许将余量直接校准到 0 并标记耗尽。
        val depleted = pantry.adjustQuantity(current, 0, PantryConsumeReason.ADJUSTED)
        assertThat(depleted.quantity).isEqualTo(0)
        assertThat(depleted.consumedQuantity).isEqualTo(4L)
        assertThat(depleted.depletedAtEpochMillis).isNotNull()
    }

    @Test
    fun `snapshot persists across repository restart and group undo restores`() = runTest {
        val mid = merchant()
        val today = clock.today().toEpochDay().toInt()
        val early = pantry.upsert(draft(mid, "贝果", "a", quantity = 2, expiresOn = today + 1))
        val late = pantry.upsert(draft(mid, "贝果", "b", quantity = 3, expiresOn = today + 3))
        pantry.consumeFromGroup(listOf(early, late), preferredItemId = null)

        // 模拟进程重启：在同一数据库上新建仓库实例，待撤销快照仍可恢复。
        val reopened = PantryRepository(database, clock)
        assertThat(reopened.undoPantryGroup(early.id)).isTrue()

        val restored = reopened.observeAll().first()
        assertThat(restored.single { it.id == "a" }.quantity).isEqualTo(2)
        assertThat(restored.single { it.id == "b" }.quantity).isEqualTo(3)
    }

    @Test
    fun `unknown persisted reason falls back to adjusted and old data stays null`() {
        assertThat(PantryConsumeReason.fromRaw("GARBAGE")).isEqualTo(PantryConsumeReason.ADJUSTED)
        assertThat(PantryConsumeReason.fromRaw(null)).isEqualTo(PantryConsumeReason.ADJUSTED)
        assertThat(PantryConsumeReason.fromRaw("GIFTED")).isEqualTo(PantryConsumeReason.GIFTED)
    }

    private suspend fun stock(id: String): PantryItem =
        pantry.observeAll().first().single { it.id == id }

    @Test
    fun reducingEarlierPortionsKeepsOriginalRounding() = runTest {
        val mid = merchant()
        val batch = pantry.upsert(draft(mid, "贝果", "bread", 4, null).copy(
            purchasedQuantity = 4, allocatedPaidCents = 1001L,
        ))
        val line = MealLine("贝果", merchantId = mid, pantryBatchId = batch.id)
        val saved = meals.upsert(MealRecordDraft(items = listOf(line.copy(quantity = 2))))
        meals.upsert(MealRecordDraft(items = listOf(line)))
        val edited = meals.upsert(MealRecordDraft(id = saved.id, items = listOf(saved.items.single().copy(quantity = 1))))
        assertThat(edited.items.single().consumeValueCents).isEqualTo(251L)
        assertThat(stock(batch.id).quantity).isEqualTo(2)
    }
}
