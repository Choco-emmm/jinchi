package com.campuseats.ui.merchant

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.core.DAY_MILLIS
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingState
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * U03 (#570): 商家入群与关联状态行为测试。
 * 覆盖未进群有/无文字联系方式、已关联等待首条、已收到普通通知但不等于开团、
 * 长静默不误报故障、以及 320dp + 1.4 倍字号深色可达性。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantGroupLinkUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val baseMillis = ZonedDateTime.of(2026, 12, 27, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun sampleSource(
        id: String = "s-1",
        name: String = "三饭老王黄焖鸡 ② 群",
        createdAt: Long = baseMillis - 2 * 3600_000L,
        enabled: Boolean = true,
    ) = WatchSource(
        id = id,
        merchantId = "m-1",
        sourceName = name,
        sourceType = WatchSourceType.GROUP_CHAT,
        keywordList = StoredKeywordList(),
        enabled = enabled,
        createdAtEpochMillis = createdAt,
    )

    private fun sampleInbox(
        id: String = "i-1",
        sourceKey: String = "三饭老王黄焖鸡 ② 群",
        receivedAt: Long = baseMillis - 30 * 60_000L,
        body: String = "大家好，今天正常营业",
        isOwn: Boolean = false,
    ) = DurableInboxEntry(
        id = id,
        sourceKey = sourceKey,
        merchantId = "m-1",
        rawBody = body,
        receivedAt = receivedAt,
        status = InboxStatus.DONE,
        retryCount = 0,
        nextRetryAt = null,
        expiresAt = receivedAt + 7 * DAY_MILLIS,
        channelTarget = null,
        isOwnMessage = isOwn,
    )

    private fun sampleContact(
        wechatId: String = "laowang_123",
        phone: String = "13800138000",
        joinInstructions: String = "加微信备注广工三饭拉你进群",
    ) = MerchantContact(
        merchantId = "m-1",
        wechatId = wechatId,
        phone = phone,
        joinInstructions = joinInstructions,
    )

    private fun openActivity() = GroupBuyActivity(
        id = "a-1",
        merchantId = "m-1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = baseMillis - 60 * 60_000L,
        cutoffAtEpochMillis = baseMillis + 60 * 60_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = baseMillis + 90 * 60_000L,
        summary = "午餐黄焖鸡接龙中",
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = false,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = baseMillis - 60 * 60_000L,
        updatedAtEpochMillis = baseMillis - 30 * 60_000L,
    )

    @Test
    fun summary_ignoresPreBindingAndOwnMessages_andDistinguishesActivityFromNotification() {
        val source = sampleSource(createdAt = baseMillis - 3 * 3600_000L)
        val preBinding = sampleInbox(id = "pre", receivedAt = baseMillis - 4 * 3600_000L)
        val ownMsg = sampleInbox(id = "own", receivedAt = baseMillis - 1 * 3600_000L, isOwn = true)

        val waiting = buildMerchantLinkStatusSummary(
            merchantId = "m-1",
            contacts = listOf(sampleContact()),
            watchSources = listOf(source),
            inboxEntries = listOf(preBinding, ownMsg),
            activities = emptyList(),
            ordersByActivity = emptyMap(),
            importedOrderIds = emptySet(),
            nowEpochMillis = baseMillis,
        )
        assertThat(waiting.stage).isEqualTo(MerchantLinkStage.LINKED_WAITING)
        assertThat(waiting.receivedCount).isEqualTo(0)
        assertThat(waiting.lastReceivedAtEpochMillis).isNull()
        assertThat(waiting.hasLongSilence).isFalse()

        val normalMsg = sampleInbox(id = "norm", receivedAt = baseMillis - 10 * 60_000L)
        val receivedNoActivity = buildMerchantLinkStatusSummary(
            merchantId = "m-1",
            contacts = listOf(sampleContact()),
            watchSources = listOf(source),
            inboxEntries = listOf(preBinding, ownMsg, normalMsg),
            activities = emptyList(),
            ordersByActivity = emptyMap(),
            importedOrderIds = emptySet(),
            nowEpochMillis = baseMillis,
        )
        assertThat(receivedNoActivity.stage).isEqualTo(MerchantLinkStage.LINKED_RECEIVED)
        assertThat(receivedNoActivity.receivedCount).isEqualTo(1)
        assertThat(receivedNoActivity.lastReceivedAtEpochMillis).isEqualTo(normalMsg.receivedAt)
        assertThat(receivedNoActivity.activeActivityCount).isEqualTo(0)

        val silentSource = sampleSource(createdAt = baseMillis - DAY_MILLIS - 10_000L)
        val silentSummary = buildMerchantLinkStatusSummary(
            merchantId = "m-1",
            contacts = emptyList(),
            watchSources = listOf(silentSource),
            inboxEntries = emptyList(),
            activities = emptyList(),
            ordersByActivity = emptyMap(),
            importedOrderIds = emptySet(),
            nowEpochMillis = baseMillis,
        )
        assertThat(silentSummary.stage).isEqualTo(MerchantLinkStage.LINKED_WAITING)
        assertThat(silentSummary.hasLongSilence).isTrue()
    }

    @Test
    fun unlinkedWithContact_surfacesContactInfoAndLinkingPaths_andCopyWorks() {
        val launcher = FakeExternalLaunchPort()
        var wizardOpened = 0
        var screenshotOpened = 0
        var manualOpened = 0
        val messages = mutableListOf<String>()

        composeRule.setScrollableThemedContent {
            MerchantGroupLinkSection(
                merchantId = "m-1",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                contacts = listOf(sampleContact()),
                watchSources = emptyList(),
                inboxEntries = emptyList(),
                activities = emptyList(),
                ordersByActivity = emptyMap(),
                importedOrderIds = emptySet(),
                nowEpochMillis = baseMillis,
                zoneId = zone,
                launcher = launcher,
                showMessage = { messages += it },
                onLinkManual = { manualOpened += 1 },
                onOpenNotificationWizard = { wizardOpened += 1 },
                onOpenGroupListImport = { screenshotOpened += 1 },
                onManageSources = {},
            )
        }

        composeRule.onNodeWithTag("group_link_section").assertIsDisplayed()
        composeRule.onNodeWithText("还没进群？先联系老板入群").assertIsDisplayed()
        composeRule.onNodeWithText("加微信备注广工三饭拉你进群").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_copy_wechat").performScrollTo().performClick()
        assertThat(launcher.clipboardCopies).contains(FakeExternalLaunchPort.ClipboardCopy("微信号", "laowang_123"))
        assertThat(messages).contains("已复制微信号")

        composeRule.onNodeWithTag("group_link_from_notifications").performScrollTo().performClick()
        assertThat(wizardOpened).isEqualTo(1)
        composeRule.onNodeWithTag("group_link_from_screenshot").performScrollTo().performClick()
        assertThat(screenshotOpened).isEqualTo(1)
        composeRule.onNodeWithTag("group_link_manual_bind").performScrollTo().performClick()
        assertThat(manualOpened).isEqualTo(1)
    }

    @Test
    fun unlinkedWithoutContact_hidesEmptyContactButtons_keepsLinkingActions() {
        val launcher = FakeExternalLaunchPort()
        var wizardOpened = 0
        var manualOpened = 0

        composeRule.setScrollableThemedContent {
            MerchantGroupLinkSection(
                merchantId = "m-1",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                contacts = listOf(MerchantContact(merchantId = "m-1", wechatId = " ", phone = "", joinInstructions = "")),
                watchSources = emptyList(),
                inboxEntries = emptyList(),
                activities = emptyList(),
                ordersByActivity = emptyMap(),
                importedOrderIds = emptySet(),
                nowEpochMillis = baseMillis,
                zoneId = zone,
                launcher = launcher,
                showMessage = {},
                onLinkManual = { manualOpened += 1 },
                onOpenNotificationWizard = { wizardOpened += 1 },
                onOpenGroupListImport = {},
                onManageSources = {},
            )
        }

        composeRule.onNodeWithTag("group_link_section").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_copy_wechat").assertDoesNotExist()
        composeRule.onNodeWithTag("group_link_copy_phone").assertDoesNotExist()
        composeRule.onNodeWithTag("group_link_contact_box").assertDoesNotExist()
        composeRule.onNodeWithTag("group_link_primary_bind").performScrollTo().performClick()
        assertThat(wizardOpened).isEqualTo(1)
        composeRule.onNodeWithTag("group_link_manual_bind").performScrollTo().performClick()
        assertThat(manualOpened).isEqualTo(1)
    }

    @Test
    fun linkedWaitingLongSilence_hidesBossContactPrompt_doesNotAssertFault_andOpensTroubleshoot() {
        val source = sampleSource(createdAt = baseMillis - 2 * DAY_MILLIS)

        composeRule.setScrollableThemedContent {
            MerchantGroupLinkSection(
                merchantId = "m-1",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                contacts = listOf(sampleContact()),
                watchSources = listOf(source),
                inboxEntries = emptyList(),
                activities = emptyList(),
                ordersByActivity = emptyMap(),
                importedOrderIds = emptySet(),
                nowEpochMillis = baseMillis,
                zoneId = zone,
                launcher = FakeExternalLaunchPort(),
                showMessage = {},
                onLinkManual = {},
                onOpenNotificationWizard = {},
                onOpenGroupListImport = {},
                onManageSources = {},
            )
        }

        composeRule.onNodeWithTag("group_link_contact_box").assertDoesNotExist()
        composeRule.onNodeWithText("已收录商家").assertIsDisplayed()
        composeRule.onNodeWithText("已关联微信群").assertIsDisplayed()
        composeRule.onNodeWithText("等待关联后的第一条通知").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_long_silence_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_troubleshoot_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_link_troubleshoot_dialog").assertExists()
    }

    @Test
    fun linkedReceived_showsLastReceivedTime_andSeparatesOrdinaryMessageFromActiveGroupBuy() {
        val source = sampleSource()
        val msg = sampleInbox(receivedAt = ZonedDateTime.of(2026, 12, 27, 10, 26, 0, 0, zone).toInstant().toEpochMilli())

        composeRule.setScrollableThemedContent {
            MerchantGroupLinkSection(
                merchantId = "m-1",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                contacts = listOf(sampleContact()),
                watchSources = listOf(source),
                inboxEntries = listOf(msg),
                activities = emptyList(),
                ordersByActivity = emptyMap(),
                importedOrderIds = emptySet(),
                nowEpochMillis = baseMillis,
                zoneId = zone,
                launcher = FakeExternalLaunchPort(),
                showMessage = {},
                onLinkManual = {},
                onOpenNotificationWizard = {},
                onOpenGroupListImport = {},
                onManageSources = {},
            )
        }

        composeRule.onNodeWithTag("group_link_contact_box").assertDoesNotExist()
        composeRule.onNodeWithText("已收到通知，暂未发现新开团").assertIsDisplayed()
        composeRule.onNodeWithText("最近接收：今天 10:26 · 共 1 条", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun linkedWithActiveActivity_darkNarrowLargeFont_prioritizesGroupBuyStatus() {
        val source = sampleSource(name = "这是一个很长的校园团餐群名称测试窄屏换行表现")
        val msg = sampleInbox(
            sourceKey = source.sourceName,
            receivedAt = Instant.ofEpochMilli(baseMillis - 15 * 60_000L).toEpochMilli(),
        )
        var managed = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.4f)) {
                CampusEatsTheme(darkTheme = true) {
                    MerchantGroupLinkSection(
                        merchantId = "m-1",
                        supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                        contacts = listOf(sampleContact()),
                        watchSources = listOf(source),
                        inboxEntries = listOf(msg),
                        activities = listOf(openActivity()),
                        ordersByActivity = emptyMap(),
                        importedOrderIds = emptySet(),
                        nowEpochMillis = baseMillis,
                        zoneId = zone,
                        launcher = FakeExternalLaunchPort(),
                        showMessage = {},
                        onLinkManual = {},
                        onOpenNotificationWizard = {},
                        onOpenGroupListImport = {},
                        onManageSources = { managed += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithText("1 场开团进行中").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_manage_sources").performClick()
        assertThat(managed).isEqualTo(1)
    }
}
