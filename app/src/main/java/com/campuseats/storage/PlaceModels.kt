package com.campuseats.storage

/**
 * 场所类型（GLOSSARY.md「场所类型」，ADR-0029）：物理位置的分类，
 * 与商家的顶层供给形态正交。食堂是一级场所；档口是隶属于某个食堂的场所。
 *
 * 编码稳定：缺失 / 空白回落 [GENERIC]；出现过的非空但无法识别的编码直接抛
 * [IllegalArgumentException]，不静默归到任何已知场所类型。
 */
enum class PlaceKind(val code: String, val displayName: String) {
    /** 食堂：一级场所，可直接记录餐次，也可下辖若干档口。 */
    CANTEEN("CANTEEN", "食堂"),
    /** 档口：隶属于某个食堂的具名场所，不能再下辖档口。 */
    STALL("STALL", "档口"),
    /** 普通餐厅。 */
    RESTAURANT("RESTAURANT", "普通餐厅"),
    /** 饮品店。 */
    DRINK_SHOP("DRINK_SHOP", "饮品店"),
    /** 缺省 / 未设置：通用场所，旧数据不凭位置文本反推类型。 */
    GENERIC("GENERIC", "通用场所");

    companion object {
        /** 按持久化编码反序列化；缺失 / 空白回落 [GENERIC]，未知非空编码抛错，不静默降级。 */
        fun fromCode(raw: String?): PlaceKind {
            if (raw.isNullOrBlank()) return GENERIC
            return entries.firstOrNull { it.code == raw }
                ?: throw IllegalArgumentException("未知场所类型编码: $raw")
        }
    }
}

/**
 * 场所（GLOSSARY.md「场所」，ADR-0029）：可到店吃饭的物理位置，独立于供给主体（商家）。
 *
 * 食堂与档口是场所而不是商家；归属只通过稳定标识表达，不靠名称文本匹配。
 * - [kind] 为 [PlaceKind.STALL] 时，[parentCanteenId] 必须指向一个食堂场所；
 *   档口不能再下辖档口，归属食堂被删除后该关系置空，不做名称回填。
 * - [merchantId] 为可选挂靠商家：档口可关联一个商家，但档口存在不要求先建商家；
 *   到店商家也可通过自身的场所引用挂靠某个场所。
 * - [school] / [campus] 用于校区守卫：跨校区同名食堂 / 档口不串店。
 */
data class Place(
    val id: String,
    val name: String,
    val kind: PlaceKind,
    val school: String? = null,
    val campus: String? = null,
    val floor: String? = null,
    /** 档口所属食堂场所 ID；仅 [PlaceKind.STALL] 非空，其余场所恒为 null。 */
    val parentCanteenId: String? = null,
    /** 档口挂靠的可选商家 ID；空表示该场所未关联商家。 */
    val merchantId: String? = null,
    /** 档口号（字母数字，如 12、A03）；可跨食堂 / 楼层重复，不作为唯一键。 */
    val stallNumber: String? = null,
    /** 位置说明（自由文字，如「上扶梯左手边」）；仅档口使用。 */
    val locationNote: String? = null,
    /** 场所别名，用于检索与相似提示；不凭别名合并场所。 */
    val aliases: List<String> = emptyList(),
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    val isCanteen: Boolean get() = kind == PlaceKind.CANTEEN
    val isStall: Boolean get() = kind == PlaceKind.STALL
}

/** 场所录入 / 编辑草稿。null 字段表示沿用既有值（捕获 / 合并链路不覆盖），空串清空。 */
data class PlaceDraft(
    val id: String? = null,
    val name: String,
    val kind: PlaceKind,
    val school: String? = null,
    val campus: String? = null,
    val floor: String? = null,
    /** 档口所属食堂场所 ID；非档口时忽略。 */
    val parentCanteenId: String? = null,
    /** 档口挂靠的可选商家 ID；空表示不关联商家。 */
    val merchantId: String? = null,
    /** 档口号；可空，不作为唯一键。 */
    val stallNumber: String? = null,
    /** 位置说明；可空。 */
    val locationNote: String? = null,
    /** 场所别名；缺省空列表。 */
    val aliases: List<String> = emptyList(),
)

/** 场所列表筛选；[kind] 为 null 表示不按场所类型区分。 */
data class PlaceFilter(
    val query: String = "",
    val kind: PlaceKind? = null,
    /** 仅保留隶属于该食堂场所的档口；非空时 [kind] 视为 [PlaceKind.STALL]。 */
    val parentCanteenId: String? = null,
    /** 按档口号精确 / 模糊定位；仅档口列表使用。 */
    val stallNumber: String? = null,
)

/** 归一分校 / 校区身份键：同名场所跨校区不合并。 */
fun campusKey(school: String?, campus: String?): String =
    "${school?.trim().orEmpty()}|${campus?.trim().orEmpty()}"
