package com.campuseats.campus

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Paths are relative to the configured /v1 root. Public calls never attach author credentials. */
fun interface CampusListService {
    suspend fun post(path: String, body: JsonObject, token: String?): JsonObject
}

class CampusServiceError(
    val status: Int,
    val reason: String,
    val field: String? = null,
    val detail: String? = null,
) : IOException(reason) {
    val publishMessage: String?
        get() = when {
            status == 429 && reason == "rate_limited" -> detail?.takeIf { it.isNotBlank() } ?: "发布过于频繁，请稍后再试"
            status == 403 && reason == "author_banned" -> detail?.takeIf { it.isNotBlank() } ?: "当前账号已被限制发布"
            else -> null
        }
}

class HttpCampusListService(private val baseUrl: String) : CampusListService {
    override suspend fun post(path: String, body: JsonObject, token: String?): JsonObject =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank()) throw CampusServiceError(0, "unconfigured")
            val url = URL("${baseUrl.trimEnd('/')}/$path")
            require(url.protocol == "https" || (url.protocol == "http" && url.host == "127.0.0.1"))
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.apply {
                    connectTimeout = 8_000
                    readTimeout = 15_000
                    instanceFollowRedirects = false
                    useCaches = false
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    if (token != null) setRequestProperty("Authorization", "Bearer $token")
                    outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val payload = runCatching {
                        val raw = connection.errorStream.bufferedReader().use { it.readText() }
                        Json.parseToJsonElement(raw).jsonObject
                    }.getOrNull()
                    val reason = payload?.get("error")?.jsonPrimitive?.contentOrNull
                    val field = payload?.get("field")?.jsonPrimitive?.contentOrNull
                    val detail = payload?.get("detail")?.jsonPrimitive?.contentOrNull
                    throw CampusServiceError(status, reason ?: "unavailable", field, detail)
                }
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                Json.parseToJsonElement(response).jsonObject
            } finally {
                connection.disconnect()
            }
        }
}
