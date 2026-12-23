package com.campuseats.ui.merchant

import com.campuseats.storage.SupplyMode

/**
 * 商家详情分区（B08 / spec-476 第 110 条）。现有结构为概览 + 记录 + 联系人 + 配置；
 * 不伪造无数据分区，记录 / 联系人空区隐藏。
 */
enum class DetailSection { OVERVIEW, RECORDS, CONTACTS, CONFIG }

/** 各分区是否展示；概览始终展示。 */
data class DetailSections(
    val recordsVisible: Boolean,
    val contactsVisible: Boolean,
    val configVisible: Boolean,
) {
    val visible: List<DetailSection> = buildList {
        add(DetailSection.OVERVIEW)
        if (recordsVisible) add(DetailSection.RECORDS)
        if (contactsVisible) add(DetailSection.CONTACTS)
        if (configVisible) add(DetailSection.CONFIG)
    }

    fun has(section: DetailSection): Boolean = section in visible
}

/**
 * 按供给形态与实际数据决定详情分区。
 *
 * - 记录：有用餐 / 订单 / 囤货 / 关注单品时才展示；
 * - 联系人：有本机维护或确认导入资料时才展示；
 * - 配置：零售品牌无群规则 / 发团规律配置分区；其余形态保留配置区（含来源、取餐点、规则入口）。
 */
fun resolveDetailSections(
    supplyMode: SupplyMode,
    hasRecords: Boolean,
    hasContacts: Boolean,
): DetailSections = DetailSections(
    recordsVisible = hasRecords,
    contactsVisible = hasContacts,
    configVisible = supplyMode != SupplyMode.RETAIL_BRAND,
)
