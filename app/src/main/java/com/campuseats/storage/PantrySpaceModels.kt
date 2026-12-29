package com.campuseats.storage

/**
 * 三温区手动饱和度：用户对该空间的定性标记。
 * 手动标记优先于按件数与上限推导；未设置表示用户尚未配置，不打扰。
 */
enum class PantrySpaceStatus(val displayName: String) {
    UNSET("未设置"),
    UNAVAILABLE("无此空间"),
    PLENTY("充裕"),
    GETTING_FULL("较满"),
    FULL("已满"),
}

/** 单个温区的空间配置：状态 + 可选件数上限 + 可选一句话容积备注，逐温区持久化。 */
data class PantrySpaceConfig(
    val status: PantrySpaceStatus = PantrySpaceStatus.UNSET,
    val softItemCap: Int? = null,
    val capacityNote: String? = null,
)

/** 单个温区的实时空间摘要：现货件数、手动状态、件数上限对比与有效饱和度。 */
data class ZoneSpaceSummary(
    val storageType: PantryStorageType,
    /** 当前未耗尽囤货条目件数之和。 */
    val currentItemCount: Int,
    val manualStatus: PantrySpaceStatus,
    val softItemCap: Int?,
    val capacityNote: String?,
    /** 手动状态优先；未手动标记时按件数 / 上限推导得出的有效饱和度。 */
    val effectiveStatus: PantrySpaceStatus,
    /** 按件数上限剩余的额度；未设置上限时为 null。 */
    val remainingAgainstCap: Int?,
)

/**
 * 件数对比文案：仅在已设上限时显示「16 / 20 件」；未设上限只给现货件数。
 * 件数只反映相对用户设定上限的数量，不据此推断实际体积。
 */
fun ZoneSpaceSummary.capComparisonText(): String =
    softItemCap?.let { cap -> "$currentItemCount / $cap 件" } ?: "$currentItemCount 件"

/** 一笔「已下单、尚未一键入库」的线上团购跟团订单在途排单。 */
data class InflightOrderEntry(
    val activityId: String,
    val orderId: String,
    val merchantId: String,
    val merchantName: String?,
    val itemNames: List<String>,
    val totalItemCount: Int,
    /** 预计发货 / 收货与承运等履约信息一句话；无可展示信息时为 null。 */
    val shipLabel: String?,
    /** true 表示已收货、等待一键入库；false 表示仍在途。 */
    val awaitingImport: Boolean = false,
    /** 履约状态派生自订单真实证据，三处在途视图共用同一口径。 */
    val state: OrderFulfillmentState = OrderFulfillmentState.IN_TRANSIT,
    /** 订单备注（如有）；在途列表与订单详情保持同一订单口径。 */
    val notes: String? = null,
    val order: GroupBuyOrder? = null,
    val lines: List<InflightLine> = emptyList(),
)

/**
 * 空间与在途排单聚合结果：同一份输出既渲染囤货页本地面板，也作为
 * AI 采购建议上下文底座，保证降级视图与 AI 视图口径一致。
 */
data class PantrySpaceSnapshot(
    val zones: List<ZoneSpaceSummary>,
    val inflightOrders: List<InflightOrderEntry>,
    /** 已收货、等待一键入库的跟团订单；与在途订单分组展示。 */
    val receivedOrders: List<InflightOrderEntry> = emptyList(),
    /** 待发货：已下单但尚无发货 / 预计收货证据的跟团订单，单独成组可查。 */
    val pendingShipmentOrders: List<InflightOrderEntry> = emptyList(),
    val importedOrders: List<InflightOrderEntry> = emptyList(),
) {
    /** 全部在途跟团订单的件数压力合计。 */
    val inflightItemCount: Int get() = inflightOrders.sumOf { it.totalItemCount }

    /** 已收货待入库订单的件数合计。 */
    val awaitingImportItemCount: Int get() = receivedOrders.sumOf { it.totalItemCount }

    /** 待发货订单的件数合计。 */
    val pendingShipmentItemCount: Int get() = pendingShipmentOrders.sumOf { it.totalItemCount }

    val hasPendingOrders: Boolean
        get() = inflightOrders.isNotEmpty() || receivedOrders.isNotEmpty() ||
            pendingShipmentOrders.isNotEmpty()
}

internal val PantryItem.importedQuantity: Int
    get() = initialStockQuantity ?: (quantity + consumedQuantity).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

data class InflightLine(val name: String, val quantity: Int, val received: Int, val imported: Int) {
    val remaining get() = quantity - received
    val awaitingImport get() = (received - imported).coerceAtLeast(0)
}

internal fun GroupBuyOrder.inflightLines(stock: List<PantryItem>): List<InflightLine> {
    val totals = stock.filter { it.sourceOrderId == id }.groupBy { it.itemName.trim() }
        .mapValues { (_, rows) -> rows.sumOf { it.importedQuantity } }.toMutableMap()
    return items.map { item ->
        val quantity = item.quantity.coerceAtLeast(1)
        val received = if (isReceived && receivedCount == 0) quantity else item.receivedQuantity.coerceIn(0, quantity)
        val key = item.name.trim()
        val total = totals[key] ?: 0
        val imported = minOf(total, if (receivedCount == 0) quantity else received)
        totals[key] = total - imported
        InflightLine(item.name, quantity, received, imported)
    }
}
