package com.campuseats.campus

import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.normalizeName

/**
 * B12 · 多来源增量导入（spec 90、96–100、139–142，ADR-0023/0024）。
 *
 * 把多份公开清单（清单 / 商家 / 单品）汇聚到同一份预览：同一对象跨来源聚合，
 * 逐行保留各来源的作者、出处、理由、参考规则与采用版本；与本机商家库比对后给出
 * 差异分类，默认只勾选安全新增，覆盖受保护的个人资料必须主动选择。
 *
 * 本模块只做预览建模与选择规则；落库仍复用既有 `commitPublicPack`，
 * 个人备注、评价、价格、群绑定与授权在合并时不被覆盖。
 */

/** 本机受保护、导入合并时不得被来源资料覆盖的个人字段（spec 141）。 */
enum class ProtectedImportField {
    /** 私人备注 / 规则说明。 */
    NOTE,

    /** 个人评价 / 印象。 */
    RATING,

    /** 本机参考价。 */
    PRICE,

    /** 群绑定 / 渠道来源绑定。 */
    GROUP_BINDING,

    /** AI 托管 / 发送授权。 */
    AUTHORIZATION,
}

/** 预览行与本机对象的差异分类。 */
enum class ImportDiffKind {
    /** 本机无匹配，安全新增。 */
    ADD,

    /** 匹配到本机对象且无受保护冲突，补缺可直接采纳。 */
    FILL,

    /** 匹配到本机对象且存在受保护个人字段，覆盖须主动勾选，默认不选。 */
    OVERWRITE,

    /** 命中多个本机候选或身份不明确，待用户合并 / 独立保存 / 跳过。 */
    AMBIGUOUS,
}

/** 一份候选对象在某份公开清单中的出处与观点。 */
data class ImportSourceRef(
    val workId: String,
    val workName: String,
    val author: String,
    /** 该来源被采纳的清单版次（ADR-0024 / spec 139）。 */
    val contentVersion: Int,
    val entryId: String,
    val storeReason: String,
    val dishReason: String,
    val dish: RecommendedDish?,
)

/** 本机匹配信息：由本机商家库 / 已导入记录注入。 */
data class LocalImportMatch(
    /** 匹配到的本机商家 ID；null 表示本机无匹配。 */
    val localMerchantId: String?,
    /** 本机是否已导入过该对象（已导入记录命中）。 */
    val importedBefore: Boolean,
    /** 本机已存在的受保护个人字段；非空时覆盖需主动选择。 */
    val protectedFields: Set<ProtectedImportField> = emptySet(),
    /** 命中的本机候选数；大于 1 且未解析时视为歧义。 */
    val candidateCount: Int = 1,
) {
    val ambiguous: Boolean get() = candidateCount > 1
}

/**
 * 依据本机商家已存在的个人资料推导受保护字段。来源清单只补公开资料，
 * 备注、个人评价、本机参考价、群绑定与授权一旦在本机存在，即不被来源覆盖。
 */
fun protectedFieldsOf(
    hasNotes: Boolean,
    hasReview: Boolean,
    hasPrice: Boolean,
    hasGroupBinding: Boolean,
    hasAuthorization: Boolean,
): Set<ProtectedImportField> = buildSet {
    if (hasNotes) add(ProtectedImportField.NOTE)
    if (hasReview) add(ProtectedImportField.RATING)
    if (hasPrice) add(ProtectedImportField.PRICE)
    if (hasGroupBinding) add(ProtectedImportField.GROUP_BINDING)
    if (hasAuthorization) add(ProtectedImportField.AUTHORIZATION)
}

/** 统一预览中的一行：商家 / 场所 / 单品，可能来自多份来源。 */
data class MultiSourceImportRow(
    val key: String,
    val name: String,
    val entryKind: String,
    val dish: RecommendedDish?,
    val sources: List<ImportSourceRef>,
    val match: LocalImportMatch,
    val diff: ImportDiffKind,
) {
    /** 安全新增 / 补缺：可被默认勾选。 */
    val safeToAdd: Boolean
        get() = diff == ImportDiffKind.ADD || diff == ImportDiffKind.FILL

    /** 覆盖候选或歧义待核：必须用户主动选择，默认不勾选。 */
    val needsExplicitChoice: Boolean
        get() = diff == ImportDiffKind.OVERWRITE || diff == ImportDiffKind.AMBIGUOUS

    /** 该来源集合是否覆盖了某个本机受保护字段（不进入自动覆盖计划）。 */
    fun protectsField(field: ProtectedImportField): Boolean = field in match.protectedFields
}

/**
 * 多来源增量导入预览。
 *
 * @param rows 汇聚后的候选行；顺序按来源聚合后的名称稳定排序。
 */
