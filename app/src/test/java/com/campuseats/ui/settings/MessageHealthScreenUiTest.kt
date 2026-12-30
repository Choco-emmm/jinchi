package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.core.DAY_MILLIS
import com.campuseats.notify.MessageHealthDiagnostics
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.WatchSource
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageHealthScreenUiTest {

    @get:Rule
    val ui = createComposeRule()

    private val now = 1_760_000_000_000L

    private fun source(
        id: String = "s-1",
        name: String = "午餐群",
        merchantId: String = "m-1",
        createdAt: Long = now - 2 * DAY_MILLIS,
        enabled: Boolean = true,
    ) = WatchSource(
        id = id,
        merchantId = merchantId,
        sourceName = name,
        sourceType = WatchSourceType.GROUP_CHAT,
        enabled = enabled,
        triggerMode = TriggerMode.CONDITIONAL,
        triggerAtAll = true,
        triggerKeywords = listOf("开团"),
        parseMode = ParseMode.LOCAL_ONLY,
        createdAtEpochMillis = createdAt,
    )

    private fun entry(
        body: String,
        sourceKey: String = "午餐群",
        receivedAt: Long = now - DAY_MILLIS,
    ) = DurableInboxEntry(
        id = "e-$body",
        sourceKey = sourceKey,
        merchantId = "m-1",
        rawBody = body,
        receivedAt = receivedAt,
        status = InboxStatus.DONE,
        retryCount = 0,
        nextRetryAt = null,
        expiresAt = now + DAY_MILLIS,
        channelTarget = null,
        isOwnMessage = false,
    )

    private fun audit(
        outcome: String,
        sourceName: String = "午餐群",
        rejectReason: String? = null,
        id: String = "a-1",
    ) = CaptureAuditLog(
        id = id,
        sourceName = sourceName,
        channelId = null,
        title = null,
        bodyPreview = "脱敏摘要",
        outcome = outcome,
        cleaned = false,
        leadId = null,
        activityId = null,
        rejectReason = rejectReason,
        hitKeyword = null,
        hitOrigin = null,
        createdAtEpochMillis = now - 2 * 3_600_000L,
    )

    @Test
    fun collapsedFilterExcludesUnconfirmedRowsAndShowsEmptyState() {
        val logs = listOf("REQUESTED", "UNCONFIRMED", "FAILED", "SKIPPED").map {
            audit("Ignored", id = it).copy(dismissStatus = it, bodyPreview = it)
        }
        ui.setThemedContent { AuditLogCard(logs, ZoneId.of("Asia/Shanghai"), onClear = {}) }
        ui.onNodeWithText("已收起的通知").performClick()
        ui.onNodeWithText("近 7 天暂无已收起的通知。").assertIsDisplayed()
        ui.onNodeWithText("已收起的通知").performClick()
        ui.onNodeWithText("REQUESTED").assertIsDisplayed()
    }

    @Test
    fun collapsedFilterShowsSourceSummaryAndResult() {
        val log = audit("Ignored").copy(title = "午餐群", cleaned = true, dismissStatus = "CONFIRMED")
        ui.setThemedContent { AuditLogCard(listOf(log), ZoneId.of("Asia/Shanghai"), onClear = {}) }
        ui.onNodeWithText("已收起的通知").performClick()
        ui.onNodeWithText("午餐群 · 已收起 · 已忽略", substring = true).assertIsDisplayed()
        ui.onNodeWithText("脱敏摘要").assertIsDisplayed()
    }

    private fun mount(
        sources: List<WatchSource>,
        inbox: List<DurableInboxEntry> = emptyList(),
        audits: List<CaptureAuditLog> = emptyList(),
        permissionGranted: Boolean = true,
        listenerConnected: Boolean = true,
    ) {
        val overview = MessageHealthDiagnostics.evaluate(
            permissionGranted = permissionGranted,
            listenerConnected = listenerConnected,
            batteryOptimizationIgnored = true,
            hostingPaused = false,
            sources = sources,
            inboxEntries = inbox,
            auditLogs = audits,
            healthStatus = com.campuseats.notify.NotificationHealthStatus.EMPTY,
            nowMillis = now,
        )
        ui.setThemedContent {
            MessageHealthScreen(
                overview = overview,
                watchSources = sources,
                merchants = emptyList(),
                permissionGranted = permissionGranted,
                listenerConnected = listenerConnected,
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRepairListener = {},
                onRequestBatteryOptimization = {},
                onOpenAppSettings = {},
                onRefreshBatteryStatus = {},
                onToggleHostingPaused = {},
                onToggleSourceEnabled = { _, _ -> },
                onOpenMerchant = {},
                onOpenNotifySettings = {},
            )
        }
    }

    private fun diagnosisTag(id: String) = "health_source_diagnosis_${id.hashCode()}"
    private fun reasonTag(id: String) = "health_source_reason_${id.hashCode()}"
    private fun trialTag(id: String) = "health_source_trial_${id.hashCode()}"

    @Test
    fun permissionMissingShowsRecoveryEntry() {
        mount(emptyList(), permissionGranted = false, listenerConnected = false)

        ui.onNodeWithTag("health_connection_summary").assertIsDisplayed()
        ui.onNodeWithText("通知使用权未授予").assertIsDisplayed()
        ui.onNodeWithTag("health_permission_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun notReceivedSourceShowsFollowGuidanceAndDiagnosis() {
        mount(listOf(source()))

        ui.onNodeWithTag(diagnosisTag("s-1")).performScrollTo()
            .assertTextEquals("近 7 天未收到该来源通知")
        ui.onNodeWithTag("health_follow_guidance").performScrollTo()
        ui.onNodeWithText("关注的群成员", substring = true).assertExists()
        ui.onNodeWithText("今吃不读取或修改微信的关注群成员名单", substring = true).assertExists()
        ui.onNodeWithText("不能因为缺少通知就断定商家尚未出发", substring = true).assertExists()
    }

    @Test
    fun matchedSourceShowsRecognizedStateAndTrialDialog() {
        mount(
            sources = listOf(source()),
            inbox = listOf(entry("明天午餐开团 12:00 截单")),
            audits = listOf(audit("AutoPromoted")),
        )

        ui.onNodeWithTag(diagnosisTag("s-1")).performScrollTo()
            .assertTextEquals("已识别本场")
        ui.onNodeWithTag(trialTag("s-1")).performScrollTo().performClick()
        ui.onNodeWithTag("trial_input").assertIsDisplayed()
    }

    @Test
    fun unmatchedActivityShowsRetainReason() {
        mount(
            sources = listOf(source()),
            inbox = listOf(entry("广告君 明天开团")),
            audits = listOf(audit("Ignored", rejectReason = "屏蔽词过滤")),
        )

        ui.onNodeWithTag(diagnosisTag("s-1")).performScrollTo()
            .assertTextEquals("收到消息，但未匹配本场")
        ui.onNodeWithTag(reasonTag("s-1")).performScrollTo()
        ui.onNodeWithText("屏蔽词过滤", substring = true).assertExists()
    }

    @Test
    fun emptySourcesShowEmptyHint() {
        mount(emptyList())

        ui.onNodeWithTag("health_sources_empty").performScrollTo().assertIsDisplayed()
    }
}
