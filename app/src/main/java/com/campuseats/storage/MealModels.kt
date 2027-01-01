package com.campuseats.storage

import com.campuseats.core.Money
import kotlinx.serialization.Serializable

/**
 * 一条用餐明细（#561 / #564）：名称必填；单品关联、规格、数量、本次实付与单品评价都可选。
 * 单品实付只记录用户明确填写的金额；整餐实付不向这里分摊，缺少时保持 null（未知），不用 0 代替。
 */
@Serializable
data class MealLine(
    val name: String,
    val menuItemId: String? = null,
    val variantName: String? = null,
    val consumeId: String? = null,
    val consumeValueCents: Long? = null,
    val quantity: Int = 1,
    val paidPriceCents: Long? = null,
    /** 保存时的单品所属商家快照，便于原单品改名/迁店后仍能读出历史来源。 */
    val merchantId: String? = null,
    val merchantNameSnapshot: String? = null,
    val stall: String? = null,
    val sentiment: MealSentiment? = null,
    val reviewNote: String? = null,
    val placeId: String? = null,
    /** 仅由本餐负责扣减的批次。先扣库存后记餐的引用仍仅使用 consumeId。 */
    val pantryBatchId: String? = null,
    val placeNameSnapshot: String? = null,
) {
    val paidPriceText: String get() = Money.formatYuan(paidPriceCents)

    companion object {
        fun fromLegacyName(name: String): MealLine = MealLine(name = name)
    }
}

/** 单品详情读取的历史用餐明细：只来自已关联该稳定单品 ID 的明细，不靠菜名匹配。 */
data class MenuItemMealHistoryEntry(
    val mealId: String,
    val eatenAtEpochMillis: Long?,
    val recordMerchantId: String?,
    val recordMerchantNameSnapshot: String?,
    val recordStall: String?,
    val line: MealLine,
)

/**
 * 本人单品短评 → 食单推荐理由候选（#564）。
 * 输出纯文本快照：选用后与原用餐记录脱钩，原记录修改或删除都不改变已复制文案。
 */
object MealItemReviewCopy {
    const val QUOTE_LABEL = "引用我的单品短评"

    fun candidates(entries: List<MenuItemMealHistoryEntry>): List<String> =
        entries.flatMap { entry ->
            buildList {
                entry.line.reviewNote?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                entry.line.sentiment?.let { add(defaultReason(it)) }
            }
        }.distinct()

    fun copyAsReason(source: String): String = source.trim()

    private fun defaultReason(sentiment: MealSentiment): String = when (sentiment) {
        MealSentiment.GOOD -> "我吃过这道，觉得不错。"
        MealSentiment.NEUTRAL -> "我吃过这道，整体中规中矩。"
        MealSentiment.BAD -> "我吃过这道，体验一般，点之前可以先参考。"
    }
}

/** 翻牌目标持久化值：用餐日（epoch day）与餐次分别保存，缺项由窗口解析回退。 */
data class StoredMealTarget(
    val epochDay: Long?,
    val slot: MealSlot?,
)

/** 解析后的翻牌目标；[wasOutOfRange] 表示恢复出的日期已不在七天窗口内，未静默改选。 */
data class ResolvedMealTarget(
    val epochDay: Long,
    val slot: MealSlot,
    val wasOutOfRange: Boolean,
)

/**
 * 翻牌目标的七天窗口解析与餐次门控（ADR-0022「选餐默认展示今天和明天，可查看未来七天」）。
 * 夜宵只有在常吃餐次中启用后才出现在目标选择里；已停用后回退到常吃餐次。
 */
object MealTargetWindow {
    const val WINDOW_DAYS = 7

    private val defaultUsual = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER)

    fun resolve(
        stored: StoredMealTarget?,
        usualSlots: Set<MealSlot>,
        today: Long,
    ): ResolvedMealTarget {
        val usual = usualSlots.ifEmpty { defaultUsual }
        val storedDay = stored?.epochDay
        val inWindow = storedDay != null && storedDay in today..today + WINDOW_DAYS - 1
        val day = if (inWindow) storedDay!! else today
        val slotAllowed: (MealSlot) -> Boolean = { slot ->
            slot in usual || (slot == MealSlot.LATE_NIGHT && MealSlot.LATE_NIGHT in usual)
        }
        // 回退默认沿用旧行为：常吃餐次含午餐时回到午餐，否则取排序最前的常吃餐次。
        val fallbackSlot = when {
            MealSlot.LUNCH in usual -> MealSlot.LUNCH
            else -> usual.minByOrNull { it.ordinal } ?: MealSlot.LUNCH
        }
        val slot = stored?.slot?.takeIf(slotAllowed) ?: fallbackSlot
        return ResolvedMealTarget(
            epochDay = day,
            slot = slot,
            wasOutOfRange = storedDay != null && !inWindow,
        )
    }

    fun availableSlots(usualSlots: Set<MealSlot>, activeSlot: MealSlot?): List<MealSlot> {
        val usual = usualSlots.ifEmpty { defaultUsual }
        val allowedActive = activeSlot?.takeIf {
            it in usual || (it == MealSlot.LATE_NIGHT && MealSlot.LATE_NIGHT in usual)
        }
        return (usual + listOfNotNull(allowedActive))
            .distinct()
            .filter { it != MealSlot.LATE_NIGHT || MealSlot.LATE_NIGHT in usual }
            .sortedBy { it.ordinal }
    }
}

