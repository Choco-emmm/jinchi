package com.campuseats.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LaterGroupLinkTest {
    private val shop = ImportedMerchantItem("a", "妈妈的味道", "CAMPUS_GROUP_MEAL", "", true, false)
    private val group = RecommendedGroupCandidate("妈妈的味道广工三群", "微信", 900)
    private fun match(
        granted: Boolean = true, bound: Set<String> = emptySet(), dismissed: Set<String> = emptySet(),
        shops: List<ImportedMerchantItem> = listOf(shop), groups: List<RecommendedGroupCandidate> = listOf(group),
    ) = laterGroupLinks(shops, groups, bound, dismissed, 1000, granted)

    @Test fun anotherGroupCanUseTheSameShopWithoutAuthorGroupName() {
        val suggestion = match().single()
        assertThat(suggestion.merchant.localId).isEqualTo("a")
        assertThat(suggestion.candidates.single().groupName).isEqualTo(group.groupName)
        assertThat(match(false)).isEmpty()
        assertThat(match(bound = setOf("a"))).isEmpty()
        assertThat(match(groups = listOf(group.copy(lastActiveEpochMillis = -200_000_000L)))).isEmpty()
    }

    @Test fun ignoringOneNameAllowsAnotherAndNeverResolvesAmbiguityByGuessing() {
        val another = group.copy(groupName = "妈妈的味道四群")
        val pair = match(groups = listOf(group, another)).single()
        assertThat(pair.confidence).isEqualTo(GroupMatchConfidence.AMBIGUOUS)
        val hide = setOf(laterLinkKey(group.groupName))
        assertThat(match(dismissed = hide)).isEmpty()
        assertThat(match(dismissed = hide, groups = listOf(another)).single().candidates.single()).isEqualTo(another)
        assertThat(match(shops = listOf(shop, shop.copy(localId = "b"))).all {
            it.confidence == GroupMatchConfidence.AMBIGUOUS
        }).isTrue()
    }
}
