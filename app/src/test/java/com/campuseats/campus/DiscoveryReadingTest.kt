package com.campuseats.campus

import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DiscoveryReadingTest {
    private val work = CatalogWork("a", "大学", "东区", "吃饭", "小橘", "", 1, 1_760_000_000,
        2, AppVersion(2, "2"), listOf(CatalogMerchant("1","米饭店")),
        items = listOf(CatalogEntry("1", "米饭店", aliases = listOf("金饭碗"), supplyMode = "CAMPUS_GROUP_MEAL",
            recommendedDish = RecommendedDish("鸡肉", "12元", mealPeriods = listOf("LUNCH")))))

    @Test fun rankingRespectsLocationBeforePopularity() {
        val any = work.copy(id = "b", scopeKind = SCOPE_ANYWHERE, importCount = 999)
        val all = listOf(any, work, work.copy(id = "c", campus = "西区"), work)
        assertThat(rankDiscovery(all, SavedHomeLocation.Unset, 0)).containsExactly(any)
        assertThat(rankDiscovery(all, SavedHomeLocation.Campus(SelectedCampus("大学","东区")), 0))
            .containsExactly(work, any).inOrder()
    }

    @Test fun combinedKeywordsRespectDishAndPriceEvidence() {
        assertThat(work.searchEntries("米饭").single().kind).isEqualTo(HitKind.SHOP)
        assertThat(work.searchEntries("东区 金饭碗 午餐 15元以内 鸡肉").single().title).isEqualTo("鸡肉")
        assertThat(work.searchEntries("小饭桌").first().kind).isEqualTo(HitKind.SHOP)
        assertThat(work.searchEntries("拼饭")).isNotEmpty()
        assertThat(work.searchEntries("10元以内")).isEmpty()
        assertThat(work.copy(items = emptyList()).searchEntries("米饭").single().kind).isEqualTo(HitKind.SHOP)
        assertThat(work.copy(items = emptyList()).searchEntries("12元")).isEmpty()
    }

    @Test fun pickupRulesStayWithTheirCampus() {
        val entry = work.items.single().copy(pickupPoints = listOf("默认"),
            campusDeliveryRules = listOf(
                CampusDeliveryRule("大学", "东区", pickupPoints = listOf("东门")),
                CampusDeliveryRule("大学", "西区", pickupPoints = listOf("西门")),
            ))
        val shown = entry.readingRules(SavedHomeLocation.Campus(SelectedCampus("大学", "东区")))
        assertThat(shown).containsExactly("大学 · 东区", "取餐 · 东门")
        assertThat(entry.readingRules(SavedHomeLocation.Campus(SelectedCampus("学院", "东区")))).isEmpty()
    }
}
