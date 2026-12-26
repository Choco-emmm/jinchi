package com.campuseats.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.campuseats.MainActivity
import com.campuseats.extractRulePackUri
import com.campuseats.core.AppContainer
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.AndroidBackupDocumentStore
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForText
import com.campuseats.ui.settings.DataBackupHost
import com.campuseats.update.AppVersion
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class RulePackImportUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val transport = com.campuseats.testutil.FakeAppUpdateTransport(failure = java.io.IOException())
    private fun newContainer(currentVersion: AppVersion = AppVersion.current): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.database = db
        resources.prefsScope = scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L), database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            backupDocumentStoreOverride = AndroidBackupDocumentStore(context),
            currentVersion = currentVersion,
            appUpdateTransportOverride = transport,
            pendingImportsDir = temp.root.resolve("pending"),
        )
    }

    private fun chooseImport(name: String = "rules.json") {
        compose.waitForText(name).assertExists()
        compose.onNodeWithText("确认导入").assertDoesNotExist()
        compose.waitForText("食单增量导入").performClick()
    }

    @Test
    fun olderReceiverSeesBothVersionNamesAndCanOpenOfficialUpdatesWithoutImporting() {
        val uri = Uri.parse("content://example.test/files/newer.json")
        val container = newContainer(AppVersion(41, "2.1"))
        val pack = RulePackCatalog(
            listOf(RulePackChoice("shop", RulePackMerchant("午餐档", "DELIVERY"), emptyList())),
            updatedAtEpochMillis = 1, currentVersion = AppVersion(42, "2.2"),
        ).preview(setOf("shop"))
        shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
        val pending = mutableStateOf<String?>(uri.toString())
        val active = mutableStateOf(container)
        compose.setThemedContent {
            androidx.compose.runtime.key(active.value) {
                CampusEatsApp(active.value, openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null })
            }
        }
        chooseImport("newer.json")
        compose.waitForText("分享者使用今吃 v2.2，本机为 v2.1。请先升级今吃再导入。").assertIsDisplayed()
        compose.onNodeWithText("确认导入").assertDoesNotExist()
        compose.onNodeWithText("前往更新").performClick()
        compose.waitForText("版本与更新").assertIsDisplayed()
        compose.onNodeWithText("检查更新").performClick()
        compose.waitForText("检查更新失败，请检查网络后重试")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForText("继续导入 newer.json").performClick()
        compose.waitForText("暂不更新").performClick()
        shadowOf(context.contentResolver).registerInputStream(uri, "gone".byteInputStream())
        val upgraded = AppContainer(
            clock = FakeClock(1_760_000_000_000L), database = checkNotNull(resources.database),
            preferencesRepository = container.preferencesRepository,
            externalLaunchPort = FakeExternalLaunchPort(),
            appUpdateTransportOverride = transport,
            pendingImportsDir = temp.root.resolve("pending"),
            currentVersion = AppVersion(42, "2.2"),
        )
        compose.runOnIdle { active.value = upgraded }
        compose.waitForText("午餐档").assertIsOn()
        assertThat(runBlocking { container.backupService.exportFull() }.merchants).isEmpty()
        compose.onNodeWithText("确认导入").performClick()
        compose.waitForText("个人备份与恢复")
        compose.onNodeWithText("继续导入 newer.json").assertDoesNotExist()
        assertThat(runBlocking { upgraded.backupService.exportFull() }.merchants).hasSize(1)
    }

    @Test
    fun runningAppPreviewsSharedStreamAndReopensTheSameUriWithFreshContent() {
        val uri = Uri.parse("content://example.test/files/rules.json")
        val container = newContainer()
        val pending = mutableStateOf<String?>(null)
        compose.setThemedContent {
            CampusEatsApp(container, openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null })
        }
        fun deliver(intent: Intent, merchant: String) {
            val pack = RulePack("CAMPUS_RULE_PACK", 1, 1, listOf(RulePackMerchant(merchant, "DELIVERY")))
            shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
            compose.runOnIdle { pending.value = requireNotNull(extractRulePackUri(intent)) }
            chooseImport()
            compose.waitForText(merchant).assertIsOn()
            compose.runOnIdle { assertThat(pending.value).isNull() }
        }
        val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
        deliver(send, "早餐档")
        compose.onNodeWithText("早餐档").performClick()
        deliver(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/json"), "午餐档")
        compose.onNodeWithText("早餐档").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        deliver(send, "晚餐档")
        compose.onNodeWithText("取消").performClick()
        compose.waitForText("个人备份与恢复")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("个人备份与恢复").assertDoesNotExist()
    }

    @Test
    fun opensAndReceivesJsonDocuments() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val uri = Uri.parse("content://example.test/files/rules.json")
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/json")
        val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
        listOf(open, send).forEach { intent ->
            val handlers = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            assertThat(handlers.map { it.activityInfo.name }).contains(MainActivity::class.java.name)
            assertThat(extractRulePackUri(intent)).isEqualTo(uri.toString())
        }
        val file = Uri.parse("file:///private/rules.json")
        val viewFile = Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/json")
        val handlers = app.packageManager.queryIntentActivities(viewFile, PackageManager.MATCH_DEFAULT_ONLY)
        assertThat(handlers.map { it.activityInfo.name }).doesNotContain(MainActivity::class.java.name)
        assertThat(extractRulePackUri(viewFile)).isNull()
        assertThat(extractRulePackUri(send.putExtra(Intent.EXTRA_STREAM, file))).isNull()
        assertThat(extractRulePackUri(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png"))).isNull()
        assertThat(extractRulePackUri(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri))).isNull()
    }

    @Test
    fun unreadableDocumentDiscardsPreviousPreviewAndExplainsHowToRetry() {
        val container = newContainer()
        val uri = Uri.parse("content://example.test/files/rules.json")
        val pack = RulePack("CAMPUS_RULE_PACK", 1, 1, listOf(RulePackMerchant("早餐档", "DELIVERY")))
        shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
        val pending = mutableStateOf<String?>(uri.toString())
        val messages = mutableListOf<String>()
        compose.setThemedContent {
            DataBackupHost(
                container, onBack = {}, onMessage = { messages.add(it) },
                openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null },
            )
        }
        chooseImport()
        compose.waitForText("早餐档").assertIsOn()
        val denied = Uri.parse("content://example.test/denied")
        shadowOf(context.contentResolver).registerInputStream(denied, object : java.io.InputStream() {
            override fun read(): Int = throw SecurityException("private filename")
        })
        compose.runOnIdle { pending.value = denied.toString() }
        compose.waitForCondition("读取失败提示") { messages.isNotEmpty() }
        assertThat(messages).containsExactly("无法读取规则包，请重新选择文件或请对方重新分享")
        compose.onNodeWithText("早餐档").assertDoesNotExist()
        compose.onNodeWithText("确认导入").assertDoesNotExist()
    }

    @Test
    fun previewShowsNewBreakfastAndKeepsManualLunchAndNote() {
        val container = newContainer()
        val lunch = BookingWindowRule("mine", CampusMealSlot.LUNCH, cutoffMinuteOfDay = 620)
        val breakfast = BookingWindowRule(
            "other", CampusMealSlot.BREAKFAST, openMinuteOfDay = 1140, openDayOffset = 1,
            cutoffMinuteOfDay = 1320, cutoffDayOffset = 1, pickupMinuteOfDay = 450,
        )
        val preview = runBlocking {
            container.merchantRepository.createMerchant(MerchantDraft(
                name = "早茶", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                ruleNote = "我写的说明", bookingWindowRules = listOf(lunch),
            ))
            val pack = RulePack("CAMPUS_RULE_PACK", 1, 1, listOf(RulePackMerchant(
                "早茶", SupplyMode.CAMPUS_GROUP_MEAL.code, ruleNote = "其他说明",
                bookingWindowRules = listOf(breakfast, lunch.copy(cutoffMinuteOfDay = 600)),
            )))
            container.backupService.previewTemplate(pack.encode().toByteArray())
        }
        compose.setThemedContent {
            com.campuseats.ui.settings.RulePackImportPreviewScreen(preview, preview.selectableIds, {}, {}, onConfirm = {})
        }
        compose.onNodeWithText("新增早餐 · 每天 · 前一天 19:00 开订 → 提前1天 22:00 截单 · 取餐 07:30").assertExists()
        compose.onNodeWithText("午餐已配置，保留本机设置").assertExists()
        compose.onNodeWithText("发团规律已填写，保留本机说明").assertExists()
    }

    @Test
    fun sharedListCountsNewFilledUnchangedAndAmbiguousWithoutReplacingManualValues() {
        val container = newContainer()
        runBlocking {
            listOf("午饭", "晚饭", "东区", "西区", "文件外").forEach { name ->
                container.merchantRepository.createMerchant(MerchantDraft(
                    name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                    ruleNote = if (name == "午饭") "手动设置" else null,
                ))
            }
        }
        val uri = Uri.parse("content://example.test/files/rules.json")
        val pack = RulePack("CAMPUS_RULE_PACK", 1, 1, listOf(
            RulePackMerchant("早饭", "DELIVERY"),
            RulePackMerchant("午饭", "DELIVERY", groups = listOf("团餐"), ruleNote = "分享者设置"),
            RulePackMerchant("晚饭", "DELIVERY"),
            RulePackMerchant("夜宵", "DELIVERY", aliases = listOf("东区", "西区")),
        ))
        shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
        val messages = mutableListOf<String>()
        compose.setThemedContent {
            DataBackupHost(container, onBack = {}, onMessage = { messages.add(it) }, openedRulePackUri = uri.toString())
        }
        chooseImport()
        compose.waitForText("新增").assertIsOn()
        compose.onNodeWithText("补缺").assertIsOn()
        compose.onNodeWithText("无需变更").assertIsNotEnabled()
        compose.onNodeWithText("匹配不确定").performScrollTo().performClick()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForText("保留独立商家").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        compose.onNodeWithText("跳过").performScrollTo().performClick()
        compose.waitForText("已跳过")
        compose.onNodeWithText("确认导入").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForCondition("导入完成") { messages.isNotEmpty() }
        assertThat(messages.single()).contains("新增商家 1、补充 1、跳过 2")
        val saved = runBlocking { container.backupService.exportFull() }
        assertThat(saved.merchants.map { it.name }).containsExactly("早饭", "午饭", "晚饭", "东区", "西区", "文件外")
        assertThat(saved.merchants.single { it.name == "午饭" }.ruleNote).isEqualTo("手动设置")
        assertThat(runBlocking { container.backupService.previewTemplate(pack.encode().toByteArray()) }.selectableIds).isEmpty()
    }

    @Test
    fun externalOpenAndDocumentPickerBothPreviewBeforeSelectiveCommit() {
        val container = newContainer()
        val uri = Uri.parse("content://example.test/files/rules.json")
        val pack = RulePack("CAMPUS_RULE_PACK", 1, 1, listOf(
            RulePackMerchant("早茶", "DELIVERY"),
            RulePackMerchant(
                "晚餐", "DELIVERY", groups = listOf("未选分组"), pickupPoints = listOf("未选地点"),
                channels = listOf(RulePackChannel(ChannelPlatform.MEITUAN, "南门", "午饭")),
            ),
        ))
        fun openFile() = shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
                ) {
                    openFile()
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri))
                }
            }
        }
        val external = mutableStateOf(true)
        val messages = mutableListOf<String>()
        openFile()
        compose.setThemedContent {
            if (external.value) {
                CampusEatsApp(container, openedRulePackUri = uri.toString())
            } else {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                    DataBackupHost(container, onBack = {}, onMessage = { messages.add(it) })
                }
            }
        }
        fun click(label: String) = compose.waitForText(label).performScrollTo().assertIsDisplayed().performClick()
        chooseImport()
        click("早茶")
        click("晚餐")
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        click("取消")
        compose.waitForIdle()
        assertThat(runBlocking { container.backupService.exportFull() }.merchants).isEmpty()
        compose.runOnIdle { external.value = false }
        click("前往制作与导入食单")
        click("导入食单")
        chooseImport()
        compose.waitForText("分组 未选分组").assertExists()
        compose.onNodeWithText("常用取餐点 未选地点").assertExists()
        compose.onNodeWithText("美团 · 南门 · 午饭").assertExists()
        click("晚餐")
        compose.waitForText("确认导入").performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick) { click ->
                click()
                click()
            }
        compose.waitForText("个人备份与恢复")
        val saved = runBlocking { container.backupService.exportFull() }
        assertThat(saved.merchants.map { it.name }).containsExactly("早茶")
        assertThat(saved.groups).isEmpty()
        assertThat(saved.pickupPoints).isEmpty()
        assertThat(saved.channels).isEmpty()
        compose.waitUntil(5_000L) { messages.isNotEmpty() }
        assertThat(messages).hasSize(1)
        assertThat(messages.single()).contains("新增商家 1")
    }

    @Test
    fun sharedContactReviewChecksOnlySelectedRowsCancelLeavesNothingAndSupportsMergeOrSeparate() {
        val container = newContainer()
        val localId = runBlocking {
            val created = container.merchantRepository.createMerchant(MerchantDraft(
                name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                ruleNote = "手动备注",
            )).merchant.id
            com.campuseats.storage.MerchantContactRepository(container.database)
                .save(com.campuseats.storage.MerchantContact(created, wechatId = "wx_owner"))
            created
        }
        val uri = Uri.parse("content://example.test/files/shared-contact.json")
        val pack = RulePack(
            type = com.campuseats.storage.backup.RULE_PACK_TYPE,
            schemaVersion = com.campuseats.storage.backup.RULE_PACK_VERSION,
            updatedAtEpochMillis = 1,
            merchants = listOf(
                RulePackMerchant(
                    "老张轻食（东区）", "DELIVERY", groups = listOf("未提交分组"),
                    ruleNote = "外部备注", pickupPoints = listOf("东门"),
                    contacts = listOf(com.campuseats.storage.backup.RulePackContact("WX_OWNER")),
                ),
                RulePackMerchant(
                    "未选门店", "DELIVERY", groups = listOf("未选分组"),
                    contacts = listOf(com.campuseats.storage.backup.RulePackContact("wx_owner")),
                ),
            ),
            senderAppVersion = AppVersion.current,
            contentVersion = 1,
        )
        fun register() = shadowOf(context.contentResolver).registerInputStream(uri, pack.encode().byteInputStream())
        register()
        val pending = mutableStateOf<String?>(uri.toString())
        val messages = mutableListOf<String>()
        compose.setThemedContent {
            DataBackupHost(
                container, onBack = {}, onMessage = { messages.add(it) },
                openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null },
            )
        }
        chooseImport("shared-contact.json")
        // Round 1: contacts are not checked yet, both show as 新增, raw WeChat ID is never displayed.
        compose.waitForText("老张轻食（东区）").assertIsOn()
        compose.onNodeWithText("未选门店").assertIsOn()
        compose.onNodeWithText("WX_OWNER", substring = true).assertDoesNotExist()
        // Deselect 未选门店, confirm -> Round 2 checks only 老张轻食（东区） against local contacts.
        compose.onNodeWithText("未选门店").performScrollTo().performClick()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForText("联系方式相同").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("未选门店").assertDoesNotExist()
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        // Cancel before confirmation leaves zero added merchants, groups, pickup points, or duplicate contacts.
        compose.onNodeWithText("取消").performScrollTo().performClick()
        compose.waitForText("个人备份与恢复")
        val afterCancel = runBlocking { container.backupService.exportFull() }
        assertThat(afterCancel.merchants.map { it.name }).containsExactly("老张轻食")
        assertThat(afterCancel.groups).isEmpty()
        assertThat(afterCancel.pickupPoints).isEmpty()
        assertThat(afterCancel.merchantContacts).hasSize(1)

        // Re-open, select only 老张轻食（东区）, and choose Merge into 老张轻食.
        register()
        compose.runOnIdle { pending.value = uri.toString() }
        chooseImport("shared-contact.json")
        compose.waitForText("未选门店").performScrollTo().performClick()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForText("合并到 1. 老张轻食").performScrollTo().performClick()
        compose.waitForText("发团规律已填写，保留本机说明").assertExists()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForCondition("合并导入完成") { messages.isNotEmpty() }
        assertThat(messages.single()).contains("新增商家 0、补充 1、跳过 1")
        val afterMerge = runBlocking { container.backupService.exportFull() }
        assertThat(afterMerge.merchants.map { it.id }).containsExactly(localId)
        assertThat(afterMerge.merchants.single().ruleNote).isEqualTo("手动备注")
        assertThat(afterMerge.pickupPoints.map { it.name }).containsExactly("东门")
        assertThat(afterMerge.groups.map { it.name }).containsExactly("未提交分组")
        assertThat(afterMerge.merchantContacts).hasSize(1)
    }

    @Test
    fun personalBackupShareIsRoutedToRestoreEntryNotTemplateImport() {
        val uri = Uri.parse("content://example.test/files/backup.json")
        val container = newContainer()
        shadowOf(context.contentResolver).registerInputStream(
            uri,
            """{"schemaVersion":2,"mode":"FULL","exportedAtEpochMillis":1,"merchants":[]}""".byteInputStream(),
        )
        val pending = mutableStateOf<String?>(uri.toString())
        compose.setThemedContent {
            CampusEatsApp(container, openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null })
        }

        // 个人全量备份与清单入口分开：不出现清单增量导入，只引导到备份恢复入口。
        compose.waitForText("这是个人全量备份").assertIsDisplayed()
        compose.onNodeWithText("食单增量导入").assertDoesNotExist()
        compose.onNodeWithText("前往备份恢复").performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()
    }

    @Test
    fun unrecognizedShareOpensInvalidDialogWithoutPreviewOrImport() {
        val uri = Uri.parse("content://example.test/files/garbage.json")
        val container = newContainer()
        shadowOf(context.contentResolver).registerInputStream(uri, "这不是 JSON 文件".byteInputStream())
        val pending = mutableStateOf<String?>(uri.toString())
        compose.setThemedContent {
            CampusEatsApp(container, openedRulePackUri = pending.value, onRulePackUriConsumed = { pending.value = null })
        }

        compose.waitForText("无法识别这份文件").assertIsDisplayed()
        compose.onNodeWithText("确认导入").assertDoesNotExist()
        compose.onNodeWithText("知道了").performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()
    }
}
