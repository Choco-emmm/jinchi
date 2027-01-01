package com.campuseats.storage

import com.campuseats.storage.db.CampusEatsDatabase
import java.util.UUID

/** 由用餐写事务调用。按稳定批次 ID 计算差额，不撤销本次记餐之后的其他消耗。 */
internal suspend fun CampusEatsDatabase.reconcileMealBatches(
    before: List<MealLine>, after: List<MealLine>, now: Long,
): List<MealLine> {
    val previous = before.filter { it.pantryBatchId != null }.associateBy { it.consumeId }
    val retained = after.filter { it.pantryBatchId != null }.mapNotNull { it.consumeId }
    require(retained.distinct().size == retained.size && retained.all { it in previous }) { "库存关联已变化，请重新打开记录" }
    val dao = pantryItemDao()
    // 先归还移除或减量的部分，允许同一批次重新选择。
    for ((key, old) in previous) {
        val current = after.firstOrNull { it.consumeId == key && it.pantryBatchId == old.pantryBatchId }
        val restore = old.quantity - (current?.quantity ?: 0)
        if (restore <= 0) continue
        val stock = dao.getById(requireNotNull(old.pantryBatchId)) ?: continue
        require(stock.consumedQuantity >= restore) { "「${old.name}」库存已调整，请核对批次" }
        dao.update(stock.copy(quantity = Math.addExact(stock.quantity, restore),
            consumedQuantity = stock.consumedQuantity - restore, depletedAtEpochMillis = null,
            lastAdjustReason = null, updatedAtEpochMillis = now))
    }
    return after.map { line ->
        val batch = line.pantryBatchId ?: return@map line
        val old = line.consumeId?.let { previous[it] }
        require(old == null || old.pantryBatchId == batch) { "商品批次已变化" }
        val delta = line.quantity - (old?.quantity ?: 0)
        if (old != null && delta == 0) return@map line.copy(
            consumeValueCents = old.consumeValueCents, merchantId = old.merchantId,
            merchantNameSnapshot = old.merchantNameSnapshot,
        )
        val row = requireNotNull(dao.getById(batch)) { "「${line.name}」原批次已删除，请重新选择" }
        require(row.merchantId == line.merchantId) { "「${line.name}」来源不符，请重新选择" }
        require(delta <= 0 || (row.quantity >= delta && row.depletedAtEpochMillis == null)) {
            "「${line.name}」库存不足，当前剩余 ${row.quantity} ${row.unit}"
        }
        val item = row.toDomain()
        val count = kotlin.math.abs(delta)
        val start = row.consumedQuantity
        val first = item.valueForPortion(start)
        val value = if (delta < 0 && old != null) {
            // 保留原记录前几份的金额，后续消费或改价不能改变这餐的尾差。
            old.consumeValueCents?.let { amount ->
                amount / old.quantity * line.quantity + minOf(amount % old.quantity, line.quantity.toLong())
            }
        } else if (first == null || (old != null && old.consumeValueCents == null)) null else {
            val paid = item.allocatedPaidCents
            val portions = item.purchasedQuantity ?: item.initialStockQuantity
            val amount = if (paid != null && portions != null && portions > 0 && start + count <= portions) {
                val extra = (paid % portions - start).coerceIn(0L, count.toLong())
                paid / portions * count + extra
            } else first * count
            (old?.consumeValueCents ?: 0L) + amount
        }
        if (delta > 0) {
            val left = row.quantity - delta
            dao.update(row.copy(quantity = left, consumedQuantity = start + delta,
                depletedAtEpochMillis = now.takeIf { left == 0 },
                lastAdjustReason = if (left == 0) PantryConsumeReason.EATEN.name else row.lastAdjustReason,
                updatedAtEpochMillis = now))
        }
        line.copy(consumeId = old?.consumeId ?: UUID.randomUUID().toString(), consumeValueCents = value)
    }
}
