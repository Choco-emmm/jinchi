package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 同一收藏并发加入时，只有首次写入计数。草稿内容的变更仍由 Store 在锁内完成。
private val favoriteAdditionLock = Mutex()

/**
 * 返回本次实际新增条目的私人食单 ID。已有食单按 ID 去重，新建食单允许同名。
 * 只复制公开快照，取消收藏、删除本机资料都不会影响食单。
 */
suspend fun CampusListDraftStore.addFavoriteToPrivateLists(
    favorite: FavoriteMenuItem,
    draftIds: Collection<String> = emptyList(),
    newListNames: Collection<String> = emptyList(),
    nowEpochMillis: Long = com.campuseats.core.SystemClock().nowEpochMillis(),
    owner: String? = null,
): Set<String> = favoriteAdditionLock.withLock {
    val recommendation = favorite.privateListRecommendation()
    val existing = list().associateBy { it.id }
    val targets = draftIds.toMutableSet()
    require(targets.all { id ->
        val draft = existing[id]
        draft != null && draft.isPrivateList && (draft.owner == null || draft.owner == owner)
    }) { "请选择已有的私人食单" }
    val added = mutableSetOf<String>()
    for (name in newListNames) {
        targets.add(createPrivate(name, nowEpochMillis, owner).id)
    }
    for (id in targets) {
        val draft = existing[id]
        // 整份复制保留原条目 ID，单独加入则使用含来源的 ID。不要覆盖副本上的本机编辑。
        if (draft != null && draft.recommendations.any {
                it.id == recommendation.id ||
                    (draft.sourceWorkId == favorite.workId && it.id == favorite.recommendationId)
            }
        ) continue
        if (addManualRecommendation(id, recommendation, nowEpochMillis) != null) added.add(id)
    }
    added
}

internal fun CampusListDraft.containsFavorite(item: FavoriteMenuItem): Boolean {
    if (item.workId == "local:merchant" && item.recommendationId in merchants) return true
    val recommendation = item.privateListRecommendation()
    return recommendations.any {
        it.id == recommendation.id ||
            (sourceWorkId == item.workId && it.id == item.recommendationId) ||
            (recommendation.sourcePlaceId != null && it.sourcePlaceId == recommendation.sourcePlaceId) ||
            (recommendation.sourceMenuItemId != null && it.sourceMenuItemId == recommendation.sourceMenuItemId)
    }
}

internal suspend fun CampusListDraftStore.addFavoriteToDraft(
    favorite: FavoriteMenuItem, draftId: String?, name: String, owner: String?, now: Long,
): Boolean = favoriteAdditionLock.withLock {
    val recommendation = favorite.privateListRecommendation()
    if (draftId == null) {
        require(name.isNotBlank())
        createPrivate(name, now, owner, initialRecommendation = recommendation)
    } else {
        val draft = list().first { it.id == draftId }
        require(draft.owner == null || draft.owner == owner)
        if (draft.containsFavorite(favorite)) return@withLock false
        checkNotNull(addManualRecommendation(draftId, recommendation, now))
    }
    true
}

internal fun FavoriteMenuItem.privateListRecommendation(): ListRecommendation {
    require(workId.isNotBlank() && recommendationId.isNotBlank() && name.isNotBlank())
    // 来源作品内的条目 ID 才唯一。长度前缀避免分隔符碰撞，身份不依赖标题或其他食单。
    val identity = "favorite:${workId.length}:$workId$recommendationId"
    val attribution = listOf(workName.ifBlank { workId }, author)
        .filter { it.isNotBlank() }.joinToString(" · ")
    return ListRecommendation(
        id = UUID.nameUUIDFromBytes(identity.toByteArray(Charsets.UTF_8)).toString(),
        // 独立推荐仅支持场所（含商家、档口）和单品两种展示类型。
        kind = if (kind == ListRecommendation.KIND_ITEM) kind else ListRecommendation.KIND_PLACE,
        name = name,
        merchantName = merchantName,
        placeName = placeName,
        priceText = priceText,
        coverIllustration = coverIllustration,
        sourceMenuItemId = recommendationId.takeIf { workId == "local:item" },
        sourcePlaceId = recommendationId.takeIf { workId == "local:place" },
        sourceMerchantId = recommendationId.takeIf { workId == "local:merchant" },
        supplyMode = supplyMode.trim().takeIf { workId == "local:merchant" && it.isNotEmpty() },
        reason = if (workId in setOf("local:merchant", "local:place", "local:item")) "" else listOf("来自 $attribution", reason).filter { it.isNotBlank() }
            .joinToString("\n").take(ListRecommendation.MAX_REASON),
    )
}

/** 本地商家推荐的稳定 ID（旧草稿未存商家 ID 时按同一算法反查）。 */
fun localMerchantRecommendationId(merchantId: String): String =
    FavoriteMenuItem(
        workId = "local:merchant",
        workName = "我的商家",
        recommendationId = merchantId,
        kind = ListRecommendation.KIND_PLACE,
        name = "merchant",
    ).privateListRecommendation().id

/** 把旧草稿里缺少供给形态的本地商家推荐补齐，保留原推荐语和其它字段。 */
fun backfillLocalMerchantSupplyModes(
    draft: CampusListDraft,
    merchantModes: Map<String, String>,
): CampusListDraft {
    var changed = false
    val idsByMerchant = merchantModes.keys.associateWith { localMerchantRecommendationId(it) }
    val updated = draft.recommendations.map { rec ->
        if (rec.kind != ListRecommendation.KIND_PLACE || !rec.supplyMode.isNullOrBlank()) return@map rec
        val merchantId = rec.sourceMerchantId?.takeIf { it in merchantModes }
            ?: idsByMerchant.entries.firstOrNull { it.value == rec.id }?.key
            ?: return@map rec
        val mode = merchantModes.getValue(merchantId)
        changed = true
        rec.copy(sourceMerchantId = merchantId, supplyMode = mode)
    }
    return if (changed) draft.copy(recommendations = updated) else draft
}