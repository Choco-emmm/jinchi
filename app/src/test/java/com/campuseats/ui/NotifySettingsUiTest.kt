package com.campuseats.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.campuseats.testutil.TestFixtures
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeNotificationGateway
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForText
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.settings.NotifyCaptureSettingsScreen
import com.campuseats.ui.settings.keywordLexiconSummary
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotifySettingsUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var gateway: FakeNotificationGateway
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        gateway = FakeNotificationGateway()
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("notify_ui_prefs")
        val dataStore = TestFixtures.newTestDataStore(prefsDir, prefsScope)
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            notificationGateway = gateway,
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
    }

    private suspend fun waitLogsEmpty() {
        repeat(30) {
            if (container.captureAuditLogRepository.observeLogs().first().isEmpty()) return
            delay(100)
        }
        error("审计日志未清空")
    }

    private fun renderGroups(
        prefs: UserPreferences = UserPreferences(),
        onGlobal: (Boolean) -> Unit = {},
        onConfirm: (Set<String>) -> Unit = {},
        onMute: (Set<String>, GroupNotificationMuteOverride) -> Unit = { _, _ -> },
    ) {
        val groups = listOf("a", "b", "c").map {
            WatchSource(it, "merchant", "群$it", WatchSourceType.GROUP_CHAT, true, createdAtEpochMillis = 1L)
        }
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
                sourcePreferences = prefs,
                mutePreferences = prefs,
                watchSources = groups,
                onGlobalMute = onGlobal,
                onGroupMute = onMute,
                onConfirmLegacyMuteScope = onConfirm,
            )
        }
    }

    @Test
    fun batchCancelDiscardsSelectionAndConfirmOnlyChangesCheckedGroups() {
        val changes = mutableListOf<Pair<Set<String>, GroupNotificationMuteOverride>>()
        renderGroups(
            prefs = UserPreferences(
                globalGroupNotificationMuteDefault = true,
                groupMuteBySourceId = mapOf("b" to "KEEP"),
            ),
        ) { ids, mode -> changes.add(ids to mode) }
        composeRule.onNodeWithText("批量设置屏蔽群").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("已勾选屏蔽 2/3 个群（当前默认：屏蔽）").assertIsDisplayed()
        composeRule.onNodeWithTag("mute_select_a").assertIsOn()
        composeRule.onNodeWithTag("mute_select_b").assertIsOff()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("c")
        composeRule.onNodeWithTag("mute_select_c").assertIsOn()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("a")
        composeRule.onNodeWithTag("mute_select_a").performClick()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.runOnIdle { assertThat(changes).isEmpty() }
        composeRule.onNodeWithText("批量设置屏蔽群").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("mute_select_a").assertIsOn()
        composeRule.onNodeWithTag("mute_search").performTextInput("群c")
        composeRule.onNodeWithTag("mute_select_b").assertDoesNotExist()
        composeRule.onNodeWithTag("mute_select_c").performClick()
        composeRule.onNodeWithTag("mute_search").performTextClearance()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("b")
        composeRule.onNodeWithTag("mute_select_b").performClick()
        composeRule.onNodeWithText("保存（2 项变更）").performClick()
        composeRule.runOnIdle {
            assertThat(changes).containsExactly(
                setOf("c") to GroupNotificationMuteOverride.KEEP,
                setOf("b") to GroupNotificationMuteOverride.FOLLOW_DEFAULT,
            ).inOrder()
        }
    }

    @Test
    fun batchChecklistQuickActionAllMuteEmitsOnlyChangedGroups() {
        val changes = mutableListOf<Pair<Set<String>, GroupNotificationMuteOverride>>()
        renderGroups(
            prefs = UserPreferences(
                globalGroupNotificationMuteDefault = false,
                groupMuteBySourceId = mapOf("a" to "MUTE"),
            ),
        ) { ids, mode -> changes.add(ids to mode) }
        composeRule.onNodeWithText("批量设置屏蔽群").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("mute_select_a").assertIsOn()
        composeRule.onNodeWithTag("mute_select_b").assertIsOff()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("c")
        composeRule.onNodeWithTag("mute_select_c").assertIsOff()
        composeRule.onNodeWithTag("mute_batch_all_mute").performClick()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("a")
        composeRule.onNodeWithTag("mute_select_a").assertIsOn()
        composeRule.onNodeWithTag("mute_select_b").assertIsOn()
        composeRule.onNodeWithTag("mute_list").performScrollToKey("c")
        composeRule.onNodeWithTag("mute_select_c").assertIsOn()
        composeRule.onNodeWithText("保存（2 项变更）").performClick()
        composeRule.runOnIdle {
            assertThat(changes).containsExactly(
                setOf("b", "c") to GroupNotificationMuteOverride.MUTE,
            )
        }
    }

    @Test
    fun batchChecklistQuickActionRestoreDefaultEmitsOnlyOverriddenGroups() {
        val changes = mutableListOf<Pair<Set<String>, GroupNotificationMuteOverride>>()
        renderGroups(
            prefs = UserPreferences(
                globalGroupNotificationMuteDefault = true,
                groupMuteBySourceId = mapOf("a" to "MUTE", "b" to "KEEP"),
            ),
        ) { ids, mode -> changes.add(ids to mode) }
        composeRule.onNodeWithText("批量设置屏蔽群").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("mute_batch_all_follow").performClick()
        composeRule.onNodeWithText("保存（2 项变更）").performClick()
        composeRule.runOnIdle {
            assertThat(changes).containsExactly(
                setOf("a", "b") to GroupNotificationMuteOverride.FOLLOW_DEFAULT,
            )
        }
    }

    @Test
    fun batchChecklistQuickActionAllKeepEmitsOnlyMutedGroups() {
        val changes = mutableListOf<Pair<Set<String>, GroupNotificationMuteOverride>>()
        renderGroups(
            prefs = UserPreferences(
                globalGroupNotificationMuteDefault = true,
                groupMuteBySourceId = mapOf("a" to "MUTE", "b" to "KEEP"),
            ),
        ) { ids, mode -> changes.add(ids to mode) }
        composeRule.onNodeWithText("批量设置屏蔽群").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("mute_batch_all_keep").performClick()
        composeRule.onNodeWithText("保存（2 项变更）").performClick()
        composeRule.runOnIdle {
            assertThat(changes).containsExactly(
                setOf("a", "c") to GroupNotificationMuteOverride.KEEP,
            )
        }
    }

    @Test
    fun newlyBoundSourceFollowsGlobalEvenForEditedCategories() = runBlocking {
        val prefs = container.preferencesRepository
        val repo = container.watchSourceRepository
        val shop = container.merchantRepository.createMerchant(com.campuseats.storage.MerchantDraft(
            name = "早餐店", supplyMode = com.campuseats.storage.SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
        ))
        val global = prefs.observeGlobalKeywords().first()
        val source = repo.save(shop.merchant.id, "早餐群", com.campuseats.parser.WatchSourceType.GROUP_CHAT,
            keywordList = global, triggerMode = com.campuseats.parser.TriggerMode.CONDITIONAL)
        val category = com.campuseats.parser.LocalKeywordCategory.OPEN
        prefs.addGlobalKeyword(category, "今日特供")
        prefs.addGlobalKeyword(com.campuseats.parser.LocalKeywordCategory.BLOCK, "配送员取件")
        val bound = repo.listEnabled().single()
        assertThat(bound.unifiedTriggerKeywords).contains("今日特供")
        assertThat(bound.keywordList.block).contains("配送员取件")
        repo.updateKeywordList(source.id, bound.keywordList.copy(open = listOf("只认这个")))
        prefs.addGlobalKeyword(category, "别的词")
        prefs.addGlobalKeyword(com.campuseats.parser.LocalKeywordCategory.BLOCK, "闲聊")
        val edited = repo.observeAll().first().single()
        assertThat(edited.unifiedTriggerKeywords).containsExactly("只认这个", "别的词")
        assertThat(edited.keywordList.block).contains("闲聊")
        repo.restoreGlobalKeywords(source.id, prefs.observeGlobalKeywords().first())
        prefs.removeGlobalKeyword(category, "今日特供")
        assertThat(repo.listEnabled().single().unifiedTriggerKeywords).isEqualTo(prefs.observeGlobalKeywords().first().open)
    }

    @Test
    fun legacyTriggerOnlyKeepsItsConditionsAndUsesGlobalBlockWords(): Unit = runBlocking {
        val shop = container.merchantRepository.createMerchant(com.campuseats.storage.MerchantDraft(
            name = "茶餐厅", supplyMode = com.campuseats.storage.SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
        ))
        val old = com.campuseats.storage.WatchSourceRepository(database, clock)
        old.save(shop.merchant.id, "旧来源", com.campuseats.parser.WatchSourceType.GROUP_CHAT,
            triggerMode = com.campuseats.parser.TriggerMode.CONDITIONAL, triggerKeywords = listOf("专用暗号"))
        val global = container.preferencesRepository.observeGlobalKeywords().first()
        val source = container.watchSourceRepository.listEnabled().single()
        assertThat(source.unifiedTriggerKeywords).containsExactly("专用暗号")
        assertThat(source.keywordList.block).isEqualTo(global.block)
        assertThat(source.keywordList.stop).isEqualTo(global.stop)
        val category = com.campuseats.parser.LocalKeywordCategory.OPEN
        val prefs = container.preferencesRepository
        prefs.addGlobalKeyword(category, "订餐开始啦")
        old.save(shop.merchant.id, "旧副本", com.campuseats.parser.WatchSourceType.GROUP_CHAT,
            keywordList = prefs.observeGlobalKeywords().first())
        old.save(shop.merchant.id, "暂停群", com.campuseats.parser.WatchSourceType.GROUP_CHAT,
            keywordList = com.campuseats.parser.StoredKeywordList(),
            triggerMode = com.campuseats.parser.TriggerMode.CONDITIONAL)
        container.watchSourceRepository.prepareLegacyKeywordInheritance()
        prefs.addGlobalKeyword(category, "开订特供")
        val sources = container.watchSourceRepository.listEnabled().associateBy { it.sourceName }
        assertThat(sources.getValue("旧副本").unifiedTriggerKeywords).contains("开订特供")
        assertThat(sources.getValue("暂停群").unifiedTriggerKeywords).isEmpty()
        assertThat(sources.getValue("旧来源").unifiedTriggerKeywords).containsExactly("专用暗号")
    }

    @Test
    fun component_listsIgnoredSources_andInvokesCallbacks() {
        var removed: String? = null
        var cleared = false
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false,
                ignoredSources = listOf("甜品团"),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = { removed = it },
                onClearAuditLogs = { cleared = true },
            )
        }

        composeRule.onNodeWithTag("notify_clear_audit_button").assertDoesNotExist()
        composeRule.onNodeWithTag("watch_source_name").assertDoesNotExist()
        composeRule.onNodeWithTag("notify_blocked").performScrollTo().performClick()
        composeRule.onNodeWithText("始终忽略").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("remove_ignored_source_${"甜品团".hashCode()}")
            .performScrollTo()
            .performClick()
        assertThat(removed).isEqualTo("甜品团")

        composeRule.onNodeWithTag("recognition_troubleshooting_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("troubleshooting_open_records").performScrollTo().performClick()
        composeRule.onNodeWithTag("notify_clear_audit_button").performScrollTo().performClick()
        assertThat(cleared).isTrue()
    }

    @Test
    fun component_collapsesKeywordLexiconIntoSummaryEntry() {
        var opened = false
        val global = StoredKeywordList(
            open = listOf("开团", "参团", "出炉"),
            stop = listOf("截单", "闭团"),
            block = listOf("[转账]"),
        )
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = true,
                ignoredSources = emptyList(),
                globalKeywords = global,
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onOpenKeywordLexicon = { opened = true },
                onClearAuditLogs = {},
            )
        }

        // 设置页不再平铺完整词表，只留一行生效词数摘要
        composeRule.onNodeWithTag("keyword_lexicon_entry").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("keyword_lexicon_summary", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(keywordLexiconSummary(global)).assertIsDisplayed()
        composeRule.onNodeWithText("内置开团词", substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag("keyword_lexicon_entry").performClick()
        assertThat(opened).isTrue()
    }

    @Test
    fun newUserSeesManagementAndGlobalMuteWithoutLegacyControls() {
        var toggled: Boolean? = null
        renderGroups(onGlobal = { toggled = it })
        composeRule.onNodeWithText("群消息管理").assertIsDisplayed()
        composeRule.onNodeWithText("群消息托管").assertDoesNotExist()
        composeRule.onNodeWithText("继续沿用旧版").assertDoesNotExist()
        composeRule.onNodeWithText("通知栏收起").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("已绑定群默认屏蔽微信原通知").assertExists()
        composeRule.onNodeWithTag("global_group_mute").performScrollTo().performClick()
        assertThat(toggled).isTrue()
    }

    @Test
    fun expandedGroupCanOverrideAndRestoreMute() {
        val changes = mutableListOf<Pair<Set<String>, GroupNotificationMuteOverride>>()
        renderGroups(UserPreferences(groupMuteBySourceId = mapOf("a" to "MUTE"))) { ids, mode ->
            changes.add(ids to mode)
        }
        composeRule.onNodeWithText("原通知：屏蔽（单独设置）").assertExists()
        composeRule.onNodeWithTag("watch_mute_a").assertDoesNotExist()
        composeRule.onNodeWithTag("watch_manage_${"a".hashCode()}").performScrollTo().performClick()
        composeRule.onNodeWithTag("watch_mute_a").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("恢复跟随默认").performScrollTo().performClick()
        assertThat(changes).containsExactly(
            setOf("a") to GroupNotificationMuteOverride.KEEP,
            setOf("a") to GroupNotificationMuteOverride.FOLLOW_DEFAULT,
        ).inOrder()
    }

    @Test
    fun legacyPromptOnlyMigratesSelectedGroups() {
        var confirmed = emptySet<String>()
        renderGroups(UserPreferences(notifyHostingEnabled = true), onConfirm = { confirmed = it })
        composeRule.onNodeWithText("群消息托管").assertDoesNotExist()
        composeRule.onNodeWithText("继续沿用旧版").assertExists()
        composeRule.onNodeWithText("切到新版整群屏蔽").performScrollTo().performClick()
        composeRule.onNodeWithTag("mute_select_b").performClick()
        composeRule.onNodeWithText("确认屏蔽 1 个群").performClick()
        assertThat(confirmed).containsExactly("b")
    }

    @Test
    fun appPage_showsSeededAuditLog_andClearsThroughRepository() = runBlocking {
        container.preferencesRepository.completeMealPlanningOnboarding()
        container.captureAuditLogRepository.record(
            sourceName = "WECHAT_GROUP",
            channelId = "message_channel_1751631527047",
            title = "甜品团",
            bodyPreview = "明天 11:40 开团",
            outcome = "LeadCreated",
            cleaned = false,
            leadId = "lead-ui-1",
        )

        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_notify").performScrollTo().performClick()

        composeRule.onNodeWithText("明天 11:40 开团").assertDoesNotExist()
        composeRule.waitForTag("recognition_troubleshooting_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("troubleshooting_open_records").performScrollTo().performClick()
        composeRule.waitForText("明天 11:40 开团").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("已捕获线索", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notify_clear_audit_button").performScrollTo().performClick()
        waitLogsEmpty()
    }

    @Test
    fun migratedScheduleSettings_areNotShownOnNotifyPage() {
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = true,
                listenerConnected = true,
                batteryOptimizationIgnored = true,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        composeRule.onNodeWithTag("capture_alerts_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("expiry_summary_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("advice_auto_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("advice_notify_switch").assertDoesNotExist()
    }

    @Test
    fun inaccessibleSettingsOfferManualPathAndAllowReturn() {
        gateway.settingsAvailable = false
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("meal_planning_onboarding_setup").performClick()
        repeat(6) { composeRule.waitForTag("onboarding_next").performClick() }
        composeRule.waitForTag("onboarding_auto_follow").performClick()
        composeRule.waitForTag("onboarding_notify").performScrollTo().performClick()
        composeRule.waitForTag("notify_permission_button").performScrollTo().performClick()
        composeRule.waitForText("请在系统设置中搜索通知使用权，找到今吃").assertIsDisplayed()
        composeRule.onNodeWithTag("notify_manual_return").performScrollTo().performClick()
        composeRule.waitForTag("onboarding_notify").performScrollTo().assertIsDisplayed()
        composeRule.waitForTag("onboarding_next").performClick()
        composeRule.waitForTag("onboarding_finish").performClick()
        composeRule.waitForTag("tab_TODAY").assertIsDisplayed()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
    }

    @Test
    fun deniedReminderStillOffersManualAccess() {
        var requested = false
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false, ignoredSources = emptyList(), auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"), onBack = {}, onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {}, onClearAuditLogs = {}, onRequestReminder = { requested = true },
            )
        }
        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithTag("enable_reminders").performScrollTo().performClick()
        assertThat(requested).isTrue()
        composeRule.onNodeWithTag("notify_manual_return").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun permissionButton_opensSystemSettingsThroughGateway() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_notify").performScrollTo().performClick()
        composeRule.waitForTag("notify_permission_button").performScrollTo().performClick()

        assertThat(gateway.settingsOpened).isTrue()
    }

    @Test
    fun notifyGuide_shownAndDismissed_whenUnseen() = runBlocking {
        val repo = container.preferencesRepository
        val guideSeen = repo.observePreferences().first().notifyGuideSeen
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                notifyGuideSeen = guideSeen,
                onGuideDismissed = { runBlocking { repo.markNotifyGuideSeen() } },
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        composeRule.onNodeWithTag("health_banner_expand").performClick()
        assertThat(composeRule.onAllNodesWithText("通知监听三步引导").fetchSemanticsNodes()).hasSize(1)
        composeRule.onNodeWithText("通知显示消息详情", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("锁屏显示通知内容", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("电池与后台", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("notify_guide_dismiss").performScrollTo().performClick()
        assertThat(repo.observePreferences().first().notifyGuideSeen).isTrue()
    }

    @Test
    fun notifyGuide_hidden_whenAlreadySeen() = runBlocking {
        val repo = container.preferencesRepository
        repo.markNotifyGuideSeen()
        val guideSeen = repo.observePreferences().first().notifyGuideSeen

        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                notifyGuideSeen = guideSeen,
                onGuideDismissed = {},
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        composeRule.onNodeWithText("通知监听三步引导").assertDoesNotExist()
    }

    @Test
    fun keepAliveSwitch_defaultOff_invokesToggleCallback() {
        var toggled: Boolean? = null
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = false,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                keepAliveNotificationEnabled = false,
                onToggleKeepAlive = { toggled = it },
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithTag("keep_alive_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("keep_alive_switch").performClick()
        assertThat(toggled).isTrue()
    }
}
