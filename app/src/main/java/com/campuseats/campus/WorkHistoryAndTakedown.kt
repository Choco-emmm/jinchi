package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

@Serializable
data class WorkVersion(val version: Int, val published: Long, val summary: String)

@Serializable
data class WorkVersionDiff(
    val added: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val modified: List<String> = emptyList(),
    val restricted: List<String> = emptyList(),
)

@Serializable
data class WorkComparison(val current: AuthorWork, val snapshot: AuthorWork, val diff: WorkVersionDiff)

enum class RestorePart(val label: String) {
    DETAILS("标题、署名和说明"), DESIGN("主题与封面"), SCOPE("适用范围"), ITEMS("商家、推荐、章节和排序"),
}

/** Compare sanitized snapshots by stable merchant identity, independent of display order. */
fun WorkComparison.merchantDiff(): WorkVersionDiff {
    val before = current.entryIds.zip(current.content.merchants).toMap()
    val after = snapshot.entryIds.zip(snapshot.content.merchants).toMap()
    return WorkVersionDiff(
        added = (after.keys - before.keys).toList(),
        removed = (before.keys - after.keys).toList(),
        modified = before.keys.filter { it in after && before[it] != after[it] },
        restricted = diff.restricted.filter { it.startsWith("merchants.") },
    )
}

val AuthorWork.authorTakedown: Boolean get() = removedBy == "author_takedown"
val AuthorWork.takedownLabel: String?
    get() = when {
        authorTakedown -> "作者自行下架"
        removedBy == "admin_takedown" || status == "removed" -> "管理员下架"
        else -> null
    }

fun WorkComparison.restoreDraft(owner: String, parts: Set<RestorePart>): CampusListDraft {
    require(parts.isNotEmpty() && current.id == snapshot.id)
    require(snapshot.contentVersion in 1..current.contentVersion)
    require(current.takedownLabel == null || current.authorTakedown)
    // Both sides are filtered on the server. Never merge unsanitized local contacts.
    val old = snapshot.content
    var content = current.content
    if (RestorePart.DETAILS in parts) content = content.copy(name = old.name, author = old.author, note = old.note)
    if (RestorePart.DESIGN in parts) content = content.copy(themes = old.themes, cover = old.cover)
    if (RestorePart.SCOPE in parts) content = content.copy(
        school = old.school, campus = old.campus, scopeKind = old.scopeKind,
        scopeTargets = old.scopeTargets, region = old.region, minScopeVersion = old.minScopeVersion,
    )
    val items = RestorePart.ITEMS in parts
    if (items) content = content.copy(
        merchants = old.merchants, recommendations = old.recommendations, sections = old.sections,
        entryOrder = old.entryOrder, entrySources = old.entrySources,
    )
    val keys = if (items) snapshot.entryIds else current.entryIds
    require(keys.size == content.merchants.size && keys.distinct().size == keys.size)
    val fresh = current.copy(content = content, entryIds = keys).correction(owner)
    // Removed merchants keep their local keys but request fresh server identities.
    return fresh.copy(
        entryIds = fresh.entryIds.filterKeys { it in current.entryIds },
        restoredFromVersion = snapshot.contentVersion,
    )
}

suspend fun AuthorAccount.workVersions(owner: String, id: String): List<WorkVersion> =
    publicationWire.decodeFromJsonElement(post(owner, "works/versions", buildJsonObject {
        put("id", id)
    }).getValue("versions"))

suspend fun AuthorAccount.compareVersion(owner: String, id: String, version: Int): WorkComparison =
    publicationWire.decodeFromJsonElement(post(owner, "works/versions", buildJsonObject {
        put("id", id)
        put("version", version)
    }))

suspend fun AuthorAccount.takeDown(owner: String, work: AuthorWork): AuthorWork =
    publicationWire.decodeFromJsonElement(post(owner, "works/takedown", buildJsonObject {
        put("id", work.id)
        put("baseVersion", work.contentVersion)
    }))
