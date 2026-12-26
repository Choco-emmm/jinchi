package com.campuseats.ui.merchant

import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode

/**
 * 详情页分区（GLOSSARY.md「商家详情」「到店子类型」，ADR-0015 / Spec2-9）。
 *
 * 分区由「供给形态 × 到店子类型」共同决定；顶层供给形态维持五种，不新增第六种。
 */
enum class DetailSection {
    /** 概览：身份、印象、位置与文案卡片。 */
    OVERVIEW,

    /** 档口：仅食堂（[OnSiteKind.CANTEEN]）展示，列出挂在该食堂下的具名档口。 */
    STALLS,

    /** 推荐菜：仅食堂展示，列出该商家关注 / 常点的单品。 */
    RECOMMENDED_DISHES,

    /** 菜单：非食堂的到店商家及其他形态展示，承载菜单文本。 */
    MENU,

    /** 记录：开团活动、囤货条目、用餐记录。 */
    RECORDS,

    /** 联系人：仅存在联系人时展示。 */
    CONTACTS,

    /** 配置：渠道入口、规律规则、智能配置等管理区。 */
    CONFIG,
}

/**
 * 计算当前商家在详情页需要展示的分区，按页面顺序排列。
 *
 * 分流规则（Spec2-9）：
 * - 食堂（ON_SITE + [OnSiteKind.CANTEEN]）：概览、档口、推荐菜、记录；
 * - 其他到店（ON_SITE + RESTAURANT / DRINK_SHOP / GENERIC）：概览、菜单、记录、配置；
 * - 非到店形态：维持既有分流——概览，有记录才显示记录，有联系人才显示联系人，
 *   非零售品牌才显示配置。
 */
fun resolveDetailSections(
    supplyMode: SupplyMode,
    venueKind: OnSiteKind = OnSiteKind.GENERIC,
    hasRecords: Boolean,
    hasContacts: Boolean,
): List<DetailSection> {
    if (supplyMode == SupplyMode.ON_SITE) {
        return if (venueKind == OnSiteKind.CANTEEN) {
            // 档口归属已由独立场所（Place）页承接，普通商家详情不再保留「档口」分区。
            buildList {
                add(DetailSection.OVERVIEW)
                add(DetailSection.RECOMMENDED_DISHES)
                if (hasRecords) add(DetailSection.RECORDS)
                if (hasContacts) add(DetailSection.CONTACTS)
            }
        } else {
            buildList {
                add(DetailSection.OVERVIEW)
                add(DetailSection.MENU)
                if (hasRecords) add(DetailSection.RECORDS)
                if (hasContacts) add(DetailSection.CONTACTS)
                add(DetailSection.CONFIG)
            }
        }
    }
    return buildList {
        add(DetailSection.OVERVIEW)
        if (hasRecords) add(DetailSection.RECORDS)
        if (hasContacts) add(DetailSection.CONTACTS)
        if (supplyMode != SupplyMode.RETAIL_BRAND) add(DetailSection.CONFIG)
    }
}

/** 详情页分区可见性推导；供页面按区接线，避免散落在各 Composable 里重复判形态。 */
data class DetailSections(
    val sections: List<DetailSection>,
) {
    val recordsVisible: Boolean get() = DetailSection.RECORDS in sections
    val contactsVisible: Boolean get() = DetailSection.CONTACTS in sections
    val configVisible: Boolean get() = DetailSection.CONFIG in sections
    val stallsVisible: Boolean get() = DetailSection.STALLS in sections
    val recommendedDishesVisible: Boolean get() = DetailSection.RECOMMENDED_DISHES in sections
    val menuVisible: Boolean get() = DetailSection.MENU in sections

    /** 推荐菜（关注单品）是否挂在「记录」区内：食堂把它独立成「推荐菜」分区。 */
    fun trackedSlotInRecords(): Boolean = !recommendedDishesVisible

    companion object {
        fun resolve(
            supplyMode: SupplyMode,
            venueKind: OnSiteKind = OnSiteKind.GENERIC,
            hasRecords: Boolean,
            hasContacts: Boolean,
        ): DetailSections = DetailSections(
            resolveDetailSections(supplyMode, venueKind, hasRecords, hasContacts),
        )
    }
}
