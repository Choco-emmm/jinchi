package com.campuseats.storage

import com.campuseats.core.DAY_MILLIS
import java.time.LocalDate
import java.time.ZoneId

/**
 * 活动阶段：由活动字段与当前时间实时派生，不落库、不新增持久化状态。
 *
 * 取值覆盖待开订、可订中、已截单、已结束、待核实五种结果；时间维度不做「今天 / 明天 / 本周」档位，
 * 「还能不能订」只看截单时刻是否到达，与用餐日无关。
 */
enum class ActivityStage(val displayName: String) {
    UPCOMING("待开订"),
    BOOKABLE("可订中"),
    CUTOFF("已截单"),
    ENDED("已结束"),
    PENDING_VERIFICATION("待核实"),
}

/**
 * 阶段派生与归档规则的纯函数：输入活动（及其跟团订单），输出阶段 / 列表归属，不在界面层算命。
 */
object ActivityStageRules {

    /** 校园团餐截单超过该天数且没有未完成订单时沉入历史分区。 */
    const val ARCHIVE_CUTOFF_DAYS = 7L

    /** 线上团购在没有明确截单 / 适用规律时的默认活跃期；到期转待核实，不伪造截单。 */
    const val ONLINE_DEFAULT_ACTIVE_MILLIS = 72L * 60L * 60L * 1000L

    fun actionableOnline(activity: GroupBuyActivity, now: Long, zone: ZoneId): Boolean =
        activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY && activity.acceptsReminders &&
            when (derive(activity, now, zone)) {
                ActivityStage.BOOKABLE, ActivityStage.UPCOMING -> true
                else -> false
            }

    internal fun activeUntil(activity: GroupBuyActivity): Long =
        maxOf(activity.openAtEpochMillis ?: activity.createdAtEpochMillis, activity.continuedAtEpochMillis ?: Long.MIN_VALUE) +
            (activity.onlineWindowMillis ?: ONLINE_DEFAULT_ACTIVE_MILLIS)

    /** 仅供待核实活动区分展示：托管已定位场次，只缺本期订餐时间，不催用户填表。 */
    fun waitingForSupplement(activity: GroupBuyActivity): Boolean =
        !activity.manuallyEdited && activity.timeSource == TimeSource.AI &&
            activity.bookingState == BookingState.UNKNOWN &&
            activity.openAtEpochMillis == null && activity.cutoffAtEpochMillis == null &&
            (activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY ||
                activity.mealDateEpochDay != null && activity.mealSlot != null)