/**
 * 外卖确认归属本人餐次后，默认翻牌的推进规则（B34）。
 *
 * 纯函数、零 Android 依赖；只在订单被确认属于本人餐时由上层调用。
 * - 无当前目标（null）：不推进，回到今天的第一个常吃餐次；
 * - 有当前餐次：在常吃餐次内向后挪一档；已是今天最后一餐时翻到明天第一餐；
 * - 用户仍可通过既有目标选择器手动切回，推进只改默认目标，不锁死。
 */
object MealTargetAdvancer {

    fun advance(
        current: StoredMealTarget?,
        usualSlots: Set<MealSlot>,
        today: Long,
    ): ResolvedMealTarget {
        val usual = usualSlots
            .ifEmpty { setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER) }
            .sortedBy { it.ordinal }
        val currentSlot = current?.slot
        if (currentSlot == null) {
            return ResolvedMealTarget(epochDay = today, slot = usual.first(), wasOutOfRange = false)
        }
        val index = usual.indexOf(currentSlot)
        if (index < 0) {
            return ResolvedMealTarget(epochDay = today, slot = usual.first(), wasOutOfRange = false)
        }
        if (index + 1 < usual.size) {
            val next = usual[index + 1]
            return ResolvedMealTarget(
                epochDay = current.epochDay ?: today,
                slot = next,
                wasOutOfRange = false,
            )
        }
        return ResolvedMealTarget(
            epochDay = (current.epochDay ?: today) + 1,
            slot = usual.first(),
            wasOutOfRange = false,
        )
    }
}

/**
 * 三档体感（GLOSSARY.md「用餐记录」）：先录价格后可留空，餐后再补录。
 */
@Serializable
enum class MealSentiment(val displayName: String) {
    GOOD("好评"),
    NEUTRAL("一般"),
    BAD("踩雷"),
}

/**
 * 六档餐段（GLOSSARY.md「餐段」）：与具体用餐时间解耦，可留空；
 * 不记具体时间时仍可保留餐段语义。
 */
enum class MealSlot(val displayName: String) {
    BREAKFAST("早餐"),
    BRUNCH("早午餐"),
    LUNCH("午餐"),
    SNACK("加餐"),
    DINNER("晚餐"),
    LATE_NIGHT("夜宵"),
    ;

    companion object {
        /** 按一天中的小时自动预选餐段；无法归类时返回 null（由用户手动选择或留空）。 */
        fun slotForHour(hour: Int): MealSlot? = when (hour) {
            in 21..23, in 0..4 -> LATE_NIGHT
            in 5..9 -> BREAKFAST
            in 10..11 -> BRUNCH
            in 12..13 -> LUNCH
            in 14..16 -> SNACK
            in 17..20 -> DINNER
            else -> null
        }

        /** 备份 / 旧数据回退：未知枚举值返回 null，不抛异常。 */
        fun fromRaw(raw: String?): MealSlot? =
            raw?.let { runCatching { valueOf(it) }.getOrNull() }
    }
}

/**
 * 用餐记录 — 单次吃过或下单打卡（GLOSSARY.md）。
 * 可绑定某个**商家**，也可暂不绑定成为**未归属餐**：此时商家线索只保留一段
 * [merchantNameSnapshot] 纯文本快照，不建商家、不参与商家匹配。
 * 用餐时间可选：留空表示「不记时间」，餐段仍可单独保留。
 */
