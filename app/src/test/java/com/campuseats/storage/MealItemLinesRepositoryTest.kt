package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #561 记餐关联单品与金额边界 + #564 单品短评与整餐评价分离。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealItemLinesRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var menuItems: MenuItemRepository
    private lateinit var repository: MealRecordRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        menuItems = MenuItemRepository(database, clock)
        repository = MealRecordRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun createMerchant(name: String): MerchantProfile = merchants.createMerchant(
        MerchantDraft(
            name = name,
            supplyMode = SupplyMode.ON_SITE,
            channels = emptyList(),
        )
    )

    private suspend fun createItem(merchantId: String, name: String, price: Long? = 1200): MenuItem =
        menuItems.upsert(
            MenuItemDraft(
                merchantId = merchantId,
                name = name,
                referencePriceCents = price,
            )
        ).item

    @Test
    fun multiLineRecord_keepsLineDetailsSeparateFromWholeMealReviewAndPrice() = runTest {
        val merchant = createMerchant("泰岛蛋")
        val item = createItem(merchant.merchant.id, "泰式打抛饭", 1200)

        val saved = repository.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("ignored legacy name"),
                paidPriceCents = 3000,
                sentiment = MealSentiment.GOOD,
                reviewNote = "整餐分量很足",
                items = listOf(
                    MealLine(
                        name = "泰式打抛饭",
                        menuItemId = item.id,
                        variantName = "加辣",
                        quantity = 1,
                        paidPriceCents = 1200,
                        sentiment = MealSentiment.GOOD,
                        reviewNote = "打抛叶很香",
                    ),
                    MealLine(
                        name = "冬阴功汤",
                        quantity = 1,
                        paidPriceCents = null,
                        sentiment = null,
                        reviewNote = null,
                    ),
                ),
            )
        )

        assertThat(saved.itemNames).containsExactly("泰式打抛饭", "冬阴功汤").inOrder()
        assertThat(saved.paidPriceCents).isEqualTo(3000L)
        assertThat(saved.reviewNote).isEqualTo("整餐分量很足")
        assertThat(saved.sentiment).isEqualTo(MealSentiment.GOOD)
        assertThat(saved.items).hasSize(2)
        assertThat(saved.items[0].menuItemId).isEqualTo(item.id)
        assertThat(saved.items[0].variantName).isEqualTo("加辣")
        assertThat(saved.items[0].paidPriceCents).isEqualTo(1200L)
        assertThat(saved.items[0].reviewNote).isEqualTo("打抛叶很香")
        // 未填单品实付时保持未知，不把整餐 3000 分摊给第二条明细。
        assertThat(saved.items[1].paidPriceCents).isNull()
        assertThat(saved.items[1].menuItemId).isNull()

        val history = repository.historyForMenuItem(item.id)
        assertThat(history).hasSize(1)
        assertThat(history.first().line.reviewNote).isEqualTo("打抛叶很香")
        // 整餐短评不进入单品短评。
        val candidateTexts = MealItemReviewCopy.candidates(history)
        assertThat(candidateTexts).contains("打抛叶很香")
        assertThat(candidateTexts).doesNotContain("整餐分量很足")
    }

    @Test
    fun wholeMealPriceOnly_doesNotAllocateOrInventLinePrices() = runTest {
        val merchant = createMerchant("自选餐")
        val saved = repository.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                paidPriceCents = 1800,
                items = listOf(MealLine("青菜"), MealLine("鸡腿")),
            )
        )
        assertThat(saved.paidPriceCents).isEqualTo(1800L)
        assertThat(saved.items.map { it.paidPriceCents }).containsExactly(null, null)
    }

    @Test
    fun history_isIsolatedByItemIdAcrossMerchants_andUpdatesAfterEditDelete() = runTest {
        val merchantA = createMerchant("商家甲")
        val merchantB = createMerchant("商家乙")
        val itemA = createItem(merchantA.merchant.id, "泰式打抛饭")
        val itemB = createItem(merchantB.merchant.id, "泰式打抛饭")

        val recordA = repository.upsert(
            MealRecordDraft(
                merchantId = merchantA.merchant.id,
                eatenAtEpochMillis = 1000L,
                items = listOf(MealLine("泰式打抛饭", menuItemId = itemA.id, paidPriceCents = 1200)),
            )
        )
        val recordB = repository.upsert(
            MealRecordDraft(
                merchantId = merchantB.merchant.id,
                eatenAtEpochMillis = 2000L,
                items = listOf(MealLine("泰式打抛饭", menuItemId = itemB.id, paidPriceCents = 1500)),
            )
        )

        assertThat(repository.historyForMenuItem(itemA.id).map { it.line.paidPriceCents }).containsExactly(1200L)
        assertThat(repository.historyForMenuItem(itemB.id).map { it.line.paidPriceCents }).containsExactly(1500L)

        repository.upsert(
            MealRecordDraft(
                id = recordA.id,
                merchantId = merchantA.merchant.id,
                eatenAtEpochMillis = 1000L,
                items = listOf(MealLine("泰式打抛饭", menuItemId = itemA.id, paidPriceCents = 1300)),
            )
        )
        assertThat(repository.historyForMenuItem(itemA.id).map { it.line.paidPriceCents }).containsExactly(1300L)
        assertThat(repository.historyForMenuItem(itemB.id).map { it.line.paidPriceCents }).containsExactly(1500L)

        repository.delete(recordA.id)
        assertThat(repository.historyForMenuItem(itemA.id)).isEmpty()
        assertThat(repository.historyForMenuItem(itemB.id)).hasSize(1)
        assertThat(recordB.id).isNotEmpty()
    }

    @Test
    fun legacyNameOnlyRecord_staysReadableWithoutInventingLines() = runTest {
        val merchant = createMerchant("老记录商家")
        val saved = repository.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("绿豆沙"),
                sentiment = MealSentiment.BAD,
                reviewNote = "整餐偏甜",
            )
        )
        assertThat(saved.items).isEmpty()
        assertThat(saved.displayLines.map { it.name }).containsExactly("绿豆沙")
        assertThat(saved.displayLines.single().menuItemId).isNull()
        assertThat(saved.displayLines.single().paidPriceCents).isNull()
        assertThat(saved.displayLines.single().sentiment).isNull()
        assertThat(saved.displayLines.single().reviewNote).isNull()
        assertThat(saved.reviewNote).isEqualTo("整餐偏甜")
        assertThat(saved.sentiment).isEqualTo(MealSentiment.BAD)
    }

    @Test
    fun reviewCopy_isIndependentSnapshotAfterSourceRecordDeleted() = runTest {
        val merchant = createMerchant("推荐商家")
        val item = createItem(merchant.merchant.id, "泰式打抛饭")
        val record = repository.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                items = listOf(
                    MealLine(
                        name = "泰式打抛饭",
                        menuItemId = item.id,
                        sentiment = MealSentiment.GOOD,
                        reviewNote = "打抛叶很香，推荐微辣",
                    )
                ),
            )
        )
        val copied = MealItemReviewCopy.copyAsReason(
            MealItemReviewCopy.candidates(repository.historyForMenuItem(item.id)).first()
        )
        repository.delete(record.id)
        assertThat(copied).isEqualTo("打抛叶很香，推荐微辣")
        assertThat(MealItemReviewCopy.candidates(repository.historyForMenuItem(item.id))).isEmpty()
    }
}