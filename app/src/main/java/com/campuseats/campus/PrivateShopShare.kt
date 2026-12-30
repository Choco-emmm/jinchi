package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.core.AppContainer
import com.campuseats.storage.db.CatalogImport
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.*
import com.campuseats.update.AppVersion
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

internal val privateCode = Regex("[SB][A-Za-z0-9_-]{22}")
private val shopUrl = Regex("https://[A-Za-z0-9.-]+(/[A-Za-z0-9._/-]*)?")

internal fun RulePackChoice.privateSnapshot(includeContacts: Boolean) = RulePackMerchant(
    name = merchant.name, supplyMode = merchant.supplyMode, venueKind = merchant.venueKind,
    canteen = merchant.canteen, floor = merchant.floor, stall = merchant.stall,
    channels = merchant.channels.filterNot { it.platform == ChannelPlatform.WECHAT_GROUP }.map {
        val target = it.rawTarget.substringBefore('?').substringBefore('#')
        RulePackChannel(it.platform, it.platform.displayName, target.takeIf(shopUrl::matches).orEmpty())
    }.distinct(),
    bookingWindowRules = merchant.bookingWindowRules.mapIndexed { i, rule -> rule.copy(id = "r$i") },
    groupTemplates = merchant.groupTemplates.mapIndexed { i, rule -> rule.copy(referenceName = "参考规则 " + (i + 1)) },
    pickupPoints = availablePoints,
    contacts = if (includeContacts) availableContacts.map { it.copy(qrBase64 = "") }
        .filterNot { it == RulePackContact() } else emptyList(),
)

@Serializable
internal class PrivateShareRow(
    val code: String, val management: String, val created: Long, val expires: Long,
    val merchantId: String = "", val name: String = "",
    val sourceIds: List<String> = emptyList(), val foodDraft: List<SharedFood> = emptyList(),
)

internal class PrivateShopStore(private val dir: File) {
    private fun file(code: String): File {
        require(parseShopCode(code) == code)
        return dir.resolve(code)
    }

    @Synchronized
    private fun installation(name: String = "installation"): String {
        dir.mkdirs()
        val id = dir.resolve(name)
        if (!id.exists()) id.writeText(UUID.randomUUID().toString())
        return id.readText()
    }

    // Keep anonymous reporting independent from sharing and from the reverse proxy IP.
    suspend fun reportInstallation() = withContext(Dispatchers.IO) { installation("report-installation") }

    suspend fun list() = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().filter { parseShopCode(it.name) == it.name }.map {
            Json.decodeFromString<PrivateShareRow>(it.readText())
        }.sortedByDescending { it.created }
    }

    private fun preference(merchantId: String) =
        dir.resolve("source-" + UUID.nameUUIDFromBytes(merchantId.encodeToByteArray()))

    suspend fun preferredSource(merchantId: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val file = preference(merchantId)
        if (!file.exists()) return@withContext null
        val ids = file.readLines()
        if (ids.size == 2) ids.first() to ids.last() else null
    }

    suspend fun preferOriginal(merchantId: String, workId: String, entryId: String) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        preference(merchantId).writeText(workId + "\n" + entryId)
    }

    suspend fun days() = withContext(Dispatchers.IO) {
        val f = dir.resolve("days")
        if (f.exists()) f.readText().toIntOrNull()?.takeIf { it in listOf(1,7,30) } ?: 7 else 7
    }

    suspend fun create(service: CampusListService, shop: RulePackMerchant, days: Int, merchantId: String = ""): String =
        issue(service, "merchant", Json.encodeToJsonElement(shop), days, merchantId, shop.name)

    suspend fun shareActivity(service: CampusListService, activity: SharedActivity, days: Int, merchantId: String, activityId: String = "") =
        issue(service, "activity", Json.encodeToJsonElement(activity), days, merchantId, activity.merchant, listOf(activityId))

    suspend fun shareFood(service: CampusListService, items: List<SharedFood>, days: Int): String {
        require(items.size in 1..30)
        return issue(service, "items", Json.encodeToJsonElement(items), days, "", items.first().name, foodDraft = items)
    }

    suspend fun createBatch(service: CampusListService, entries: JsonArray, days: Int, name: String, ids: List<String> = emptyList()): String =
        issue(service, "entries", entries, days, "", name, ids)

    private suspend fun issue(
        service: CampusListService, key: String, content: JsonElement, days: Int, merchantId: String, name: String,
        ids: List<String> = emptyList(), foodDraft: List<SharedFood> = emptyList(),
    ): String = withContext(Dispatchers.IO + NonCancellable) {
            require(days in listOf(1, 7, 30))
            val result = service.post("shares/private", buildJsonObject {
                put("installation", installation())
                put("days", days)
                put(key, content)
                put("schemaVersion", RULE_PACK_VERSION)
                put("senderAppVersion", Json.encodeToJsonElement(AppVersion.current))
            }, null)
            persist(service, result, merchantId, name, days, key == "merchant", ids, foodDraft)
        }

    suspend fun forward(service: CampusListService, route: String, body: JsonObject, name: String, pattern: Regex) =
        withContext(Dispatchers.IO + NonCancellable) {
            val result = service.post(route, buildJsonObject {
                body.forEach { (key, value) -> put(key, value) }
                put("installation", installation())
            }, null)
            require(pattern.matches(result.getValue("code").jsonPrimitive.content))
            persist(service, result, "", name, null, false)
        }

    private suspend fun persist(
        service: CampusListService, result: JsonObject, merchantId: String, name: String,
        days: Int?, clearPreference: Boolean,
        ids: List<String> = emptyList(), foodDraft: List<SharedFood> = emptyList(),
    ): String {
        val row = Json.decodeFromJsonElement<PrivateShareRow>(buildJsonObject {
            result.forEach { (k,v) -> put(k,v) }
            put("sourceIds", Json.encodeToJsonElement(ids))
            put("foodDraft", Json.encodeToJsonElement(foodDraft))
            put("merchantId", merchantId)
            put("name", name)
        })
        require(row.management.isNotBlank())
        val target = file(row.code)
        try {
            if (days != null) dir.resolve("days").writeText(days.toString())
            val temp = dir.resolve(row.code + ".tmp")
            try {
                temp.writeText(Json.encodeToString(PrivateShareRow.serializer(), row))
                check(temp.renameTo(target))
                if (clearPreference) preference(merchantId).delete()
            } finally { temp.delete() }
        } catch (e: Exception) {
            runCatching { revoke(service, row) }
            throw e
        }
        return "今吃食单【" + row.code + "】"
    }

    suspend fun revoke(service: CampusListService, row: PrivateShareRow) = withContext(Dispatchers.IO) {
        try {
            val result = service.post("shares/revoke", buildJsonObject {
                put("code", row.code)
                put("management", row.management)
            }, null)
            check(result.getValue("revoked").jsonPrimitive.boolean)
        } catch (e: CampusServiceError) {
            if (e.status != 410) throw e
        }
        file(row.code).delete()
        Unit
    }
}

