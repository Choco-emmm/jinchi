package com.campuseats.ui.merchant

import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B08 详情分区：按供给形态与数据有无展示，记录 / 联系人空区隐藏；零售品牌不出现配置分区。
 */
class MerchantDetailSectionsTest {

    @Test
    fun deliveryWithAllContent_showsOverviewRecordsContactsConfig() {
        val sections = resolveDetailSections(
            SupplyMode.DELIVERY, hasRecords = true, hasContacts = true,
        )

        assertThat(sections.has(DetailSection.OVERVIEW)).isTrue()
        assertThat(sections.has(DetailSection.RECORDS)).isTrue()
        assertThat(sections.has(DetailSection.CONTACTS)).isTrue()
        assertThat(sections.has(DetailSection.CONFIG)).isTrue()
    }

    @Test
    fun retailBrand_hidesConfigButKeepsRecordsAndContacts() {
        val sections = resolveDetailSections(
            SupplyMode.RETAIL_BRAND, hasRecords = true, hasContacts = true,
        )

        assertThat(sections.has(DetailSection.RECORDS)).isTrue()
        assertThat(sections.has(DetailSection.CONTACTS)).isTrue()
        assertThat(sections.has(DetailSection.CONFIG)).isFalse()
    }

    @Test
    fun emptyGroupMeal_hidesRecordsAndContactsButKeepsConfig() {
        val sections = resolveDetailSections(
            SupplyMode.CAMPUS_GROUP_MEAL, hasRecords = false, hasContacts = false,
        )

        assertThat(sections.has(DetailSection.RECORDS)).isFalse()
        assertThat(sections.has(DetailSection.CONTACTS)).isFalse()
        assertThat(sections.visible).containsExactly(DetailSection.OVERVIEW, DetailSection.CONFIG)
    }

    @Test
    fun onlineBakeryKeepsConfigAndRecords() {
        val sections = resolveDetailSections(
            SupplyMode.ONLINE_BAKERY, hasRecords = true, hasContacts = false,
        )

        assertThat(sections.has(DetailSection.RECORDS)).isTrue()
        assertThat(sections.has(DetailSection.CONTACTS)).isFalse()
        assertThat(sections.has(DetailSection.CONFIG)).isTrue()
    }

    @Test
    fun onSiteMerchant_keepsConfig() {
        val sections = resolveDetailSections(
            SupplyMode.ON_SITE, hasRecords = false, hasContacts = false,
        )

        assertThat(sections.has(DetailSection.CONFIG)).isTrue()
        assertThat(sections.has(DetailSection.RECORDS)).isFalse()
    }
}
