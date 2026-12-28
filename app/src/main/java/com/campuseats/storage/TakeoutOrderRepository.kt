package com.campuseats.storage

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
    ): TakeoutApplyResult {
        val now = clock.nowEpochMillis()
        return when (val match = resolveMatch(signal, platform, now)) {
            is MatchOutcome.Ambiguous ->
                TakeoutApplyResult.AmbiguousMatch(match.manual.id, match.manual)
            MatchOutcome.MultipleActive ->
                TakeoutApplyResult.NoChange("同店存在多笔无单号进行中订单，保守不自动改写")
            is MatchOutcome.Found -> {
                val result = TakeoutOrderStateMachine.apply(
                    current = match.order,
                    signal = signal,
                    nowEpochMillis = now,
                    idGenerator = { UUID.randomUUID().toString() },
                )
                val effective = applyAiAssisted(result, aiAssisted)
                persist(effective)
                effective
            }
            MatchOutcome.None -> {
                val result = TakeoutOrderStateMachine.apply(
                    current = null,
                    signal = signal,
                    nowEpochMillis = now,
                    idGenerator = { UUID.randomUUID().toString() },
                )
                val effective = applyAiAssisted(result, aiAssisted)
                persist(effective)
                effective
            }
        }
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
        // 有可靠订单号时优先按「平台 + 订单号」匹配（含终态，供守卫拦截迟到消息）；
        // 若未命中且同平台同店恰好只有一笔尚未补齐订单号的非人工进行中待办（如先收到骑手取货通知、
        // 后收到带 orderId 的超级岛焦点通知），则合并回填订单号，避免同一单建出两张卡片。
        signal.platformOrderId?.let { orderId ->
            dao.getByPlatformOrderId(platform.name, orderId)?.let {
                return MatchOutcome.Found(it.toDomain())
            }
            signal.merchantName?.let { name ->
                val withoutOrderId = dao.getActiveByMerchant(name).map { it.toDomain() }
                    .filter { it.platform == platform && !it.manual && it.platformOrderId == null }
                if (withoutOrderId.size == 1) {
                    return MatchOutcome.Found(withoutOrderId.single())
                }
            }
            if (signal.kind != com.campuseats.takeout.TakeoutSignalKind.ORDER_ACCEPTED) {
                val anonymous = recentActiveNonManual(platform, now)
                    .filter { it.platformOrderId == null && it.merchantName == null }
                if (anonymous.size == 1) {
                    return MatchOutcome.Found(anonymous.single())
                }
            }
            return MatchOutcome.None
        }
        // 缺订单号时按 ADR-0030 防串单：
        // - 命中 90 分钟内人工单 → 返回歧义，不覆盖人工记录；
        // - 新的「商家已接单」不再静默并入既有非人工单，直接独立建新单防同店双单串单；
        // - 其余进展/到达/取消信号仅在同店同平台非人工进行中单唯一时更新，多单保守不改写。
        signal.merchantName?.let { name ->
            val active = dao.getActiveByMerchant(name).map { it.toDomain() }
                .filter { it.platform == platform }
            val manual = active.firstOrNull { it.manual }
            if (manual != null && withinWindow(manual, now)) {
                return MatchOutcome.Ambiguous(manual)
            }
            if (signal.kind == com.campuseats.takeout.TakeoutSignalKind.ORDER_ACCEPTED) {
                return MatchOutcome.None
            }
            val nonManual = active.filterNot { it.manual }
            return when (nonManual.size) {
                1 -> MatchOutcome.Found(nonManual.single())
                0 -> {
                    val anonymous = recentActiveNonManual(platform, now)
                        .filter { it.platformOrderId == null && it.merchantName == null }
                    if (anonymous.size == 1) MatchOutcome.Found(anonymous.single()) else MatchOutcome.None
                }
                else -> MatchOutcome.MultipleActive
            }
        }
        if (signal.kind != com.campuseats.takeout.TakeoutSignalKind.ORDER_ACCEPTED) {
            val active = recentActiveNonManual(platform, now)
            return when (active.size) {
                1 -> MatchOutcome.Found(active.single())
                0 -> MatchOutcome.None
                else -> MatchOutcome.MultipleActive
            }
        }
        return MatchOutcome.None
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
