package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.normalizeListRecommendations
import com.campuseats.storage.backup.normalizeThemes
import com.campuseats.storage.backup.withPublicPlaceIds
import com.campuseats.update.AppVersion

/** 稳定条目类型代码；禁止使用 `::class.simpleName` 持久化或序列化。 */
enum class PartialEntryType(val code: String) {
    MERCHANT("MERCHANT"),
    RECOMMENDATION("RECOMMENDATION"),
}

/** 可独立勾选提交的可选食单元数据字段。 */
enum class PartialMetadataField(val code: String, val label: String) {
    NAME("name", "食单名称"),
    NOTE("note", "食单说明"),
    THEMES("themes", "主题"),
    COVER("cover", "封面"),
    SCOPE("scope", "适用范围"),
    ORGANIZATION("organization", "章节与推荐排序"),
}

data class PartialEntryChange(
    val changeKey: String,
    val entryType: PartialEntryType,
    val name: String,
    val localKey: String? = null,
    val entryId: String? = null,
    val recommendationId: String? = null,
    val changedFieldLabels: List<String> = emptyList(),
    val contactsChanged: Boolean = false,
)

data class PartialMetadataChange(
    val field: PartialMetadataField,
    val summary: String,
)

/**
 * 同一份公开基线 [AuthorWork] 与本机本机修改 [CampusListDraft] 之间的确定性差异。
 * 按新增 / 修改 / 移除拆分为商家与单品推荐条目，并附带可选元数据变更。
 */
data class PartialRevisionDiff(
    val workId: String,
    val baseVersion: Int,
    val added: List<PartialEntryChange>,
    val modified: List<PartialEntryChange>,
    val removed: List<PartialEntryChange>,
    val metadataChanges: List<PartialMetadataChange>,
) {
    val addedCount: Int get() = added.size
    val modifiedCount: Int get() = modified.size
    val removedCount: Int get() = removed.size
    val metadataChangeCount: Int get() = metadataChanges.size
    val totalChangeCount: Int get() = added.size + modified.size + removed.size + metadataChanges.size
    val isEmpty: Boolean get() = totalChangeCount == 0

    fun allSelection(): PartialSubmissionSelection = PartialSubmissionSelection(
        addedKeys = added.mapTo(linkedSetOf()) { it.changeKey },
        modifiedKeys = modified.mapTo(linkedSetOf()) { it.changeKey },
        removedKeys = removed.mapTo(linkedSetOf()) { it.changeKey },
        metadataFields = metadataChanges.mapTo(linkedSetOf()) { it.field },
    )
}

data class PartialSubmissionSelection(
    val addedKeys: Set<String> = emptySet(),
    val modifiedKeys: Set<String> = emptySet(),
    val removedKeys: Set<String> = emptySet(),
    val metadataFields: Set<PartialMetadataField> = emptySet(),
    val selectedContactsByChangeKey: Map<String, Set<RulePackContact>> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = addedKeys.isEmpty() && modifiedKeys.isEmpty() && removedKeys.isEmpty() && metadataFields.isEmpty()
}

data class PartialSubmissionPayload(
    val workId: String,
    val baseVersion: Int,
    val submission: Submission,
    val entryIds: List<String?>,
    val addedLocalKeys: List<String>,
    val hasRevisionDetails: Boolean,
)

data class PartialRebaseResult(
    val remainingDraft: CampusListDraft?,
    val remainingDiff: PartialRevisionDiff,
    val draftCleared: Boolean,
    val rebased: Boolean,
)

sealed interface PartialSubmitOutcome {
    data class Published(
        val updatedWork: AuthorWork,
        val rebase: PartialRebaseResult,
    ) : PartialSubmitOutcome

    data class PendingReview(
        val pendingWork: AuthorWork,
        val preservedDraft: CampusListDraft,
    ) : PartialSubmitOutcome

    data class Conflict(
        val message: String,
        val preservedDraft: CampusListDraft,
    ) : PartialSubmitOutcome

    data class Failed(
        val message: String,
        val preservedDraft: CampusListDraft,
    ) : PartialSubmitOutcome
}

