package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

private fun merchant(
    id: String,
    name: String,
    aliases: List<String> = emptyList(),
    notes: String? = null,
    menuText: String? = null,
    groups: List<CustomGroup> = emptyList(),
) = MerchantProfile(
    merchant = Merchant(
        id = id,
        name = name,
        aliases = aliases,
        supplyMode = SupplyMode.DELIVERY,
        stance = MerchantStance.TO_EXPLORE,
        noteUrl = null,
        notes = notes,
        menuText = menuText,
        isArchived = false,
        deletedAtEpochMillis = null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 2L,
    ),
    channels = emptyList(),
    groups = groups,
)

class MerchantSearchTest {

    @Test
    fun matchesNameAndAliasWithReasons() {
        val profile = merchant("m1", "南园团餐", aliases = listOf("南园小吃"))

        val reasons = MerchantMatcher.match(profile, "南园", MerchantSearchContext())

        assertThat(reasons).hasSize(2)
        assertThat(reasons!!.map { it.kind }).containsExactly(MerchantMatchKind.NAME, MerchantMatchKind.ALIAS)
        assertThat(reasons.map { it.label }).contains("别名：南园小吃")
    }

    @Test
    fun matchesGroupMenuHistorySourceAndNote() {
        val group = CustomGroup(id = "g1", name = "聚餐", sortOrder = 0, createdAtEpochMillis = 0L)
        val profile = merchant(
            id = "m2",
            name = "泰岛蛋",
            groups = listOf(group),
            notes = "备注：不辣",
            menuText = "泰式奶茶\n冬阴功汤",
        )
        val context = MerchantSearchContext(
            productNames = mapOf("m2" to listOf("椰浆饭")),
            sourceNames = mapOf("m2" to listOf("泰岛蛋接龙群")),
        )

        assertThat(MerchantMatcher.match(profile, "聚餐", context)!!.first().kind)
            .isEqualTo(MerchantMatchKind.GROUP)
        assertThat(MerchantMatcher.match(profile, "奶茶", context)!!.first().label)
            .isEqualTo("主营：泰式奶茶")
        assertThat(MerchantMatcher.match(profile, "椰浆饭", context)!!.first().kind)
            .isEqualTo(MerchantMatchKind.HISTORY)
        assertThat(MerchantMatcher.match(profile, "接龙", context)!!.first().kind)
            .isEqualTo(MerchantMatchKind.SOURCE)
        assertThat(MerchantMatcher.match(profile, "不辣", context)!!.first().kind)
            .isEqualTo(MerchantMatchKind.NOTE)
    }

    @Test
    fun returnsNullWhenNoFieldHits() {
        val profile = merchant("m3", "花溪王")
        val context = MerchantSearchContext(productNames = mapOf("m3" to listOf("牛肉粉")))

        assertThat(MerchantMatcher.match(profile, "奶茶", context)).isNull()
    }

    @Test
    fun emptyQueryReturnsEmptyReasonsWithoutFiltering() {
        val profile = merchant("m4", "花溪王")

        assertThat(MerchantMatcher.match(profile, "   ", MerchantSearchContext())).isEmpty()
    }

    @Test
    fun searchAppliesBaseFiltersAndAttachesReasons() {
        val active = merchant("m5", "南园团餐", aliases = listOf("南园小吃"))
        val archived = merchant("m6", "南园归档")
        val profiles = listOf(active, archived.copy(
            merchant = archived.merchant.copy(isArchived = true)
        ))

        val hits = MerchantMatcher.search(
            profiles,
            MerchantFilter(query = "南园", includeArchived = false),
            MerchantSearchContext(),
        )

        assertThat(hits.map { it.profile.merchant.id }).containsExactly("m5")
        assertThat(hits.first().reasons).isNotEmpty()
    }

    @Test
    fun reasonsAreDeduplicated() {
        val profile = merchant("m7", "花溪王", aliases = listOf("花溪王"))

        val reasons = MerchantMatcher.match(profile, "花溪王", MerchantSearchContext())

        assertThat(reasons!!.map { it.label }).containsNoDuplicates()
    }
}
