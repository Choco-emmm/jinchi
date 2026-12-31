package com.campuseats.campus

import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.normalizeListRecommendations
import com.campuseats.storage.backup.validated
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ListRecommendationsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun work(recommendations: List<ListRecommendation> = emptyList()) = CatalogWork(
        id = "work-1", school = "广东工业大学", campus = "大学城校区", name = "期末续命食单",
        author = "阿明", note = "只推荐我常点的", contentVersion = 1, updated = 100,
        schemaVersion = 2, senderAppVersion = AppVersion(10012, "1.0.12"),
        merchants = listOf(
            CatalogMerchant("m-1", "泰岛蛋"),
            CatalogMerchant("m-2", "三饭"),
            CatalogMerchant("m-3", "兰州拉面"),
        ),
        recommendations = recommendations,
    )

    @Test
    fun ambiguousNamesNeverExpandTheImportScope() {
        val same = work().copy(merchants = listOf(CatalogMerchant("a", "小店"), CatalogMerchant("b", "小店")))
        assertThat(sourceEntryIdsFor(same, ListRecommendation(name = "面", merchantName = "小店"))).isEmpty()
    }

    @Test
    fun normalize_trimsAndDropsBlankNames_andPublicCopyHidesLocalSourceIds() {
        val raw = listOf(
            ListRecommendation(
                id = "r-1", kind = ListRecommendation.KIND_ITEM, name = " 泰式打抛饭 ",
                merchantName = " 泰岛蛋 ", priceText = " ¥12 ",
                reason = " 香 ", coverIllustration = " rice-bowl ",
                sourceMenuItemId = "local-item", sourcePlaceId = "local-place",
            ),
            ListRecommendation(id = "r-2", name = "   "),
        )
        val normalized = normalizeListRecommendations(raw)
        assertThat(normalized).hasSize(1)
        assertThat(normalized.single().name).isEqualTo("泰式打抛饭")
        assertThat(normalized.single().merchantName).isEqualTo("泰岛蛋")
        assertThat(normalized.single().reason).isEqualTo("香")
        assertThat(normalized.single().coverIllustration).isEqualTo("rice-bowl")
        val published = normalized.single().publicCopy()
        assertThat(published.sourceMenuItemId).isNull()
        assertThat(published.sourcePlaceId).isNull()
        assertThat(published.name).isEqualTo("泰式打抛饭")
    }

    @Test
    fun normalize_keepsPublicSupplyModeAndGroupBuyInfoWithinLimit() {
        val longInfo = "线上团购 · 正在接单 · 取餐点 东区门口".repeat(30)
        val normalized = normalizeListRecommendations(
            listOf(
                ListRecommendation(
                    id = "r-1", kind = ListRecommendation.KIND_ITEM, name = "贝果",
                    merchantName = "面包房", supplyMode = "ONLINE_GROUP_BUY",
                    groupBuyInfo = "  $longInfo  ",
                )
            )
        ).single()
        assertThat(normalized.supplyMode).isEqualTo("ONLINE_GROUP_BUY")
        assertThat(normalized.groupBuyInfo).hasLength(240)
        assertThat(normalized.publicCopy().groupBuyInfo).isEqualTo(normalized.groupBuyInfo)
        assertThat(normalized.publicCopy().supplyMode).isEqualTo("ONLINE_GROUP_BUY")
    }

    @Test
    fun sourceImport_onlyResolvesSourceEntriesForItemOrPlace() {
        val item = ListRecommendation(
            id = "r-item", kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭", merchantName = "泰岛蛋",
        )
        val place = ListRecommendation(
            id = "r-place", kind = ListRecommendation.KIND_PLACE, name = "三饭", placeName = "三饭",
        )
        assertThat(sourceEntryIdsFor(work(), item)).containsExactly("m-1")
        assertThat(sourceEntryIdsFor(work(), place)).containsExactly("m-2")
        val orphan = item.copy(merchantName = "不存在的店")
        assertThat(sourceEntryIdsFor(work(), orphan)).isEmpty()
    }

    @Test
    fun flipDeck_usesRecommendationsFirst_oldListFallsBackToMerchants() {
        val rec = ListRecommendation(
            id = "r-item", kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭",
            merchantName = "泰岛蛋", priceText = "¥12", reason = "锅气足",
        )
        val deck = flipCandidates(work(listOf(rec)))
        assertThat(deck).hasSize(1)
        assertThat(deck.single().title).isEqualTo("泰式打抛饭")
        assertThat(deck.single().reason).isEqualTo("锅气足")
        assertThat(deck.single().sourceEntryIds).containsExactly("m-1")

        val oldDeck = flipCandidates(work())
        assertThat(oldDeck.map { it.title }).containsExactly("泰岛蛋", "三饭", "兰州拉面").inOrder()
    }

    @Test
    fun favoriteStore_togglesSingleItemWithoutWholeListImport() = runBlocking {
        val store = MenuItemFavoriteStore(File(temp.root, "favorites"))
        val rec = ListRecommendation(
            id = "r-item", kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭",
            merchantName = "泰岛蛋", priceText = "¥12", reason = "锅气足",
            sourceMenuItemId = "local-item",
        )
        val favorite = favoriteMenuItemFrom(work(listOf(rec)), rec, now = 1234)
        assertThat(store.toggle(favorite)).isTrue()
        assertThat(store.isFavorite("work-1", "r-item")).isTrue()
        assertThat(store.list()).hasSize(1)
        val stored = store.list().single()
        assertThat(stored.name).isEqualTo("泰式打抛饭")
        assertThat(stored.recommendationId).isEqualTo("r-item")
        assertThat(stored.workId).isEqualTo("work-1")
        // 只保存单品收藏快照：不生成商家关注记录。
        assertThat(File(temp.root, "favorites").listFiles()!!.map { it.name }.none { it.contains("follow") }).isTrue()
        assertThat(store.toggle(favorite)).isFalse()
        assertThat(store.list()).isEmpty()
    }

    @Test
    fun rulePack_oldJsonWithoutRecommendationsDecodesEmpty_andItemOnlyPackValidates() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacy = json.decodeFromString<RulePack>(
            """{"type":"CAMPUS_RULE_PACK","schemaVersion":2,"updatedAtEpochMillis":1,"merchants":[],"name":"旧食单"}"""
        )
        assertThat(legacy.recommendations).isEmpty()
        val itemOnly = legacy.copy(
            schemaVersion = 2,
            recommendations = listOf(
                ListRecommendation(
                    id = "r-item", kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭",
                    merchantName = "泰岛蛋", reason = "锅气足",
                )
            ),
        )
        val validated = itemOnly.validated()
        assertThat(validated.recommendations).hasSize(1)
        assertThat(validated.recommendations.single().sourceMenuItemId).isNull()
        val roundtrip = json.decodeFromString<RulePack>(json.encodeToString(RulePack.serializer(), validated))
        assertThat(roundtrip.recommendations.single().name).isEqualTo("泰式打抛饭")
    }
}