/** 稳定条目变更键构造器。 */
object PartialChangeKeys {
    fun merchantAdded(localKey: String): String = "merchant:add:$localKey"
    fun merchantModified(entryId: String): String = "merchant:mod:$entryId"
    fun merchantRemoved(entryId: String): String = "merchant:rem:$entryId"
    fun recommendationAdded(recommendationId: String): String = "rec:add:$recommendationId"
    fun recommendationModified(recommendationId: String): String = "rec:mod:$recommendationId"
    fun recommendationRemoved(recommendationId: String): String = "rec:rem:$recommendationId"
}

/**
 * 旧基版不能直接提交。以当前公开内容为底，只带入作者逐项选择的差异。
 * 沿用发布投影来处理章节、顺序和条目身份，但本步骤不访问网络。
 */
internal fun AuthorWork.recoverRevision(
    stale: CampusListDraft,
    owner: String,
    selection: PartialSubmissionSelection,
    now: Long,
): CampusListDraft {
    require(stale.owner == owner && stale.workId == id && stale.baseVersion in 1 until contentVersion)
    require(removedBy == null && stale.restoredFromVersion == null && !selection.isEmpty)
    val payload = buildPartialSubmission(this, stale.copy(baseVersion = contentVersion), selection)
    val body = payload.submission
    val localByEntry = stale.entryIds.entries.associate { it.value to it.key }
    val additions = payload.addedLocalKeys.iterator()
    val keys = payload.entryIds.map { entry ->
        if (entry == null) additions.next() else localByEntry[entry] ?: entry
    }
    require(keys.distinct().size == keys.size && keys.size == body.merchants.size)
    val live = copy(content = body, entryIds = keys).correction(owner)
    return live.copy(
        id = stale.id,
        createdAtEpochMillis = stale.createdAtEpochMillis,
        updatedAtEpochMillis = now,
        sortOrder = stale.sortOrder,
        entryIds = keys.zip(payload.entryIds).mapNotNull { (key, entry) -> entry?.let { key to it } }.toMap(),
        titleCustomized = true,
        coverCustomized = true,
        sourceBaseline = stale.sourceBaseline,
    )
}

/**
 * 同一作者、同一作品、同一基线版本共用唯一一份本机修改；
 * 绝不跨作者、跨作品或跨版本混用。
 */
fun findRevisionDraft(
    drafts: List<CampusListDraft>,
    owner: String,
    workId: String,
    baseVersion: Int,
): CampusListDraft? = drafts.firstOrNull {
    it.owner == owner && it.workId == workId && it.baseVersion == baseVersion
}

/**
 * 基线已过期的本机本机修改无法直接提交时，由用户明确确认「放弃旧草稿」后调用：
 * 沿用原草稿 id 与创建时间，内容、条目与基线版本整体回到线上最新版，旧草稿里的未发布改动不再保留。
 */
fun AuthorWork.rebuiltRevisionDraftAfterDiscard(
    staleDraft: CampusListDraft,
    owner: String,
    nowEpochMillis: Long,
): CampusListDraft {
    val fresh = correction(owner)
    return fresh.copy(
        id = staleDraft.id,
        createdAtEpochMillis = staleDraft.createdAtEpochMillis.takeIf { it > 0L } ?: nowEpochMillis,
        updatedAtEpochMillis = nowEpochMillis,
    )
}

/**
 * 普通修订入口与批量规则同步共用此入口打开或复用本机修改。
 */
suspend fun openOrReuseRevisionDraft(
    draftStore: CampusListDraftStore,
    owner: String,
    work: AuthorWork,
    preferredLocalKeys: Map<String, String> = emptyMap(),
): CampusListDraft {
    findRevisionDraft(draftStore.list(), owner, work.id, work.contentVersion)?.let { return it }
    val fresh = work.correction(owner)
    val draft = if (preferredLocalKeys.isEmpty()) {
        fresh
    } else {
        val used = mutableSetOf<String>()
        val remapped = fresh.merchants.keys.associateWith { entry ->
            preferredLocalKeys[entry]?.takeIf { it !in fresh.entryIds && used.add(it) } ?: entry
        }
        fresh.copy(
            merchants = fresh.merchants.mapKeys { remapped.getValue(it.key) },
            entryIds = fresh.entryIds.mapKeys { remapped.getValue(it.key) },
            sourceEntryIds = fresh.sourceEntryIds.mapKeys { remapped.getValue(it.key) },
        ).withOrganization(work.content, remapped.values.toList())
    }
    draftStore.save(draft)
    return draft
}

