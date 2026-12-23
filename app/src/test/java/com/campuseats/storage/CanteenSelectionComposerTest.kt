package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CanteenSelectionComposerTest {

    private fun place(
        id: String,
        name: String,
        kind: PlaceKind,
        parentCanteenId: String? = null,
        merchantId: String? = null,
        floor: String? = null,
    ) = Place(
        id = id,
        name = name,
        kind = kind,
        school = "广工",
        campus = "龙洞",
        floor = floor,
        parentCanteenId = parentCanteenId,
        merchantId = merchantId,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    private fun record(
        id: String,
        merchantId: String? = null,
        placeId: String? = null,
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
        placeId = placeId,
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    @Test
    fun canteenSelectionListsStallsAndDishesInsideThatCanteenOnly() {
        val canteen = place("c1", "三饭", PlaceKind.CANTEEN)
        val stallThai = place("s1", "泰岛蛋", PlaceKind.STALL, "c1", merchantId = "merchant-thai", floor = "二楼")
        val stallNorthwest = place("s2", "西北面", PlaceKind.STALL, "c1")
        val otherCanteen = place("c2", "四饭", PlaceKind.CANTEEN)
        val records = listOf(
            record("r1", "merchant-thai", "s1", listOf("泰式打抛饭", "冬阴功"), 1800, "泰岛蛋", 2_000L),
            record("r2", null, "s2", listOf("泰式打抛饭"), 2000, "西北面", 3_000L),
            record("r3", null, "s2", listOf("肉夹馍"), 1200, "西北面", 1_500L),
            record("r4", null, "c2", listOf("麻辣烫"), 1600, "麻辣烫", 4_000L),
        )
        val tracked = listOf(
            TrackedItem("t1", "merchant-thai", "芒果糯米饭", TrackedItemTag.WANT_TO_TRY, null, 1, 1),
        )

        val selection = CanteenSelectionComposer.compose(
            canteen = canteen,
            stalls = listOf(stallThai, stallNorthwest),
            records = records,
            trackedItems = tracked,
        )

        assertThat(selection.canteenLabel).isEqualTo("三饭")
        assertThat(selection.stalls.map { it.name }).containsExactly("泰岛蛋", "西北面")
        val thai = selection.stalls.first { it.name == "泰岛蛋" }
        assertThat(thai.placeId).isEqualTo("s1")
        assertThat(thai.merchantId).isEqualTo("merchant-thai")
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
        // 最近一条记录（r2，2000 分）优先，且只统计该食堂相关场所。
        assertThat(thaiRice.referencePriceCents).isEqualTo(2000L)

        assertThat(selection.dishesForStall("s1").map { it.name })
            .containsExactly("泰式打抛饭", "冬阴功", "芒果糯米饭")
        assertThat(selection.dishesForStall("s2").map { it.name })
            .containsExactly("泰式打抛饭", "肉夹馍")
        assertThat(selection.dishesForStall(null)).hasSize(4)
    }

    @Test
    fun recordsFromOtherCanteenAreIgnoredByPlaceId() {
        val canteen = place("c1", "三饭", PlaceKind.CANTEEN)
        val stall = place("s1", "泰岛蛋", PlaceKind.STALL, "c1")
        val records = listOf(
            record("r1", null, "c2", listOf("麻辣烫"), 1600),
            record("r2", null, "s1", listOf("冬阴功"), 1800),
        )

        val selection = CanteenSelectionComposer.compose(
            canteen = canteen,
            stalls = listOf(stall),
            records = records,
            trackedItems = emptyList(),
        )

        assertThat(selection.dishes.map { it.name }).containsExactly("冬阴功")
        assertThat(selection.dishesForStall("s1").map { it.name }).containsExactly("冬阴功")
    }

    @Test
    fun canteenWithoutRecordsIsEmptyGracefully() {
        val canteen = place("c1", "三饭", PlaceKind.CANTEEN)
        val selection = CanteenSelectionComposer.compose(
            canteen = canteen,
            stalls = emptyList(),
            records = emptyList(),
            trackedItems = emptyList(),
        )
        assertThat(selection.stalls).isEmpty()
        assertThat(selection.dishes).isEmpty()
    }
}
