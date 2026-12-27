package com.campuseats.storage.backup

import com.campuseats.campus.CatalogDelivery
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/** 创作者草稿备份文件类型标识（与 #622 备份契约对齐，独立于公开食单与个人全量备份）。 */
const val CREATOR_DRAFT_BACKUP_TYPE = "JINCHI_CREATOR_DRAFT_BACKUP"

/** 当前创作者草稿备份格式版本。 */
const val CREATOR_DRAFT_BACKUP_SCHEMA_VERSION = 1

/** 当前应用支持的最低创作者草稿备份格式版本。 */
const val CREATOR_DRAFT_BACKUP_MIN_SUPPORTED_SCHEMA_VERSION = 1

/** 导出默认文件名。 */
const val CREATOR_DRAFT_BACKUP_DEFAULT_FILENAME = "jinchi-creator-drafts-backup.json"

/** 导出前必须向用户展示的明文风险提示。 */
const val CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING =
    "本文件为明文未加密 JSON，包含你的个人草稿说明及可能附带的文字联系方式，" +
        "与公开或好友分享的同校食单规则包不同，请妥善保管、不要直接转发给他人。"

/** 备份排除范围与恢复语义说明。 */
const val CREATOR_DRAFT_BACKUP_SCOPE_NOTE =
    "仅包含本机食单草稿；不包含设备权限、微信群绑定、AI 密钥、个人照片与商家联系方式二维码。" +
        "恢复时自动保留本机较新修改，重复导入不会产生重复草稿，且不会自动投稿或修改线上作品。"

