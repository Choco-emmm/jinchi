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
        // 不同商家 / 档口的同名菜独立存在，不跨商家合并。
        assertThat(dishNames).containsExactly("泰式打抛饭", "泰式打抛饭", "冬阴功", "肉夹馍", "芒果糯米饭")
        assertThat(dishNames).doesNotContain("麻辣烫")
        val thaiRiceTh = selection.dishes.first { it.name == "泰式打抛饭" && it.merchantId == "merchant-thai" }
        assertThat(thaiRiceTh.timesEaten).isEqualTo(1)
        assertThat(thaiRiceTh.referencePriceCents).isEqualTo(1800L)
        val thaiRiceNw = selection.dishes.first { it.name == "泰式打抛饭" && it.placeId == "s2" }
        assertThat(thaiRiceNw.timesEaten).isEqualTo(1)
        assertThat(thaiRiceNw.referencePriceCents).isEqualTo(2000L)

        assertThat(selection.dishesForStall("s1").map { it.name })
            .containsExactly("泰式打抛饭", "冬阴功", "芒果糯米饭")
        assertThat(selection.dishesForStall("s2").map { it.name })
            .containsExactly("泰式打抛饭", "肉夹馍")
        assertThat(selection.dishesForStall(null)).hasSize(5)
    }

    @Test
    fun menuItemsAppearPerStallAndKeepStableIdsAcrossMerchants() {
        val canteen = place("c1", "三饭", PlaceKind.CANTEEN)
        val stallA = place("s1", "泰岛蛋", PlaceKind.STALL, "c1", merchantId = "m-a", floor = "二楼")
        val stallB = place("s2", "西北面", PlaceKind.STALL, "c1", merchantId = "m-b")
        val items = listOf(
            MenuItem("i1", "m-a", "s1", "招牌饭", referencePriceCents = 1200, createdAtEpochMillis = 1, updatedAtEpochMillis = 1),
            MenuItem("i2", "m-b", "s2", "招牌饭", referencePriceCents = 1500, createdAtEpochMillis = 1, updatedAtEpochMillis = 1),
        )

        val selection = CanteenSelectionComposer.compose(
            canteen = canteen,
            stalls = listOf(stallA, stallB),
            records = emptyList(),
            trackedItems = emptyList(),
            menuItems = items,
        )

        assertThat(selection.dishes).hasSize(2)
        assertThat(selection.dishes.map { it.menuItemId }).containsExactly("i1", "i2")
        assertThat(selection.dishesForStall("s1").single().menuItemId).isEqualTo("i1")
        assertThat(selection.dishesForStall("s2").single().menuItemId).isEqualTo("i2")
        assertThat(selection.stalls.first { it.placeId == "s1" }.dishNames).containsExactly("招牌饭")
        assertThat(selection.stalls.first { it.placeId == "s2" }.dishNames).containsExactly("招牌饭")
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

    @Test
    fun mixedMealKeepsStallsSeparateAndExcludesOutsideItemsEvenForSameSeller() {
        val hall = place("c", "三饭", PlaceKind.CANTEEN)
        val a = place("a", "面馆", PlaceKind.STALL, "c", "m", "二楼").copy(stallNumber = "03")
        val b = place("b", "饭馆", PlaceKind.STALL, "c", "n")
        val lines = listOf(
            MealLine("鸡蛋", merchantId = "m", placeId = "a", paidPriceCents = 200),
            MealLine("鸡蛋", merchantId = "n", paidPriceCents = 300),
            MealLine("奶茶", merchantId = "m", placeId = "outside", paidPriceCents = 900),
            MealLine("面包", consumeId = "stock"),
        )
        val meal = record("r", "m", "a", lines.map { it.name }, 1300).copy(items = lines, reviewNote = "好")
        val local = requireNotNull(meal.forPlaceScope(setOf("c", "a", "b"), setOf("m", "n")))
        assertThat(local.items.map { it.name }).containsExactly("鸡蛋", "鸡蛋")
        assertThat(local.paidPriceCents).isEqualTo(500L)
        assertThat(local.reviewNote).isNull()
        assertThat(local.merchantId).isNull()
        val dishes = CanteenSelectionComposer.compose(hall, listOf(a,b), listOf(meal), emptyList())
        assertThat(dishes.dishesForStall("a").single().referencePriceCents).isEqualTo(200L)
        assertThat(dishes.dishesForStall("b").single().referencePriceCents).isEqualTo(300L)
        assertThat(a.mealLabel(hall)).isEqualTo("广工 · 龙洞 · 三饭 · 二楼 · 03号 · 面馆")
    }

    @Test
    fun sameSellerAtTwoStallsUsesExplicitLocationAndDoesNotGuessUnknown() {
        val hall = place("c", "三饭", PlaceKind.CANTEEN)
        val a = place("a", "一号", PlaceKind.STALL, "c", "m")
        val b = a.copy(id = "b", name = "二号")
        val meal = record("r", "m", items = listOf("汤", "粥")).copy(items = listOf(
            MealLine("汤", placeId = "a"), MealLine("粥")))
        val selection = CanteenSelectionComposer.compose(hall, listOf(a,b), listOf(meal), emptyList())
        assertThat(selection.dishesForStall("a").single().name).isEqualTo("汤")
        assertThat(selection.dishesForStall("b")).isEmpty()
    }
}
