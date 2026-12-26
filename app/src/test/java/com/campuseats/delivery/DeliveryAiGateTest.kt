package com.campuseats.delivery

import com.campuseats.parser.ParseMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B31 配送 AI 门禁：全局开关、逐来源授权、模型配置与联网状态逐级把关；
 * 群通知托管（收起 / 静默）本身不授予 AI 权限。
 */
class DeliveryAiGateTest {

    private fun input(
        groupMessageEnabled: Boolean = true,
        hostingEnabled: Boolean = true,
        sourceMode: ParseMode = ParseMode.AI_ENHANCED,
        modelConfigured: Boolean = true,
        online: Boolean = true,
    ) = DeliveryAiGateInput(
        groupMessageEnabled = groupMessageEnabled,
        hostingEnabled = hostingEnabled,
        sourceMode = sourceMode,
        modelConfigured = modelConfigured,
        online = online,
    )

    @Test
    fun pendingReviewBlocksAssistEvenWhenModelIsAvailable() {
        assertThat(DeliveryAiGate.evaluate(input().copy(needsAiReview = true)).allow).isFalse()
    }

    @Test
    fun allowedWhenAllChecksPass() {
        val decision = DeliveryAiGate.evaluate(input())
        assertThat(decision.allow).isTrue()
        assertThat(decision.reason).isNull()
    }

    @Test
    fun globalGroupMessageOff_denies() {
        val decision = DeliveryAiGate.evaluate(input(groupMessageEnabled = false))
        assertThat(decision.allow).isFalse()
        assertThat(decision.reason).isNotNull()
    }

    @Test
    fun localOnlySource_deniesEvenIfHostingEnabled() {
        // 托管开启只是本地收起档位，不授予 AI 权限；纯本地来源不调用模型。
        val decision = DeliveryAiGate.evaluate(
            input(sourceMode = ParseMode.LOCAL_ONLY, hostingEnabled = true),
        )
        assertThat(decision.allow).isFalse()
    }

    @Test
    fun aiHostedSourceNeedsHostingEnabled() {
        val decision = DeliveryAiGate.evaluate(
            input(sourceMode = ParseMode.AI_HOSTED, hostingEnabled = false),
        )
        assertThat(decision.allow).isFalse()
    }

    @Test
    fun unconfiguredModel_denies() {
        val decision = DeliveryAiGate.evaluate(input(modelConfigured = false))
        assertThat(decision.allow).isFalse()
    }

    @Test
    fun offline_denies() {
        val decision = DeliveryAiGate.evaluate(input(online = false))
        assertThat(decision.allow).isFalse()
    }
}