data class MealRecord(
    val id: String,
    val merchantId: String?,
    val channelEntryId: String?,
    val eatenAtEpochMillis: Long?,
    val mealSlot: MealSlot?,
    val itemNames: List<String>,
    val paidPriceCents: Long?,
    val couponNote: String?,
    val sentiment: MealSentiment?,
    val reviewNote: String?,
    val photoPaths: List<String>,
    val excludeFromTasteProfile: Boolean = false,
    /**
     * 未归属餐的商家名纯文本快照：仅用于回显与补绑建议，不反查商家表、不建商家。
     * 已绑定商家的记录该字段为 null（商家名取自身份关联的商家）。
     */
    val merchantNameSnapshot: String? = null,
    /** 可选挂靠的场所 ID（食堂或档口，ADR-0029）；只记食堂餐次时可直接引用食堂场所，不创建虚拟商家。 */
    val placeId: String? = null,
    /** 本餐所在具名档口（如 泰岛蛋）；可空，为空时沿用商家档案上的档口。 */
    val stall: String? = null,
    /** 多单品明细（#561 / #564）；旧记录为空，展示时回退到 [itemNames]，不补造关联或金额。 */
    val items: List<MealLine> = emptyList(),
    val gifted: Boolean = false,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    val paidPriceText: String get() = Money.formatYuan(paidPriceCents)

    /** 可读明细：新记录优先逐条明细；旧记录只把菜名列表转成无名牌明细。 */
    val displayLines: List<MealLine>
        get() = if (items.isNotEmpty()) items else itemNames.map(MealLine::fromLegacyName)

    /** 是否已绑定商家；未归属餐不进入口味画像、商家统计与复购建议。 */
    val isAssigned: Boolean get() = merchantId != null
    internal fun sourceOf(line: MealLine) = line.merchantId ?: merchantId.takeIf {
        line.merchantNameSnapshot == null && line.pantryBatchId == null && line.consumeId == null &&
            (line.placeId == null || line.placeId == placeId)
    }

    val sourceIds: Set<String> get() = if (items.isEmpty()) setOfNotNull(merchantId)
        else items.mapNotNull(::sourceOf).toSet()

    fun sourceText(names: Map<String, String>): String? =
        sourceIds.mapNotNull { id -> items.firstOrNull { it.merchantId == id }?.merchantNameSnapshot ?: names[id] }
            .joinToString("、").ifBlank { merchantNameSnapshot }

    val lineDifferenceCents: Long? get() {
        val total = paidPriceCents ?: return null
        val fresh = items.filter { it.consumeId == null || it.paidPriceCents != null }
        if (fresh.isEmpty() || fresh.any { it.paidPriceCents == null }) return null
        return total - fresh.sumOf { requireNotNull(it.paidPriceCents) }
    }

    /** 仅供按店查询，不能拿来编辑或汇总整餐实付。 */
    fun merchantVisits(): List<MealRecord> {
        if (items.isEmpty()) return listOf(this)
        val groups = items.groupBy(::sourceOf)
        if (groups.keys == setOf(merchantId)) return listOf(this)
        return groups.mapNotNull { (id, entries) ->
            if (id == null) return@mapNotNull null
            val known = entries.mapNotNull { it.paidPriceCents }
            copy(merchantId = id, merchantNameSnapshot = entries.firstNotNullOfOrNull { it.merchantNameSnapshot },
                items = entries, itemNames = entries.map { it.name }.distinct(),
                paidPriceCents = known.takeIf { it.isNotEmpty() }?.sum(),
                sentiment = null, reviewNote = null, couponNote = null, channelEntryId = null,
                placeId = entries.mapNotNull { it.placeId }.distinct().singleOrNull(),
                stall = entries.mapNotNull { it.stall }.distinct().singleOrNull())
        }.ifEmpty { listOf(copy(merchantId = null)) }
    }
}

data class MealRecordDraft(
    val id: String? = null,
    val merchantId: String? = null,
    val channelEntryId: String? = null,
    val eatenAtEpochMillis: Long? = null,
    val mealSlot: MealSlot? = null,
    val itemNames: List<String> = emptyList(),
    val paidPriceCents: Long? = null,
    val couponNote: String? = null,
    val sentiment: MealSentiment? = null,
    val reviewNote: String? = null,
    val photoPaths: List<String> = emptyList(),
    val excludeFromTasteProfile: Boolean = false,
    /** 未归属餐的商家名纯文本快照，语义同 [MealRecord.merchantNameSnapshot]。 */
    val merchantNameSnapshot: String? = null,
    /** 可选挂靠的场所 ID；可空。 */
    val placeId: String? = null,
    /** 本餐所在具名档口（如 泰岛蛋）；可空。 */
    val stall: String? = null,
    /** 从截屏记一餐时带入的源截图内容 URI；仅在编辑器内暂存，保存时按需压缩，不落库。 */
    val sourcePhotoUri: String? = null,
    /** 多单品明细；留空时仓库沿用 [itemNames] 作为旧式纯菜名记录，不补造关联/价格/短评。 */
    val items: List<MealLine> = emptyList(),
    val gifted: Boolean = false,
    val submissionId: String? = null,
)

