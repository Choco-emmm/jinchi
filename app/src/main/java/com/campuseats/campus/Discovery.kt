package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.core.AppContainer
import com.campuseats.storage.db.CatalogImport
import kotlinx.serialization.encodeToString

import com.campuseats.storage.backup.*
import com.campuseats.update.AppVersion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class CatalogMerchant(val id: String, val name: String)

@Serializable
data class CatalogWork(
    val id: String, val school: String, val campus: String, val name: String,
    val author: String, val note: String, val contentVersion: Int, val updated: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion, val merchants: List<CatalogMerchant>,
    val importCount: Int = 0,
    val derivedFrom: DerivedOrigin? = null,
)

@Serializable
data class CatalogDelivery(
    val id: String, val contentVersion: Int, val updated: Long,
    val entryIds: List<String>, val content: Submission,
    val importCount: Int = 0,
) {
    fun pack() = with(content) {
        RulePack(RULE_PACK_TYPE, schemaVersion, updated * 1000, merchants, name, author, note,
            senderAppVersion, contentVersion)
    }
}

private val catalogJson = Json { ignoreUnknownKeys = true }

suspend fun CampusListService.recordCatalogImport(workId: String, deviceToken: String): Int {
    val response = post("catalog/import", buildJsonObject {
        put("workId", workId)
        put("deviceToken", deviceToken)
    }, null)
    return response["importCount"]?.jsonPrimitive?.int ?: 0
}

suspend fun CampusListService.catalog(): List<CatalogWork> =
    catalogJson.decodeFromJsonElement(post("catalog", buildJsonObject {}, null).getValue("works"))

suspend fun CampusListService.select(work: CatalogWork, ids: List<String>): CatalogDelivery {
    if (work.schemaVersion != RULE_PACK_VERSION) throw RulePackFileError(BAD_VERSION)
    val names = work.merchants.associate { it.id to it.name }
    require(ids.isNotEmpty() && ids.distinct() == ids && names.keys.containsAll(ids))
    val response = post("catalog/select", buildJsonObject {
        put("id", work.id)
        put("contentVersion", work.contentVersion)
        put("entryIds", Json.encodeToJsonElement(ids))
    }, null)
    val result = catalogJson.decodeFromJsonElement<CatalogDelivery>(response)
    require(result.id == work.id && result.contentVersion == work.contentVersion && result.entryIds == ids)
    with(result.content) {
        require(school == work.school && campus == work.campus && name == work.name && author == work.author)
        require(schemaVersion == work.schemaVersion && senderAppVersion == work.senderAppVersion)
        require(merchants.map { it.name } == ids.map(names::getValue))
        require(merchants.all { it.contacts.isEmpty() })
    }
    return result
}

internal suspend fun CampusListService.resumeCatalog(
    imports: PendingListImports, entry: PendingListImports.Entry,
): CatalogDelivery {
    imports.read(entry)
    val revision = checkNotNull(entry.info?.catalog)
    val work = catalog().singleOrNull {
        it.id == revision.listId && it.contentVersion == revision.contentVersion
    } ?: throw CampusServiceError(404, "not_found")
    return select(work, revision.entryIds)
}

internal suspend fun AppContainer.previewCatalog(delivery: CatalogDelivery): TemplateImportPreview {
    val campuses = database.catalogImportDao().all()
        .groupBy({ it.merchantId }, { MatchCampus(it.school, it.campus) }).mapValues { it.value.toSet() }
    val preview = backupService.previewTemplate(
        delivery.pack().encode().encodeToByteArray(),
        MatchCampus(delivery.content.school, delivery.content.campus), campuses,
    )
    return backupService.reviewTemplate(preview, preview.merchants.map { it.sourceId }.toSet())
}

internal data class CatalogCommitResult(val summary: ImportSummary, val rows: List<CatalogImport>)

internal suspend fun AppContainer.commitCatalog(
    delivery: CatalogDelivery, preview: TemplateImportPreview,
): CatalogCommitResult = database.withTransaction {
    require(preview.pack == delivery.pack().validated())
    val summary = backupService.confirmTemplate(preview, checkNotNull(preview.reviewedIds))
    val rows = preview.merchants.mapIndexedNotNull { index, diff ->
        val localId = summary.localMerchantIds[diff.sourceId] ?: return@mapIndexedNotNull null
        with(delivery.content) {
            CatalogImport(delivery.id, delivery.entryIds[index], localId, delivery.contentVersion,
                school, campus, name, author, Json.encodeToString(diff.incoming))
        }
    }
    database.catalogImportDao().save(rows)
    CatalogCommitResult(summary, rows)
}
