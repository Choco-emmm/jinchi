package com.campuseats.storage

import androidx.room.withTransaction
import com.campuseats.capture.MealPhotoFilePort
import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.MealRecordEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 用餐记录仓库：已归属餐写入前校验商家存在；未归属餐只保留纯文本商家名快照。
 * 已归属记录不允许改挂其他商家，未归属餐可在保存时补绑（ADR-0003 / #208）。
 * 回看图文件按引用计数清理：仅删除不再被任何记录引用的本地文件，不误删共享图。
 */
class MealRecordRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
    private val photoFilePort: MealPhotoFilePort? = null,
) {
    private val mealDao = database.mealRecordDao()
    private val merchantDao = database.merchantDao()
    private val placeDao = database.placeDao()

    fun observeAllRecords(): Flow<List<MealRecord>> =
        mealDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun observeRecords(merchantId: String): Flow<List<MealRecord>> =
        observeAllRecords().map { rows -> rows.assignedOnly().filter { it.merchantId == merchantId } }

    fun observeRecordsForPlace(placeId: String): Flow<List<MealRecord>> =
        observeAllRecords().map { rows -> rows.mapNotNull { it.forPlaceScope(setOf(placeId)) } }

    suspend fun recordsForPlace(placeId: String): List<MealRecord> =
        allRecords().mapNotNull { it.forPlaceScope(setOf(placeId)) }

    fun observeInsights(merchantId: String): Flow<MealInsights> =
        observeRecords(merchantId).map { records -> MealInsights.from(merchantId, records) }

    fun observeRecord(recordId: String): Flow<MealRecord?> =
        mealDao.observeById(recordId).map { it?.toDomain() }

    fun observeStanceSuggestion(merchantId: String): Flow<StanceSuggestion?> =
        combine(merchantDao.observeMerchantById(merchantId), observeRecords(merchantId)) { merchantRow, records ->
            val stance = merchantRow?.merchant?.stance ?: return@combine null
            StanceSuggestion.from(stance, latestRecord(records))
        }

    /** 最近一条记录：带时间的按用餐时间在前，不记时间的按录入时间补后。 */
    private fun latestRecord(records: List<MealRecord>): MealRecord? =
        records.orderedTimedThenUntimed().firstOrNull()

    suspend fun allRecords(): List<MealRecord> =
        mealDao.getAllRecords().map { it.toDomain() }

    /**
     * 某稳定单品的用餐历史：只汇总明确关联到该单品 ID 的明细；
     * 旧式仅菜名的记录与跨商家同名菜都不会混入。记录修改/删除后重新查询即同步。
     */
    suspend fun historyForMenuItem(menuItemId: String): List<MenuItemMealHistoryEntry> =
        mealDao.getAllRecords()
            .map { it.toDomain() }
            .flatMap { record ->
                record.items
                    .filter { it.menuItemId == menuItemId }
                    .map { line ->
                        MenuItemMealHistoryEntry(
                            mealId = record.id,
                            eatenAtEpochMillis = record.eatenAtEpochMillis,
                            recordMerchantId = line.merchantId ?: record.merchantId,
                            recordMerchantNameSnapshot = line.merchantNameSnapshot
                                ?: record.merchantNameSnapshot.takeIf { line.merchantId == null || line.merchantId == record.merchantId },
                            recordStall = line.stall ?: record.stall.takeIf { line.merchantId == null || line.merchantId == record.merchantId },
                            line = line,
                        )
                    }
            }
            .sortedWith(compareByDescending<MenuItemMealHistoryEntry> { it.eatenAtEpochMillis ?: Long.MIN_VALUE })

    suspend fun latestRecord(merchantId: String): MealRecord? =
        latestRecord(allRecords().assignedOnly().filter { it.merchantId == merchantId })

    suspend fun hasRecordInWindow(fromEpochMillis: Long, toEpochMillis: Long): Boolean =
        mealDao.getBetween(fromEpochMillis, toEpochMillis).isNotEmpty()

    suspend fun recordsForMerchantSince(merchantId: String, fromEpochMillis: Long): List<MealRecord> =
        allRecords().assignedOnly().filter {
            it.merchantId == merchantId && (it.eatenAtEpochMillis ?: Long.MIN_VALUE) >= fromEpochMillis
        }.orderedTimedThenUntimed()

    suspend fun upsert(draft: MealRecordDraft): MealRecord {
        val (record, removed) = database.withTransaction {
            if (draft.id == null && !draft.submissionId.isNullOrBlank()) {
                mealDao.getById(draft.submissionId)?.let { return@withTransaction it.toDomain() to emptyList<String>() }
            }
            persistMeal(draft)
        }
        sweepUnreferenced(removed)
        return record
    }

    private suspend fun persistMeal(draft: MealRecordDraft): Pair<MealRecord, List<String>> {
        val boundMerchantId = draft.merchantId?.trim()?.takeIf { it.isNotEmpty() }
        val boundPlaceId = draft.placeId?.trim()?.takeIf { it.isNotEmpty() }
        var snapshot = draft.merchantNameSnapshot?.trim()?.takeIf { it.isNotEmpty() }
        if (boundMerchantId != null) {
            requireNotNull(merchantDao.getMerchantWithRelations(boundMerchantId)) { "商家不存在，无法记录用餐" }
        }
        if (boundPlaceId != null) {
            requireNotNull(placeDao.getById(boundPlaceId)) { "场所不存在，无法挂靠用餐" }
        }

        val now = clock.nowEpochMillis()
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { mealDao.getById(it) }
        if (draft.id != null && existing == null) {
            error("用餐记录不存在")
        }
        when {
            existing != null && existing.merchantId != null && existing.merchantId != boundMerchantId ->
                error("不支持把已归属餐记录迁移到其他商家")
            existing != null && existing.merchantId == null -> Unit // 未归属餐：允许保持未归属或补绑商家
            else -> Unit
        }
        // 补绑到商家后身份以商家为准；未归属餐才保留纯文本快照。
        if (boundMerchantId != null) snapshot = null else snapshot = snapshot ?: existing?.merchantNameSnapshot

        val photos = draft.photoPaths.map { it.trim() }.filter { it.isNotEmpty() }
        require(photos.size <= MealInsights.MAX_PHOTOS) {
            "最多保留 ${MealInsights.MAX_PHOTOS} 张回看图"
        }
        val oldPhotos = existing?.photoPaths.orEmpty()

        val normalizedLines = database.reconcileMealBatches(
            existing?.items.orEmpty(), normalizeLines(draft.items, existing?.items.orEmpty()), now,
        )
        val itemNames = if (normalizedLines.isNotEmpty()) {
            normalizedLines.map { it.name }.distinct()
        } else {
            normalizeItems(draft.itemNames)
        }
        val items = if (normalizedLines.isNotEmpty()) normalizedLines else emptyList()

        val entity = MealRecordEntity(
            id = existing?.id ?: draft.submissionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            merchantId = boundMerchantId,
            channelEntryId = draft.channelEntryId?.takeIf { boundMerchantId != null && it.isNotBlank() },
            eatenAtEpochMillis = draft.eatenAtEpochMillis ?: existing?.eatenAtEpochMillis,
            mealSlot = draft.mealSlot ?: existing?.mealSlot,
            itemNames = itemNames,
            paidPriceCents = draft.paidPriceCents,
            couponNote = draft.couponNote?.trim()?.takeIf { it.isNotEmpty() },
            sentiment = draft.sentiment,
            reviewNote = draft.reviewNote?.trim()?.takeIf { it.isNotEmpty() },
            photoPaths = photos,
            excludeFromTasteProfile = draft.excludeFromTasteProfile,
            merchantNameSnapshot = snapshot,
            placeId = boundPlaceId,
            stall = draft.stall?.trim()?.takeIf { it.isNotEmpty() },
            items = items,
            gifted = draft.gifted,
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )
        val ids = entity.items.filter { it.pantryBatchId == null }.mapNotNull { it.consumeId }
        if (ids.isNotEmpty()) {
            val otherLinks = mealDao.getAllRecords().filter { it.id != entity.id }
                .flatMap { it.items }.mapNotNull { it.consumeId }.toSet()
            val original = mealDao.getById(entity.id)?.items.orEmpty().mapNotNull { it.consumeId }
            require(ids.distinct().size == ids.size && ids.none { it in otherLinks } &&
                ids.all { it in original || database.pantryConsumeSnapshotDao().byGroup(it).isNotEmpty() }
            ) { "这次扣减已撤销或已关联用餐，请重新核对" }
        }
        mealDao.upsert(entity)
        return entity.toDomain() to (oldPhotos - photos.toSet())
    }

    suspend fun updateSentiment(recordId: String, sentiment: MealSentiment?): MealRecord {
        val existing = requireNotNull(mealDao.getById(recordId)) { "用餐记录不存在" }
        val updated = existing.copy(
            sentiment = sentiment,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        mealDao.upsert(updated)
        return updated.toDomain()
    }

    suspend fun delete(recordId: String) {
        val photos = database.withTransaction {
            val existing = mealDao.getById(recordId) ?: return@withTransaction emptyList<String>()
            database.reconcileMealBatches(existing.items, emptyList(), clock.nowEpochMillis())
            mealDao.delete(recordId)
            existing.photoPaths
        }
        sweepUnreferenced(photos)
    }

    /** 删除不再被任何记录引用的本地回看图；仍被其它记录引用的文件一律保留。 */
    private suspend fun sweepUnreferenced(removed: List<String>) {
        val port = photoFilePort ?: return
        val candidates = removed.map { it.trim() }.filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return
        val referenced = mealDao.getAllRecords().flatMap { it.photoPaths }.toSet()
        candidates.forEach { path ->
            if (path !in referenced) port.deleteLocalPhoto(path)
        }
    }

    private suspend fun normalizeLines(lines: List<MealLine>, previous: List<MealLine>): List<MealLine> {
        val menuItemDao = database.menuItemDao()
        return lines.mapNotNull { raw ->
            val name = raw.name.trim()
            if (name.isEmpty()) return@mapNotNull null
            val menuItemId = raw.menuItemId?.trim()?.takeIf { it.isNotEmpty() }
            val linked = menuItemId?.let { menuItemDao.getById(it) }
            val merchantId = raw.merchantId?.trim()?.takeIf { it.isNotEmpty() } ?: linked?.merchantId
            val historical = previous.any {
                it.menuItemId == menuItemId && it.merchantId == merchantId && it.placeId == raw.placeId &&
                    it.pantryBatchId == raw.pantryBatchId && it.name == name
            }
            val merchant = merchantId?.let { merchantDao.getMerchantWithRelations(it)?.merchant }
            val merchantName = raw.merchantNameSnapshot?.trim()?.takeIf { it.isNotEmpty() } ?: merchant?.name
            val placeId = raw.placeId ?: if (historical) null else
                linked?.takeIf { it.merchantId == merchantId }?.placeId ?: merchant?.placeId
            val place = if (historical || raw.placeNameSnapshot != null) null else
                placeId?.let { placeDao.getById(it)?.toDomain() }
            val parent = place?.parentCanteenId?.let { placeDao.getById(it)?.toDomain() }
            raw.copy(
                name = name,
                menuItemId = menuItemId,
                variantName = raw.variantName?.trim()?.takeIf { it.isNotEmpty() },
                quantity = raw.quantity.coerceAtLeast(1),
                paidPriceCents = raw.paidPriceCents?.takeIf { it >= 0 },
                merchantId = merchantId,
                merchantNameSnapshot = merchantName,
                placeId = placeId,
                placeNameSnapshot = raw.placeNameSnapshot ?: place?.mealLabel(parent),
                stall = raw.stall?.trim()?.takeIf { it.isNotEmpty() } ?: place?.takeIf { it.isStall }?.name,
                reviewNote = raw.reviewNote?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
    }

    private fun normalizeItems(items: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (raw in items) {
            val cleaned = raw.trim()
            if (cleaned.isNotEmpty()) seen.add(cleaned)
        }
        return seen.toList()
    }
}
