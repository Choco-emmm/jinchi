package com.campuseats.takeout

import com.campuseats.core.DAY_MILLIS
import com.campuseats.core.PlatformPackages
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TakeoutDiagnosticSamplerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun redactorStripsPhonesCodesOrderIdsAddressesAndRiderNames() {
        val raw = "骑手张师傅已将订单号202612279988放到西区3栋405室，取餐码:A8901，尾号6789，联系13812345678"
        val redacted = TakeoutDiagnosticRedactor.redact(raw)!!

        assertThat(redacted).doesNotContain("13812345678")
        assertThat(redacted).doesNotContain("A8901")
        assertThat(redacted).doesNotContain("202612279988")
        assertThat(redacted).doesNotContain("6789")
        assertThat(redacted).doesNotContain("405")
        assertThat(redacted).doesNotContain("张师傅")
        assertThat(redacted).contains("<PHONE>")
        assertThat(redacted).contains("取餐码:<CODE>")
        assertThat(redacted).contains("尾号:<PHONE_TAIL>")
        assertThat(redacted).contains("<NUM_12>")
        assertThat(redacted).contains("<ADDR>")
        assertThat(redacted).contains("骑手<NAME>")
    }

    @Test
    fun recorderEnforcesPackageWhitelistDefaultOffExpiryAndClear() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val recorder = FileTakeoutDiagnosticRecorder(tempFolder.newFolder("diag"), clock)

        val meituanSnap = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "order_status",
            category = "status",
            title = "阿梅煲仔饭",
            text = "外卖已到达，订单号12345678，取餐码 7788",
            key = "0|com.sankuai.meituan|101|null|10001",
            tag = null,
            id = 101,
            postTimeMillis = clock.nowEpochMillis(),
            isOngoing = true,
            extrasKeys = listOf("android.text", "android.title"),
        )
        val wechatSnap = meituanSnap.copy(packageName = PlatformPackages.WECHAT, key = "wx-1")

        // 默认关闭：不采集任何包。
        recorder.record(meituanSnap)
        assertThat(recorder.observeEntries().first()).isEmpty()

        // 即使尝试开启微信也必须被白名单拒绝。
        recorder.setPackageEnabled(PlatformPackages.WECHAT, true)
        recorder.record(wechatSnap)
        assertThat(recorder.observeEntries().first()).isEmpty()

        // 仅开启美团：采集脱敏记录并保留元数据。
        recorder.setPackageEnabled(PlatformPackages.MEITUAN, true)
        recorder.record(meituanSnap)
        recorder.record(wechatSnap)

        val entries = recorder.observeEntries().first()
        assertThat(entries).hasSize(1)
        val exported = recorder.exportJsonl()
        assertThat(exported).contains("com.sankuai.meituan")
        assertThat(exported).contains("order_status")
        assertThat(exported).doesNotContain("12345678")
        assertThat(exported).doesNotContain("7788")
        assertThat(exported).contains("<NUM_8>")
        assertThat(exported).contains("取餐码:<CODE>")

        // 超过 7 天自动清理。
        clock.advanceByMillis(8 * DAY_MILLIS)
        assertThat(recorder.exportJsonl()).isEmpty()
        assertThat(recorder.observeEntries().first()).isEmpty()

        // 再次记录后支持一键清空。
        recorder.record(meituanSnap.copy(postTimeMillis = clock.nowEpochMillis()))
        assertThat(recorder.observeEntries().first()).hasSize(1)
        recorder.clearAll()
        assertThat(recorder.observeEntries().first()).isEmpty()
        assertThat(recorder.exportJsonl()).isEmpty()
    }

    @Test
    fun redactorStripsSensitiveDataFromMiuiFocusPayloadWhileKeepingDeliverySignal() {
        val clock = FakeClock(1_760_000_000_000L)
        val focusPayload = """
            {
              "param_v2": {
                "business": "delivery",
                "orderId": "20261227998877",
                "baseInfo": {
                  "title": "外卖已送达",
                  "content": "骑手张师傅已送至西区3栋405室，取餐码:A8901，联系13812345678",
                  "colorTitle": "#FF5500"
                }
              }
            }
        """.trimIndent()
        val snap = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "0|com.sankuai.meituan|202|null|10001",
            tag = null,
            id = 202,
            postTimeMillis = clock.nowEpochMillis(),
            extrasKeys = listOf("android.text", "android.title", "miui.focus.param"),
            liveFocusPayload = focusPayload,
        )

        val entry = TakeoutDiagnosticRedactor.toRedactedEntry(snap, clock.nowEpochMillis())
        assertThat(entry.hasLiveFocusPayload).isTrue()
        assertThat(entry.redactedFocusBusiness).isEqualTo("delivery")
        assertThat(entry.localParserKind).isEqualTo("DELIVERED_NOTICE")
        assertThat(entry.localParserHasMerchant).isFalse()
        assertThat(entry.redactedFocusSummary).isNotNull()
        assertThat(entry.redactedFocusSummary).doesNotContain("13812345678")
        assertThat(entry.redactedFocusSummary).doesNotContain("A8901")
        assertThat(entry.redactedFocusSummary).doesNotContain("20261227998877")
        assertThat(entry.redactedFocusSummary).doesNotContain("张师傅")
        assertThat(entry.redactedFocusSummary).doesNotContain("405")
        assertThat(entry.redactedFocusSummary).contains("<PHONE>")
        assertThat(entry.redactedFocusSummary).contains("取餐码:<CODE>")
        assertThat(entry.redactedFocusSummary).contains("<ADDR>")
        assertThat(entry.redactedFocusSummary).contains("骑手<NAME>")
        assertThat(entry.redactedFocusFields.keys).doesNotContain("baseInfo.colorTitle")
        assertThat(entry.redactedFocusFields["orderId"]).isEqualTo("<ID_14>")
    }

    @Test
    fun redactorPreservesRiderActionVerbsAndDetectsRealMeituanDeliveredMerchant() {
        assertThat(TakeoutDiagnosticRedactor.redact("骑手已取到商品")).isEqualTo("骑手已取到商品")
        assertThat(TakeoutDiagnosticRedactor.redact("骑手将为您继续配送")).isEqualTo("骑手将为您继续配送")
        assertThat(TakeoutDiagnosticRedactor.redact("骑手张师傅正在送餐")).isEqualTo("骑手<NAME>正在送餐")

        val clock = FakeClock(1_760_000_000_000L)
        val realDelivered = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "0|com.sankuai.meituan|102328|real|1",
            tag = null,
            id = 1,
            postTimeMillis = clock.nowEpochMillis(),
            liveFocusPayload = """
                {
                  "param_v2": {
                    "orderId": "1234567890123456789",
                    "title": "商品已送达",
                    "content": "Fresh Box波奇饭·沙拉•减脂•健身餐（大学城店）",
                    "desc1": "祝您用餐愉快"
                  }
                }
            """.trimIndent(),
        )
        val entry = TakeoutDiagnosticRedactor.toRedactedEntry(realDelivered, clock.nowEpochMillis())
        assertThat(entry.localParserKind).isEqualTo("DELIVERED_NOTICE")
        assertThat(entry.localParserHasMerchant).isTrue()
        assertThat(entry.redactedFocusFields["orderId"]).isEqualTo("<ID_19>")
    }
}
