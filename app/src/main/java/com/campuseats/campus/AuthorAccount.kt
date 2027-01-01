package com.campuseats.campus

import com.campuseats.parser.SecretStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class CampusAuthor(val id: String, val nickname: String)

class AuthorAccount(private val service: CampusListService, private val store: SecretStore) {
    private val session = Mutex()
    private val current = MutableStateFlow<CampusAuthor?>(null)
    val author = current.asStateFlow()

    suspend fun sendCode(email: String) {
        service.post("auth/code", buildJsonObject { put("email", email.trim()) }, null)
    }

    suspend fun login(email: String, code: String) = session.withLock {
        forget()
        val response = service.post("auth/login", buildJsonObject {
            put("email", email.trim())
            put("code", code.trim())
        }, null)
        val verified = response.author()
        withContext(Dispatchers.IO) { store.write(response.getValue("token").jsonPrimitive.content) }
        current.value = verified
    }

    internal suspend fun restoreIfNeeded() = session.withLock {
        if (current.value != null) return@withLock
        val token = withContext(Dispatchers.IO) { store.read() } ?: return@withLock
        current.value = authenticated(token, "auth/me", JsonObject(emptyMap())).author()
    }

    suspend fun restore() = session.withLock {
        current.value = null
        val token = withContext(Dispatchers.IO) { store.read() } ?: return@withLock
        current.value = authenticated(token, "auth/me", JsonObject(emptyMap())).author()
    }

    suspend fun logout() = session.withLock {
        val token = withContext(Dispatchers.IO) { store.read() }
        forget()
        if (token != null) {
            try {
                service.post("auth/logout", JsonObject(emptyMap()), token)
            } catch (_: IOException) {
                // Local sign-out must work offline. The server also expires sessions.
            }
        }
    }

    suspend fun rename(authorId: String, nickname: String) = session.withLock {
        val response = authenticated(tokenFor(authorId), "auth/rename", buildJsonObject {
            put("nickname", nickname.trim())
        })
        current.value = response.author()
    }

    /** Send only for the author whose data was on screen when the action was chosen. */
    suspend fun post(authorId: String, path: String, body: JsonObject): JsonObject = session.withLock {
        authenticated(tokenFor(authorId), path, body)
    }

    private suspend fun tokenFor(authorId: String): String {
        if (author.value?.id != authorId) throw CampusServiceError(401, "login_required")
        val token = withContext(Dispatchers.IO) { store.read() }
        if (token == null) {
            current.value = null
            throw CampusServiceError(401, "login_required")
        }
        return token
    }

    private suspend fun authenticated(token: String, path: String, body: JsonObject): JsonObject = try {
        service.post(path, body, token)
    } catch (failure: CampusServiceError) {
        if (failure.status == 401) forget()
        throw failure
    }

    private suspend fun forget() {
        current.value = null
        withContext(Dispatchers.IO) { store.clear() }
    }

    private fun JsonObject.author() = CampusAuthor(
        getValue("id").jsonPrimitive.content,
        getValue("nickname").jsonPrimitive.content,
    )
}
