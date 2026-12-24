package com.campuseats.storage

import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.PantryConsumeSnapshotEntity
import com.campuseats.storage.db.PantryItemEntity
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

class ScreenshotAlreadyImported(val hashes: Set<String>) : IllegalArgumentException("截图已入库")

/**
 * 囤货条目仓库：批次级独立管理，现货按到期日从近到远排序（过期 / 临期置顶，
 * 无到期日靠后），归零写入耗尽时间并移出现货；扣减按组留快照，支持整组精确撤销。
 */
class PantryRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) : PantryStockSource, PantryContextSource {
    private val dao = database.pantryItemDao()
    private val snapshotDao = database.pantryConsumeSnapshotDao()
    private val merchantDao = database.merchantDao()

    fun observeAll(): Flow<List<PantryItem>> =
        dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    /** 当前现货：未耗尽，按到期日从近到远，过期 / 临期置顶，无到期日靠后。 */
    fun observeStock(): Flow<List<PantryItem>> =
        observeAll().map { items ->
            val today = todayEpochDay()
            items.filterNot { it.isDepleted }.sortedWith(stockComparator(today))
        }

    /** 已耗尽批次：支持一键再次补货入库。 */
    fun observeDepleted(): Flow<List<PantryItem>> =
        observeAll().map { items ->
            items.filter { it.isDepleted }
                .sortedByDescending { it.depletedAtEpochMillis ?: 0L }
        }

    /** 商家详情页内嵌的当前库存（不含已耗尽）。 */
    fun observeForMerchant(merchantId: String): Flow<List<PantryItem>> =
        dao.observeForMerchant(merchantId).map { rows ->
            val today = todayEpochDay()
            rows.map { it.toDomain() }
                .filterNot { it.isDepleted }
                .sortedWith(stockComparator(today))
        }

    /** 首页轻量卡片：现货中已过期 / 临期的批次。 */
    fun observeUrgentStock(): Flow<List<PantryItem>> =
        observeStock().map { items ->
            val today = todayEpochDay()
            items.filter { it.freshness(today) == PantryFreshness.EXPIRED ||
                it.freshness(today) == PantryFreshness.EXPIRING }
        }

    override suspend fun urgentStock(): List<PantryItem> = observeUrgentStock().first()

    override suspend fun stockPantryItems(): List<PantryItem> = observeStock().first()

    /** 已被囤货条目引用过的来源跟团订单 ID 集合；订单「已入库」标记只据此判定。 */
    fun observeImportedOrderIds(): Flow<Set<String>> =
        dao.observeDistinctSourceOrderIds().map { it.toSet() }

    /**
     * 已关联到指定跟团订单的囤货批次（含已耗尽），供收货入库前核对已入库量；
     * 只读快照，不回写订单。
     */
    suspend fun itemsForOrder(orderId: String): List<PantryItem> =
        dao.getForOrder(orderId).map { it.toDomain() }

    /**
     * 跟团订单单向一键入库：把订单商品清单写入囤货条目并打上来源订单 ID。本方法只写囤货表，
     * 不回写、不更新、不删除原跟团订单记录。
     *
     * 多轮部分收货（B25）：传入订单商品行后，按品名逐行计算「已实收 − 已入库」增量，已入库部分
     * 不重复写；既有批次补足增量，尚未入库的品名才新建批次。未传入商品行（旧路径 / 旧订单）时
     * 沿用整单幂等口径：订单一旦已有关联批次，重复提交不再写入。
     */
    suspend fun importOrderItems(
        sourceOrderId: String,
        drafts: List<PantryItemDraft>,
        orderLines: List<GroupBuyOrderItem> = emptyList(),
    ): List<PantryItem> {
        require(sourceOrderId.isNotBlank()) { "来源订单 ID 不能为空" }
        require(drafts.isNotEmpty()) { "请至少保留一个入库商品" }
        return database.withTransaction {
            val existing = dao.getAll().filter { it.sourceOrderId == sourceOrderId }
            val receipted = orderLines.any { it.receivedQuantity > 0 }
            if (!receipted) {
                if (existing.isNotEmpty()) return@withTransaction existing.map { it.toDomain() }
                return@withTransaction importPantryItems(drafts.map { it.copy(sourceOrderId = sourceOrderId) })
            }

            val existingByName = existing.groupBy { it.itemName.trim() }
            val linesByName = orderLines.associateBy { it.name.trim() }
            val toInsert = mutableListOf<PantryItemDraft>()
            val topUps = mutableListOf<Pair<String, Int>>()
            drafts.forEach { raw ->
                val draft = validateAndNormalize(raw)
                val line = linesByName[draft.itemName] ?: return@forEach
                val ordered = line.quantity.coerceAtLeast(1)
                val received = line.receivedQuantity.coerceIn(0, ordered)
                val already = existingByName[draft.itemName]?.sumOf { it.quantity } ?: 0
                val unimported = (received - already).coerceAtLeast(0)
                val qty = draft.quantity.coerceAtLeast(0).coerceAtMost(unimported)
                if (qty <= 0) return@forEach
                val existingBatch = existingByName[draft.itemName]?.firstOrNull()
                if (existingBatch != null) {
                    topUps.add(existingBatch.id to qty)
                } else {
                    toInsert.add(draft.copy(quantity = qty, sourceOrderId = sourceOrderId))
                }
            }
            val inserted = if (toInsert.isEmpty()) emptyList() else importPantryItems(toInsert)
            topUps.forEach { (id, delta) -> topUpExistingBatch(id, delta) }
            existing.map { it.toDomain() } + inserted
        }
    }

