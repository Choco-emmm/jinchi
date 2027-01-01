package com.campuseats.storage.backup

import com.campuseats.campus.CatalogDelivery
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** 本机商家 ID 只用来继续编辑，分享时重新从勾选的对外值生成规则包。 */
@Serializable
data class CampusListDraft(
    val id: String,
    val name: String,
    val author: String,
    val note: String,
    val merchants: Map<String, RulePackMerchant>,
    val school: String = "",
    val campus: String = "",
    val workId: String? = null,
    val owner: String? = null,
    val baseVersion: Int = 0,
    val entryIds: Map<String, String> = emptyMap(),
    /** 派生清单还保留原清单出处、开始时版次、逐条来源与差异基线；复制不等于关注或导入。 */
    val sourceWorkId: String? = null,
    val sourceAuthor: String? = null,
    val sourceName: String? = null,
    val sourceVersion: Int = 0,
    val sourceEntryIds: Map<String, String> = emptyMap(),
    val sourceBaseline: CatalogDelivery? = null,
    /** 清单主题标签（最多五个）；旧草稿缺字段回落空列表。 */
    val themes: List<String> = emptyList(),
    /** 清单封面；旧草稿缺字段回落 null（客户端生成拼图）。 */
    val cover: ListCover? = null,
    /** 食单推荐的具体单品/场所；旧草稿缺字段回落空列表。 */
    val recommendations: List<ListRecommendation> = emptyList(),
    /** 旧批量修订没有带回这些字段，不能把默认空值解释为删除。 */
    val hasRevisionDetails: Boolean = false,
    /** 适用范围（SCOPE_* 稳定代码）；旧草稿缺字段回落单校区。 */
    val scopeKind: String = "SINGLE_CAMPUS",
    val scopeTargets: List<com.campuseats.campus.CampusScopeTarget> = emptyList(),
    val region: String = "",
    val sortOrder: Int = 0,
    val createdAtEpochMillis: Long = 0L,
    val updatedAtEpochMillis: Long = 0L,
    /** 按作者指定的顺序保存章节名称。 */
    val sections: List<String> = emptyList(),
    val titleCustomized: Boolean = false,
    val coverCustomized: Boolean = false,
    /** 本机商家 ID -> 章节名；未映射或章节已不存在时视为未分组。 */
    val merchantSections: Map<String, String> = emptyMap(),
    /** 独立推荐 ID -> 章节名；未映射或章节已不存在时视为未分组。 */
    val recommendationSections: Map<String, String> = emptyMap(),
    /** 条目展示顺序（稳定编码：`m:<localMerchantId>`、`r:<recId>`）；空列表按默认顺序。 */
    val entryOrder: List<String> = emptyList(),
    /** 来自历史版本的独立待核对稿，重启后仍走整稿审核。 */
    val restoredFromVersion: Int? = null,
    /** 食单作者在当前食单里单独改写的字段名，不复制商家库内容。 */
    val localOverrides: Map<String, Set<String>> = emptyMap(),
) {
    val isRevisionDraft: Boolean get() = workId != null
    val isDerivedCopy: Boolean get() = workId == null && sourceWorkId != null
    val isPrivateList: Boolean get() = workId == null

    fun resume(catalog: RulePackCatalog): RulePackCatalog {
        val local = catalog.choices.associateBy { it.id }
        val saved = merchants.map { (id, merchant) ->
            val choice = local[id] ?: RulePackChoice(id, merchant, emptyList())
            choice.copy(
                availablePoints = (choice.availablePoints + merchant.pickupPoints).distinct(),
                availableContacts = (choice.availableContacts + merchant.contacts).distinct(),
                isArchived = false,
            )
        }
        return catalog.copy(choices = saved + catalog.choices.filterNot { it.id in merchants })
    }
}

fun CampusListDraft.displayTitle(): String {
    val trimmedName = name.trim()
    if (trimmedName.isNotEmpty()) return trimmedName
    val merchantName = merchants.values.firstNotNullOfOrNull { it.name.trim().ifEmpty { null } }
    if (merchantName != null) {
        return if (merchants.size > 1) "${merchantName}等 ${merchants.size} 家" else merchantName
    }
    val recommendationName = recommendations.firstNotNullOfOrNull { it.name.trim().ifEmpty { null } }
    if (recommendationName != null) {
        return if (recommendations.size > 1) "${recommendationName}等 ${recommendations.size} 项" else recommendationName
    }
    return "未命名食单"
}

class CampusListDraftStore(private val directory: File) {
    private val lock = Any()
    private val orderFile get() = File(directory, ORDER_FILE)

