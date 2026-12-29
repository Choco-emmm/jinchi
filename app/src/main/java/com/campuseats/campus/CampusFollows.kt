package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.core.Clock
import com.campuseats.storage.BookingWindowRulesEnvelope
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.BackupService
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.forSharing
import com.campuseats.storage.backup.keys
import com.campuseats.storage.backup.TemplateDiffStatus
import com.campuseats.storage.backup.TemplateImportPreview
import com.campuseats.storage.backup.backupJson
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.CatalogImport
import com.campuseats.storage.MerchantContact as MerchantContactEntity
import com.campuseats.storage.db.MerchantPickupPointEntity
import com.campuseats.storage.db.PickupPointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class FollowHistoryEntry(
    val fromVersion: Int,
    val toVersion: Int,
    val adoptedAtEpochMillis: Long,
    val added: List<String> = emptyList(),
    val updated: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val skipped: List<String> = emptyList(),
)

/**
 * 关注关系模式（spec 102、105、140）。
 *
 * - [FOLLOW_ONLY]：只关注、不导入本机，仅接收后续版本提示。
 * - [FOLLOW_AND_IMPORT]：已导入本机且继续追更；普通更新提示与已采用基线均生效。
 * - [IMPORT_ONLY]：仅导入本机、不追更；不产生普通更新提示，资料与出处保留。
 */
enum class FollowMode {
    FOLLOW_ONLY,
    FOLLOW_AND_IMPORT,
    IMPORT_ONLY,
}

/** 追更范围粒度（spec 140）：整份作品、指定商家/场所条目、指定单品。 */
enum class FollowScopeKind {
    WHOLE_WORK,
    SELECTED_ENTRIES,
    SELECTED_DISHES,
}

/** 单品级追更标记：条目 + 单品名；同名单品挂靠不同条目时独立记录。 */
@Serializable
data class FollowedDish(
    val entryId: String,
    val dishName: String,
)

/**
 * 追更范围。旧版关注记录缺省为整份作品；指定店铺可同时保留其他店的单品关注。
 * 单店入口默认范围限于该店，由调用方在选择时填入对应条目，不跨店推断。
 */
@Serializable
data class FollowScope(
    val kind: FollowScopeKind = FollowScopeKind.WHOLE_WORK,
    val entryIds: List<String> = emptyList(),
    val dishes: List<FollowedDish> = emptyList(),
    val dishBaselines: Map<String, com.campuseats.storage.backup.RecommendedDish> = emptyMap(),
) {
    internal fun includingShops(selected: FollowScope): FollowScope =
        if (kind == FollowScopeKind.WHOLE_WORK || selected.kind == FollowScopeKind.WHOLE_WORK) FollowScope()
        else copy(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = (entryIds + selected.entryIds).distinct())

    /** 该范围是否覆盖指定条目；单品比对时还需单品名一致。 */
    fun covers(entryId: String, dishName: String?): Boolean = when (kind) {
        FollowScopeKind.WHOLE_WORK -> true
        FollowScopeKind.SELECTED_ENTRIES -> entryId in entryIds || dishes.any { it.entryId == entryId && it.dishName == dishName }
        FollowScopeKind.SELECTED_DISHES -> dishes.any {
            it.entryId == entryId && it.dishName == dishName
        }
    }

    /** 范围涉及的条目 ID（单品粒度按挂靠条目取并集）。 */
    fun coveredEntryIds(): Set<String> = when (kind) {
        FollowScopeKind.WHOLE_WORK -> emptySet()
        FollowScopeKind.SELECTED_ENTRIES -> entryIds.toSet() + dishes.map { it.entryId }
        FollowScopeKind.SELECTED_DISHES -> dishes.map { it.entryId }.toSet()
    }
}

/** 一个访客本地关注的清单。关注按作品 ID 绑定，不会随复制或导入转移。 */
@Serializable
data class FollowedList(
    val workId: String,
    val name: String,
    val school: String,
    val campus: String,
    val author: String,
    val adoptedVersion: Int,
    val followedAtEpochMillis: Long,
    val baseline: CatalogDelivery,
    val history: List<FollowHistoryEntry> = emptyList(),
    /** 关注/导入模式；旧版文件缺省为仅关注。 */
    val mode: FollowMode = FollowMode.FOLLOW_ONLY,
    /** 追更范围；旧版文件缺省为整份作品。 */
    val scope: FollowScope = FollowScope(),
    /** 用户主动跳过、不再提醒普通更新的清单版本号；不改已采用版本，也不取消关注（spec 108）。 */
    val skippedVersions: List<Int> = emptyList(),
    /** 作者已移除、追更结束的条目 ID；同名重建带新标识，不继承关注（spec 107、140）。 */
    val endedEntries: List<String> = emptyList(),
    /** 作者已移除、追更结束的单品。 */
    val endedDishes: List<FollowedDish> = emptyList(),
    val pendingChanges: Boolean = false,
) {
    /** 是否参与普通更新追更：仅导入与已取消关注的记录不提示。 */
    val followsUpdates: Boolean get() = mode != FollowMode.IMPORT_ONLY

    /** 该清单的指定版本是否已被跳过，普通更新提示不屏蔽联系方式停用核对。 */
    fun isSkipped(version: Int): Boolean = version in skippedVersions

    /** 单品追更是否已因原条目移除而结束。 */
    fun hasEndedDish(dish: FollowedDish): Boolean = endedDishes.any {
        it.entryId == dish.entryId && it.dishName == dish.dishName
    }
}