/** 创作者草稿备份解析或校验失败时抛出的显式错误；抛出前不会改动现有本机草稿。 */
class CreatorDraftBackupError(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * 版本化创作者草稿备份文件（schema v1）。
 *
 * 必填头字段不设默认值，确保 [backupJson] 始终写出 `type`、`schemaVersion`、
 * `minSupportedSchemaVersion`、`exportedAtEpochMillis` 与 `drafts`。
 */
@Serializable
data class CreatorDraftBackupFile(
    val type: String,
    val schemaVersion: Int,
    val minSupportedSchemaVersion: Int,
    val exportedAtEpochMillis: Long,
    val drafts: List<CampusListDraft>,
)

/** 导出结果，供 UI 与测试核验导出草稿数量与文本内容。 */
data class CreatorDraftBackupExportResult(
    val file: CreatorDraftBackupFile,
    val json: String,
    val draftCount: Int,
)

/** 增量恢复统计。 */
data class CreatorDraftBackupRestoreSummary(
    val totalInBackup: Int,
    val added: Int,
    val updated: Int,
    val preservedLocal: Int,
    val unchanged: Int,
) {
    val restoredCount: Int get() = added + updated
}

/**
 * 创作者草稿备份编解码与增量恢复服务。
 *
 * - 严格剥离商家联系方式二维码（`qrBase64`）、个人封面/菜品图片与临时交付凭证；
 * - 忠实保留全部草稿字段与本机稳定引用 ID，绝不按同名自动关联或丢弃缺失的本机商家/场所引用；
 * - 增量恢复只读写 [CampusListDraftStore]，绝不触发投稿、发布或修改线上作品。
 */
object CreatorDraftBackup {

    fun sanitize(draft: CampusListDraft): CampusListDraft = draft.copy(
        merchants = draft.merchants.mapValues { (_, merchant) -> merchant.sanitizedForBackup() },
        cover = draft.cover?.sanitizedForBackup(),
        sourceBaseline = draft.sourceBaseline?.sanitizedForBackup(),
    )

    fun build(
        drafts: List<CampusListDraft>,
        exportedAtEpochMillis: Long,
    ): CreatorDraftBackupFile = CreatorDraftBackupFile(
        type = CREATOR_DRAFT_BACKUP_TYPE,
        schemaVersion = CREATOR_DRAFT_BACKUP_SCHEMA_VERSION,
        minSupportedSchemaVersion = CREATOR_DRAFT_BACKUP_MIN_SUPPORTED_SCHEMA_VERSION,
        exportedAtEpochMillis = exportedAtEpochMillis,
        drafts = drafts.map(::sanitize),
    )

    fun encode(file: CreatorDraftBackupFile): String {
        val sanitized = file.copy(drafts = file.drafts.map(::sanitize))
        return backupJson.encodeToString(sanitized)
    }

    fun decode(text: String): CreatorDraftBackupFile {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            throw CreatorDraftBackupError("草稿备份文件为空，无法恢复")
        }
        val rootElement = try {
            backupJson.parseToJsonElement(trimmed)
        } catch (error: Exception) {
            throw CreatorDraftBackupError("草稿备份文件已损坏或不是有效的 JSON，无法恢复", error)
        }
        val root = rootElement as? JsonObject
            ?: throw CreatorDraftBackupError("草稿备份文件结构损坏，无法恢复")

        val rawType = root["type"]?.let { element ->
            runCatching { element.jsonPrimitive.takeIf { it.isString }?.content }.getOrNull()
        }
        when {
            rawType == RULE_PACK_TYPE ->
                throw CreatorDraftBackupError("这是同校食单规则包，不是创作者草稿备份，请改用食单导入入口")
            rawType == null && "mode" in root ->
                throw CreatorDraftBackupError("这是个人全量备份或食单模板，不是创作者草稿备份，请前往「个人备份与恢复」处理")
            rawType != CREATOR_DRAFT_BACKUP_TYPE ->
                throw CreatorDraftBackupError(
                    "文件类型不匹配（实际：${rawType ?: "未知"}），无法作为创作者草稿备份恢复",
                )
        }

        val schemaVersion = root["schemaVersion"]
            ?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
            ?: throw CreatorDraftBackupError("草稿备份文件缺少有效的格式版本号，无法恢复")
        if (schemaVersion <= 0) {
            throw CreatorDraftBackupError("草稿备份格式版本号无效（v$schemaVersion），无法恢复")
        }

        val minSupported = root["minSupportedSchemaVersion"]
            ?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
            ?: throw CreatorDraftBackupError("草稿备份文件缺少最低兼容版本号，无法恢复")
        if (minSupported <= 0) {
            throw CreatorDraftBackupError("草稿备份最低兼容版本号无效（v$minSupported），无法恢复")
        }

        if (minSupported > CREATOR_DRAFT_BACKUP_SCHEMA_VERSION ||
            schemaVersion > CREATOR_DRAFT_BACKUP_SCHEMA_VERSION
        ) {
            throw CreatorDraftBackupError(
                "草稿备份格式版本 v$schemaVersion 高于当前今吃支持的版本 v$CREATOR_DRAFT_BACKUP_SCHEMA_VERSION，请升级今吃后再恢复",
            )
        }
        if (schemaVersion < CREATOR_DRAFT_BACKUP_MIN_SUPPORTED_SCHEMA_VERSION) {
            throw CreatorDraftBackupError(
                "草稿备份格式版本 v$schemaVersion 过旧，当前版本不支持恢复",
            )
        }

        if (root["drafts"] !is JsonArray) {
            throw CreatorDraftBackupError("草稿备份文件缺少有效的草稿列表，无法恢复")
        }

        val decoded = try {
            backupJson.decodeFromJsonElement<CreatorDraftBackupFile>(root)
        } catch (error: Exception) {
            throw CreatorDraftBackupError("草稿备份内容损坏或字段不完整，无法恢复", error)
        }

        for (draft in decoded.drafts) {
            if (runCatching { UUID.fromString(draft.id) }.isFailure) {
                throw CreatorDraftBackupError("草稿备份包含无效的草稿标识，已取消恢复")
            }
        }

        return decoded.copy(drafts = decoded.drafts.map(::sanitize))
    }

    suspend fun export(
        store: CampusListDraftStore,
        exportedAtEpochMillis: Long,
    ): CreatorDraftBackupExportResult {
        val drafts = store.list()
        val file = build(drafts = drafts, exportedAtEpochMillis = exportedAtEpochMillis)
        return CreatorDraftBackupExportResult(
            file = file,
            json = encode(file),
            draftCount = drafts.size,
        )
    }

    suspend fun restoreIncremental(
        store: CampusListDraftStore,
        text: String,
    ): CreatorDraftBackupRestoreSummary {
        val file = decode(text)
        return restoreIncremental(store, file)
    }

    suspend fun restoreIncremental(
        store: CampusListDraftStore,
        file: CreatorDraftBackupFile,
    ): CreatorDraftBackupRestoreSummary {
        if (file.type != CREATOR_DRAFT_BACKUP_TYPE) {
            throw CreatorDraftBackupError("文件类型不匹配，无法作为创作者草稿备份恢复")
        }
        if (file.minSupportedSchemaVersion > CREATOR_DRAFT_BACKUP_SCHEMA_VERSION ||
            file.schemaVersion > CREATOR_DRAFT_BACKUP_SCHEMA_VERSION
        ) {
            throw CreatorDraftBackupError(
                "草稿备份格式版本 v${file.schemaVersion} 高于当前今吃支持的版本 v$CREATOR_DRAFT_BACKUP_SCHEMA_VERSION，请升级今吃后再恢复",
            )
        }
        if (file.schemaVersion < CREATOR_DRAFT_BACKUP_MIN_SUPPORTED_SCHEMA_VERSION) {
            throw CreatorDraftBackupError(
                "草稿备份格式版本 v${file.schemaVersion} 过旧，当前版本不支持恢复",
            )
        }

        // 先全量校验与按 id 去重（同 id 保留较新一条），确保异常文件不会半途改动本机草稿。
        val deduplicated = LinkedHashMap<String, CampusListDraft>()
        for (raw in file.drafts) {
            if (runCatching { UUID.fromString(raw.id) }.isFailure) {
                throw CreatorDraftBackupError("草稿备份包含无效的草稿标识，已取消恢复")
            }
            val sanitized = sanitize(raw)
            val prev = deduplicated[sanitized.id]
            if (prev == null || sanitized.updatedAtEpochMillis > prev.updatedAtEpochMillis) {
                deduplicated[sanitized.id] = sanitized
            }
        }

        val incomingDrafts = deduplicated.values.toList()
        val existingList = store.list()
        val existingById = existingList.associateBy { it.id }

        var added = 0
        var updated = 0
        var preservedLocal = 0
        var unchanged = 0
        val addedIds = mutableListOf<String>()

        for (incoming in incomingDrafts) {
            val existing = existingById[incoming.id]
            when {
                existing == null -> {
                    store.save(incoming)
                    added++
                    addedIds += incoming.id
                }
                existing == incoming -> {
                    unchanged++
                }
                existing.updatedAtEpochMillis >= incoming.updatedAtEpochMillis -> {
                    preservedLocal++
                }
                else -> {
                    store.save(incoming)
                    updated++
                }
            }
        }

        if (addedIds.isNotEmpty()) {
            val orderedIds = if (existingList.isEmpty()) {
                incomingDrafts.sortedBy { it.sortOrder }.map { it.id }
            } else {
                existingList.map { it.id } + addedIds
            }
            store.reorder(orderedIds)
        }

        return CreatorDraftBackupRestoreSummary(
            totalInBackup = incomingDrafts.size,
            added = added,
            updated = updated,
            preservedLocal = preservedLocal,
            unchanged = unchanged,
        )
    }

    fun formatRestoreSummary(summary: CreatorDraftBackupRestoreSummary): String = when {
        summary.totalInBackup == 0 ->
            "备份文件中没有草稿，未改动本机草稿"
        summary.added == 0 && summary.updated == 0 && summary.preservedLocal == 0 ->
            "所有草稿均与本机一致，未重复导入（共 ${summary.unchanged} 份）"
        else -> buildString {
            append("已恢复创作者草稿：")
            val parts = buildList {
                if (summary.added > 0) add("新增 ${summary.added} 份")
                if (summary.updated > 0) add("更新 ${summary.updated} 份")
                if (summary.preservedLocal > 0) add("保留本机较新 ${summary.preservedLocal} 份")
                if (summary.unchanged > 0) add("无变化 ${summary.unchanged} 份")
            }
            append(parts.joinToString("，"))
            append("（不会自动发布）")
        }
    }
}

private fun RulePackMerchant.sanitizedForBackup(): RulePackMerchant = copy(
    contacts = contacts.map { contact ->
        contact.copy(qrBase64 = "")
    },
    recommendedDish = recommendedDish?.copy(image = null),
)

private fun ListCover.sanitizedForBackup(): ListCover {
    val safeKind = if (kind == ListCover.KIND_PHOTO) ListCover.KIND_COLLAGE else kind
    return copy(
        kind = safeKind,
        image = null,
    )
}

private fun CatalogDelivery.sanitizedForBackup(): CatalogDelivery = copy(
    confirmToken = "",
    importReceipt = "",
    content = content.copy(
        cover = content.cover?.sanitizedForBackup(),
        merchants = content.merchants.map { it.sanitizedForBackup() },
    ),
)