private fun RulePackMerchant.normalizedForPartialComparison(
    selectedContacts: Set<RulePackContact>? = null,
): RulePackMerchant {
    val cleanContacts = contacts.distinct()
        .let { list -> if (selectedContacts != null) list.filter { it in selectedContacts } else list }
        .map { it.copy(qrBase64 = "") }
    return withPublicPlaceIds().copy(
        contacts = cleanContacts,
        channels = emptyList(),
        messageAccess = messageAccess?.normalized(),
        bookingWindowRules = bookingWindowRules.mapIndexed { i, rule -> rule.copy(id = "r$i") },
        groupTemplates = groupTemplates.mapIndexed { i, template ->
            template.copy(referenceName = "参考规则 ${i + 1}")
        },
    )
}

private fun Submission.normalizedScope(): ListScope = ListScope(
    kind = scopeKind ?: SCOPE_SINGLE_CAMPUS,
    school = school,
    campus = campus,
    targets = scopeTargets.orEmpty(),
    region = region.orEmpty(),
)

private fun List<ListRecommendation>.normalizedPublic(): List<ListRecommendation> =
    normalizeListRecommendations(this).map { it.publicCopy() }

/**
 * 计算公开基线 [baseWork] 与本机本机修改 [draft] 之间的确定性差异。
 */
