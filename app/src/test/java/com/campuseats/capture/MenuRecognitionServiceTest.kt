package com.campuseats.capture

import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionSupport
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2HttpException
import com.campuseats.testutil.FakeL2ParserClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MenuRecognitionServiceTest {

    private fun env(
        visionEnabled: Boolean = true,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        online: Boolean = true,
        privacy: Boolean = true,
    ) = VisionEnvironment(
        visionEnabled = visionEnabled,
        configured = configured,
        support = support,
        isOnline = online,
        visionPrivacyAcknowledged = privacy,
    )

    private fun service(
        vision: VisionEnvironment,
        l2: FakeL2ParserClient = FakeL2ParserClient(),
    ) = MenuRecognitionService(
        l2Client = l2,
        resolveVision = { vision },
        imageDataUrlProvider = { "data:image/png;base64,AAAA" },
    )

    @Test
    fun aiDirectUpload_extractsMenuLinesAndKeepsPromptBoundary() = runTest {
        val l2 = FakeL2ParserClient(Result.success("```\n- 香辣鸡腿堡 ¥18\n• 杨枝甘露 中杯 ¥12\n```"))
        val result = service(env(), l2).recognize("content://menu/1").getOrThrow()

        assertThat(result.fromAi).isTrue()
        assertThat(result.text).isEqualTo("香辣鸡腿堡 ¥18\n杨枝甘露 中杯 ¥12")
        assertThat(result.notice).contains("AI")
        assertThat(l2.callCount).isEqualTo(1)
        assertThat(l2.calls.single().module).isEqualTo(AiModule.VISION)
        assertThat(l2.calls.single().imageUri).startsWith("data:image/png;base64,")
        assertThat(l2.calls.single().systemPrompt).contains("菜名与价格")
    }

    @Test
    fun aiFailure_returnsFailureWithoutLocalFallback() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(L2HttpException(429, "HTTP 429")))
        val result = service(env(), l2).recognize("content://menu/2")

        // 失败如实反馈，不回退本地 OCR，也不编造菜单行。
        assertThat(result.isFailure).isTrue()
        assertThat(result.getOrNull()).isNull()
        assertThat(l2.callCount).isEqualTo(1)
    }

    @Test
    fun visionDisabled_neverCallsAiAndEntryIsDisabled() = runTest {
        val l2 = FakeL2ParserClient(Result.success("不会被调用"))
        val result = service(env(visionEnabled = false), l2).recognize("content://menu/3")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun notConfigured_disablesEntryWithoutAiCall() = runTest {
        val l2 = FakeL2ParserClient(Result.success("不会被调用"))
        val result = service(env(configured = false), l2).recognize("content://menu/4")

        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }
}
