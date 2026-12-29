package com.campuseats.storage

import java.time.ZoneId
import java.time.LocalDate

/**
 * B18 校园团餐日历的纯派生模型：
 * 不写系统日历、不改动当前翻牌目标，只把本地活动按「用餐日 + 餐段」归场分组，供列表 / 周 / 月视图复用。
 */

/** 日历只选一个时间范围，周从周一开始。 */
enum class CampusCalendarViewMode(val label: String) {
    NEAR("近三天"), ALL("全部"), TODAY("今天"), TOMORROW("明天"), AFTER_TOMORROW("后天"), WEEK("周历"), MONTH("月历");

    fun range(todayEpochDay: Long): LongRange? {
        val today = LocalDate.ofEpochDay(todayEpochDay)
        return when (this) {
            NEAR -> todayEpochDay..(todayEpochDay + 2)
            ALL -> null
            TODAY -> todayEpochDay..todayEpochDay
            TOMORROW -> (todayEpochDay + 1)..(todayEpochDay + 1)
            AFTER_TOMORROW -> (todayEpochDay + 2)..(todayEpochDay + 2)
            WEEK -> (todayEpochDay - today.dayOfWeek.value + 1).let { it..(it + 6) }
            MONTH -> today.withDayOfMonth(1).toEpochDay()..today.withDayOfMonth(today.lengthOfMonth()).toEpochDay()
        }
    }
}

/** 活动在日历上的展示状态：文字标签 + 图形（颜色）双重区分。 */
enum class CampusCalendarStatus(val label: String) {
    BOOKABLE("可订中"),
    JOINED("已跟团"),
    CLOSED("已结束"),
    UPCOMING("待开订"),
    CUTOFF("已截单"),
    PENDING("待核实"),
    ;

    companion object {
        fun of(activity: GroupBuyActivity, stage: ActivityStage): CampusCalendarStatus = when {
            activity.isClosed || stage == ActivityStage.ENDED -> CLOSED
            activity.disposition == GroupBuyDisposition.JOINED -> JOINED
            else -> when (stage) {
                ActivityStage.PENDING_VERIFICATION -> PENDING
                ActivityStage.UPCOMING -> UPCOMING
                ActivityStage.CUTOFF -> CUTOFF
                ActivityStage.BOOKABLE -> BOOKABLE
                ActivityStage.ENDED -> CLOSED
            }
        }
    }
}

/** 日历内的单场活动：派生展示状态 + 是否已跟团。 */
data class CampusCalendarItem(
    val activity: GroupBuyActivity,
    val status: CampusCalendarStatus,
    val joined: Boolean,
)

/**
 * 同一用餐日 + 同一餐段归到一组；[slot] 为 null 表示该日「餐次待定」。
 * [dayEpochDay] 为 null 的分组归到 [CampusCalendarModel.datePending]，表示「日期待定」。
 */
data class CampusCalendarGroup(
    val dayEpochDay: Long?,
    val slot: CampusMealSlot?,
    val items: List<CampusCalendarItem>,
) {
    /** 已跟团场次数量。 */
    val joinedCount: Int get() = items.count { it.joined }

    /** 除已跟团外的其他场次数量。 */
    val otherCount: Int get() = items.size - joinedCount
}

/** 日历派生结果：已知用餐日分组 + 日期待定分组。 */
data class CampusCalendarModel(
    val known: List<CampusCalendarGroup>,
    val datePending: List<CampusCalendarGroup>,
) {
    val totalCount: Int get() = known.sumOf { it.items.size } + datePending.sumOf { it.items.size }
}

object CampusMealCalendar {

    /** 翻牌目标可选窗口：今天起往后 6 天（与首页选餐窗口一致）。 */
    const val PICKER_WINDOW_DAYS = 6

    /** 某用餐日是否落在当前可选窗口内；窗口外由界面明确提示，不静默归到最近一天。 */
    fun isWithinPicker(dayEpochDay: Long, todayEpochDay: Long): Boolean =
        dayEpochDay in todayEpochDay..(todayEpochDay + PICKER_WINDOW_DAYS)

    /**
     * 把校园团餐活动归场到日历分组。
     *
     * @param activities 全部活动；内部只取校园团餐。
     * @param isHistory 归档判定（已取餐 / 已结束的历史场次不进日历）。
     */
    fun build(
        activities: List<GroupBuyActivity>,
        nowEpochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        isHistory: (GroupBuyActivity) -> Boolean = { false },
    ): CampusCalendarModel {
        val campus = activities.filter {
            it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL && !isHistory(it)
        }

        val knownGroups = linkedMapOf<Pair<Long, CampusMealSlot?>, MutableList<CampusCalendarItem>>()
        val datePendingGroups = linkedMapOf<CampusMealSlot?, MutableList<CampusCalendarItem>>()

        campus.forEach { activity ->
            val item = CampusCalendarItem(
                activity = activity,
                status = CampusCalendarStatus.of(activity, ActivityStageRules.derive(activity, nowEpochMillis, zoneId)),
                joined = activity.disposition == GroupBuyDisposition.JOINED,
            )
            val day = activity.mealDateEpochDay
            if (day == null) {
                val bucket = datePendingGroups.getOrPut(activity.mealSlot) { mutableListOf() }
                bucket += item
            } else {
                val bucket = knownGroups.getOrPut(day to activity.mealSlot) { mutableListOf() }
                bucket += item
            }
        }

        val known = knownGroups.map { (key, items) ->
            CampusCalendarGroup(dayEpochDay = key.first, slot = key.second, items = items.toList())
        }.sortedWith(compareBy({ it.dayEpochDay }, { it.slot?.ordinal ?: Int.MAX_VALUE }))

        val datePending = datePendingGroups.map { (slot, items) ->
            CampusCalendarGroup(dayEpochDay = null, slot = slot, items = items.toList())
        }.sortedBy { it.slot?.ordinal ?: Int.MAX_VALUE }

        return CampusCalendarModel(known = known, datePending = datePending)
    }

    /** 按选中的快捷日 / 视图模式过滤出日历可见分组；浏览过滤不触发翻牌。 */
    fun filterByDay(
        model: CampusCalendarModel,
        dayEpochDay: Long?,
    ): CampusCalendarModel {
        return filterByRange(model, dayEpochDay?.let { it..it })
    }

    fun filterByRange(model: CampusCalendarModel, range: LongRange?): CampusCalendarModel {
        if (range == null) return model
        return model.copy(known = model.known.filter { it.dayEpochDay?.let(range::contains) == true })
    }
}
