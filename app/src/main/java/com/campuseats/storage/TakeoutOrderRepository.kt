package com.campuseats.storage

import androidx.room.withTransaction
import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.toDomain
import com.campuseats.storage.db.toEntity
import com.campuseats.takeout.TakeoutApplyResult
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.takeout.TakeoutOrderStateMachine
import com.campuseats.takeout.TakeoutParsedSignal
import com.campuseats.takeout.TakeoutSignalKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 外卖待办订单仓储。
 *
 * 匹配口径（B34）：
 * - 可靠匹配优先按「平台 + 外部订单号」（含终态，供守卫拦截迟到消息）；
 * - 缺可靠订单号时，人工登记单只有在同店且落在 [AMBIGUITY_WINDOW_MILLIS] 近似时间内才判为歧义，
 *   不强行合并，等待用户确认；超出窗口的人工单不被晚到回执串到另一笔；
 * - 非人工单保留 B32 的商家名兜底，避免同店重复建单。
 *
 * 人工登记的商家名、商品、归属餐次等字段不被后续通知回执覆盖；配送、实际取走、记一餐彼此独立。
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
     * 歧义匹配不写库，返回 [TakeoutApplyResult.AmbiguousMatch] 等待用户确认。
     */
    suspend fun applySignal(
        signal: TakeoutParsedSignal,
        aiAssisted: Boolean = false,
        platform: ChannelPlatform = signal.platform,
    ): TakeoutApplyResult = database.withTransaction {
        // 接单与焦点回执可能同时抵达，匹配和写入共用一个事务。
        val now = clock.nowEpochMillis()
        val current = when (val match = resolveMatch(signal, platform, now)) {
            is MatchOutcome.Ambiguous ->
                return@withTransaction TakeoutApplyResult.AmbiguousMatch(match.manual.id, match.manual)
            MatchOutcome.MultipleActive ->
                return@withTransaction TakeoutApplyResult.NoChange("多笔外卖待办无法唯一匹配，保留原记录")
            is MatchOutcome.Found -> match.order
            MatchOutcome.None -> null
        }
        val result = TakeoutOrderStateMachine.apply(
            current = current,
            signal = signal,
            nowEpochMillis = now,
            idGenerator = { UUID.randomUUID().toString() },
        )
        val effective = applyAiAssisted(result, aiAssisted)
        persist(effective)
        effective
    }

    /** 用户手动登记一笔外卖；同平台可靠订单标识命中既有进行中订单时更新同一笔。 */
    suspend fun createManual(
        platform: ChannelPlatform,
        platformOrderId: String?,
        merchantName: String?,
        items: List<TakeoutOrderItem>,
        mealDateEpochDay: Long?,
        mealSlot: MealSlot?,
    ): TakeoutOrder {
        val now = clock.nowEpochMillis()
        platformOrderId?.let { orderId ->
            dao.getByPlatformOrderId(platform.name, orderId)?.toDomain()?.let { existing ->
                if (existing.isActive) {
                    val updated = existing.copy(
                        manual = true,
                        merchantName = existing.merchantName ?: merchantName,
                        items = items.ifEmpty { existing.items },
                        mealDateEpochDay = mealDateEpochDay ?: existing.mealDateEpochDay,
                        mealSlot = mealSlot ?: existing.mealSlot,
                        updatedAtEpochMillis = now,
                    )
                    dao.upsert(updated.toEntity())
                    return updated
                }
            }
        }
        val order = TakeoutOrder(
            id = UUID.randomUUID().toString(),
            platform = platform,
            platformOrderId = platformOrderId,
            merchantName = merchantName,
            items = items,
            status = TakeoutOrderStatus.PENDING_DELIVERY,
            manual = true,
            mealDateEpochDay = mealDateEpochDay,
            mealSlot = mealSlot,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        dao.upsert(order.toEntity())
        return order
    }

    /** 确认这笔属于本人某餐：标记 OWN_MEAL 并绑定餐日 / 餐次；是否推进翻牌由 [TakeoutOrder.advancesToNextMeal] 判定。 */
    suspend fun confirmOwnMeal(orderId: String, mealDateEpochDay: Long, slot: MealSlot): TakeoutOrder? {
        val existing = dao.getById(orderId)?.toDomain() ?: return null
        val updated = existing.copy(
            role = TakeoutOrderRole.OWN_MEAL,
            mealDateEpochDay = mealDateEpochDay,
            mealSlot = slot,
            mealConfirmed = true,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** 标记替他人 / 室友下单：不推进本人翻牌，清掉本人餐次归属。 */
    suspend fun markOtherPerson(orderId: String): TakeoutOrder? =
        markOther(orderId, TakeoutOrderRole.OTHER_PERSON)

    /** 标记单点饮料：不构成一餐，不推进翻牌，清掉本人餐次归属。 */
    suspend fun markDrink(orderId: String): TakeoutOrder? =
        markOther(orderId, TakeoutOrderRole.DRINK)

    /** 用户手动修正归属餐次；可解除确认。 */
    suspend fun relinkMeal(
        orderId: String,
        mealDateEpochDay: Long?,
        slot: MealSlot?,
        confirmed: Boolean,
    ): TakeoutOrder? {
        val existing = dao.getById(orderId)?.toDomain() ?: return null
        val updated = existing.copy(
            mealDateEpochDay = mealDateEpochDay,
            mealSlot = slot,
            mealConfirmed = confirmed,
            role = if (confirmed) TakeoutOrderRole.OWN_MEAL else existing.role,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /** 用户确认歧义回执就是这笔人工单：把回执里的可靠订单号 / 时间线并入，人工字段保留。 */
    suspend fun acceptAmbiguousMatch(
        manualId: String,
        signal: TakeoutParsedSignal,
        platform: ChannelPlatform = signal.platform,
        aiAssisted: Boolean = false,
    ): TakeoutOrder? {
        val existing = dao.getById(manualId)?.toDomain() ?: return null
        val now = clock.nowEpochMillis()
        val merged = existing.copy(
            platform = platform,
            platformOrderId = existing.platformOrderId ?: signal.platformOrderId,
            acceptedAtEpochMillis = existing.acceptedAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
            aiAssisted = aiAssisted,
        )
        dao.upsert(merged.toEntity())
        return merged
    }

    /** 忽略歧义回执：人工单保持原样，不并入该回执。 */
    suspend fun dismissAmbiguousMatch(manualId: String): TakeoutOrder? =
        dao.getById(manualId)?.toDomain()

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

private suspend fun markOther(orderId: String, role: TakeoutOrderRole): TakeoutOrder? {
        val existing = dao.getById(orderId)?.toDomain() ?: return null
        val updated = existing.copy(
            role = role,
            mealConfirmed = false,
            mealDateEpochDay = null,
            mealSlot = null,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    private fun applyAiAssisted(
        result: TakeoutApplyResult,
        aiAssisted: Boolean,
    ): TakeoutApplyResult = when (result) {
        is TakeoutApplyResult.Created ->
            result.copy(order = result.order.copy(aiAssisted = aiAssisted))
        is TakeoutApplyResult.Updated ->
            result.copy(order = result.order.copy(aiAssisted = aiAssisted))
        else -> result
    }

    private suspend fun persist(result: TakeoutApplyResult) {
        when (result) {
            is TakeoutApplyResult.Created -> dao.upsert(result.order.toEntity())
            is TakeoutApplyResult.Updated -> dao.upsert(result.order.toEntity())
            else -> Unit
        }
    }

    private suspend fun recentActiveNonManual(
        platform: ChannelPlatform,
        now: Long,
    ): List<TakeoutOrder> = dao.getAll().map { it.toDomain() }
        .filter { it.isActive && it.platform == platform && !it.manual && withinWindow(it, now) }

    private suspend fun resolveMatch(
        signal: TakeoutParsedSignal,
        platform: ChannelPlatform,
        now: Long,
    ): MatchOutcome {
        val orderId = signal.platformOrderId
        if (orderId != null) {
            // 包含终态，让状态机拦截迟到消息。
            dao.getByPlatformOrderId(platform.name, orderId)?.let {
                return MatchOutcome.Found(it.toDomain())
            }
        }
        val accepted = signal.kind == TakeoutSignalKind.ORDER_ACCEPTED
        val name = signal.merchantName
        if (name != null) {
            val sameStore = dao.getActiveByMerchant(name).map { it.toDomain() }
                .filter { it.platform == platform }
            sameStore.firstOrNull {
                it.manual && (orderId == null || it.platformOrderId == null) && withinWindow(it, now)
            }?.let { return MatchOutcome.Ambiguous(it) }
            // 同店无单号的新接单仍独立建单，避免把真正的第二单吞掉。
            if (orderId == null && accepted && sameStore.any { !it.manual }) return MatchOutcome.None
            val matches = sameStore.filter {
                !it.manual && (orderId == null || it.platformOrderId == null)
            }
            if (matches.size > 1) return MatchOutcome.MultipleActive
            matches.singleOrNull()?.let { return MatchOutcome.Found(it) }
        }

        // 匿名接单只在同平台近期非人工单唯一时补齐身份，不能先筛出匿名单再判唯一。
        val recent = recentActiveNonManual(platform, now)
        if (accepted && (name != null || orderId != null)) {
            if (recent.none { it.merchantName == null && it.platformOrderId == null }) {
                return MatchOutcome.None
            }
            return if (recent.size == 1) MatchOutcome.Found(recent.single()) else MatchOutcome.MultipleActive
        }

        // 遗留匿名卡与有店名的卡共存时，不凭店名是否为空猜测归属。
        // 送达首次给出订单号时可以排除已有其他订单号的记录，但不能覆盖它们。
        val delivery = signal.kind == TakeoutSignalKind.DELIVERED_NOTICE ||
            signal.kind == TakeoutSignalKind.DROPPED_AT_PICKUP
        val candidates = when {
            name == null && orderId == null -> recent
            name == null && delivery -> recent.filter { it.platformOrderId == null }
            else -> recent.filter { it.merchantName == null && it.platformOrderId == null }
        }
        return when (candidates.size) {
            1 -> MatchOutcome.Found(candidates.single())
            0 -> MatchOutcome.None
            else -> MatchOutcome.MultipleActive
        }
    }

    private fun withinWindow(order: TakeoutOrder, now: Long): Boolean {
        val reference = order.acceptedAtEpochMillis
            ?: order.droppedAtEpochMillis
            ?: order.createdAtEpochMillis
            ?: return true
        return kotlin.math.abs(now - reference) <= AMBIGUITY_WINDOW_MILLIS
    }

    private sealed interface MatchOutcome {
        data class Found(val order: TakeoutOrder) : MatchOutcome
        data class Ambiguous(val manual: TakeoutOrder) : MatchOutcome
        object MultipleActive : MatchOutcome
        object None : MatchOutcome
    }

    private companion object {
        /** 同店 + 近似时间的歧义判定窗口：90 分钟。 */
        const val AMBIGUITY_WINDOW_MILLIS = 90 * 60_000L
    }

    /** 进行中订单按平台分组计数；供设置页分别报告各外卖平台当前待办（脱敏，不含订单正文）。 */
    fun activeCountByPlatform(): Flow<Map<ChannelPlatform, Int>> =
        dao.observeActive().map { rows ->
            rows.groupingBy { ChannelPlatform.fromRaw(it.platform) }.eachCount()
        }
}
