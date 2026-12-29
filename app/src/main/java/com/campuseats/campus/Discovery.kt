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

/**
 * 目录条目公开投影（B11 多人推荐聚合用）。只携带可对外的公开资料，
 * 不含联系方式、渠道、群绑定等私有字段；身份以稳定标识为准，不靠店名文本匹配。
 */
@Serializable
data class CatalogEntry(
    val id: String = "",
    val name: String,
    val entryKind: String = ENTRY_KIND_MERCHANT,
    val placeId: String? = null,
    val placeKind: String? = null,
    val parentCanteenId: String? = null,
    val supplyMode: String = "",
    val aliases: List<String> = emptyList(),
    val canteen: String? = null,
    val floor: String? = null,
    val stall: String? = null,
    val ruleNote: String? = null,
    val publicIntro: String? = null,
    val recommendedDish: RecommendedDish? = null,
    val section: String? = null,
    val bookingWindowRules: List<com.campuseats.storage.BookingWindowRule> = emptyList(),
    val pickupPoints: List<String> = emptyList(),
    val campusDeliveryRules: List<CampusDeliveryRule> = emptyList(),
)

@Serializable
data class CatalogWork(
    val id: String, val school: String, val campus: String, val name: String,
    val author: String, val note: String, val contentVersion: Int, val updated: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion, val merchants: List<CatalogMerchant>,
    val importCount: Int = 0,
    val derivedFrom: DerivedOrigin? = null,
    /** 与 [merchants] 对齐的公开条目投影；旧目录或缺省为空列表。 */
    val items: List<CatalogEntry> = emptyList(),
    /** 食单推荐的具体单品/场所；旧目录或旧版本缺省为空列表。 */
    val recommendations: List<com.campuseats.storage.backup.ListRecommendation> = emptyList(),
    /** 适用范围；缺 scopeKind 的旧作品按 school 是否为空解释，见 [effectiveScopeKind]。 */
    val scopeKind: String? = null,
    val scopeTargets: List<CampusScopeTarget>? = null,
    val region: String? = null,
    val minScopeVersion: Int? = null,
    /** 区域范围只用于发现，不承诺跨校区送达。 */
    val crossCampusDelivery: Boolean = true,
    val scopeNote: String? = null,
    val sections: List<String> = emptyList(),
    val entryOrder: List<String> = emptyList(),
    val authorKey: String? = null,
)

/** Missing state on older servers means not delivered, including an empty contacts array. */
@Serializable
data class CatalogContactState(val status: String, val revision: String) {
    companion object {
        const val AVAILABLE = "available"
        const val DISABLED = "disabled"
        const val REMOVED = "removed"
    }
}

@Serializable
data class CatalogDelivery(
    val id: String, val contentVersion: Int, val updated: Long,
    val entryIds: List<String>, val content: Submission,
    val importCount: Int = 0,
    /** 仅预览响应携带；确认导入后凭它按同一作品版次与商家范围换取联系方式。 */
    val confirmToken: String = "",
    val importReceipt: String = "",
    @kotlinx.serialization.Transient val shareCode: String? = null,
    val contactStates: Map<String, CatalogContactState> = emptyMap(),
) {
    fun pack() = with(content) {
        RulePack(RULE_PACK_TYPE, schemaVersion, updated * 1000, merchants, name, author, note,
            senderAppVersion, contentVersion, themes = themes, cover = cover,
            recommendations = recommendations, sections = sections, entryOrder = entryOrder)
    }
}

@Serializable
data class CatalogContactNotice(
    val workId: String,
    val entryId: String,
    val field: String,
    val updated: Long = 0,
)

private val catalogJson = Json { ignoreUnknownKeys = true }

suspend fun CampusListService.recordCatalogImport(workId: String, deviceToken: String): Int {
    val response = post("catalog/import", buildJsonObject {
        put("workId", workId)
        put("deviceToken", deviceToken)
    }, null)
    return response["importCount"]?.jsonPrimitive?.int ?: 0
}

suspend fun CampusListService.catalog(): List<CatalogWork> =
    readCatalog(null).works

internal data class CatalogSnapshot(val works: List<CatalogWork>, val removedWorkId: String?)

internal suspend fun CampusListService.readCatalog(checkWorkId: String?): CatalogSnapshot {
    val response = post("catalog", buildJsonObject {
        put("scopeVersion", SCOPE_VERSION)
        if (checkWorkId != null) put("checkWorkId", checkWorkId)
    }, null)
    val works = decodePublicWorks(response)
    val removed = response["removedWorkId"] as? JsonPrimitive
    return CatalogSnapshot(works, removed?.takeIf { it.isString }?.content)
}

