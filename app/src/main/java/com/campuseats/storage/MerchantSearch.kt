package com.campuseats.storage

import com.campuseats.campus.matchesGroup

/**
 * 商家检索命中维度（GLOSSARY「商家」「自定义分组」「商家备注」）。
 * 私人备注、本机历史商品与本机绑定群名只用于本机检索，不进入清单导出、分享与 AI 外发。
 */
enum class MerchantMatchKind {
    NAME,
    ALIAS,
    GROUP,
    MENU,
    HISTORY,
    SOURCE,
    NOTE,
}

/** 某家商家命中检索词的具体原因；[label] 用于列表内说明命中来自哪个字段。 */
data class MerchantMatchReason(val kind: MerchantMatchKind, val label: String)

/** 一条检索结果：商家档案 + 本次命中原因；无检索词时 [reasons] 为空。 */
data class MerchantSearchHit(val profile: MerchantProfile, val reasons: List<MerchantMatchReason>)

/**
 * 本机派生的检索上下文：历史购买品名（用餐记录 / 囤货 / 跟团订单 / 想买）与已绑定发团来源群名。
 * 全部为本机私有数据，仅用于本地查找，不出本机。
 */
data class MerchantSearchContext(
    val productNames: Map<String, List<String>> = emptyMap(),
    val sourceNames: Map<String, List<String>> = emptyMap(),
)

/**
 * 纯函数商家检索：与 [MerchantRepository.matchesFilter] 共用非查询类筛选，检索词命中再按字段给出原因。
 * 不修改档案、不落库；查询词为空时不做原因匹配。
 */
object MerchantMatcher {

    private fun String.containsQuery(query: String): Boolean =
        trim().contains(query, ignoreCase = true)

    /** 返回命中原因；无检索词或未命中时返回 null。 */
    fun match(
        profile: MerchantProfile,
        query: String,
        context: MerchantSearchContext,
    ): List<MerchantMatchReason>? {
        val normalized = query.trim()
        if (normalized.isEmpty()) return emptyList()
        val reasons = mutableListOf<MerchantMatchReason>()
        val merchant = profile.merchant

        if (merchant.name.containsQuery(normalized)) {
            reasons += MerchantMatchReason(MerchantMatchKind.NAME, "名称")
        }
        merchant.aliases.forEach { alias ->
            if (alias.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.ALIAS, "别名：${alias.trim()}")
            }
        }
        profile.groups.forEach { group ->
            if (group.name.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.GROUP, "分组：${group.name}")
            }
        }
        merchant.menuText?.lines()?.forEach { line ->
            if (line.isNotBlank() && line.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.MENU, "主营：${line.trim()}")
            }
        }
        context.productNames[merchant.id]?.forEach { product ->
            if (product.isNotBlank() && product.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.HISTORY, "历史商品：${product.trim()}")
            }
        }
        context.sourceNames[merchant.id]?.forEach { source ->
            if (source.isNotBlank() && source.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.SOURCE, "群：${source.trim()}")
            }
        }
        merchant.notes?.takeIf { it.isNotBlank() }?.let { note ->
            if (note.containsQuery(normalized)) {
                reasons += MerchantMatchReason(MerchantMatchKind.NOTE, "备注")
            }
        }

        return reasons.distinctBy { it.label }.ifEmpty { null }
    }

    /** 套用非查询类筛选（归档 / 形态 / 子类型 / 印象 / 分组），再对检索词做命中与原因匹配。 */
    fun search(
        profiles: List<MerchantProfile>,
        filter: MerchantFilter,
        context: MerchantSearchContext,
    ): List<MerchantSearchHit> = profiles.mapNotNull { profile ->
        if (!matchesBaseFilter(profile, filter)) return@mapNotNull null
        val reasons = match(profile, filter.query, context) ?: return@mapNotNull null
        MerchantSearchHit(profile = profile, reasons = reasons)
    }

    /** 非查询类筛选：与仓储层保持一致，检索词单独由 [match] 处理。 */
    fun matchesBaseFilter(profile: MerchantProfile, filter: MerchantFilter): Boolean {
        if (!filter.includeArchived && profile.merchant.isArchived) return false
        if (filter.supplyMode != null && profile.merchant.supplyMode != filter.supplyMode) return false
        if (filter.venueKind != null && profile.merchant.venueKind != filter.venueKind) return false
        if (filter.stance != null && profile.merchant.stance != filter.stance) return false
        if (!profile.matchesGroup(filter.groupId)) return false
        return true
    }
}

/** 排序键辅助：常吃次数（本机用餐记录条数）与最近使用时间戳。 */
data class MerchantUsageStats(
    val mealCount: Int = 0,
    val lastUsedAtEpochMillis: Long = 0L,
) {
    companion object {
        val EMPTY = MerchantUsageStats()
    }
}
