package com.campuseats.campus

import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.BackupService
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.describeRule
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ShareableField(val label: String) {
    BASIC_INFO("基本资料"),
    BOOKING_WINDOWS("预订窗口"),
    PICKUP_POINTS("取餐点"),
    RULE_NOTE("发团规律说明"),
    OPEN_KEYWORDS("开团词"),
    STOP_KEYWORDS("停接词"),
    BLOCK_KEYWORDS("屏蔽词"),
    TRIGGER_CONDITIONS("触发条件"),
    CONTACTS("联系方式"),
    MESSAGE_ACCESS("消息获取建议"),
}

@Serializable
data class ShareableMerchantSnapshot(
    val name: String,
    val supplyMode: String,
    val aliases: List<String> = emptyList(),
    val ruleNote: String = "",
    val bookingWindowRules: List<BookingWindowRule> = emptyList(),
    val pickupPoints: List<String> = emptyList(),
    val openKeywords: List<String> = emptyList(),
    val stopKeywords: List<String> = emptyList(),
    val blockKeywords: List<String> = emptyList(),
    val triggerAtAll: Boolean = false,
    val triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
    val contacts: List<RulePackContact> = emptyList(),
    val messageAccess: MessageAccessAdvice? = null,
) {
    fun canonicalFieldValue(field: ShareableField): String = when (field) {
        ShareableField.BASIC_INFO -> syncJson.encodeToString(
            BasicInfoPayload(name, supplyMode, aliases),
        )
        ShareableField.BOOKING_WINDOWS -> syncJson.encodeToString(bookingWindowRules)
        ShareableField.PICKUP_POINTS -> syncJson.encodeToString(pickupPoints)
        ShareableField.RULE_NOTE -> ruleNote
        ShareableField.OPEN_KEYWORDS -> syncJson.encodeToString(openKeywords)
        ShareableField.STOP_KEYWORDS -> syncJson.encodeToString(stopKeywords)
        ShareableField.BLOCK_KEYWORDS -> syncJson.encodeToString(blockKeywords)
        ShareableField.TRIGGER_CONDITIONS -> syncJson.encodeToString(
            TriggerPayload(triggerAtAll, triggerAttachments),
        )
        ShareableField.CONTACTS -> syncJson.encodeToString(contacts)
        ShareableField.MESSAGE_ACCESS -> syncJson.encodeToString(messageAccess?.normalized())
    }

    fun formatField(field: ShareableField): String = when (field) {
        ShareableField.BASIC_INFO -> buildList {
            add(name)
            runCatching { SupplyMode.fromCode(supplyMode).displayName }.getOrNull()?.let { add(it) }
            if (aliases.isNotEmpty()) add("别名 ${aliases.joinToString("、")}")
        }.joinToString(" · ")
        ShareableField.BOOKING_WINDOWS -> if (bookingWindowRules.isEmpty()) {
            "无"
        } else {
            bookingWindowRules.joinToString("；") { rule ->
                "${rule.syncRepeatLabel()} · ${describeRule(rule)}"
            }
        }
        ShareableField.PICKUP_POINTS -> pickupPoints.joinToString("、").ifEmpty { "无" }
        ShareableField.RULE_NOTE -> ruleNote.ifEmpty { "无" }
        ShareableField.OPEN_KEYWORDS -> openKeywords.joinToString("、").ifEmpty { "无" }
        ShareableField.STOP_KEYWORDS -> stopKeywords.joinToString("、").ifEmpty { "无" }
        ShareableField.BLOCK_KEYWORDS -> blockKeywords.joinToString("、").ifEmpty { "无" }
        ShareableField.TRIGGER_CONDITIONS -> buildList {
            if (triggerAtAll) add("@所有人")
            triggerAttachments.forEach { add(it.displayName) }
        }.joinToString("、").ifEmpty { "无" }
        ShareableField.CONTACTS -> if (contacts.isEmpty()) {
            "无"
        } else {
            contacts.joinToString("；") { contact ->
                buildList {
                    if (contact.wechatId.isNotEmpty()) add("微信号 ${contact.wechatId}")
                    if (contact.phone.isNotEmpty()) add("电话 ${contact.phone}")
                    if (contact.joinInstructions.isNotEmpty()) add("文字说明 ${contact.joinInstructions}")
                }.joinToString(" / ")
            }
        }
        ShareableField.MESSAGE_ACCESS -> messageAccess?.normalized()?.let { advice ->
            buildList {
                advice.options.forEach { add(MessageAccessAdviceOptions.label(it)) }
                if (advice.note.isNotBlank()) add("补充：${advice.note}")
            }.joinToString("；").ifEmpty { "无" }
        } ?: "无"
    }

    fun withFieldsFrom(other: ShareableMerchantSnapshot, fields: Set<ShareableField>): ShareableMerchantSnapshot {
        var result = this
        for (field in fields) {
            result = when (field) {
                ShareableField.BASIC_INFO -> result.copy(
                    name = other.name,
                    supplyMode = other.supplyMode,
                    aliases = other.aliases,
                )
                ShareableField.BOOKING_WINDOWS -> result.copy(bookingWindowRules = other.bookingWindowRules)
                ShareableField.PICKUP_POINTS -> result.copy(pickupPoints = other.pickupPoints)
                ShareableField.RULE_NOTE -> result.copy(ruleNote = other.ruleNote)
                ShareableField.OPEN_KEYWORDS -> result.copy(openKeywords = other.openKeywords)
                ShareableField.STOP_KEYWORDS -> result.copy(stopKeywords = other.stopKeywords)
                ShareableField.BLOCK_KEYWORDS -> result.copy(blockKeywords = other.blockKeywords)
                ShareableField.TRIGGER_CONDITIONS -> result.copy(
                    triggerAtAll = other.triggerAtAll,
                    triggerAttachments = other.triggerAttachments,
                )
                ShareableField.CONTACTS -> result.copy(contacts = other.contacts)
                ShareableField.MESSAGE_ACCESS -> result.copy(messageAccess = other.messageAccess)
            }
        }
        return result
    }

    fun applyFields(target: RulePackMerchant, fields: Set<ShareableField>): RulePackMerchant {
        val current = fromWorkMerchant(target)
        val merged = current.withFieldsFrom(this, fields)
        val nextTemplates = if (fields.any {
                it == ShareableField.OPEN_KEYWORDS ||
                    it == ShareableField.STOP_KEYWORDS ||
                    it == ShareableField.BLOCK_KEYWORDS ||
                    it == ShareableField.TRIGGER_CONDITIONS
            }
        ) {
            val hasAnyRule = merged.triggerAtAll ||
                merged.triggerAttachments.isNotEmpty() ||
                merged.openKeywords.isNotEmpty() ||
                merged.stopKeywords.isNotEmpty() ||
                merged.blockKeywords.isNotEmpty()
            if (!hasAnyRule) {
                emptyList()
            } else {
                val refName = target.groupTemplates.firstOrNull()?.referenceName?.ifBlank { "参考规则 1" } ?: "参考规则 1"
                listOf(
                    GroupRuleTemplate(
                        referenceName = refName,
                        triggerAtAll = merged.triggerAtAll,
                        triggerAttachments = merged.triggerAttachments,
                        triggerKeywords = merged.openKeywords,
                        open = merged.openKeywords,
                        stop = merged.stopKeywords,
                        block = merged.blockKeywords,
                    ),
                )
            }
        } else {
            target.groupTemplates
        }
        return target.copy(
            name = if (ShareableField.BASIC_INFO in fields) merged.name else target.name,
            supplyMode = if (ShareableField.BASIC_INFO in fields) merged.supplyMode else target.supplyMode,
            aliases = if (ShareableField.BASIC_INFO in fields) merged.aliases else target.aliases,
            channels = emptyList(),
            ruleNote = if (ShareableField.RULE_NOTE in fields) merged.ruleNote.ifBlank { null } else target.ruleNote,
            bookingWindowRules = if (ShareableField.BOOKING_WINDOWS in fields) {
                merged.bookingWindowRules.mapIndexed { index, rule -> rule.copy(id = "r$index") }
            } else {
                target.bookingWindowRules
            },
            pickupPoints = if (ShareableField.PICKUP_POINTS in fields) merged.pickupPoints else target.pickupPoints,
            groupTemplates = nextTemplates,
            contacts = if (ShareableField.CONTACTS in fields) merged.contacts else target.contacts,
            messageAccess = if (ShareableField.MESSAGE_ACCESS in fields) merged.messageAccess?.normalized() else target.messageAccess,
        )
    }

    companion object {
        fun fromLocal(choice: RulePackChoice): ShareableMerchantSnapshot = fromParts(
            merchant = choice.merchant,
            pickupPoints = choice.availablePoints,
            contacts = choice.availableContacts,
        )

        fun fromWorkMerchant(merchant: RulePackMerchant): ShareableMerchantSnapshot = fromParts(
            merchant = merchant,
            pickupPoints = merchant.pickupPoints,
            contacts = merchant.contacts,
        )

        private fun fromParts(
            merchant: RulePackMerchant,
            pickupPoints: List<String>,
            contacts: List<RulePackContact>,
        ): ShareableMerchantSnapshot {
            val templates = merchant.groupTemplates
            val open = templates.flatMap { it.open.ifEmpty { it.triggerKeywords } }.cleanSorted()
            val stop = templates.flatMap { it.stop }.cleanSorted()
            val block = templates.flatMap { it.block }.cleanSorted()
            val triggerAtAll = templates.any { it.triggerAtAll }
            val triggerAttachments = templates.flatMap { it.triggerAttachments }
                .distinct()
                .sortedBy { it.ordinal }
            val canonicalWindows = merchant.bookingWindowRules.map { rule ->
                rule.copy(
                    id = "",
                    weekDays = if (rule.repeat == BookingRepeat.WEEKLY) rule.weekDays.distinct().sorted() else emptyList(),
                    monthDays = if (rule.repeat == BookingRepeat.MONTHLY) rule.monthDays.distinct().sorted() else emptyList(),
                )
            }.sortedWith(
                compareBy<BookingWindowRule>(
                    { it.slot.ordinal },
                    { it.repeat.ordinal },
                    { it.weekDays.joinToString(",") },
                    { it.monthDays.joinToString(",") },
                    { it.openDayOffset },
                    { it.openMinuteOfDay ?: -1 },
                    { it.cutoffDayOffset },
                    { it.cutoffMinuteOfDay ?: -1 },
                    { it.pickupMinuteOfDay ?: -1 },
                ),
            )
            val canonicalContacts = contacts.map { contact ->
                RulePackContact(
                    wechatId = contact.wechatId.trim(),
                    phone = contact.phone.trim(),
                    qrBase64 = "",
                    joinInstructions = contact.joinInstructions.trim(),
                )
            }.filterNot {
                it.wechatId.isEmpty() && it.phone.isEmpty() && it.joinInstructions.isEmpty()
            }.distinct().sortedWith(
                compareBy<RulePackContact>(
                    { it.wechatId },
                    { it.phone },
                    { it.joinInstructions },
                ),
            )
            return ShareableMerchantSnapshot(
                name = merchant.name.trim(),
                supplyMode = merchant.supplyMode,
                aliases = merchant.aliases.cleanSorted(),
                ruleNote = merchant.ruleNote?.trim().orEmpty(),
                bookingWindowRules = canonicalWindows,
                pickupPoints = pickupPoints.cleanSorted(),
                openKeywords = open,
                stopKeywords = stop,
                blockKeywords = block,
                triggerAtAll = triggerAtAll,
                triggerAttachments = triggerAttachments,
                contacts = canonicalContacts,
                messageAccess = merchant.messageAccess?.normalized(),
            )
        }
    }
}