fun computePartialRevisionDiff(
    baseWork: AuthorWork,
    draft: CampusListDraft,
    nickname: String = draft.author,
): PartialRevisionDiff {
    require(draft.workId == baseWork.id) { "草稿与目标作品不匹配" }
    val baseContent = baseWork.content
    val baseByEntry = baseWork.entryIds.zip(baseContent.merchants)
        .associate { (entryId, merchant) -> entryId to merchant.normalizedForPartialComparison().copy(section = null) }

    val added = mutableListOf<PartialEntryChange>()
    val modified = mutableListOf<PartialEntryChange>()
    val removed = mutableListOf<PartialEntryChange>()

    val seenBaseEntries = mutableSetOf<String>()
    draft.merchants.forEach { (localKey, rawMerchant) ->
        val projected = rawMerchant.normalizedForPartialComparison().copy(section = null)
        val entryId = draft.entryIds[localKey]
        val prior = entryId?.let(baseByEntry::get)
        if (entryId == null || prior == null) {
            val snap = ShareableMerchantSnapshot.fromWorkMerchant(projected)
            added += PartialEntryChange(
                changeKey = PartialChangeKeys.merchantAdded(localKey),
                entryType = PartialEntryType.MERCHANT,
                name = projected.name,
                localKey = localKey,
                entryId = null,
                changedFieldLabels = listOf("新增商家"),
                contactsChanged = snap.contacts.isNotEmpty(),
            )
        } else {
            seenBaseEntries += entryId
            if (prior != projected) {
                val oldSnap = ShareableMerchantSnapshot.fromWorkMerchant(prior)
                val newSnap = ShareableMerchantSnapshot.fromWorkMerchant(projected)
                val changedFields = ShareableField.entries.filter {
                    oldSnap.canonicalFieldValue(it) != newSnap.canonicalFieldValue(it)
                }
                val labels = if (changedFields.isEmpty()) listOf("商家或场所资料") else changedFields.map { it.label }
                modified += PartialEntryChange(
                    changeKey = PartialChangeKeys.merchantModified(entryId),
                    entryType = PartialEntryType.MERCHANT,
                    name = projected.name.ifBlank { prior.name },
                    localKey = localKey,
                    entryId = entryId,
                    changedFieldLabels = labels,
                    contactsChanged = ShareableField.CONTACTS in changedFields,
                )
            }
        }
    }

    baseWork.entryIds.forEach { entryId ->
        if (entryId !in seenBaseEntries) {
            val prior = baseByEntry.getValue(entryId)
            removed += PartialEntryChange(
                changeKey = PartialChangeKeys.merchantRemoved(entryId),
                entryType = PartialEntryType.MERCHANT,
                name = prior.name,
                entryId = entryId,
                changedFieldLabels = listOf("移除商家"),
            )
        }
    }

    // Standalone recommendations
    val baseRecs = baseContent.recommendations.normalizedPublic()
    val baseRecById = baseRecs.associateBy { it.id }
    val draftRecs = draft.recommendations.normalizedPublic()
    val draftRecById = draftRecs.associateBy { it.id }
    if (draft.hasRevisionDetails || draftRecs.isNotEmpty()) {
        draftRecs.forEach { rec ->
            val prior = baseRecById[rec.id]
            if (prior == null) {
                added += PartialEntryChange(
                    changeKey = PartialChangeKeys.recommendationAdded(rec.id),
                    entryType = PartialEntryType.RECOMMENDATION,
                    name = rec.name,
                    recommendationId = rec.id,
                    changedFieldLabels = listOf("新增单品或场所推荐"),
                )
            } else if (prior.copy(section = null) != rec.copy(section = null)) {
                modified += PartialEntryChange(
                    changeKey = PartialChangeKeys.recommendationModified(rec.id),
                    entryType = PartialEntryType.RECOMMENDATION,
                    name = rec.name.ifBlank { prior.name },
                    recommendationId = rec.id,
                    changedFieldLabels = listOf("修改单品或场所推荐"),
                )
            }
        }
        baseRecs.forEach { rec ->
            if (rec.id !in draftRecById) {
                removed += PartialEntryChange(
                    changeKey = PartialChangeKeys.recommendationRemoved(rec.id),
                    entryType = PartialEntryType.RECOMMENDATION,
                    name = rec.name,
                    recommendationId = rec.id,
                    changedFieldLabels = listOf("移除单品或场所推荐"),
                )
            }
        }
    }

    // Optional metadata changes: name, note, themes, cover, scope
    val metadataChanges = mutableListOf<PartialMetadataChange>()
    if (draft.name != baseContent.name) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.NAME, "${baseContent.name} → ${draft.name}")
    }
    if (draft.note != baseContent.note) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.NOTE, "说明已修改")
    }
    val draftThemes = normalizeThemes(draft.themes)
    val baseThemes = normalizeThemes(baseContent.themes)
    if ((draft.hasRevisionDetails || draftThemes.isNotEmpty()) && draftThemes != baseThemes) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.THEMES, "主题已修改")
    }
    if ((draft.hasRevisionDetails || draft.cover != null) && draft.cover != baseContent.cover) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.COVER, "封面已修改")
    }
    if (draft.scope() != baseContent.normalizedScope()) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.SCOPE, "适用范围已修改")
    }

    val localByEntry = draft.entryIds.entries.associate { it.value to it.key }
    val base = draft.withOrganization(baseContent, baseWork.entryIds.map { localByEntry[it] ?: it })
    if (draft.publicSectionNames(draft.merchants.keys, draftRecs) != base.sections || draft.entryOrder != base.entryOrder ||
        draft.merchantSections != base.merchantSections || draft.recommendationSections != base.recommendationSections
    ) {
        metadataChanges += PartialMetadataChange(PartialMetadataField.ORGANIZATION, "章节或推荐排序已修改")
    }

    // Keep nickname reference consistent with forReview projection when needed
    @Suppress("UNUSED_VARIABLE")
    val resolvedAuthor = draft.author.ifBlank { nickname }

    return PartialRevisionDiff(
        workId = baseWork.id,
        baseVersion = baseWork.contentVersion,
        added = added,
        modified = modified,
        removed = removed,
        metadataChanges = metadataChanges,
    )
}

/**
 * 仅将勾选的改动合并到公开基线快照，生成可提交的 [PartialSubmissionPayload]；
 * 未勾选的改动绝不进入公开提交内容。
 */
