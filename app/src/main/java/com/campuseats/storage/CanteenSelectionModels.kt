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
        val stall = stalls.firstOrNull { it.placeId == stallPlaceId } ?: return emptyList()
        return dishes.filter { dish ->
            dish.placeId == stallPlaceId ||
                (stall.merchantId != null && dish.merchantId == stall.merchantId)
        }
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
        val stallByMerchantId = stalls.mapNotNull { place ->
            place.merchantId?.let { it to place }
        }.toMap()
        val relevantMerchantIds = stallByMerchantId.keys

        // 只保留归属到本食堂场所或其下辖档口场所（含挂靠商家）的记录。
        val relevantRecords = records.filter { record ->
            record.placeId in relevantPlaceIds || record.merchantId in relevantMerchantIds
        }.orderedTimedThenUntimed()

        val dishData = LinkedHashMap<String, DishAccumulator>()

        // 商家菜单先入表：不同商家同名菜独立，带稳定单品 ID 与参考价。
        menuItems.filter { it.merchantId in relevantMerchantIds }.forEach { item ->
            val name = item.name.trim()
            if (name.isEmpty()) return@forEach
            val boundStall = stallByMerchantId[item.merchantId]
            val key = dishKey(name, item.merchantId, boundStall?.id)
            val acc = dishData.getOrPut(key) { DishAccumulator(name) }
            acc.merchantId = item.merchantId
            acc.placeId = boundStall?.id
            acc.stall = boundStall?.name
            if (acc.menuItemId == null) acc.menuItemId = item.id
            if (acc.referencePriceCents == null && item.referencePriceCents != null) {
                acc.referencePriceCents = item.referencePriceCents
            }
        }

        relevantRecords.forEach { record ->
            val boundStall = record.merchantId?.let(stallByMerchantId::get)
                ?: record.placeId?.let { placeId -> stalls.firstOrNull { it.id == placeId } }
            val dishPlaceId = record.placeId?.takeIf { it in relevantPlaceIds } ?: boundStall?.id
            val effectiveMerchantId = record.merchantId ?: boundStall?.merchantId
            record.itemNames.forEach { rawName ->
                val name = rawName.trim()
                if (name.isEmpty()) return@forEach
                val key = dishKey(name, effectiveMerchantId, dishPlaceId)
                val acc = dishData.getOrPut(key) { DishAccumulator(name) }
                acc.timesEaten += 1
                if (acc.merchantId == null) acc.merchantId = effectiveMerchantId
                if (acc.placeId == null) acc.placeId = dishPlaceId
                if (acc.stall == null) {
                    acc.stall = record.stall?.trim()?.takeIf(String::isNotEmpty)
                        ?: boundStall?.name
                }
                if (acc.referencePriceCents == null && record.paidPriceCents != null) {
                    acc.referencePriceCents = record.paidPriceCents
                }
            }
        }
        trackedItems.filter { it.merchantId in relevantMerchantIds }.forEach { tracked ->
            val boundStall = stallByMerchantId[tracked.merchantId]
            val name = tracked.itemName.trim()
            if (name.isEmpty()) return@forEach
            val key = dishKey(name, tracked.merchantId, boundStall?.id)
            val acc = dishData.getOrPut(key) { DishAccumulator(name) }
            if (acc.merchantId == null) acc.merchantId = tracked.merchantId
            if (acc.placeId == null) acc.placeId = boundStall?.id
            if (acc.stall == null) acc.stall = boundStall?.name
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
            val matchingNames = LinkedHashSet<String>()
            relevantRecords.forEach { record ->
                val samePlace = record.placeId == stall.id
                val sameMerchant = stall.merchantId != null && record.merchantId == stall.merchantId
                if (samePlace || sameMerchant) {
                    record.itemNames.map { it.trim() }.filter { it.isNotEmpty() }.forEach { matchingNames += it }
                }
            }
            if (stall.merchantId != null) {
                menuItems.filter { it.merchantId == stall.merchantId }.forEach { item ->
                    item.name.trim().takeIf { it.isNotEmpty() }?.let { matchingNames += it }
                }
                trackedItems.filter { it.merchantId == stall.merchantId }.forEach { tracked ->
                    tracked.itemName.trim().takeIf { it.isNotEmpty() }?.let { matchingNames += it }
                }
            }
            CanteenStallOption(
                placeId = stall.id,
                name = stall.name,
                merchantId = stall.merchantId,
                floor = stall.floor,
                dishNames = matchingNames.toList(),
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
