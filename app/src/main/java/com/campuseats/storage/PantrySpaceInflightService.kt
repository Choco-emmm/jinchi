package com.campuseats.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate

/**
 * 空间与在途排单聚合端口：UI 本地面板与 AI 采购建议上下文共用同一份只读口径，
 * 具体计算全部在纯 Kotlin 聚合服务内完成，不在界面层算命。
 */
interface PantrySpaceSnapshotProvider {
    fun observeSnapshot(): Flow<PantrySpaceSnapshot>
}

/**
 * 三温区空间摘要 + 尚未入库的线上团购在途排单确定性聚合：
 * - 现货按温区汇总未耗尽件数；手动饱和度优先，其次按件数 / 上限推导；
 * - 在途仅保留归属线上团购、尚未确认收货的订单；旧订单兼容入库记录。
 */
class PantrySpaceInflightService(
    private val pantry: PantryRepository,
    private val orders: GroupBuyOrderRepository,
    private val activities: GroupBuyRepository,
    private val merchants: MerchantRepository,
    private val preferences: UserPreferencesRepository,
    private val clock: com.campuseats.core.Clock = com.campuseats.core.SystemClock(),
) : PantrySpaceSnapshotProvider {

    override fun observeSnapshot(): Flow<PantrySpaceSnapshot> {
        val core = combine(
            pantry.observeAll(),
            orders.observeOrders(),
            activities.observeActivities(),
            merchants.observeMerchants(),
        ) { stock, orderList, activityList, profiles ->
            Core(stock, stock.mapNotNull { it.sourceOrderId }.toSet(), orderList, activityList, profiles)
        }
        return combine(preferences.observePreferences(), core) { prefs, core ->
            aggregate(
                stock = core.stock,
                importedOrderIds = core.importedOrderIds,
                orderList = core.orderList,
                activityList = core.activityList,
                profiles = core.profiles,
                prefs = prefs,
            )
        }
    }

    internal fun aggregate(
        stock: List<PantryItem>,
        importedOrderIds: Set<String>,
        orderList: List<GroupBuyOrder>,
        activityList: List<GroupBuyActivity>,
        profiles: List<MerchantProfile>,
        prefs: UserPreferences,
    ): PantrySpaceSnapshot {
        val counts = stock
            .filterNot { it.isDepleted }
            .groupingBy { it.storageType }
            .fold(0) { acc, item -> acc + item.quantity.coerceAtLeast(0) }

        val zones = PantryStorageType.physicalZones.map { type ->
            val config = prefs.pantrySpace[type] ?: PantrySpaceConfig()
            val count = counts[type] ?: 0
            ZoneSpaceSummary(
                storageType = type,
                currentItemCount = count,
                manualStatus = config.status,
                softItemCap = config.softItemCap,
                capacityNote = config.capacityNote,
                effectiveStatus = effectiveStatus(config.status, config.softItemCap, count),
                remainingAgainstCap = config.softItemCap?.let { it - count },
            )
        }

        val activitiesById = activityList.associateBy { it.id }
        val namesByMerchant = profiles.associate { it.merchant.id to it.merchant.name }
        val online = orderList.filter { order ->
            val activity = activitiesById[order.activityId] ?: return@filter false
            activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY
        }
        val todayEpochDay = clock.today().toEpochDay()
        fun entry(order: GroupBuyOrder): InflightOrderEntry {
            val activity = activitiesById[order.activityId]!!
            val lines = order.inflightLines(stock)
            val pending = lines.sumOf { it.awaitingImport }
            val state = when {
                pending > 0 && stock.any { it.sourceOrderId == order.id } -> OrderFulfillmentState.AWAITING_IMPORT
                else -> order.fulfillmentState(importedOrderIds, todayEpochDay)
            }
            val awaitingImport = state == OrderFulfillmentState.AWAITING_IMPORT
            return InflightOrderEntry(
                activityId = activity.id,
                orderId = order.id,
                merchantId = activity.merchantId,
                merchantName = namesByMerchant[activity.merchantId],
                itemNames = order.items.map { it.name },
                order = order,
                lines = lines,
                totalItemCount = if (awaitingImport) pending else if (state == OrderFulfillmentState.IMPORTED) {
                    order.itemCount
                } else order.remainingCount,
                shipLabel = buildShipLabel(order, state),
                awaitingImport = awaitingImport,
                state = state,
                notes = order.notes,
            )
        }
        val grouped = online.map(::entry).groupBy { it.state }

        return PantrySpaceSnapshot(
            zones = zones,
            inflightOrders = grouped[OrderFulfillmentState.IN_TRANSIT].orEmpty(),
            receivedOrders = grouped[OrderFulfillmentState.AWAITING_IMPORT].orEmpty(),
            pendingShipmentOrders = grouped[OrderFulfillmentState.PENDING_SHIPMENT].orEmpty(),
            importedOrders = grouped[OrderFulfillmentState.IMPORTED].orEmpty(),
        )
    }

    private fun effectiveStatus(manual: PantrySpaceStatus, cap: Int?, count: Int): PantrySpaceStatus {
        if (manual != PantrySpaceStatus.UNSET) return manual
        if (cap == null) return PantrySpaceStatus.UNSET
        return when {
            count >= cap -> PantrySpaceStatus.FULL
            count >= (cap * 3 / 4) -> PantrySpaceStatus.GETTING_FULL
            else -> PantrySpaceStatus.PLENTY
        }
    }

    private fun buildShipLabel(order: GroupBuyOrder, state: OrderFulfillmentState): String? {
        val parts = mutableListOf<String>()
        val shipDay = order.shipDateEpochDay
        val eta = when {
            state == OrderFulfillmentState.PENDING_SHIPMENT && shipDay != null ->
                "预计 ${dayText(shipDay)} 发货"
            order.etaStartEpochDay != null -> {
                val end = order.etaEndEpochDay ?: order.etaStartEpochDay!!
                "预计收货 ${dayText(order.etaStartEpochDay!!)}–${dayText(end)}"
            }
            shipDay != null -> "预计发货 ${dayText(shipDay)}"
            else -> null
        }
        eta?.let { parts += it }
        order.courier?.let { parts += it.displayName }
        order.origin?.let { parts += "发货地 $it" }
        return parts.ifEmpty { null }?.joinToString(" · ")
    }

    private fun dayText(epochDay: Long): String {
        val date = LocalDate.ofEpochDay(epochDay)
        return "%d/%02d".format(date.monthValue, date.dayOfMonth)
    }

    private data class Core(
        val stock: List<PantryItem>,
        val importedOrderIds: Set<String>,
        val orderList: List<GroupBuyOrder>,
        val activityList: List<GroupBuyActivity>,
        val profiles: List<MerchantProfile>,
    )
}
