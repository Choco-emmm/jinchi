package com.campuseats.ui.groupbuy

import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.Merchant
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.WatchSource

/**
 * 按归属商家解析活动可选取餐点：
 * - 若商家已绑定发团来源，逐个取「本群覆盖点，未单独指定时继承商家默认常用取餐点」并求并集；
 * - 若商家暂无任何发团来源，退回商家默认常用取餐点；
 * - 最终按常用点清单顺序展开。未选商家或均未配置时返回空集合，由调用方展示空态配置引导。
 */
fun supportedPickupPointsFor(
    watchSources: List<WatchSource>,
    pickupPoints: List<PickupPoint>,
    merchantId: String?,
    merchantDefaultPointIds: List<String> = emptyList(),
): List<PickupPoint> {
    if (merchantId.isNullOrBlank()) return emptyList()
    val merchantSources = watchSources.filter { it.merchantId == merchantId }
    val supportedIds = if (merchantSources.isEmpty()) {
        merchantDefaultPointIds.distinct()
    } else {
        merchantSources
            .flatMap { source -> source.pickupPointIds.ifEmpty { merchantDefaultPointIds } }
            .distinct()
    }
    if (supportedIds.isEmpty()) return emptyList()
    val idSet = supportedIds.toSet()
    return pickupPoints.filter { it.id in idSet }
}

/** 便捷重载：直接读取归属 [Merchant.defaultPickupPointIds] 作为未绑来源 / 未单独指定时的默认回退。 */
fun supportedPickupPointsFor(
    watchSources: List<WatchSource>,
    pickupPoints: List<PickupPoint>,
    merchantId: String?,
    merchant: Merchant?,
): List<PickupPoint> = supportedPickupPointsFor(
    watchSources = watchSources,
    pickupPoints = pickupPoints,
    merchantId = merchantId,
    merchantDefaultPointIds = merchant?.takeIf { it.id == merchantId }?.defaultPickupPointIds.orEmpty(),
)

/** 便捷重载：从商家列表中按 [merchantId] 查找默认常用取餐点作为回退。 */
@JvmName("supportedPickupPointsForMerchants")
fun supportedPickupPointsFor(
    watchSources: List<WatchSource>,
    pickupPoints: List<PickupPoint>,
    merchantId: String?,
    merchants: List<Merchant>,
): List<PickupPoint> = supportedPickupPointsFor(
    watchSources = watchSources,
    pickupPoints = pickupPoints,
    merchantId = merchantId,
    merchant = merchants.firstOrNull { it.id == merchantId },
)

/**
 * 跟团订单实际可选的取餐点：来源支持点里只保留本场活动开放的集合。
 *
 * 活动没有声明可选集合（旧数据 / 自动捕获）时退回来源支持点，与订单仓储「集合为空即放宽」的判定一致；
 * 活动声明的点都被来源配置移除后返回空集合——宁可让用户看到空态引导，也不给出保存必被拒绝的候选。
 */
fun offeredPickupPointsFor(
    activity: GroupBuyActivity,
    supportedPoints: List<PickupPoint>,
): List<PickupPoint> {
    if (activity.offeredPickupPointIds.isEmpty()) return supportedPoints
    return supportedPoints.filter { it.id in activity.offeredPickupPointIds }
}

/**
 * 返回本场活动唯一确定的有效取餐点；若存在 0 个或多个候选点则返回 null。
 * 供列表与详情页「我已下单 / 补记已下单」决定是否走一键直记。
 */
fun singleConfirmedPickupPoint(
    activity: GroupBuyActivity,
    points: List<PickupPoint>,
): PickupPoint? = offeredPickupPointsFor(activity, points).singleOrNull()

/** 多取餐点选择面板的预选原因，用于解释为何预选或为何留空。 */
enum class PreselectionReason {
    /** 已记录在本场活动上的取餐点（编辑场景）。 */
    ACTIVITY_SELECTED,
    /** 上次曾用点仍在本场支持范围内且无同名歧义。 */
    REMEMBERED,
    /** 上次曾用点已不在本场支持范围或已失效。 */
    REMEMBERED_UNAVAILABLE,
    /** 上次曾用点在本场候选中存在同名（如多校区同名），不自动预选。 */
    AMBIGUOUS_NAME,
    /** 本场无可用支持点。 */
    NO_CANDIDATES,
    /** 无可用预选。 */
    NONE,
}

