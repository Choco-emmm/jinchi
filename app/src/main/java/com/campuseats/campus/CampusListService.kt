package com.campuseats.campus

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Paths are relative to the configured /v1 root. Public calls never attach author credentials. */
fun interface CampusListService {
    suspend fun post(path: String, body: JsonObject, token: String?): JsonObject
}

class CampusServiceError(val status: Int, val reason: String) : IOException(reason)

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
                    val reason = runCatching {
                        val raw = connection.errorStream.bufferedReader().use { it.readText() }
                        Json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.content
                    }.getOrNull()
                    throw CampusServiceError(status, reason ?: "unavailable")
                }
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                Json.parseToJsonElement(response).jsonObject
            } finally {
                connection.disconnect()
            }
        }
}
