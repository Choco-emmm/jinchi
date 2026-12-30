package com.campuseats.campus

import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.kindDisplayLabel
import com.campuseats.ui.settings.localFavorite
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FavoriteToPrivateListSupplyModeTest {
    @Test
    fun onlineGroupBuyMerchantRecommendationShowsOnlineLabelNotPlace() {
        val favorite = localFavorite(
            "merchant", "m-1", "Jingle Bells（及格贝）", "Jingle Bells（及格贝）",
            supplyMode = SupplyMode.ONLINE_BAKERY.code,
        )
        val rec = favorite.privateListRecommendation()

        assertThat(rec.kind).isEqualTo(ListRecommendation.KIND_PLACE)
        assertThat(rec.supplyMode).isEqualTo(SupplyMode.ONLINE_BAKERY.code)
        assertThat(rec.kindDisplayLabel()).isEqualTo("线上团购")
    }

    @Test
    fun legacyDraftRecommendationIsBackfilledFromLocalMerchantId() {
        val legacy = localFavorite("merchant", "m-1", "Jingle Bells（及格贝）", "Jingle Bells（及格贝）")
            .privateListRecommendation()
            .copy(sourceMerchantId = null, supplyMode = null)
        val oldDraft = CampusListDraft(
            id = "draft-1",
            name = "吃什么面包",
            author = "我",
            note = "",
            merchants = emptyMap(),
            recommendations = listOf(legacy),
        )

        val updated = backfillLocalMerchantSupplyModes(
            oldDraft,
            mapOf("m-1" to SupplyMode.ONLINE_BAKERY.code),
        )

        val rec = updated.recommendations.single()
        assertThat(rec.sourceMerchantId).isEqualTo("m-1")
        assertThat(rec.supplyMode).isEqualTo(SupplyMode.ONLINE_BAKERY.code)
        assertThat(rec.kindDisplayLabel()).isEqualTo("线上团购")
    }

    @Test
    fun ordinaryPlaceWithoutSupplyModeStillShowsPlace() {
        val rec = ListRecommendation(
            id = "r-1",
            kind = ListRecommendation.KIND_PLACE,
            name = "南门小吃街",
        )
        assertThat(rec.kindDisplayLabel()).isEqualTo("场所")
    }
}