class CampusFollowStore(private val directory: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun fileFor(workId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(workId.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.json")
    }

    suspend fun list(): List<FollowedList> = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
            runCatching { json.decodeFromString<FollowedList>(file.readText()) }.getOrNull()
        }.sortedByDescending { it.followedAtEpochMillis }
    }

    internal suspend fun backupFollows() = withContext(Dispatchers.IO) {
        val files = directory.listFiles()
        check(!directory.exists() || files != null) { "无法读取追更目录" }
        files.orEmpty().filter { it.extension == "json" }.map { file ->
            json.decodeFromString<FollowedList>(file.readText()).also { check(fileFor(it.workId) == file) }
        }.sortedByDescending { it.followedAtEpochMillis }
    }

    suspend fun get(workId: String): FollowedList? = withContext(Dispatchers.IO) {
        val file = fileFor(workId)
        if (!file.exists()) null else runCatching { json.decodeFromString<FollowedList>(file.readText()) }.getOrNull()
    }

    suspend fun save(followed: FollowedList) = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val temp = File.createTempFile("follow", ".tmp", directory)
        try {
            temp.writeText(json.encodeToString(followed))
            Files.move(
                temp.toPath(), fileFor(followed.workId).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            temp.delete()
        }
        Unit
    }

    suspend fun follow(
        work: CatalogWork,
        baseline: CatalogDelivery,
        now: Long,
        mode: FollowMode = FollowMode.FOLLOW_ONLY,
        scope: FollowScope = FollowScope(),
    ): FollowedList {
        require(baseline.id == work.id && baseline.contentVersion == work.contentVersion)
        val existing = get(work.id)
        val value = FollowedList(
            workId = work.id, name = work.name, school = work.school, campus = work.campus,
            author = work.author, adoptedVersion = work.contentVersion,
            followedAtEpochMillis = existing?.followedAtEpochMillis ?: now,
            baseline = baseline, history = existing?.history.orEmpty(),
            mode = mode, scope = scope,
        )
        save(value)
        return value
    }

    /**
     * 从确认导入响应落一条关注记录；原始目录作品缺失时按交付内容回填元数据。
     * 仅用于导入后顺带追更的场景；follow-only 走 [follow]。
     */
    suspend fun followFromDelivery(
        work: CatalogWork?,
        delivery: CatalogDelivery,
        now: Long,
        mode: FollowMode = FollowMode.FOLLOW_AND_IMPORT,
        scope: FollowScope = FollowScope(),
    ): FollowedList {
        val meta = work ?: CatalogWork(
            id = delivery.id, school = delivery.content.school, campus = delivery.content.campus,
            name = delivery.content.name, author = delivery.content.author, note = delivery.content.note,
            contentVersion = delivery.contentVersion, updated = delivery.updated,
            schemaVersion = delivery.content.schemaVersion,
            senderAppVersion = delivery.content.senderAppVersion,
            merchants = delivery.content.merchants.mapIndexed { i, m -> CatalogMerchant("m$i", m.name) },
        )
        return follow(meta, delivery, now, mode, scope)
    }

    /** 调整已有关注记录的模式/范围；不存在时不创建空记录。 */
    suspend fun update(workId: String, mode: FollowMode? = null, scope: FollowScope? = null): FollowedList? {
        val current = get(workId) ?: return null
        val value = current.copy(
            mode = mode ?: current.mode,
            scope = scope ?: current.scope,
        )
        save(value)
        return value
    }

    /**
     * 跳过某一版普通更新提示（spec 108）：只记录被跳过的版本号，不改动已采用版本、
     * 基线资料，也不取消关注；后续版本仍按本机实际采用的资料计算差异。
     */
    suspend fun skipVersion(workId: String, version: Int): FollowedList? {
        val current = get(workId) ?: return null
        if (version in current.skippedVersions) return current
        val value = current.copy(skippedVersions = (current.skippedVersions + version).distinct())
        save(value)
        return value
    }

    /**
     * 把已被作者移除的条目/单品标记为追更结束（spec 107、140）。本机资料、群绑定与
     * 出处保留；后续同名重建带新标识，不在已结束集合内，不继承该关注。
     */
    suspend fun markEnded(
        workId: String,
        entries: Collection<String>,
        dishes: Collection<FollowedDish> = emptyList(),
    ): FollowedList? {
        val current = get(workId) ?: return null
        val mergedDishes = (current.endedDishes + dishes).distinct()
        val value = current.copy(
            endedEntries = (current.endedEntries + entries).distinct(),
            endedDishes = mergedDishes,
        )
        save(value)
        return value
    }

    suspend fun refreshMetadata(work: CatalogWork): FollowedList? {
        val current = get(work.id) ?: return null
        return if (
            current.name == work.name && current.school == work.school &&
            current.campus == work.campus && current.author == work.author
        ) current else current.copy(
            name = work.name, school = work.school, campus = work.campus, author = work.author,
        ).also { save(it) }
    }

    suspend fun unfollow(workId: String) = withContext(Dispatchers.IO) {
        fileFor(workId).delete()
        Unit
    }

    /** 清空本机全部追更清单（清空恢复 / 回滚路径使用）；空目录安全返回。 */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "json" }.forEach { check(it.delete()) { "追更文件清理失败" } }
        Unit
    }

    /** 用给定清单整体替换本机追更记录（清空恢复路径）；先清空再逐条落盘，保持去重。 */
    suspend fun replaceAll(entries: List<FollowedList>) = withContext(Dispatchers.IO) {
        clearAll()
        entries.forEach { save(it) }
        Unit
    }
}