    /**
     * 阶段派生优先级（从上往下第一条命中即生效）：
     * 1. [GroupBuyActivity.isClosed] → 已结束
     * 2. 取餐时刻存在且已过 → 已结束
     * 3. 明确截单时刻已过 → 已截单；仅预计截单已过 → 待核实（不自动结团）
     * 4. 预订状态为 CLOSED → 已截单
     * 5. 场次证据冲突、意图存疑或线上团购活跃期届满且无可靠截止 → 待核实
     * 6. 开订时刻存在且未到 → 待开订
     * 7. 开订时刻已到 且（截单时刻为空或未过）→ 可订中
     * 8. 仅知未来截单时刻，已确认接单或旧版手填且没有取餐时刻 → 可订中
     *
     * 其余时间信息不足以判定可订的情形一律归为待核实，缺失时间字段不会形成永远可订的僵尸活动。
     */
    fun derive(
        activity: GroupBuyActivity,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ActivityStage {
        if (activity.isClosed) return ActivityStage.ENDED
        activity.pickupAtEpochMillis?.let { if (it <= nowMillis) return ActivityStage.ENDED }
        val confirmedCutoff = activity.cutoffAtEpochMillis.takeUnless { activity.cutoffIsEstimated }
        if (confirmedCutoff != null && confirmedCutoff <= nowMillis) return ActivityStage.CUTOFF
        if (activity.bookingState == BookingState.CLOSED) {
            return ActivityStage.CUTOFF
        }
        // #259：校园团餐缺失截单与取餐时刻时，过用餐日次日 00:00（或无用餐日满 24h）自动沉入已结束；
        // 线上团购等待周期长，不受此限。
        if (activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
            confirmedCutoff == null &&
            activity.pickupAtEpochMillis == null
        ) {
            val expired = activity.mealDateEpochDay?.let { mealDay ->
                val nextDayStart = LocalDate.ofEpochDay(mealDay + 1)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
                nowMillis >= nextDayStart
            } ?: (nowMillis - activity.createdAtEpochMillis >= DAY_MILLIS)
            if (expired) return ActivityStage.ENDED
        }
        if (activity.conflictingRelayEvidence || activity.bookingState == BookingState.UNCERTAIN_INTENT) return ActivityStage.PENDING_VERIFICATION
        if (activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY) {
            if (activity.isUpcomingPreview(nowMillis)) return ActivityStage.UPCOMING
            if (!activity.isAccepting || (confirmedCutoff == null && nowMillis >= activeUntil(activity))) {
                return ActivityStage.PENDING_VERIFICATION
            }
            if (confirmedCutoff == null && activity.openAtEpochMillis == null) return ActivityStage.PENDING_VERIFICATION
            return ActivityStage.BOOKABLE
        }
        if (activity.cutoffIsEstimated && activity.cutoffAtEpochMillis != null &&
            (activity.openAtEpochMillis == null || activity.cutoffAtEpochMillis <= nowMillis)
        ) return ActivityStage.PENDING_VERIFICATION
        activity.openAtEpochMillis?.let { if (it > nowMillis) return ActivityStage.UPCOMING }

        val openReached = activity.openAtEpochMillis != null && activity.openAtEpochMillis <= nowMillis
        val cutoffPending = activity.cutoffAtEpochMillis == null || activity.cutoffAtEpochMillis > nowMillis
        if (openReached && cutoffPending) return ActivityStage.BOOKABLE

        val onlyCutoff = activity.openAtEpochMillis == null &&
            (activity.isAccepting || (activity.manuallyEdited && activity.pickupAtEpochMillis == null)) &&
            activity.cutoffAtEpochMillis != null &&
            activity.cutoffAtEpochMillis > nowMillis
        if (onlyCutoff) return ActivityStage.BOOKABLE

        val allTimesEmpty = activity.openAtEpochMillis == null &&
            activity.cutoffAtEpochMillis == null &&
            activity.pickupAtEpochMillis == null
        if (allTimesEmpty && activity.bookingState == BookingState.UNKNOWN) {
            return ActivityStage.PENDING_VERIFICATION
        }
        return ActivityStage.PENDING_VERIFICATION
    }

    /**
     * 自动归档（沉入历史分区）规则：
     * - 校园团餐：截单超过 [ARCHIVE_CUTOFF_DAYS] 天，且没有未完成订单；
     * - 线上团购：等待期可能长达数月，永不自动归档。
     *
     * 归档只是列表归属变化，不改变活动自身的处置状态与提醒语义。
     *
     * @param orders 归属该活动的跟团订单；[importedOrderIds] 为已完成（已入库 / 已核销）的订单 id。
     */
    fun isAutoArchived(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
    ): Boolean {
        if (activity.activityMode != GroupBuyActivityMode.CAMPUS_GROUP_MEAL) return false
        val cutoff = activity.cutoffAtEpochMillis?.takeUnless { activity.cutoffIsEstimated } ?: return false
        if (cutoff > nowMillis - ARCHIVE_CUTOFF_DAYS * DAY_MILLIS) return false
        return orders.none { it.awaitsReceipt(importedOrderIds) }
    }

    /**
     * 校园团餐已跟团且尚未结束：仍在「待取餐」，等用户标记已取餐。
     * 结束（已取餐 / 已停接）后进入历史，不再停留待取餐。
     */
    fun isAwaitingPickup(
        activity: GroupBuyActivity,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
            activity.disposition == GroupBuyDisposition.JOINED &&
            !activity.isClosed &&
            derive(activity, nowMillis, zone) != ActivityStage.ENDED

    /**
     * 线上团购已跟团且仍有未收货 / 未入库订单：留在「待收货」。
     * 没有订单但满足收货确认条件（已截单 / 未结团）也保留待收货入口。
     */
    fun hasAwaitingReceipt(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY &&
            activity.disposition == GroupBuyDisposition.JOINED &&
            (orders.any { it.awaitsReceipt(importedOrderIds) } ||
                // 收货确认入口仅在没有订单记录时保留；订单已全部收货 / 入库后归入其他已跟团。
                (orders.isEmpty() && shouldShowReceiptConfirm(activity, nowMillis, zone)))

    /**
     * 还没有收货时刻时，已截单活动和未结团的线上已跟团活动均可确认收货。
     */
    fun shouldShowReceiptConfirm(
        activity: GroupBuyActivity,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        activity.pickupAtEpochMillis == null && !activity.isClosed &&
            (derive(activity, nowMillis, zone) == ActivityStage.CUTOFF ||
                (activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY &&
                    activity.disposition == GroupBuyDisposition.JOINED))

    /**
     * 未跟团（包括仅关注）截单即进历史。保留已跟团与旧版未完成订单的处理入口。
     */
    fun isInHistory(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val stage = derive(activity, nowMillis, zone)
        if (stage == ActivityStage.CUTOFF) {
            return activity.disposition != GroupBuyDisposition.JOINED &&
                orders.none { it.awaitsReceipt(importedOrderIds) }
        }
        return stage == ActivityStage.ENDED ||
            isAutoArchived(activity, orders, importedOrderIds, nowMillis)
    }
}

/** 开团列表视图分区：可订中 / 我跟的 / 待核实 / 历史为一级标签；「全部活动」保留在筛选菜单。 */
enum class ActivityListSegment(val displayName: String) {
    BOOKABLE("可订中"),
    JOINED("我跟的"),
    PENDING_VERIFICATION("待核实"),
    HISTORY("历史"),
    ALL("全部活动"),
}

/** 列表分区结果：可订中 / 我跟的 / 待核实（含待补资料与新消息两组）/ 全部（未归档）/ 历史。 */
data class ActivityListBucket(
    val bookable: List<GroupBuyActivity>,
    val joined: List<GroupBuyActivity>,
    val pending: List<GroupBuyActivity>,
    val pendingSupplement: List<GroupBuyActivity>,
    val pendingNew: List<GroupBuyActivity>,
    val all: List<GroupBuyActivity>,
    val history: List<GroupBuyActivity>,
)

/**
 * 「我跟的」分组：待取餐（校园团餐已跟团未结束）/ 待收货（线上团购有待收订单）/ 其他已跟团。
 * 分组为纯派生，不落库；已截单但仍有待取餐 / 待收货的场次继续保留在对应分组。
 */
data class JoinedSessions(
    val awaitingPickup: List<GroupBuyActivity>,
    val awaitingReceipt: List<GroupBuyActivity>,
    val other: List<GroupBuyActivity>,
)

/**
 * 活动列表分区聚合：纯 Kotlin 组合，仓库层取数后在这里切分，Compose 只负责连线。
 */
object ActivityListAssembler {

    fun partition(
        activities: List<GroupBuyActivity>,
        ordersByActivity: Map<String, List<GroupBuyOrder>>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ActivityListBucket {
        val history = mutableListOf<GroupBuyActivity>()
        val active = mutableListOf<GroupBuyActivity>()
        activities.forEach { activity ->
            val orders = ordersByActivity[activity.id].orEmpty()
            if (ActivityStageRules.isInHistory(activity, orders, importedOrderIds, nowMillis, zone)) {
                history += activity
            } else {
                active += activity
            }
        }
        val bookable = active
            .filter { ActivityStageRules.derive(it, nowMillis, zone) == ActivityStage.BOOKABLE }
            .sortedWith(
                compareBy(
                    { it.cutoffAtEpochMillis ?: Long.MAX_VALUE },
                    { it.openAtEpochMillis ?: Long.MAX_VALUE },
                    { it.pickupAtEpochMillis ?: Long.MAX_VALUE },
                ),
            )
        // 我跟的：未归档且处置为已跟团；已截单但仍有待取餐 / 待收货的场次保留在这里。
        val joined = active.filter { it.disposition == GroupBuyDisposition.JOINED }
        // 待核实与可订中互斥；「全部」保留全部未归档活动（含待核实）。
        val pending = active
            .filter { ActivityStageRules.derive(it, nowMillis, zone) == ActivityStage.PENDING_VERIFICATION }
            .sortedWith(compareBy(
                { ActivityStageRules.waitingForSupplement(it) },
                { if (it.cutoffIsEstimated) Long.MAX_VALUE else it.cutoffAtEpochMillis ?: Long.MAX_VALUE },
            ))
        // 待核实两级分组：等待群里补充资料（AI 已定位场次、只缺本期时间）与新识别、信息不全的活动。
        val pendingSupplement = pending.filter { ActivityStageRules.waitingForSupplement(it) }
        val pendingNew = pending.filterNot { ActivityStageRules.waitingForSupplement(it) }
        return ActivityListBucket(
            bookable = bookable,
            joined = joined,
            pending = pending,
            pendingSupplement = pendingSupplement,
            pendingNew = pendingNew,
            all = active,
            history = history,
        )
    }

    /** 「我跟的」按待取餐 / 待收货 / 其他已跟团分组，供一级标签内分组展示。 */
    fun groupJoined(
        activities: List<GroupBuyActivity>,
        ordersByActivity: Map<String, List<GroupBuyOrder>>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): JoinedSessions {
        val awaitingPickup = mutableListOf<GroupBuyActivity>()
        val awaitingReceipt = mutableListOf<GroupBuyActivity>()
        val other = mutableListOf<GroupBuyActivity>()
        activities.forEach { activity ->
            val orders = ordersByActivity[activity.id].orEmpty()
            when {
                ActivityStageRules.isAwaitingPickup(activity, nowMillis, zone) -> awaitingPickup += activity
                ActivityStageRules.hasAwaitingReceipt(
                    activity, orders, importedOrderIds, nowMillis, zone,
                ) -> awaitingReceipt += activity
                else -> other += activity
            }
        }
        return JoinedSessions(
            awaitingPickup = awaitingPickup,
            awaitingReceipt = awaitingReceipt,
            other = other,
        )
    }
}

/** 商家详情「正在开的团」区块准入：仍有在途跟团订单，或未归档，且阶段属于可订中 / 临近截单 / 待开订 / 待核实。 */
object MerchantActiveActivitySummary {
    private val visibleStages = setOf(
        ActivityStage.BOOKABLE,
        ActivityStage.CUTOFF,
        ActivityStage.UPCOMING,
        ActivityStage.PENDING_VERIFICATION,
    )

    fun isVisible(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder>,
        importedOrderIds: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY &&
            activity.disposition == GroupBuyDisposition.JOINED &&
            orders.any { it.activityId == activity.id && it.awaitsReceipt(importedOrderIds) }
        ) return true
        if (ActivityStageRules.isInHistory(activity, orders, importedOrderIds, nowMillis, zone)) return false
        return ActivityStageRules.derive(activity, nowMillis, zone) in visibleStages
    }
}
