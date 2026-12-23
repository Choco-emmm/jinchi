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
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.describeRule
import com.campuseats.update.AppVersion
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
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
    val groups: List<String> = emptyList(),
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
            BasicInfoPayload(name, supplyMode, aliases, groups),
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
            if (groups.isNotEmpty()) add("分组 ${groups.joinToString("、")}")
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
                    if (contact.joinInstructions.isNotEmpty()) add("入群说明 ${contact.joinInstructions}")
                    if (contact.qrBase64.isNotEmpty()) add("二维码")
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
                    groups = other.groups,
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
            groups = if (ShareableField.BASIC_INFO in fields) merged.groups else target.groups,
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
                    qrBase64 = contact.qrBase64,
                    joinInstructions = contact.joinInstructions.trim(),
                )
            }.filterNot {
                it.wechatId.isEmpty() && it.phone.isEmpty() && it.qrBase64.isEmpty() && it.joinInstructions.isEmpty()
            }.distinct().sortedWith(
                compareBy<RulePackContact>(
                    { it.wechatId },
                    { it.phone },
                    { it.joinInstructions },
                    { it.qrBase64 },
                ),
            )
            return ShareableMerchantSnapshot(
                name = merchant.name.trim(),
                supplyMode = merchant.supplyMode,
                aliases = merchant.aliases.cleanSorted(),
                groups = merchant.groups.cleanSorted(),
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
    val groups: List<String>,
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
    ) = lock.withLock {
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val existingRecords = syncStore.load(owner).toMutableList()
        val previous = existingRecords.firstOrNull { it.work.id == submitted.id }

        val draftKeys = draft.merchants.keys.toList()
        val nextLinks = linkedMapOf<String, String>()
        submitted.entryIds.forEachIndexed { index, entryId ->
            val draftKey = draftKeys.getOrNull(index)
            val resolvedLocalId = when {
                draftKey != null && draftKey in localById -> draftKey
                draftKey != null && previous?.entryToMerchant?.get(draftKey) != null ->
                    previous.entryToMerchant.getValue(draftKey)
                previous?.entryToMerchant?.get(entryId) != null ->
                    previous.entryToMerchant.getValue(entryId)
                else -> findUniqueLocalMatch(submitted.content.merchants.getOrNull(index), catalog)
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
            val prevBaseline = previous?.baselineByEntry?.get(entryId)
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
            val links = linkedMapOf<String, String>()
            work.entryIds.zip(work.content.merchants).forEach { (entryId, merchant) ->
                val resolved = previous?.entryToMerchant?.get(entryId)?.takeIf { it in localById }
                    ?: findUniqueLocalMatch(merchant, catalog)
                if (resolved != null) links[entryId] = resolved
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

    suspend fun pendingDiffs(owner: String): List<WorkSyncDiff> = lock.withLock {
        val records = syncStore.load(owner).filter { it.work.status != "removed" }
        if (records.isEmpty()) return@withLock emptyList()
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val drafts = draftStore.list().filter { it.owner == owner }
        computePendingDiffs(records, localById, drafts)
    }

    suspend fun stageIntoDrafts(
        owner: String,
        selections: Set<SyncSelectionKey>,
    ): List<CampusListDraft> = lock.withLock {
        if (selections.isEmpty()) return@withLock emptyList()
        val records = syncStore.load(owner).filter { it.work.status != "removed" }.associateBy { it.work.id }
        val catalog = backupService.rulePackCatalog()
        val localById = catalog.choices.associate { it.id to ShareableMerchantSnapshot.fromLocal(it) }
        val existingDrafts = draftStore.list().filter { it.owner == owner }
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
            buildStagedWorkReview(draft, record.work)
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
                draftStore.delete(draft.id)
                val outcome = if (updated.status == "published") {
                    BatchSubmitItemResult.Outcome.PUBLISHED
                } else {
                    BatchSubmitItemResult.Outcome.PENDING_REVIEW
                }
                val message = if (outcome == BatchSubmitItemResult.Outcome.PUBLISHED) {
                    "已自动发布第 ${updated.contentVersion} 版"
                } else {
                    "已提交，等待审核"
                }
                results += BatchSubmitItemResult(
                    workId = work.id,
                    workName = work.content.name,
                    outcome = outcome,
                    updatedWork = updated,
                    message = message,
                )
            } catch (error: CampusServiceError) {
                val msg = when (error.status) {
                    400 -> validationFailureMessage(error)
                    409 -> "线上版本或状态已变化，请刷新后再试"
                    else -> "提交未确认，请刷新审核进度后重试"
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

    private fun validationFailureMessage(error: CampusServiceError): String {
        val detail = listOfNotNull(error.field, error.detail).joinToString(" / ")
        return if (detail.isBlank()) {
            "内容校验未通过，请检查联系方式或文案"
        } else {
            "内容校验未通过（$detail），请检查联系方式或文案"
        }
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
                FieldSyncDiff(
                    field = field,
                    originalValue = workSnapshot.formatField(field),
                    currentValue = localSnapshot.formatField(field),
                    stagedInDraft = staged,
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

    private fun buildStagedWorkReview(draft: CampusListDraft, work: AuthorWork): StagedWorkReview? {
        val workByEntry = work.entryIds.zip(work.content.merchants).toMap()
        val changedFieldLabels = linkedSetOf<String>()
        var changedMerchants = 0
        val changedContactsByIndex = linkedMapOf<Int, List<RulePackContact>>()

        draft.merchants.entries.forEachIndexed { index, (key, draftMerchant) ->
            val entryId = draft.entryIds[key]
            val workMerchant = entryId?.let(workByEntry::get)
            val draftSnap = ShareableMerchantSnapshot.fromWorkMerchant(draftMerchant)
            val workSnap = workMerchant?.let(ShareableMerchantSnapshot::fromWorkMerchant)
            if (workSnap == null) {
                changedMerchants += 1
                changedFieldLabels += "新增商家"
                if (draftSnap.contacts.isNotEmpty()) {
                    changedContactsByIndex[index] = draftSnap.contacts
                    changedFieldLabels += ShareableField.CONTACTS.label
                }
            } else {
                var merchantChanged = false
                for (field in ShareableField.entries) {
                    if (draftSnap.canonicalFieldValue(field) != workSnap.canonicalFieldValue(field)) {
                        merchantChanged = true
                        changedFieldLabels += field.label
                        if (field == ShareableField.CONTACTS) {
                            changedContactsByIndex[index] = draftSnap.contacts
                        }
                    }
                }
                if (merchantChanged) changedMerchants += 1
            }
        }
        val removedEntries = workByEntry.keys - draft.entryIds.values.toSet()
        if (removedEntries.isNotEmpty()) {
            changedMerchants += removedEntries.size
            changedFieldLabels += "移除商家"
        }
        val metadataChanged = draft.school.trim() != work.content.school ||
            draft.campus.trim() != work.content.campus ||
            draft.name.trim() != work.content.name ||
            draft.author.trim() != work.content.author ||
            draft.note != work.content.note
        if (metadataChanged) changedFieldLabels += "清单基本信息"

        if (changedMerchants == 0 && !metadataChanged) return null

        val requiresManualReview = work.contentVersion == 0 ||
            work.status == "returned" ||
            changedContactsByIndex.isNotEmpty() ||
            changedMerchants >= BULK_REVIEW_COUNT ||
            metadataChanged

        val canSubmitNow = work.status == "published" || work.status == "returned"
        val blockedReason = when {
            canSubmitNow -> null
            work.status == "pending" -> "该作品正在审核中，审核完成后才能提交新修订"
            else -> "当前作品状态不支持提交修订"
        }
        return StagedWorkReview(
            draft = draft,
            work = work,
            changedMerchantCount = changedMerchants,
            changedFieldLabels = changedFieldLabels.toList(),
            changedContactsByMerchantIndex = changedContactsByIndex,
            requiresManualReview = requiresManualReview,
            canSubmitNow = canSubmitNow,
            blockedReason = blockedReason,
        )
    }

    private fun buildSubmissionForBatch(
        draft: CampusListDraft,
        work: AuthorWork,
        nickname: String,
        confirmedForDraft: Map<Int, Set<RulePackContact>>,
    ): Submission {
        val workByEntry = work.entryIds.zip(work.content.merchants).toMap()
        val merchants = draft.merchants.entries.mapIndexed { index, (key, merchant) ->
            val entryId = draft.entryIds[key]
            val originalContacts = entryId?.let(workByEntry::get)?.contacts.orEmpty()
            val draftContacts = ShareableMerchantSnapshot.fromWorkMerchant(merchant).contacts
            val originalSnapContacts = ShareableMerchantSnapshot.fromWorkMerchant(
                RulePackMerchant(merchant.name, merchant.supplyMode, contacts = originalContacts),
            ).contacts
            val contactsChanged = draftContacts != originalSnapContacts
            val finalContacts = if (!contactsChanged) {
                originalContacts
            } else if (index in confirmedForDraft) {
                val chosen = confirmedForDraft.getValue(index)
                draftContacts.filter { it in chosen }
            } else {
                originalContacts
            }
            merchant.copy(
                contacts = finalContacts,
                channels = emptyList(),
                messageAccess = merchant.messageAccess?.normalized(),
                bookingWindowRules = merchant.bookingWindowRules.mapIndexed { i, rule -> rule.copy(id = "r$i") },
                groupTemplates = merchant.groupTemplates.mapIndexed { i, template ->
                    template.copy(referenceName = "参考规则 ${i + 1}")
                },
            )
        }
        return Submission(
            school = draft.school.trim(),
            campus = draft.campus.trim(),
            name = draft.name.trim(),
            author = draft.author.ifBlank { nickname }.trim(),
            note = draft.note,
            merchants = merchants,
            schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
            derivedFrom = draft.sourceWorkId?.let {
                DerivedOrigin(it, draft.sourceVersion, draft.sourceAuthor.orEmpty(), draft.sourceName.orEmpty())
            },
            entrySources = if (draft.sourceEntryIds.isEmpty()) emptyList()
            else draft.merchants.keys.map { draft.sourceEntryIds[it].orEmpty() },
        )
    }

    private fun buildRevisionDraft(owner: String, record: AuthorWorkSyncRecord): CampusListDraft {
        val work = record.work
        val merchants = linkedMapOf<String, RulePackMerchant>()
        val entryIds = linkedMapOf<String, String>()
        val sourceEntryIds = linkedMapOf<String, String>()
        work.entryIds.zip(work.content.merchants).forEachIndexed { index, (entryId, merchant) ->
            val key = record.entryToMerchant[entryId] ?: entryId
            val uniqueKey = if (key in merchants) entryId else key
            merchants[uniqueKey] = merchant
            entryIds[uniqueKey] = entryId
            work.content.entrySources.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { sourceEntryIds[uniqueKey] = it }
        }
        return CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = work.content.name,
            author = work.content.author,
            note = work.content.note,
            merchants = merchants,
            school = work.content.school,
            campus = work.content.campus,
            workId = work.id,
            owner = owner,
            baseVersion = work.contentVersion,
            entryIds = entryIds,
            sourceWorkId = work.content.derivedFrom?.workId,
            sourceAuthor = work.content.derivedFrom?.author,
            sourceName = work.content.derivedFrom?.name,
            sourceVersion = work.content.derivedFrom?.version ?: 0,
            sourceEntryIds = sourceEntryIds,
        )
    }

    private fun findDraftForWork(drafts: List<CampusListDraft>, work: AuthorWork): CampusListDraft? =
        drafts.firstOrNull { it.workId == work.id && it.baseVersion == work.contentVersion }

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

    private fun findUniqueLocalMatch(merchant: RulePackMerchant?, catalog: RulePackCatalog): String? {
        merchant ?: return null
        val targetName = normalizeMerchantKey(merchant.name)
        if (targetName.isEmpty()) return null
        val exact = catalog.choices.filter { normalizeMerchantKey(it.merchant.name) == targetName }
        if (exact.size == 1) return exact.single().id
        val byAlias = catalog.choices.filter { choice ->
            choice.merchant.aliases.any { normalizeMerchantKey(it) == targetName } ||
                merchant.aliases.any { normalizeMerchantKey(it) == normalizeMerchantKey(choice.merchant.name) }
        }
        return byAlias.singleOrNull()?.id
    }

    companion object {
        private const val BULK_REVIEW_COUNT = 10
        private fun skipKey(entryId: String, field: ShareableField) = "$entryId:${field.name}"
        private fun normalizeMerchantKey(raw: String) = raw.trim().lowercase().filter(Char::isLetterOrDigit)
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
