package com.campuseats.ui.lists

import com.campuseats.campus.CampusDeliveryKey
import com.campuseats.campus.CampusDeliveryRule
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions
import com.campuseats.storage.backup.RulePackMerchant

/**
 * 长食单批量整理（C08 · #650）的纯逻辑。
 *
 * - 只改本机食单草稿：绝不发布、不改微信群绑定、不授予权限、不触碰本机商家库与本机实际取餐点选择；
 * - 筛选/搜索只改变“看到哪些行”，已选集合不会被静默清空；
 * - 任何写入都先算出 [BatchDiff]，由用户确认后才调用 [BatchOrganizeEngine.apply]。
 */
enum class BatchFilter(val code: String, val label: String) {
    MISSING_CONTACT("MISSING_CONTACT", "缺联系方式"),
    PENDING_UPDATE("PENDING_UPDATE", "待更新资料"),
}

/** 批量整理中的一行（一家商家）。 */
data class BatchRow(
    val id: String,
    val merchant: RulePackMerchant,
    val section: String?,
) {
    val name: String get() = merchant.name.ifBlank { "未命名商家" }
    val allPickupPoints: List<String>
        get() = (merchant.pickupPoints + merchant.campusDeliveryRules.flatMap { it.pickupPoints })
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** 没有任何一条有效联系方式。 */
    val missingContact: Boolean
        get() = merchant.contacts.none {
            it.wechatId.isNotBlank() || it.phone.isNotBlank() || it.joinInstructions.isNotBlank()
        }

    /** 待更新资料：没有分校区规则，或任一分校区规则缺截单说明/取餐点。 */
    val pendingUpdate: Boolean
        get() = merchant.campusDeliveryRules.isEmpty() ||
            merchant.campusDeliveryRules.any { it.cutoffText.isBlank() || it.pickupPoints.isEmpty() }

    fun matches(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return name.lowercase().contains(q) ||
            (section?.lowercase()?.contains(q) == true) ||
            allPickupPoints.any { it.lowercase().contains(q) }
    }
}

/** 批量操作。字段为 null 表示“不改这一项”。 */
sealed interface BatchOperation {
    /** [target] 为 null 表示移出章节（未分组）。 */
    data class MoveToSection(val target: String?) : BatchOperation

    /** 仅从本食单移除；真实本机商家保留。 */
    data object RemoveFromList : BatchOperation

    /**
     * 批量修改分校区配送资料。截单与取餐点只作用于 [campuses]；
     * [messageAccess] 是商家级微信消息建议（仅文字建议，不触碰群绑定），传空建议即清除。
     */
    data class EditDelivery(
        val campuses: List<CampusScopeTarget> = emptyList(),
        val cutoffText: String? = null,
        val pickupPoints: List<String>? = null,
        val messageAccess: MessageAccessAdvice? = null,
    ) : BatchOperation {
        val touchesCampusRules: Boolean get() = cutoffText != null || pickupPoints != null
        val isEmpty: Boolean get() = !touchesCampusRules && messageAccess == null
    }
}

data class BatchDiffLine(
    val merchantId: String,
    val merchantName: String,
    /** 校区名、"章节"、"本食单" 或 "微信消息建议"。 */
    val scope: String,
    val field: String,
    val before: String,
    val after: String,
)

data class BatchDiff(
    val lines: List<BatchDiffLine>,
    val selectedCount: Int,
) {
    val affectedMerchantIds: List<String> get() = lines.map { it.merchantId }.distinct()
    val affectedMerchantNames: List<String> get() = lines.map { it.merchantName }.distinct()
    val affectedCampuses: List<String>
        get() = lines.map { it.scope }.filter { it !in NON_CAMPUS_SCOPES }.distinct()
    val isEmpty: Boolean get() = lines.isEmpty()
}

private val NON_CAMPUS_SCOPES = setOf("章节", "本食单", "微信消息建议")

object BatchOrganizeEngine {
    const val EMPTY_LABEL = "（空）"
    const val UNSECTIONED = FoodListSections.UNSECTIONED_LABEL

    fun rows(draft: CampusListDraft): List<BatchRow> =
        FoodListSections.orderedEntries(draft).filterIsInstance<FoodListEntry.MerchantEntry>().map {
            BatchRow(it.localId, it.merchant, FoodListSections.sectionOf(draft, it.entryKey))
        }

    fun campusLabel(target: CampusScopeTarget): String =
        listOf(target.school.trim(), target.campus.trim()).filter { it.isNotEmpty() }.joinToString(" · ")