data class MultiSourceImportPreview(
    val rows: List<MultiSourceImportRow>,
) {
    /** 按“只选未导入”过滤：已导入过的行不进入增量预览。 */
    fun visible(onlyNotImported: Boolean): List<MultiSourceImportRow> =
        if (onlyNotImported) rows.filterNot { it.match.importedBefore } else rows

    /**
     * 默认勾选集合：安全新增与补缺。覆盖候选、歧义待核不默认勾选（AC 1）。
     * 返回行 key 集合。
     */
    fun defaultSelected(): Set<String> =
        rows.filter { it.safeToAdd }.map { it.key }.toSet()

    /** 全选当前可见行：在现有勾选集合基础上并入可见行。 */
    fun selectAll(visible: List<MultiSourceImportRow>, current: Set<String>): Set<String> =
        current + visible.map { it.key }.toSet()

    /** 取消全选当前可见行：从现有勾选集合中移除可见行。 */
    fun clearAll(visible: List<MultiSourceImportRow>, current: Set<String>): Set<String> =
        current - visible.map { it.key }.toSet()

    /** 已勾选的安全新增 / 补缺行数与覆盖候选行数，供确认按钮汇总。 */
    fun selectedBreakdown(selected: Set<String>): SelectedBreakdown {
        val chosen = rows.filter { it.key in selected }
        return SelectedBreakdown(
            safeCount = chosen.count { it.safeToAdd },
            overwriteCount = chosen.count { it.needsExplicitChoice },
        )
    }

    /** 切换单行勾选：返回新的勾选集合（不可变更新）。 */
    fun toggle(selected: Set<String>, key: String): Set<String> =
        if (key in selected) selected - key else selected + key

    /** 行对应的全部来源出处，用于确认后按作品 + 条目范围逐来源落库。 */
    fun sourcePicks(selected: Set<String>): List<ImportSourceRef> =
        rows.filter { it.key in selected }.flatMap { it.sources }

    /**
     * 某个来源作品在本次勾选中的追更范围（spec 140）：只覆盖该作品下被勾选行对应的条目。
     * 该作品没有任何勾选条目时返回 null，避免把未选择的来源整份关注；
     * 部分勾选时收敛为所选条目，不扩大为整份清单。
     */
    fun followScopeFor(workId: String, selected: Set<String>): FollowScope? {
        val entryIds = rows.asSequence()
            .filter { it.key in selected }
            .flatMap { it.sources.asSequence() }
            .filter { it.workId == workId }
            .map { it.entryId }
            .distinct()
            .toList()
        if (entryIds.isEmpty()) return null
        return FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = entryIds)
    }
}

data class SelectedBreakdown(val safeCount: Int, val overwriteCount: Int)

/**
 * 汇聚多份公开清单到同一份预览。
 *
 * @param works 待导入的公开清单（已按学校 / 校区过滤）。
 * @param localMatch 按对象键注入的本机匹配；缺省视为本机无匹配、未导入。
 */
fun buildMultiSourcePreview(
    works: List<CatalogWork>,
    localMatch: Map<String, LocalImportMatch> = emptyMap(),
): MultiSourceImportPreview {
    val grouped = LinkedHashMap<String, MutableList<ImportSourceRef>>()
    val meta = LinkedHashMap<String, CatalogEntry>()
    for (work in works) {
        work.items.zip(work.merchants).forEach { (entry, merchant) ->
            val key = multiSourceObjectKey(work, entry)
            grouped.getOrPut(key) { mutableListOf() }.add(
                ImportSourceRef(
                    workId = work.id,
                    workName = work.name,
                    author = work.author,
                    contentVersion = work.contentVersion,
                    entryId = merchant.id,
                    storeReason = entry.ruleNote?.trim().orIfBlank(entry.publicIntro?.trim()),
                    dishReason = entry.recommendedDish?.reason?.trim().orEmpty(),
                    dish = entry.recommendedDish,
                ),
            )
            meta[key] = entry
        }
    }

    val rows = grouped.map { (key, sources) ->
        val entry = meta.getValue(key)
        val match = localMatch[key] ?: LocalImportMatch(null, false)
        val diff = classify(match)
        MultiSourceImportRow(
            key = key,
            name = entry.name,
            entryKind = entry.entryKind,
            dish = entry.recommendedDish,
            sources = sources.toList(),
            match = match,
            diff = diff,
        )
    }.sortedBy { it.name }

    return MultiSourceImportPreview(rows)
}

private fun classify(match: LocalImportMatch): ImportDiffKind = when {
    match.ambiguous -> ImportDiffKind.AMBIGUOUS
    match.localMerchantId == null -> ImportDiffKind.ADD
    match.protectedFields.isNotEmpty() -> ImportDiffKind.OVERWRITE
    else -> ImportDiffKind.FILL
}

/**
 * 与 [CatalogAggregation] 一致的对象键：场所按稳定 placeId；商家按规范化店名 +
 * 挂靠位置 + 供给形态；跨校区由作品所属学校 / 校区限定。缺稳定标识或店名时保持独立，
 * 不做文本归并。
 */
internal fun multiSourceObjectKey(work: CatalogWork, entry: CatalogEntry): String {
    val scope = "${normalizeName(work.school)}|${normalizeName(work.campus)}"
    if (entry.entryKind == ENTRY_KIND_PLACE) {
        val placeId = entry.placeId?.takeIf { it.isNotBlank() } ?: return "unique:${work.id}:${entry.id}"
        return "p:$scope|${normalizeName(placeId)}"
    }
    val name = normalizeName(entry.name).takeIf { it.isNotEmpty() } ?: return "unique:${work.id}:${entry.id}"
    return "m:$scope|$name|${normalizeName(entry.canteen.orEmpty())}|" +
        "${normalizeName(entry.stall.orEmpty())}|${normalizeName(entry.supplyMode)}"
}

private fun String?.orIfBlank(other: String?): String =
    if (this.isNullOrBlank()) other?.trim().orEmpty() else trim()
