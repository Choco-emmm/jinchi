package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CanteenSelectionComposerTest {

    private fun profile(
        id: String,
        name: String,
        canteen: String? = null,
        floor: String? = null,
        stall: String? = null,
    ) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = SupplyMode.ON_SITE,
            venueKind = OnSiteKind.CANTEEN,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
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
        merchantId: String,
        items: List<String>,
        paidPriceCents: Long? = null,
        stall: String? = null,
        eatenAt: Long? = 1_000L,
    ) = MealRecord(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        eatenAtEpochMillis = eatenAt,
        mealSlot = MealSlot.LUNCH,
        itemNames = items,
        paidPriceCents = paidPriceCents,
        couponNote = null,
        sentiment = null,
        reviewNote = null,
        photoPaths = emptyList(),
        stall = stall,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    @Test
    fun canteenSelectionListsStallsAndDishesInsideThatCanteenOnly() {
        val canteen = profile(id = "canteen1", name = "三饭", canteen = "三饭")
        val stall = profile(
            id = "stall1", name = "泰岛蛋", canteen = "三饭", floor = "二楼", stall = "泰岛蛋",
        )
        val otherCanteen = profile(id = "canteen2", name = "四饭", canteen = "四饭")
        val records = listOf(
            record("r1", "stall1", listOf("泰式打抛饭", "冬阴功"), paidPriceCents = 1800, stall = "泰岛蛋", eatenAt = 2_000L),
            record("r2", "canteen1", listOf("泰式打抛饭"), paidPriceCents = 2000, stall = "西北面", eatenAt = 3_000L),
            record("r3", "canteen1", listOf("肉夹馍"), paidPriceCents = 1200, stall = "西北面", eatenAt = 1_500L),
            record("r4", "canteen2", listOf("麻辣烫"), paidPriceCents = 1600, stall = "麻辣烫", eatenAt = 4_000L),
        )
        val tracked = listOf(
            TrackedItem("t1", "stall1", "芒果糯米饭", TrackedItemTag.WANT_TO_TRY, null, 1, 1),
        )

        val selection = CanteenSelectionComposer.compose(
            canteen = canteen,
            merchants = listOf(canteen, stall, otherCanteen),
            records = records,
            trackedItems = tracked,
        )

        assertThat(selection.canteenLabel).isEqualTo("三饭")
        assertThat(selection.stalls.map { it.name }).containsExactly("泰岛蛋", "西北面")
        val thai = selection.stalls.first { it.name == "泰岛蛋" }
        assertThat(thai.merchantId).isEqualTo("stall1")
        assertThat(thai.floor).isEqualTo("二楼")
        assertThat(thai.dishNames).containsExactly("泰式打抛饭", "冬阴功", "芒果糯米饭")
        val northwest = selection.stalls.first { it.name == "西北面" }
        assertThat(northwest.merchantId).isNull()
        assertThat(northwest.dishNames).containsExactly("泰式打抛饭", "肉夹馍")

        val dishNames = selection.dishes.map { it.name }
        assertThat(dishNames).containsExactly("泰式打抛饭", "冬阴功", "肉夹馍", "芒果糯米饭")
        assertThat(dishNames).doesNotContain("麻辣烫")
        val thaiRice = selection.dishes.first { it.name == "泰式打抛饭" }
        assertThat(thaiRice.timesEaten).isEqualTo(2)
        // 最近一条记录（r2，2000 分）优先，且只统计该食堂相关商家。
        assertThat(thaiRice.referencePriceCents).isEqualTo(2000L)

        assertThat(selection.dishesForStall("泰岛蛋").map { it.name })
            .containsExactly("泰式打抛饭", "冬阴功", "芒果糯米饭")
        assertThat(selection.dishesForStall("西北面").map { it.name })
            .containsExactly("泰式打抛饭", "肉夹馍")
        assertThat(selection.dishesForStall(null)).hasSize(4)
    }

    @Test
    fun canteenWithoutRecordsIsEmptyGracefully() {
        val canteen = profile(id = "canteen1", name = "三饭", canteen = "三饭")
        val selection = CanteenSelectionComposer.compose(
            canteen = canteen, merchants = listOf(canteen), records = emptyList(), trackedItems = emptyList(),
        )
        assertThat(selection.stalls).isEmpty()
        assertThat(selection.dishes).isEmpty()
    }
}