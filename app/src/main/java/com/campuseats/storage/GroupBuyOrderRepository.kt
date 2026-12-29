package com.campuseats.storage

import com.campuseats.core.Clock
import com.campuseats.delivery.DeliveryEtaEstimator
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.GroupBuyOrderDao
import com.campuseats.storage.db.GroupBuyOrderEntity
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 跟团订单仓库：0..N 笔订单强归属一次开团活动，删除活动时随外键级联清理。
 */
class GroupBuyOrderRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) {
    private val orderDao: GroupBuyOrderDao = database.groupBuyOrderDao()
    private val activityDao = database.groupBuyActivityDao()
    private val activityLinkDao = database.activityPickupPointDao()

    fun observeOrders(): Flow<List<GroupBuyOrder>> =
        orderDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun observeOrdersForActivity(activityId: String): Flow<List<GroupBuyOrder>> =
        orderDao.observeByActivity(activityId).map { rows -> rows.map { it.toDomain() } }

    suspend fun getOrder(orderId: String): GroupBuyOrder? = orderDao.getById(orderId)?.toDomain()

    suspend fun getAllOrders(): List<GroupBuyOrder> = orderDao.getAllOrders().map { it.toDomain() }

    suspend fun upsert(draft: GroupBuyOrderDraft): GroupBuyOrder = database.withTransaction {
        val activity = requireNotNull(activityDao.getById(draft.activityId)) { "开团活动不存在，无法记录跟团订单" }
        // 订单实际点必须落在活动提供的取餐点集合内（主点计入集合）；越界选择拒绝保存，未选择（null）保留。
        // 活动未显式定义提供集合（旧数据 / 自动捕获未填点）时放宽到旧行为：已知点或空值均可保存。
        val offeredIds = (activityLinkDao.listPointIdsForActivity(activity.id) + listOfNotNull(activity.pickupPointId)).toSet()
        if (offeredIds.isNotEmpty()) {
            require(draft.pickupPointId == null || draft.pickupPointId in offeredIds) {
                "所选取餐点不属于该活动提供的取餐点"
            }
        }

        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { orderDao.getById(it) }
        if (draft.id != null) requireNotNull(existing) { "跟团订单不存在" }

        // 商品行重存时按「品名 + 单价」对齐保留既有实收量；对不上的新行从 0 起算。
        val previousByKey = existing?.items.orEmpty().associateBy { it.lineKey() }
        val items = draft.items
            .map {
                val ordered = it.quantity.coerceAtLeast(1)
                val prior = previousByKey[it.lineKey()]?.receivedQuantity ?: 0
                GroupBuyOrderItem(
                    name = it.name.trim(),
                    quantity = ordered,
                    unitPriceCents = it.unitPriceCents.coerceAtLeast(0),
                    receivedQuantity = prior.coerceIn(0, ordered),
                )
            }
            .filter { it.name.isNotEmpty() }
        require(items.isNotEmpty()) { "请至少填写一个商品" }

        val autoTotal = items.sumOf { it.subtotalCents }
        val manualTotal = draft.totalPaidCents?.takeIf { it >= 0 && it != autoTotal }
        val now = clock.nowEpochMillis()

        val distanceTier = draft.distanceTierOverride
            ?: DeliveryEtaEstimator.tierOf(draft.origin, draft.destinationProvince)
        val autoEta = if (
            !draft.etaManuallyOverridden &&
            draft.shipDateEpochDay != null &&
            draft.courier != null &&
            distanceTier != null
        ) {
            DeliveryEtaEstimator.estimate(draft.shipDateEpochDay, draft.courier, distanceTier)
        } else {
            null
        }
        val etaStart = if (draft.etaManuallyOverridden) draft.etaStartEpochDay else autoEta?.startEpochDay
        val etaEnd = if (draft.etaManuallyOverridden) draft.etaEndEpochDay else autoEta?.endEpochDay

        val entity = GroupBuyOrderEntity(
            id = existing?.id ?: draft.id ?: UUID.randomUUID().toString(),
            activityId = draft.activityId,
            items = items,
            totalPaidCents = manualTotal,
            totalManuallyOverridden = manualTotal != null,
            shipDateEpochDay = draft.shipDateEpochDay,
            courier = draft.courier,
            origin = draft.origin?.trim()?.takeIf { it.isNotEmpty() },
            destinationProvince = draft.destinationProvince?.trim()?.takeIf { it.isNotEmpty() },
            distanceTierOverride = draft.distanceTierOverride,
            etaStartEpochDay = etaStart,
            etaEndEpochDay = etaEnd,
            etaManuallyOverridden = draft.etaManuallyOverridden,
            calendarEventId = existing?.calendarEventId,
            calendarSyncEnabled = draft.calendarSyncEnabled,
            notes = draft.notes?.trim()?.takeIf { it.isNotEmpty() },
            received = existing?.received,
            orderImagePaths = draft.orderImagePaths.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_ORDER_IMAGES),
            pickupPointId = draft.pickupPointId?.takeIf { it.isNotBlank() },
            pickupPointRaw = draft.pickupPointRaw?.trim()?.takeIf { it.isNotEmpty() },
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )
        orderDao.upsert(entity)
        entity.toDomain()
    }

    suspend fun linkWish(item: TrackedItem, entry: InflightOrderEntry, tracked: TrackedItemRepository) =
        database.withTransaction {
            val current = requireNotNull(getOrder(entry.orderId)) { "订单已删除" }
            require(current == entry.order && activityDao.getById(current.activityId)?.merchantId == item.merchantId &&
                current.items.any { it.name.trim() == item.itemName.trim() } &&
                tracked.trackedItems().any { it == item }) { "订单或想买条目已变化，请重新选择" }
            tracked.setLinkedOrder(item.id, current.id)
        }

    suspend fun saveWishOrder(item: TrackedItem, activityId: String, count: Int, tracked: TrackedItemRepository) =
        database.withTransaction {
            val activity = requireNotNull(activityDao.getById(activityId))
            require(activity.merchantId == item.merchantId && activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY)
            require(count > 0 && tracked.trackedItems().any { it == item }) { "想买条目已变化，请重新选择" }
            val saved = upsert(GroupBuyOrderDraft(activityId = activityId,
                items = listOf(GroupBuyOrderItem(item.itemName, count))))
            tracked.setLinkedOrder(item.id, saved.id)
        }

    /** 同一事务核对收货快照、累计实收并写入本次入库量。 */
    suspend fun receiveIntoPantry(
        entry: InflightOrderEntry,
        counts: List<Int>,
        pantry: PantryRepository,
    ) = database.withTransaction {
        val order = requireNotNull(getOrder(entry.orderId)) { "订单已删除" }
        val activity = activityDao.getById(order.activityId)
        val lines = order.inflightLines(pantry.itemsForOrder(order.id))
        require(order == entry.order && lines == entry.lines &&
            activity?.merchantId == entry.merchantId && activity?.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY
        ) { "订单或入库数量已变化，请重新打开" }
        require(counts.size == lines.size && counts.any { it > 0 })
        val drafts = lines.mapIndexedNotNull { index, line ->
            val count = counts[index]
            require(count in 0..(if (entry.awaitingImport) line.awaitingImport else line.remaining))
            if (count == 0) return@mapIndexedNotNull null
            PantryItemDraft(
                merchantId = entry.merchantId, itemName = line.name, quantity = count, unit = "份",
                storageType = PantryStorageType.UNSET,
                referencePriceCents = order.items[index].unitPriceCents.takeIf { it > 0 },
            )
        }
        if (!entry.awaitingImport) recordReceipt(order.id, counts)
        val updated = requireNotNull(getOrder(order.id))
        val received = updated.items.map { item ->
            if (updated.receivedCount == 0 && updated.isReceived) item.copy(receivedQuantity = item.quantity) else item
        }
        pantry.importOrderItems(order.id, drafts, received)
    }

    suspend fun recordReceipt(orderId: String, receivedQuantities: List<Int>) {
        database.withTransaction {
            val order = requireNotNull(orderDao.getById(orderId)) { "订单已删除" }
            require(activityDao.getById(order.activityId)?.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY)
            val merged = order.items.mapIndexed { index, item ->
                val ordered = item.quantity.coerceAtLeast(1)
                val thisTime = receivedQuantities.getOrNull(index)?.coerceAtLeast(0) ?: 0
                val next = (item.receivedQuantity.coerceIn(0, ordered) + thisTime).coerceIn(0, ordered)
                item.copy(receivedQuantity = next)
            }
            val received = merged.any { it.receivedQuantity > 0 }
            orderDao.upsert(
                order.copy(
                    items = merged,
                    received = received,
                    updatedAtEpochMillis = clock.nowEpochMillis(),
                ),
            )
        }
    }

    suspend fun setReceived(orderId: String, received: Boolean, removeStock: Boolean = false) {
        database.withTransaction {
            val order = requireNotNull(orderDao.getById(orderId)) { "订单已删除" }
            require(activityDao.getById(order.activityId)?.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY)
            if (removeStock) {
                require(!received)
                val pantry = database.pantryItemDao()
                val items = pantry.getAll().filter { it.sourceOrderId == orderId }
                val canRemove = items.all {
                    it.depletedAtEpochMillis == null && it.quantity == it.initialStockQuantity && it.consumedQuantity == 0L
                }
                require(canRemove) {
                    "已有消费或无法核实初始数量，请选择保留库存"
                }
                items.forEach { pantry.delete(it.id) }
            }
            // 撤销收货时逐行清空实收量；整单收货（快捷入口）按购买量补齐实收；
            // 保留的囤货批次与来源关联仍按 removeStock 规则保留。
            val items = if (received) {
                order.items.map { it.copy(receivedQuantity = it.quantity.coerceAtLeast(1)) }
            } else {
                order.items.map { it.copy(receivedQuantity = 0) }
            }
            orderDao.upsert(order.copy(items = items, received = received, updatedAtEpochMillis = clock.nowEpochMillis()))
        }
    }

    suspend fun updateCalendarEventId(orderId: String, eventId: String?): GroupBuyOrder? {
        orderDao.updateCalendarEventId(orderId, eventId, clock.nowEpochMillis())
        return orderDao.getById(orderId)?.toDomain()
    }

    suspend fun delete(orderId: String) {
        orderDao.delete(orderId)
    }
}
