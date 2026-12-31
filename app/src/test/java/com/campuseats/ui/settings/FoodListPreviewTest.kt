package com.campuseats.ui.settings

import com.campuseats.campus.CatalogEntry
import com.campuseats.storage.backup.RecommendedDish
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FoodListPreviewTest {
    @Test fun interleavedShopsRemainInTheirChaptersAndKeepAuthorOrderWithinEach() {
        val order = listOf("shop:a", "shop:b", "rec:1", "shop:c", "shop:d")
        val sections = mapOf("shop:a" to "正餐", "shop:b" to "面包", "shop:c" to "正餐", "rec:1" to "正餐")
        val grouped = readerChapterOrder(order, listOf("面包", "正餐"), sections)
        assertThat(grouped.keys).containsExactly("shop:b", "shop:a", "rec:1", "shop:c", "shop:d").inOrder()
        assertThat(grouped["shop:d"]).isEqualTo("未分组")
        assertThat(readerChapterOrder(order, emptyList(), emptyMap())).isEmpty()
    }

    @Test fun merchantRowsPreferDishAndPreciseLocationOverDuplicateCampus() {
        val entry = CatalogEntry("m1", "小馆", canteen = "三饭", floor = "二楼",
            recommendedDish = RecommendedDish("泰式打抛饭", "¥12", "三饭二楼"))
        assertThat(entry.previewSubtitle(emptyList())).isEqualTo("泰式打抛饭 · 三饭二楼")
        assertThat(entry.previewArt().dish).isEqualTo("泰式打抛饭")
        assertThat(entry.previewArt().merchantView).isFalse()
        assertThat(entry.previewArt().merchantId).isNull()
    }

    @Test fun merchantWithoutDishShowsRelevantPickupOrIntroAndNoInventedDish() {
        val entry = CatalogEntry("m1", "妈妈的味道", publicIntro = "每日午晚两餐")
        assertThat(entry.previewSubtitle(listOf("午餐 08:00 开订 → 10:50 截单", "取餐 · 东门")))
            .isEqualTo("午餐 10:50 截单 · 东门")
        assertThat(entry.previewSubtitle(emptyList())).isEqualTo("每日午晚两餐")
        assertThat(entry.copy(publicIntro = null).previewSubtitle(emptyList())).isEmpty()
        assertThat(entry.previewArt().merchantView).isTrue()
        assertThat(entry.previewArt().dish).isEmpty()
    }
}
