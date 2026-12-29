package com.campuseats.campus

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal data class PublicAuthorInfo(
    val bio: String = "",
    val school: String = "",
    val campus: String = "",
) {
    fun fields() = buildJsonObject {
        put("bio", bio.trim())
        put("school", school.trim())
        put("campus", campus.trim())
    }
}

internal data class PublicAuthor(val nickname: String, val profile: PublicAuthorInfo, val works: List<CatalogWork>)

internal fun JsonObject.publicAuthorInfo() = PublicAuthorInfo(
    bio = get("bio")?.jsonPrimitive?.content.orEmpty(),
    school = get("school")?.jsonPrimitive?.content.orEmpty(),
    campus = get("campus")?.jsonPrimitive?.content.orEmpty(),
)

/** Public lookup uses a currently published work, never the user's login credentials or a byline match. */
internal suspend fun CampusListService.publicAuthor(source: CatalogWork): PublicAuthor {
    val response = post("catalog/author", buildJsonObject {
        put("workId", source.id)
        put("scopeVersion", SCOPE_VERSION)
    }, null)
    val profile = response.getValue("profile").jsonObject
    val works = decodePublicWorks(response)
    val owner = works.firstOrNull { it.id == source.id }?.authorKey
    if (owner.isNullOrBlank()) throw CampusServiceError(404, "author_unavailable")
    return PublicAuthor(
        nickname = profile.getValue("nickname").jsonPrimitive.content,
        profile = profile.publicAuthorInfo(),
        works = works.filter { it.authorKey == owner }.distinctBy { it.id }.sortedByDescending { it.updated },
    )
}
