package com.campuseats.campus

import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.RulePackMerchant

/**
 * 按实际收录内容生成清单内容分类（spec 92 / ADR-0029）。
 * 场所条目按 [PlaceKind] 归类，供给主体条目按 [SupplyMode] 归类；身份以稳定 Place/商家 ID 为准，
 * 不靠食堂 / 档口名称文本匹配。学校、校区、内容分类与清单主题分别展示和筛选。
 */
fun deriveListCategories(entries: List<RulePackMerchant>): List<String> {
    val labels = LinkedHashSet<String>()
    entries.forEach { entry ->
        if (entry.entryKind == ENTRY_KIND_PLACE) {
            when (PlaceKind.fromCode(entry.placeKind)) {
                PlaceKind.CANTEEN -> labels += "食堂"
                PlaceKind.STALL -> labels += "档口"
                PlaceKind.RESTAURANT -> labels += "餐厅"
                PlaceKind.DRINK_SHOP -> labels += "饮品店"
                PlaceKind.GENERIC -> labels += "到店"
            }
        } else {
            runCatching { SupplyMode.fromCode(entry.supplyMode) }.getOrNull()?.let { mode ->
                when (mode) {
                    SupplyMode.ON_SITE -> labels += "到店"
                    SupplyMode.CAMPUS_GROUP_MEAL -> labels += "校园团餐"
                    SupplyMode.DELIVERY -> labels += "常驻外卖"
                    SupplyMode.ONLINE_BAKERY -> labels += "线上团购"
                    SupplyMode.RETAIL_BRAND -> labels += "零售品牌"
                }
            }
        }
    }
    return CATEGORY_ORDER.filter { it in labels }
}

/** 内容分类展示与筛选的稳定顺序。 */
private val CATEGORY_ORDER = listOf(
    "食堂", "档口", "餐厅", "饮品店", "到店",
    "校园团餐", "常驻外卖", "线上团购", "零售品牌",
)
