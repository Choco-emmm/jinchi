package com.campuseats.storage

/**
 * 单品领域模型（GLOSSARY.md「单品」，ADR-0031）：一道菜或一件商品的稳定档案。
 *
 * 单品只在所属商家内拥有稳定身份；不同商家供菜单独存在，跨商家同名不合并，
 * 所有查询都必须带 [merchantId] 限定。零售品牌 / 线上团购界面展示为「商品」，
 * 餐饮商家展示为「菜品 / 单品」，底层实体、查询与存储一致，不在存储层分叉。
 */
data class MenuItem(
    val id: String,
    val merchantId: String,
    /** 可选挂靠的档口场所 ID；不建跨表外键，缺失仅表示未挂靠。 */
    val placeId: String? = null,
    val name: String,
    val aliases: List<String> = emptyList(),
    /** 当前参考价（分）；未知为 null，不用 0 代替。参考价历史只记参考价，不写实际支付。 */
    val referencePriceCents: Long? = null,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

/** 单品规格（份量 / 尺寸 / 包装），各自可带参考价；排序按 [sortOrder]。 */
data class MenuItemVariant(
    val id: String,
    val itemId: String,
    val name: String,
    val referencePriceCents: Long? = null,
    val sortOrder: Int = 0,
)

/** 参考价历史：只增不改；同值不重复追加。实际支付留在用餐明细，不进入本表。 */
data class MenuItemPriceHistory(
    val id: String,
    val itemId: String,
    /** 规格 ID；null 表示单品本级参考价，非某个规格。 */
    val variantId: String? = null,
    val priceCents: Long,
    val recordedAtEpochMillis: Long,
)

/** 单品 + 其规格的聚合视图。 */
data class MenuItemEntry(
    val item: MenuItem,
    val variants: List<MenuItemVariant> = emptyList(),
)

/** 规格录入 / 编辑草稿。 */
data class MenuItemVariantDraft(
    val id: String? = null,
    val name: String,
    val referencePriceCents: Long? = null,
    val sortOrder: Int = 0,
)

/** 单品录入 / 编辑草稿。null 价格表示沿用既有值；空别名清单清空别名。 */
data class MenuItemDraft(
    val id: String? = null,
    val merchantId: String,
    val placeId: String? = null,
    val name: String,
    val aliases: List<String> = emptyList(),
    val referencePriceCents: Long? = null,
    val variants: List<MenuItemVariantDraft> = emptyList(),
)

/** 归一化单品名 / 别名身份键：去首尾空白、忽略大小写、压缩内部空白。 */
fun normalizeMenuItemName(raw: String?): String =
    raw?.trim()?.lowercase()?.replace(Regex("\\s+"), " ").orEmpty()

/**
 * 供给形态对应的单品用词：零售品牌 / 线上面包房与团购商品展示「商品」，其余餐饮展示「菜品」。
 */
fun SupplyMode.menuItemLabel(): String = when (this) {
    SupplyMode.RETAIL_BRAND, SupplyMode.ONLINE_BAKERY -> "商品"
    else -> "菜品"
}

/** 菜单分区标题用词：按供给形态在「菜单 / 菜品」与「菜单 / 商品」之间选择。 */
fun SupplyMode.menuSectionTitle(): String = when (this) {
    SupplyMode.RETAIL_BRAND, SupplyMode.ONLINE_BAKERY -> "商品"
    else -> "菜品"
}