fun buildPartialSubmission(
    baseWork: AuthorWork,
    draft: CampusListDraft,
    selection: PartialSubmissionSelection,
    nickname: String = draft.author,
): PartialSubmissionPayload {
    require(draft.workId == baseWork.id) { "草稿与目标作品不匹配" }
    require(draft.baseVersion == baseWork.contentVersion) { "食单版本已过期，请刷新后再试" }

    val diff = computePartialRevisionDiff(baseWork, draft, nickname)
    val validAdded = diff.added.map { it.changeKey }.toSet() intersect selection.addedKeys
    val validModified = diff.modified.map { it.changeKey }.toSet() intersect selection.modifiedKeys
    val validRemoved = diff.removed.map { it.changeKey }.toSet() intersect selection.removedKeys
    val validMetadata = diff.metadataChanges.map { it.field }.toSet() intersect selection.metadataFields
    require(validAdded.isNotEmpty() || validModified.isNotEmpty() || validRemoved.isNotEmpty() || validMetadata.isNotEmpty()) {
        "请至少勾选一项要提交的改动"
    }

    val baseContent = baseWork.content
    val draftByEntryId = draft.merchants.entries.mapNotNull { (localKey, merchant) ->
        val entryId = draft.entryIds[localKey] ?: return@mapNotNull null
        entryId to (localKey to merchant)
    }.toMap()

    val hasEntrySources = baseContent.entrySources.isNotEmpty() || draft.sourceEntryIds.isNotEmpty()
    val nextMerchants = mutableListOf<RulePackMerchant>()
    val nextEntryIds = mutableListOf<String?>()
    val nextEntrySources = mutableListOf<String>()

    baseWork.entryIds.zip(baseContent.merchants).forEachIndexed { index, (entryId, baseMerchant) ->
        val remKey = PartialChangeKeys.merchantRemoved(entryId)
        if (remKey in validRemoved) return@forEachIndexed

        val modKey = PartialChangeKeys.merchantModified(entryId)
        if (modKey in validModified) {
            val (localKey, draftMerchant) = draftByEntryId.getValue(entryId)
            val chosenContacts = selection.selectedContactsByChangeKey[modKey]
            nextMerchants += draftMerchant.normalizedForPartialComparison(chosenContacts)
            nextEntryIds += entryId
            if (hasEntrySources) {
                nextEntrySources += draft.sourceEntryIds[localKey] ?: baseContent.entrySources.getOrNull(index).orEmpty()
            }
        } else {
            nextMerchants += baseMerchant.normalizedForPartialComparison()
            nextEntryIds += entryId
            if (hasEntrySources) {
                nextEntrySources += baseContent.entrySources.getOrNull(index).orEmpty()
            }
        }
    }

    val addedLocalKeys = mutableListOf<String>()
    diff.added.filter { it.entryType == PartialEntryType.MERCHANT && it.changeKey in validAdded }.forEach { change ->
        val localKey = requireNotNull(change.localKey)
        val draftMerchant = draft.merchants.getValue(localKey)
        val chosenContacts = selection.selectedContactsByChangeKey[change.changeKey]
        nextMerchants += draftMerchant.normalizedForPartialComparison(chosenContacts)
        nextEntryIds += null
        addedLocalKeys += localKey
        if (hasEntrySources) {
            nextEntrySources += draft.sourceEntryIds[localKey].orEmpty()
        }
    }

    // Recommendations
    val baseRecs = baseContent.recommendations.normalizedPublic()
    val draftRecById = draft.recommendations.normalizedPublic().associateBy { it.id }
    val nextRecs = mutableListOf<ListRecommendation>()
    baseRecs.forEach { rec ->
        if (PartialChangeKeys.recommendationRemoved(rec.id) in validRemoved) return@forEach
        if (PartialChangeKeys.recommendationModified(rec.id) in validModified) {
            nextRecs += draftRecById.getValue(rec.id)
        } else {
            nextRecs += rec
        }
    }
    diff.added.filter { it.entryType == PartialEntryType.RECOMMENDATION && it.changeKey in validAdded }.forEach { change ->
        val recId = requireNotNull(change.recommendationId)
        nextRecs += draftRecById.getValue(recId)
    }

    require(nextMerchants.isNotEmpty() || nextRecs.isNotEmpty()) { "提交后的食单不能为空" }

    val nextScope = if (PartialMetadataField.SCOPE in validMetadata) draft.scope() else baseContent.normalizedScope()
    val nextName = if (PartialMetadataField.NAME in validMetadata) draft.name else baseContent.name
    val nextNote = if (PartialMetadataField.NOTE in validMetadata) draft.note else baseContent.note
    val nextThemes = if (PartialMetadataField.THEMES in validMetadata) {
        normalizeThemes(draft.themes)
    } else {
        normalizeThemes(baseContent.themes)
    }
    val nextCover = if (PartialMetadataField.COVER in validMetadata) draft.cover else baseContent.cover

    // 只提交勾选的章节改动。商家删减后重新计算公开序号，避免把其他章节或未选的本机键带入投稿。
    val localByEntry = draft.entryIds.entries.associate { it.value to it.key }
    val baseKeys = baseWork.entryIds.map { localByEntry[it] ?: it }
    val organization = if (PartialMetadataField.ORGANIZATION in validMetadata) draft else
        draft.copy(recommendations = baseContent.recommendations).withOrganization(baseContent, baseKeys)
    val keys = nextEntryIds.filterNotNull().map { localByEntry[it] ?: it } + addedLocalKeys
    val publicSections = organization.publicSectionNames(keys, nextRecs)
    val keyPositions = keys.withIndex().associate { it.value to it.index }
    val recTokens = nextRecs.mapTo(mutableSetOf()) { "r:${it.id}" }
    val order = organization.entryOrder.mapNotNull { token ->
        when {
            token.startsWith("m:") -> keyPositions[token.removePrefix("m:")]?.let { "m:$it" }
            token in recTokens -> token
            else -> null
        }
    }.distinct()
    val submission = Submission(
        school = nextScope.school,
        campus = nextScope.campus,
        name = nextName,
        author = baseContent.author.ifBlank { nickname },
        note = nextNote,
        merchants = nextMerchants.mapIndexed { index, merchant ->
            merchant.copy(section = organization.merchantSections[keys[index]]?.trim()?.takeIf { it in publicSections })
        },
        sections = publicSections,
        entryOrder = order,
        schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current,
        derivedFrom = baseContent.derivedFrom,
        entrySources = if (hasEntrySources) nextEntrySources else emptyList(),
        themes = nextThemes,
        cover = nextCover,
        recommendations = nextRecs.map { rec ->
            rec.copy(section = organization.recommendationSections[rec.id]?.trim()?.takeIf { it in publicSections })
        },
        scopeKind = nextScope.kind.takeIf { it != SCOPE_SINGLE_CAMPUS },
        scopeTargets = nextScope.targets.takeIf { nextScope.kind == SCOPE_MULTI_CAMPUS },
        region = nextScope.region.takeIf { nextScope.kind == SCOPE_REGION && it.isNotBlank() },
        minScopeVersion = nextScope.minScopeVersion,
    )

    return PartialSubmissionPayload(
        workId = baseWork.id,
        baseVersion = baseWork.contentVersion,
        submission = submission,
        entryIds = nextEntryIds,
        addedLocalKeys = addedLocalKeys,
        hasRevisionDetails = true,
    )
}

