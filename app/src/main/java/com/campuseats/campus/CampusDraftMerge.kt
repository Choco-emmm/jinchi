package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackMerchant

data class DraftFieldDiff(
    val field: ShareableField,
    val originText: String,
    val latestText: String,
    val myText: String,
    val conflict: Boolean,
)

data class DraftUpdatedEntry(
    val key: String,
    val sourceEntryId: String,
    val name: String,
    val latestMerchant: RulePackMerchant,
    val fields: List<DraftFieldDiff>,
)

data class DraftAddedEntry(
    val key: String,
    val sourceEntryId: String,
    val merchant: RulePackMerchant,
)

data class DraftRemovedEntry(
    val key: String,
    val sourceEntryId: String,
    val name: String,
)

data class DraftMyFieldEdit(
    val entryName: String,
    val fieldLabel: String,
    val originText: String,
    val myText: String,
    val alsoChangedByOrigin: Boolean,
)

/** 原清单某版到最新版的公开差异，以及“我的草稿”相对原版的独立改动。 */
data class DraftUpdatePreview(
    val draftId: String,
    val sourceWorkId: String,
    val sourceName: String,
    val sourceAuthor: String,
    val baselineVersion: Int,
    val latestVersion: Int,
    val latest: CatalogDelivery,
    val added: List<DraftAddedEntry>,
    val updated: List<DraftUpdatedEntry>,
    val removed: List<DraftRemovedEntry>,
    val myAdded: List<String>,
    val myRemoved: List<String>,
    val myFieldEdits: List<DraftMyFieldEdit>,
) {
    val hasOriginChanges get() = added.isNotEmpty() || updated.isNotEmpty() || removed.isNotEmpty()
    val hasMyChanges get() = myAdded.isNotEmpty() || myRemoved.isNotEmpty() || myFieldEdits.isNotEmpty()
}

data class DraftMergeSelection(
    val addedKeys: Set<String> = emptySet(),
    val updatedFields: Map<String, Set<ShareableField>> = emptyMap(),
    val removedKeys: Set<String> = emptySet(),
) {
    val isEmpty get() = addedKeys.isEmpty() && updatedFields.values.all { it.isEmpty() } && removedKeys.isEmpty()
}

data class DraftMergeResult(
    val draft: CampusListDraft,
    val added: List<String> = emptyList(),
    val updated: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val preservedConflicts: List<String> = emptyList(),
    val skipped: List<String> = emptyList(),
    val alreadyApplied: Boolean = false,
)

internal fun draftSourceKey(entryId: String) = "source:$entryId"

internal fun buildDraftUpdatePreview(
    draft: CampusListDraft, latest: CatalogDelivery,
): DraftUpdatePreview {
    val workId = requireNotNull(draft.sourceWorkId) { "只有派生食单可以合并原食单更新" }
    require(latest.id == workId) { "原食单不匹配" }
    val baseline = requireNotNull(draft.sourceBaseline) { "缺少复制时的原食单基线，请重新复制原食单" }
    require(baseline.id == workId && baseline.contentVersion == draft.sourceVersion) { "原食单基线版本不一致" }
    val baselineEntries = baseline.entryIds.zip(baseline.content.merchants).toMap()
    val latestEntries = latest.entryIds.zip(latest.content.merchants).toMap()
    val sourceIds = draft.sourceEntryIds
    val baselineKeys = baselineEntries.keys.associateWith(::draftSourceKey)

    val added = latest.entryIds.filter { it !in baselineEntries }.mapNotNull { id ->
        val key = draftSourceKey(id)
        if (key in draft.merchants) null else DraftAddedEntry(key, id, latestEntries.getValue(id))
    }
    val removed = baseline.entryIds.filter { it !in latestEntries }.mapNotNull { id ->
        val key = baselineKeys.getValue(id)
        if (key in draft.merchants) DraftRemovedEntry(key, id, baselineEntries.getValue(id).name) else null
    }
    val updated = mutableListOf<DraftUpdatedEntry>()
    val myFieldEdits = mutableListOf<DraftMyFieldEdit>()
    for (id in latest.entryIds) {
        val origin = baselineEntries[id] ?: continue
        val key = baselineKeys.getValue(id)
        val mine = draft.merchants[key]
        if (mine == null) {
            // 我已删除的条目仍记录原清单变化，由移除列表/提示说明，不会偷偷加回。
            continue
        }
        val originSnap = ShareableMerchantSnapshot.fromWorkMerchant(origin)
        val latestSnap = ShareableMerchantSnapshot.fromWorkMerchant(latestEntries.getValue(id))
        val mineSnap = ShareableMerchantSnapshot.fromWorkMerchant(mine)
        val originChanged = ShareableField.entries.filter {
            originSnap.canonicalFieldValue(it) != latestSnap.canonicalFieldValue(it)
        }.toSet()
        val localChanged = ShareableField.entries.filter {
            originSnap.canonicalFieldValue(it) != mineSnap.canonicalFieldValue(it)
        }
        localChanged.forEach { field ->
            if (field !in originChanged) {
                myFieldEdits += DraftMyFieldEdit(
                    entryName = origin.name, fieldLabel = field.label,
                    originText = originSnap.formatField(field),
                    myText = mineSnap.formatField(field), alsoChangedByOrigin = false,
                )
            }
        }
        val fields = originChanged.mapNotNull { field ->
            val myValue = mineSnap.canonicalFieldValue(field)
            val latestValue = latestSnap.canonicalFieldValue(field)
            if (myValue == latestValue) return@mapNotNull null
            val conflict = myValue != originSnap.canonicalFieldValue(field)
            if (conflict) {
                myFieldEdits += DraftMyFieldEdit(
                    entryName = origin.name, fieldLabel = field.label,
                    originText = originSnap.formatField(field),
                    myText = mineSnap.formatField(field), alsoChangedByOrigin = true,
                )
            }
            DraftFieldDiff(
                field = field,
                originText = originSnap.formatField(field),
                latestText = latestSnap.formatField(field),
                myText = mineSnap.formatField(field),
                conflict = conflict,
            )
        }.sortedBy { it.field.ordinal }
        if (fields.isNotEmpty()) {
            updated += DraftUpdatedEntry(key, id, origin.name, latestEntries.getValue(id), fields)
        }
    }
    val myAdded = draft.merchants.filterKeys { it !in baselineKeys.values && it !in sourceIds }
        .values.map { it.name }
    val myRemoved = baseline.entryIds.filter { draftSourceKey(it) !in draft.merchants }
        .map { baselineEntries.getValue(it).name }
    return DraftUpdatePreview(
        draftId = draft.id, sourceWorkId = workId,
        sourceName = latest.content.name, sourceAuthor = latest.content.author,
        baselineVersion = baseline.contentVersion, latestVersion = latest.contentVersion,
        latest = latest, added = added, updated = updated, removed = removed,
        myAdded = myAdded, myRemoved = myRemoved, myFieldEdits = myFieldEdits,
    )
}

