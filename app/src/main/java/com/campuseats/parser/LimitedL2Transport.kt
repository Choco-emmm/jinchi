package com.campuseats.parser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

internal fun retryAfterMillis(header: String?, nowMillis: Long): Long? {
    val value = header?.trim() ?: return null
    value.toLongOrNull()?.let { seconds ->
        return seconds.takeIf { it >= 0 }?.coerceAtMost(Long.MAX_VALUE / 1000)?.times(1000)
    }
    return runCatching {
        (ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMillis)
            .coerceAtLeast(0)
    }.getOrNull()
}

/** 每个应用容器共享一个限额。排队与退避均可取消，等待过久时交回调用方走本地路径。 */
internal class LimitedL2Transport(
    private val delegate: L2Transport,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : L2Transport {
    private val permits = Semaphore(2)
    private val blockedUntil = AtomicLong(Long.MIN_VALUE)

    override suspend fun postChatCompletion(request: L2ChatRequest): Result<String> {
        val deadline = now() + 8_000
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val time = now()
            val next = blockedUntil.get()
            if (time >= deadline || next >= deadline) {
                return Result.failure(L2HttpException(429, "AI 请求排队或限流，请稍后再试"))
            }
            if (next > time) {
                delay(next - time)
                continue
            }
            val result = permits.withPermit {
                currentCoroutineContext().ensureActive()
                val start = now()
                if (start >= deadline || blockedUntil.get() > start) return@withPermit null
                val response = delegate.postChatCompletion(request)
                currentCoroutineContext().ensureActive()
                val error = response.exceptionOrNull()
                if (error is CancellationException) throw error
                if (error is L2HttpException && error.httpStatus == 429) {
                    val wait = maxOf(500L shl retries, error.retryAfterMillis ?: 0L)
                    val until = now() + wait.coerceAtMost(86_400_000L)
                    blockedUntil.updateAndGet { maxOf(it, until) }
                }
                response
            } ?: continue
            val failure = result.exceptionOrNull() as? L2HttpException
            if (failure?.httpStatus != 429 || retries >= 2 || request.module == AiModule.NOTIFY_HOSTED) return result
            retries++
        }
    }
}