    private fun readOrder(): List<String> = runCatching {
        backupJson.decodeFromString<List<String>>(orderFile.readText())
    }.getOrDefault(emptyList())

    private fun atomicWrite(target: File, text: String) {
        directory.mkdirs()
        val temp = File.createTempFile("draft", ".tmp", directory)
        try {
            temp.writeText(text)
            Files.move(temp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun writeOrder(ids: List<String>) = atomicWrite(orderFile, backupJson.encodeToString(ids.distinct()))

    private fun fileOf(draftId: String): File? =
        runCatching { File(directory, "${UUID.fromString(draftId)}.json") }.getOrNull()

    private fun read(draftId: String): CampusListDraft? {
        val f = fileOf(draftId)?.takeIf { it.exists() } ?: return null
        return runCatching { backupJson.decodeFromString<CampusListDraft>(f.readText()) }.getOrNull()
    }

    private fun write(draft: CampusListDraft) {
        val id = UUID.fromString(draft.id)
        atomicWrite(File(directory, "$id.json"), backupJson.encodeToString(draft))
    }

    private fun listLocked(strict: Boolean = false): List<CampusListDraft> {
        val ids = if (strict && orderFile.exists()) backupJson.decodeFromString<List<String>>(orderFile.readText()) else readOrder()
        val order = ids.withIndex().associate { it.value to it.index }
        val files = directory.listFiles()
        check(!strict || !directory.exists() || files != null) { "无法读取食单草稿目录" }
        return files.orEmpty()
            .filter { it.extension == "json" && it.name != ORDER_FILE }
            .mapNotNull { f ->
                val result = runCatching { backupJson.decodeFromString<CampusListDraft>(f.readText()) to f.lastModified() }
                if (strict) result.getOrThrow().also { check(fileOf(it.first.id) == f) } else result.getOrNull()
            }
            .sortedWith(
                compareBy<Pair<CampusListDraft, Long>> { order[it.first.id] ?: Int.MAX_VALUE }
                    .thenBy { it.first.sortOrder }
                    .thenByDescending { it.second },
            )
            .map { it.first }
    }

    suspend fun list(): List<CampusListDraft> = withContext(Dispatchers.IO) { synchronized(lock) { listLocked() } }

    internal suspend fun insertMigrationDraft(draft: CampusListDraft) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val file = requireNotNull(fileOf(draft.id))
            check(Files.notExists(file.toPath())) { "迁移目标文件已存在" }
            write(draft)
        }
    }

    internal suspend fun backupDrafts() = withContext(Dispatchers.IO) {
        synchronized(lock) { listLocked(strict = true) }
    }

    internal suspend fun restore(entries: List<CampusListDraft>, replace: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val local = listLocked().associateBy { it.id }
            val incoming = entries.associateBy { it.id }
            if (replace) {
                (local.keys - incoming.keys).forEach { check(fileOf(it)?.delete() == true) }
            }
            entries.filter { replace || it.id !in local }.forEach(::write)
            writeOrder(if (replace) incoming.keys.toList() else (local.keys + incoming.keys).toList())
        }
    }

