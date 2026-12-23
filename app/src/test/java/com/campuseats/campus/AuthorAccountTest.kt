package com.campuseats.campus

import com.campuseats.testutil.FakeSecretStore
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
        ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val requests = launch(Dispatchers.IO) {
                repeat(3) { server.accept().use { respondToAuthRequest(it) } }
            }
            val service = HttpCampusListService("http://127.0.0.1:${server.localPort}/v1")
            val store = FakeSecretStore()
            val first = AuthorAccount(service, store)
            first.sendCode("student@example.org")
            first.login("student@example.org", "234567")
            assertThat(first.author.value?.nickname).isEqualTo("食堂同学")
            val reopened = AuthorAccount(service, store)
            reopened.restore()
            assertThat(reopened.author.value).isEqualTo(CampusAuthor("1", "二食堂同学"))
            requests.join()
        }
    }

    @Test
    fun submissionValidationErrorCarriesFieldAndDetail() = runBlocking {
        ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val requests = launch(Dispatchers.IO) {
                server.accept().use { respondWithValidationError(it) }
            }
            val service = HttpCampusListService("http://127.0.0.1:${server.localPort}/v1")
            val error = runCatching { service.post("works/submit", buildJsonObject {}, "tok-1") }.exceptionOrNull()
            assertThat(error).isInstanceOf(CampusServiceError::class.java)
            val serviceError = error as CampusServiceError
            assertThat(serviceError.status).isEqualTo(400)
            assertThat(serviceError.field).isEqualTo("merchants[0].ruleNote")
            assertThat(serviceError.detail).isEqualTo("contact_or_link")
            requests.join()
        }
    }

    private fun respondWithValidationError(socket: Socket) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val request = input.readLine().split(' ')
        assertThat(request.first()).isEqualTo("POST")
        val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val bytes = ByteArray(headers.getValue("content-length").toInt()) { input.read().toByte() }
        Json.parseToJsonElement(bytes.decodeToString())
        val reply = """{"error":"invalid_content","field":"merchants[0].ruleNote","detail":"contact_or_link"}""".toByteArray()
        val head = "HTTP/1.1 400 Bad Request\r\nContent-Length: ${reply.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(head.toByteArray() + reply)
    }

    private fun respondToAuthRequest(socket: Socket) {
        socket.soTimeout = 10_000
        // Read one character per byte so Content-Length also works for UTF-8 requests.
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val request = input.readLine().split(' ')
        assertThat(request.first()).isEqualTo("POST")
        val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val bytes = ByteArray(headers.getValue("content-length").toInt()) { input.read().toByte() }
        val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val reply = when (request[1]) {
            "/v1/auth/code" -> {
                assertThat(body.keys).containsExactly("email")
                "{}"
            }
            "/v1/auth/login" -> {
                assertThat(body.keys).containsExactly("email", "code")
                """{"token":"first","id":"1","nickname":"食堂同学"}"""
            }
            "/v1/auth/me" -> {
                assertThat(headers["authorization"]).isEqualTo("Bearer first")
                """{"id":"1","nickname":"二食堂同学"}"""
            }
            else -> error("Unexpected request")
        }.toByteArray()
        val head = "HTTP/1.1 200 OK\r\nContent-Length: ${reply.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(head.toByteArray() + reply)
    }
}
