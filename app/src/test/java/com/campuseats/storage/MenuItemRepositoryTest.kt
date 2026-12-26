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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MenuItemRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var items: MenuItemRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        items = MenuItemRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun merchant(name: String): String =
        merchants.createMerchant(
            MerchantDraft(name = name, supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        ).merchant.id

    @Test
    fun upsert_createItem_listedUnderMerchant() = runTest {
        val mid = merchant("泰岛蛋")

        val entry = items.upsert(
            MenuItemDraft(merchantId = mid, name = "泰式打抛饭", referencePriceCents = 1200),
        )

        val menu = items.observeMenu(mid).first()
        assertThat(menu.map { it.item.name }).containsExactly("泰式打抛饭")
        assertThat(entry.item.referencePriceCents).isEqualTo(1200)
        assertThat(entry.item.id).isNotEmpty()
    }

    @Test
    fun rename_keepsIdentity_andOptionallyKeepsOldNameAsAlias() = runTest {
        val mid = merchant("泰岛蛋")
        val entry = items.upsert(MenuItemDraft(merchantId = mid, name = "打抛饭"))
        val id = entry.item.id

        items.rename(id, "泰式打抛饭", rememberOldAlias = true)

        val updated = requireNotNull(items.getItem(id))
        assertThat(updated.item.name).isEqualTo("泰式打抛饭")
        assertThat(updated.item.id).isEqualTo(id)
        assertThat(updated.item.aliases).contains("打抛饭")
    }

    @Test
    fun setAliases_replacesAliasList() = runTest {
        val mid = merchant("泰岛蛋")
        val entry = items.upsert(MenuItemDraft(merchantId = mid, name = "椰香鸡饭"))

        items.setAliases(entry.item.id, listOf("鸡饭", " 椰香饭 "))

        val updated = requireNotNull(items.getItem(entry.item.id))
        assertThat(updated.item.aliases).containsExactly("鸡饭", "椰香饭")
    }

    @Test
    fun priceChange_appendsHistory_repeatedValueNotDuplicated() = runTest {
        val mid = merchant("泰岛蛋")
        val entry = items.upsert(MenuItemDraft(merchantId = mid, name = "打抛饭", referencePriceCents = 1200))

        items.setReferencePrice(entry.item.id, 1300)
        items.setReferencePrice(entry.item.id, 1300)
        items.setReferencePrice(entry.item.id, null)

        val history = items.historyForItem(entry.item.id)
        // 1200 建档即记一条；1300 变化追加一条；同值不重复；null 不追加历史。
        assertThat(history.map { it.priceCents }).containsExactly(1300L, 1200L)
        val current = requireNotNull(items.getItem(entry.item.id))
        assertThat(current.item.referencePriceCents).isNull()
    }

    @Test
    fun variantPriceChange_appendsVariantHistory() = runTest {
        val mid = merchant("泰岛蛋")
        val entry = items.upsert(
            MenuItemDraft(
                merchantId = mid,
                name = "奶茶",
                variants = listOf(MenuItemVariantDraft(name = "中杯", referencePriceCents = 800)),
            ),
        )
        val variant = entry.variants.single()

        items.upsertVariant(
            entry.item.id,
            MenuItemVariantDraft(id = variant.id, name = "中杯", referencePriceCents = 900),
        )

        val history = items.historyForItem(entry.item.id)
        // 建档时的 800 已记一条规格历史；改到 900 再追加一条。
        assertThat(history).hasSize(2)
        val variantHistory = history.filter { it.variantId == variant.id }
        assertThat(variantHistory.map { it.priceCents }).containsExactly(800L, 900L).inOrder()
    }

    @Test
    fun similarMatch_withinMerchant_excludesSelf_andCrossMerchantIndependent() = runTest {
        val midA = merchant("商家甲")
        val midB = merchant("商家乙")
        val dishA = items.upsert(MenuItemDraft(merchantId = midA, name = "黄焖鸡米饭"))
        items.upsert(MenuItemDraft(merchantId = midB, name = "黄焖鸡米饭"))

        val similarA = items.findSimilar(midA, "黄焖鸡", aliases = emptyList())
        assertThat(similarA.map { it.id }).containsExactly(dishA.item.id)

        // 跨商家同名互不影响：商家乙查不到商家甲的单品。
        val similarB = items.findSimilar(midB, "不存在的菜")
        assertThat(similarB).isEmpty()

        // 编辑时排除自身。
        assertThat(items.findSimilar(midA, "黄焖鸡米饭", excludeId = dishA.item.id)).isEmpty()
    }

    @Test
    fun similarMatch_aliasEquality_andContains() = runTest {
        val mid = merchant("阿姨厨房")
        val dish = items.upsert(
            MenuItemDraft(merchantId = mid, name = "土豆牛腩饭", aliases = listOf("牛腩饭")),
        )

        assertThat(items.findSimilar(mid, "牛腩饭").map { it.id }).contains(dish.item.id)
        assertThat(items.findSimilar(mid, "土豆牛腩").map { it.id }).contains(dish.item.id)
    }

    @Test
    fun upsert_reconcilesVariants() = runTest {
        val mid = merchant("阿姨厨房")
        val entry = items.upsert(
            MenuItemDraft(
                merchantId = mid,
                name = "双拼饭",
                variants = listOf(
                    MenuItemVariantDraft(name = "半份鸡", referencePriceCents = 1100),
                    MenuItemVariantDraft(name = "半份牛", referencePriceCents = 1300),
                ),
            ),
        )
        val keep = entry.variants.first()

        val updated = items.upsert(
            MenuItemDraft(
                id = entry.item.id,
                merchantId = mid,
                name = "双拼饭",
                variants = listOf(MenuItemVariantDraft(id = keep.id, name = "半份鸡", referencePriceCents = 1100)),
            ),
        )

        assertThat(updated.variants.map { it.name }).containsExactly("半份鸡")
    }
}
