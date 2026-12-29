package com.campuseats.storage

/**
 * 关注单品状态（GLOSSARY.md「关注单品」）：想买 / 常回购 / 单品避雷三档，
 * 不强制维护完整菜单，仅标记单品级偏好。
 */
enum class TrackedItemTag(val displayName: String) {
    WANT_TO_TRY("想买"),
    STAPLE("常回购"),
    AVOID("单品避雷"),
    ;

    companion object {
        /** 备份 / 旧数据回退：未知枚举值回退到「想买」，不抛异常。 */
        fun fromRaw(raw: String?): TrackedItemTag =
            runCatching { valueOf(raw ?: "") }.getOrDefault(WANT_TO_TRY)
    }
}

/**
 * 关注单品：归属于某个商家（不限供给形态）的轻量单品级偏好记录，
 * 仅维护品名、三档状态与可选目标好价备注。
 */
data class TrackedItem(
    val id: String,
    val merchantId: String,
    val itemName: String,
    val tag: TrackedItemTag,
    val targetPriceNote: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    /**
     * 已确认关联的本地跟团订单 ID；未关联为 null。
     * 仅记录用户确认过的关联：渠道跳转 / 打开外部商品不会写入订单，也不产生关联。
     */
    val linkedOrderId: String? = null,
)

/** 关注单品录入 / 编辑草稿。 */
data class TrackedItemDraft(
    val id: String? = null,
    val merchantId: String,
    val itemName: String,
    val tag: TrackedItemTag,
    val targetPriceNote: String? = null,
    val linkedOrderId: String? = null,
)

/** 待补货 / 想买清单条目：关注单品与其所属商家档案的聚合视图。 */
data class ReplenishmentEntry(
    val tracked: TrackedItem,
    val profile: MerchantProfile?,
    val reason: ReplenishmentReason,
    /**
     * 该单品当前是否已对应一笔在途 / 待发货 / 待入库订单。
     * 命中在途后不再作为采购候选重复推荐；订单取消 / 撤销后随现货与在途快照自动恢复。
     */
    val inTransit: Boolean = false,
    val stockQuantity: Int = 0,
    val hasInTransitCandidate: Boolean = false,
)

/** 清单项入选原因：无现货的常回购，或想买。 */
enum class ReplenishmentReason(val displayName: String) {
    STAPLE_OUT_OF_STOCK("待补货"),
    WANT_TO_TRY("想买"),
}