    /** 先备份，再替换同一份修订。读写期间不允许其他编辑插入。 */
    internal suspend fun saveRecoveredRevision(original: CampusListDraft, recovered: CampusListDraft) =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                require(original.id == recovered.id && original.workId == recovered.workId && original.owner == recovered.owner)
                val all = listLocked(strict = true)
                check(all.firstOrNull { it.id == original.id } == original) { "草稿已变化，请重新打开" }
                check(all.none { it.id != original.id && it.workId == recovered.workId &&
                    it.owner == recovered.owner && it.baseVersion == recovered.baseVersion && it.restoredFromVersion == null
                }) { "新版已有修订草稿，请先处理" }
                val backup = original.copy(
                    id = java.util.UUID.randomUUID().toString(),
                    name = "第 ${original.baseVersion} 版备份 · ${original.name}",
                    workId = null, baseVersion = 0, entryIds = emptyMap(), hasRevisionDetails = false,
                )
                write(backup)
                write(recovered)
            }
        }

    internal suspend fun updateIfPresent(
        draftId: String,
        change: (CampusListDraft) -> CampusListDraft?,
    ): CampusListDraft? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = read(draftId) ?: return@synchronized null
            val updated = change(current) ?: return@synchronized null
            require(updated.id == current.id)
            if (updated != current) write(updated)
            updated
        }
    }

    suspend fun save(draft: CampusListDraft) = withContext(Dispatchers.IO) {
        synchronized(lock) { write(draft) }
        Unit
    }

    suspend fun delete(draftId: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            fileOf(draftId)?.delete()
            if (orderFile.exists()) writeOrder(readOrder() - draftId)
        }
        Unit
    }

    /** 离线新建私人食单：只需名称；每次生成新 UUID，同名不会互相覆盖。新单排在最前。 */
    suspend fun createPrivate(
        name: String,
        nowEpochMillis: Long,
        owner: String? = null,
        initialRecommendation: ListRecommendation? = null,
    ): CampusListDraft = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val existing = listLocked()
            val draft = CampusListDraft(
                id = UUID.randomUUID().toString(), name = name.trim(), owner = owner, author = "", note = "",
                merchants = emptyMap(), recommendations = listOfNotNull(initialRecommendation), createdAtEpochMillis = nowEpochMillis,
                updatedAtEpochMillis = nowEpochMillis, titleCustomized = name.isNotBlank(),
            )
            write(draft)
            writeOrder(listOf(draft.id) + existing.map { it.id })
            draft
        }
    }

    private fun mutate(draftId: String, now: Long, change: (CampusListDraft) -> CampusListDraft?): CampusListDraft? =
        synchronized(lock) {
            val current = read(draftId) ?: return null
            val next = change(current) ?: return null
            val stamped = next.copy(updatedAtEpochMillis = now)
            write(stamped)
            stamped
        }

    suspend fun rename(draftId: String, newName: String, nowEpochMillis: Long): CampusListDraft? =
        withContext(Dispatchers.IO) {
            mutate(draftId, nowEpochMillis) { it.copy(name = newName.trim(), titleCustomized = true) }
        }

    /** 按给定顺序持久化；未列出的草稿保持相对顺序排在后面。 */
    suspend fun reorder(orderedDraftIds: List<String>) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val all = listLocked().map { it.id }
            val head = orderedDraftIds.filter { it in all }.distinct()
            val full = head + all.filterNot { it in head }
            full.forEachIndexed { index, id ->
                read(id)?.takeIf { it.sortOrder != index }?.let { write(it.copy(sortOrder = index)) }
            }
            writeOrder(full)
        }
        Unit
    }

    /** 同一本机商家可加入多张食单；同一张里重复加入返回 false。 */
    suspend fun addLocalMerchant(
        draftId: String, localMerchantId: String, merchant: RulePackMerchant, nowEpochMillis: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        var added = false
        mutate(draftId, nowEpochMillis) { d ->
            if (localMerchantId in d.merchants) null
            else {
                added = true
                val key = "m:$localMerchantId"
                d.copy(
                    merchants = d.merchants + (localMerchantId to merchant),
                    entryOrder = if (d.entryOrder.isEmpty()) d.entryOrder else (d.entryOrder + key).distinct(),
                )
            }
        }
        added
    }

    suspend fun removeLocalMerchant(draftId: String, localMerchantId: String, nowEpochMillis: Long): CampusListDraft? =
        withContext(Dispatchers.IO) {
            mutate(draftId, nowEpochMillis) { d ->
                if (localMerchantId !in d.merchants) d
                else d.copy(
                    merchants = d.merchants - localMerchantId,
                    entryIds = d.entryIds - localMerchantId,
                    sourceEntryIds = d.sourceEntryIds - localMerchantId,
                    merchantSections = d.merchantSections - localMerchantId,
                    entryOrder = d.entryOrder.filterNot { it == "m:$localMerchantId" },
                )
            }
        }

    /** 手填店铺/单品推荐：按稳定 id 去重，不创建任何占位商家。 */
    suspend fun addManualRecommendation(draftId: String, rec: ListRecommendation, nowEpochMillis: Long): CampusListDraft? =
        withContext(Dispatchers.IO) {
            mutate(draftId, nowEpochMillis) { d ->
                if (d.recommendations.any { it.id == rec.id }) d
                else {
                    val key = "r:${rec.id}"
                    d.copy(
                        recommendations = d.recommendations + rec,
                        entryOrder = if (d.entryOrder.isEmpty()) d.entryOrder else (d.entryOrder + key).distinct(),
                    )
                }
            }
        }

    suspend fun removeRecommendation(draftId: String, recId: String, nowEpochMillis: Long): CampusListDraft? =
        withContext(Dispatchers.IO) {
            mutate(draftId, nowEpochMillis) { d ->
                d.copy(
                    recommendations = d.recommendations.filterNot { it.id == recId },
                    recommendationSections = d.recommendationSections - recId,
                    entryOrder = d.entryOrder.filterNot { it == "r:$recId" },
                )
            }
        }

    private companion object {
        const val ORDER_FILE = "order.json"
    }
}
