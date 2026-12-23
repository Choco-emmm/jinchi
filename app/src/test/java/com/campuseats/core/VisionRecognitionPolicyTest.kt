package com.campuseats.core

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * 全局 AI 识图 / 文本解析路径决策矩阵：策略为纯函数，四条链路共用同一套判定。
 *
 * Spec 2：图片识别只由用户授权的视觉模型完成，不回退本地 OCR；
 * 文本解析开关与图片开关相互独立。
 */
class VisionRecognitionPolicyTest {

    private fun env(
        visionEnabled: Boolean = true,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        isOnline: Boolean = true,
        visionPrivacyAcknowledged: Boolean = true,
        visionEntryDismissed: Boolean = false,
        textParseEnabled: Boolean = false,
    ) = VisionEnvironment(
        visionEnabled = visionEnabled,
        configured = configured,
        support = support,
        isOnline = isOnline,
        visionPrivacyAcknowledged = visionPrivacyAcknowledged,
        visionEntryDismissed = visionEntryDismissed,
        textParseEnabled = textParseEnabled,
    )

    @Test
    fun decideImage_followsDecisionMatrix() {
        val cases = listOf(
            Case(
                "已开启 + 已配置 + 已授权 + 支持 + 联网 → 直传",
                env(),
                VisionDecision.DirectUpload,
            ),
            Case(
                "未开启图片识别 → 禁用入口，提示去 AI 设置开启",
                env(visionEnabled = false),
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_ENABLED),
            ),
            Case(
                "未配置模型 → 禁用入口，引导去配置",
                env(configured = false),
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_CONFIGURED),
            ),
            Case(
                "未完成图片外发授权 → 禁用入口，提示去授权",
                env(visionPrivacyAcknowledged = false),
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_AUTHORIZED),
            ),
            Case(
                "模型明确不支持图片 → 禁用入口，提示更换视觉模型",
                env(support = VisionSupport.NOT_SUPPORTED),
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_SUPPORTED),
            ),
            Case(
                "离线 → 禁用入口，提示联网重试或继续手填",
                env(isOnline = false),
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.OFFLINE),
            ),
            Case(
                "能力未知但其余条件满足 → 不禁用，仍尝试直传，失败如实反馈",
                env(support = VisionSupport.UNKNOWN),
                VisionDecision.DirectUpload,
            ),
        )

        cases.forEach { case ->
            val decision = VisionRecognitionPolicy.decideImage(case.env)
            assertWithMessage(case.description).that(decision).isEqualTo(case.expected)
        }
    }

    @Test
    fun decideEntry_dismissedHidesEntryOtherwiseDelegatesToImageDecision() {
        // 用户选择「不再显示」后入口整体隐藏，可从 AI 设置恢复。
        assertThat(VisionRecognitionPolicy.decideEntry(env(visionEntryDismissed = true)))
            .isEqualTo(VisionDecision.EntryHidden)
        assertThat(VisionRecognitionPolicy.decideEntry(env(visionEnabled = false, visionEntryDismissed = true)))
            .isEqualTo(VisionDecision.EntryHidden)

        // 未隐藏时与图片决策一致。
        assertThat(VisionRecognitionPolicy.decideEntry(env()))
            .isEqualTo(VisionDecision.DirectUpload)
        assertThat(VisionRecognitionPolicy.decideEntry(env(isOnline = false)))
            .isEqualTo(VisionDecision.EntryDisabled(VisionEntryDisabledReason.OFFLINE))
    }

    @Test
    fun aiTextAllowed_requiresTextParseSwitchAndConfiguration() {
        assertThat(VisionRecognitionPolicy.aiTextAllowed(env(textParseEnabled = true, configured = true)))
            .isTrue()
        // 未开启文字解析 → 不允许 AI 文本分类 / 解析。
        assertThat(VisionRecognitionPolicy.aiTextAllowed(env(textParseEnabled = false, configured = true)))
            .isFalse()
        // 未配置模型 → 不允许 AI 文本解析。
        assertThat(VisionRecognitionPolicy.aiTextAllowed(env(textParseEnabled = true, configured = false)))
            .isFalse()
    }

    @Test
    fun visionErrorMessage_classifiesFailuresWithoutLeakingSensitiveResponse() {
        assertThat(visionErrorMessage(null))
            .isEqualTo("AI 识别未返回可用结果，请重试或继续手动填写。")
        assertThat(visionErrorMessage(VisionEntryDisabledException(VisionEntryDisabledReason.NOT_CONFIGURED)))
            .isEqualTo(VisionEntryDisabledReason.NOT_CONFIGURED.disabledMessage)
        assertThat(visionErrorMessage(com.campuseats.parser.L2NotConfiguredException("x")))
            .isEqualTo("尚未配置 AI 模型，请先在 AI 设置中完成配置，或继续手动填写。")
        assertThat(visionErrorMessage(com.campuseats.parser.L2HttpException(401, "x", 0)))
            .isEqualTo("模型鉴权失败，请检查 AI 设置中的 API Key，或继续手动填写。")
        assertThat(visionErrorMessage(com.campuseats.parser.L2HttpException(403, "x", 0)))
            .isEqualTo("模型鉴权失败，请检查 AI 设置中的 API Key，或继续手动填写。")
        assertThat(visionErrorMessage(com.campuseats.parser.L2HttpException(429, "x", 0)))
            .isEqualTo("模型额度不足或请求过于频繁，请稍后重试，或继续手动填写。")
        assertThat(visionErrorMessage(com.campuseats.parser.L2HttpException(404, "x", 0)))
            .isEqualTo("未找到配置的模型，请在 AI 设置中检查模型名，或继续手动填写。")
        assertThat(visionErrorMessage(com.campuseats.parser.L2HttpException(500, "x", 0)))
            .contains("AI 服务暂时不可用（500）")
        assertThat(visionErrorMessage(java.net.SocketTimeoutException("read timed out")))
            .isEqualTo("识别超时，请检查网络后重试，或继续手动填写。")
        assertThat(visionErrorMessage(java.io.IOException("offline")))
            .isEqualTo("网络异常或已断网，请检查网络后重试，或继续手动填写。")
    }

    private data class Case(
        val description: String,
        val env: VisionEnvironment,
        val expected: VisionDecision,
    )
}
