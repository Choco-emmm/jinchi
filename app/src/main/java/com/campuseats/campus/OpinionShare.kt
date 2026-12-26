package com.campuseats.campus

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal val opinionCode = Regex("R[A-Za-z0-9_-]{22}")

@Serializable
internal data class OpinionRef(val id: String, val entryId: String, val contentVersion: Int, val original: Boolean)

@Serializable
internal data class OpinionPreview(
    val dish: Boolean, val focused: Boolean, val name: String, val school: String, val campus: String,
    val sources: List<OpinionRef>,
)

internal data class CurrentOpinion(val work: CatalogWork, val recommendation: CatalogRecommendation, val original: Boolean)

internal suspend fun CampusListService.shareOpinions(rec: CatalogRecommendation, dish: Boolean, focus: Boolean): String {
    val response = post("shares/opinions", buildJsonObject {
        put("id", rec.workId)
        put("entryId", rec.entryId)
        put("contentVersion", rec.contentVersion)
        put("dish", dish)
        put("focus", focus)
    }, null)
    val code = response.getValue("code").jsonPrimitive.content
    require(opinionCode.matches(code))
    return "今吃食单【$code】"
}

internal suspend fun CampusListService.openOpinions(code: String): Pair<OpinionPreview, List<CurrentOpinion>> {
    require(opinionCode.matches(code))
    val result = post("shares/resolve", buildJsonObject { put("code", code) }, null)
    val preview = Json.decodeFromJsonElement<OpinionPreview>(result)
    val works = catalog().filter { it.school == preview.school && it.campus == preview.campus }
    val groups = aggregateCatalog(works)
    val opinions = if (preview.dish) groups.dishes.map { it.recommenders } else groups.merchants.map { it.recommenders }
    val first = preview.sources.first()
    val matching = opinions.singleOrNull { group -> group.any { it.workId == first.id && it.entryId == first.entryId } }
        ?: throw CampusServiceError(409, "share_version_changed")
    return preview to preview.sources.map { ref ->
        val rec = matching.singleOrNull {
            it.workId == ref.id && it.entryId == ref.entryId && it.contentVersion == ref.contentVersion
        } ?: throw CampusServiceError(409, "share_version_changed")
        CurrentOpinion(works.single { it.id == rec.workId }, rec, ref.original)
    }
}
