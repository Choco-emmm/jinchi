package com.campuseats.campus

import com.campuseats.storage.MenuItem
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FoodListLinkedMerchantTest {
    @get:Rule val folder = TemporaryFolder()

    private val bakery = RulePackMerchant(
        name = "Jingle Bells",
        supplyMode = SupplyMode.ONLINE_BAKERY.code,
        publicIntro = "线上团购面包",
    )
    private val catalog = RulePackCatalog(
        choices = listOf(RulePackChoice("jb", bakery, emptyList())),
        updatedAtEpochMillis = 1,
    )
    private val bread = MenuItem(
        id = "bread-1",
        merchantId = "jb",
        placeId = null,
        name = "贝果",
        aliases = emptyList(),
        referencePriceCents = 1200,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )
    private val breadRec = ListRecommendation(
        id = "menu-item:bread-1",
        kind = ListRecommendation.KIND_ITEM,
        name = "贝果",
        merchantName = "Jingle Bells",
        sourceMenuItemId = "bread-1",
        sourceMerchantId = null,
    )
    private val draft = CampusListDraft(
        id = UUID.randomUUID().toString(),
        name = "面包吃什么",
        author = "",
        note = "",
        merchants = emptyMap(),
        recommendations = listOf(breadRec),
    )

    @Test
    fun linkLocalMerchantsAddsOnlineGroupBuyMerchantAndPublicSummary() {
        val linked = linkLocalMerchants(
            draft,
            catalog,
            menuItems = listOf(bread),
            groupBuyInfoByMerchant = mapOf("jb" to "线上团购 · 正在接单，12月31日截单"),
        )
        assertThat(linked.merchants.keys).containsExactly("jb")
        val rec = linked.recommendations.single()
        assertThat(rec.supplyMode).isEqualTo(SupplyMode.ONLINE_BAKERY.code)
        assertThat(rec.groupBuyInfo).isEqualTo("线上团购 · 正在接单，12月31日截单")
        assertThat(linkLocalMerchants(linked, catalog, listOf(bread))).isEqualTo(linked)
    }

    @Test
    fun linkLocalMerchantsPromotesLegacyBlankLocalMerchantRecommendation() = runBlocking {
        val favorite = FavoriteMenuItem(
            workId = "local:merchant", workName = "我的商家", recommendationId = "jb",
            kind = ListRecommendation.KIND_PLACE, name = "Jingle Bells", merchantName = "Jingle Bells",
        )
        val legacy = draft.copy(recommendations = listOf(favorite.privateListRecommendation()))
        val linked = linkLocalMerchants(legacy, catalog)
        assertThat(linked.merchants.keys).containsExactly("jb")
        assertThat(linked.recommendations).isEmpty()
    }

    @Test
    fun addFavoriteToDraftLinksLocalItemAndMerchantEntries() = runBlocking {
        val store = CampusListDraftStore(folder.root.resolve("drafts"))
        val favorite = FavoriteMenuItem(
            workId = "local:item", workName = "我的单品", recommendationId = "bread-1",
            kind = ListRecommendation.KIND_ITEM, name = "贝果", merchantName = "Jingle Bells",
        )
        val link = LinkedLocalMerchant("jb", bakery)
        assertThat(
            store.addFavoriteToDraft(
                favorite, null, "面包吃什么", null, 1,
                recommendation = breadRec.copy(supplyMode = SupplyMode.ONLINE_BAKERY.code, groupBuyInfo = "线上团购"),
                linkedMerchant = link,
            ),
        ).isTrue()
        val created = store.list().single()
        assertThat(created.merchants.keys).containsExactly("jb")
        assertThat(created.recommendations.single().sourceMenuItemId).isEqualTo("bread-1")

        val merchantFavorite = FavoriteMenuItem(
            workId = "local:merchant", workName = "我的商家", recommendationId = "jb",
            kind = ListRecommendation.KIND_PLACE, name = "Jingle Bells", merchantName = "Jingle Bells",
            supplyMode = SupplyMode.ONLINE_BAKERY.code,
        )
        assertThat(
            store.addFavoriteToDraft(merchantFavorite, created.id, "", null, 2, linkedMerchant = link),
        ).isFalse()
        assertThat(store.addFavoriteToDraft(merchantFavorite, created.id, "", null, 3, linkedMerchant = link)).isFalse()
        val updated = store.list().single()
        assertThat(updated.merchants.keys).containsExactly("jb")
        assertThat(updated.recommendations).hasSize(1)

        val merchantOnly = store.createPrivate("只加商家", 4)
        assertThat(
            store.addFavoriteToDraft(merchantFavorite, merchantOnly.id, "", null, 5, linkedMerchant = link),
        ).isTrue()
        val saved = store.list().single { it.id == merchantOnly.id }
        assertThat(saved.merchants.keys).containsExactly("jb")
        assertThat(saved.recommendations).isEmpty()
    }
}
