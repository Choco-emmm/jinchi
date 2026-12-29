package com.campuseats.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * 待补货 / 想买清单的确定性聚合：
 * - 已归档商家的单品整体不入选（归档即退出采购候选）；
 * - 全部「想买」单品入选；
 * - 「常回购」单品仅在当前无现货（囤货现货中没有同商家同品名批次）时入选；
 * - 「单品避雷」绝不出现；
 * - 同名 / 同商家同品名只列一条；常回购待补货排在想买之前；
 * - 已对应一笔在途 / 待发货 / 待入库订单的单品不再重复推荐采购（在途状态取消或撤销后随快照自动恢复）。
 */
class ReplenishmentListProvider(
    private val tracked: TrackedItemRepository,
    private val pantry: PantryRepository,
    private val merchants: MerchantRepository,
) {
    fun observeReplenishmentList(): Flow<List<ReplenishmentEntry>> =
        combine(
            tracked.observeAll(),
            pantry.observeStock(),
            // 需要连已归档商家一起取：才能识别出「该商家已归档」并整体剔除。
            merchants.observeMerchants(MerchantFilter(includeArchived = true)),
        ) { items, stock, profiles -> aggregate(items, stock, profiles) }

    /**
     * 囤货页想买清单口径：在既有聚合基础上叠加在途快照，把已对应一笔未入库订单的单品
     * 排除出重复推荐；订单取消 / 撤销 / 收货入库后，快照变化会自动把适用状态恢复回清单。
     */
    fun observeReplenishmentList(inflight: Flow<PantrySpaceSnapshot>, includeAll: Boolean = false): Flow<List<ReplenishmentEntry>> =
        combine(
            tracked.observeAll(),
            pantry.observeStock(),
            merchants.observeMerchants(MerchantFilter(includeArchived = true)),
            inflight,
        ) { items, stock, profiles, snapshot ->
            val entries = snapshot.inflightOrders + snapshot.receivedOrders + snapshot.pendingShipmentOrders
            aggregate(items, stock, profiles, entries, includeAll)
        }

    internal fun aggregate(
        items: List<TrackedItem>,
        stock: List<PantryItem>,
        profiles: List<MerchantProfile>,
        inflight: List<InflightOrderEntry> = emptyList(),
        includeAll: Boolean = false,
    ): List<ReplenishmentEntry> {
        val quantities = stock
            .filterNot { it.isDepleted }
            .groupBy { ItemKey(it.merchantId, it.itemName.trim()) }
            .mapValues { (_, batches) -> batches.sumOf { it.quantity } }
        val inflightKeys = inflight
            .flatMap { entry -> entry.itemNames.map { ItemKey(entry.merchantId, it.trim()) } }
            .toHashSet()
        val inflightOrderIds = inflight.mapTo(HashSet()) { it.orderId }
        val profilesByMerchant = profiles.associateBy { it.merchant.id }
        val archivedMerchantIds = profiles
            .filter { it.merchant.isArchived }
            .mapTo(HashSet()) { it.merchant.id }
        val seen = mutableSetOf<ItemKey>()
        val entries = mutableListOf<ReplenishmentEntry>()

        items.forEach { item ->
            // 归档只改可见性：历史囤货与用餐记录留档，但采购候选里不再出现。
            if (item.merchantId in archivedMerchantIds) return@forEach
            val key = ItemKey(item.merchantId, item.itemName.trim())
            if (!seen.add(key)) return@forEach
            val linkedOrderMatched = item.linkedOrderId != null && item.linkedOrderId in inflightOrderIds
            if (!includeAll && (key in inflightKeys || linkedOrderMatched)) {
                // 该单品已在一笔未入库订单里：在途 / 待发货 / 待入库期间不再重复推荐采购。
                return@forEach
            }
            val reason = when (item.tag) {
                TrackedItemTag.AVOID -> return@forEach
                TrackedItemTag.STAPLE -> {
                    if (!includeAll && key in quantities) return@forEach
                    ReplenishmentReason.STAPLE_OUT_OF_STOCK
                }
                TrackedItemTag.WANT_TO_TRY -> ReplenishmentReason.WANT_TO_TRY
            }
            entries += ReplenishmentEntry(
                tracked = item,
                profile = profilesByMerchant[item.merchantId],
                reason = reason,
                stockQuantity = quantities[key] ?: 0,
                hasInTransitCandidate = key in inflightKeys,
                inTransit = linkedOrderMatched,
            )
        }

        return entries.sortedWith(
            compareBy(
                { it.reason.ordinal },
                { -it.tracked.updatedAtEpochMillis },
            )
        )
    }

    /** 同商家同品名的去重键：避免在现货集合、已见集合等处反复拼接字符串。 */
    private data class ItemKey(val merchantId: String?, val itemName: String)
}
