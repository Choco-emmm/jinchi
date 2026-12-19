package com.campuseats.capture

import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionMode
import com.campuseats.core.VisionSupport
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2HttpException
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeOcrEngine
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MenuRecognitionServiceTest {

    private fun env(
        mode: VisionMode,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        online: Boolean = true,
        privacy: Boolean = true,
    ) = VisionEnvironment(
        mode = mode,
        configured = configured,
        support = support,
        isOnline = online,
        visionPrivacyAcknowledged = privacy,
    )

    private fun service(
        vision: VisionEnvironment,
        l2: FakeL2ParserClient = FakeL2ParserClient(),
        ocr: FakeOcrEngine = FakeOcrEngine("香辣鸡腿堡 18\n杨枝甘露 12"),
    ) = MenuRecognitionService(
        ocrEngine = ocr,
        l2Client = l2,
        resolveVision = { vision },
        imageDataUrlProvider = { "data:image/png;base64,AAAA" },
    )

    @Test
    fun aiDirectUpload_extractsMenuLinesAndKeepsPromptBoundary() = runTest {
        val l2 = FakeL2ParserClient(Result.success("```\n- 香辣鸡腿堡 ¥18\n• 杨枝甘露 中杯 ¥12\n```"))
        val ocr = FakeOcrEngine("不应走的本地文字")
        val result = service(env(VisionMode.AI_ONLY), l2, ocr).recognize("content://menu/1").getOrThrow()

        assertThat(result.fromAi).isTrue()
        assertThat(result.text).isEqualTo("香辣鸡腿堡 ¥18\n杨枝甘露 中杯 ¥12")
        assertThat(result.notice).contains("AI")
        assertThat(l2.callCount).isEqualTo(1)
        assertThat(l2.calls.single().module).isEqualTo(AiModule.VISION)
        assertThat(l2.calls.single().imageUri).startsWith("data:image/png;base64,")
        assertThat(l2.calls.single().systemPrompt).contains("菜名与价格")
        assertThat(ocr.requestedUris).isEmpty()
    }

    @Test
    fun autoAiFailure_fallsBackToLocalOcrTextWithNotice() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(L2HttpException(429, "HTTP 429")))
        val ocr = FakeOcrEngine("香辣鸡腿堡 18\n\n 杨枝甘露 12 ")
        val result = service(env(VisionMode.AUTO), l2, ocr).recognize("content://menu/2").getOrThrow()

        assertThat(result.fromAi).isFalse()
        assertThat(result.text).isEqualTo("香辣鸡腿堡 18\n杨枝甘露 12")
        assertThat(result.notice).contains("限流")
        assertThat(result.notice).contains("手动")
        assertThat(ocr.requestedUris).containsExactly("content://menu/2")
    }

    @Test
    fun offlineOnly_neverCallsAiAndUsesOcrText() = runTest {
        val l2 = FakeL2ParserClient(Result.success("不会被调用"))
        val ocr = FakeOcrEngine("招牌拌面 15")
        val result = service(env(VisionMode.OFFLINE_ONLY), l2, ocr).recognize("content://menu/3").getOrThrow()

        assertThat(result.fromAi).isFalse()
        assertThat(result.text).isEqualTo("招牌拌面 15")
        assertThat(result.notice).contains("本地文字识别")
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun aiOnlyNotConfigured_disablesWithoutOcrOrAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success("不会被调用"))
        val ocr = FakeOcrEngine("不会被调用")
        val result = service(env(VisionMode.AI_ONLY, configured = false), l2, ocr).recognize("content://menu/4")

        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
        assertThat(ocr.requestedUris).isEmpty()
    }
}