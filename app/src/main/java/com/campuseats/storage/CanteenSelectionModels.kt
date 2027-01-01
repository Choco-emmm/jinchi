package com.campuseats.storage

/** 食堂内选餐的一个档口选项（来自挂在该食堂下的档口场所，稳定 ID 归属）。 */
data class CanteenStallOption(
    /** 档口场所稳定 ID。 */
    val placeId: String,
    val name: String,
    val merchantId: String?,
    val floor: String?,
    val dishNames: List<String>,
)

/** 食堂内选餐的一道菜 / 单品选项。 */
data class CanteenDishOption(
    val name: String,
    /** 菜品归属的档口场所 ID；挂在食堂本身时为食堂 ID。 */
    val placeId: String?,
    val merchantId: String?,
    val stall: String?,
    val referencePriceCents: Long?,
    val timesEaten: Int,
    /** 来自商家菜单时的稳定单品 ID；为空表示仅来自用餐记录 / 关注单品。 */
    val menuItemId: String? = null,
)

/** 「在某个食堂内选档口和菜品」视图模型（#559，归属走 Place 稳定 ID，不靠名称文本匹配）。 */
data class CanteenSelection(
    /** 食堂场所稳定 ID。 */
    val canteenId: String,
    val canteenName: String,
    val canteenLabel: String,
    val stalls: List<CanteenStallOption>,
    val dishes: List<CanteenDishOption>,
) {
    fun dishesForStall(stallPlaceId: String?): List<CanteenDishOption> {
        if (stallPlaceId == null) return dishes
        return dishes.filter { it.placeId == stallPlaceId }
    }
}

/** 聚合指定食堂场所下的档口与菜品（读取记录、关注与商家菜单，不写任何数据）。 */
object CanteenSelectionComposer {
    private fun normalize(raw: String): String = raw.trim().lowercase()

    private fun dishKey(name: String, merchantId: String?, placeId: String?): String =
        "${normalize(name)}|${merchantId.orEmpty()}|${placeId.orEmpty()}"

    fun compose(
        canteen: Place,
        stalls: List<Place>,
        records: List<MealRecord>,
        trackedItems: List<TrackedItem>,
        menuItems: List<MenuItem> = emptyList(),
    ): CanteenSelection {
        val relevantPlaceIds = (listOf(canteen.id) + stalls.map { it.id }).toSet()
        val locations = (stalls + canteen).associateBy { it.id }
        val byMerchant = locations.values.filter { it.merchantId != null }.groupBy { it.merchantId }
        val relevantMerchantIds = byMerchant.keys.filterNotNull().toSet()
        fun location(id: String?, merchantId: String?) =
            if (id != null) locations[id] else byMerchant[merchantId]?.singleOrNull()
        val relevantRecords = records.mapNotNull {
            it.forPlaceScope(relevantPlaceIds, relevantMerchantIds)
        }.orderedTimedThenUntimed()

        val dishData = LinkedHashMap<String, DishAccumulator>()

        // 商家菜单先入表：不同商家同名菜独立，带稳定单品 ID 与参考价。
        menuItems.forEach { item ->
            val name = item.name.trim()
            if (name.isEmpty()) return@forEach
            val boundStall = location(item.placeId, item.merchantId) ?: return@forEach
            val key = dishKey(name, item.merchantId, boundStall.id)
            val acc = dishData.getOrPut(key) { DishAccumulator(name) }
            acc.merchantId = item.merchantId
            acc.placeId = boundStall.id
            acc.stall = boundStall.name
            if (acc.menuItemId == null) acc.menuItemId = item.id
            if (acc.referencePriceCents == null && item.referencePriceCents != null) {
                acc.referencePriceCents = item.referencePriceCents
            }
        }

        relevantRecords.forEach { record ->
            val seen = mutableSetOf<String>()
            record.displayLines.forEach lineLoop@{ line ->
                val seller = record.sourceOf(line)
                val bound = location(record.locationOf(line), seller) ?: return@lineLoop
                val effectiveMerchantId = seller ?: bound.merchantId
                val name = line.name.trim()
                if (name.isEmpty()) return@lineLoop
                val key = dishKey(name, effectiveMerchantId, bound.id)
                if (!seen.add(key)) return@lineLoop
                val acc = dishData.getOrPut(key) { DishAccumulator(name) }
                acc.timesEaten += 1
                acc.merchantId = effectiveMerchantId
                acc.placeId = bound.id
                if (acc.stall == null) acc.stall = line.stall ?: record.stall ?: bound.name
                if (acc.referencePriceCents == null) {
                    acc.referencePriceCents = line.paidPriceCents?.div(line.quantity.coerceAtLeast(1))
                        ?: record.paidPriceCents.takeIf { record.items.isEmpty() }
                }
            }
        }
        trackedItems.filter { it.merchantId in relevantMerchantIds }.forEach { tracked ->
            val boundStall = location(null, tracked.merchantId) ?: return@forEach
            val name = tracked.itemName.trim()
            if (name.isEmpty()) return@forEach
            val key = dishKey(name, tracked.merchantId, boundStall.id)
            val acc = dishData.getOrPut(key) { DishAccumulator(name) }
            if (acc.merchantId == null) acc.merchantId = tracked.merchantId
            if (acc.placeId == null) acc.placeId = boundStall.id
            if (acc.stall == null) acc.stall = boundStall.name
        }

        val dishes = dishData.values.map { acc ->
            CanteenDishOption(
                name = acc.name,
                placeId = acc.placeId,
                merchantId = acc.merchantId,
                stall = acc.stall,
                referencePriceCents = acc.referencePriceCents,
                timesEaten = acc.timesEaten,
                menuItemId = acc.menuItemId,
            )
        }.sortedWith(compareByDescending<CanteenDishOption> { it.timesEaten }.thenBy { it.name })

        val stalls = stalls.map { stall ->
            val matchingNames = dishes.filter { it.placeId == stall.id }.map { it.name }.distinct()
            CanteenStallOption(
                placeId = stall.id,
                name = stall.name,
                merchantId = stall.merchantId,
                floor = stall.floor,
                dishNames = matchingNames,
            )
        }

        return CanteenSelection(
            canteenId = canteen.id,
            canteenName = canteen.name,
            canteenLabel = canteen.name,
            stalls = stalls,
            dishes = dishes,
        )
    }

    private data class DishAccumulator(
        val name: String,
        var merchantId: String? = null,
        var placeId: String? = null,
        var stall: String? = null,
        var referencePriceCents: Long? = null,
        var timesEaten: Int = 0,
        var menuItemId: String? = null,
    )
}