data class CatalogFieldChange(
    val field: ShareableField,
    val oldValue: String,
    val newValue: String,
    val localValue: String? = null,
)

data class CatalogUpdatedEntry(
    val entryId: String,
    val name: String,
    val old: RulePackMerchant,
    val new: RulePackMerchant,
    val changes: List<CatalogFieldChange>,
    /** 本机人工修改已偏离基线、采纳时必须保留本机的字段（冲突字段）。 */
    val conflictFields: List<CatalogFieldChange> = emptyList(),
) {
    /** 存在人工修改冲突的字段；其余 changes 为可安全采纳的普通修改。 */
    val cleanChanges: List<CatalogFieldChange> get() = changes.filter { it.field !in conflictFields.map { c -> c.field } }
}

data class CatalogRemovedEntry(val entryId: String, val name: String, val old: RulePackMerchant)

data class CatalogUpdatePreview(
    val work: CatalogWork,
    val baselineVersion: Int,
    val latest: CatalogDelivery,
    val added: List<Pair<String, RulePackMerchant>>,
    val updated: List<CatalogUpdatedEntry>,
    val removed: List<CatalogRemovedEntry>,
    val blockedAdditions: Set<String> = emptySet(),
) {
    /** 存在冲突字段的条目；其余为可直接采纳的普通修改条目。 */
    val conflicts: List<CatalogUpdatedEntry> get() = updated.filter { it.conflictFields.isNotEmpty() }

    /** 无冲突、可直接采纳修改的条目。 */
    val cleanUpdates: List<CatalogUpdatedEntry> get() = updated.filter { it.conflictFields.isEmpty() }

    fun safeSelection() = CatalogUpdateSelection(
        addedEntryIds = added.map { it.first }.toSet() - blockedAdditions,
        updatedFields = updated.associate { entry ->
            entry.entryId to entry.cleanChanges.map { it.field }.filter {
                it in CampusCatalogUpdateService.SUPPORTED_UPDATE_FIELDS && it != ShareableField.CONTACTS
            }.toSet()
        }.filterValues { it.isNotEmpty() },
        removedEntryIds = removed.map { it.entryId }.toSet(),
    )

    val hasChanges get() = added.isNotEmpty() || updated.isNotEmpty() || removed.isNotEmpty()

    /** 差异摘要：新增 / 修改 / 冲突 / 移除 各计多少，供商家详情与预览页集中展示。 */
    val summary: CatalogUpdateSummary get() = CatalogUpdateSummary(
        added = added.size,
        updated = updated.size,
        conflicts = conflicts.size,
        removed = removed.size,
    )
}

data class CatalogUpdateSummary(
    val added: Int,
    val updated: Int,
    val conflicts: Int,
    val removed: Int,
)

data class CatalogUpdateSelection(
    val addedEntryIds: Set<String> = emptySet(),
    val updatedFields: Map<String, Set<ShareableField>> = emptyMap(),
    val removedEntryIds: Set<String> = emptySet(),
) {
    val isEmpty get() = addedEntryIds.isEmpty() && updatedFields.values.all { it.isEmpty() } && removedEntryIds.isEmpty()
}

data class CatalogUpdateApplyResult(
    val added: List<String> = emptyList(),
    val updated: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val skippedConflicts: List<String> = emptyList(),
    val skippedUnsupported: List<String> = emptyList(),
    val alreadyApplied: Boolean = false,
)

data class CampusUpdateOutcome(
    val followed: FollowedList,
    val result: CatalogUpdateApplyResult,
    val selectedFields: Map<String, Set<ShareableField>> = emptyMap(),
)

