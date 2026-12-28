package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore

/** 从公开预览独立建单。保留逐条出处，联系方式仍须按原作品当前版次确认交付。 */
suspend fun copyPublicWorkToPrivateDraft(
    delivery: CatalogDelivery,
    store: CampusListDraftStore,
    nowEpochMillis: Long = System.currentTimeMillis(),
): CampusListDraft {
    val content = delivery.content
    val copied = buildCopiedDraft(delivery)
    val draft = copied.copy(
        workId = null,
        owner = "",
        // 原响应可能带有确认令牌、回执或已交付的联系人，也不作为后续合并基线。
        sourceBaseline = null,
        merchants = copied.merchants.mapValues { (_, merchant) ->
            // buildCopiedDraft 已清除 contacts 和 channels。
            merchant.copy(groupTemplates = emptyList(), messageAccess = null)
        },
        recommendations = copied.recommendations.map { it.publicCopy() },
        scopeKind = content.scopeKind ?: SCOPE_SINGLE_CAMPUS,
        scopeTargets = content.scopeTargets.orEmpty().toList(),
        region = content.region.orEmpty(),
        themes = content.themes.toList(),
        titleCustomized = content.name.isNotBlank(),
        coverCustomized = content.cover != null,
        createdAtEpochMillis = nowEpochMillis,
        updatedAtEpochMillis = nowEpochMillis,
    )
    store.save(draft)
    return draft
}