    /** 草稿内已出现的全部校区（规则 + 食单范围 + 食单主校区），用作批量编辑的候选。 */
    fun knownCampuses(draft: CampusListDraft): List<CampusScopeTarget> {
        val out = LinkedHashMap<CampusDeliveryKey, CampusScopeTarget>()
        fun add(school: String, campus: String) {
            if (campus.isBlank()) return
            out.putIfAbsent(CampusDeliveryKey.of(school, campus), CampusScopeTarget(school.trim(), campus.trim()))
        }
        add(draft.school, draft.campus)
        draft.scopeTargets.forEach { add(it.school, it.campus) }
        draft.merchants.values.forEach { m -> m.campusDeliveryRules.forEach { add(it.school, it.campus) } }
        return out.values.toList()
    }

    /** 校验批量操作；返回错误文案，null 表示可以预览。 */
    fun validate(draft: CampusListDraft, op: BatchOperation): String? = when (op) {
        is BatchOperation.MoveToSection -> {
            val t = op.target?.trim()?.takeIf { it.isNotEmpty() }
            if (t != null && t !in FoodListSections.normalizedSections(draft.sections)) "目标章节不存在：$t" else null
        }
        BatchOperation.RemoveFromList -> null
        is BatchOperation.EditDelivery -> when {
            op.isEmpty -> "请至少填写一项要修改的内容"
            op.touchesCampusRules && op.campuses.isEmpty() -> "请选择要修改的校区"
            (op.cutoffText?.trim()?.length ?: 0) > CampusDeliveryRule.MAX_CUTOFF_TEXT_LEN -> "截单说明过长"
            else -> null
        }
    }

    private fun cleanPoints(points: List<String>): List<String> =
        points.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun applyDelivery(m: RulePackMerchant, op: BatchOperation.EditDelivery): RulePackMerchant {
        var rules = m.campusDeliveryRules
        if (op.touchesCampusRules) {
            op.campuses.distinctBy { CampusDeliveryKey.of(it.school, it.campus) }.forEach { target ->
                val key = CampusDeliveryKey.of(target.school, target.campus)
                val old = rules.firstOrNull { it.key == key }
                val base = old ?: CampusDeliveryRule(school = target.school.trim(), campus = target.campus.trim())
                val next = base.copy(
                    cutoffText = op.cutoffText?.trim() ?: base.cutoffText,
                    pickupPoints = op.pickupPoints?.let(::cleanPoints) ?: base.pickupPoints,
                )
                if (next == old) return@forEach
                rules = if (old == null) rules + next else rules.map { if (it.key == key) next else it }
            }
        }
        val advice = op.messageAccess
        return m.copy(
            campusDeliveryRules = rules,
            messageAccess = if (advice != null) advice.normalized() else m.messageAccess,
        )
    }

    /** 对 [selectedIds]（全部已选，含被筛选隐藏的行）执行 [op]，返回新草稿；其余字段原样保留。 */
    fun apply(draft: CampusListDraft, selectedIds: Set<String>, op: BatchOperation): CampusListDraft {
        val ids = selectedIds.filter { it in draft.merchants }.toSet()
        if (ids.isEmpty()) return draft
        require(validate(draft, op) == null) { validate(draft, op) ?: "" }
        return when (op) {
            is BatchOperation.MoveToSection ->
                FoodListSections.batchMoveToSection(draft, ids.map { FoodListSections.merchantEntryKey(it) }.toSet(), op.target)
            BatchOperation.RemoveFromList -> draft.copy(
                merchants = draft.merchants - ids,
                entryIds = draft.entryIds - ids,
                sourceEntryIds = draft.sourceEntryIds - ids,
                merchantSections = draft.merchantSections - ids,
                entryOrder = draft.entryOrder.filterNot { it.startsWith(FoodListSections.MERCHANT_KEY_PREFIX) && it.removePrefix(FoodListSections.MERCHANT_KEY_PREFIX) in ids },
            )
            is BatchOperation.EditDelivery -> draft.copy(
                merchants = draft.merchants.mapValues { (id, m) -> if (id in ids) applyDelivery(m, op) else m },
            )
        }
    }

    private fun accessText(a: MessageAccessAdvice?): String {
        val n = a?.normalized() ?: return EMPTY_LABEL
        val opts = n.options.joinToString("、") { MessageAccessAdviceOptions.label(it) }
        return listOf(opts, n.note).filter { it.isNotBlank() }.joinToString("；")
    }

    private fun text(v: String) = v.trim().ifEmpty { EMPTY_LABEL }
    private fun points(v: List<String>) = v.joinToString("、").ifEmpty { EMPTY_LABEL }

