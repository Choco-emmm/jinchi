package com.campuseats.storage

import com.campuseats.storage.db.CatalogImport
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DishDetailComposerTest {

    private fun merchant(
        id: String,
        name: String,
        supplyMode: SupplyMode = SupplyMode.ON_SITE,
        venueKind: OnSiteKind = OnSiteKind.CANTEEN,
        school: String? = null,
        campus: String? = null,
        canteen: String? = null,
        floor: String? = null,
        stall: String? = null,
    ) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = supplyMode,
            venueKind = venueKind,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            school = school,
            campus = campus,
            canteen = canteen,
            floor = floor,
            stall = stall,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = 1,
            updatedAtEpochMillis = 1,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun record(
        id: String,
        merchantId: String?,
        items: List<String>,
        paidPriceCents: Long? = null,
        sentiment: MealSentiment? = null,
        reviewNote: String? = null,
        stall: String? = null,
        eatenAt: Long? = 1_000L,
        merchantNameSnapshot: String? = null,
    ) = MealRecord(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        eatenAtEpochMillis = eatenAt,
        mealSlot = MealSlot.LUNCH,
        itemNames = items,
        paidPriceCents = paidPriceCents,
        couponNote = null,
        sentiment = sentiment,
        reviewNote = reviewNote,
        photoPaths = emptyList(),
        merchantNameSnapshot = merchantNameSnapshot,
        stall = stall,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    private fun pantry(
        id: String,
        itemName: String,
        quantity: Int,
        merchantId: String? = null,
        sourceLabel: String? = null,
        referencePriceCents: Long? = null,
        depletedAtEpochMillis: Long? = null,
        updatedAt: Long = 1,
    ) = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        quantity = quantity,
        unit = "盒",
        storageType = PantryStorageType.FRIDGE,
        producedOnEpochDay = null,
        expiresOnEpochDay = null,
        referencePriceCents = referencePriceCents,
        sourceOrderId = null,
        note = null,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = depletedAtEpochMillis,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = updatedAt,
    )

    @Test
    fun dishDetailAggregatesSourceLocationPriceReviewHistoryAndTrackedTags() {
        val canteen = merchant(
            id = "c1", name = "三饭", school = "广东工业大学", campus = "大学城校区",
            canteen = "三饭", floor = "二楼", stall = "泰岛蛋",
        )
        val other = merchant(id = "m2", name = "外卖店", supplyMode = SupplyMode.DELIVERY)
        val records = listOf(
            record("r1", "c1", listOf("泰式打抛饭"), paidPriceCents = 1800, eatenAt = 1_000L),
            record(
                "r2", "c1", listOf(" 泰式打抛饭 "), paidPriceCents = 2000,
                sentiment = MealSentiment.GOOD, reviewNote = "香", stall = "泰岛蛋", eatenAt = 2_000L,
            ),
            record("r3", "m2", listOf("泰式打抛饭"), paidPriceCents = 9999, eatenAt = 3_000L),
        )
        val tracked = listOf(
            TrackedItem("t1", "c1", "泰式打抛饭", TrackedItemTag.STAPLE, "15 元", 1, 1),
        )
        val imports = listOf(
            CatalogImport("w1", "e1", "c1", 2, "广东工业大学", "大学城校区", "广工食堂攻略", "小明", "{}"),
        )

        val detail = DishDetailComposer.compose(
            dishName = "泰式打抛饭",
            merchantId = "c1",
            records = records,
            trackedItems = tracked,
            pantryItems = emptyList(),
            merchants = listOf(canteen, other),
            catalogImports = imports,
        )

        assertThat(detail.sourceLabel).isEqualTo("同校清单《广工食堂攻略》 · 小明")
        assertThat(detail.locationText).isEqualTo("广东工业大学 · 大学城校区 · 三饭 · 二楼 · 泰岛蛋")
        assertThat(detail.merchantId).isEqualTo("c1")
        // 最近一条记录优先（2000），其它商家记录被排除。
        assertThat(detail.referencePriceCents).isEqualTo(2000L)
        assertThat(detail.pricedRecordCount).isEqualTo(2)
        assertThat(detail.targetPriceNote).isEqualTo("15 元")
        assertThat(detail.tags).containsExactly(TrackedItemTag.STAPLE)
        assertThat(detail.reviews).hasSize(1)
        assertThat(detail.reviews.single().note).isEqualTo("香")
        assertThat(detail.reviews.single().sentiment).isEqualTo(MealSentiment.GOOD)
        assertThat(detail.mealHistory.map { it.recordId }).containsExactly("r2", "r1").inOrder()
        assertThat(detail.mealHistory.map { it.merchantId }).doesNotContain("m2")
        assertThat(detail.recordCount).isEqualTo(2)
        assertThat(detail.hasMerchant).isTrue()
    }

    @Test
    fun commodityDetailUsesPantrySourceAndWorksWithoutMerchant() {
        val items = listOf(
            pantry("p1", "纯牛奶", 3, sourceLabel = "山姆代购", referencePriceCents = 499, updatedAt = 2),
            pantry("p2", "纯牛奶", 0, sourceLabel = "山姆代购", referencePriceCents = 450, depletedAtEpochMillis = 10),
        )
        val detail = DishDetailComposer.compose(
            dishName = "纯牛奶",
            merchantId = null,
            records = emptyList(),
            trackedItems = emptyList(),
            pantryItems = items,
            merchants = emptyList(),
        )
        assertThat(detail.hasMerchant).isFalse()
        assertThat(detail.sourceText).isEqualTo("山姆代购")
        assertThat(detail.referencePriceCents).isEqualTo(499L)
        assertThat(detail.stockQuantity).isEqualTo(3)
        assertThat(detail.pantryHistory).hasSize(2)
        assertThat(detail.pantryHistory.first().inStock).isTrue()
        assertThat(detail.hasAnyEvidence).isTrue()
    }

    @Test
    fun unknownDishIsEmptyButStillRendersAsOwnRecord() {
        val detail = DishDetailComposer.compose(
            dishName = "  查无此菜 ",
            merchantId = null,
            records = emptyList(),
            trackedItems = emptyList(),
            pantryItems = emptyList(),
            merchants = emptyList(),
        )
        assertThat(detail.dishName).isEqualTo("查无此菜")
        assertThat(detail.hasAnyEvidence).isFalse()
        assertThat(detail.referencePriceCents).isNull()
        assertThat(detail.sourceText).isEqualTo("我的记录")
        assertThat(detail.locationText).isNull()
        assertThat(detail.hasMerchant).isFalse()
    }

    @Test
    fun alternativeSnapshotRetainsOnlyNecessaryFieldsAndNoStoreCreation() {
        val detail = DishDetailComposer.compose(
            dishName = "泰式打抛饭",
            merchantId = null,
            records = emptyList(),
            trackedItems = emptyList(),
            pantryItems = emptyList(),
            merchants = emptyList(),
        )
        val alternative = detail.toAlternative(day = 100L, slot = MealSlot.DINNER, nowEpochMillis = 123L)
        assertThat(alternative.day).isEqualTo(100L)
        assertThat(alternative.slot).isEqualTo(MealSlot.DINNER)
        assertThat(alternative.dishName).isEqualTo("泰式打抛饭")
        assertThat(alternative.merchantId).isNull()
        assertThat(alternative.createdAtEpochMillis).isEqualTo(123L)
    }
}