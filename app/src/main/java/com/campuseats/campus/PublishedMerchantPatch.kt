package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion

// 新增可分享字段必须单独审视，不能随枚举扩展自动放开联系方式、消息来源或个人资料。
internal val automaticFields = setOf(
    ShareableField.BASIC_INFO,
    ShareableField.BOOKING_WINDOWS,
    ShareableField.PICKUP_POINTS,
    ShareableField.RULE_NOTE,
    ShareableField.OPEN_KEYWORDS,
    ShareableField.STOP_KEYWORDS,
    ShareableField.BLOCK_KEYWORDS,
    ShareableField.TRIGGER_CONDITIONS,
)

internal data class PublishedMerchantPatch(
    val payload: PartialSubmissionPayload,
    val baselines: Map<String, ShareableMerchantSnapshot>,
    val fieldsByEntry: Map<String, Set<ShareableField>>,
) {
    fun rebase(draft: CampusListDraft, owner: String, before: AuthorWork, after: AuthorWork): CampusListDraft? {
        if (draft.owner != owner || draft.workId != before.id || draft.baseVersion != before.contentVersion ||
            draft.restoredFromVersion != null
        ) return null
        val merchants = draft.merchants.mapValues { (key, merchant) ->
            val entry = draft.entryIds[key] ?: return@mapValues merchant
            val fields = fieldsByEntry[entry] ?: return@mapValues merchant
            val index = before.entryIds.indexOf(entry)
            val original = ShareableMerchantSnapshot.fromWorkMerchant(before.content.merchants[index])
            val edited = ShareableMerchantSnapshot.fromWorkMerchant(merchant)
            val untouched = fields.filterTo(mutableSetOf()) {
                original.canonicalFieldValue(it) == edited.canonicalFieldValue(it)
            }
            if (untouched.isEmpty()) return@mapValues merchant
            ShareableMerchantSnapshot.fromWorkMerchant(after.content.merchants[index])
                .applyFields(merchant, untouched).copy(channels = merchant.channels)
        }
        return draft.copy(baseVersion = after.contentVersion, merchants = merchants)
    }
}

/** 线上版本作为唯一请求来源。作者未提交的标题、推荐、章节、排序及联系方式不会被顺带提交。 */
internal fun AuthorWorkSyncRecord.publishedMerchantPatch(
    local: Map<String, ShareableMerchantSnapshot>,
    managed: Map<String, List<RulePackContact>>,
): PublishedMerchantPatch? {
    if (work.content.schemaVersion > RULE_PACK_VERSION) return null
    if (work.entryIds.size != work.content.merchants.size || work.entryIds.distinct().size != work.entryIds.size) return null
    val changes = mutableMapOf<String, Set<ShareableField>>()
    val baselines = baselineByEntry.toMutableMap()
    val merchants = work.content.merchants.mapIndexed { index, original ->
        val entry = work.entryIds[index]
        val linked = entryToMerchant[entry] ?: return@mapIndexed original
        val current = local[linked] ?: return@mapIndexed original
        val baseline = baselineByEntry[entry] ?: return@mapIndexed original
        val online = ShareableMerchantSnapshot.fromWorkMerchant(original)
        val changed = automaticFields.filterTo(mutableSetOf()) { field ->
            val value = current.canonicalFieldValue(field)
            value != baseline.canonicalFieldValue(field) &&
                value != online.canonicalFieldValue(field) &&
                value != skippedFingerprints["$entry:${field.name}"]
        }
        // 旧版刻意未公开的值不因修改其他字段被带出。只添加新填写的本机值，移除已删除的旧值。
        val contacts = (online.contacts - (baseline.contacts - current.contacts).toSet() +
            (current.contacts - baseline.contacts.toSet()).filter { it in managed[linked].orEmpty() }).distinct()
        if (contacts != online.contacts) changed += ShareableField.CONTACTS
        if (changed.isEmpty()) return@mapIndexed original
        changes[entry] = changed
        baselines[entry] = baseline.withFieldsFrom(current, changed)
        current.applyFields(original, changed).copy(channels = original.channels, contacts = contacts)
    }
    if (changes.isEmpty()) return null
    val payload = PartialSubmissionPayload(
        workId = work.id,
        baseVersion = work.contentVersion,
        submission = work.content.copy(
            merchants = merchants,
            schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
        ),
        entryIds = work.entryIds,
        addedLocalKeys = emptyList(),
        hasRevisionDetails = true,
    )
    return PublishedMerchantPatch(payload, baselines, changes)
}
