package com.campuseats.campus

import com.campuseats.testutil.FakeSecretStore
import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class AuthorAccountTest {
    @Test
    fun offlineRetryExpirationAndAccountSwitchCannotAuthorizeStaleActions() = runBlocking {
        var offline = true
        var expired = false
        val service = CampusListService { path, _, _ ->
            if (offline) throw IOException()
            if (expired) throw CampusServiceError(401, "login_required")
            buildJsonObject {
                if (path == "auth/login") put("token", "second")
                put("id", if (path == "auth/login") "2" else "1")
                put("nickname", "同学")
            }
        }
        val account = AuthorAccount(service, FakeSecretStore("first"))
        val empty = buildJsonObject {}
        assertThat(runCatching { account.restore() }.isFailure).isTrue()
        assertThat(account.author.value).isNull()
        offline = false
        account.restore()
        assertThat(account.author.value?.id).isEqualTo("1")
        account.logout()
        account.login("bob@example.org", "123456")
        assertThat(runCatching { account.post("1", "auth/me", empty) }.isFailure).isTrue()
        assertThat(account.author.value?.id).isEqualTo("2")
        expired = true
        assertThat(runCatching { account.post("2", "auth/me", empty) }.isFailure).isTrue()
        assertThat(account.author.value).isNull()
        expired = false
        account.restore()
        assertThat(account.author.value).isNull()
    }

    @Test
    fun loginSendsOnlyEmailAndCodeAndReopenVerifiesPersistedSession() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/") { request ->
            val body = Json.parseToJsonElement(request.requestBody.reader().readText()).jsonObject
            val reply = when (request.requestURI.path) {
                "/v1/auth/code" -> if (body.keys == setOf("email")) "{}" else null
                "/v1/auth/login" -> if (body.keys == setOf("email", "code")) {
                    """{"token":"first","id":"1","nickname":"食堂同学"}"""
                } else null
                "/v1/auth/me" -> if (request.requestHeaders.getFirst("Authorization") == "Bearer first") {
                    """{"id":"1","nickname":"二食堂同学"}"""
                } else null
                else -> null
            }
            val bytes = (reply ?: "{}").toByteArray()
            request.sendResponseHeaders(if (reply == null) 400 else 200, bytes.size.toLong())
            request.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val service = HttpCampusListService("http://127.0.0.1:${server.address.port}/v1")
            val store = FakeSecretStore()
            val first = AuthorAccount(service, store)
            first.sendCode("student@example.org")
            first.login("student@example.org", "234567")
            assertThat(first.author.value?.nickname).isEqualTo("食堂同学")
            val reopened = AuthorAccount(service, store)
            reopened.restore()
            assertThat(reopened.author.value).isEqualTo(CampusAuthor("1", "二食堂同学"))
        } finally {
            server.stop(0)
        }
    }
}
