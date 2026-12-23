package com.campuseats.storage.backup

import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.decodeFromString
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

    @Test
    fun rulePackRoundTripsCanteenFloorStall_andLegacyMissingFieldsDecodeNull() {
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1L,
            merchants = listOf(
                RulePackMerchant(
                    name = "三饭",
                    supplyMode = "ON_SITE",
                    canteen = "三饭",
                    floor = "二楼",
                    stall = "泰岛蛋",
                ),
            ),
        )
        val decoded = backupJson.decodeFromString<RulePack>(pack.encode())
        val merchant = decoded.merchants.single()
        assertThat(merchant.canteen).isEqualTo("三饭")
        assertThat(merchant.floor).isEqualTo("二楼")
        assertThat(merchant.stall).isEqualTo("泰岛蛋")

        // 旧规则包不含位置字段：按 null 回退，不报错。
        val legacy = """
            {"type":"$RULE_PACK_TYPE","schemaVersion":1,"updatedAtEpochMillis":1,
             "merchants":[{"name":"三饭","supplyMode":"ON_SITE"}]}
        """.trimIndent()
        val legacyPack = backupJson.decodeFromString<RulePack>(legacy)
        assertThat(legacyPack.merchants.single().canteen).isNull()
        assertThat(legacyPack.merchants.single().floor).isNull()
        assertThat(legacyPack.merchants.single().stall).isNull()
        assertThat(legacyPack.merchants.single().venueKind).isNull()
    }

    @Test
    fun venueKindFilter_separatesCanteenFromOtherOnSiteKinds() {
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1L,
            merchants = listOf(
                RulePackMerchant(name = "三饭", supplyMode = "ON_SITE", venueKind = "CANTEEN"),
                RulePackMerchant(name = "糖水铺", supplyMode = "ON_SITE", venueKind = "RESTAURANT"),
                RulePackMerchant(name = "茶饮店", supplyMode = "ON_SITE", venueKind = "DRINK_SHOP"),
            ),
        )
        val venueCatalog = RulePackCatalog(
            choices = pack.merchants.map {
                RulePackChoice(
                    id = it.name,
                    merchant = it,
                    availablePoints = emptyList(),
                    stance = MerchantStance.TO_EXPLORE,
                )
            },
            updatedAtEpochMillis = 1L,
        )

        assertThat(venueCatalog.filterChoices(RulePackFilter(venueKind = OnSiteKind.CANTEEN))
            .map { it.id }).containsExactly("三饭")
        assertThat(venueCatalog.filterChoices(RulePackFilter(venueKind = OnSiteKind.RESTAURANT))
            .map { it.id }).containsExactly("糖水铺")
        assertThat(venueCatalog.filterChoices(RulePackFilter(venueKind = OnSiteKind.DRINK_SHOP))
            .map { it.id }).containsExactly("茶饮店")
    }

    @Test
    fun rulePackRoundTripsVenueKind_andLegacyMissingDecodesNull() {
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1L,
            merchants = listOf(
                RulePackMerchant(name = "三饭", supplyMode = "ON_SITE", venueKind = "CANTEEN"),
            ),
        )
        val decoded = backupJson.decodeFromString<RulePack>(pack.encode())
        assertThat(decoded.merchants.single().venueKind).isEqualTo("CANTEEN")
        assertThat(OnSiteKind.fromCode(decoded.merchants.single().venueKind))
            .isEqualTo(OnSiteKind.CANTEEN)

        // 旧规则包不含 venueKind：按 null 回退，导入时回落 GENERIC，不报错。
        val legacy = """
            {"type":"$RULE_PACK_TYPE","schemaVersion":1,"updatedAtEpochMillis":1,
             "merchants":[{"name":"三饭","supplyMode":"ON_SITE"}]}
        """.trimIndent()
        val legacyPack = backupJson.decodeFromString<RulePack>(legacy)
        assertThat(legacyPack.merchants.single().venueKind).isNull()
        assertThat(OnSiteKind.fromCode(legacyPack.merchants.single().venueKind))
            .isEqualTo(OnSiteKind.GENERIC)
    }
}