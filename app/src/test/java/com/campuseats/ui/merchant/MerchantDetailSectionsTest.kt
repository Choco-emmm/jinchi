package com.campuseats.ui.merchant

import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B08 详情分区：按供给形态与数据有无展示，记录 / 联系人空区隐藏；零售品牌不出现配置分区。
 * Spec2-9：ON_SITE 下按到店子类型分流——食堂为概览 / 推荐菜 / 记录；
 * 其他到店为概览 / 菜单 / 记录 / 配置。档口分区已由独立场所（Place）页承接。
 */
class MerchantDetailSectionsTest {

    private fun sections(
        supplyMode: SupplyMode,
        venueKind: OnSiteKind = OnSiteKind.GENERIC,
        hasRecords: Boolean,
        hasContacts: Boolean,
    ) = DetailSections.resolve(supplyMode, venueKind, hasRecords, hasContacts)

    @Test
    fun deliveryWithAllContent_showsOverviewRecordsContactsConfig() {
        val sections = sections(SupplyMode.DELIVERY, hasRecords = true, hasContacts = true)

        assertThat(sections.sections).contains(DetailSection.OVERVIEW)
        assertThat(sections.recordsVisible).isTrue()
        assertThat(sections.contactsVisible).isTrue()
        assertThat(sections.configVisible).isTrue()
    }

    @Test
    fun retailBrand_hidesConfigButKeepsRecordsAndContacts() {
        val sections = sections(SupplyMode.RETAIL_BRAND, hasRecords = true, hasContacts = true)

        assertThat(sections.recordsVisible).isTrue()
        assertThat(sections.contactsVisible).isTrue()
        assertThat(sections.configVisible).isFalse()
    }

    @Test
    fun emptyGroupMeal_hidesRecordsAndContactsButKeepsConfig() {
        val sections = sections(SupplyMode.CAMPUS_GROUP_MEAL, hasRecords = false, hasContacts = false)

        assertThat(sections.recordsVisible).isFalse()
        assertThat(sections.contactsVisible).isFalse()
        assertThat(sections.sections).containsExactly(DetailSection.OVERVIEW, DetailSection.CONFIG)
    }

    @Test
    fun onlineBakeryKeepsConfigAndRecords() {
        val sections = sections(SupplyMode.ONLINE_BAKERY, hasRecords = true, hasContacts = false)

        assertThat(sections.recordsVisible).isTrue()
        assertThat(sections.contactsVisible).isFalse()
        assertThat(sections.configVisible).isTrue()
    }

    @Test
    fun canteen_showsStallsRecommendedDishesRecordsWithoutMenuConfigContacts() {
        val sections = sections(
            SupplyMode.ON_SITE,
            venueKind = OnSiteKind.CANTEEN,
            hasRecords = true,
            hasContacts = true,
        )

        assertThat(sections.sections).containsExactly(
            DetailSection.OVERVIEW,
            DetailSection.RECOMMENDED_DISHES,
            DetailSection.RECORDS,
            DetailSection.CONTACTS,
        )
        assertThat(sections.stallsVisible).isFalse()
        assertThat(sections.recommendedDishesVisible).isTrue()
        assertThat(sections.menuVisible).isFalse()
        assertThat(sections.configVisible).isFalse()
        assertThat(sections.contactsVisible).isTrue()
        // 食堂的关注单品独立成「推荐菜」，不重复挂在记录区。
        assertThat(sections.trackedSlotInRecords()).isFalse()
    }

    @Test
    fun otherOnSiteKinds_showMenuRecordsConfigWithoutStallsRecommended() {
        listOf(OnSiteKind.RESTAURANT, OnSiteKind.DRINK_SHOP, OnSiteKind.GENERIC).forEach { kind ->
            val sections = sections(
                SupplyMode.ON_SITE,
                venueKind = kind,
                hasRecords = true,
                hasContacts = true,
            )

            assertThat(sections.sections).containsExactly(
                DetailSection.OVERVIEW,
                DetailSection.MENU,
                DetailSection.RECORDS,
                DetailSection.CONTACTS,
                DetailSection.CONFIG,
            )
            assertThat(sections.menuVisible).isTrue()
            assertThat(sections.stallsVisible).isFalse()
            assertThat(sections.recommendedDishesVisible).isFalse()
            assertThat(sections.configVisible).isTrue()
            assertThat(sections.trackedSlotInRecords()).isTrue()
        }
    }

    @Test
    fun onSiteGenericWithoutRecords_stillShowsMenuAndConfig() {
        val sections = sections(SupplyMode.ON_SITE, hasRecords = false, hasContacts = false)

        assertThat(sections.sections).containsExactly(
            DetailSection.OVERVIEW,
            DetailSection.MENU,
            DetailSection.CONFIG,
        )
        assertThat(sections.recordsVisible).isFalse()
    }
}