    /** 既有批次补足本次增量：只抬升现货与初始基线，保留已消耗量与扣减快照。 */
    private suspend fun topUpExistingBatch(id: String, delta: Int) {
        val entity = dao.getById(id) ?: return
        if (entity.depletedAtEpochMillis != null || delta <= 0) return
        dao.update(
            entity.copy(
                quantity = entity.quantity + delta,
                initialStockQuantity = (entity.initialStockQuantity ?: entity.quantity) + delta,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
    }

    suspend fun upsert(draft: PantryItemDraft): PantryItem = save(draft, original = null)

    /** 只校正打开时的现货，不把已删除的批次重新入库，也不覆盖随后发生的扣减。 */
    suspend fun editStock(original: PantryItem, draft: PantryItemDraft): PantryItem {
        require(draft.id == original.id && !original.isDepleted) { "请选择当前现货" }
        require(draft.quantity > 0) { "剩余数量需大于 0" }
        require(draft.referencePriceCents == null || draft.referencePriceCents >= 0) { "参考单价不能为负" }
        draft.purchasedQuantity?.let { purchased ->
            require(purchased > 0) { "购买总份数需大于 0" }
            require(purchased >= (original.initialStockQuantity ?: original.quantity)) {
                "购买总份数不能少于原入库量"
            }
        }
        // 购买总份数变了但没手动改参考单价时，按这单已分摊的实付总额重新折算，避免参考价停在旧值。
        val allocatedPaid = original.allocatedPaidCents
        val normalized = if (
            draft.purchasedQuantity != null &&
            draft.purchasedQuantity != original.purchasedQuantity &&
            draft.referencePriceCents == original.referencePriceCents &&
            allocatedPaid != null
        ) {
            draft.copy(referencePriceCents = roundedUnitPriceCents(allocatedPaid, draft.purchasedQuantity))
        } else {
            draft
        }
        return save(normalized, original)
    }

    private suspend fun save(draft: PantryItemDraft, original: PantryItem?): PantryItem {
        val normalized = validateAndNormalize(draft)
        return database.withTransaction {
            normalized.merchantId?.let {
                requireNotNull(merchantDao.getMerchantWithRelations(it)) { "商家不存在，请重新选择" }
            }
            persistDraft(normalized, clock.nowEpochMillis(), original)
        }
    }

    /**
     * 截图识别批量入库：先在事务外校验全部选中草稿，再在单个事务内整体写入。
     * 任一校验失败不写任何条目；事务中途异常整体回滚，不会留下部分入库。
     * 本方法只写囤货表，不关联、不新建开团活动与跟团订单。
     */
    suspend fun importPantryItems(drafts: List<PantryItemDraft>): List<PantryItem> {
        require(drafts.isNotEmpty()) { "请至少保留一个入库商品" }
        val normalized = drafts.map { validateAndNormalize(it) }
        val source = normalized.first()
        normalized.forEach { draft ->
            require(draft.quantity > 0) { "数量需大于 0" }
            require(draft.merchantId == source.merchantId && draft.sourceLabel == source.sourceLabel) {
                "批量入库必须归属同一商家或私人来源"
            }
        }
        return database.withTransaction {
            source.merchantId?.let {
                requireNotNull(merchantDao.getMerchantWithRelations(it)) { "商家不存在，无法入库" }
            }
            val screenshotHashes = normalized.mapNotNull { it.sourceScreenshotHash }.toSet()
            if (screenshotHashes.isNotEmpty()) {
                val alreadyImported = dao.getAll().mapNotNull { it.sourceScreenshotHash }.toSet()
                val duplicates = screenshotHashes intersect alreadyImported
                if (duplicates.isNotEmpty()) throw ScreenshotAlreadyImported(duplicates)
            }
            val now = clock.nowEpochMillis()
            normalized.map { persistDraft(it, now) }
        }
    }
    /** 校验并归一化草稿：商家归属、品名、数量与来源说明统一收口，事务内不再重复校验。 */
    private fun validateAndNormalize(draft: PantryItemDraft): PantryItemDraft {
        val boundMerchantId = draft.merchantId?.trim()?.takeIf { it.isNotEmpty() }
        // 仅无商家私人来源保留来源说明；绑定商家时一律置空，不随草稿残留。
        val sourceLabel = if (boundMerchantId != null) {
            null
        } else {
            draft.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }
        }
        val itemName = draft.itemName.trim()
        require(itemName.isNotEmpty()) { "品名不能为空" }
        require(draft.quantity >= 0) { "数量不能为负" }
        val unit = draft.unit.trim().ifEmpty { "份" }
        return draft.copy(
            merchantId = boundMerchantId,
            sourceLabel = sourceLabel,
            itemName = itemName,
            unit = unit,
        )
    }

    /** 事务内持久化单条草稿；调用方需先完成校验与归一化。 */
    private suspend fun persistDraft(draft: PantryItemDraft, now: Long, original: PantryItem? = null): PantryItem {
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { dao.getById(it) }
        require(original == null || existing?.toDomain() == original) { "这批现货已变动，请重新打开后再编辑" }
        val entity = PantryItemEntity.fromDraft(
            draft = draft,
            existing = existing,
        ).copy(
            id = existing?.id ?: draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            // 再次入库数量大于 0 时清空耗尽状态；归零则写入耗尽时间。
            depletedAtEpochMillis = if (draft.quantity <= 0) now else null,
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )
        if (existing == null) dao.insert(entity) else dao.update(entity)
        entity.id.let { snapshotDao.deleteForItem(it) }
        return entity.toDomain()
    }

    /** 扣减 1（默认原因：吃掉）；归零时写入耗尽时间并移出现货。返回扣减前快照供撤销。 */
    suspend fun consumeOne(
        id: String,
        reason: PantryConsumeReason = PantryConsumeReason.EATEN,
    ): PantryConsumeSnapshot? = consumeFromGroup(
        batches = dao.getById(id)?.toDomain()?.let { listOf(it) } ?: emptyList(),
        preferredItemId = id,
        reason = reason,
    )?.entries?.firstOrNull()

    /**
     * 组内扣减一份：未手选时默认扣最早到期且未过期的批次（EFEF）；手选批次仍以现货为前提。
     * 一次动作只扣一份并按组留存快照，连减跨批后一键撤销可恢复整组余量。
     * 目标批次已耗尽 / 不存在时返回 null，不产生负库存与部分扣减。
     */
    suspend fun consumeFromGroup(
        batches: List<PantryItem>,
        preferredItemId: String?,
        reason: PantryConsumeReason = PantryConsumeReason.EATEN,
    ): PantryConsumeGroupSnapshot? {
        val candidateIds = batches.map { it.id }.toSet()
        val fresh = dao.getAll().filter { it.id in candidateIds }.map { it.toDomain() }
        val target = pickBatchToConsume(fresh, preferredItemId) ?: return null
        val groupId = UUID.randomUUID().toString()
        val now = clock.nowEpochMillis()
        return database.withTransaction {
            val existing = dao.getById(target.id) ?: return@withTransaction null
            if (existing.quantity <= 0 || existing.depletedAtEpochMillis != null) return@withTransaction null
            val snapshot = PantryConsumeSnapshot(
                id = existing.id,
                previousQuantity = existing.quantity,
                previousDepletedAtEpochMillis = existing.depletedAtEpochMillis,
                previousConsumedQuantity = existing.consumedQuantity,
            )
            val next = existing.quantity - 1
            val updated = existing.copy(
                quantity = next,
                consumedQuantity = existing.consumedQuantity + 1,
                depletedAtEpochMillis = if (next == 0) now else null,
                updatedAtEpochMillis = now,
            )
            dao.update(updated)
            snapshotDao.insert(
                PantryConsumeSnapshotEntity(
                    groupId = groupId,
                    pantryGroupKey = pantryGroupKey(target),
                    itemId = existing.id,
                    previousQuantity = snapshot.previousQuantity,
                    previousDepletedAtEpochMillis = snapshot.previousDepletedAtEpochMillis,
                    previousConsumedQuantity = snapshot.previousConsumedQuantity,
                    reason = reason.name,
                    createdAtEpochMillis = now,
                ),
            )
            PantryConsumeGroupSnapshot(groupId, listOf(snapshot), now)
        }
    }

    /** 撤销指定批次最近一次扣减所在的整组：恢复组内全部批次原数量与原耗尽状态。无快照时返回 false。 */
    suspend fun undoLastConsumption(itemId: String): Boolean {
        val row = snapshotDao.latestForItem(itemId) ?: return false
        return undoGroup(row.groupId)
    }

    /** 按快照撤销（兼容单批快照入口）：按扣减前基线定位所属组后整组恢复。 */
    suspend fun undoConsumption(snapshot: PantryConsumeSnapshot) {
        val row = snapshotDao.forItem(snapshot.id).firstOrNull {
            it.previousQuantity == snapshot.previousQuantity &&
                it.previousConsumedQuantity == snapshot.previousConsumedQuantity &&
                it.previousDepletedAtEpochMillis == snapshot.previousDepletedAtEpochMillis
        } ?: return
        undoGroup(row.groupId)
    }

    /** 整组撤销：逐条校验当前状态与扣减前一致后恢复；任一条目变动则跳过该条，不回滚已匹配条目。 */
    suspend fun undoGroup(groupId: String): Boolean = database.withTransaction {
        val rows = snapshotDao.byGroup(groupId)
        if (rows.isEmpty()) return@withTransaction false
        var restored = 0
        val now = clock.nowEpochMillis()
        for (row in rows) {
            val existing = dao.getById(row.itemId) ?: continue
            if (existing.quantity != row.previousQuantity - 1 ||
                existing.consumedQuantity != row.previousConsumedQuantity + 1
            ) continue
            dao.update(
                existing.copy(
                    quantity = row.previousQuantity,
                    consumedQuantity = row.previousConsumedQuantity,
                    depletedAtEpochMillis = row.previousDepletedAtEpochMillis,
                    updatedAtEpochMillis = now,
                ),
            )
            restored++
        }
        snapshotDao.deleteGroup(groupId)
        restored > 0
    }

    /**
     * 整组撤销：按批次组键恢复组内全部批次到连减前的基线余量。
     * 组内某批次被连续扣减多次时，基线取最早一次扣减前的数量与已消耗值；
     * 仅当当前状态仍与某次扣减后相符才恢复，避免覆盖用户随后的校正。
     */
    suspend fun undoPantryGroup(itemId: String): Boolean = database.withTransaction {
        val anchor = snapshotDao.latestForItem(itemId) ?: return@withTransaction false
        val rows = snapshotDao.byPantryGroup(anchor.pantryGroupKey)
        if (rows.isEmpty()) return@withTransaction false
        val now = clock.nowEpochMillis()
        var restored = 0
        rows.groupBy { it.itemId }.forEach { (id, itemRows) ->
            val existing = dao.getById(id) ?: return@forEach
            val matchesPostConsume = itemRows.any { row ->
                existing.quantity == row.previousQuantity - 1 &&
                    existing.consumedQuantity == row.previousConsumedQuantity + 1
            }
            if (!matchesPostConsume) return@forEach
            val baselineQty = itemRows.maxOf { it.previousQuantity }
            val baselineConsumed = itemRows.minOf { it.previousConsumedQuantity }
            val baselineDepleted = itemRows.minByOrNull { it.createdAtEpochMillis }
                ?.previousDepletedAtEpochMillis
            dao.update(
                existing.copy(
                    quantity = baselineQty,
                    consumedQuantity = baselineConsumed,
                    depletedAtEpochMillis = baselineDepleted,
                    updatedAtEpochMillis = now,
                ),
            )
            restored++
        }
        snapshotDao.deletePantryGroup(anchor.pantryGroupKey)
        restored > 0
    }

    /** 查询批次所在的待撤销整组快照；无待撤销动作时返回 null。 */
    suspend fun pendingGroupForItem(itemId: String): PantryConsumeGroupSnapshot? {
        val row = snapshotDao.byItem(itemId) ?: return null
        val rows = snapshotDao.byGroup(row.groupId)
        if (rows.isEmpty()) return null
        val entries = rows.map {
            PantryConsumeSnapshot(
                id = it.itemId,
                previousQuantity = it.previousQuantity,
                previousDepletedAtEpochMillis = it.previousDepletedAtEpochMillis,
                previousConsumedQuantity = it.previousConsumedQuantity,
            )
        }
        return PantryConsumeGroupSnapshot(row.groupId, entries, row.createdAtEpochMillis)
    }

    /**
     * 批量改数：直接校正本批剩余数量并记录原因。向下处置累计进已消耗；
     * 赠送 / 丢弃等非自用原因只写库存与原因标记，不产生用餐记录，也不进入饮食偏好。
     * 取消或写入失败时事务整体回滚，不留负库存与部分扣减。
     */
    suspend fun adjustQuantity(
        original: PantryItem,
        newQuantity: Int,
        reason: PantryConsumeReason,
    ): PantryItem {
        require(original.id.isNotBlank() && !original.isDepleted) { "请选择当前现货" }
        require(newQuantity > 0) { "剩余数量需大于 0" }
        return database.withTransaction {
            val existing = dao.getById(original.id)
                ?: throw IllegalStateException("这批现货已变动，请重新打开后再编辑")
            require(existing.toDomain() == original) { "这批现货已变动，请重新打开后再编辑" }
            val disposedDelta = (existing.quantity - newQuantity).coerceAtLeast(0)
            val updated = existing.copy(
                quantity = newQuantity,
                consumedQuantity = existing.consumedQuantity + disposedDelta,
                depletedAtEpochMillis = existing.depletedAtEpochMillis,
                lastAdjustReason = reason.name,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
            dao.update(updated)
            // 改数后旧扣减快照已不对应校正后的余量，清除以免误恢复。
            snapshotDao.deleteForItem(original.id)
            updated.toDomain()
        }
    }

    suspend fun delete(id: String) {
        snapshotDao.deleteForItem(id)
        dao.delete(id)
    }

    private fun todayEpochDay(): Int = clock.today().toEpochDay().toInt()

    /** 与 UI 批次聚合一致的组键：商家 + 品名 + 来源说明。 */
    private fun pantryGroupKey(item: PantryItem): String =
        listOfNotNull(
            item.merchantId,
            item.itemName.trim(),
            item.sourceLabel?.trim()?.ifBlank { null },
        ).joinToString("|")

    /**
     * 组内选批：优先手选批次；否则在未过期批次里取最早到期（无到期日靠后），
     * 全部已过期时退回任一现货，避免有货却无可扣目标。
     */
    private fun pickBatchToConsume(candidates: List<PantryItem>, preferredItemId: String?): PantryItem? {
        val stock = candidates.filter { !it.isDepleted && it.quantity > 0 }
        preferredItemId?.let { pid -> stock.firstOrNull { it.id == pid }?.let { return it } }
        val today = todayEpochDay()
        val nonExpired = stock.filter { it.freshness(today) != PantryFreshness.EXPIRED }
        val pool = nonExpired.ifEmpty { stock }
        return pool.sortedWith(
            compareBy(
                { it.expiresOnEpochDay ?: Int.MAX_VALUE },
                { -it.createdAtEpochMillis },
            ),
        ).firstOrNull()
    }

    private fun stockComparator(today: Int): Comparator<PantryItem> =
        compareBy(
            { freshnessRank(it.freshness(today)) },
            { it.expiresOnEpochDay ?: Int.MAX_VALUE },
            { -it.createdAtEpochMillis },
        )

    private fun freshnessRank(freshness: PantryFreshness): Int = when (freshness) {
        PantryFreshness.EXPIRED -> 0
        PantryFreshness.EXPIRING -> 1
        PantryFreshness.FRESH -> 2
        PantryFreshness.NO_EXPIRY -> 3
    }
}