internal fun decodePublicWorks(response: JsonObject): List<CatalogWork> =
    catalogJson.decodeFromJsonElement<List<CatalogWork>>(response.getValue("works"))
        .map { work ->
            // Earlier servers sent the stable IDs only on the parallel merchants array.
            if (work.items.isEmpty()) return@map work
            require(work.items.size == work.merchants.size)
            work.copy(items = work.items.zip(work.merchants) { item, merchant ->
                require(item.name == merchant.name && (item.id.isEmpty() || item.id == merchant.id))
                item.copy(id = merchant.id)
            })
        }

suspend fun CampusListService.select(work: CatalogWork, ids: List<String>, shareCode: String? = null): CatalogDelivery {
    if (work.schemaVersion != RULE_PACK_VERSION) throw RulePackFileError(BAD_VERSION)
    val names = work.merchants.associate { it.id to it.name }
    require(ids.distinct() == ids && names.keys.containsAll(ids))
    require(ids.isNotEmpty() || work.recommendations.isNotEmpty())
    val response = post("catalog/select", buildJsonObject {
        if (shareCode != null) put("shareCode", shareCode)
        put("id", work.id)
        put("contentVersion", work.contentVersion)
        put("entryIds", Json.encodeToJsonElement(ids))
    }, null)
    val result = catalogJson.decodeFromJsonElement<CatalogDelivery>(response)
    require(result.id == work.id && result.contentVersion == work.contentVersion && result.entryIds == ids)
    require(ids.containsAll(result.contactStates.keys))
    with(result.content) {
        require(school == work.school && campus == work.campus && name == work.name && author == work.author)
        require(schemaVersion == work.schemaVersion && senderAppVersion == work.senderAppVersion)
        require(merchants.map { it.name } == ids.map(names::getValue))
        require(merchants.all { it.contacts.isEmpty() })
    }
    return result.copy(shareCode = shareCode)
}

internal suspend fun CampusListService.deliverContacts(preview: CatalogDelivery): CatalogDelivery {
    if (preview.content.schemaVersion != RULE_PACK_VERSION) throw RulePackFileError(BAD_VERSION)
    if (preview.confirmToken.isBlank()) throw CampusServiceError(403, "confirmation_required")
    val ids = preview.entryIds
    val names = preview.content.merchants.map { it.name }
    val response = post("catalog/deliver", buildJsonObject {
        put("id", preview.id)
        put("contentVersion", preview.contentVersion)
        put("entryIds", Json.encodeToJsonElement(ids))
        put("confirmToken", preview.confirmToken)
    }, null)
    val result = catalogJson.decodeFromJsonElement<CatalogDelivery>(response)
    require(result.id == preview.id && result.contentVersion == preview.contentVersion && result.entryIds == ids)
    require(ids.containsAll(result.contactStates.keys))
    with(result.content) {
        require(school == preview.content.school && campus == preview.content.campus &&
            name == preview.content.name && author == preview.content.author)
        require(schemaVersion == preview.content.schemaVersion &&
            senderAppVersion == preview.content.senderAppVersion)
        require(merchants.map { it.name } == names)
        require(merchants.all { merchant -> merchant.contacts.all {
            it.qrBase64.isEmpty() && it.wechatId.length <= 128 && it.phone.length <= 64 && it.joinInstructions.length <= 4096
        } })
    }
    return result
}

suspend fun CampusListService.contactNotices(
    items: List<Pair<String, String>>,
): List<CatalogContactNotice> {
    if (items.isEmpty()) return emptyList()
    val notices = mutableListOf<CatalogContactNotice>()
    items.distinct().chunked(100).forEach { chunk ->
        val response = post("catalog/notices", buildJsonObject {
            put("items", Json.encodeToJsonElement(chunk.map { (workId, entryId) ->
                buildJsonObject {
                    put("workId", workId)
                    put("entryId", entryId)
                }
            }))
        }, null)
        notices += catalogJson.decodeFromJsonElement<List<CatalogContactNotice>>(response.getValue("notices"))
    }
    return notices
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

internal suspend fun AppContainer.recheckCatalogDelivery(
    preview: TemplateImportPreview, delivery: CatalogDelivery,
): TemplateImportPreview {
    val ids = checkNotNull(preview.reviewedIds)
    require(ids == preview.merchants.map { it.sourceId }.toSet() && ids.size == delivery.entryIds.size)
    val deliveredContacts = delivery.entryIds.indices.associate { index ->
        index.toString() to delivery.content.merchants[index].contacts
    }
    return backupService.reviewTemplate(preview, ids, preview.decisions, deliveredContacts)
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
