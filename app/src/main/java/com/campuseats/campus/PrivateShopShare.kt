package com.campuseats.campus

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.*
import com.campuseats.update.AppVersion
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

internal val privateCode = Regex("S[A-Za-z0-9_-]{22}")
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
)

internal class PrivateShopStore(private val dir: File) {
    private fun file(code: String): File {
        require(privateCode.matches(code))
        return dir.resolve(code)
    }

    @Synchronized
    private fun installation(): String {
        dir.mkdirs()
        val id = dir.resolve("installation")
        if (!id.exists()) id.writeText(UUID.randomUUID().toString())
        return id.readText()
    }

    suspend fun list() = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().filter { privateCode.matches(it.name) }.map {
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
        withContext(Dispatchers.IO + NonCancellable) {
            require(days in listOf(1, 7, 30))
            val result = service.post("shares/private", buildJsonObject {
                put("installation", installation())
                put("days", days)
                put("merchant", Json.encodeToJsonElement(shop))
                put("schemaVersion", RULE_PACK_VERSION)
                put("senderAppVersion", Json.encodeToJsonElement(AppVersion.current))
            }, null)
            val row = Json.decodeFromJsonElement<PrivateShareRow>(buildJsonObject {
                result.forEach { (k,v) -> put(k,v) }
                put("merchantId", merchantId)
                put("name", shop.name)
            })
            val target = file(row.code)
            try {
                dir.resolve("days").writeText(days.toString())
                val temp = dir.resolve(row.code + ".tmp")
                try {
                    temp.writeText(Json.encodeToString(PrivateShareRow.serializer(), row))
                    check(temp.renameTo(target))
                    preference(merchantId).delete()
                } finally { temp.delete() }
            } catch (e: Exception) {
                runCatching { revoke(service, row) }
                throw e
            }
            "今吃食单【" + row.code + "】"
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
internal class PrivatePreview(
    val merchant: RulePackMerchant, val created: Long, val expires: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion,
    val confirmToken: String = "", val hasContacts: Boolean = false,
) {
    fun pack() = RulePack(RULE_PACK_TYPE, schemaVersion, created * 1000, listOf(merchant),
        name = "私人分享 · " + merchant.name, senderAppVersion = senderAppVersion, contentVersion = 1)
}

internal suspend fun CampusListService.previewPrivate(code: String): PrivatePreview {
    require(privateCode.matches(code))
    val response = post("shares/preview", buildJsonObject { put("code", code) }, null)
    return Json.decodeFromJsonElement<PrivatePreview>(response).also {
        require(it.confirmToken.isNotBlank() && it.merchant.contacts.isEmpty())
    }
}

internal suspend fun CampusListService.deliverPrivate(code: String, initial: PrivatePreview): List<RulePackContact> {
    val response = post("shares/deliver", buildJsonObject {
        put("code", code)
        put("confirmToken", initial.confirmToken)
    }, null)
    val delivered = Json.decodeFromJsonElement<PrivatePreview>(response)
    require(delivered.merchant.copy(contacts = emptyList()) == initial.merchant &&
        delivered.expires == initial.expires && delivered.created == initial.created &&
        delivered.schemaVersion == initial.schemaVersion && delivered.senderAppVersion == initial.senderAppVersion)
    return delivered.merchant.contacts.also {
        require((initial.hasContacts || it.isEmpty()) && it.all { contact -> contact.qrBase64.isEmpty() })
    }
}
