package com.campuseats.ui.merchant

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.SourceCheckupIssue
import com.campuseats.core.AppContainer
import com.campuseats.core.DAY_MILLIS
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSource
import com.campuseats.testutil.*
import com.campuseats.ui.settings.NotifyCaptureSettingsScreen
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** 配置体检：来源行与智能配置卡片里的零到达提醒、微信侧指引与空建议 toast。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceCheckupUiTest {
    private val ui = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, ui, temp)
    private val client = FakeL2ParserClient()
    private val secret = FakeSecretStore()
    private val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
    private val app by lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        resources.database = db
        resources.prefsScope = scope
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope))
        AppContainer(clock, db, prefs, FakeExternalLaunchPort(), secretStoreOverride = secret, l2ClientOverride = client)
    }

    private fun renderSettingsScreen(source: WatchSource, nowMillis: Long) {
        ui.setThemedContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = true,
                ignoredSources = emptyList(),
                watchSources = listOf(source),
                merchants = emptyList(),
                pickupPoints = emptyList(),
                globalKeywords = StoredKeywordList.seed(),
                captureAlertsEnabled = true,
                onToggleCaptureAlerts = {},
                onAddWatchSource = { _, _, _, _, _, _, _, _, _, _, _ -> },
                onRemoveWatchSource = {},
                onToggleWatchSource = { _, _ -> },
                onUpdateWatchKeywords = { _, _ -> },
                onUpdateWatchSupportedPoints = { _, _ -> },
                onUpdateWatchTriggerConfig = { _, _, _, _, _, _, _ -> },
                onOpenMerchant = {},
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                nowMillis = nowMillis,
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }
    }

    private fun createMerchantAndSource(): Pair<com.campuseats.storage.Merchant, WatchSource> = runBlocking {
        val merchant = app.merchantRepository.createMerchant(
            MerchantDraft(name = "小馆", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant
        app.watchSourceRepository.save(merchant.id, "午餐群", WatchSourceType.GROUP_CHAT)
        merchant to app.watchSourceRepository.listForMerchant(merchant.id).single()
    }

    @Test
    fun silentSourceRowShowsZeroArrivalHint() {
        val now = 1_760_000_000_000L
        val source = WatchSource(
            id = "w-1",
            merchantId = "m-1",
            sourceName = "午餐群",
            sourceType = WatchSourceType.GROUP_CHAT,
            enabled = true,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
            triggerKeywords = listOf("开团"),
            createdAtEpochMillis = now - 2 * DAY_MILLIS,
        )

        renderSettingsScreen(source, nowMillis = now)

        val tag = "watch_checkup_${source.id.hashCode()}_zero_arrival"
        ui.waitForNode(hasTestTag(tag), useUnmergedTree = true)
        ui.onNodeWithTag(tag, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("绑定以来没收到过这个群的通知")
    }

    @Test
    fun zeroArrivalSmartConfigCardExplainsMutedGroupAndDropsMutePromisingCopy() {
        val (merchant, source) = createMerchantAndSource()
        clock.advanceByMillis(2 * DAY_MILLIS)

        ui.setThemedContent {
            SmartConfigSection(
                container = app,
                merchant = merchant,
                sources = listOf(source),
                configured = true,
                onIgnore = {},
                showMessage = {},
                sourceDetail = true,
                onOpenTriggerEditor = {},
            )
        }

        ui.waitForTag(SmartConfigTags.CHECKUP)
        ui.waitForTag(SmartConfigTags.checkup(SourceCheckupIssue.ZERO_ARRIVAL))
            .assertTextContains("绑定以来没收到过这个群的通知")
        ui.onNodeWithText("在微信群开启 @我、@所有人、群公告通知，或把团长设为「关注的群成员」", substring = true)
            .assertExists()
        ui.onNodeWithText("今吃不读取微信关注名单", substring = true).assertExists()
        ui.onNodeWithText("近期没有可用通知样本", substring = true).assertExists()
        ui.onNodeWithText("保留微信免打扰即可", substring = true).assertDoesNotExist()
    }

    @Test
    fun pausedAiCheckupOffersTriggerEditorAction() {
        val (merchant, _) = createMerchantAndSource()
        val source = runBlocking {
            val saved = app.watchSourceRepository.listForMerchant(merchant.id).single()
            app.watchSourceRepository.updateTriggerConfig(
                saved.id, TriggerMode.ANY_NOTIFICATION, ParseMode.AI_ENHANCED, true,
                emptyList(), emptyList(), listOf("开团"),
            )
            app.watchSourceRepository.listForMerchant(merchant.id).single()
        }
        var opened = false

        ui.setThemedContent {
            SmartConfigSection(
                container = app,
                merchant = merchant,
                sources = listOf(source),
                configured = true,
                onIgnore = {},
                showMessage = {},
                sourceDetail = true,
                onOpenTriggerEditor = { opened = true },
            )
        }

        ui.waitForTag(SmartConfigTags.checkup(SourceCheckupIssue.AI_PAUSED))
            .assertTextContains("智能增强被暂停", substring = true)
        ui.waitForTag(SmartConfigTags.CHECKUP_ACTION)
            .performSemanticsAction(SemanticsActions.OnClick)
        assertThat(opened).isTrue()
    }

    @Test
    fun emptySmartConfigPlanShowsLocalCheckupInsteadOfAllGoodToast() {
        runBlocking {
            app.preferencesRepository.updateL2Config("https://example.org", "model")
            secret.write("test")
        }
        client.response = Result.success("{}")
        val (merchant, source) = createMerchantAndSource()
        runBlocking {
            app.durableInboxRepository.enqueue(
                InboxEnqueueRequest("午餐群", "m1", "今日午餐开团", clock.nowEpochMillis()),
            )
        }
        val messages = mutableListOf<String>()

        ui.setThemedContent {
            SmartConfigSection(
                container = app,
                merchant = merchant,
                sources = listOf(source),
                configured = true,
                onIgnore = {},
                showMessage = { messages += it },
                sourceDetail = true,
            )
        }

        ui.waitForTag(SmartConfigTags.ANALYZE).performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForCondition("toast") { messages.isNotEmpty() }
        assertThat(messages.last()).isEqualTo("暂无可改项；可用样本偏少：近 7 天仅 1 条通知")
    }
}