    /** 变更前后对照；只列真正会变化的字段。 */
    fun diff(draft: CampusListDraft, selectedIds: Set<String>, op: BatchOperation): BatchDiff {
        val ids = draft.merchants.keys.filter { it in selectedIds }
        val after = if (ids.isEmpty() || validate(draft, op) != null) draft else apply(draft, selectedIds, op)
        val lines = mutableListOf<BatchDiffLine>()
        for (id in ids) {
            val before = draft.merchants.getValue(id)
            val name = before.name.ifBlank { "未命名商家" }
            val key = FoodListSections.merchantEntryKey(id)
            when (op) {
                is BatchOperation.MoveToSection -> {
                    val o = FoodListSections.sectionOf(draft, key)
                    val n = FoodListSections.sectionOf(after, key)
                    if (o != n) lines += BatchDiffLine(id, name, "章节", "所在章节", o ?: UNSECTIONED, n ?: UNSECTIONED)
                }
                BatchOperation.RemoveFromList ->
                    lines += BatchDiffLine(id, name, "本食单", "是否在本食单", "在本食单", "移出（本机商家保留）")
                is BatchOperation.EditDelivery -> {
                    val now = after.merchants[id] ?: before
                    if (op.touchesCampusRules) {
                        op.campuses.distinctBy { CampusDeliveryKey.of(it.school, it.campus) }.forEach { c ->
                            val k = CampusDeliveryKey.of(c.school, c.campus)
                            val o = before.campusDeliveryRules.firstOrNull { it.key == k }
                            val n = now.campusDeliveryRules.firstOrNull { it.key == k }
                            val label = campusLabel(c)
                            if (o == null && n != null) {
                                lines += BatchDiffLine(id, name, label, "配送规则", "无规则", "新增规则")
                            }
                            if (op.cutoffText != null && (o?.cutoffText ?: "") != (n?.cutoffText ?: "")) {
                                lines += BatchDiffLine(id, name, label, "截单说明", text(o?.cutoffText ?: ""), text(n?.cutoffText ?: ""))
                            }
                            val oldPoints = o?.pickupPoints.orEmpty()
                            val newPoints = n?.pickupPoints.orEmpty()
                            if (op.pickupPoints != null && oldPoints != newPoints) {
                                lines += BatchDiffLine(id, name, label, "取餐点", points(oldPoints), points(newPoints))
                            }
                        }
                    }
                    if (op.messageAccess != null && before.messageAccess?.normalized() != now.messageAccess) {
                        lines += BatchDiffLine(id, name, "微信消息建议", "消息建议", accessText(before.messageAccess), accessText(now.messageAccess))
                    }
                }
            }
        }
        return BatchDiff(lines, ids.size)
    }
}

/** 搜索 / 筛选 / 多选状态（不可变）。 */
data class BatchOrganizeState(
    val draft: CampusListDraft,
    val query: String = "",
    val filters: Set<BatchFilter> = emptySet(),
    val selectedIds: Set<String> = emptySet(),
) {
    val allRows: List<BatchRow> = BatchOrganizeEngine.rows(draft)

    val visibleRows: List<BatchRow> = allRows.filter { r ->
        r.matches(query) &&
            (BatchFilter.MISSING_CONTACT !in filters || r.missingContact) &&
            (BatchFilter.PENDING_UPDATE !in filters || r.pendingUpdate)
    }

    private val validIds: Set<String> = allRows.map { it.id }.toSet()
    val selected: Set<String> = selectedIds.filter { it in validIds }.toSet()
    val selectedCount: Int get() = selected.size
    val visibleSelectedCount: Int get() = visibleRows.count { it.id in selected }
    val hiddenSelectedCount: Int get() = selectedCount - visibleSelectedCount
    val allVisibleSelected: Boolean get() = visibleRows.isNotEmpty() && visibleSelectedCount == visibleRows.size
    val filterActive: Boolean get() = query.isNotBlank() || filters.isNotEmpty()

    /** 当前筛选范围说明。 */
    val scopeDescription: String
        get() {
            val parts = mutableListOf<String>()
            if (query.isNotBlank()) parts += "搜索「${query.trim()}」"
            parts += BatchFilter.values().filter { it in filters }.map { it.label }
            return if (parts.isEmpty()) "全部商家" else parts.joinToString(" · ")
        }

    /** 例：显示 12/25 家（搜索「三饭」）· 已选 8 家，其中 3 家在当前筛选之外。 */
    val summary: String
        get() = buildString {
            append("显示 ${visibleRows.size}/${allRows.size} 家（$scopeDescription）· 已选 $selectedCount 家")
            if (hiddenSelectedCount > 0) append("，其中 $hiddenSelectedCount 家在当前筛选之外")
        }

    fun withQuery(q: String) = copy(query = q)
    fun toggleFilter(f: BatchFilter) = copy(filters = if (f in filters) filters - f else filters + f)
    fun toggle(id: String) = copy(selectedIds = if (id in selected) selected - id else selected + id)
    fun selectAllVisible() = copy(selectedIds = selected + visibleRows.map { it.id })
    fun clearVisible() = copy(selectedIds = selected - visibleRows.map { it.id }.toSet())
    fun clearAll() = copy(selectedIds = emptySet())
    fun withDraft(next: CampusListDraft) = copy(draft = next, selectedIds = selected)
}
