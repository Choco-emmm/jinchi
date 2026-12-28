package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore

/** 从公开预览独立建单。保留逐条出处，联系方式仍须按原作品当前版次确认交付。 */
suspend fun copyPublicWorkToPrivateDraft(
    delivery: CatalogDelivery,
    store: CampusListDraftStore,
    nowEpochMillis: Long = com.campuseats.core.SystemClock().nowEpochMillis(),
    owner: String? = null,
): CampusListDraft {
    val content = delivery.content
    val copied = buildCopiedDraft(delivery)
    val draft = copied.copy(
        workId = null,
        owner = owner,
        // 仅保留公开预览的比对数据。已交付的内容不能作为副本基线。
        sourceBaseline = delivery.takeIf {
            it.importReceipt.isBlank() && it.content.merchants.all { shop -> shop.contacts.isEmpty() }
        }?.comparisonSnapshot(),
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

internal fun CatalogDelivery.comparisonSnapshot(keepPublicRules: Boolean = false): CatalogDelivery = copy(
    confirmToken = "",
    importReceipt = "",
    shareCode = null,
    contactStates = emptyMap(),
    content = content.copy(
        merchants = content.merchants.map {
            it.copy(contacts = emptyList(), channels = emptyList(),
                groupTemplates = if (keepPublicRules) it.groupTemplates else emptyList(),
                messageAccess = if (keepPublicRules) it.messageAccess else null,
            )
        },
        recommendations = content.recommendations.map { it.publicCopy() },
    ),
)
