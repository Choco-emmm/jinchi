package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import kotlinx.coroutines.flow.Flow

/**
 * 外卖待办订单持久化行。平台 + 外部订单号用于可靠区分同店多单；外部订单号缺失时允许为空。
 */
@Entity(
    tableName = "takeout_orders",
    indices = [Index(value = ["platform", "platformOrderId"])],
)
data class TakeoutOrderEntity(
    @PrimaryKey val id: String,
    val platform: String,
    val platformOrderId: String?,
    val merchantName: String?,
    val items: List<TakeoutOrderItem>,
    val status: String,
    val pickupPointRaw: String?,
    val acceptedAtEpochMillis: Long?,
    val droppedAtEpochMillis: Long?,
    val pickedUpAtEpochMillis: Long?,
    val cancelledAtEpochMillis: Long?,
    val aiAssisted: Boolean,
    val manual: Boolean,
    val mealDateEpochDay: Long?,
    val mealSlot: String?,
    val mealConfirmed: Boolean,
    val role: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

fun TakeoutOrderEntity.toDomain(): TakeoutOrder = TakeoutOrder(
    id = id,
    platform = ChannelPlatform.fromRaw(platform),
    platformOrderId = platformOrderId,
    merchantName = merchantName,
    items = items,
    status = runCatching { TakeoutOrderStatus.valueOf(status) }.getOrDefault(TakeoutOrderStatus.PENDING_DELIVERY),
    pickupPointRaw = pickupPointRaw,
    acceptedAtEpochMillis = acceptedAtEpochMillis,
    droppedAtEpochMillis = droppedAtEpochMillis,
    pickedUpAtEpochMillis = pickedUpAtEpochMillis,
    cancelledAtEpochMillis = cancelledAtEpochMillis,
    aiAssisted = aiAssisted,
    manual = manual,
    mealDateEpochDay = mealDateEpochDay,
    mealSlot = MealSlot.fromRaw(mealSlot),
    mealConfirmed = mealConfirmed,
    role = TakeoutOrderRole.fromRaw(role),
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

fun TakeoutOrder.toEntity(): TakeoutOrderEntity = TakeoutOrderEntity(
    id = id,
    platform = platform.name,
    platformOrderId = platformOrderId,
    merchantName = merchantName,
    items = items,
    status = status.name,
    pickupPointRaw = pickupPointRaw,
    acceptedAtEpochMillis = acceptedAtEpochMillis,
    droppedAtEpochMillis = droppedAtEpochMillis,
    pickedUpAtEpochMillis = pickedUpAtEpochMillis,
    cancelledAtEpochMillis = cancelledAtEpochMillis,
    aiAssisted = aiAssisted,
    manual = manual,
    mealDateEpochDay = mealDateEpochDay,
    mealSlot = mealSlot?.name,
    mealConfirmed = mealConfirmed,
    role = role.name,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

@Dao
interface TakeoutOrderDao {
    @Query("SELECT * FROM takeout_orders ORDER BY updatedAtEpochMillis DESC")
    fun observeAll(): Flow<List<TakeoutOrderEntity>>

    @Query(
        "SELECT * FROM takeout_orders " +
            "WHERE status IN ('PENDING_DELIVERY', 'AWAITING_PICKUP') " +
            "ORDER BY updatedAtEpochMillis DESC",
    )
    fun observeActive(): Flow<List<TakeoutOrderEntity>>

    @Query("SELECT * FROM takeout_orders ORDER BY updatedAtEpochMillis DESC")
    suspend fun getAll(): List<TakeoutOrderEntity>

    @Query("SELECT * FROM takeout_orders WHERE id = :id")
    suspend fun getById(id: String): TakeoutOrderEntity?

    @Query(
        "SELECT * FROM takeout_orders WHERE platform = :platform AND platformOrderId = :orderId " +
            "AND status IN ('PENDING_DELIVERY', 'AWAITING_PICKUP')",
    )
    suspend fun getActiveByPlatformOrderId(
        platform: String,
        orderId: String,
    ): TakeoutOrderEntity?

    /** 含终态订单：供终态守卫识别迟到消息，避免已取消 / 取走订单被复活补建。 */
    @Query(
        "SELECT * FROM takeout_orders WHERE platform = :platform AND platformOrderId = :orderId",
    )
    suspend fun getByPlatformOrderId(
        platform: String,
        orderId: String,
    ): TakeoutOrderEntity?

    /** 同商家名的进行中订单：人工单歧义匹配与非人工单商家名兜底都基于此查询。 */
    @Query(
        "SELECT * FROM takeout_orders " +
            "WHERE status IN ('PENDING_DELIVERY', 'AWAITING_PICKUP') AND merchantName = :merchantName",
    )
    suspend fun getActiveByMerchant(merchantName: String): List<TakeoutOrderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TakeoutOrderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TakeoutOrderEntity>)

    @Query("DELETE FROM takeout_orders WHERE id = :id")
    suspend fun deleteById(id: String)
}
