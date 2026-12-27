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
}
