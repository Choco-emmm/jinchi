package com.campuseats.storage

import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.toDomain
import com.campuseats.storage.db.toEntity
import com.campuseats.takeout.TakeoutApplyResult
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.takeout.TakeoutOrderStateMachine
import com.campuseats.takeout.TakeoutParsedSignal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 外卖待办订单仓储。
 *
 * 匹配口径：优先平台 + 外部订单号；缺可靠订单号时按商家名匹配进行中订单，避免同店重复建单；
 * 不与人工登记的团餐订单强行合并（歧义留给用户确认，归 B34）。
 */
class TakeoutOrderRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) {
    private val dao = database.takeoutOrderDao()

    fun observeActive(): Flow<List<TakeoutOrder>> =
        dao.observeActive().map { rows -> rows.map { it.toDomain() } }

    fun observeAll(): Flow<List<TakeoutOrder>> =
        dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun getAll(): List<TakeoutOrder> = dao.getAll().map { it.toDomain() }

    suspend fun getById(orderId: String): TakeoutOrder? = dao.getById(orderId)?.toDomain()

    /**
     * 把一条解析后的信号交给状态机，结果落库。终态守卫、去重与不复活逻辑都在状态机内。
     */
    suspend fun applySignal(
        signal: TakeoutParsedSignal,
        aiAssisted: Boolean = false,
    ): TakeoutApplyResult {
        val now = clock.nowEpochMillis()
        val existing = findActive(signal)
        val result = TakeoutOrderStateMachine.apply(
            current = existing,
            signal = signal,
            nowEpochMillis = now,
            idGenerator = { UUID.randomUUID().toString() },
        )
        when (result) {
            is TakeoutApplyResult.Created -> {
                val order = result.order.copy(aiAssisted = aiAssisted)
                dao.upsert(order.toEntity())
                return TakeoutApplyResult.Created(order)
            }
            is TakeoutApplyResult.Updated ->
                dao.upsert(result.order.toEntity())
            else -> Unit
        }
        return result
    }

    /** 用户在首页点击「我拿到了」：置终态；不自动写入用餐记录（记一餐由用户另行发起）。 */
    suspend fun confirmPickedUp(orderId: String): TakeoutOrder? {
        val existing = dao.getById(orderId)?.toDomain() ?: return null
        val now = clock.nowEpochMillis()
        val updated = existing.copy(
            status = TakeoutOrderStatus.PICKED_UP,
            pickedUpAtEpochMillis = existing.pickedUpAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** 人工 / 信号确认取消：置取消终态。 */
    suspend fun markCancelled(orderId: String): TakeoutOrder? {
        val existing = dao.getById(orderId)?.toDomain() ?: return null
        val now = clock.nowEpochMillis()
        val updated = existing.copy(
            status = TakeoutOrderStatus.CANCELLED,
            cancelledAtEpochMillis = existing.cancelledAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** 备份往返 / 恢复：按主键幂等覆盖。 */
    suspend fun upsertAll(orders: List<TakeoutOrder>) {
        dao.upsertAll(orders.map { it.toEntity() })
    }

    private suspend fun findActive(signal: TakeoutParsedSignal): TakeoutOrder? {
        // 有可靠订单号时只按平台 + 订单号匹配（含终态，供守卫拦截迟到消息）；
        // 订单号未命中也不按商家名兜底串单，保证同店两单按订单号分别跟踪。
        signal.platformOrderId?.let { orderId ->
            return dao.getByPlatformOrderId(signal.platform.name, orderId)?.toDomain()
        }
        // 缺订单号时才按「同平台 + 商家名」匹配进行中订单，避免跨平台同店串单，也避免同店重复建单。
        signal.merchantName?.let { name ->
            dao.getAll().firstOrNull {
                (it.status == TakeoutOrderStatus.PENDING_DELIVERY.name ||
                    it.status == TakeoutOrderStatus.AWAITING_PICKUP.name) &&
                    it.platform == signal.platform.name &&
                    it.merchantName == name
            }?.let {
                return it.toDomain()
            }
        }
        return null
    }

    /** 进行中订单按平台分组计数；供设置页分别报告各外卖平台当前待办（脱敏，不含订单正文）。 */
    fun activeCountByPlatform(): Flow<Map<ChannelPlatform, Int>> =
        dao.observeActive().map { rows ->
            rows.groupingBy { ChannelPlatform.fromRaw(it.platform) }.eachCount()
        }
}