@Serializable
private data class BasicInfoPayload(
    val name: String,
    val supplyMode: String,
    val aliases: List<String>,
)

@Serializable
private data class TriggerPayload(
    val triggerAtAll: Boolean,
    val triggerAttachments: List<TriggerAttachmentKind>,
)

data class FieldSyncDiff(
    val field: ShareableField,
    val originalValue: String,
    val currentValue: String,
    val stagedInDraft: Boolean,
    val conflict: String? = null,
    internal val canonicalValue: String = currentValue,
)

data class MerchantSyncDiff(
    val entryId: String,
    val localMerchantId: String,
    val merchantName: String,
    val fields: List<FieldSyncDiff>,
)

data class WorkSyncDiff(
    val work: AuthorWork,
    val merchants: List<MerchantSyncDiff>,
    val existingDraftId: String?,
) {
    val fieldCount: Int get() = merchants.sumOf { it.fields.size }
}

data class SyncSelectionKey(
    val workId: String,
    val entryId: String,
    val field: ShareableField,
)

data class RuleSyncHint(
    val affectedWorkCount: Int,
    val affectedWorkNames: List<String>,
)

data class StagedWorkReview(
    val draft: CampusListDraft,
    val work: AuthorWork,
    val changedMerchantCount: Int,
    val changeSummary: String,
    val changedFieldLabels: List<String>,
    val changedContactsByMerchantIndex: Map<Int, List<RulePackContact>>,
    val requiresManualReview: Boolean,
    val canSubmitNow: Boolean,
    val blockedReason: String? = null,
)

