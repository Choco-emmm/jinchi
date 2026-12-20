package com.campuseats.storage.backup

import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RulePackFilterTest {
    private fun choice(
        id: String,
        name: String,
        mode: String,
        aliases: List<String> = emptyList(),
        groups: List<String> = emptyList(),
        stance: MerchantStance = MerchantStance.TO_EXPLORE,
        archived: Boolean = false,
    ) = RulePackChoice(
        id = id,
        merchant = RulePackMerchant(name = name, supplyMode = mode, aliases = aliases, groups = groups),
        availablePoints = emptyList(),
        stance = stance,
        isArchived = archived,
    )

    private val catalog = RulePackCatalog(
        choices = listOf(
            choice(
                "beili", "北理雪媚娘", "CAMPUS_GROUP_MEAL", aliases = listOf("雪媚娘"),
                groups = listOf("甜品", "夜宵"), stance = MerchantStance.FAVORITE,
            ),
            choice(
                "chaoshan", "潮汕姐弟甜品屋", "ONLINE_BAKERY", aliases = listOf("潮汕甜品"),
                groups = listOf("甜品"),
            ),
            choice(
                "breakfast", "老街早餐", "DELIVERY", groups = listOf("早点"),
                stance = MerchantStance.AVOID, archived = true,
            ),
            choice(
                "store", "街角便利店", "RETAIL_BRAND", aliases = listOf("MILK"),
                stance = MerchantStance.NEUTRAL,
            ),
        ),
        updatedAtEpochMillis = 1L,
    )

    private fun ids(filter: RulePackFilter) = catalog.filterChoices(filter).map { it.id }

    @Test
    fun defaultFilterHidesArchivedMerchants() {
        assertThat(ids(RulePackFilter())).containsExactly("beili", "chaoshan", "store").inOrder()
    }

    @Test
    fun searchMatchesMerchantNameAndAliasIgnoringCaseAndOuterSpaces() {
        assertThat(ids(RulePackFilter(query = " 雪媚娘 "))).containsExactly("beili")
        assertThat(ids(RulePackFilter(query = "潮汕甜品"))).containsExactly("chaoshan")
        assertThat(ids(RulePackFilter(query = "milk"))).containsExactly("store")
        assertThat(ids(RulePackFilter(query = "不存在"))).isEmpty()
    }

    @Test
    fun supplyModeStanceAndGroupCombineWithSearch() {
        assertThat(ids(RulePackFilter(supplyMode = SupplyMode.CAMPUS_GROUP_MEAL))).containsExactly("beili")
        assertThat(ids(RulePackFilter(supplyMode = SupplyMode.ONLINE_BAKERY))).containsExactly("chaoshan")
        assertThat(ids(RulePackFilter(group = "甜品"))).containsExactly("beili", "chaoshan").inOrder()
        assertThat(ids(RulePackFilter(group = "甜品", query = "潮汕"))).containsExactly("chaoshan")
        assertThat(ids(RulePackFilter(stance = MerchantStance.FAVORITE, supplyMode = SupplyMode.ONLINE_BAKERY))).isEmpty()
        assertThat(ids(RulePackFilter(stance = MerchantStance.AVOID))).isEmpty()
    }

    @Test
    fun includeArchivedRevealsArchivedMerchantsAndEnablesStanceFilter() {
        assertThat(ids(RulePackFilter(includeArchived = true, stance = MerchantStance.AVOID)))
            .containsExactly("breakfast")
        assertThat(ids(RulePackFilter(includeArchived = true, query = "老街")))
            .containsExactly("breakfast")
    }
}