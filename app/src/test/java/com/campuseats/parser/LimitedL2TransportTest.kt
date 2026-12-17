package com.campuseats.parser

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LimitedL2TransportTest {
    private val request = L2ChatRequest("https://example.invalid", "test", "test", "", "")
    private fun transport(send: suspend () -> Result<String>) = object : L2Transport {
        override suspend fun postChatCompletion(request: L2ChatRequest) = send()
    }

    @Test fun readsBothRetryAfterFormats() {
        assertThat(retryAfterMillis("2", 0)).isEqualTo(2000L)
        assertThat(retryAfterMillis("Thu, 1 Jan 1970 00:00:03 GMT", 500)).isEqualTo(2500L)
        assertThat(retryAfterMillis("-2", 0)).isNull()
    }

    @Test fun respectsSharedQuotaAndExpiresQueuedWork() = runTest {
        var active = 0
        var peak = 0
        var calls = 0
        val gate = LimitedL2Transport(transport {
            calls++
            peak = maxOf(peak, ++active)
            delay(9000)
            active--
            Result.success("ok")
        }) { testScheduler.currentTime }
        val results = List(4) { async { gate.postChatCompletion(request) } }.awaitAll()
        assertThat(peak).isEqualTo(2)
        assertThat(calls).isEqualTo(2)
        assertThat(results.count { it.isSuccess }).isEqualTo(2)
    }

    @Test fun sharedCooldownCancellationAndExhaustion() = runTest {
        val calls = mutableListOf<Long>()
        val gate = LimitedL2Transport(transport {
            calls += testScheduler.currentTime
            Result.failure(L2HttpException(429, "limited", 2000))
        }) { testScheduler.currentTime }
        val first = launch { gate.postChatCompletion(request) }
        runCurrent()
        first.cancelAndJoin()
        assertThat(gate.postChatCompletion(request).isFailure).isTrue()
        assertThat(calls).containsExactly(0L, 2000L, 4000L, 6000L).inOrder()
    }

    @Test fun retryUsesRealClientAndExtractsOnlySuccessfulResponse() = runTest {
        var calls = 0
        val gate = LimitedL2Transport(transport {
            if (++calls == 1) Result.failure(L2HttpException(429, "limited"))
            else Result.success("""{"choices":[{"message":{"content":"完成"}}]}""")
        }) { testScheduler.currentTime }
        val client = OpenAiCompatibleL2Client({ ByokConfig("https://example.invalid", "test", "test") }, gate)
        assertThat(client.parse(ParseInput("模拟")).getOrThrow()).isEqualTo("完成")
        assertThat(calls).isEqualTo(2)
        assertThat(testScheduler.currentTime).isEqualTo(500L)
    }
}