data class BatchSubmitItemResult(
    val workId: String,
    val workName: String,
    val outcome: Outcome,
    val updatedWork: AuthorWork? = null,
    val message: String,
) {
    enum class Outcome { PUBLISHED, PENDING_REVIEW, FAILED }
}

@Serializable
data class AuthorWorkSyncRecord(
    val owner: String,
    val work: AuthorWork,
    val entryToMerchant: Map<String, String> = emptyMap(),
    val baselineByEntry: Map<String, ShareableMerchantSnapshot> = emptyMap(),
    val skippedFingerprints: Map<String, String> = emptyMap(),
)

@Serializable
private data class OwnerSyncState(
    val records: List<AuthorWorkSyncRecord> = emptyList(),
)

class CampusRuleSyncStore(private val directory: File) {
    private val ioLock = Mutex()

    suspend fun load(owner: String): List<AuthorWorkSyncRecord> = ioLock.withLock {
        withContext(Dispatchers.IO) {
            val file = ownerFile(owner)
            if (!file.isFile) return@withContext emptyList()
            runCatching { syncJson.decodeFromString<OwnerSyncState>(file.readText()).records }
                .getOrDefault(emptyList())
        }
    }

    suspend fun save(owner: String, records: List<AuthorWorkSyncRecord>) = ioLock.withLock {
        withContext(Dispatchers.IO) {
            directory.mkdirs()
            val target = ownerFile(owner)
            val temp = File.createTempFile("sync", ".tmp", directory)
            try {
                temp.writeText(syncJson.encodeToString(OwnerSyncState(records)))
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                temp.delete()
            }
            Unit
        }
    }

