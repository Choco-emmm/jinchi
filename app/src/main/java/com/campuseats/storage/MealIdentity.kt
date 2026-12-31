package com.campuseats.storage

import java.time.Instant
import java.time.ZoneId

/**
 * 校园团餐用餐段：早餐 / 午餐 / 晚餐。与用餐记录的六档餐段解耦，
 * null 表示归属含糊，保留待人工核实，不静默猜测。
 */
enum class CampusMealSlot(val displayName: String) {
    BREAKFAST("早餐"),
    LUNCH("午餐"),
    DINNER("晚餐"),
    ;

    companion object {
        /** 旧库 / 旧备份缺字段或枚举名非法时回退 null，不强行归场。 */
        fun fromName(name: String?): CampusMealSlot? = entries.firstOrNull { it.name == name }
    }
}

/**
 * 活动接受预订状态：与「开团处置」（用户个人行动决定）正交，互不覆盖。
 * - [ACCEPTING] 明确正在接单；截单时刻可以留空，界面以群通知口径展示。
 * - [CLOSED] 已停接 / 满员，不再接单。
 * - [UNKNOWN] 归属含糊的历史活动或尚未核实状态，保留可人工补充。
 */
enum class BookingState(val displayName: String) {
    ACCEPTING("正在接单"),
    CLOSED("已停接"),
    UNKNOWN("状态待核实"),
    /** 开团意图存疑。保留原时刻供核对，不随开订时间自动转正。 */
    UNCERTAIN_INTENT("待核实"),
    ;