data class PickupPointPreselection(
    val selectedPointId: String?,
    val reason: PreselectionReason,
)

/** 规范化取餐点名称，仅用于检测多校区同名歧义。 */
internal fun normalizePickupPointName(raw: String): String =
    raw.trim().lowercase().replace(WHITESPACE_REGEX, "")

/** 返回在候选列表中出现不止一次的规范化名称集合（如多校区同名北门）。 */
fun ambiguousPickupPointNames(candidates: List<PickupPoint>): Set<String> =
    candidates
        .distinctBy { it.id }
        .groupBy { normalizePickupPointName(it.name) }
        .filter { (key, list) -> key.isNotEmpty() && list.size > 1 }
        .keys

/**
 * 解析多取餐点选择面板的初始预选结果：
 * 1. 若活动已显式记录有效取餐点（编辑场景），保留该选择；
 * 2. 否则，若上次记忆仍在本场候选中，且名称无同名歧义，则预选；
 * 3. 若候选为空、上次点位已失效、或存在同名歧义，均返回 null，不错误预选。
 */
fun resolveInitialPickupPointSelection(
    candidates: List<PickupPoint>,
    existingSelectedPointId: String?,
    rememberedPointId: String?,
): PickupPointPreselection {
    val distinct = candidates.distinctBy { it.id }
    if (distinct.isEmpty()) {
        return PickupPointPreselection(null, PreselectionReason.NO_CANDIDATES)
    }
    val byId = distinct.associateBy { it.id }
    if (!existingSelectedPointId.isNullOrBlank() && existingSelectedPointId in byId) {
        return PickupPointPreselection(existingSelectedPointId, PreselectionReason.ACTIVITY_SELECTED)
    }
    if (rememberedPointId.isNullOrBlank()) {
        return PickupPointPreselection(null, PreselectionReason.NONE)
    }
    val remembered = byId[rememberedPointId]
        ?: return PickupPointPreselection(null, PreselectionReason.REMEMBERED_UNAVAILABLE)
    val ambiguous = ambiguousPickupPointNames(distinct)
    if (normalizePickupPointName(remembered.name) in ambiguous) {
        return PickupPointPreselection(null, PreselectionReason.AMBIGUOUS_NAME)
    }
    return PickupPointPreselection(remembered.id, PreselectionReason.REMEMBERED)
}

/** 一场活动定位到的发团来源，以及该来源上次选择的取餐点。 */
data class ActivityPickupMemory(
    val sourceId: String,
    val lastPickupPointId: String?,
)

/**
 * 定位一场活动的「上次选点」记忆属于哪个发团来源。
 *
 * 商家只有一个来源时直接用它的记忆；有多个来源时只按 [channelTexts]（活动关联入口名）
 * 与 [summary] 里出现的来源名匹配。定位不到或命中多个来源就返回 null：
 * 宁可不预填，也不把别的接龙群用过的点串到本场活动。
 */
fun activityPickupMemory(
    watchSources: List<WatchSource>,
    merchantId: String?,
    channelTexts: List<String>,
    summary: String?,
): ActivityPickupMemory? {
    if (merchantId.isNullOrBlank()) return null
    val sources = watchSources.filter { it.merchantId == merchantId }
    sources.singleOrNull()?.let { return it.toMemory() }
    if (sources.isEmpty()) return null
    val hints = (channelTexts + listOfNotNull(summary))
        .map { normalizeSourceKey(it) }
        .filter { it.isNotEmpty() }
    if (hints.isEmpty()) return null
    val matched = sources.filter { source ->
        val key = normalizeSourceKey(source.sourceName)
        key.isNotEmpty() && hints.any { it.contains(key) }
    }
    return matched.singleOrNull()?.toMemory()
}

private fun WatchSource.toMemory(): ActivityPickupMemory =
    ActivityPickupMemory(sourceId = id, lastPickupPointId = lastPickupPointId)

private fun normalizeSourceKey(raw: String): String =
    raw.trim().lowercase().replace(WHITESPACE_REGEX, "")

private val WHITESPACE_REGEX = Regex("\\s+")
