package com.campuseats.ui.lists

import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.SavedHomeLocation
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.displayTitle
import java.util.UUID

/** 我的食单条目状态标签（仅在需要区分时显示）。 */
enum class MyFoodListStatus(val label: String) {
    PRIVATE("私人"),
    UNSUBMITTED_CHANGES("未提交修改"),
    REMOVED("已下架"),
    NEEDS_CHANGES("需要修改"),
    PUBLISHED("已发布"),
}

/** 统一后的单行食单视图模型：同一作品与本机修订草稿合并为一条。 */
data class MyFoodListItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val status: MyFoodListStatus,
    val statusNote: String? = null,
    val actionLabel: String,
    val draft: CampusListDraft? = null,
    val work: AuthorWork? = null,
    val sourceWork: CatalogWork? = null,
    val searchText: String = "",
) {
    val hasSourceUpdate: Boolean
        get() = draft?.sourceWorkId != null &&
            sourceWork != null &&
            sourceWork.contentVersion > draft.sourceVersion
}

/** 生成离线私人食单草稿（无需登录，保存不会发布）。 */
fun newPrivateDraft(
    name: String,
    owner: String? = null,
    location: SavedHomeLocation = SavedHomeLocation.Unset,
): CampusListDraft = CampusListDraft(
    id = UUID.randomUUID().toString(),
    name = name.trim(),
    author = "",
    note = "",
    merchants = emptyMap(),
    owner = owner,
).let { draft ->
    when (location) {
        is SavedHomeLocation.Campus -> draft.copy(
            school = location.selection.school,
            campus = location.selection.campus.orEmpty(),
        )
        is SavedHomeLocation.Region -> draft.copy(scopeKind = SCOPE_REGION, region = location.region)
        SavedHomeLocation.Anywhere -> draft.copy(scopeKind = SCOPE_ANYWHERE)
        SavedHomeLocation.Unset -> draft
    }
}

internal suspend fun CampusListDraftStore.createPrivate(
    name: String,
    now: Long,
    owner: String?,
    location: SavedHomeLocation,
): CampusListDraft {
    val draft = newPrivateDraft(name, owner, location).copy(
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )
    save(draft)
    return draft
}

/**
 * 是否属于右上角草稿箱收纳的「发布修订草稿」：仅限已经挂到线上作品下的未完稿修订或历史版本恢复稿。
 * 用户自己新建、还没打算发布的私人食单不属于这里，应留在「我创建的」主列表里可直接查看和继续编辑。
 */
fun MyFoodListItem.isPublishingDraftItem(): Boolean =
    work == null && (status == MyFoodListStatus.UNSUBMITTED_CHANGES || draft?.restoredFromVersion != null)

/**
 * 将作者云端作品与本机草稿按 `workId` 合并为单行列表。
 *
 * - 同一份已发布作品若存在本机修订草稿，只输出一条合并项，不重复展示。
 * - 同名但不同 `id` 的作品或草稿各自保留，不会误合并。
 * - 历史恢复稿独立显示；带下架来源的作品保留管理入口。
 */
