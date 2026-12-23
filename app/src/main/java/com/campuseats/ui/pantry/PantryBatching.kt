package com.campuseats.ui.pantry

import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType

/**
 * 食品柜批次分组与排序的只读派生规则。
 *
 * 分组只做展示聚合，不回写、不合并、不改写任何批次数据：同来源、同温区、同单位、
 * 同品名的批次合并为一组展示总件数、批次数与最近到期日；同名但来源 / 温区 / 单位 /
 * 商家不同的批次保持独立，不强并。
 */
internal enum class PantrySortOption(val displayName: String) {
    EXPIRY("临期优先"),
    RECENT("最近入库"),
    QUANTITY("数量"),
    NAME("名称"),
    ;

    companion object {
        val DEFAULT = EXPIRY
    }
}

/** 批次分组身份：商家、品名、温区、单位、私人来源说明任一不同即视为不同组。 */
internal data class PantryBatchKey(
    val merchantId: String?,
    val itemName: String,
    val storageType: PantryStorageType,
    val unit: String,
    val sourceLabel: String?,
)

/** 一组同源同规格批次的只读聚合视图。 */
internal data class PantryBatchGroup(
    val key: PantryBatchKey,
    val batches: List<PantryItem>,
    val totalQuantity: Int,
    val batchCount: Int,
    /** 组内最早到期日；全部批次未设到期日时为 null。 */
    val nearestExpiryEpochDay: Int?,
) {
    val itemName: String get() = key.itemName

    fun freshness(todayEpochDay: Int): PantryFreshness = when {
        nearestExpiryEpochDay == null -> PantryFreshness.NO_EXPIRY
        nearestExpiryEpochDay < todayEpochDay -> PantryFreshness.EXPIRED
        nearestExpiryEpochDay - todayEpochDay in 0..PantryItem.DEFAULT_REMINDER_DAYS_BEFORE ->
            PantryFreshness.EXPIRING
        else -> PantryFreshness.FRESH
    }
}

internal fun pantryBatchKey(item: PantryItem): PantryBatchKey = PantryBatchKey(
    merchantId = item.merchantId,
    itemName = item.itemName.trim(),
    storageType = item.storageType,
    unit = item.unit.trim(),
    sourceLabel = item.sourceLabel?.trim()?.ifBlank { null },
)

/** 把批次按分组键聚合；组内批次按最早到期优先（无到期日靠后），与入库先后无关。 */
internal fun groupPantryBatches(items: List<PantryItem>): List<PantryBatchGroup> {
    return items.groupBy(::pantryBatchKey).map { (key, batches) ->
        val sortedBatches = sortBatchesWithinGroup(batches)
        val expiry = sortedBatches.mapNotNull { it.expiresOnEpochDay }.minOrNull()
        PantryBatchGroup(
            key = key,
            batches = sortedBatches,
            totalQuantity = sortedBatches.sumOf { it.quantity },
            batchCount = sortedBatches.size,
            nearestExpiryEpochDay = expiry,
        )
    }
}

/** 组内批次：最早到期优先，无到期日靠后；到期日相同按最新入库优先。 */
internal fun sortBatchesWithinGroup(batches: List<PantryItem>): List<PantryItem> =
    batches.sortedWith(
        compareBy(
            { it.expiresOnEpochDay ?: Int.MAX_VALUE },
            { -it.createdAtEpochMillis },
        ),
    )

/** 按所选排序方式排序聚合组；排序不改变批次归属与库存数据。 */
internal fun sortPantryGroups(
    groups: List<PantryBatchGroup>,
    option: PantrySortOption,
    todayEpochDay: Int,
): List<PantryBatchGroup> = when (option) {
    PantrySortOption.EXPIRY -> groups.sortedWith(expiryComparator(todayEpochDay))
    PantrySortOption.RECENT -> groups.sortedWith(
        compareByDescending { it.batches.maxOf { batch -> batch.createdAtEpochMillis } },
    )
    PantrySortOption.QUANTITY -> groups.sortedWith(
        compareByDescending(PantryBatchGroup::totalQuantity).thenBy { it.itemName },
    )
    PantrySortOption.NAME -> groups.sortedBy { it.itemName.lowercase() }
}

private fun expiryComparator(todayEpochDay: Int): Comparator<PantryBatchGroup> =
    compareBy(
        { freshnessRank(it.freshness(todayEpochDay)) },
        { it.nearestExpiryEpochDay ?: Int.MAX_VALUE },
        { -it.batches.maxOf { batch -> batch.createdAtEpochMillis } },
    )

private fun freshnessRank(freshness: PantryFreshness): Int = when (freshness) {
    PantryFreshness.EXPIRED -> 0
    PantryFreshness.EXPIRING -> 1
    PantryFreshness.FRESH -> 2
    PantryFreshness.NO_EXPIRY -> 3
}
