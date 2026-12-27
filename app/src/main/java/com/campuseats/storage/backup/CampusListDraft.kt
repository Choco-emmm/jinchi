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
) {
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
    return "未命名食单草稿"
}

class CampusListDraftStore(private val directory: File) {
    suspend fun list(): List<CampusListDraft> = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "json" }
            .sortedByDescending { it.lastModified() }
            .map { backupJson.decodeFromString<CampusListDraft>(it.readText()) }
    }

    suspend fun save(draft: CampusListDraft) = withContext(Dispatchers.IO) {
        val id = UUID.fromString(draft.id)
        directory.mkdirs()
        val temp = File.createTempFile("draft", ".tmp", directory)
        try {
            temp.writeText(backupJson.encodeToString(draft))
            Files.move(temp.toPath(), File(directory, "$id.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        Unit
    }

    suspend fun delete(draftId: String) = withContext(Dispatchers.IO) {
        val id = runCatching { UUID.fromString(draftId) }.getOrNull() ?: return@withContext
        File(directory, "$id.json").delete()
        Unit
    }
}
