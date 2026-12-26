package com.campuseats.storage

import com.campuseats.core.DAY_MILLIS
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 首页「待取餐」统一展示条目：
 * - [CampusActivityEntry]：校园团餐极轻「已跟团」且未结束的活动（无需跟团订单）；
 * - [LegacyOrderEntry]：历史已建单的团餐订单兼容回显。
 */
sealed interface PendingPickupEntry {
    val activity: GroupBuyActivity?
    val merchantName: String

    data class CampusActivityEntry(
        override val activity: GroupBuyActivity,
        override val merchantName: String,
        val actualPickupPoint: PickupPoint? = null,
        val legacyOrders: List<GroupBuyOrder> = emptyList(),
    ) : PendingPickupEntry

    data class LegacyOrderEntry(
        val order: GroupBuyOrder,
        override val activity: GroupBuyActivity?,
        override val merchantName: String,
        val pickupPoint: PickupPoint? = null,
    ) : PendingPickupEntry
}

/**
 * 首页团餐汇总的纯判定规则：「现在可订」与「待取餐」两套准入彼此正交。
 *
 * 可订状态（[BookingState]）描述活动是否还在接单；开团处置（[GroupBuyDisposition]）
 * 描述用户个人行动决定。待取餐提示只跟随处置，不被可订状态或停接标记挡住。
 */
object HomeGroupSummary {

    /** 首页「现在可订」准入：校园团餐形态、未跳过，且统一阶段派生为可订中（BOOKABLE）。 */
    fun isHomeBookable(
        activity: GroupBuyActivity,
        nowEpochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
            activity.disposition != GroupBuyDisposition.SKIPPED &&
            ActivityStageRules.derive(activity, nowEpochMillis, zoneId) == ActivityStage.BOOKABLE

    /** 首页线上团购概览准入：保留独立活动，不受选餐日期 / 餐段影响；截单后立即退出。 */
    fun isHomeOnlineOverview(
        activity: GroupBuyActivity,
        nowEpochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY &&
            activity.disposition != GroupBuyDisposition.SKIPPED &&
            ActivityStageRules.derive(activity, nowEpochMillis, zoneId) == ActivityStage.BOOKABLE

    /** 取餐日优先。旧记录可能把开订日当用餐日，跨日预订也可能前晚就截单。 */
    fun displayMealDate(
        activity: GroupBuyActivity,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): LocalDate? {
        fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()
        activity.pickupAtEpochMillis?.let { return day(it) }
        val cutoff = activity.cutoffAtEpochMillis?.let(::day)
        val stored = activity.mealDateEpochDay?.let(LocalDate::ofEpochDay)
        return listOfNotNull(stored, cutoff).maxOrNull()
    }

    /** 校园团餐待取餐准入：校园团餐、已跟团且尚未点击「已取餐 / 结束」。 */
    fun isPendingCampusPickup(activity: GroupBuyActivity): Boolean =
        activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
            activity.disposition == GroupBuyDisposition.JOINED &&
            !activity.isClosed

    /** 老版跟团会自动置 isClosed，仍需兼容显示。明确结束的校园团餐不再回流。 */
    fun isPendingPickup(order: GroupBuyOrder, activity: GroupBuyActivity?): Boolean =
        activity?.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL && activity.id == order.activityId && activity.disposition == GroupBuyDisposition.JOINED &&
            !(activity.isClosed && activity.bookingState == BookingState.CLOSED)

    /**
     * 待办紧急度排序键：取餐时刻优先，其次截单时刻；缺时刻的待办排最后。
     * 用于首页折叠汇总把最急的一条放在最前，其余同类待办收入展开区。
     */
    fun pendingPickupUrgencyMillis(entry: PendingPickupEntry): Long = when (entry) {
        is PendingPickupEntry.CampusActivityEntry ->
            entry.activity.pickupAtEpochMillis ?: entry.activity.cutoffAtEpochMillis ?: Long.MAX_VALUE
        is PendingPickupEntry.LegacyOrderEntry ->
            entry.activity?.pickupAtEpochMillis ?: entry.activity?.cutoffAtEpochMillis ?: Long.MAX_VALUE
    }

    /**
     * 汇总首页「待取餐」列表并去重：同一活动若已作为未结束的 [PendingPickupEntry.CampusActivityEntry]
     * 出现，则不重复产出 [PendingPickupEntry.LegacyOrderEntry]；返回结果按紧急度升序，供首页折叠汇总置顶最急一条。
     */
    fun pendingPickupEntries(
        activities: List<GroupBuyActivity>,
        orders: List<GroupBuyOrder>,
        merchantNames: Map<String, String>,
        pickupPoints: List<PickupPoint> = emptyList(),
    ): List<PendingPickupEntry> {
        val pointsById = pickupPoints.associateBy { it.id }
        val activitiesById = activities.associateBy { it.id }
        val ordersByActivity = orders.groupBy { it.activityId }

        val campusEntries = activities
            .filter(::isPendingCampusPickup)
            .map { activity ->
                PendingPickupEntry.CampusActivityEntry(
                    activity = activity,
                    merchantName = merchantNames[activity.merchantId] ?: "商家已删除",
                    actualPickupPoint = activity.actualPickupPointId?.let { pointsById[it] },
                    legacyOrders = ordersByActivity[activity.id].orEmpty(),
                )
            }
        val campusActivityIds = campusEntries.map { it.activity.id }.toSet()

        val legacyEntries = orders.mapNotNull { order ->
            val activity = activitiesById[order.activityId]
            if (activity != null &&
                activity.id !in campusActivityIds &&
                isPendingPickup(order, activity)
            ) {
                PendingPickupEntry.LegacyOrderEntry(
                    order = order,
                    activity = activity,
                    merchantName = merchantNames[activity.merchantId] ?: "商家已删除",
                    pickupPoint = order.pickupPointId?.let { pointsById[it] },
                )
            } else {
                null
            }
        }
        return (campusEntries + legacyEntries)
            .distinctBy { entry ->
                when (entry) {
                    is PendingPickupEntry.CampusActivityEntry -> "activity:${entry.activity.id}"
                    is PendingPickupEntry.LegacyOrderEntry -> "order:${entry.order.id}"
                }
            }
            .sortedBy { pendingPickupUrgencyMillis(it) }
    }

    /** 首页「待核实开团」兜底窗口：新落库 24 小时内进入首页提示，超时或已关闭自动退出。 */
    const val HOME_PENDING_VERIFICATION_WINDOW_MILLIS = DAY_MILLIS

    /**
     * 首页仅提示近期需要人判断的活动；等群消息补时间的活动仍在开团管理。
     */
    fun isHomePendingVerification(
        activity: GroupBuyActivity,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!activity.acceptsReminders || ActivityStageRules.waitingForSupplement(activity)) return false
        if (nowMillis - activity.createdAtEpochMillis > HOME_PENDING_VERIFICATION_WINDOW_MILLIS) return false
        return ActivityStageRules.derive(activity, nowMillis, zoneId) == ActivityStage.PENDING_VERIFICATION
    }

    /** 用餐日卡片文案：今天 / 明天 / M月d日。 */
    fun mealDayLabel(epochDay: Long, todayEpochDay: Long): String {
        return when (epochDay - todayEpochDay) {
            0L -> "今天"
            1L -> "明天"
            else -> LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("M月d日"))
        }
    }
}
