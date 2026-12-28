package com.campuseats.storage

/** 创建时间相同且候选不唯一时，不能用数据库返回顺序猜测。 */
private fun <T> List<T>.uniqueLatest(created: (T) -> Long): T? {
    val latest = maxOfOrNull(created) ?: return null
    return singleOrNull { created(it) == latest }
}

class OrderQuantityHistory(
    private val orders: List<GroupBuyOrder>,
    private val merchantsByActivity: Map<String, String>,
) {
    fun quantity(activityId: String, name: String, merchantId: String? = null): Int? {
        val linked = merchantsByActivity[activityId]
        if (linked != null && merchantId != null && merchantId != linked) return null
        val merchant = linked ?: merchantId ?: return null
        val key = name.trim()
        if (merchant.isBlank() || key.isEmpty()) return null
        val order = orders.filter { order ->
            merchantsByActivity[order.activityId] == merchant && order.items.any { it.name.trim() == key }
        }.uniqueLatest { it.createdAtEpochMillis } ?: return null
        return order.items.singleOrNull { it.name.trim() == key }?.quantity?.takeIf { it > 0 }
    }
}

class PantryZoneHistory(
    private val items: List<PantryItem>,
    private val available: Set<PantryStorageType>,
) {
    fun zone(merchantId: String?, name: String, sourceLabel: String? = null): PantryStorageType? {
        val key = name.trim()
        if (key.isEmpty() || merchantId?.isBlank() == true) return null
        val matches = items.filter {
            it.itemName.trim() == key && it.merchantId == merchantId &&
                (merchantId != null || it.sourceLabel.orEmpty().trim() == sourceLabel.orEmpty().trim())
        }
        if (matches.map { it.recognizedSpec.orEmpty().trim() }.distinct().size > 1) return null
        return matches.uniqueLatest { it.createdAtEpochMillis }?.storageType?.takeIf(::usable)
    }

    fun usable(type: PantryStorageType): Boolean =
        type in PantryStorageType.physicalZones && type in available

    fun defaultZone(preferred: PantryStorageType): PantryStorageType =
        preferred.takeIf(::usable) ?: PantryStorageType.UNSET

    companion object {
        fun from(items: List<PantryItem>, zones: List<ZoneSpaceSummary>): PantryZoneHistory =
            PantryZoneHistory(
                items,
                zones.filter {
                    it.effectiveStatus != PantrySpaceStatus.UNAVAILABLE &&
                        it.effectiveStatus != PantrySpaceStatus.FULL
                }.map { it.storageType }.toSet(),
            )
    }
}