    companion object {
        /** 旧库 / 旧备份缺字段或枚举名非法时回退 [UNKNOWN]（含糊保留），不默认成正在接单。 */
        fun fromName(name: String?): BookingState = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

/**
 * 场次归属推演：按实际用餐日归场，而不是通知日 + 13:00 分界。
 * 取餐时刻优先，其次截单时刻，最后开团时刻——前晚开订次日午餐时，
 * 开团时刻落在前一晚，仍按次日取餐 / 截单时刻记到次日午餐。
 */
object MealIdentity {

    /**
     * 去重 / 范围归场的**临时**用餐日锚点：优先取餐时间，其次截单时间，最后开团时间。
     * 仅用于同商家同场比对，不代表已确认的用餐日；持久化的已确认用餐日见 [confirmedMealDateEpochDay]。
     */
    fun mealDateEpochDay(
        openAt: Long?,
        cutoffAt: Long?,
        pickupAt: Long?,
        zone: ZoneId,
    ): Long? {
        val anchor = pickupAt ?: cutoffAt ?: openAt ?: return null
        return Instant.ofEpochMilli(anchor).atZone(zone).toLocalDate().toEpochDay()
    }

    /**
     * 已确认用餐日（ADR-0021 / B18）：**只有取餐时刻可以锚定用餐日**；
     * 只有截单 / 开团时刻时不把该时刻日期当成已确认用餐日，留空进「日期待定」分组。
     */
    fun confirmedMealDateEpochDay(pickupAt: Long?, zone: ZoneId): Long? {
        val anchor = pickupAt ?: return null
        return Instant.ofEpochMilli(anchor).atZone(zone).toLocalDate().toEpochDay()
    }

    /**
     * 餐段归属优先级（B18）：人工指定 > 原文明示（群消息文本解析出的餐段）> 时刻推断。
     * 任一层级为空时向下回退，全部为空返回 null（餐段待定）。
     */
    fun resolveMealSlot(
        manual: CampusMealSlot?,
        declared: CampusMealSlot?,
        inferred: CampusMealSlot?,
    ): CampusMealSlot? = manual ?: declared ?: inferred

    /**
     * 用餐日归属优先级（B18）：人工指定 > 已落盘沿用 > 取餐时刻锚定；
     * 截单 / 开团时刻不参与已确认用餐日的补造。
     */
    fun resolveMealDate(
        manual: Long?,
        existing: Long?,
        pickupAt: Long?,
        zone: ZoneId,
    ): Long? = manual ?: existing ?: confirmedMealDateEpochDay(pickupAt, zone)

    /** 只有取餐时刻能独立推断餐段。保留原调用签名，避免旧调用方混淆时间字段。 */
    @Suppress("UNUSED_PARAMETER")
    fun mealSlot(openAt: Long?, cutoffAt: Long?, pickupAt: Long?, zone: ZoneId): CampusMealSlot? =
        pickupAt?.let { pickupSlot(Instant.ofEpochMilli(it).atZone(zone).toLocalTime().toSecondOfDay() / 60) }

    fun pickupSlot(minute: Int?): CampusMealSlot? = when (minute) {
        in 360..599 -> CampusMealSlot.BREAKFAST
        in 600..899 -> CampusMealSlot.LUNCH
        in 900..1439 -> CampusMealSlot.DINNER
        else -> null
    }

    private val mealNames = Regex("早餐|早饭|午餐|午饭|中午团|下午团|下午餐|下午配送|(?:今|明)晚(?=继续团|开团|配送|取餐)|晚餐|晚饭|晚团")

    /**
     * 保质期 / 食用建议里的餐段词或日期不是开团场次证据，例如「面包可以常温放到周二早餐吃」、
     * 「可以放到周一、周二当早餐」或「草莓面包只能到周一」。
     * 保留其它正文，仅抹掉这类消费/保质建议片段；绝不匹配「截止到 / 截单到 / 送到 / 下单到 / 开团到」。
     */
    private val consumptionAdvice = Regex(
        """(?:(?:可以|只能|能|可)?(?:常温|冷藏|冷冻)?(?:放到|放至|留到|保存到|保存至|存放到|存放至|保质期到|保质期至)|只能到)\s*(?:(?:下|本)?(?:周|星期)[一二三四五六日天]|\d{1,2}\s*[月./-]\s*\d{1,2}\s*[日号]?|今天|今日|明天|明日|后天)(?:\s*[、,，和及/]\s*(?:(?:下|本)?(?:周|星期)[一二三四五六日天]|\d{1,2}\s*[月./-]\s*\d{1,2}\s*[日号]?|今天|今日|明天|明日|后天))*(?:\s*(?:当|当作|作为)?\s*(?:早餐|早饭|午餐|午饭|晚餐|晚饭)(?:[^，,。！？!?\n]{0,3}?吃)?)?|(?:当|当作|作为)[^，,。！？!?\n]{0,12}?(?:早餐|早饭|午餐|午饭|晚餐|晚饭)(?:[^，,。！？!?\n]{0,3}?吃)?|(?:放到|放在|留到|留着|留|常温|冷藏|冷冻|保存|存放)[^，,。！？!?\n]{0,12}?(?:早餐|早饭|午餐|午饭|晚餐|晚饭)(?:[^，,。！？!?\n]{0,3}?吃|[哦呢呀啊啦哈吧～~]*?(?![\p{L}\p{N}]))""",
    )

    internal fun stripConsumptionAdvice(text: String): String = consumptionAdvice.replace(text, " ")

    fun declaredMeal(text: String): CampusMealSlot? = declaredMeals(text).singleOrNull()

    internal fun declaredMeals(text: String): Set<CampusMealSlot> = mealNames.findAll(stripConsumptionAdvice(text)).map {
        when (it.value) {
            "早餐", "早饭" -> CampusMealSlot.BREAKFAST
            "午餐", "午饭", "中午团" -> CampusMealSlot.LUNCH
            else -> CampusMealSlot.DINNER
        }
    }.toSet()

}

/**
 * 校园团餐异常时刻硬拦截口径（GLOSSARY.md「开团活动」）：
 * 原文未明示凌晨 / 半夜语境时，00:00–05:59 的早段时刻、午餐取餐晚于 15:00、
 * 晚餐取餐早于 12:00 一律视为倒挂异常，解析 / 历史沿用 / 补全器都不得产出或回填。
 */
object MealSlotTimeGuard {
    /** 凌晨防呆上界：00:00–05:59。 */
    const val DAWN_END_MINUTE = 6 * 60

    /** 午餐取餐允许的最晚时刻边界：晚于 15:00 视为倒挂。 */
    const val LUNCH_PICKUP_LATE_MINUTE = 15 * 60

    /** 晚餐取餐允许的最早时刻边界：早于 12:00 视为倒挂。 */
    const val DINNER_PICKUP_EARLY_MINUTE = 12 * 60

    fun isDawn(minuteOfDay: Int): Boolean = minuteOfDay in 0 until DAWN_END_MINUTE

    /** 取餐时刻与餐段倒挂：午餐过晚 / 晚餐过早。 */
    fun isPickupInverted(slot: CampusMealSlot?, minuteOfDay: Int): Boolean = when (slot) {
        CampusMealSlot.BREAKFAST -> minuteOfDay !in 300..660
        CampusMealSlot.LUNCH -> minuteOfDay !in 540..LUNCH_PICKUP_LATE_MINUTE
        CampusMealSlot.DINNER -> minuteOfDay !in DINNER_PICKUP_EARLY_MINUTE..1439
        null -> false
    }

    /** 取餐时刻是否属于应硬拦截的异常时刻（凌晨或跨餐段倒挂）。 */
    fun isRejectedPickup(slot: CampusMealSlot?, minuteOfDay: Int): Boolean =
        (slot == null && isDawn(minuteOfDay)) || isPickupInverted(slot, minuteOfDay)
}
