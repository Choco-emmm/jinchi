package com.campuseats.campus

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val codePattern = Regex("P[A-Za-z0-9_-]{22}")
internal data class PublicShop(val work: CatalogWork, val entry: CatalogMerchant) {
    val scope get() = FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf(entry.id))
}

internal fun parseShopCode(text: String): String? =
    text.trim().removeSurrounding("今吃食单【", "】").takeIf { codePattern.matches(it) || privateCode.matches(it) }

internal suspend fun CampusListService.shareShop(work: CatalogWork, entry: CatalogMerchant): String {
    require(entry in work.merchants)
    val response = post("shares/public", buildJsonObject {
        put("id", work.id)
        put("contentVersion", work.contentVersion)
        put("entryId", entry.id)
    }, null)
    val code = response.getValue("code").jsonPrimitive.content
    require(codePattern.matches(code))
    return "今吃食单【$code】"
}

internal suspend fun CampusListService.resolveShop(code: String): PublicShop {
    require(codePattern.matches(code))
    val response = post("shares/resolve", buildJsonObject { put("code", code) }, null)
    val id = response.getValue("id").jsonPrimitive.content
    val version = response.getValue("contentVersion").jsonPrimitive.int
    val entryId = response.getValue("entryId").jsonPrimitive.content
    val work = catalog().singleOrNull { it.id == id && it.contentVersion == version }
        ?: throw CampusServiceError(409, "share_version_changed")
    val entry = work.merchants.singleOrNull { it.id == entryId }
        ?: throw CampusServiceError(404, "share_unavailable")
    return PublicShop(work, entry)
}
