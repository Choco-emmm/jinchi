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

    private val purchases = database.purchaseDao()

    fun observePurchases(): Flow<List<Purchase>> = purchases.observe().map { rows ->
        rows.map { it.purchase() }.sortedByDescending { it.boughtAt }
    }

    suspend fun buy(source: String, lines: List<DirectPurchaseLine>, paid: Long?, stockNow: Boolean) =
        database.withTransaction {
            val order = Purchase(UUID.randomUUID().toString(), source.trim(), lines.map { it.copy(received = 0) },
                paid, clock.nowEpochMillis())
            purchases.insert(order.row())
            if (stockNow) receive(order, lines.map { it.quantity }) else order
        }

    suspend fun receive(order: Purchase, counts: List<Int>): Purchase = database.withTransaction {
        require(purchases.find(order.id)?.purchase() == order) { "订单已更新，请重新核对" }
        require(counts.size == order.lines.size && counts.any { it > 0 }) { "请填写实收数量" }
        val now = maxOf(clock.nowEpochMillis(), (order.receipts.lastOrNull()?.at ?: -1L) + 1)
        val receipts = order.receipts.toMutableList()
        val lines = order.lines.mapIndexed { index, line ->
            val n = counts[index]
            require(n in 0..(line.quantity - line.received)) { "实收数量超过剩余数量" }
            if (n > 0) {
                val item = upsert(PantryItemDraft(
                    itemName = line.name, quantity = n, unit = "份", storageType = PantryStorageType.UNSET,
                    sourceLabel = order.source.ifBlank { "自主采购" }, sourceOrderId = order.id,
                ))
                receipts.add(PurchaseReceipt(item.id, index, n, now))
            }
            line.copy(received = line.received + n)
        }
        order.copy(lines = lines, receipts = receipts).also { purchases.update(it.row()) }
    }

    suspend fun undoReceipt(order: Purchase): Unit = database.withTransaction {
        require(purchases.find(order.id)?.purchase() == order) { "订单已更新，请重新核对" }
        val latest = order.receipts.last().at
        val lines = order.lines.toMutableList()
        val undo = order.receipts.filter { it.at == latest }
        for (receipt in undo) {
            val stock = dao.getById(receipt.batch)
            require(stock != null && stock.sourceOrderId == order.id && stock.quantity == receipt.count &&
                stock.consumedQuantity == 0L && stock.updatedAtEpochMillis == stock.createdAtEpochMillis
            ) { "这批库存已经变更，无法撤销" }
            dao.delete(receipt.batch)
            val line = lines[receipt.line]
            lines[receipt.line] = line.copy(received = line.received - receipt.count)
        }
        purchases.update(order.copy(lines = lines, receipts = order.receipts - undo.toSet()).row())
    }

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
            val available = orderLines.groupBy { it.name.trim() }.mapValues { (name, lines) ->
                lines.sumOf { it.receivedQuantity.coerceIn(0, it.quantity.coerceAtLeast(1)) } -
                    existingByName[name].orEmpty().sumOf { it.toDomain().importedQuantity }
            }.toMutableMap()
            val toInsert = mutableListOf<PantryItemDraft>()
            val topUps = mutableListOf<Pair<String, Int>>()
            drafts.forEach { raw ->
                val draft = validateAndNormalize(raw)
                val unimported = (available[draft.itemName] ?: 0).coerceAtLeast(0)
                val qty = draft.quantity.coerceAtLeast(0).coerceAtMost(unimported)
                if (qty <= 0) return@forEach
                available[draft.itemName] = unimported - qty
                val existingBatch = existingByName[draft.itemName]?.firstOrNull { it.depletedAtEpochMillis == null }
                if (existingBatch != null) {
                    topUps.add(existingBatch.id to qty)
                } else {
                    toInsert.add(draft.copy(quantity = qty, initialStockQuantity = qty, sourceOrderId = sourceOrderId))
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
                initialStockQuantity = (entity.toDomain().importedQuantity) + delta,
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
        // 购买总份数变了但没手动改参考单价时，按这单已分摊的实付总额重新折算，避免参考价停在旧值；
        // 若用户手动改了独立囤货（非订单一键入库）的参考单价或将其清空，同步重算计入支出的实付总额，
        // 避免初次录入误填高价后永远锁死在月度支出里。
        val allocatedPaid = original.allocatedPaidCents
        val nextAllocatedPaid = when {
            original.sourceOrderId != null -> allocatedPaid
            draft.referencePriceCents != original.referencePriceCents -> {
                val unitPrice = draft.referencePriceCents
                if (unitPrice == null) {
                    null
                } else {
                    val count = (draft.purchasedQuantity
                        ?: original.purchasedQuantity
                        ?: original.initialStockQuantity
                        ?: draft.quantity).coerceAtLeast(1)
                    if (unitPrice <= Long.MAX_VALUE / count) unitPrice * count else null
                }
            }
            else -> allocatedPaid
        }
        val normalized = if (
            draft.purchasedQuantity != null &&
            draft.purchasedQuantity != original.purchasedQuantity &&
            draft.referencePriceCents == original.referencePriceCents &&
            allocatedPaid != null
        ) {
            draft.copy(
                referencePriceCents = roundedUnitPriceCents(allocatedPaid, draft.purchasedQuantity),
                allocatedPaidCents = nextAllocatedPaid,
            )
        } else {
            draft.copy(allocatedPaidCents = nextAllocatedPaid)
        }
        return save(normalized, original)
    }

    /** 更正或清空独立囤货（含已耗尽批次）计入月度支出的实付总额；订单来源批次不走此口径。 */
    suspend fun updateStandaloneAllocatedPaid(id: String, allocatedPaidCents: Long?): PantryItem {
        require(allocatedPaidCents == null || allocatedPaidCents >= 0) { "实付金额不能为负" }
        return database.withTransaction {
            val existing = requireNotNull(dao.getById(id)) { "囤货记录不存在" }
            require(existing.sourceOrderId == null) { "订单入库批次请到原订单核对实付金额" }
            val count = (existing.purchasedQuantity ?: existing.initialStockQuantity ?: existing.quantity).coerceAtLeast(1)
            val nextUnit = allocatedPaidCents?.let { roundedUnitPriceCents(it, count) }
            val updated = existing.copy(
                allocatedPaidCents = allocatedPaidCents,
                referencePriceCents = nextUnit,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
            dao.update(updated)
            updated.toDomain()
        }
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
            allocatedPaidCents = if (original != null) draft.allocatedPaidCents else if (existing == null) draft.allocatedPaidCents else existing.allocatedPaidCents,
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
                lastAdjustReason = if (next == 0) reason.name else existing.lastAdjustReason,
                depletedAtEpochMillis = if (next == 0) now else null,
                updatedAtEpochMillis = now,
            )
            dao.update(updated)
            val key = pantryGroupKey(target)
            val previous = snapshotDao.byPantryGroup(key).maxByOrNull { it.createdAtEpochMillis }
            if (previous != null && (now - previous.createdAtEpochMillis !in 0L..3500L ||
                    previous.reason != reason.name)) {
                snapshotDao.archiveRound(key, "round:$groupId")
            }
            snapshotDao.insert(
                PantryConsumeSnapshotEntity(
                    groupId = groupId,
                    pantryGroupKey = key,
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
                    // Only the final unit writes a depletion reason. Undo must remove it too.
                    lastAdjustReason = if (existing.quantity == 0) null else existing.lastAdjustReason,
                    updatedAtEpochMillis = now,
                ),
            )
            restored++
        }
        if (restored > 0) detachMealLines(setOf(groupId))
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
        val rows = snapshotDao.byPantryGroup(anchor.pantryGroupKey).sortedByDescending { it.createdAtEpochMillis }
        val ids = mutableSetOf<String>()
        var last = rows.firstOrNull()?.createdAtEpochMillis ?: return@withTransaction false
        for (row in rows) {
            if (last - row.createdAtEpochMillis > 3500L || row.reason != anchor.reason) break
            ids.add(row.groupId)
            last = row.createdAtEpochMillis
        }
        anchor.groupId in ids && undoLinkedConsumption(ids)
    }

    private suspend fun detachMealLines(ids: Set<String>) {
        val meals = database.mealRecordDao()
        meals.getAllRecords().filter { meal -> meal.items.any { it.consumeId in ids } }.forEach { meal ->
            meals.upsert(meal.copy(
                items = meal.items.map { line ->
                    if (line.consumeId in ids) line.copy(consumeId = null, consumeValueCents = null) else line
                },
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ))
        }
    }

    suspend fun undoRound(ids: List<String>): Boolean = database.withTransaction {
        val changes = ids.groupingBy { it }.eachCount().flatMap { (id, count) ->
            snapshotDao.forItem(id)
                .sortedWith(compareByDescending<com.campuseats.storage.db.PantryConsumeSnapshotEntity> {
                    it.createdAtEpochMillis
                }.thenBy { it.previousQuantity }).take(count)
        }
        changes.size == ids.size && undoLinkedConsumption(changes.map { it.groupId }.toSet())
    }

    suspend fun linesForConsumption(ids: List<String>): List<MealLine> = database.withTransaction {
        val used = database.mealRecordDao().getAllRecords().flatMap { it.items }.mapNotNull { it.consumeId }.toSet()
        val menus = mutableMapOf<String, List<MenuItem>>()
        ids.groupingBy { it }.eachCount().flatMap { (id, count) ->
            val item = dao.getById(id)?.toDomain() ?: return@flatMap emptyList()
            val menu = item.merchantId?.let { merchantId ->
                menus.getOrPut(merchantId) {
                    database.menuItemDao().getByMerchant(merchantId).map { it.toDomain() }
                }
            }.orEmpty()
            val name = item.itemName.trim()
            // 只在原商家内匹配，重名或别名冲突时交由用户选择。
            val linked = menu.singleOrNull { product ->
                product.name.trim().equals(name, ignoreCase = true) ||
                    product.aliases.any { it.trim().equals(name, ignoreCase = true) }
            }
            snapshotDao.forItem(id).filter { it.reason == PantryConsumeReason.EATEN.name && it.groupId !in used }
                .sortedWith(compareByDescending<PantryConsumeSnapshotEntity> { it.createdAtEpochMillis }
                    .thenBy { it.previousQuantity })
                .take(count).map { row ->
                    MealLine(
                        name = item.itemName, merchantId = item.merchantId, menuItemId = linked?.id,
                        variantName = item.recognizedSpec, consumeId = row.groupId,
                        consumeValueCents = item.valueForPortion(row.previousConsumedQuantity),
                    )
                }
        }
    }

    // 每次扣减一份。余分按消费顺序分配，避免整批吃完后出现累计舍入误差。
    private fun PantryItem.valueForPortion(index: Long): Long? {
        val paid = allocatedPaidCents ?: return referencePriceCents
        val count = purchasedQuantity ?: initialStockQuantity ?: return referencePriceCents
        if (count <= 0 || index !in 0L until count.toLong()) return referencePriceCents
        return paid / count + if (index < paid % count) 1L else 0L
    }

    suspend fun undoLinkedConsumption(ids: Set<String>): Boolean = database.withTransaction {
        val rows = ids.map { snapshotDao.byGroup(it).singleOrNull() ?: return@withTransaction false }
        if (rows.isEmpty()) return@withTransaction false
        val byItem = rows.groupBy { it.itemId }
        for ((id, changes) in byItem) {
            val item = dao.getById(id) ?: return@withTransaction false
            if (changes.map { it.previousQuantity }.sorted() != (1..changes.size).map { item.quantity + it } ||
                changes.minOf { it.previousConsumedQuantity } != item.consumedQuantity - changes.size
            ) return@withTransaction false
        }
        rows.sortedBy { it.previousQuantity }.forEach { check(undoGroup(it.groupId)) }
        true
    }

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
        require(newQuantity >= 0) { "数量不能为负" }
        return database.withTransaction {
            val existing = dao.getById(original.id)
                ?: throw IllegalStateException("这批现货已变动，请重新打开后再编辑")
            require(existing.toDomain() == original) { "这批现货已变动，请重新打开后再编辑" }
            val disposedDelta = (existing.quantity - newQuantity).coerceAtLeast(0)
            val updated = existing.copy(
                quantity = newQuantity,
                consumedQuantity = existing.consumedQuantity + disposedDelta,
                depletedAtEpochMillis = if (newQuantity == 0) clock.nowEpochMillis() else null,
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
