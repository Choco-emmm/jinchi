package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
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
)

fun CampusListDraft.forReview(
    nickname: String,
    selectedContacts: Map<Int, Set<RulePackContact>> = emptyMap(),
) = Submission(
    school, campus, name, author.ifBlank { nickname }, note,
    merchants.values.mapIndexed { index, merchant ->
        val chosen = selectedContacts[index].orEmpty()
        merchant.copy(
            contacts = merchant.contacts.distinct().filter { it in chosen },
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
        )
    }
}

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

suspend fun AuthorAccount.submit(owner: String, draft: CampusListDraft, content: Submission): AuthorWork =
    wire.decodeFromJsonElement(post(owner, "works/submit", buildJsonObject {
        draft.workId?.let { put("id", it) }
        if (draft.baseVersion > 0) {
            put("baseVersion", draft.baseVersion)
            put("entryIds", wire.encodeToJsonElement(draft.merchants.keys.map { draft.entryIds[it] }))
        }
        put("content", wire.encodeToJsonElement(content))
    }))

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
