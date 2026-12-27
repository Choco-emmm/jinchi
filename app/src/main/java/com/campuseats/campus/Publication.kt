package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.normalizeListRecommendations
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.normalizeThemes
import com.campuseats.storage.backup.withPublicPlaceIds
import com.campuseats.update.AppVersion
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class DerivedOrigin(
    val workId: String,
    val version: Int,
    val author: String,
    val name: String,
)

@Serializable
data class Submission(
    val school: String,
    val campus: String,
    val name: String,
    val author: String,
    val note: String,
    val merchants: List<RulePackMerchant>,
    val schemaVersion: Int,
    val senderAppVersion: AppVersion,
    val derivedFrom: DerivedOrigin? = null,
    val entrySources: List<String> = emptyList(),
    val themes: List<String> = emptyList(),
    val cover: ListCover? = null,
    /** 食单推荐的具体单品/场所；旧内容缺省为空列表。 */
    val recommendations: List<ListRecommendation> = emptyList(),
    /** 适用范围；null 表示旧的单校区。新范围同时带 [minScopeVersion]，旧客户端据此提示升级。 */
    val scopeKind: String? = null,
    val scopeTargets: List<CampusScopeTarget>? = null,
    val region: String? = null,
    val minScopeVersion: Int? = null,
)

fun CampusListDraft.scope() = ListScope(scopeKind, school, campus, scopeTargets, region)

fun CampusListDraft.forReview(
    nickname: String,
    selectedContacts: Map<Int, Set<RulePackContact>> = emptyMap(),
) = Submission(
    school, campus, name, author.ifBlank { nickname }, note,
    merchants.values.mapIndexed { index, merchant ->
        val chosen = selectedContacts[index].orEmpty()
        merchant.withPublicPlaceIds().copy(
            // ADR-0032：新旧版本都不得再发布联系人二维码，只保留文字联系方式。
            contacts = merchant.contacts.distinct()
                .filter { it in chosen }
                .map { it.copy(qrBase64 = "") },
            channels = emptyList(),
            messageAccess = merchant.messageAccess?.normalized(),
            bookingWindowRules = merchant.bookingWindowRules.mapIndexed { i, rule -> rule.copy(id = "r$i") },
            groupTemplates = merchant.groupTemplates.mapIndexed { i, template ->
                template.copy(referenceName = "参考规则 ${i + 1}")
            },
        )
    },
    RULE_PACK_VERSION, AppVersion.current,
    derivedFrom = sourceWorkId?.let { DerivedOrigin(it, sourceVersion, sourceAuthor.orEmpty(), sourceName.orEmpty()) },
    entrySources = if (sourceEntryIds.isEmpty()) emptyList()
    else merchants.keys.map { sourceEntryIds[it].orEmpty() },
    themes = normalizeThemes(themes),
    cover = cover,
    recommendations = normalizeListRecommendations(recommendations).map { it.publicCopy() },
    scopeKind = scopeKind.takeIf { it != SCOPE_SINGLE_CAMPUS },
    scopeTargets = scopeTargets.takeIf { scopeKind == SCOPE_MULTI_CAMPUS },
    region = region.takeIf { scopeKind == SCOPE_REGION && it.isNotBlank() },
    minScopeVersion = scope().minScopeVersion,
)

@Serializable
data class AuthorWork(
    val id: String,
    val status: String,
    val reason: String,
    val contentVersion: Int,
    val content: Submission,
    val entryIds: List<String>,
) {
    fun correction(owner: String): CampusListDraft {
        val sources = entryIds.zip(content.merchants).mapIndexedNotNull { index, (entryId, _) ->
            content.entrySources.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { entryId to it }
        }.toMap()
        return CampusListDraft(
            UUID.randomUUID().toString(), content.name, content.author, content.note,
            entryIds.zip(content.merchants).toMap(), content.school, content.campus, id, owner,
            contentVersion, entryIds.associateWith { it },
            sourceWorkId = content.derivedFrom?.workId,
            sourceAuthor = content.derivedFrom?.author,
            sourceName = content.derivedFrom?.name,
            sourceVersion = content.derivedFrom?.version ?: 0,
            sourceEntryIds = sources,
            themes = content.themes,
            cover = content.cover,
            recommendations = content.recommendations,
            hasRevisionDetails = true,
            scopeKind = content.scopeKind ?: SCOPE_SINGLE_CAMPUS,
            scopeTargets = content.scopeTargets.orEmpty(),
            region = content.region.orEmpty(),
        )
    }
}

/** 采纳只改本机草稿的发团规律说明（带幂等标记），不自动投稿或发布。 */
fun CampusListDraft.adoptFeedback(item: FeedbackItem): CampusListDraft {
    val localId = entryIds.entries.firstOrNull { it.value == item.entryId }?.key
        ?: merchants.entries.firstOrNull { it.value.name == item.merchantName }?.key
        ?: error("食单中未找到对应商家")
    val merchant = merchants.getValue(localId)
    val marker = "【食单反馈】${item.message}"
    val previous = merchant.ruleNote.orEmpty()
    if (previous.contains(marker)) return this
    val nextNote = if (previous.isBlank()) marker else previous.trimEnd() + "\n" + marker
    return copy(merchants = merchants + (localId to merchant.copy(ruleNote = nextNote)))
}

