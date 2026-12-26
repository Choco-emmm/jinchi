package com.campuseats.campus

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Opaque receipts survive expiry; neither a share code nor contact text is needed to check for a notice. */
internal class ContactChecks(private val dir: File) {
    private val receipt = Regex("[A-Za-z0-9_-]{24}")

    suspend fun save(receipts: Map<String, List<String>>, merchants: Map<String, String>) = withContext(Dispatchers.IO) {
        receipts.forEach { (index, tokens) ->
            val merchant = merchants[index] ?: return@forEach
            tokens.filter(receipt::matches).forEach { token ->
                val sub = dir.resolve(token)
                sub.mkdirs()
                sub.resolve(java.util.UUID.nameUUIDFromBytes(merchant.encodeToByteArray()).toString()).writeText(merchant)
            }
        }
    }

    suspend fun notices(service: CampusListService): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val result = mutableSetOf<Pair<String, String>>()
        dir.listFiles().orEmpty().filter { it.isDirectory && receipt.matches(it.name) }.chunked(100).forEach { batch ->
            val byId = batch.associateBy { it.name }
            val response = service.post("shares/notices", buildJsonObject {
                put("receipts", Json.encodeToJsonElement(byId.keys.toList()))
            }, null)
            for (notice in response.getValue("notices").jsonArray) {
                val folder = byId[notice.jsonObject.getValue("receipt").jsonPrimitive.content] ?: continue
                val label = when (notice.jsonObject.getValue("field").jsonPrimitive.content) {
                    "phone" -> "电话"
                    "wechatId" -> "微信号"
                    "joinInstructions" -> "入群说明"
                    else -> continue
                }
                folder.listFiles().orEmpty().filter { it.isFile }.forEach { result += it.readText() to label }
            }
        }
        result.toList()
    }
}