/** 只保留已绑定商家的记录；未归属餐不进入画像、统计与推荐召回。 */
fun List<MealRecord>.assignedOnly(): List<MealRecord> = flatMap { it.merchantVisits() }.filter { it.isAssigned }

/**
 * 商家详情页自动汇总：好评/踩雷品名、历史参考价与最近一餐体感。
 */
data class MealInsights(
    val merchantId: String,
    val likedItems: List<String>,
    val dislikedItems: List<String>,
    val referencePriceCents: Long?,
    val lastEatenAtEpochMillis: Long?,
    val totalRecords: Int,
    val latestSentiment: MealSentiment?,
    /** 其中有明确实付金额的记录数；未知金额保持为空，不计入覆盖。 */
    val pricedRecordCount: Int = 0,
) {
    val referencePriceText: String get() = Money.formatYuan(referencePriceCents)

    /** 参考价覆盖说明：标出按几条有价记录汇总；无有价记录时给出明确空态。 */
    val referencePriceCoverageText: String
        get() = if (pricedRecordCount > 0) "按 $pricedRecordCount 条有价记录" else "暂无有价记录"

    companion object {
        const val MAX_PHOTOS = 3

        fun from(merchantId: String, records: List<MealRecord>): MealInsights {
            val ordered = records.orderedTimedThenUntimed()
            val liked = LinkedHashSet<String>()
            val disliked = LinkedHashSet<String>()
            ordered.forEach { record ->
                when (record.sentiment) {
                    MealSentiment.GOOD -> liked.addAll(record.itemNames)
                    MealSentiment.BAD -> disliked.addAll(record.itemNames)
                    else -> Unit
                }
            }
            // 同一品名既被好评又被踩雷时，以最近一次的体感为准。
            ordered.forEach { record ->
                if (record.sentiment == MealSentiment.BAD) liked.removeAll(record.itemNames.toSet())
                if (record.sentiment == MealSentiment.GOOD) disliked.removeAll(record.itemNames.toSet())
            }
            return MealInsights(
                merchantId = merchantId,
                likedItems = liked.toList(),
                dislikedItems = disliked.toList(),
                referencePriceCents = ordered.firstOrNull { it.paidPriceCents != null }?.paidPriceCents,
                lastEatenAtEpochMillis = records.mapNotNull { it.eatenAtEpochMillis }.maxOrNull(),
                totalRecords = records.size,
                latestSentiment = ordered.firstOrNull()?.sentiment,
                pricedRecordCount = records.count { it.paidPriceCents != null },
            )
        }
    }
}

/**
 * 保存用餐记录后的非侵入式印象流转建议：只建议、绝不静默修改商家印象。
 */
data class StanceSuggestion(
    val merchantId: String,
    val suggestedStance: MerchantStance,
    val reason: String,
    val sourceRecordId: String,
) {
    companion object {
        fun from(merchantStance: MerchantStance, latest: MealRecord?): StanceSuggestion? {
            if (latest == null || !latest.isAssigned) return null
            return when (latest.sentiment) {
                MealSentiment.GOOD -> if (merchantStance == MerchantStance.FAVORITE) null else StanceSuggestion(
                    merchantId = latest.merchantId!!,
                    suggestedStance = MerchantStance.FAVORITE,
                    reason = "最近一餐给了好评，要把这家流转为收藏吗？",
                    sourceRecordId = latest.id,
                )
                MealSentiment.BAD -> if (merchantStance == MerchantStance.AVOID) null else StanceSuggestion(
                    merchantId = latest.merchantId!!,
                    suggestedStance = MerchantStance.AVOID,
                    reason = "最近一餐踩雷了，要把这家流转为避雷吗？",
                    sourceRecordId = latest.id,
                )
                else -> null
            }
        }
    }
}

/**
 * 用餐记录统一排序：记了时间的按用餐时间倒序在前，不记时间的按录入时间倒序补在后。
 */
fun List<MealRecord>.orderedTimedThenUntimed(): List<MealRecord> {
    val timed = filter { it.eatenAtEpochMillis != null }
        .sortedByDescending { it.eatenAtEpochMillis ?: 0L }
    val untimed = filter { it.eatenAtEpochMillis == null }
        .sortedByDescending { it.createdAtEpochMillis }
    return timed + untimed
}
