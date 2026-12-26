package com.campuseats.storage.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryConsumeReason
import com.campuseats.storage.PantryStorageType
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "pantry_items",
    foreignKeys = [
        ForeignKey(
            entity = MerchantEntity::class,
            parentColumns = ["id"],
            childColumns = ["merchantId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["merchantId"]),
        Index(value = ["expiresOnEpochDay"]),
        Index(value = ["sourceScreenshotHash"]),
    ],
)
data class PantryItemEntity(
    @PrimaryKey val id: String,
    val merchantId: String?,
    val itemName: String,
    val quantity: Int,
    val unit: String,
    val storageType: PantryStorageType,
    val producedOnEpochDay: Int?,
    val expiresOnEpochDay: Int?,
    val reminderDaysBefore: Int,
    val referencePriceCents: Long?,
    val sourceOrderId: String?,
    val note: String?,
    val sourceLabel: String?,
    val depletedAtEpochMillis: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val purchasedQuantity: Int? = null,
    val initialStockQuantity: Int? = null,
    val allocatedPaidCents: Long? = null,
    val sourceScreenshotHash: String? = null,
    @ColumnInfo(defaultValue = "0") val consumedQuantity: Long = 0,
    val recognizedSpec: String? = null,
    /** 最近一次扣减 / 改数原因；旧数据为 null，读取按 null 处理。 */
    val lastAdjustReason: String? = null,
) {
    fun toDomain(): PantryItem = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        recognizedSpec = recognizedSpec,
        quantity = quantity,
        unit = unit,
        storageType = storageType,
        producedOnEpochDay = producedOnEpochDay,
        expiresOnEpochDay = expiresOnEpochDay,
        reminderDaysBefore = reminderDaysBefore,
        referencePriceCents = referencePriceCents,
        purchasedQuantity = purchasedQuantity,
        initialStockQuantity = initialStockQuantity,
        consumedQuantity = consumedQuantity,
        allocatedPaidCents = allocatedPaidCents,
        sourceOrderId = sourceOrderId,
        sourceScreenshotHash = sourceScreenshotHash,
        note = note,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = depletedAtEpochMillis,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
        lastAdjustReason = lastAdjustReason?.let(PantryConsumeReason::fromRaw),
    )

    companion object {
        fun fromDraft(draft: PantryItemDraft, existing: PantryItemEntity?): PantryItemEntity =
            PantryItemEntity(
                id = existing?.id ?: draft.id ?: "",
                merchantId = draft.merchantId,
                itemName = draft.itemName,
                recognizedSpec = when {
                    existing == null -> draft.recognizedSpec
                    existing.itemName == draft.itemName -> existing.recognizedSpec
                    else -> null
                },
                quantity = draft.quantity,
                unit = draft.unit,
                storageType = draft.storageType,
                producedOnEpochDay = draft.producedOnEpochDay,
                expiresOnEpochDay = draft.expiresOnEpochDay,
                reminderDaysBefore = draft.reminderDaysBefore,
                referencePriceCents = draft.referencePriceCents,
                purchasedQuantity = if (existing == null) draft.purchasedQuantity ?: draft.quantity else draft.purchasedQuantity ?: existing.purchasedQuantity,
                initialStockQuantity = if (existing == null) draft.quantity else existing.initialStockQuantity,
                allocatedPaidCents = if (existing == null) draft.allocatedPaidCents else existing.allocatedPaidCents,
                consumedQuantity = existing?.consumedQuantity ?: 0,
                sourceScreenshotHash = if (existing == null) draft.sourceScreenshotHash else existing.sourceScreenshotHash,
                sourceOrderId = if (existing == null) draft.sourceOrderId else existing.sourceOrderId,
                note = draft.note,
                sourceLabel = draft.sourceLabel,
                lastAdjustReason = existing?.lastAdjustReason,
                depletedAtEpochMillis = existing?.depletedAtEpochMillis,
                createdAtEpochMillis = existing?.createdAtEpochMillis ?: 0L,
                updatedAtEpochMillis = existing?.updatedAtEpochMillis ?: 0L,
            )
    }
}

@Dao
interface PantryItemDao {

    @Query("SELECT * FROM pantry_items")
    fun observeAll(): Flow<List<PantryItemEntity>>

