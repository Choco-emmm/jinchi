package com.campuseats.storage

/** 食堂内选餐的一个档口选项（来自档口商家或用餐记录里的具名档口）。 */
data class CanteenStallOption(
    val key: String,
    val name: String,
    val merchantId: String?,
    val floor: String?,
    val dishNames: List<String>,
)

/** 食堂内选餐的一道菜 / 单品选项。 */
data class CanteenDishOption(
    val name: String,
    val merchantId: String?,
    val stall: String?,
    val referencePriceCents: Long?,
    val timesEaten: Int,
)

/** 「在某个食堂内选档口和菜品」视图模型（B06 / Spec2-9）。 */
data class CanteenSelection(
    val canteenId: String,
    val canteenName: String,
    val canteenLabel: String,
    val stalls: List<CanteenStallOption>,
    val dishes: List<CanteenDishOption>,
) {
    fun dishesForStall(stallKey: String?): List<CanteenDishOption> {
        if (stallKey == null) return dishes
        val stall = stalls.firstOrNull { it.key == stallKey } ?: return emptyList()
        return dishes.filter { dish ->
            (stall.merchantId != null && dish.merchantId == stall.merchantId) ||
                dish.stall?.trim()?.equals(stall.name, ignoreCase = true) == true ||
                stall.dishNames.any { it.trim().equals(dish.name, ignoreCase = true) }
        }
    }
}

/** 聚合指定食堂下的档口与菜品（仅读取记录，不写任何数据）。 */
object CanteenSelectionComposer {
    private fun normalize(raw: String): String = raw.trim().lowercase()

    fun compose(
        canteen: MerchantProfile,
        merchants: List<MerchantProfile>,
        records: List<MealRecord>,
        trackedItems: List<TrackedItem>,
    ): CanteenSelection {
        val parentCanteen = canteen.merchant.canteen?.trim().orEmpty()
        val stallProfiles = if (parentCanteen.isEmpty()) emptyList() else merchants.filter { candidate ->
            candidate.merchant.id != canteen.merchant.id &&
                candidate.merchant.canteen?.trim().orEmpty() == parentCanteen &&
                !candidate.merchant.stall?.trim().isNullOrEmpty()
        }
        val relevantIds = (listOf(canteen.merchant.id) + stallProfiles.map { it.merchant.id }).toSet()
        val profileById = merchants.associateBy { it.merchant.id }

        val stallOrder = LinkedHashMap<String, String>()
        val stallMerchant = mutableMapOf<String, String?>()
        val stallFloor = mutableMapOf<String, String?>()
        stallProfiles.forEach { profile ->
            val stallName = profile.merchant.stall?.trim()?.takeIf(String::isNotEmpty)
                ?: profile.merchant.name.trim()
            val key = normalize(stallName)
            if (key.isNotEmpty()) {
                stallOrder.putIfAbsent(key, stallName)
                stallMerchant.putIfAbsent(key, profile.merchant.id)
                stallFloor.putIfAbsent(key, profile.merchant.floor?.trim()?.takeIf(String::isNotEmpty))
            }
        }
        // 用餐记录里的具名档口（即使没有单独的档口商家档案）也要可在食堂内选到。
        records.filter { it.merchantId == canteen.merchant.id }
            .forEach { record ->
                val stallName = record.stall?.trim()?.takeIf(String::isNotEmpty) ?: return@forEach
                val key = normalize(stallName)
                stallOrder.putIfAbsent(key, stallName)
                stallMerchant.putIfAbsent(key, null)
                stallFloor.putIfAbsent(key, null)
            }

        // 菜品聚合：最近记录在前，取最近一次出现的写法与实付价。
        val dishData = LinkedHashMap<String, DishAccumulator>()
        val orderedRecords = records.filter { it.merchantId in relevantIds }.orderedTimedThenUntimed()
        orderedRecords.forEach { record ->
            val merchant = record.merchantId?.let(profileById::get)?.merchant
            record.itemNames.forEach { rawName ->
                val name = rawName.trim()
                if (name.isEmpty()) return@forEach
                val key = normalize(name)
                val acc = dishData.getOrPut(key) { DishAccumulator(name) }
                acc.timesEaten += 1
                if (acc.merchantId == null) acc.merchantId = record.merchantId
                if (acc.stall == null) {
                    acc.stall = record.stall?.trim()?.takeIf(String::isNotEmpty)
                        ?: merchant?.stall?.trim()?.takeIf(String::isNotEmpty)
                }
                if (acc.referencePriceCents == null && record.paidPriceCents != null) {
                    acc.referencePriceCents = record.paidPriceCents
                }
            }
        }
        trackedItems.filter { it.merchantId in relevantIds }.forEach { tracked ->
            val name = tracked.itemName.trim()
            if (name.isEmpty()) return@forEach
            val key = normalize(name)
            val acc = dishData.getOrPut(key) { DishAccumulator(name) }
            if (acc.merchantId == null) acc.merchantId = tracked.merchantId
            if (acc.stall == null) {
                acc.stall = profileById[tracked.merchantId]?.merchant?.stall?.trim()?.takeIf(String::isNotEmpty)
            }
        }

        val dishes = dishData.values.map { acc ->
            CanteenDishOption(
                name = acc.name,
                merchantId = acc.merchantId,
                stall = acc.stall,
                referencePriceCents = acc.referencePriceCents,
                timesEaten = acc.timesEaten,
            )
        }.sortedWith(compareByDescending<CanteenDishOption> { it.timesEaten }.thenBy { it.name })

        val stalls = stallOrder.map { (key, name) ->
            val merchantId = stallMerchant[key]
            val matchingNames = LinkedHashSet<String>()
            orderedRecords.forEach { record ->
                val sameMerchant = merchantId != null && record.merchantId == merchantId
                val sameStall = record.stall?.trim()?.equals(name, ignoreCase = true) == true
                if (sameMerchant || sameStall) {
                    record.itemNames.map { it.trim() }.filter { it.isNotEmpty() }.forEach { matchingNames += it }
                }
            }
            if (merchantId != null) {
                trackedItems.filter { it.merchantId == merchantId }.forEach { tracked ->
                    tracked.itemName.trim().takeIf { it.isNotEmpty() }?.let { matchingNames += it }
                }
            }
            CanteenStallOption(
                key = key,
                name = name,
                merchantId = merchantId,
                floor = stallFloor[key],
                dishNames = matchingNames.toList(),
            )
        }

        return CanteenSelection(
            canteenId = canteen.merchant.id,
            canteenName = canteen.merchant.name,
            canteenLabel = canteen.merchant.canteen?.trim()?.takeIf(String::isNotEmpty) ?: canteen.merchant.name,
            stalls = stalls,
            dishes = dishes,
        )
    }

    private data class DishAccumulator(
        val name: String,
        var merchantId: String? = null,
        var stall: String? = null,
        var referencePriceCents: Long? = null,
        var timesEaten: Int = 0,
    )
}