/**
 * 部分提交发布成功后，仅清除已提交改动，并将未提交改动变基到新版本 [updatedWork]；
 * 若新版本尚未发布（例如进入人工审核 pending），保持原草稿不变。
 */
fun rebaseRemainingDraft(
    baseWork: AuthorWork,
    draft: CampusListDraft,
    selection: PartialSubmissionSelection,
    updatedWork: AuthorWork,
    addedLocalKeys: List<String> = emptyList(),
    nickname: String = draft.author,
): PartialRebaseResult {
    require(draft.workId == baseWork.id) { "草稿与目标作品不匹配" }
    if (updatedWork.status != "published" || updatedWork.contentVersion <= baseWork.contentVersion) {
        return PartialRebaseResult(
            remainingDraft = draft,
            remainingDiff = computePartialRevisionDiff(baseWork, draft, nickname),
            draftCleared = false,
            rebased = false,
        )
    }

    val diff = computePartialRevisionDiff(baseWork, draft, nickname)
    val validAdded = diff.added.map { it.changeKey }.toSet() intersect selection.addedKeys
    val validModified = diff.modified.map { it.changeKey }.toSet() intersect selection.modifiedKeys
    val validRemoved = diff.removed.map { it.changeKey }.toSet() intersect selection.removedKeys
    val validMetadata = diff.metadataChanges.map { it.field }.toSet() intersect selection.metadataFields

    val baseEntrySet = baseWork.entryIds.toSet()
    val newServerEntryIds = updatedWork.entryIds.filter { it !in baseEntrySet }
    require(newServerEntryIds.size == addedLocalKeys.size) { "服务端返回的新增条目数与本地提交不一致" }
    val addedEntryToLocalKey = newServerEntryIds.zip(addedLocalKeys).toMap()

    val draftByEntryId = draft.merchants.entries.mapNotNull { (localKey, merchant) ->
        val entryId = draft.entryIds[localKey] ?: return@mapNotNull null
        entryId to (localKey to merchant)
    }.toMap()
    val uncheckedRemovedEntries = diff.removed
        .filter { it.entryType == PartialEntryType.MERCHANT && it.changeKey !in validRemoved }
        .mapNotNull { it.entryId }
        .toSet()

    val rebasedMerchants = linkedMapOf<String, RulePackMerchant>()
    val rebasedEntryIds = linkedMapOf<String, String>()
    val rebasedSourceEntryIds = linkedMapOf<String, String>()

    updatedWork.entryIds.zip(updatedWork.content.merchants).forEachIndexed { index, (entryId, publishedMerchant) ->
        if (entryId in uncheckedRemovedEntries) {
            // 未勾选的删除继续保留在草稿中（不把商家加回草稿）。
            return@forEachIndexed
        }
        val sourceId = updatedWork.content.entrySources.getOrNull(index)?.takeIf { it.isNotBlank() }
        val localKey: String
        val nextMerchant: RulePackMerchant
        when {
            entryId in addedEntryToLocalKey -> {
                localKey = addedEntryToLocalKey.getValue(entryId)
                nextMerchant = publishedMerchant
            }
            entryId in draftByEntryId -> {
                val (existingLocalKey, draftMerchant) = draftByEntryId.getValue(entryId)
                localKey = existingLocalKey
                nextMerchant = if (PartialChangeKeys.merchantModified(entryId) in validModified) {
                    publishedMerchant
                } else {
                    draftMerchant
                }
            }
            else -> {
                localKey = entryId
                nextMerchant = publishedMerchant
            }
        }
        rebasedMerchants[localKey] = nextMerchant.copy(section = null)
        rebasedEntryIds[localKey] = entryId
        if (sourceId != null) {
            rebasedSourceEntryIds[localKey] = sourceId
        } else {
            draft.sourceEntryIds[localKey]?.let { rebasedSourceEntryIds[localKey] = it }
        }
    }

    // 保留未勾选的新增商家（无 entryId）。
    draft.merchants.forEach { (localKey, draftMerchant) ->
        val entryId = draft.entryIds[localKey]
        if (entryId == null && PartialChangeKeys.merchantAdded(localKey) !in validAdded) {
            rebasedMerchants[localKey] = draftMerchant
            draft.sourceEntryIds[localKey]?.let { rebasedSourceEntryIds[localKey] = it }
        }
    }

    // Recommendations
    val updatedRecs = updatedWork.content.recommendations.normalizedPublic()
    val draftRecs = draft.recommendations.normalizedPublic()
    val draftRecById = draftRecs.associateBy { it.id }
    val uncheckedRemovedRecIds = diff.removed
        .filter { it.entryType == PartialEntryType.RECOMMENDATION && it.changeKey !in validRemoved }
        .mapNotNull { it.recommendationId }
        .toSet()

    val rebasedRecs = mutableListOf<ListRecommendation>()
    val seenRecIds = mutableSetOf<String>()
    updatedRecs.forEach { rec ->
        if (rec.id in uncheckedRemovedRecIds) return@forEach
        seenRecIds += rec.id
        rebasedRecs += if (PartialChangeKeys.recommendationModified(rec.id) in validModified || rec.id !in draftRecById) {
            rec
        } else {
            draftRecById.getValue(rec.id)
        }
    }
    draftRecs.forEach { rec ->
        if (rec.id !in seenRecIds && PartialChangeKeys.recommendationAdded(rec.id) !in validAdded) {
            rebasedRecs += rec
        }
    }

    val updatedScope = updatedWork.content.normalizedScope()
    val rebasedScope = if (PartialMetadataField.SCOPE in validMetadata) updatedScope else draft.scope()

    val rebasedDraft = draft.copy(
        name = if (PartialMetadataField.NAME in validMetadata) updatedWork.content.name else draft.name,
        note = if (PartialMetadataField.NOTE in validMetadata) updatedWork.content.note else draft.note,
        themes = if (PartialMetadataField.THEMES in validMetadata) updatedWork.content.themes else draft.themes,
        cover = if (PartialMetadataField.COVER in validMetadata) updatedWork.content.cover else draft.cover,
        school = rebasedScope.school,
        campus = rebasedScope.campus,
        scopeKind = rebasedScope.kind,
        scopeTargets = rebasedScope.targets,
        region = rebasedScope.region,
        merchants = rebasedMerchants,
        entryIds = rebasedEntryIds,
        sourceEntryIds = rebasedSourceEntryIds,
        recommendations = rebasedRecs.map { it.copy(section = null) },
        baseVersion = updatedWork.contentVersion,
        hasRevisionDetails = true,
    )

    val remainingDiff = computePartialRevisionDiff(updatedWork, rebasedDraft, nickname)
    return if (remainingDiff.isEmpty) {
        PartialRebaseResult(
            remainingDraft = null,
            remainingDiff = remainingDiff,
            draftCleared = true,
            rebased = true,
        )
    } else {
        PartialRebaseResult(
            remainingDraft = rebasedDraft,
            remainingDiff = remainingDiff,
            draftCleared = false,
            rebased = true,
        )
    }
}