    @Query("SELECT * FROM pantry_items WHERE merchantId = :merchantId")
    fun observeForMerchant(merchantId: String): Flow<List<PantryItemEntity>>

    @Query("SELECT * FROM pantry_items WHERE id = :id")
    suspend fun getById(id: String): PantryItemEntity?

    @Query("SELECT * FROM pantry_items WHERE id = :id")
    fun observeById(id: String): Flow<PantryItemEntity?>

    @Query("SELECT DISTINCT sourceOrderId FROM pantry_items WHERE sourceOrderId IS NOT NULL")
    fun observeDistinctSourceOrderIds(): Flow<List<String>>

    @Query("SELECT * FROM pantry_items WHERE sourceOrderId = :orderId")
    suspend fun getForOrder(orderId: String): List<PantryItemEntity>

    @Query("SELECT * FROM pantry_items")
    suspend fun getAll(): List<PantryItemEntity>

    // 本实体自身没有级联子表；写入父表 merchants 时仍走 ABORT + 显式 update，
    // 避免 REPLACE 删子行的级联护栏风险。
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PantryItemEntity)

    @Update
    suspend fun update(entity: PantryItemEntity)

    @Query("DELETE FROM pantry_items WHERE id = :id")
    suspend fun delete(id: String)
}

/**
 * 待撤销扣减快照行：一次跨批扣减动作按组（[groupId]）落多行，
 * 每行记录一个批次扣减前的数量 / 耗尽态 / 累计消耗；撤销整组后按组删除。
 * 快照只用于本地撤销，不随跟团订单或用餐记录双向同步。
 */
@Entity(
    tableName = "pantry_consume_snapshots",
    primaryKeys = ["groupId", "itemId"],
    indices = [Index(value = ["itemId"]), Index(value = ["pantryGroupKey"])],
)
data class PantryConsumeSnapshotEntity(
    val groupId: String,
    /** 同品名 / 商家 / 来源的批次组键：整组撤销据此恢复组内全部批次基线余量。 */
    val pantryGroupKey: String,
    val itemId: String,
    val previousQuantity: Int,
    val previousDepletedAtEpochMillis: Long?,
    val previousConsumedQuantity: Long,
    val reason: String?,
    val createdAtEpochMillis: Long,
)

@Dao
interface PantryConsumeSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PantryConsumeSnapshotEntity)

    @Query("SELECT * FROM pantry_consume_snapshots WHERE groupId = :groupId")
    suspend fun byGroup(groupId: String): List<PantryConsumeSnapshotEntity>

    @Query("SELECT * FROM pantry_consume_snapshots WHERE pantryGroupKey = :groupKey")
    suspend fun byPantryGroup(groupKey: String): List<PantryConsumeSnapshotEntity>

    @Query("SELECT * FROM pantry_consume_snapshots")
    suspend fun all(): List<PantryConsumeSnapshotEntity>

    @Query("SELECT * FROM pantry_consume_snapshots WHERE itemId = :itemId LIMIT 1")
    suspend fun byItem(itemId: String): PantryConsumeSnapshotEntity?

    @Query("SELECT * FROM pantry_consume_snapshots WHERE itemId = :itemId")
    suspend fun forItem(itemId: String): List<PantryConsumeSnapshotEntity>

    @Query("SELECT * FROM pantry_consume_snapshots WHERE itemId = :itemId ORDER BY createdAtEpochMillis DESC LIMIT 1")
    suspend fun latestForItem(itemId: String): PantryConsumeSnapshotEntity?

    @Query("DELETE FROM pantry_consume_snapshots WHERE groupId = :groupId")
    suspend fun deleteGroup(groupId: String)

    @Query("DELETE FROM pantry_consume_snapshots WHERE pantryGroupKey = :groupKey")
    suspend fun deletePantryGroup(groupKey: String)

    @Query("UPDATE pantry_consume_snapshots SET pantryGroupKey = :archived WHERE pantryGroupKey = :groupKey")
    suspend fun archiveRound(groupKey: String, archived: String)

    @Query("DELETE FROM pantry_consume_snapshots WHERE itemId = :itemId")
    suspend fun deleteForItem(itemId: String)
}
