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
    /** 食单章节名称列表（C07）；与供给形态正交，旧内容缺省为空列表。 */
    val sections: List<String> = emptyList(),
    /** 公开条目顺序（`m:<merchantIndex>`、`r:<recId>`）；旧内容缺省为空列表。 */
    val entryOrder: List<String> = emptyList(),
)

fun CampusListDraft.scope() = ListScope(scopeKind, school, campus, scopeTargets, region)

internal fun CampusListDraft.orderedMerchantKeys(): List<String> {
    if (entryOrder.isEmpty()) return merchants.keys.toList()
    val ordered = entryOrder.asSequence()
        .filter { it.startsWith("m:") }
        .map { it.removePrefix("m:") }
        .filter { it in merchants }
        .distinct()
        .toList()
    return ordered + merchants.keys.filterNot { it in ordered }
}

private fun CampusListDraft.orderedRecommendations(): List<ListRecommendation> {
    if (entryOrder.isEmpty()) return recommendations
    val byId = recommendations.associateBy { it.id }
    val ordered = entryOrder.asSequence()
        .filter { it.startsWith("r:") }
        .map { it.removePrefix("r:") }
        .mapNotNull { byId[it] }
        .distinctBy { it.id }
        .toList()
    val seen = ordered.mapTo(mutableSetOf()) { it.id }
    return ordered + recommendations.filterNot { it.id in seen }
}

/** 仅公开本次投稿条目实际使用的章节，未分配、已删除和未选中的条目不能带出私人章节名。 */
internal fun CampusListDraft.publicSectionNames(
    merchantKeys: Collection<String>,
    publicRecommendations: List<ListRecommendation>,
): List<String> {
    val used = buildSet {
        merchantKeys.forEach { key -> merchantSections[key]?.trim()?.let { add(it) } }
        publicRecommendations.forEach { rec -> recommendationSections[rec.id]?.trim()?.let { add(it) } }
    }
    return sections.map { it.trim() }.filter { it.isNotEmpty() && it in used }.distinct()
}

fun CampusListDraft.forReview(
    nickname: String,
    selectedContacts: Map<Int, Set<RulePackContact>> = emptyMap(),
): Submission {
    val originalIndexByKey = merchants.keys.withIndex().associate { it.value to it.index }
    val orderedKeys = orderedMerchantKeys()
    val publicMerchantIndexByKey = orderedKeys.withIndex().associate { it.value to it.index }
    val orderedRecs = normalizeListRecommendations(orderedRecommendations())
    val normalizedSections = publicSectionNames(orderedKeys, orderedRecs)
    val validSectionSet = normalizedSections.toSet()
    val validRecIds = orderedRecs.mapTo(mutableSetOf()) { it.id }
    val publicEntryOrder = if (entryOrder.isEmpty()) {
        emptyList()
    } else {
        entryOrder.mapNotNull { token ->
            when {
                token.startsWith("m:") -> publicMerchantIndexByKey[token.removePrefix("m:")]?.let { "m:$it" }
                token.startsWith("r:") -> token.removePrefix("r:").takeIf { it in validRecIds }?.let { "r:$it" }
                else -> null
            }
        }.distinct()
    }

    return Submission(
        school, campus, name, author.ifBlank { nickname }, note,
        orderedKeys.map { localKey ->
            val merchant = merchants.getValue(localKey)
            val originalIndex = originalIndexByKey[localKey] ?: -1
            val chosen = selectedContacts[originalIndex].orEmpty()
            val section = merchantSections[localKey]?.trim()?.takeIf { it in validSectionSet }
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
                section = section,
            )
        },
        RULE_PACK_VERSION, AppVersion.current,
        derivedFrom = sourceWorkId?.let { DerivedOrigin(it, sourceVersion, sourceAuthor.orEmpty(), sourceName.orEmpty()) },
        entrySources = if (sourceEntryIds.isEmpty()) emptyList()
        else orderedKeys.map { sourceEntryIds[it].orEmpty() },
        themes = normalizeThemes(themes),
        cover = cover,
        recommendations = orderedRecs.map { rec ->
            val section = recommendationSections[rec.id]?.trim()?.takeIf { it in validSectionSet }
            rec.publicCopy().copy(section = section)
        },
        scopeKind = scopeKind.takeIf { it != SCOPE_SINGLE_CAMPUS },
        scopeTargets = scopeTargets.takeIf { scopeKind == SCOPE_MULTI_CAMPUS },
        region = region.takeIf { scopeKind == SCOPE_REGION && it.isNotBlank() },
        minScopeVersion = scope().minScopeVersion,
        sections = normalizedSections,
        entryOrder = publicEntryOrder,
    )
}

