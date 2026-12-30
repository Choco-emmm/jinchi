package com.campuseats.ui.settings

import com.campuseats.campus.CatalogEntry
import com.campuseats.storage.backup.RecommendedDish
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FoodListPreviewTest {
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