@Serializable
internal data class ShopOrigin(
    val workId: String, val entryId: String, val name: String, val author: String, val version: Int,
    val school: String, val campus: String,
)

@Serializable
internal class SharedEntry(
    val index: Int, val merchant: RulePackMerchant, val origin: ShopOrigin? = null, val hasContacts: Boolean = false,
)

@Serializable
internal class PrivatePreview(
    val merchant: RulePackMerchant? = null, val created: Long, val expires: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion,
    val confirmToken: String = "", val hasContacts: Boolean = false,
    val entries: List<SharedEntry> = emptyList(),
) {
    val items get() = merchant?.let { listOf(SharedEntry(0, it, hasContacts = hasContacts)) } ?: entries
    fun pack() = RulePack(RULE_PACK_TYPE, schemaVersion, created * 1000, items.map { it.merchant },
        name = "私人分享 · " + (merchant?.name ?: "${entries.size} 家店"), senderAppVersion = senderAppVersion, contentVersion = 1)
}

private val privateJson = Json { ignoreUnknownKeys = true }

internal suspend fun CampusListService.previewPrivate(code: String): PrivatePreview {
    require(privateCode.matches(code))
    val response = post("shares/preview", buildJsonObject { put("code", code) }, null)
    return privateJson.decodeFromJsonElement<PrivatePreview>(response).also { preview ->
        if (preview.schemaVersion != RULE_PACK_VERSION || preview.senderAppVersion.code > AppVersion.current.code) {
            throw CampusServiceError(426, "upgrade_required")
        }
        require(preview.confirmToken.isNotBlank() && preview.items.size in 1..50)
        require(if (code.startsWith("B")) preview.merchant == null else preview.merchant != null && preview.entries.isEmpty())
        preview.items.forEachIndexed { i, entry -> require(i == entry.index && entry.merchant.contacts.isEmpty()) }
    }
}

internal suspend fun CampusListService.deliverPrivate(
    code: String, initial: PrivatePreview, ids: Set<String>,
    receipt: (String) -> Unit = {},
    checks: (Map<String, List<String>>) -> Unit = {},
): Map<String, List<RulePackContact>> {
    val selected = initial.items.filter { it.index.toString() in ids }
    require(selected.size == ids.size && selected.isNotEmpty())
    val response = post("shares/deliver", buildJsonObject {
        put("code", code)
        put("confirmToken", initial.confirmToken)
        if (initial.entries.isNotEmpty()) {
            put("indices", Json.encodeToJsonElement(selected.map { it.index }))
            put("versions", Json.encodeToJsonElement(initial.items.map { it.origin?.version ?: 0 }))
        }
    }, null)
    val delivered = privateJson.decodeFromJsonElement<PrivatePreview>(response)
    require(delivered.expires == initial.expires && delivered.created == initial.created &&
        delivered.schemaVersion == initial.schemaVersion && delivered.senderAppVersion.code <= initial.senderAppVersion.code &&
        delivered.items.size == selected.size)
    response["importReceipt"]?.let { receipt(it.jsonPrimitive.content) }
    response["checks"]?.let { checks(Json.decodeFromJsonElement(it)) }
    return selected.zip(delivered.items).associate { (before, after) ->
        require(before.index == after.index && before.origin == after.origin &&
            after.merchant.copy(contacts = emptyList()) == before.merchant)
        val contacts = after.merchant.contacts
        require((before.hasContacts || contacts.isEmpty()) && contacts.all { it.qrBase64.isEmpty() })
        before.index.toString() to contacts
    }
}

// Only an approved original can establish an import reference. No private code or sender is persisted.
internal suspend fun AppContainer.commitPrivateShare(
    source: PrivatePreview, checked: TemplateImportPreview, ids: Set<String>,
): ImportSummary = database.withTransaction {
    val summary = backupService.confirmTemplate(checked, ids)
    val rows = checked.merchants.mapNotNull { diff ->
        if (diff.sourceId !in ids) return@mapNotNull null
        val origin = source.items[diff.sourceId.toInt()].origin ?: return@mapNotNull null
        val localId = summary.localMerchantIds[diff.sourceId] ?: return@mapNotNull null
        CatalogImport(origin.workId, origin.entryId, localId, origin.version, origin.school, origin.campus,
            origin.name, origin.author, Json.encodeToString(RulePackMerchant.serializer(), diff.incoming))
    }
    if (rows.isNotEmpty()) database.catalogImportDao().save(rows)
    summary
}
