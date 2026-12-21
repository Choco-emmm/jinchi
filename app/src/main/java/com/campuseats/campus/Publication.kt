package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.update.AppVersion
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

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
)

fun CampusListDraft.forReview(nickname: String) = Submission(
    school, campus, name, author.ifBlank { nickname }, note,
    merchants.values.map { merchant ->
        merchant.copy(
            contacts = emptyList(), channels = emptyList(),
            bookingWindowRules = merchant.bookingWindowRules.mapIndexed { i, rule -> rule.copy(id = "r$i") },
            groupTemplates = merchant.groupTemplates.mapIndexed { i, template ->
                template.copy(referenceName = "参考规则 ${i + 1}")
            },
        )
    },
    RULE_PACK_VERSION, AppVersion.current,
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
    fun correction(owner: String) = CampusListDraft(
        UUID.randomUUID().toString(), content.name, content.author, content.note,
        entryIds.zip(content.merchants).toMap(), content.school, content.campus, id, owner,
    )
}

private val wire = Json { ignoreUnknownKeys = true }

suspend fun AuthorAccount.works(owner: String): List<AuthorWork> =
    wire.decodeFromJsonElement(post(owner, "works/mine", buildJsonObject {}).getValue("works"))

suspend fun AuthorAccount.submit(owner: String, workId: String?, content: Submission): AuthorWork =
    wire.decodeFromJsonElement(post(owner, "works/submit", buildJsonObject {
        if (workId != null) put("id", workId)
        put("content", wire.encodeToJsonElement(content))
    }))