internal fun buildCatalogUpdatePreview(
    work: CatalogWork, baseline: CatalogDelivery, latest: CatalogDelivery,
    includeDisabled: Boolean = false,
): CatalogUpdatePreview {
    require(baseline.id == work.id && latest.id == work.id)
    val oldEntries = baseline.entryIds.zip(baseline.content.merchants).toMap()
    val newEntries = latest.entryIds.zip(latest.content.merchants).toMap()
    val added = latest.entryIds.filterNot { it in oldEntries }.map { it to newEntries.getValue(it) }
    val removed = baseline.entryIds.filterNot { it in newEntries }.map {
        CatalogRemovedEntry(it, oldEntries.getValue(it).name, oldEntries.getValue(it))
    }
    val updated = latest.entryIds.mapNotNull { id ->
        val old = oldEntries[id] ?: return@mapNotNull null
        val new = newEntries.getValue(id)
        val oldSnap = ShareableMerchantSnapshot.fromWorkMerchant(old)
        val newSnap = ShareableMerchantSnapshot.fromWorkMerchant(new)
        val changes = ShareableField.entries.mapNotNull fieldChange@{ field ->
            if (field == ShareableField.CONTACTS) {
                val state = latest.contactStates[id] ?: return@fieldChange null
                if (!includeDisabled && state.status == CatalogContactState.DISABLED) return@fieldChange null
                if (state.revision.isBlank() || state == baseline.contactStates[id]) return@fieldChange null
                val label = when (state.status) {
                    CatalogContactState.AVAILABLE -> "确认后获取文字联系方式"
                    CatalogContactState.DISABLED -> "部分或全部已停用，确认后仅保留允许交付的内容"
                    CatalogContactState.REMOVED -> "作者已移除，确认后移除本来源资料"
                    else -> return@fieldChange null
                }
                if (state.status != CatalogContactState.AVAILABLE && old.contacts.isEmpty() && new.contacts.isEmpty()) return@fieldChange null
                return@fieldChange CatalogFieldChange(field, "上次交付", label)
            }
            val oldValue = oldSnap.canonicalFieldValue(field)
            val newValue = newSnap.canonicalFieldValue(field)
            if (oldValue == newValue) null else CatalogFieldChange(field, oldSnap.formatField(field), newSnap.formatField(field))
        }
        if (changes.isEmpty()) null else CatalogUpdatedEntry(id, new.name, old, new, changes)
    }
    return CatalogUpdatePreview(work, baseline.contentVersion, latest, added, updated, removed)
}

/**
 * Applies explicit, partial selections from a newer published list to the local merchant library.
 * Manual local edits are never overwritten: a field is only written when its local value still
 * matches the previously adopted public baseline.
 */