/** 把公开版商家序号换成本机键，修订和另存副本共用。 */
internal fun CampusListDraft.withOrganization(content: Submission, keys: List<String>): CampusListDraft {
    val normalizedSections = content.sections.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val valid = normalizedSections.toSet()
    val validRecIds = recommendations.mapTo(mutableSetOf()) { it.id }
    return copy(
        sections = normalizedSections,
        merchantSections = keys.zip(content.merchants).mapNotNull { (key, merchant) ->
            merchant.section?.trim()?.takeIf { it in valid }?.let { key to it }
        }.toMap(),
        recommendationSections = content.recommendations.mapNotNull { rec ->
            rec.section?.trim()?.takeIf { it in valid && rec.id in validRecIds }?.let { rec.id to it }
        }.toMap(),
        entryOrder = content.entryOrder.mapNotNull { token ->
            when {
                token.startsWith("m:") -> token.removePrefix("m:").toIntOrNull()
                    ?.let { keys.getOrNull(it) }?.let { "m:$it" }
                token.startsWith("r:") -> token.takeIf { it.removePrefix("r:") in validRecIds }
                else -> null
            }
        }.distinct(),
    )
}

@Serializable
data class AuthorWork(
    val id: String,
    val status: String,
    val reason: String,
    val contentVersion: Int,
    val content: Submission,
    val entryIds: List<String>,
    @kotlinx.serialization.SerialName("removed_by") val removedBy: String? = null,
    val removalReason: String = "",
    val nextStep: String = "",
) {
    fun correction(owner: String): CampusListDraft {
        val sources = entryIds.zip(content.merchants).mapIndexedNotNull { index, (entryId, _) ->
            content.entrySources.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { entryId to it }
        }.toMap()
        return CampusListDraft(
            UUID.randomUUID().toString(), content.name, content.author, content.note,
            entryIds.zip(content.merchants).associate { (entryId, merchant) -> entryId to merchant.copy(section = null) },
            content.school, content.campus, id, owner,
            contentVersion, entryIds.associateWith { it },
            sourceWorkId = content.derivedFrom?.workId,
            sourceAuthor = content.derivedFrom?.author,
            sourceName = content.derivedFrom?.name,
            sourceVersion = content.derivedFrom?.version ?: 0,
            sourceEntryIds = sources,
            themes = content.themes,
            cover = content.cover,
            recommendations = content.recommendations.map { it.copy(section = null) },
            hasRevisionDetails = true,
            scopeKind = content.scopeKind ?: SCOPE_SINGLE_CAMPUS,
            scopeTargets = content.scopeTargets.orEmpty(),
            region = content.region.orEmpty(),
        ).withOrganization(content, entryIds)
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

internal val publicationWire = Json { ignoreUnknownKeys = true }
private val wire = publicationWire

suspend fun AuthorAccount.works(owner: String): List<AuthorWork> =
    wire.decodeFromJsonElement(post(owner, "works/mine", buildJsonObject {}).getValue("works"))

suspend fun AuthorAccount.version(owner: String, id: String, version: Int): AuthorWork =
    wire.decodeFromJsonElement(post(owner, "works/version", buildJsonObject {
        put("id", id)
        put("version", version)
    }))

// 修订时显式发送空章节，区分删除最后一章与旧客户端省略字段。
private fun Submission.toRevisionJson(): JsonObject = buildJsonObject {
    wire.encodeToJsonElement(this@toRevisionJson).jsonObject.forEach { (key, value) -> put(key, value) }
    put("sections", wire.encodeToJsonElement(sections))
    put("entryOrder", wire.encodeToJsonElement(entryOrder))
}

suspend fun AuthorAccount.submit(owner: String, draft: CampusListDraft, content: Submission): AuthorWork {
    val textOnlyContent = content.copy(merchants = content.merchants.map { merchant ->
        merchant.withPublicPlaceIds().copy(contacts = merchant.contacts.map { it.copy(qrBase64 = "") })
    })
    return wire.decodeFromJsonElement(post(owner, "works/submit", buildJsonObject {
        draft.workId?.let { put("id", it) }
        if (draft.baseVersion > 0) {
            put("baseVersion", draft.baseVersion)
            put("entryIds", wire.encodeToJsonElement(draft.orderedMerchantKeys().map { draft.entryIds[it] }))
        }
        if (draft.hasRevisionDetails && draft.baseVersion > 0) {
            put("clearedFields", buildJsonArray {
                if (content.themes.isEmpty()) add("themes")
                if (content.cover == null) add("cover")
                if (content.recommendations.isEmpty()) add("recommendations")
            })
        }
        put("content", if (draft.hasRevisionDetails && draft.baseVersion > 0) textOnlyContent.toRevisionJson()
            else wire.encodeToJsonElement(textOnlyContent))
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
        put("content", textOnlyContent.toRevisionJson())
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

enum class WorkReportReason(val code: String) {
    SPAM("spam"), IRRELEVANT("irrelevant"), INAPPROPRIATE_MEDIA("inappropriate_media"), OTHER("other"),
}

@Serializable
data class WorkViolationReport(val id: String, val status: String)

suspend fun CampusListService.submitWorkReport(
    workId: String,
    reason: WorkReportReason,
    note: String = "",
    installation: String? = null,
): WorkViolationReport {
    require(note.length <= 200)
    return wire.decodeFromJsonElement(post("work-reports/submit", buildJsonObject {
        put("workId", workId)
        put("reasonCode", reason.code)
        if (note.isNotBlank()) put("note", note.trim())
        if (!installation.isNullOrBlank()) put("installation", installation)
    }, null))
}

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
