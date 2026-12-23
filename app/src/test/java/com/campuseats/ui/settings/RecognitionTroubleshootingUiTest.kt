package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.notify.NotificationHealthRecord
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecognitionTroubleshootingUiTest {
    private val ui = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rule = uiTestRuleChain(resources, ui, temp)

    private fun mount(
        health: NotificationHealthStatus = NotificationHealthStatus.EMPTY,
        logs: List<CaptureAuditLog> = emptyList(),
        inbox: List<DurableInboxEntry> = emptyList(),
        onViewRecords: () -> Unit = {},
    ) {
        ui.setThemedContent {
            RecognitionTroubleshootingCard(
                notificationHealth = health,
                auditLogs = logs,
                inboxEntries = inbox,
                onViewRecords = onViewRecords,
            )
        }
    }

    @Test
    fun detailsAreHiddenUntilUserOpensTroubleshooting() {
        mount()

        ui.onNodeWithText("遇到问题？").assertIsDisplayed()
        ui.onNodeWithText("最近记录里没有可用于判断的通知样本", substring = true).assertDoesNotExist()

        ui.onNodeWithTag("recognition_troubleshooting_toggle").performClick()

        ui.onNodeWithText("最近记录里没有可用于判断的通知样本", substring = true).assertIsDisplayed()
        ui.onNodeWithText("无法据此判断微信是否发送过通知", substring = true).assertIsDisplayed()
        ui.onNodeWithText("今吃不会读取微信的关注群成员名单", substring = true).assertIsDisplayed()
        ui.onNodeWithText("免打扰群聊仍可能按 @我、@所有人、群公告或关注群成员发送通知", substring = true).assertIsDisplayed()
    }

    @Test
    fun hiddenNotificationBodyShowsTheRelevantRepairHint() {
        mount(
            health = NotificationHealthStatus(
                records = listOf(
                    NotificationHealthRecord(
                        epochMillis = 1_765_000_000_000L,
                        sourceAppPackage = "com.tencent.mm",
                        bodyLength = 0,
                        titlePresent = true,
                        bodyPresent = false,
                    ),
                ),
            ),
        )

        ui.onNodeWithTag("recognition_troubleshooting_toggle").performClick()

        ui.onNodeWithText("最近一条通知没有可见正文", substring = true).assertIsDisplayed()
        ui.onNodeWithText("检查微信通知详情和锁屏通知内容设置", substring = true).assertIsDisplayed()
    }

    @Test
    fun fulfillmentRecordIsExplainedAsReceivedWithoutCreatingAnotherGroup() {
        mount(
            logs = listOf(
                CaptureAuditLog(
                    id = "audit-1",
                    sourceName = "午餐群",
                    channelId = null,
                    title = "午餐群",
                    bodyPreview = null,
                    outcome = "Ignored",
                    cleaned = true,
                    leadId = null,
                    activityId = null,
                    rejectReason = "纯履约到货 / 存柜通知",
                    createdAtEpochMillis = 1_765_000_000_000L,
                ),
            ),
        )

        ui.onNodeWithTag("recognition_troubleshooting_toggle").performClick()

        ui.onNodeWithText("识别记录显示，配送或取餐通知没有新建开团", substring = true).assertIsDisplayed()
    }

    @Test
    fun failedInboxEntryOffersExistingRecognitionRecords() {
        var opened = false
        mount(
            inbox = listOf(
                DurableInboxEntry(
                    id = "inbox-1",
                    sourceKey = "午餐群",
                    merchantId = "merchant-1",
                    rawBody = "消息内容",
                    receivedAt = 1_765_000_000_000L,
                    status = InboxStatus.FAILED,
                    retryCount = 2,
                    nextRetryAt = null,
                    expiresAt = 1_765_172_800_000L,
                    channelTarget = null,
                    isOwnMessage = false,
                ),
            ),
            onViewRecords = { opened = true },
        )

        ui.onNodeWithTag("recognition_troubleshooting_toggle").performClick()

        ui.onNodeWithText("有通知解析失败", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("troubleshooting_open_records").performClick()
        assertThat(opened).isTrue()
    }

    @Test
    fun visibleNoticeWithoutRecognitionResultDoesNotGuessWhyItWasSkipped() {
        mount(
            health = NotificationHealthStatus(
                records = listOf(
                    NotificationHealthRecord(
                        epochMillis = 1_765_000_000_000L,
                        sourceAppPackage = "com.tencent.mm",
                        bodyLength = 28,
                        titlePresent = true,
                        bodyPresent = true,
                    ),
                ),
            ),
        )

        ui.onNodeWithTag("recognition_troubleshooting_toggle").performClick()

        ui.onNodeWithText("目前没有对应的识别结论", substring = true).assertIsDisplayed()
        ui.onNodeWithText("无法判断是规则过滤，还是内容未达到开团条件", substring = true).assertIsDisplayed()
    }
}