@Serializable
data class FeedbackItem(
    val id: String,
    val workId: String,
    val entryId: String,
    val kind: String = "correction",
    val message: String = "",
    val status: String = "open",
    val resolution: String = "",
    val workName: String = "",
    val merchantName: String = "",
    val school: String = "",
    val campus: String = "",
    val workVersion: Int = 1,
    val created: Long = 0,
    val updated: Long = 0,
)

@Serializable
data class ContactAppealView(
    val id: String = "",
    val status: String = "",
    val message: String = "",
    val resolution: String = "",
    val created: Long = 0,
    val updated: Long = 0,
)

@Serializable
data class ContactRestriction(
    val workId: String,
    val workName: String = "",
    val merchantName: String = "",
    val entryId: String,
    val field: String,
    val ref: String,
    val maskedValue: String = "",
    val reason: String = "",
    val nextStep: String = "",
    val versions: List<Int> = emptyList(),
    val updated: Long = 0,
    val appeal: ContactAppealView? = null,
)

@Serializable
data class ContactRestrictionsInfo(
    val restrictions: List<ContactRestriction> = emptyList(),
    val emailNotifications: Boolean = true,
)

private val wire = Json { ignoreUnknownKeys = true }

suspend fun AuthorAccount.works(owner: String): List<AuthorWork> =
    wire.decodeFromJsonElement(post(owner, "works/mine", buildJsonObject {}).getValue("works"))

suspend fun AuthorAccount.version(owner: String, id: String, version: Int): AuthorWork =
    wire.decodeFromJsonElement(post(owner, "works/version", buildJsonObject {
        put("id", id)
        put("version", version)
    }))

suspend fun AuthorAccount.submit(owner: String, draft: CampusListDraft, content: Submission): AuthorWork {
    val textOnlyContent = content.copy(merchants = content.merchants.map { merchant ->
        merchant.withPublicPlaceIds().copy(contacts = merchant.contacts.map { it.copy(qrBase64 = "") })
    })
    return wire.decodeFromJsonElement(post(owner, "works/submit", buildJsonObject {
        draft.workId?.let { put("id", it) }
        if (draft.baseVersion > 0) {
            put("baseVersion", draft.baseVersion)
            put("entryIds", wire.encodeToJsonElement(draft.merchants.keys.map { draft.entryIds[it] }))
        }
        if (draft.hasRevisionDetails && draft.baseVersion > 0) {
            put("clearedFields", buildJsonArray {
                if (content.themes.isEmpty()) add("themes")
                if (content.cover == null) add("cover")
                if (content.recommendations.isEmpty()) add("recommendations")
            })
        }
        put("content", wire.encodeToJsonElement(textOnlyContent))
    }))
}

suspend fun AuthorAccount.submitPartial(owner: String, payload: PartialSubmissionPayload): AuthorWork {
    val content = payload.submission
    val textOnlyContent = content.copy(merchants = content.merchants.map { merchant ->
        merchant.withPublicPlaceIds().copy(contacts = merchant.contacts.map { it.copy(qrBase64 = "") })
    })
    return wire.decodeFromJsonElement(post(owner, "works/submit", buildJsonObject {
        put("id", payload.workId)
        put("baseVersion", payload.baseVersion)
        put("entryIds", wire.encodeToJsonElement(payload.entryIds))
        if (payload.hasRevisionDetails && payload.baseVersion > 0) {
            put("clearedFields", buildJsonArray {
                if (content.themes.isEmpty()) add("themes")
                if (content.cover == null) add("cover")
                if (content.recommendations.isEmpty()) add("recommendations")
            })
        }
        put("content", wire.encodeToJsonElement(textOnlyContent))
    }))
}

suspend fun AuthorAccount.contactRestrictions(owner: String): ContactRestrictionsInfo =
    wire.decodeFromJsonElement(post(owner, "works/contact-restrictions", buildJsonObject {}))

suspend fun AuthorAccount.submitContactAppeal(
    owner: String,
    restriction: ContactRestriction,
    message: String,
): ContactAppealView =
    wire.decodeFromJsonElement(post(owner, "works/contact-appeals", buildJsonObject {
        put("workId", restriction.workId)
        put("entryId", restriction.entryId)
        put("field", restriction.field)
        put("ref", restriction.ref)
        put("message", message.trim())
    }))

suspend fun AuthorAccount.setEmailNotifications(owner: String, enabled: Boolean): Boolean =
    post(owner, "works/notifications", buildJsonObject { put("enabled", enabled) })
        .getValue("enabled").jsonPrimitive.boolean

suspend fun CampusListService.submitFeedback(
    workId: String,
    entryId: String,
    message: String,
    kind: String = "correction",
): FeedbackItem = wire.decodeFromJsonElement(post("feedback/submit", buildJsonObject {
    put("workId", workId)
    put("entryId", entryId)
    put("kind", kind)
    put("message", message.trim())
}, null))

suspend fun AuthorAccount.feedback(owner: String): List<FeedbackItem> =
    wire.decodeFromJsonElement(post(owner, "works/feedback", buildJsonObject {}).getValue("feedback"))

suspend fun AuthorAccount.handleFeedback(owner: String, id: String, action: String): FeedbackItem =
    wire.decodeFromJsonElement(post(owner, "works/feedback/handle", buildJsonObject {
        put("id", id)
        put("action", action)
    }))
