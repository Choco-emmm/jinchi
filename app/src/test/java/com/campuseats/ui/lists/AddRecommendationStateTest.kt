package com.campuseats.ui.lists

import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.storage.MealLine
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AddRecommendationStateTest {

    private fun syntheticCatalog(count: Int): RulePackCatalog {
        val choices = (1..count).map { index ->
            val mode = when (index % 3) {
                0 -> SupplyMode.CAMPUS_GROUP_MEAL
                1 -> SupplyMode.ON_SITE
                else -> SupplyMode.RETAIL_BRAND
            }
            val groupLabel = if (index <= 10) "广工A组" else "大学城B组"
            RulePackChoice(
                id = "m-$index",
                merchant = RulePackMerchant(
                    name = "测试商家$index",
                    supplyMode = mode.code,
                    aliases = listOf("alias$index", groupLabel, if (index % 5 == 0) "招牌店" else "日常店"),
                ),
                availablePoints = emptyList(),
            )
        }
        return RulePackCatalog(choices = choices, updatedAtEpochMillis = 1_760_000_000_000L)
    }

    private fun syntheticPlaces(): List<Place> = listOf(
        Place(
            id = "canteen-3",
            name = "三饭食堂",
            kind = PlaceKind.CANTEEN,
            aliases = listOf("第三饭堂", "三饭"),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        Place(
            id = "stall-3-thai",
            name = "泰岛蛋",
            kind = PlaceKind.STALL,
            parentCanteenId = "canteen-3",
            floor = "二楼",
            stallNumber = "B08",
            aliases = listOf("打抛饭档口"),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        Place(
            id = "drink-lemon",
            name = "青柠茶铺",
            kind = PlaceKind.DRINK_SHOP,
            aliases = listOf("柠檬茶"),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
    )

    private fun syntheticMenuItems(): List<MenuItem> = listOf(
        MenuItem(
            id = "item-1",
            merchantId = "m-1",
            placeId = "stall-3-thai",
            name = "招牌打抛饭",
            aliases = listOf("泰式肉碎饭"),
            referencePriceCents = 1500L,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        MenuItem(
            id = "item-2",
            merchantId = "m-2",
            name = "冰鲜柠檬茶",
            aliases = listOf("鸭屎香柠茶"),
            referencePriceCents = 950L,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
    )

    private val dinner = MealRecord(
        id = "r", merchantId = "m-1", channelEntryId = null, eatenAtEpochMillis = 1_760_000_000_000L,
        mealSlot = null, itemNames = emptyList(), paidPriceCents = null, couponNote = "私人优惠",
        sentiment = null, reviewNote = "整餐评价", photoPaths = listOf("private.jpg"),
        items = listOf(
            MealLine("同名单品", menuItemId = "item-1", reviewNote = "第一道菜"),
            MealLine("同名单品", menuItemId = "item-2", reviewNote = "第二道菜"),
        ),
        createdAtEpochMillis = 0L, updatedAtEpochMillis = 0L,
    )

    @Test
    fun earlierReviewsAreScopedByIdAndOnlySelectedTextIsCopied() {
        val records = listOf(dinner, dinner.copy(id = "gift", gifted = true))
        assertThat(records.reviewsFor(ReviewSubject.Merchant("m-1")).single().text).isEqualTo("整餐评价")
        assertThat(records.reviewsFor(ReviewSubject.Merchant("m-2"))).isEmpty()
        val itemReviews = records.reviewsFor(ReviewSubject.Item("item-2"))
        assertThat(itemReviews.single().text).isEqualTo("第二道菜")
        assertThat(itemReviews.single().time).isEqualTo(dinner.eatenAtEpochMillis)
        assertThat(records.reviewsFor(ReviewSubject.Item("unknown"))).isEmpty()
        val state = AddRecommendationState(
            newPrivateDraft("我的"), catalog = syntheticCatalog(2), menuItems = syntheticMenuItems(),
            records = records, activeSource = AddRecommendationSource.RECENT,
        )
        val dish = state.visiblePersonalRows().single { it.key == "item:item-2" }
        val added = state.togglePersonal(dish).applyToDraft().updatedDraft
        assertThat(added.merchants.keys).contains("m-2")
        assertThat(added.recommendations.single().reason).isEmpty()
        assertThat(added.toString()).doesNotContain("private.jpg")
        assertThat(added.toString()).doesNotContain("私人优惠")
        val rewritten = added.recommendations.single().copy(reason = itemReviews.single().text + "，推荐")
        assertThat(rewritten.reason).isEqualTo("第二道菜，推荐")
        assertThat(dinner.items.last().reviewNote).isEqualTo("第二道菜")
    }

    @Test
    fun favoritesAndRecentSelectionsAreSharedWithLocalTabsAndDistinctAcrossWorks() {
        val favorite = FavoriteMenuItem("work-1", "推荐", "x", ListRecommendation.KIND_ITEM, "同名单品")
        val initial = AddRecommendationState(
            newPrivateDraft("我的"), catalog = syntheticCatalog(2), menuItems = syntheticMenuItems(),
            records = listOf(dinner), favorites = listOf(
                favorite, favorite.copy(workId = "work-2"),
                favorite.copy(workId = "local:item", recommendationId = "item-1"),
            ), activeSource = AddRecommendationSource.FAVORITES,
        )
        val all = initial.selectAllVisible()
        assertThat(all.pendingCount()).isEqualTo(3)
        val recent = all.copy(activeSource = AddRecommendationSource.RECENT, searchQuery = "招牌打抛饭")
        assertThat(recent.visiblePersonalRows().single().checked).isTrue()
        assertThat(recent.selectAllVisible().pendingCount()).isEqualTo(3)
        assertThat(recent.clearVisibleSelection().pendingCount()).isEqualTo(2)
        val draft = recent.applyToDraft().updatedDraft
        assertThat(draft.recommendations.map { it.id }.distinct()).hasSize(3)
        assertThat(initial.copy(existingDraft = draft).selectAllVisible().pendingCount()).isEqualTo(0)
        assertThat(initial.existingDraft.recommendations).isEmpty()
    }

    @Test
    fun catalog25_searchByNameAndAlias_preservesCrossSourceSelections() {
        val catalog = syntheticCatalog(25)
        val places = syntheticPlaces()
        val items = syntheticMenuItems()
        val draft = newPrivateDraft("25家测试食单")

        var state = AddRecommendationState(
            existingDraft = draft,
            catalog = catalog,
            places = places,
            menuItems = items,
        )

        // 搜索别名命中 5 家（5/10/15/20/25）
        state = state.copy(searchQuery = "招牌店")
        assertThat(state.visibleMerchants().map { it.id })
            .containsExactly("m-5", "m-10", "m-15", "m-20", "m-25")
        state = state.toggleMerchant("m-5")

        // 切换到场所并按别名搜档口
        state = state.copy(activeSource = AddRecommendationSource.PLACES, searchQuery = "打抛饭档口")
        assertThat(state.visiblePlaces().map { it.id }).containsExactly("stall-3-thai")
        state = state.togglePlace("stall-3-thai")

        // 切换到现有单品并按别名搜索
        state = state.copy(activeSource = AddRecommendationSource.MENU_ITEMS, searchQuery = "鸭屎香")
        assertThat(state.visibleMenuItems().map { it.id }).containsExactly("item-2")
        state = state.toggleMenuItem("item-2")

        // 切换到手写未建档并添加一条（默认不写入本机商家库）
        state = state.copy(activeSource = AddRecommendationSource.MANUAL)
        state = state.addManualEntry(
            ManualRecommendationEntry(
                id = "manual-1",
                name = "巷口糖水铺",
                priceText = "8元",
                reason = "绿豆沙绵密",
            ),
        )

        assertThat(state.pendingCount()).isEqualTo(4)

        val result = state.applyToDraft(draft)
        assertThat(result.addedCount).isEqualTo(4)
        assertThat(result.merchantsToSaveToLibrary).isEmpty()
        assertThat(result.updatedDraft.merchants.keys).containsExactly("m-5", "stall-3-thai", "m-2")

        val addedStall = result.updatedDraft.merchants["stall-3-thai"]!!
        assertThat(addedStall.entryKind).isEqualTo(ENTRY_KIND_PLACE)
        assertThat(addedStall.placeKind).isEqualTo(PlaceKind.STALL.code)
        assertThat(addedStall.parentCanteenId).isEqualTo("canteen-3")
        assertThat(addedStall.canteen).isEqualTo("三饭食堂")

        assertThat(result.updatedDraft.recommendations.map { it.name })
            .containsExactly("冰鲜柠檬茶", "巷口糖水铺")
        assertThat(result.updatedDraft.recommendations.first { it.sourceMenuItemId == "item-2" }.priceText)
            .isEqualTo("9.50元")
    }

    @Test
    fun catalog50_selectAllAndClearCurrentOnlyAffectVisibleFilteredResults() {
        val catalog = syntheticCatalog(50)
        val places = syntheticPlaces()
        val items = syntheticMenuItems()
        val draft = newPrivateDraft("50家批量测试")

        var state = AddRecommendationState(
            existingDraft = draft,
            catalog = catalog,
            places = places,
            menuItems = items,
        )

        // 先选中 1 个场所与 1 个单品
        state = state
            .togglePlace("canteen-3")
            .toggleMenuItem("item-1")

        // 筛选出广工A组（1..10）并全选当前结果
        state = state.copy(activeSource = AddRecommendationSource.MERCHANTS, searchQuery = "广工A组")
        assertThat(state.visibleMerchants()).hasSize(10)
        state = state.selectAllVisible()
        assertThat(state.pendingCount()).isEqualTo(12)

        // 再筛选到 alias1（匹配 alias1, alias10..alias19），执行「取消当前选择」
        state = state.copy(searchQuery = "alias1")
        val clearedIds = state.visibleMerchants().map { it.id }.toSet()
        assertThat(clearedIds).containsAtLeast("m-1", "m-10", "m-15")
        state = state.clearVisibleSelection()

        // 被隐藏的 m-2..m-9 以及其他来源的 canteen-3、item-1 必须全部保留！
        assertThat(state.selectedMerchantIds)
            .containsExactly("m-2", "m-3", "m-4", "m-5", "m-6", "m-7", "m-8", "m-9")
        assertThat(state.selectedPlaceIds).containsExactly("canteen-3")
        assertThat(state.selectedMenuItemIds).containsExactly("item-1")
        assertThat(state.pendingCount()).isEqualTo(10)
    }

    @Test
    fun dedupAndAlreadyInDraftDetectionPreventDoubleAdding() {
        val catalog = syntheticCatalog(25)
        val places = syntheticPlaces()
        val items = syntheticMenuItems()
        val existingDraft = newPrivateDraft("已有内容食单").copy(
            merchants = mapOf(
                "m-1" to catalog.choices.first { it.id == "m-1" }.merchant,
                "stall-3-thai" to places.first { it.id == "stall-3-thai" }.toRulePackMerchant("三饭食堂"),
            ),
            recommendations = listOf(
                ListRecommendation(
                    id = "menu-item:item-1",
                    kind = ListRecommendation.KIND_ITEM,
                    name = "招牌打抛饭",
                    sourceMenuItemId = "item-1",
                    sourcePlaceId = "stall-3-thai",
                ),
            ),
        )

        val state = AddRecommendationState(
            existingDraft = existingDraft,
            catalog = catalog,
            places = places,
            menuItems = items,
        )

        assertThat(state.isMerchantInDraft(catalog.choices.first { it.id == "m-1" })).isTrue()
        assertThat(state.isPlaceInDraft(places.first { it.id == "stall-3-thai" })).isTrue()
        assertThat(state.isMenuItemInDraft(items.first { it.id == "item-1" })).isTrue()

        // 全选当前结果应自动跳过已在食单中的 m-1
        val selectedAll = state.selectAllVisible()
        assertThat(selectedAll.selectedMerchantIds).doesNotContain("m-1")
        assertThat(selectedAll.selectedMerchantIds).hasSize(24)

        val firstApply = selectedAll.applyToDraft(existingDraft)
        assertThat(firstApply.addedCount).isEqualTo(24)

        // 再次应用相同选择，增量必须为 0
        val secondApply = selectedAll.applyToDraft(firstApply.updatedDraft)
        assertThat(secondApply.addedCount).isEqualTo(0)
        assertThat(secondApply.updatedDraft.merchants).hasSize(firstApply.updatedDraft.merchants.size)
    }

    @Test
    fun manualEntryOnlyExportsToLocalMerchantLibraryWhenExplicitlyChecked() {
        val draft = newPrivateDraft("手写隔离测试")
        val state = AddRecommendationState(existingDraft = draft)
            .addManualEntry(
                ManualRecommendationEntry(
                    id = "manual-only-draft",
                    name = "临时推荐小摊",
                    saveToLocalMerchantLibrary = false,
                ),
            )
            .addManualEntry(
                ManualRecommendationEntry(
                    id = "manual-save-lib",
                    name = "值得建档的新店",
                    saveToLocalMerchantLibrary = true,
                ),
            )

        val result = state.applyToDraft(draft)
        assertThat(result.addedCount).isEqualTo(2)
        assertThat(result.updatedDraft.recommendations.map { it.name })
            .containsExactly("临时推荐小摊", "值得建档的新店")
        assertThat(result.merchantsToSaveToLibrary.map { it.id })
            .containsExactly("manual-save-lib")
    }
}