    private fun ownerFile(owner: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(owner.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.json")
    }
}

class CampusRuleSyncService(
    private val backupService: BackupService,
    private val authorAccount: AuthorAccount,
    private val draftStore: CampusListDraftStore,
    private val syncStore: CampusRuleSyncStore,
) {
    private val lock = Mutex()
    private val lastHintedSnapshots = mutableMapOf<String, MutableMap<String, ShareableMerchantSnapshot>>()

    suspend fun recordSubmittedWork(
        owner: String,
        draft: CampusListDraft,
        submitted: AuthorWork,
        additionsByEntry: Map<String, String>? = null,
    ) = lock.withLock {
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val existingRecords = syncStore.load(owner).toMutableList()
        val previous = existingRecords.firstOrNull { it.work.id == submitted.id }

        val draftKeys = draft.orderedMerchantKeys()
        val nextLinks = linkedMapOf<String, String>()
        submitted.entryIds.forEachIndexed { index, entryId ->
            val draftKey = if (additionsByEntry == null) draftKeys.getOrNull(index) else additionsByEntry[entryId]
            val resolvedLocalId = when {
                draftKey != null && draftKey in localById -> draftKey
                draftKey != null && previous?.entryToMerchant?.get(draftKey) != null ->
                    previous.entryToMerchant.getValue(draftKey)
                previous?.entryToMerchant?.get(entryId) != null ->
                    previous.entryToMerchant.getValue(entryId)
                else -> null
            }
            if (resolvedLocalId != null) {
                nextLinks[entryId] = resolvedLocalId
            }
        }

        val nextBaselines = linkedMapOf<String, ShareableMerchantSnapshot>()
        val nextSkipped = previous?.skippedFingerprints.orEmpty().toMutableMap()
        submitted.entryIds.zip(submitted.content.merchants).forEach { (entryId, workMerchant) ->
            val localId = nextLinks[entryId] ?: return@forEach
            val localSnapshot = localById[localId] ?: return@forEach
            val workSnapshot = ShareableMerchantSnapshot.fromWorkMerchant(workMerchant)
            val prevBaseline = previous?.takeIf { it.entryToMerchant[entryId] == localId }?.baselineByEntry?.get(entryId)
            if (prevBaseline == null) {
                nextBaselines[entryId] = localSnapshot
            } else {
                var mergedBaseline: ShareableMerchantSnapshot = prevBaseline
                for (field in ShareableField.entries) {
                    val localVal = localSnapshot.canonicalFieldValue(field)
                    val workVal = workSnapshot.canonicalFieldValue(field)
                    if (localVal == workVal) {
                        mergedBaseline = mergedBaseline.withFieldsFrom(localSnapshot, setOf(field))
                        nextSkipped.remove(skipKey(entryId, field))
                    }
                }
                nextBaselines[entryId] = mergedBaseline
            }
        }

        val updatedRecord = AuthorWorkSyncRecord(
            owner = owner,
            work = submitted,
            entryToMerchant = nextLinks,
            baselineByEntry = nextBaselines,
            skippedFingerprints = nextSkipped,
        )
        val replaceIdx = existingRecords.indexOfFirst { it.work.id == submitted.id }
        if (replaceIdx >= 0) existingRecords[replaceIdx] = updatedRecord else existingRecords.add(0, updatedRecord)
        syncStore.save(owner, existingRecords)

        val ownerHints = lastHintedSnapshots.getOrPut(owner) { mutableMapOf() }
        nextLinks.values.forEach { localId ->
            localById[localId]?.let { ownerHints[localId] = it }
        }
    }

    suspend fun syncWorks(owner: String, works: List<AuthorWork>) = lock.withLock {
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val existingById = syncStore.load(owner).associateBy { it.work.id }
        val nextRecords = works.map { work ->
            val previous = existingById[work.id]
            // 并发刷新可能比自动更新更早发出；旧响应不能回退已确认的新版本。
            if (previous != null && work.status == "published" && previous.work.contentVersion > work.contentVersion) return@map previous
            // 同名与别名只表示相似，不能作为把本机变更发布到线上的授权。
            val links = previous?.entryToMerchant.orEmpty().filter { (entry, id) ->
                entry in work.entryIds && id in localById
            }
            val cleanedSkips = previous?.skippedFingerprints.orEmpty().filterKeys { key ->
                val entryId = key.substringBefore(':')
                val field = runCatching { ShareableField.valueOf(key.substringAfter(':')) }.getOrNull()
                    ?: return@filterKeys false
                val idx = work.entryIds.indexOf(entryId)
                if (idx < 0) return@filterKeys false
                val localId = links[entryId] ?: return@filterKeys false
                val localSnap = localById[localId] ?: return@filterKeys false
                val workSnap = ShareableMerchantSnapshot.fromWorkMerchant(work.content.merchants[idx])
                localSnap.canonicalFieldValue(field) != workSnap.canonicalFieldValue(field)
            }
            AuthorWorkSyncRecord(
                owner = owner,
                work = work,
                entryToMerchant = links,
                baselineByEntry = previous?.baselineByEntry.orEmpty().filterKeys { it in links },
                skippedFingerprints = cleanedSkips,
            )
        }
        syncStore.save(owner, nextRecords)
        val ownerHints = lastHintedSnapshots.getOrPut(owner) { mutableMapOf() }
        nextRecords.forEach { record ->
            record.entryToMerchant.forEach { (entryId, localId) ->
                if (localId !in ownerHints) {
                    val idx = record.work.entryIds.indexOf(entryId)
                    val seed = record.baselineByEntry[entryId]
                        ?: record.work.content.merchants.getOrNull(idx)?.let(ShareableMerchantSnapshot::fromWorkMerchant)
                    if (seed != null) ownerHints[localId] = seed
                }
            }
        }
    }

    /** 只提交本人已发布食单中有稳定本机关联的变更。失败不推进基线，下次保存或刷新时重试。 */
    suspend fun syncPublished(owner: String): Int = lock.withLock {
        if (authorAccount.author.value?.id != owner) return@withLock 0
        val records = syncStore.load(owner).toMutableList()
        if (records.none { it.owner == owner && it.work.status == "published" && it.entryToMerchant.isNotEmpty() }) {
            return@withLock 0
        }
        val choices = backupService.rulePackCatalog().choices.filterNot { it.isArchived }
        val local = choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val managed = choices.associate {
            it.id to ShareableMerchantSnapshot.fromLocal(it.copy(availableContacts = it.locallyManagedContacts)).contacts
        }
        var count = 0
        for ((index, record) in records.withIndex()) {
            if (authorAccount.author.value?.id != owner) break
            val work = record.work
            if (record.owner != owner || work.status != "published" || work.contentVersion < 1) continue
            val patch = record.publishedMerchantPatch(local, managed) ?: continue
            val updated = try {
                authorAccount.submitPartial(owner, patch.payload)
            } catch (error: IOException) {
                if (error is CampusServiceError && error.status in setOf(401, 429)) break
                continue
            }
            if (updated.id != work.id || updated.entryIds != work.entryIds ||
                updated.content.merchants.size != work.entryIds.size
            ) continue
            if (updated.status != "published") {
                records[index] = record.copy(work = updated)
                syncStore.save(owner, records)
                continue
            }
            if (updated.contentVersion <= work.contentVersion) continue
            // 网络往返期间可能已继续编辑或删除。只在原版本上合并未被作者另行改动的字段。
            for (draft in draftStore.list()) {
                if (draft.owner != owner || draft.workId != work.id || draft.baseVersion != work.contentVersion) continue
                draftStore.updateIfPresent(draft.id) { latest -> patch.rebase(latest, owner, work, updated) }
            }
            records[index] = record.copy(work = updated, baselineByEntry = patch.baselines)
            syncStore.save(owner, records)
            count++
        }
        count
    }

    suspend fun evaluateLocalChanges(owner: String? = authorAccount.author.value?.id): RuleSyncHint? = lock.withLock {
        val activeOwner = owner ?: return@withLock null
        val records = syncStore.load(activeOwner).filter { it.work.status != "removed" }
        if (records.isEmpty()) return@withLock null
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val ownerHints = lastHintedSnapshots.getOrPut(activeOwner) { mutableMapOf() }

        val linkedMerchantIds = records.flatMap { it.entryToMerchant.values }.toSet()
        val changedMerchantIds = mutableSetOf<String>()

        for (localId in linkedMerchantIds) {
            val current = localById[localId] ?: continue
            val previous = ownerHints[localId] ?: seedSnapshotForMerchant(localId, records)
            if (previous == null) {
                ownerHints[localId] = current
                continue
            }
            if (current != previous) {
                ownerHints[localId] = current
                changedMerchantIds += localId
            }
        }
        if (changedMerchantIds.isEmpty()) return@withLock null

        val drafts = draftStore.list().filter { it.owner == activeOwner }
        val diffs = computePendingDiffs(records, localById, drafts)
        val affected = diffs.filter { workDiff ->
            workDiff.merchants.any { it.localMerchantId in changedMerchantIds }
        }
        if (affected.isEmpty()) return@withLock null
        RuleSyncHint(
            affectedWorkCount = affected.size,
            affectedWorkNames = affected.map { it.work.content.name },
        )
    }

    suspend fun pendingDiffs(owner: String, savedMerchantId: String? = null): List<WorkSyncDiff> = lock.withLock {
        val records = syncStore.load(owner).filter { it.work.status != "removed" }
        if (records.isEmpty()) return@withLock emptyList()
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val drafts = draftStore.list().filter { it.owner == owner }
        // Avoid repeating this editor hint on the next unrelated quick save.
        if (savedMerchantId != null) {
            localById[savedMerchantId]?.let { lastHintedSnapshots.getOrPut(owner) { mutableMapOf() }[savedMerchantId] = it }
        }
        computePendingDiffs(records, localById, drafts)
    }

    suspend fun stageIntoDrafts(
        owner: String,
        selections: Set<SyncSelectionKey>,
        reviewed: List<WorkSyncDiff>? = null,
    ): List<CampusListDraft> = lock.withLock {
        if (selections.isEmpty()) return@withLock emptyList()
        val records = syncStore.load(owner).filter { it.work.status != "removed" }.associateBy { it.work.id }
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val existingDrafts = draftStore.list().filter { it.owner == owner }
        val pending = computePendingDiffs(records.values.toList(), localById, existingDrafts)
        if (reviewed != null) {
            val targets = selections.map { it.workId }.toSet()
            check(authorAccount.author.value?.id == owner)
            check(pending.filter { it.work.id in targets } == reviewed.filter { it.work.id in targets })
        }
        val allowed = pending.flatMap { diff ->
            diff.merchants.flatMap { merchant ->
                merchant.fields.filter { it.conflict == null }.map {
                    SyncSelectionKey(diff.work.id, merchant.entryId, it.field)
                }
            }
        }.toSet()
        check(allowed.containsAll(selections))
        val staged = mutableListOf<CampusListDraft>()

        selections.groupBy { it.workId }.forEach { (workId, workSelections) ->
            val record = records[workId] ?: return@forEach
            val work = record.work
            val fieldsByEntry = workSelections.groupBy({ it.entryId }, { it.field })
                .mapValues { it.value.toSet() }
            val existingDraft = findDraftForWork(existingDrafts, work)
            val baseDraft = existingDraft ?: buildRevisionDraft(owner, record)

            val updatedMerchants = linkedMapOf<String, RulePackMerchant>()
            baseDraft.merchants.forEach { (key, merchant) ->
                val entryId = baseDraft.entryIds[key]
                val selectedFields = entryId?.let(fieldsByEntry::get).orEmpty()
                val localId = entryId?.let { record.entryToMerchant[it] } ?: key
                val localSnapshot = localById[localId]
                updatedMerchants[key] = if (selectedFields.isNotEmpty() && localSnapshot != null) {
                    localSnapshot.applyFields(merchant, selectedFields)
                } else {
                    merchant
                }
            }
            val updatedDraft = baseDraft.copy(merchants = updatedMerchants)
            draftStore.save(updatedDraft)
            staged += updatedDraft
        }
        staged
    }

    suspend fun skipDiffs(owner: String, selections: Set<SyncSelectionKey>) = lock.withLock {
        if (selections.isEmpty()) return@withLock
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val records = syncStore.load(owner).toMutableList()
        val byWork = selections.groupBy { it.workId }

        records.forEachIndexed { idx, record ->
            val picked = byWork[record.work.id] ?: return@forEachIndexed
            val nextSkipped = record.skippedFingerprints.toMutableMap()
            picked.forEach { key ->
                val localId = record.entryToMerchant[key.entryId] ?: return@forEach
                val localSnap = localById[localId] ?: return@forEach
                nextSkipped[skipKey(key.entryId, key.field)] = localSnap.canonicalFieldValue(key.field)
            }
            records[idx] = record.copy(skippedFingerprints = nextSkipped)
        }
        syncStore.save(owner, records)
    }

    suspend fun stagedWorkReviews(owner: String): List<StagedWorkReview> = lock.withLock {
        val records = syncStore.load(owner).filter { it.work.status != "removed" }.associateBy { it.work.id }
        val drafts = draftStore.list().filter { it.owner == owner && it.workId != null }
        drafts.mapNotNull { draft ->
            val workId = draft.workId ?: return@mapNotNull null
            val record = records[workId] ?: return@mapNotNull null
            draft.revisionReview(record.work)
        }
    }

    suspend fun submitStagedWorks(
        owner: String,
        nickname: String,
        draftIds: Set<String>,
        confirmedContacts: Map<String, Map<Int, Set<RulePackContact>>> = emptyMap(),
    ): List<BatchSubmitItemResult> {
        val reviews = stagedWorkReviews(owner).filter { it.draft.id in draftIds }
        val results = mutableListOf<BatchSubmitItemResult>()
        for (review in reviews) {
            val draft = review.draft
            val work = review.work
            if (!review.canSubmitNow) {
                results += BatchSubmitItemResult(
                    workId = work.id,
                    workName = work.content.name,
                    outcome = BatchSubmitItemResult.Outcome.FAILED,
                    message = review.blockedReason ?: "当前状态不能提交修订",
                )
                continue
            }
            val submission = buildSubmissionForBatch(
                draft = draft,
                work = work,
                nickname = nickname,
                confirmedForDraft = confirmedContacts[draft.id].orEmpty(),
            )
            try {
                val updated = authorAccount.submit(owner, draft, submission)
                recordSubmittedWork(owner, draft, updated)
                val pending = review.changedContactsByMerchantIndex.filter { (index, proposed) ->
                    proposed != ShareableMerchantSnapshot.fromWorkMerchant(submission.merchants[index]).contacts
                }
                if (pending.isEmpty()) {
                    draftStore.delete(draft.id)
                } else {
                    // Rebase only the unsubmitted contacts. Keep local keys for later sync and
                    // adopt server-assigned entry ids even for newly added merchants.
                    val keys = draft.orderedMerchantKeys()
                    val rebased = updated.correction(owner)
                    val byEntry = updated.entryIds.zip(keys).toMap()
                    draftStore.save(rebased.copy(
                        id = draft.id,
                        entryIds = keys.zip(updated.entryIds).toMap(),
                        sourceEntryIds = rebased.sourceEntryIds.mapKeys { byEntry.getValue(it.key) },
                        sourceBaseline = draft.sourceBaseline,
                        merchants = updated.content.merchants.mapIndexed { index, merchant ->
                            keys[index] to merchant.copy(section = null, contacts = pending[index] ?: merchant.contacts)
                        }.toMap(),
                    ).withOrganization(updated.content, keys))
                }
                val outcome = if (updated.status == "published") {
                    BatchSubmitItemResult.Outcome.PUBLISHED
                } else {
                    BatchSubmitItemResult.Outcome.PENDING_REVIEW
                }
                val message = if (outcome == BatchSubmitItemResult.Outcome.PUBLISHED) {
                    "已自动发布第 ${updated.contentVersion} 版"
                } else {
                    "已提交，等待同步结果"
                }
                results += BatchSubmitItemResult(
                    workId = work.id,
                    workName = work.content.name,
                    outcome = outcome,
                    updatedWork = updated,
                    message = if (pending.isEmpty()) message else "$message，未确认的联系方式仍在草稿中",
                )
            } catch (error: CampusServiceError) {
                val msg = when (error.status) {
                    400 -> formatCampusValidationError(
                        error = error,
                        merchants = submission.merchants,
                        recommendations = submission.recommendations,
                    )
                    409 -> "线上版本或状态已变化，请刷新后再试"
                    else -> "提交未确认，请刷新状态后重试"
                }
                results += BatchSubmitItemResult(
                    workId = work.id,
                    workName = work.content.name,
                    outcome = BatchSubmitItemResult.Outcome.FAILED,
                    message = msg,
                )
            } catch (_: Exception) {
                results += BatchSubmitItemResult(
                    workId = work.id,
                    workName = work.content.name,
                    outcome = BatchSubmitItemResult.Outcome.FAILED,
                    message = "网络异常，未确认提交结果",
                )
            }
        }
        return results
    }

    private fun computePendingDiffs(
        records: List<AuthorWorkSyncRecord>,
        localById: Map<String, ShareableMerchantSnapshot>,
        drafts: List<CampusListDraft>,
    ): List<WorkSyncDiff> = records.mapNotNull { record ->
        val work = record.work
        val draft = findDraftForWork(drafts, work)
        val draftByEntry = draft?.let { d ->
            d.merchants.entries.mapNotNull { (key, merchant) ->
                val entryId = d.entryIds[key] ?: return@mapNotNull null
                entryId to ShareableMerchantSnapshot.fromWorkMerchant(merchant)
            }.toMap()
        }.orEmpty()

        val merchantDiffs = work.entryIds.zip(work.content.merchants).mapNotNull { (entryId, workMerchant) ->
            val localId = record.entryToMerchant[entryId] ?: return@mapNotNull null
            val localSnapshot = localById[localId] ?: return@mapNotNull null
            val workSnapshot = ShareableMerchantSnapshot.fromWorkMerchant(workMerchant)
            val baselineSnapshot = record.baselineByEntry[entryId]
            val draftSnapshot = draftByEntry[entryId]

            val fields = ShareableField.entries.mapNotNull { field ->
                val localVal = localSnapshot.canonicalFieldValue(field)
                val workVal = workSnapshot.canonicalFieldValue(field)
                if (localVal == workVal) return@mapNotNull null
                if (baselineSnapshot != null && localVal == baselineSnapshot.canonicalFieldValue(field)) {
                    return@mapNotNull null
                }
                val skipped = record.skippedFingerprints[skipKey(entryId, field)]
                if (skipped != null && skipped == localVal) return@mapNotNull null

                val staged = draftSnapshot != null && draftSnapshot.canonicalFieldValue(field) == localVal
                if (staged) return@mapNotNull null
                val conflict = when {
                    draft == null -> null
                    draftSnapshot == null -> "草稿中已移除此商家"
                    draftSnapshot.canonicalFieldValue(field) != workVal ->
                        "草稿已有修改：${draftSnapshot.formatField(field)}"
                    else -> null
                }
                FieldSyncDiff(
                    field = field,
                    originalValue = workSnapshot.formatField(field),
                    currentValue = localSnapshot.formatField(field),
                    stagedInDraft = staged,
                    conflict = conflict,
                    canonicalValue = localVal,
                )
            }
            if (fields.isEmpty()) {
                null
            } else {
                MerchantSyncDiff(
                    entryId = entryId,
                    localMerchantId = localId,
                    merchantName = localSnapshot.name.ifBlank { workMerchant.name },
                    fields = fields,
                )
            }
        }
        if (merchantDiffs.isEmpty()) {
            null
        } else {
            WorkSyncDiff(
                work = work,
                merchants = merchantDiffs,
                existingDraftId = draft?.id,
            )
        }
    }

    private fun buildSubmissionForBatch(
        draft: CampusListDraft,
        work: AuthorWork,
        nickname: String,
        confirmedForDraft: Map<Int, Set<RulePackContact>>,
    ): Submission {
        val workByEntry = work.entryIds.zip(work.content.merchants).toMap()
        val merchants = draft.orderedMerchantKeys().mapIndexed { index, key ->
            val merchant = draft.merchants.getValue(key)
            val original = draft.entryIds[key]?.let(workByEntry::get)
            val proposed = ShareableMerchantSnapshot.fromWorkMerchant(merchant).contacts
            val baseline = original?.let(ShareableMerchantSnapshot::fromWorkMerchant)?.contacts.orEmpty()
            val selected = confirmedForDraft[index]
            val contacts = if (selected != null && proposed != baseline) {
                proposed.filter { it in selected }
            } else {
                original?.contacts.orEmpty()
            }
            key to merchant.copy(contacts = contacts)
        }.toMap()
        return draft.copy(merchants = merchants).forReview(
            nickname, merchants.values.mapIndexed { index, merchant -> index to merchant.contacts.toSet() }.toMap(),
        )
    }

    private fun buildRevisionDraft(owner: String, record: AuthorWorkSyncRecord): CampusListDraft {
        val draft = record.work.correction(owner)
        val used = mutableSetOf<String>()
        val keys = draft.merchants.keys.associateWith { entry ->
            record.entryToMerchant[entry]?.takeIf { it !in draft.entryIds && used.add(it) } ?: entry
        }
        return draft.copy(
            merchants = draft.merchants.mapKeys { keys.getValue(it.key) },
            entryIds = draft.entryIds.mapKeys { keys.getValue(it.key) },
            sourceEntryIds = draft.sourceEntryIds.mapKeys { keys.getValue(it.key) },
        ).withOrganization(record.work.content, keys.values.toList())
    }

    private fun findDraftForWork(drafts: List<CampusListDraft>, work: AuthorWork): CampusListDraft? =
        drafts.firstOrNull()?.owner?.let { owner ->
            findRevisionDraft(drafts, owner, work.id, work.contentVersion)
        }

    private fun seedSnapshotForMerchant(
        localId: String,
        records: List<AuthorWorkSyncRecord>,
    ): ShareableMerchantSnapshot? {
        for (record in records) {
            val entryId = record.entryToMerchant.entries.firstOrNull { it.value == localId }?.key ?: continue
            record.baselineByEntry[entryId]?.let { return it }
            val idx = record.work.entryIds.indexOf(entryId)
            record.work.content.merchants.getOrNull(idx)?.let {
                return ShareableMerchantSnapshot.fromWorkMerchant(it)
            }
        }
        return null
    }

    companion object {
        private fun skipKey(entryId: String, field: ShareableField) = "$entryId:${field.name}"
    }
}

private val syncJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

private fun List<String>.cleanSorted(): List<String> =
    map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

private fun BookingWindowRule.syncRepeatLabel(): String = when (repeat) {
    BookingRepeat.DAILY -> "每天"
    BookingRepeat.WEEKLY -> "每周 ${weekDays.joinToString("、")}"
    BookingRepeat.MONTHLY -> "每月 ${monthDays.joinToString("、")} 日"
}

private const val BULK_REVIEW_COUNT = 10

/** 同一份公开投影用于普通修订与批量核对，按稳定条目标识计算新增、修改和移除。 */
internal fun CampusListDraft.revisionReview(
    work: AuthorWork,
    proposed: Submission = forReview(
        author, merchants.values.mapIndexed { i, merchant -> i to merchant.contacts.toSet() }.toMap(),
    ),
): StagedWorkReview? {
    require(workId == work.id)
    val original = work.content
    val before = work.entryIds.zip(original.merchants).toMap()
    val labels = linkedSetOf<String>()
    val contacts = linkedMapOf<Int, List<RulePackContact>>()
    val ids = orderedMerchantKeys().map { entryIds[it] }
    if (original.sections != proposed.sections || original.entryOrder != proposed.entryOrder) labels += "章节与推荐排序"
    var added = 0
    var modified = 0
    proposed.merchants.forEachIndexed { index, merchant ->
        val prior = ids[index]?.let(before::get)
        if (prior == merchant) return@forEachIndexed
        val after = ShareableMerchantSnapshot.fromWorkMerchant(merchant)
        if (prior == null) {
            added++
            labels += "新增商家"
            if (after.contacts.isNotEmpty()) {
                contacts[index] = after.contacts
                labels += ShareableField.CONTACTS.label
            }
        } else {
            modified++
            val old = ShareableMerchantSnapshot.fromWorkMerchant(prior)
            val fields = ShareableField.entries.filter { after.canonicalFieldValue(it) != old.canonicalFieldValue(it) }
            if (fields.isEmpty()) labels += "商家或场所资料"
            fields.forEach { labels += it.label }
            if (ShareableField.CONTACTS in fields) contacts[index] = after.contacts
        }
    }
    var removed = (before.keys - ids.filterNotNull().toSet()).size
    if (removed > 0) labels += "移除商家"
    val merchantCount = added + modified + removed
    if (merchantCount == 0 && ids != work.entryIds) labels += "商家顺序"

    val oldItems = original.recommendations.associateBy { it.id }
    val newItems = proposed.recommendations.associateBy { it.id }
    if (hasRevisionDetails || newItems.isNotEmpty()) {
        added += (newItems.keys - oldItems.keys).size
        removed += (oldItems.keys - newItems.keys).size
        modified += (oldItems.keys intersect newItems.keys).count { oldItems[it] != newItems[it] }
        if (original.recommendations != proposed.recommendations) labels += "单品或场所推荐"
    }
    if ((hasRevisionDetails || proposed.themes.isNotEmpty()) && proposed.themes != original.themes) labels += "主题"
    if ((hasRevisionDetails || proposed.cover != null) && proposed.cover != original.cover) labels += "封面"
    if ((proposed.derivedFrom != null && proposed.derivedFrom != original.derivedFrom) ||
        (proposed.entrySources.isNotEmpty() && proposed.entrySources != original.entrySources)
    ) labels += "出处"
    val metadataChanged = proposed.school != original.school || proposed.campus != original.campus ||
        proposed.name != original.name || proposed.author != original.author || proposed.note != original.note
    if (metadataChanged) labels += "食单基本信息"
    val blocked = when {
        baseVersion != work.contentVersion -> "线上版本已变化，请刷新后核对草稿"
        work.status == "pending" -> "该作品状态暂不可修订，请刷新后重试"
        work.status !in setOf("published", "returned") -> "当前作品状态不支持提交修订"
        else -> null
    }
    if (labels.isEmpty() && blocked == null) return null
    return StagedWorkReview(
        draft = this,
        work = work,
        changedMerchantCount = merchantCount,
        changeSummary = "新增 $added 项 · 修改 $modified 项 · 移除 $removed 项",
        changedFieldLabels = labels.toList(),
        changedContactsByMerchantIndex = contacts,
        requiresManualReview = work.contentVersion == 0 || work.status == "returned" ||
            contacts.isNotEmpty() || merchantCount >= BULK_REVIEW_COUNT || metadataChanged,
        canSubmitNow = blocked == null,
        blockedReason = blocked,
    )
}