class CampusCatalogUpdateService(
    private val database: CampusEatsDatabase,
    private val backupService: BackupService,
    private val followStore: CampusFollowStore,
    private val clock: Clock,
    /** 测试用：在采纳 staged 阶段中途抛错，用于验证失败回退；生产为 null。 */
    private val applyFailureHook: (suspend () -> Unit)? = null,
) {
    private val lock = Mutex()

    suspend fun preview(followed: FollowedList, work: CatalogWork, latest: CatalogDelivery): CatalogUpdatePreview {
        val delivery = followed.scoped(latest)
        val base = buildCatalogUpdatePreview(work, followed.scoped(followed.baseline), delivery, includeDisabled = true)
        val contactOnly = latest.contentVersion == followed.adoptedVersion && !followed.pendingChanges
        return enrichConflicts(if (contactOnly) base.copy(added = emptyList(), removed = emptyList()) else base, contactOnly)
    }

    /**
     * 把本机人工修改与各条目已采纳基线快照比对，标注冲突字段。基线优先取该条目已落库的
     * 采纳快照（部分采纳内容），缺失时退回清单整体基线，避免把部分采纳后的本机状态误判为冲突。
     */
    private suspend fun enrichConflicts(preview: CatalogUpdatePreview, contactOnly: Boolean): CatalogUpdatePreview {
        val imports = database.catalogImportDao().forWork(preview.work.id)
        val localByEntry = imports.associate { it.entryId to it.merchantId }
        val choices = backupService.rulePackCatalog().choices.associateBy { it.id }
        val adoptedByEntry = imports.associate { imp ->
            imp.entryId to runCatching { backupJson.decodeFromString<RulePackMerchant>(imp.snapshot) }.getOrNull()
        }
        val updated = preview.updated.mapNotNull { candidate ->
            val changes = candidate.changes.filter {
                if (it.field == ShareableField.CONTACTS) candidate.entryId in localByEntry
                else !contactOnly
            }
            if (changes.isEmpty()) return@mapNotNull null
            val entry = candidate.copy(changes = changes)
            val choice = localByEntry[entry.entryId]?.let { choices[it] } ?: return@mapNotNull entry
            val localSnap = ShareableMerchantSnapshot.fromLocal(choice)
            val oldSnap = ShareableMerchantSnapshot.fromWorkMerchant(adoptedByEntry[entry.entryId] ?: entry.old)
            val conflictFields = entry.changes.filter {
                if (it.field == ShareableField.CONTACTS) !localSnap.contacts.containsAll(oldSnap.contacts)
                else it.field != ShareableField.MESSAGE_ACCESS &&
                    localSnap.canonicalFieldValue(it.field) != oldSnap.canonicalFieldValue(it.field)
            }.map { change ->
                if (change.field == ShareableField.CONTACTS) change
                else change.copy(localValue = localSnap.formatField(change.field))
            }
            entry.copy(conflictFields = conflictFields)
        }
        val blocked = if (preview.added.isEmpty()) emptySet() else {
            val ids = preview.added.map { it.first }
            val subset = preview.latest.copy(
                entryIds = ids, content = preview.latest.content.copy(merchants = preview.added.map { it.second }),
            )
            previewCatalog(subset).merchants.mapIndexedNotNull { index, diff ->
                ids[index].takeIf { diff.status != TemplateDiffStatus.ADD || it in localByEntry }
            }.toSet()
        }
        return preview.copy(updated = updated, blockedAdditions = blocked)
    }

    /** 主动跳过指定版本：不改已采用版本、基线与关注状态（spec 108）。 */
    suspend fun skip(workId: String, version: Int): FollowedList? = followStore.skipVersion(workId, version)

    suspend fun apply(
        work: CatalogWork, latest: CatalogDelivery, selection: CatalogUpdateSelection,
        service: CampusListService? = null,
    ): CampusUpdateOutcome = lock.withLock {
        check(!selection.isEmpty) { "请至少选择一项要采纳的更新" }
        val followed = followStore.get(work.id) ?: error("尚未关注这份食单")
        val sameVersion = followed.adoptedVersion == latest.contentVersion
        val contactsOnly = selection.addedEntryIds.isEmpty() && selection.removedEntryIds.isEmpty() &&
            selection.updatedFields.values.flatten().all { it == ShareableField.CONTACTS }
        if (followed.adoptedVersion > latest.contentVersion || (sameVersion && !followed.pendingChanges && !contactsOnly)) {
            return@withLock CampusUpdateOutcome(followed, CatalogUpdateApplyResult(alreadyApplied = true))
        }
        require(work.contentVersion == latest.contentVersion && work.id == latest.id)
        require(latest.content.merchants.all { it.contacts.isEmpty() })
        require(followed.scoped(latest).entryIds == latest.entryIds)
        val diff = buildCatalogUpdatePreview(work, followed.scoped(followed.baseline), latest, includeDisabled = true)
        val selectedIds = diff.updated.filter { entry ->
            ShareableField.CONTACTS in selection.updatedFields[entry.entryId].orEmpty() &&
                entry.changes.any { it.field == ShareableField.CONTACTS }
        }.map { it.entryId }
        if (sameVersion && selectedIds.isEmpty() && (
                !followed.pendingChanges ||
                    diff.added.none { it.first in selection.addedEntryIds } &&
                    diff.removed.none { it.entryId in selection.removedEntryIds } &&
                    diff.updated.none { entry -> entry.changes.any { it.field in selection.updatedFields[entry.entryId].orEmpty() } }
            )) {
            return@withLock CampusUpdateOutcome(followed, CatalogUpdateApplyResult(alreadyApplied = true))
        }
        val confirmed = if (selectedIds.isEmpty()) latest else {
            val mapped = database.catalogImportDao().forWork(work.id).map { it.entryId }
            check(mapped.containsAll(selectedIds)) { "请先导入所选商家" }
            val api = checkNotNull(service)
            val scoped = api.select(work, selectedIds)
            check(scoped.contactStates == latest.contactStates.filterKeys { it in selectedIds }) {
                "联系方式状态已变化，请重新核对"
            }
            val delivery = api.deliverContacts(scoped)
            val contacts = selectedIds.mapIndexed { index, id ->
                val state = latest.contactStates.getValue(id)
                check(delivery.contactStates[id] == state) {
                    "联系方式状态已变化，请重新核对"
                }
                val values = delivery.content.merchants[index].contacts
                check(when (state.status) {
                    CatalogContactState.AVAILABLE -> values.isNotEmpty()
                    CatalogContactState.REMOVED -> values.isEmpty()
                    CatalogContactState.DISABLED -> true
                    else -> false
                })
                id to values
            }.toMap()
            latest.copy(content = latest.content.copy(merchants = latest.content.merchants.mapIndexed { index, shop ->
                shop.copy(contacts = contacts[latest.entryIds[index]].orEmpty())
            }))
        }
        // 采纳前快照关注记录与该清单导入行，供失败时整体回退。
        val originalImports = database.catalogImportDao().forWork(work.id)
        try {
            val staged = database.withTransaction { applyStage(work, confirmed, selection, followed) }
            // 本机 DB 写入已随事务提交成功后，再落关注记录；失败时不进入这一步。
            followStore.save(staged.followed)
            CampusUpdateOutcome(
                staged.followed, staged.result, staged.appliedFields,
            )
        } catch (t: Throwable) {
            // Room 事务已回滚本机商家/取餐点/联系方式/导入行；这里再防御性恢复关注文件
            // 与导入行，保证 adoptedVersion、skipped/ended 标志及本机绑定不被部分写入污染。
            followStore.save(followed)
            restoreImports(work.id, originalImports)
            throw t
        }
    }

    /** 在单库事务内完成本机改动；只返回待落库的关注状态与结果，不直接写关注文件。 */
    private suspend fun applyStage(
        work: CatalogWork, latest: CatalogDelivery, selection: CatalogUpdateSelection,
        followed: FollowedList,
    ): StagedApply {
        val preview = buildCatalogUpdatePreview(work, followed.scoped(followed.baseline), latest, includeDisabled = true)
        val mapping = database.catalogImportDao().forWork(work.id).associate { it.entryId to it.merchantId }
        val resultAdded = mutableListOf<String>()
        val resultUpdated = mutableListOf<String>()
        val resultRemoved = mutableListOf<String>()
        val conflicts = mutableListOf<String>()
        val unsupported = mutableListOf<String>()
        val appliedFields = mutableMapOf<String, Set<ShareableField>>()

        // Added entries use the existing public template import so duplicate detection and defaults stay intact.
        val selectedAdded = preview.added.filter { it.first in selection.addedEntryIds }
        if (selectedAdded.isNotEmpty()) {
            val ids = selectedAdded.map { it.first }
            val merchants = selectedAdded.map { it.second }
            val subset = latest.copy(
                entryIds = ids,
                content = latest.content.copy(merchants = merchants),
            )
            val imp = previewCatalog(subset)
            val safeIds = imp.merchants.mapIndexedNotNull { index, diff ->
                ids[index].takeIf { diff.status == TemplateDiffStatus.ADD && it !in mapping }
            }.toSet()
            val safe = selectedAdded.filter { it.first in safeIds }
            selectedAdded.filterNot { it.first in safeIds }.forEach {
                conflicts += "新增 ${it.second.name}：与本机商家重复或需确认，未自动关联"
            }
            if (safe.isNotEmpty()) {
                val clean = subset.copy(
                    entryIds = safe.map { it.first },
                    content = subset.content.copy(merchants = safe.map { it.second }),
                )
                val reviewed = previewCatalog(clean)
                check(reviewed.merchants.all { it.status == TemplateDiffStatus.ADD })
                commitCatalog(clean, reviewed)
                resultAdded += safe.map { it.second.name }
            }
        }

        // 测试用失败钩子：模拟 staged 中途失败，验证事务回退。
        applyFailureHook?.invoke()

        val now = clock.nowEpochMillis()
        for (entry in preview.updated) {
            val fields = selection.updatedFields[entry.entryId].orEmpty()
            if (fields.isEmpty()) continue
            val localId = mapping[entry.entryId]
            if (localId == null) {
                conflicts += "${entry.name}：尚未导入本机，未修改"
                continue
            }
            val safe = mutableSetOf<ShareableField>()
            val localChoice = backupService.rulePackCatalog().choices.firstOrNull { it.id == localId }
            if (localChoice == null) {
                conflicts += "${entry.name}：本机商家已不存在，未修改"
                continue
            }
            val localSnap = ShareableMerchantSnapshot.fromLocal(localChoice)
            val oldSnap = ShareableMerchantSnapshot.fromWorkMerchant(entry.old)
            val newSnap = ShareableMerchantSnapshot.fromWorkMerchant(entry.new)
            val changedFields = entry.changes.map { it.field }.toSet()
            for (field in fields.intersect(changedFields)) {
                if (field == ShareableField.MESSAGE_ACCESS) {
                    // 作者建议只保存在清单导入快照中，供商家详情参考展示，不改本机商家、来源或通知设置。
                    safe += field
                    continue
                }
                if (field == ShareableField.CONTACTS) {
                    if (replaceDeliveredContacts(work.id, entry, localId, oldSnap, newSnap)) safe += field
                    else conflicts += "${entry.name} · 联系方式：本机已修改或存在重复，保留本机"
                    continue
                }
                if (localSnap.canonicalFieldValue(field) != oldSnap.canonicalFieldValue(field)) {
                    conflicts += "${entry.name} · ${field.label}：已有人工修改，保留本机"
                } else if (field !in SUPPORTED_UPDATE_FIELDS) {
                    unsupported += "${entry.name} · ${field.label}：本机来源规则需手动核对"
                } else {
                    val applied = applyLocalField(localId, field, oldSnap, newSnap, entry.new, localSnap, now)
                    if (applied) safe += field else conflicts += "${entry.name} · ${field.label}：本机资料不满足安全更新条件，保留本机"
                }
            }
            if (safe.isNotEmpty()) {
                appliedFields[entry.entryId] = safe
                resultUpdated += entry.name
                val changedEntry = database.catalogImportDao().all()
                    .firstOrNull { it.workId == work.id && it.entryId == entry.entryId }
                if (changedEntry != null) {
                    database.catalogImportDao().save(listOf(changedEntry.copy(
                        contentVersion = latest.contentVersion,
                        snapshot = Json.encodeToString(newSnap.applyFields(
                            backupJson.decodeFromString<RulePackMerchant>(changedEntry.snapshot), safe,
                        )),
                    )))
                }
            }
        }

        // 确认移除只结束追更，保留导入出处、商家与绑定。
        selection.removedEntryIds.forEach { id ->
            val entry = preview.removed.firstOrNull { it.entryId == id }
            if (entry != null) {
                resultRemoved += entry.name
            }
        }

        val skipped = preview.added.filter { it.first !in selection.addedEntryIds }.map { "新增 ${it.second.name}" } +
            preview.updated.filter { entry ->
                val selected = appliedFields[entry.entryId].orEmpty()
                selected.isEmpty() || selected != entry.changes.map { it.field }.toSet()
            }.map { "修改 ${it.name}" } +
            preview.removed.filter { it.entryId !in selection.removedEntryIds }.map { "移除 ${it.name}（本机商家与绑定保留）" }

        val history = FollowHistoryEntry(
            fromVersion = followed.adoptedVersion, toVersion = latest.contentVersion,
            adoptedAtEpochMillis = now,
            added = resultAdded,
            updated = resultUpdated.distinct(),
            removed = resultRemoved.distinct(),
            skipped = skipped.distinct(),
        )

        // 作者已移除的范围内条目：结束该条目追更（本机资料、备注与群绑定保留）；
        // 后续同名重建带新标识，不在已结束集合内，不继承该关注。
        val inScopeEntries = followed.scope.coveredEntryIds().ifEmpty { followed.baseline.entryIds.toSet() }
        val newlyEndedEntries = preview.removed.map { it.entryId }.toSet().intersect(inScopeEntries).intersect(selection.removedEntryIds)
        val imported = database.catalogImportDao().forWork(work.id).map { it.entryId }.toSet() - mapping.keys
        val baseline = adoptedBaseline(
            followed.scoped(followed.baseline), latest, selection.addedEntryIds.intersect(imported),
            selection.removedEntryIds, appliedFields,
        )
        val remaining = buildCatalogUpdatePreview(work, baseline, latest)
        val updatedFollow = followed.copy(
            name = work.name, school = work.school, campus = work.campus, author = work.author,
            adoptedVersion = latest.contentVersion,
            baseline = baseline,
            pendingChanges = remaining.hasChanges,
            history = followed.history + history,
            endedEntries = (followed.endedEntries + newlyEndedEntries).distinct(),
        )
        return StagedApply(
            updatedFollow,
            CatalogUpdateApplyResult(
                added = resultAdded, updated = resultUpdated.distinct(), removed = resultRemoved.distinct(),
                skippedConflicts = conflicts, skippedUnsupported = unsupported,
            ),
            appliedFields,
        )
    }

    private suspend fun restoreImports(workId: String, originals: List<CatalogImport>) {
        originals.forEach { database.catalogImportDao().delete(workId, it.entryId) }
        if (originals.isNotEmpty()) database.catalogImportDao().save(originals)
    }

    private class StagedApply(
        val followed: FollowedList,
        val result: CatalogUpdateApplyResult,
        val appliedFields: Map<String, Set<ShareableField>>,
    )

    private suspend fun replaceDeliveredContacts(
        workId: String, entry: CatalogUpdatedEntry, merchantId: String,
        old: ShareableMerchantSnapshot, new: ShareableMerchantSnapshot,
    ): Boolean {
        val sources = database.catalogImportDao().all().filter { it.merchantId == merchantId }
        val current = sources.singleOrNull { it.workId == workId && it.entryId == entry.entryId } ?: return false
        val snapshots = sources.associateWith {
            runCatching { backupJson.decodeFromString<RulePackMerchant>(it.snapshot) }.getOrNull() ?: return false
        }
        if (ShareableMerchantSnapshot.fromWorkMerchant(snapshots.getValue(current)).contacts != old.contacts) return false
        val remaining = snapshots.filterKeys { it != current }
        val dao = database.merchantContactDao()
        val all = dao.listAll()
        val local = all.filter { it.merchantId == merchantId }
        val replacements = new.contacts.filterNot { it in old.contacts }.flatMap { it.keys() }.toSet()
        if (all.any { it.merchantId != merchantId && it.forSharing().keys().any(replacements::contains) }) return false
        // The import snapshot proves what was delivered. A matching private row alone is never proof of ownership.
        val owned = old.contacts.associateWith { value ->
            val sourcesForValue = snapshots.filterValues { value in it.contacts }.keys
            local.singleOrNull { row ->
                row.forSharing() == value && row.qrBase64.isEmpty() &&
                    sourcesForValue.any { it.name == row.sourceLabel }
            } ?: return false
        }
        // A deduplicated row carries one label. Transfer it only when that source drops the value.
        for ((value, row) in owned) {
            if (value in new.contacts || row.sourceLabel != current.name) continue
            val successor = remaining.entries.firstOrNull { value in it.value.contacts }?.key
            if (successor == null) dao.remove(merchantId, row.id)
            else dao.update(row.copy(sourceLabel = successor.name))
        }
        new.contacts.filter { value -> local.none { it.forSharing() == value } }.forEach { value ->
            dao.insert(MerchantContactEntity(
                merchantId = merchantId, wechatId = value.wechatId, phone = value.phone,
                joinInstructions = value.joinInstructions, sourceLabel = current.name,
            ))
        }
        return true
    }

    private suspend fun applyLocalField(
        merchantId: String, field: ShareableField,
        oldSnap: ShareableMerchantSnapshot, newSnap: ShareableMerchantSnapshot,
        newMerchant: RulePackMerchant, localSnap: ShareableMerchantSnapshot, now: Long,
    ): Boolean = database.withTransaction {
        val merchantDao = database.merchantDao()
        val entity = merchantDao.getMerchantWithRelations(merchantId)?.merchant ?: return@withTransaction false
        when (field) {
            ShareableField.RULE_NOTE -> merchantDao.updateMerchant(
                entity.copy(ruleNote = newSnap.ruleNote.trim().takeIf { it.isNotEmpty() }, updatedAtEpochMillis = now),
            )
            ShareableField.BOOKING_WINDOWS -> merchantDao.updateMerchant(
                entity.copy(
                    lunchBookingWindow = BookingWindowRulesEnvelope(
                        newSnap.bookingWindowRules.map { it.copy(id = UUID.randomUUID().toString()) },
                    ),
                    dinnerBookingWindow = null, updatedAtEpochMillis = now,
                ),
            )
            ShareableField.BASIC_INFO -> {
                val supplyMode = runCatching { SupplyMode.fromCode(newSnap.supplyMode) }.getOrNull()
                    ?: return@withTransaction false
                merchantDao.updateMerchant(entity.copy(
                    name = newSnap.name, supplyMode = supplyMode, aliases = newSnap.aliases, updatedAtEpochMillis = now,
                ))
            }
            ShareableField.PICKUP_POINTS -> {
                val existingPoints = database.pickupPointDao().getAll()
                val points = newSnap.pickupPoints.map { name ->
                    existingPoints.firstOrNull { it.name == name } ?: run {
                        PickupPointEntity(
                            id = UUID.randomUUID().toString(), name = name, aliases = emptyList(),
                            sortOrder = existingPoints.size, createdAtEpochMillis = now, updatedAtEpochMillis = now,
                        ).also { database.pickupPointDao().insert(it) }
                    }
                }
                database.merchantPickupPointDao().deleteForMerchant(merchantId)
                if (points.isNotEmpty()) {
                    database.merchantPickupPointDao().insertAll(points.mapIndexed { index, point ->
                        MerchantPickupPointEntity(merchantId, point.id, index)
                    })
                }
            }
            ShareableField.MESSAGE_ACCESS -> Unit
            else -> return@withTransaction false
        }
        true
    }

    private suspend fun previewCatalog(delivery: CatalogDelivery): TemplateImportPreview {
        val campuses = database.catalogImportDao().all()
            .groupBy({ it.merchantId }, { com.campuseats.storage.backup.MatchCampus(it.school, it.campus) })
            .mapValues { it.value.toSet() }
        val preview = backupService.previewTemplate(
            delivery.pack().encode().encodeToByteArray(),
            com.campuseats.storage.backup.MatchCampus(delivery.content.school, delivery.content.campus),
            campuses,
        )
        return backupService.reviewTemplate(preview, preview.merchants.map { it.sourceId }.toSet())
    }

    private suspend fun commitCatalog(delivery: CatalogDelivery, preview: TemplateImportPreview): TemplateImportPreview =
        database.withTransaction {
        require(preview.pack == delivery.pack())
        val summary = backupService.confirmTemplate(preview, checkNotNull(preview.reviewedIds))
        val rows = preview.merchants.mapIndexedNotNull { index, diff ->
            val localId = summary.localMerchantIds[diff.sourceId] ?: return@mapIndexedNotNull null
            with(delivery.content) {
                CatalogImport(
                    delivery.id, delivery.entryIds[index], localId, delivery.contentVersion,
                    school, campus, name, author, Json.encodeToString(diff.incoming),
                )
            }
        }
        database.catalogImportDao().save(rows)
        preview
    }

    companion object {
        val SUPPORTED_UPDATE_FIELDS = setOf(
            ShareableField.BASIC_INFO, ShareableField.BOOKING_WINDOWS, ShareableField.PICKUP_POINTS,
            ShareableField.RULE_NOTE, ShareableField.CONTACTS, ShareableField.MESSAGE_ACCESS,
        )
    }
}
