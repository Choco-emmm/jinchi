package com.campuseats.campus

import com.campuseats.storage.MenuItem
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackMerchant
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

internal data class LinkedLocalMerchant(val id: String, val merchant: RulePackMerchant)

/** 把本机商家收藏或已关联的单品收藏解析回商家库条目；线上团购商家也按商家处理。 */
internal fun FavoriteMenuItem.resolveLinkedMerchant(
    menuItems: List<MenuItem>,
    catalog: RulePackCatalog,
): LinkedLocalMerchant? {
    val merchantId = when (workId) {
        "local:merchant" -> recommendationId
        "local:item" -> menuItems.firstOrNull { it.id == recommendationId }?.merchantId
        else -> null
    }?.takeIf { it.isNotBlank() } ?: return null
    val merchant = catalog.choices.firstOrNull { it.id == merchantId }?.merchant ?: return null
    return LinkedLocalMerchant(merchantId, merchant)
}

internal suspend fun CampusListDraftStore.addFavoriteToDraft(
    favorite: FavoriteMenuItem, draftId: String?, name: String, owner: String?, now: Long,
    recommendation: ListRecommendation = favorite.privateListRecommendation(),
    linkedMerchant: LinkedLocalMerchant? = null,
): Boolean = favoriteAdditionLock.withLock {
    if (favorite.workId == "local:merchant" && linkedMerchant != null) {
        val targetId = if (draftId == null) {
            require(name.isNotBlank())
            createPrivate(name, now, owner).id
        } else {
            val draft = list().first { it.id == draftId }
            require(draft.owner == null || draft.owner == owner)
            draftId
        }
        return@withLock addLocalMerchant(targetId, linkedMerchant.id, linkedMerchant.merchant, now)
    }
    if (draftId == null) {
        require(name.isNotBlank())
        val created = createPrivate(name, now, owner, initialRecommendation = recommendation)
        if (linkedMerchant != null) {
            addLocalMerchant(created.id, linkedMerchant.id, linkedMerchant.merchant, now)
        }
    } else {
        val draft = list().first { it.id == draftId }
        require(draft.owner == null || draft.owner == owner)
        if (draft.containsFavorite(favorite)) {
            if (linkedMerchant != null) {
                addLocalMerchant(draftId, linkedMerchant.id, linkedMerchant.merchant, now)
            }
            return@withLock false
        }
        checkNotNull(addManualRecommendation(draftId, recommendation, now))
        if (linkedMerchant != null) {
            addLocalMerchant(draftId, linkedMerchant.id, linkedMerchant.merchant, now)
        }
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
        groupBuyInfo = groupBuyInfo.trim().take(ListRecommendation.MAX_GROUP_BUY_INFO),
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

/**
 * 给已有推荐补挂本机所属商家，并补齐公开团购摘要与供给形态。
 * 线上团购、团餐、档口等供给主体按 GLOSSARY 都属于商家；单品推荐对应到已知商家时，
 * 食单商家列表也必须出现该商家，避免出现“18 条推荐、0 家商家”。
 * 旧的本地商家收藏推荐在补挂商家后移除重复的推荐条目，保留用户手写推荐语。
 */
fun linkLocalMerchants(
    draft: CampusListDraft,
    catalog: RulePackCatalog,
    menuItems: List<MenuItem> = emptyList(),
    groupBuyInfoByMerchant: Map<String, String> = emptyMap(),
): CampusListDraft {
    val choices = catalog.choices.associateBy { it.id }
    val itemMerchantIds = menuItems.associate { it.id to it.merchantId }
    val nextMerchants = LinkedHashMap(draft.merchants)
    val nextOrder = draft.entryOrder.toMutableList()
    val nextRecs = mutableListOf<ListRecommendation>()
    var changed = false
    for (rec in draft.recommendations) {
        val merchantId = rec.sourceMerchantId?.trim()?.takeIf { it.isNotEmpty() }
            ?: rec.sourceMenuItemId?.let(itemMerchantIds::get)
        val choice = merchantId?.let(choices::get)
        if (merchantId != null && choice != null) {
            if (merchantId !in nextMerchants) {
                nextMerchants[merchantId] = choice.merchant
                if (nextOrder.isNotEmpty()) nextOrder += "m:$merchantId"
                changed = true
            }
            val legacyLocalMerchantRec = rec.kind == ListRecommendation.KIND_PLACE &&
                rec.sourceMerchantId == merchantId &&
                rec.id == localMerchantRecommendationId(merchantId) &&
                rec.reason.isBlank()
            if (legacyLocalMerchantRec) {
                changed = true
                continue
            }
            val mode = rec.supplyMode?.takeIf { it.isNotBlank() }
                ?: choice.merchant.supplyMode.takeIf { it.isNotBlank() }
            val info = rec.groupBuyInfo.ifBlank { groupBuyInfoByMerchant[merchantId].orEmpty() }
                .trim().take(ListRecommendation.MAX_GROUP_BUY_INFO)
            if (mode != rec.supplyMode || info != rec.groupBuyInfo) {
                nextRecs += rec.copy(supplyMode = mode, groupBuyInfo = info)
                changed = true
            } else {
                nextRecs += rec
            }
        } else if (merchantId != null) {
            val info = rec.groupBuyInfo.ifBlank { groupBuyInfoByMerchant[merchantId].orEmpty() }
                .trim().take(ListRecommendation.MAX_GROUP_BUY_INFO)
            if (info != rec.groupBuyInfo) {
                nextRecs += rec.copy(groupBuyInfo = info)
                changed = true
            } else {
                nextRecs += rec
            }
        } else {
            nextRecs += rec
        }
    }
    if (!changed) return draft
    return draft.copy(
        merchants = nextMerchants,
        recommendations = nextRecs,
        entryOrder = if (draft.entryOrder.isEmpty()) draft.entryOrder else nextOrder.distinct(),
    )
}