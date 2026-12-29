package com.campuseats.campus

import com.campuseats.storage.backup.ENTRY_KIND_MERCHANT
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CatalogAggregationTest {

    private fun dish(name: String = "打抛饭", reason: String = "下饭") = RecommendedDish(
        name = name, price = "12 元", location = "二楼", reason = reason,
    )

    private fun entry(
        id: String,
        name: String,
        ruleNote: String? = null,
        publicIntro: String? = null,
        dish: RecommendedDish? = null,
        entryKind: String = ENTRY_KIND_MERCHANT,
        placeId: String? = "shared-site",
        stall: String? = null,
        canteen: String? = null,
        supplyMode: String = "CAMPUS_GROUP_MEAL",
    ) = CatalogEntry(
        id = id, name = name, entryKind = entryKind, placeId = placeId,
        supplyMode = supplyMode, stall = stall, canteen = canteen,
        ruleNote = ruleNote, publicIntro = publicIntro, recommendedDish = dish,
    )

    private fun work(
        id: String,
        author: String,
        updated: Long,
        entries: List<CatalogEntry>,
        school: String = "示例大学",
        campus: String = "北区",
        derivedFrom: DerivedOrigin? = null,
        name: String = "合集",
    ) = CatalogWork(
        id = id, school = school, campus = campus, name = name, author = author,
        note = "", contentVersion = 1, updated = updated, schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current,
        merchants = entries.map { CatalogMerchant(it.id, it.name) },
        derivedFrom = derivedFrom, items = entries,
    )

    @Test fun twoAuthorsSameMerchantKeepBothReasonsProvenanceAndTimes() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "泰岛蛋", ruleNote = "锅气足", dish = dish(reason = "香辣下饭")),
        ))
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "泰岛蛋", ruleNote = "份量足", dish = dish(reason = "价格划算")),
        ))
        val agg = aggregateCatalog(listOf(a, b))
        assertThat(agg.merchants).hasSize(1)
        val place = agg.merchants.single()
        assertThat(place.authorCount).isEqualTo(2)
        assertThat(place.recommenders.map { it.author }).containsExactly("甲", "乙")
        assertThat(place.recommenders.map { it.storeReason }).containsExactly("份量足", "锅气足")
        assertThat(place.recommenders.map { it.workId }).containsExactly("w2", "w1")

        assertThat(place.dishGroups).hasSize(1)
        val dishGroup = place.dishGroups.single()
        assertThat(dishGroup.authorCount).isEqualTo(2)
        assertThat(dishGroup.recommenders.map { it.dishReason }).containsExactly("价格划算", "香辣下饭")
        assertThat(dishGroup.recommenders.map { it.updated }).containsExactly(200L, 100L)
    }

    @Test fun sameAuthorMultipleWorksCountOnceKeepingLatest() {
        val a = work("w1", "甲", 100, listOf(entry("e1", "泰岛蛋", ruleNote = "早期评价")))
        val b = work("w2", "甲", 200, listOf(entry("e2", "泰岛蛋", ruleNote = "最新评价")))
        val agg = aggregateCatalog(listOf(a, b))
        val place = agg.merchants.single()
        assertThat(place.authorCount).isEqualTo(1)
        assertThat(place.recommenders).hasSize(1)
        assertThat(place.recommenders.single().storeReason).isEqualTo("最新评价")
        assertThat(place.recommenders.single().updated).isEqualTo(200)
    }

    @Test fun bareDerivedCopyDoesNotAddRecommenderButOwnRecoDerivedDoes() {
        val origin = work("w1", "甲", 100, listOf(entry("e1", "老张轻食", ruleNote = "团餐稳定")))
        val bareCopy = work(
            "w2", "乙", 150, listOf(entry("e2", "老张轻食")),
            derivedFrom = DerivedOrigin("w1", 1, "甲", "合集"),
        )
        val ownCopy = work(
            "w3", "丙", 180, listOf(entry("e3", "老张轻食", ruleNote = "亲测不错")),
            derivedFrom = DerivedOrigin("w1", 1, "甲", "合集"),
        )
        val agg = aggregateCatalog(listOf(origin, bareCopy, ownCopy))
        val place = agg.merchants.single()
        assertThat(place.authorCount).isEqualTo(2)
        assertThat(place.recommenders.map { it.author }).containsExactly("丙", "甲")
        assertThat(place.recommenders.none { it.derived && it.storeReason.isBlank() }).isTrue()
    }

    @Test fun dishOnlyEntryDoesNotImplyWholeStoreRecommendation() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "老张轻食", dish = dish(reason = "贝果好吃")),
        ))
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "老张轻食", ruleNote = "整店值得一试"),
        ))
        val agg = aggregateCatalog(listOf(a, b))
        val place = agg.merchants.single()
        // 只有乙对整店给出推荐；甲只是推荐了单品，不计入商家推荐人数。
        assertThat(place.authorCount).isEqualTo(1)
        assertThat(place.recommenders.single().author).isEqualTo("乙")
        // 菜品视角仍保留甲的单品观点。
        assertThat(place.dishGroups.single().authorCount).isEqualTo(1)
        assertThat(place.dishGroups.single().recommenders.single().author).isEqualTo("甲")
    }

    @Test fun sameNameMissingIdentityOrDifferentSitesStaySeparate() {
        val works = listOf(null, null, "east", "west").mapIndexed { index, place ->
            work("w$index", "甲", 100L, listOf(entry("e1", "茶铺", placeId = place)))
        }
        assertThat(aggregateCatalog(works).merchants).hasSize(4)
    }

    @Test fun copiedReasonsDoNotCountTwiceAndNamesDoNotIdentifyAuthors() {
        val original = work("w1", "小明", 100, listOf(entry("e1", "茶铺", ruleNote = "好喝", dish = dish())))
            .copy(authorKey = "a")
        val copy = original.copy(id = "w2", authorKey = "b", derivedFrom = DerivedOrigin("w1", 1, "小明", "茶铺"))
        val copied = aggregateCatalog(listOf(original, copy))
        assertThat(copied.merchants.single().authorCount).isEqualTo(1)
        assertThat(copied.dishes.single().authorCount).isEqualTo(1)
        val other = copy.copy(derivedFrom = null)
        assertThat(aggregateCatalog(listOf(original, other)).merchants.single().authorCount).isEqualTo(2)
    }

    @Test fun sameNameDifferentCampusStaySeparate() {
        val a = work("w1", "甲", 100, listOf(entry("e1", "同名品牌")), campus = "北区")
        val b = work("w2", "乙", 200, listOf(entry("e2", "同名品牌")), campus = "南区")
        val agg = aggregateCatalog(listOf(a, b))
        assertThat(agg.merchants).hasSize(2)
        assertThat(agg.merchants.map { it.campus }).containsExactly("北区", "南区")
    }

    @Test fun sameNameDifferentStallBranchesStaySeparate() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "蜜雪", stall = "一楼", supplyMode = "DELIVERY"),
        ))
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "蜜雪", stall = "二楼", supplyMode = "DELIVERY"),
        ))
        val agg = aggregateCatalog(listOf(a, b))
        assertThat(agg.merchants).hasSize(2)
    }

    @Test fun placesGroupByStablePlaceIdAndNotText() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "三饭", ruleNote = "窗口干净", entryKind = ENTRY_KIND_PLACE, placeId = "place-1"),
        ))
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "三饭", ruleNote = "出餐快", entryKind = ENTRY_KIND_PLACE, placeId = "place-1"),
        ))
        val c = work("w3", "丙", 300, listOf(
            entry("e3", "三饭", ruleNote = "另一家", entryKind = ENTRY_KIND_PLACE, placeId = "place-2"),
        ))
        val agg = aggregateCatalog(listOf(a, b, c))
        assertThat(agg.merchants).hasSize(2)
        assertThat(agg.merchants.first { it.placeId == "place-1" }.authorCount).isEqualTo(2)
        assertThat(agg.merchants.first { it.placeId == "place-2" }.authorCount).isEqualTo(1)
    }

    @Test fun bareCopyOnlyGroupIsDroppedWithoutCrash() {
        val bare = work(
            "w1", "乙", 150, listOf(entry("e1", "无名小店")),
            derivedFrom = DerivedOrigin("w0", 1, "甲", "合集"),
        )
        val agg = aggregateCatalog(listOf(bare))
        assertThat(agg.merchants).isEmpty()
        assertThat(agg.dishes).isEmpty()
    }

    @Test fun legacyWorksWithoutItemsAggregateToEmpty() {
        val legacy = CatalogWork(
            id = "w1", school = "示例大学", campus = "北区", name = "旧清单", author = "甲",
            note = "", contentVersion = 1, updated = 100, schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current, merchants = listOf(CatalogMerchant("e1", "饭团")),
        )
        val agg = aggregateCatalog(listOf(legacy))
        assertThat(agg.merchants).isEmpty()
        assertThat(agg.dishes).isEmpty()
    }

    @Test fun queryFiltersMerchantAndDishNames() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "泰岛蛋", ruleNote = "锅气足", dish = dish("打抛饭", "下饭")),
        ))
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "轻食屋", ruleNote = "健康", dish = dish("藜麦沙拉", "清爽")),
        ))
        val all = aggregateCatalog(listOf(a, b))
        assertThat(all.merchants).hasSize(2)
        assertThat(aggregateCatalog(listOf(a, b), "打抛饭").dishes).hasSize(1)
        assertThat(aggregateCatalog(listOf(a, b), "泰岛蛋").merchants).hasSize(1)
        assertThat(aggregateCatalog(listOf(a, b), "不存在的店").merchants).isEmpty()
    }
}
