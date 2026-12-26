package com.campuseats.campus

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val selectionPattern = Regex("M[A-Za-z0-9_-]{22}")
private val codePattern = Regex("P[A-Za-z0-9_-]{22}")
internal data class PublicShop(val work: CatalogWork, val entries: List<CatalogMerchant>, val whole: Boolean = false) {
    val ids get() = entries.map { it.id }
}

internal fun parseShopCode(text: String): String? =
    text.trim().removeSurrounding("今吃食单【", "】").takeIf { codePattern.matches(it) || selectionPattern.matches(it) || activityCode.matches(it) || opinionCode.matches(it) || foodCode.matches(it) || privateCode.matches(it) }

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

internal suspend fun CampusListService.shareSelection(work: CatalogWork, ids: Set<String>, whole: Boolean): String {
    require(whole == ids.isEmpty() && work.merchants.map { it.id }.containsAll(ids))
    val response = post("shares/selection", buildJsonObject {
        put("id", work.id)
        put("contentVersion", work.contentVersion)
        put("whole", whole)
        putJsonArray("entryIds") { ids.forEach { add(it) } }
    }, null)
    val code = response.getValue("code").jsonPrimitive.content
    require(selectionPattern.matches(code))
    return "今吃食单【$code】"
}

internal suspend fun CampusListService.resolveShop(code: String): PublicShop {
    require(codePattern.matches(code) || selectionPattern.matches(code))
    val response = post("shares/resolve", buildJsonObject { put("code", code) }, null)
    val id = response.getValue("id").jsonPrimitive.content
    val version = response.getValue("contentVersion").jsonPrimitive.int
    val batch = selectionPattern.matches(code)
    val whole = batch && response.getValue("whole").jsonPrimitive.boolean
    val ids = if (batch) response.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
        else listOf(response.getValue("entryId").jsonPrimitive.content)
    val work = catalog().singleOrNull { it.id == id && it.contentVersion == version }
        ?: throw CampusServiceError(409, "share_version_changed")
    if (work.schemaVersion != com.campuseats.storage.backup.RULE_PACK_VERSION ||
        work.senderAppVersion.code > com.campuseats.update.AppVersion.current.code) {
        throw CampusServiceError(426, "upgrade_required")
    }
    val entries = work.merchants.filter { it.id in ids }
    if (entries.isEmpty() || entries.size != ids.size || (whole && entries != work.merchants)) {
        throw CampusServiceError(404, "share_unavailable")
    }
    return PublicShop(work, entries, whole)
}