/**
 * 只生成更新后的本机草稿，不写商家库、不改原作或已发布作品，也不自动投稿。
 * 冲突字段始终保留作者自己的修改；未选择的条目和字段不写入。
 */
internal fun applyDraftMerge(
    draft: CampusListDraft, preview: DraftUpdatePreview, selection: DraftMergeSelection,
): DraftMergeResult {
    require(draft.id == preview.draftId) { "草稿不匹配" }
    val latest = preview.latest
    if (draft.sourceBaseline?.contentVersion == latest.contentVersion) {
        return DraftMergeResult(draft, alreadyApplied = true)
    }
    require(draft.sourceBaseline?.contentVersion == preview.baselineVersion) { "草稿已变化，请重新查看变化" }
    val merchants = draft.merchants.toMutableMap()
    val sourceIds = draft.sourceEntryIds.toMutableMap()
    val entryIds = draft.entryIds.toMutableMap()
    val addedNames = mutableListOf<String>()
    val updatedNames = mutableListOf<String>()
    val removedNames = mutableListOf<String>()
    val skipped = mutableListOf<String>()

    for (entry in preview.added) {
        if (entry.key !in selection.addedKeys) continue
        if (entry.key in merchants) {
            skipped += "新增 ${entry.merchant.name}：草稿已有同来源条目，未重复添加"
            continue
        }
        merchants[entry.key] = entry.merchant.copy(contacts = emptyList(), channels = emptyList())
        sourceIds[entry.key] = entry.sourceEntryId
        addedNames += entry.merchant.name
    }

    val conflicts = mutableListOf<String>()
    for (entry in preview.updated) {
        for (field in entry.fields.filter { it.conflict }) {
            conflicts += "${entry.name} · ${field.field.label}：保留你的修改"
        }
        val requested = selection.updatedFields[entry.key].orEmpty()
        val safeFields = entry.fields
            .filter { !it.conflict && it.field in requested }
            .map { it.field }
            .toSet()
        if (safeFields.isEmpty()) continue
        val current = merchants[entry.key] ?: continue
        val next = ShareableMerchantSnapshot.fromWorkMerchant(entry.latestMerchant).applyFields(current, safeFields)
        if (next != current) {
            merchants[entry.key] = next
            updatedNames += entry.name
        }
    }

    for (entry in preview.removed) {
        if (entry.key !in selection.removedKeys) continue
        if (merchants.remove(entry.key) != null) {
            sourceIds.remove(entry.key)
            entryIds.remove(entry.key)
            removedNames += entry.name
        }
    }
    val nextDraft = draft.copy(
        merchants = merchants, sourceEntryIds = sourceIds, entryIds = entryIds,
        sourceVersion = latest.contentVersion,
        sourceName = latest.content.name, sourceAuthor = latest.content.author,
        sourceBaseline = latest.comparisonSnapshot(keepPublicRules = true),
    )
    return DraftMergeResult(
        draft = nextDraft, added = addedNames, updated = updatedNames, removed = removedNames,
        preservedConflicts = conflicts.distinct(), skipped = skipped,
    )
}