/**
 * 端到端执行部分提交：
 * - 冲突、校验失败、网络异常或人工审核等待时，始终完整保留本地草稿且绝不静默覆盖线上版本；
 * - 发布成功后按未提交改动变基草稿（无剩余改动时自动清理草稿）。
 */
suspend fun submitPartialRevision(
    authorAccount: AuthorAccount,
    draftStore: CampusListDraftStore,
    owner: String,
    nickname: String,
    baseWork: AuthorWork,
    draft: CampusListDraft,
    selection: PartialSubmissionSelection,
    ruleSyncService: CampusRuleSyncService? = null,
): PartialSubmitOutcome {
    if (draft.workId != baseWork.id || draft.baseVersion != baseWork.contentVersion) {
        return PartialSubmitOutcome.Conflict("线上版本已变化，请刷新后再核对本机修改", draft)
    }
    if (baseWork.status !in setOf("published", "returned")) {
        return PartialSubmitOutcome.Conflict("当前作品状态不支持提交修订", draft)
    }
    val payload = try {
        buildPartialSubmission(baseWork, draft, selection, nickname)
    } catch (error: IllegalArgumentException) {
        return PartialSubmitOutcome.Failed(error.message ?: "部分提交参数无效", draft)
    }

    return try {
        val updated = authorAccount.submitPartial(owner, payload)
        val rebase = rebaseRemainingDraft(
            baseWork = baseWork,
            draft = draft,
            selection = selection,
            updatedWork = updated,
            addedLocalKeys = payload.addedLocalKeys,
            nickname = nickname,
        )
        if (updated.status == "published" && rebase.rebased) {
            if (rebase.draftCleared) {
                draftStore.delete(draft.id)
            } else {
                draftStore.save(requireNotNull(rebase.remainingDraft))
            }
            if (ruleSyncService != null) {
                if (payload.addedLocalKeys.isNotEmpty()) {
                    // 部分提交可能跳过或重排旧条目，只绑定此次新增的服务端 ID。
                    val newIds = updated.entryIds.filterNot { it in baseWork.entryIds }
                    ruleSyncService.recordSubmittedWork(owner, draft, updated, newIds.zip(payload.addedLocalKeys).toMap())
                }
                val existingWorks = runCatching { authorAccount.works(owner) }.getOrNull()
                if (existingWorks != null) {
                    ruleSyncService.syncWorks(owner, existingWorks)
                }
            }
            PartialSubmitOutcome.Published(updated, rebase)
        } else {
            PartialSubmitOutcome.PendingReview(updated, draft)
        }
    } catch (error: CampusServiceError) {
        if (error.status == 409) {
            PartialSubmitOutcome.Conflict("线上版本或状态已变化，请刷新后再核对本机修改", draft)
        } else {
            val msg = formatCampusValidationError(
                error = error,
                merchants = payload.submission.merchants,
                recommendations = payload.submission.recommendations,
                suffix = "，已保留本机修改",
            )
            PartialSubmitOutcome.Failed(msg, draft)
        }
    } catch (_: Exception) {
        PartialSubmitOutcome.Failed("网络异常，已保留本机修改", draft)
    }
}