fun mergeMyFoodLists(
    drafts: List<CampusListDraft>,
    works: List<AuthorWork>,
    ownerId: String?,
    catalogWorks: List<CatalogWork> = emptyList(),
): List<MyFoodListItem> {
    val visibleDrafts = drafts.filter { it.owner == null || it.owner == ownerId }
    val visibleWorks = works.filter { it.status != "removed" || it.removedBy != null }
    val catalogById = catalogWorks.associateBy { it.id }

    val draftsByWorkId = visibleDrafts
        .filter { !it.workId.isNullOrBlank() }
        .groupBy { it.workId!! }

    val matchedWorkIds = mutableSetOf<String>()
    val mergedItems = mutableListOf<MyFoodListItem>()

    for (work in visibleWorks) {
        matchedWorkIds += work.id
        val localDraft = draftsByWorkId[work.id]?.firstOrNull { it.restoredFromVersion == null }
        val status = when {
            work.removedBy != null || work.status == "removed" -> MyFoodListStatus.REMOVED
            work.status == "returned" -> MyFoodListStatus.NEEDS_CHANGES
            localDraft != null -> MyFoodListStatus.UNSUBMITTED_CHANGES
            else -> MyFoodListStatus.PUBLISHED
        }
        val statusNote = when (status) {
            MyFoodListStatus.REMOVED -> if (work.removedBy == "admin_takedown") {
                "管理员已下架 · " + work.removalReason.ifBlank { work.reason.ifBlank { "如需恢复请联系管理员" } }
            } else "已自行下架，可随时重新发布"
            MyFoodListStatus.NEEDS_CHANGES ->
                work.reason.trim().ifEmpty { "修改后可直接发布" }
            MyFoodListStatus.UNSUBMITTED_CHANGES ->
                if (localDraft != null && localDraft.baseVersion > 0 && localDraft.baseVersion < work.contentVersion) {
                    "草稿基于第 ${localDraft.baseVersion} 版，线上已到第 ${work.contentVersion} 版"
                } else "已发布第 ${work.contentVersion} 版"
            MyFoodListStatus.PUBLISHED ->
                "第 ${work.contentVersion} 版"
            MyFoodListStatus.PRIVATE -> null
        }
        val actionLabel = when (status) {
            MyFoodListStatus.NEEDS_CHANGES -> "修改退回稿"
            MyFoodListStatus.UNSUBMITTED_CHANGES -> "继续编辑"
            MyFoodListStatus.REMOVED -> "查看食单"
            MyFoodListStatus.PUBLISHED -> "编辑食单"
            MyFoodListStatus.PRIVATE -> "继续编辑"
        }
        val title = localDraft?.displayTitle()
            ?: work.content.name.trim().ifEmpty {
                work.content.merchants.firstNotNullOfOrNull { it.name.trim().ifEmpty { null } }
                    ?: work.content.recommendations.firstNotNullOfOrNull { it.name.trim().ifEmpty { null } }
                    ?: "未命名食单"
            }
        val merchantCount = localDraft?.merchants?.size ?: work.content.merchants.size
        val recCount = localDraft?.recommendations?.size ?: work.content.recommendations.size
        val subtitle = buildSubtitle(
            merchantCount = merchantCount,
            recommendationCount = recCount,
            school = localDraft?.school?.ifBlank { null } ?: work.content.school.ifBlank { null },
            campus = localDraft?.campus?.ifBlank { null } ?: work.content.campus.ifBlank { null },
        )
        val sourceWork = localDraft?.sourceWorkId?.let { catalogById[it] }
        mergedItems += MyFoodListItem(
            key = "work:${work.id}",
            title = title,
            subtitle = subtitle,
            status = status,
            statusNote = statusNote,
            actionLabel = actionLabel,
            draft = localDraft,
            work = work,
            sourceWork = sourceWork,
            searchText = buildSearchText(title, subtitle, localDraft, work),
        )
    }

    for (draft in visibleDrafts) {
        val workId = draft.workId
        if (draft.restoredFromVersion == null && !workId.isNullOrBlank() && workId in matchedWorkIds) continue
        val isUnsubmittedRevision = !workId.isNullOrBlank() && draft.baseVersion > 0
        val status = if (isUnsubmittedRevision) {
            MyFoodListStatus.UNSUBMITTED_CHANGES
        } else {
            MyFoodListStatus.PRIVATE
        }
        val title = draft.displayTitle()
        val subtitle = buildSubtitle(
            merchantCount = draft.merchants.size,
            recommendationCount = draft.recommendations.size,
            school = draft.school.ifBlank { null },
            campus = draft.campus.ifBlank { null },
        )
        val sourceWork = draft.sourceWorkId?.let { catalogById[it] }
        val statusNote = when {
            draft.restoredFromVersion != null -> "来自第 ${draft.restoredFromVersion} 版 · 待核对修订草稿"
            isUnsubmittedRevision -> "基于第 ${draft.baseVersion} 版的本机修订"
            draft.isDerivedCopy -> buildList {
                add("私人副本")
                draft.sourceName?.takeIf { it.isNotBlank() && it != title }?.let { add("《$it》") }
                if (draft.sourceVersion > 0) add("原作第 ${draft.sourceVersion} 版")
                if (sourceWork != null && draft.sourceVersion > 0 && sourceWork.contentVersion > draft.sourceVersion) {
                    add("已更新至第 ${sourceWork.contentVersion} 版")
                }
            }.joinToString(" · ")
            else -> null
        }
        mergedItems += MyFoodListItem(
            key = "draft:${draft.id}",
            title = title,
            subtitle = subtitle,
            status = status,
            statusNote = statusNote,
            actionLabel = "继续编辑",
            draft = draft,
            work = null,
            sourceWork = sourceWork,
            searchText = buildSearchText(title, subtitle, draft, null),
        )
    }

    val counts = mergedItems.groupingBy { it.title }.eachCount()
    return mergedItems.map { item ->
        if (item.statusNote == null && counts.getValue(item.title) > 1) {
            item.copy(statusNote = "本机草稿")
        } else item
    }
}

/** 根据搜索关键词过滤食单条目。 */
fun filterMyFoodLists(items: List<MyFoodListItem>, query: String): List<MyFoodListItem> {
    val trimmed = query.trim().lowercase()
    if (trimmed.isEmpty()) return items
    return items.filter { it.searchText.contains(trimmed) }
}

private fun buildSubtitle(
    merchantCount: Int,
    recommendationCount: Int,
    school: String?,
    campus: String?,
): String {
    val counts = buildList {
        if (merchantCount > 0) add("${merchantCount} 家商家")
        if (recommendationCount > 0) add("${recommendationCount} 个推荐")
        if (isEmpty()) add("暂无条目")
    }.joinToString(" · ")
    val location = listOfNotNull(school?.trim()?.ifEmpty { null }, campus?.trim()?.ifEmpty { null })
        .joinToString(" ")
    return if (location.isNotEmpty()) "$counts · $location" else counts
}

private fun buildSearchText(
    title: String,
    subtitle: String,
    draft: CampusListDraft?,
    work: AuthorWork?,
): String = buildList {
    add(title)
    add(subtitle)
    draft?.let {
        add(it.author)
        add(it.note)
        add(it.school)
        add(it.campus)
        it.merchants.values.forEach { m -> add(m.name) }
        it.recommendations.forEach { r -> add(r.name) }
    }
    work?.let {
        add(it.content.author)
        add(it.content.note)
        add(it.content.school)
        add(it.content.campus)
        it.content.merchants.forEach { m -> add(m.name) }
        it.content.recommendations.forEach { r -> add(r.name) }
    }
}.joinToString(" ").lowercase()
