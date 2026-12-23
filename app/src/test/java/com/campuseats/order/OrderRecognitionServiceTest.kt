package com.campuseats.order

import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.net.SocketTimeoutException

class OrderRecognitionServiceTest {

    private val aiJson = """
        {"items":[{"name":"吐司","quantity":2,"unitPriceCents":1380}],"totalPaidCents":2760}
    """.trimIndent()

    private fun env(
        visionEnabled: Boolean = true,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        isOnline: Boolean = true,
        visionPrivacyAcknowledged: Boolean = true,
        textParseEnabled: Boolean = true,
    ) = VisionEnvironment(
        visionEnabled = visionEnabled,
        configured = configured,
        support = support,
        isOnline = isOnline,
        visionPrivacyAcknowledged = visionPrivacyAcknowledged,
        textParseEnabled = textParseEnabled,
    )

    private fun service(
        l2: FakeL2ParserClient = FakeL2ParserClient(Result.success(aiJson)),
        environment: VisionEnvironment = env(),
        provider: suspend (String) -> String? = { "data:image/jpeg;base64,TEST" },
    ) = OrderRecognitionService(
        l2Client = l2,
        clock = FakeClock(1_760_000_000_000L),
        resolveVision = { environment },
        imageDataUrlProvider = provider,
    )

    @Test
    fun directUpload_sendsImageAndReturnsAiPrefillWithoutLocalFallback() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2)

        val result = subject.recognize("/images/order.jpg").getOrThrow()

        assertThat(l2.callCount).isEqualTo(1)
        assertThat(l2.calls.single().imageUri).isEqualTo("data:image/jpeg;base64,TEST")
        assertThat(result.aiPrefill).isNotNull()
        assertThat(result.aiPrefill!!.items.single().name).isEqualTo("吐司")
        assertThat(result.aiPrefill!!.items.single().quantity).isEqualTo(2)
        assertThat(result.aiPrefill!!.totalPaidCents).isEqualTo(2760L)
        // 直传成功不产生本地回退提示。
        assertThat(result.fallbackHint).isNull()
        // 图片链路不读取粘贴文本的本地规则结果。
        assertThat(result.offline.items).isEmpty()
    }

    @Test
    fun entryDisabled_notEnabled_doesNotCallAiAndDoesNotFallBack() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(visionEnabled = false))

        val result = subject.recognize("/images/order.jpg")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_notConfigured_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(configured = false))

        val result = subject.recognize("/images/order.jpg")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_notSupported_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(support = VisionSupport.NOT_SUPPORTED))

        val result = subject.recognize("/images/order.jpg")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_offline_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(isOnline = false))

        val result = subject.recognize("/images/order.jpg")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun aiFailure_returnsFailureWithoutSilentLocalFallback() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(SocketTimeoutException("read timed out")))
        val subject = service(l2)

        val result = subject.recognize("/images/order.jpg")

        assertThat(l2.callCount).isEqualTo(1)
        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(OrderScreenshotParseFailure::class.java)
        // 失败如实反馈，不编造订单，也不回退本地规则。
        assertThat(result.getOrNull()?.aiPrefill).isNull()
    }

    @Test
    fun parseRedactedText_sendsOnlyMaskedPayload() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2)

        val prefill = subject.parseRedactedText("吐司 x2 ¥13.80").getOrThrow()

        assertThat(prefill.items.single().unitPriceCents).isEqualTo(1380L)
        assertThat(prefill.totalPaidCents).isEqualTo(2760L)
        assertThat(l2.callCount).isEqualTo(1)
        assertThat(l2.calls.single().imageUri).isNull()
        assertThat(l2.calls.single().text).isEqualTo("吐司 x2 ¥13.80")
    }

    @Test
    fun parseRedactedTextFailsWhenTextParseDisabled() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(textParseEnabled = false))

        val result = subject.parseRedactedText("吐司 x2 ¥13.80")

        assertThat(result.isFailure).isTrue()
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun parseRedactedTextFailsWithoutAiConfiguration() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2, env(configured = false))

        val result = subject.parseRedactedText("吐司 x2 ¥13.80")

        assertThat(result.isFailure).isTrue()
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun aiGarbageResponseBecomesFailureNotFabricatedOrder() = runTest {
        val l2 = FakeL2ParserClient(Result.success("我看不清这张图"))
        val subject = service(l2)

        val result = subject.parseRedactedText("吐司 x2 ¥13.80")

        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun parseOfflineText_staysLocalWithoutAiCall() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(l2)

        val result = subject.parseOfflineText("吐司 x2 ¥13.80").getOrThrow()

        assertThat(l2.callCount).isEqualTo(0)
        assertThat(result.offline.items.single().name).isEqualTo("吐司")
        assertThat(result.offline.items.single().quantity).isEqualTo(2)
        assertThat(result.aiPrefill).isNull()
    }
}
