package com.campuseats.campus

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_TYPE
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.PendingListImport
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.*
import com.campuseats.ui.CampusEatsApp
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class DiscoveryUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = org.junit.rules.RuleChain
        .outerRule(object : org.junit.rules.ExternalResource() {
            override fun after() = closeTrackedExtras()
        })
        .around(uiTestRuleChain(resources, compose, temp))

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val entries = (1..20).map { CatalogMerchant("e$it", "午餐$it") }
    private val work = CatalogWork(
        id = "work-1", school = "大学", campus = "东区", name = "食堂", author = "甲",
        note = "新生常吃", contentVersion = 2, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current, merchants = entries,
    )
    private val otherWork = CatalogWork(
        id = "work-2", school = "学院", campus = "西区", name = "夜宵", author = "乙",
        note = "", contentVersion = 1, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = listOf(CatalogMerchant("o1", "烧烤摊")),
    )

    private val dbs = mutableListOf<com.campuseats.storage.db.CampusEatsDatabase>()
    private val scopes = mutableListOf<CoroutineScope>()

    private fun closeTrackedExtras() {
        scopes.forEach { it.cancel() }
        dbs.forEach { it.close() }
        scopes.clear()
        dbs.clear()
    }

    @org.junit.After
    fun closeExtras() {
        // 由 closeAfterCompose 在 Compose 释放订阅之后执行，避免 Room 连接池提前关闭。
    }

    private fun newContainer(
        service: CampusListService,
        currentVersion: AppVersion = AppVersion.current,
        pendingDir: java.io.File = temp.root.resolve("pending"),
    ): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbs += db
        scopes += scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = pendingDir,
            privateSharesDir = temp.newFolder(),
            currentVersion = currentVersion,
        )
    }

    private fun deliveryFor(target: CatalogWork, ids: List<String>, contacts: Map<String, List<RulePackContact>> = emptyMap()) = CatalogDelivery(
        id = target.id,
        contentVersion = target.contentVersion,
        updated = target.updated,
        entryIds = ids,
        confirmToken = "confirm-${target.id}-${target.contentVersion}-${ids.joinToString("-")}",
        content = Submission(
            school = target.school,
            campus = target.campus,
            name = target.name,
            author = target.author,
            note = target.note,
            merchants = ids.map { id ->
                val name = target.merchants.single { it.id == id }.name
                RulePackMerchant(
                    name = name, supplyMode = "DELIVERY", ruleNote = "公开规则",
                    contacts = contacts[id].orEmpty(),
                )
            },
            schemaVersion = target.schemaVersion,
            senderAppVersion = target.senderAppVersion,
        ),
    )

    private fun openSchoolCampus() {
        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_大学").performClick()
        compose.waitForTag("campus_campus_东区").performClick()
    }

    private fun openGuideCard(id: String) {
        compose.waitForTag("campus_guide_card_$id").performScrollTo().performClick()
    }

    @Test
    fun offlineFavoriteGoesIntoExistingAndNewPrivateLists() {
        val container = newContainer(CampusListService { _, _, _ -> throw IOException("offline") })
        val drafts = container.campusListDraftStore
        val first = runBlocking {
            container.menuItemFavoriteStore.add(
                FavoriteMenuItem(work.id, work.name, "r", "ITEM", "米粉", author = "甲")
            )
            drafts.createPrivate("早餐", 42)
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("catalog_retry")
        fun click(tag: String) {
            compose.waitForTag(tag).performScrollTo().assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        }
        click("home_my_lists")
        click("saved_items")
        click("add_favorite_work-1|r")
        click("target_${first.id}")
        compose.waitForCondition("加入已有食单后关闭面板") {
            compose.onAllNodesWithTag("favorite_create_new").fetchSemanticsNodes().isEmpty()
        }
        click("add_favorite_work-1|r")
        click("favorite_create_new")
        compose.waitForTag("favorite_new_list").performScrollTo().performTextInput("夜宵")
        click("favorite_add_confirm")
        compose.waitForCondition("完成加入") {
            compose.onAllNodesWithTag("favorite_add_confirm").fetchSemanticsNodes().isEmpty()
        }
        click("remove_favorite_work-1|r")
        compose.waitForCondition("移出收藏") {
            compose.onAllNodesWithTag("add_favorite_work-1|r").fetchSemanticsNodes().isEmpty()
        }
        runBlocking {
            val lists = drafts.list()
            assertThat(lists.map { it.name }).containsExactly("早餐", "夜宵")
            lists.forEach { assertThat(it.recommendations.single().name).isEqualTo("米粉") }
            assertThat(container.menuItemFavoriteStore.list()).isEmpty()
        }
    }

    @Test
    fun offlineSavedWorksKeepSummaryAndAllowRemoval() {
        val container = newContainer(CampusListService { _, _, _ -> throw IOException("offline") })
        runBlocking { container.workFavoriteStore.save(work) }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("catalog_retry")
        compose.waitForTag("home_my_lists").performScrollTo().performClick()
        compose.waitForTag("saved_works").performScrollTo().performClick()
        compose.waitForTag("saved_open_${work.id}").assertTextContains("大学 · 甲 · 第2版")
        compose.waitForTag("saved_remove_${work.id}").performScrollTo().performClick()
        compose.waitForCondition("移出收藏") {
            compose.onAllNodesWithTag("saved_open_${work.id}").fetchSemanticsNodes().isEmpty()
        }
        assertThat(runBlocking { container.workFavoriteStore.list() }).isEmpty()
    }

    @Test
    // Robolectric 在 360dp 宽屏幕上测量含 OutlinedTextField 的 AlertDialog 会持续布局不空闲；320dp 宽可稳定覆盖同一流程。
    @Config(qualifiers = "w320dp-h900dp")
    fun anonymousWorkReportShowsRateLimitThenConfirmsReceipt() {
        val requests = mutableListOf<JsonObject>()
        val messages = mutableListOf<String>()
        val container = newContainer(CampusListService { path, body, token ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                "work-reports/submit" -> {
                    assertThat(token).isNull()
                    requests += body
                    if (requests.size == 1) throw CampusServiceError(429, "rate_limited", detail = "举报次数已达上限")
                    buildJsonObject { put("id", "report"); put("status", "pending") }
                }
                else -> error(path)
            }
        })
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = { messages += it })
        }
        openSchoolCampus()
        openGuideCard(work.id)
        compose.waitForTag("work_report_menu").performScrollTo().performClick()
        compose.waitForText("举报违规食单").performClick()
        compose.waitForText("违规图文").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithTag("work_report_note").performTextInput("图".repeat(201))
        compose.onNodeWithText("提交举报").performClick()
        compose.waitForText("举报次数已达上限").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("提交举报").performClick()
        compose.waitForCondition("举报成功") { "已收到举报，管理员会尽快核实" in messages }
        assertThat(requests).hasSize(2)
        assertThat(requests.last().getValue("workId").jsonPrimitive.content).isEqualTo(work.id)
        val installation = requests.first().getValue("installation").jsonPrimitive.content
        assertThat(installation.isNotBlank()).isTrue()
        assertThat(requests.last().getValue("installation").jsonPrimitive.content).isEqualTo(installation)
        assertThat(requests.last().getValue("reasonCode").jsonPrimitive.content).isEqualTo("inappropriate_media")
        assertThat(requests.last().getValue("note").jsonPrimitive.content).isEqualTo("图".repeat(200))
    }

    @Test
    fun saveWholeWorkThenReopenLatestAndRemoveWithoutFollowing() {
        var latest = work
        val container = newContainer(CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(latest))) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error(path)
            }
        })
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        fun click(tag: String) {
            val ready = hasTestTag(tag) and isEnabled()
            compose.waitForNode(ready)
            compose.onNode(ready).performScrollTo().performClick()
        }
        openSchoolCampus()
        openGuideCard(work.id)
        click("campus_rec_flip_open")
        compose.waitForText("今日开团情况未知").assertIsDisplayed()
        click("campus_rec_flip_choose")
        click("campus_rec_flip_close")
        click("campus_rec_flip_open")
        compose.waitForTag("campus_rec_flip_choose").assertIsDisplayed()
        click("campus_rec_flip_close")
        click("save_work")
        compose.waitForTag("unsave_work")
        latest = work.copy(contentVersion = work.contentVersion + 1, name = "新版合集")
        click("campus_detail_back")
        click("home_my_lists")
        click("saved_works")
        click("saved_open_${work.id}")
        compose.waitForText("新版合集")
        assertThat(runBlocking { container.workFavoriteStore.list() }.single().contentVersion)
            .isEqualTo(latest.contentVersion)
        click("unsave_work")
        compose.waitForTag("save_work")
        runBlocking {
            assertThat(container.workFavoriteStore.list()).isEmpty()
            assertThat(container.campusFollowStore.list()).isEmpty()
        }
    }

    @Test
    fun publicShopClipboardSharesOnlyOneEntryAndPreviewDoesNotDeliverContacts() {
        val code = "P" + "a".repeat(22)
        var deliveries = 0
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/public" -> {
                    assertThat(body.keys).containsExactly("id", "contentVersion", "entryId", "installation")
                    assertThat(body.getValue("entryId").jsonPrimitive.content).isEqualTo("e1")
                    buildJsonObject { put("code", code); put("management", "creator-only"); put("created", 100); put("expires", 0) }
                }
                "shares/resolve" -> {
                    assertThat(body.keys).containsExactly("code")
                    assertThat(body.getValue("code").jsonPrimitive.content).isEqualTo(code)
                    buildJsonObject { put("id", work.id); put("contentVersion", 2); put("entryId", "e1") }
                }
                "catalog/select" -> {
                    assertThat(body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }).containsExactly("e1")
                    Json.encodeToJsonElement(deliveryFor(work, listOf("e1"))).jsonObject
                }
                "catalog/deliver" -> { deliveries++; error("unexpected delivery") }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        openSchoolCampus()
        openGuideCard(work.id)
        compose.waitForTag("reader_actions_shop:e1").performScrollTo().performClick()
        compose.waitForTag("share_entry_e1").performScrollTo().performClick()
        compose.waitForTag("copy_public_code").assertIsDisplayed()
        compose.onNodeWithText("导入后仅可获取", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("copy_public_code").performClick()
        compose.waitForCondition("shop code") {
            (container.externalLaunchPort as FakeExternalLaunchPort).clipboardCopies.isNotEmpty()
        }
        val copied = (container.externalLaunchPort as FakeExternalLaunchPort).clipboardCopies.single().text
        assertThat(copied).isEqualTo(shareMessage(code))
        assertThat(runBlocking { container.privateShopStore.list() }.single().management).isEqualTo("creator-only")
        compose.waitForTag("campus_detail_back").performScrollTo().performClick()
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(copied)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForTag("shared_shop_original").assertExists()
        compose.waitForTag("shared_shop_preview").performScrollTo().performClick()
        compose.waitForText("取消").performClick()
        assertThat(deliveries).isEqualTo(0)
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
    }

    @Test
    fun optingInWhileGuideIsVisibleRecognizesOnlyTheCodeWithoutNetwork() {
        val container = newContainer(CampusListService { _, _, _ -> error("No network before opening") })
        val code = "S" + "n".repeat(22)
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("share", shareMessage(code)))
        val snackbar = androidx.compose.material3.SnackbarHostState()
        compose.setThemedContent {
            androidx.compose.foundation.layout.Column {
                com.campuseats.ui.settings.ShareInboxHost(container, true, snackbar) {}
                com.campuseats.ui.settings.ShareClipboardSetting()
            }
        }
        compose.waitForTag("share_clipboard_opt_in").assertIsOff()
        assertThat(container.shareInbox.pending.value).isEmpty()
        compose.onNodeWithTag("share_clipboard_opt_in").performClick()
        compose.waitForText("收到 1 条今吃分享")
        assertThat(container.shareInbox.pending.value).containsExactly(code)
        compose.waitForText("忽略").performClick()
        compose.onNodeWithTag("share_clipboard_opt_in").performClick()
        assertThat(container.shareInbox.pending.value).isEmpty()
    }

    @Test
    fun managePublicForwardCopiesOnlyCodeAndRevokesAfterConfirmation() {
        val code = "P" + "m".repeat(22)
        var revoked = 0
        val service = CampusListService { path, body, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/public" -> buildJsonObject {
                    put("code", code); put("management", "secret"); put("created", 123); put("expires", 0)
                }
                "shares/count" -> {
                    assertThat(body.getValue("management").jsonPrimitive.content).isEqualTo("secret")
                    buildJsonObject { put("importCount", 3) }
                }
                "shares/revoke" -> {
                    assertThat(body.getValue("management").jsonPrimitive.content).isEqualTo("secret")
                    revoked++
                    buildJsonObject { put("revoked", true) }
                }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        runBlocking { service.shareShop(container.privateShopStore, work, entries.first()) }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported",
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("my_shares").performScrollTo().performClick()
        compose.waitForText("查看成功导入设备数").performScrollTo().performClick()
        compose.waitForText("已成功导入 · 3 台设备").assertExists()
        compose.waitForText("复制口令").performScrollTo().performClick()
        assertThat((container.externalLaunchPort as FakeExternalLaunchPort).clipboardCopies.single().text)
            .isEqualTo(code)
        compose.waitForText("海报与二维码").performScrollTo().performClick()
        compose.waitForText("关闭").performScrollTo().performClick()
        compose.waitForText("撤销").performScrollTo().performClick()
        compose.waitForText("取消").performClick()
        assertThat(revoked).isEqualTo(0)
        compose.waitForText("撤销").performScrollTo().performClick()
        compose.waitForText("确认撤销").performClick()
        compose.waitForText("本机还没有创建过分享。")
        assertThat(revoked).isEqualTo(1)
        assertThat(runBlocking { container.privateShopStore.list() }).isEmpty()
    }

    @Test
    fun failedShareResumesFromImportedWithFreshValidationAndNoDelivery() {
        val code = "P" + "r".repeat(22)
        var attempts = 0
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/resolve" -> {
                    if (++attempts == 1) throw java.io.IOException()
                    buildJsonObject { put("id", work.id); put("contentVersion", 2); put("entryId", "e1") }
                }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        container.shareInbox.open(code)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "receive",
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("暂时无法完成，请检查网络后重试。已保留在「已导入 → 待处理分享」，可稍后继续。")
        compose.waitForTag("home_my_lists").performClick()
        compose.waitForTag("my_food_lists_more").performClick()
        compose.waitForTag("my_food_lists_menu_imported").performClick()
        compose.waitForCondition("resume action ready after initial catalog check") {
            compose.onAllNodes(hasTestTag("resume_share") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("resume_share").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForTag("shared_shop_original").assertExists()
        compose.waitForCondition("resumed preview clears pending code") {
            runBlocking { container.pendingShareCodes.entries() }.isEmpty()
        }
        assertThat(attempts).isEqualTo(2)
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
    }

    @Test
    fun futurePublicShareCannotReachImportPreview() {
        val newer = work.copy(senderAppVersion = AppVersion(999, "9.9.9"))
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(newer))) }
                "shares/resolve" -> buildJsonObject { put("id", work.id); put("contentVersion", 2); put("entryId", "e1") }
                else -> error(path)
            }
        }
        val failure = runBlocking { runCatching { service.resolveShop("P" + "r".repeat(22)) }.exceptionOrNull() }
        assertThat((failure as CampusServiceError).status).isEqualTo(426)
    }

    @Test
    fun selectedPublicShopsPreviewOnlyTheCheckedEntry() {
        val code = "M" + "a".repeat(22)
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/selection" -> {
                    assertThat(body.getValue("whole").jsonPrimitive.boolean).isFalse()
                    assertThat(body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }).containsExactly("e1", "e9")
                    buildJsonObject { put("code", code); put("management", "creator-only"); put("created", 100); put("expires", 0) }
                }
                "shares/resolve" -> buildJsonObject {
                    put("id", work.id)
                    put("contentVersion", work.contentVersion)
                    put("whole", false)
                    put("entryIds", Json.encodeToJsonElement(listOf("e1", "e9")))
                }
                "catalog/select" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    assertThat(ids).containsExactly("e9")
                    Json.encodeToJsonElement(deliveryFor(work, ids)).jsonObject
                }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        val text = runBlocking { service.shareSelection(container.privateShopStore, work, setOf("e1", "e9"), false) }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(text)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForText("午餐1").performClick()
        compose.waitForTag("shared_shop_preview").performScrollTo().performClick()
        compose.waitForText("取消").performScrollTo().performClick()
        assertThat(runBlocking { container.database.catalogImportDao().all() }).isEmpty()
    }

    @Test
    fun localShareDoesNotUploadUntilConfirmedAndCanRevoke() {
        val routes = mutableListOf<String>()
        val code = "S" + "a".repeat(22)
        val service = CampusListService { path, body, token ->
            routes += path
            assertThat(token).isNull()
            when (path) {
                "shares/private" -> {
                    assertThat(body.getValue("merchant").jsonObject.keys).doesNotContain("contacts")
                    assertThat(body.getValue("days").jsonPrimitive.int).isEqualTo(7)
                    buildJsonObject {
                        put("code", code)
                        put("management", "b".repeat(43))
                        put("created", 1760000000)
                        put("expires", 1760604800)
                    }
                }
                "shares/revoke" -> buildJsonObject { put("revoked", true) }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        val id = runBlocking {
            container.merchantRepository.createQuickMerchant("面包房", com.campuseats.storage.SupplyMode.ONLINE_BAKERY).merchant.id
        }
        compose.setThemedContent {
            com.campuseats.ui.settings.LocalShopShareButton(container, id, emptyList(), onMessage = {})
        }
        fun open() {
            compose.waitForTag("share_local_shop").performClick()
            compose.waitForText("分享商家").assertExists()
            compose.waitForCondition("loaded local snapshot") {
                compose.onAllNodesWithText("暂时读不到", substring = true).assertCountEquals(0)
                compose.onAllNodesWithText("7 天").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasText("生成并复制") and isEnabled()).fetchSemanticsNodes().size == 1
            }
        }
        open()
        compose.onNodeWithTag("share_postcard").assertExists()
        compose.onNodeWithText("我的版本", substring = true).assertDoesNotExist()
        compose.onNodeWithText("本机资料").assertDoesNotExist()
        compose.onNodeWithText("基本资料").assertDoesNotExist()
        compose.onNodeWithText("仅分享本次内容", substring = true).assertDoesNotExist()
        compose.onNodeWithText("有效期").assertExists()
        compose.onNodeWithText("24 小时").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("0 个渠道", substring = true).assertDoesNotExist()
        compose.onNodeWithText("0 组参考规则", substring = true).assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        compose.waitForCondition("dismissed before reopening") {
            compose.onAllNodesWithText("分享商家").fetchSemanticsNodes().isEmpty()
        }
        assertThat(routes).isEmpty()
        open()
        compose.onNodeWithText("生成并复制").performClick()
        compose.waitForCondition("copied private code") {
            (container.externalLaunchPort as FakeExternalLaunchPort).clipboardCopies.isNotEmpty()
        }
        assertThat((container.externalLaunchPort as FakeExternalLaunchPort).clipboardCopies.single().text)
            .isEqualTo(shareMessage(code))
        compose.waitForCondition("copied and closed") {
            compose.onAllNodesWithText("分享商家").fetchSemanticsNodes().isEmpty()
        }
        open()
        compose.waitForText("撤销分享").performScrollTo().performClick()
        compose.waitForCondition("removed private code") { runBlocking { container.privateShopStore.list() }.isEmpty() }
        assertThat(routes).containsExactly("shares/private", "shares/revoke").inOrder()
    }

    private fun assertNoTransactions(container: AppContainer) = runBlocking {
        assertThat(container.database.groupBuyOrderDao().getAllOrders()).isEmpty()
        assertThat(container.database.mealRecordDao().getAllRecords()).isEmpty()
        assertThat(container.database.pantryItemDao().getAll()).isEmpty()
    }

    @Test
    fun legacyCatalogLinksParallelItemsByStableIdEvenForSameNames() = runBlocking {
        val fixture = work.copy(merchants = listOf(CatalogMerchant("a", "午餐"), CatalogMerchant("b", "午餐")))
        val service = CampusListService { _, _, _ ->
            val old = Json.encodeToJsonElement(fixture).jsonObject.toMutableMap()
            old["items"] = buildJsonArray {
                repeat(2) { addJsonObject { put("name", "午餐"); put("supplyMode", "CAMPUS_GROUP_MEAL") } }
            }
            buildJsonObject { put("works", JsonArray(listOf(JsonObject(old)))) }
        }
        assertThat(service.catalog().single().items.map { it.id }).containsExactly("a", "b").inOrder()
        Unit
    }

    @Test
    fun cutoffDoesNotPreventSavingOnlyTheMerchant() {
        val code = "A" + "z".repeat(22)
        val activity = SharedActivity("早安早餐", com.campuseats.storage.GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            mealDay = 20372, slot = com.campuseats.storage.CampusMealSlot.BREAKFAST, closed = true)
        val preview = ActivityPreview(activity, 1759999000, 1760604800, RULE_PACK_VERSION, AppVersion.current)
        val container = newContainer(CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/preview", "shares/deliver" -> {
                    if (path == "shares/preview") assertThat(body.keys).containsExactly("code")
                    else assertThat(body.keys).containsExactly("code", "withReceipt")
                    Json.encodeToJsonElement(preview).jsonObject
                }
                else -> error(path)
            }
        })
        var opened: String? = null
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = { opened = it }, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(code)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForText("已截单").assertExists()
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
        compose.waitForText("保存商家").performScrollTo().performClick()
        compose.waitForText("查看商家").performScrollTo().performClick()
        assertThat(opened).isEqualTo(runBlocking { container.merchantRepository.observeAllMerchants().first().single().merchant.id })
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first().single().merchant.name }).isEqualTo("早安早餐")
        assertThat(runBlocking { container.groupBuyRepository.getAllActivities() }).isEmpty()
        assertNoTransactions(container)
    }

    @Test
    fun inboxReceiptResolvesOnlySelectedCodeWithoutImporting() {
        val code = "P" + "x".repeat(22)
        val opened = mutableListOf<String>()
        val container = newContainer(CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/resolve" -> {
                    assertThat(body.keys).containsExactly("code")
                    opened += body.getValue("code").jsonPrimitive.content
                    buildJsonObject { put("id", work.id); put("contentVersion", 2); put("entryId", "e1") }
                }
                else -> error(path)
            }
        })
        val other = "S" + "z".repeat(22)
        container.shareInbox.offer(shareCodes("外卖订单" + shareMessage(code) + shareMessage(other)))
        container.shareInbox.open(code)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "receive",
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("shared_shop_original").assertExists()
        assertThat(opened).containsExactly(code)
        assertThat(container.shareInbox.pending.value).containsExactly(other)
        assertThat(runBlocking { container.database.catalogImportDao().all() }).isEmpty()
        assertNoTransactions(container)
    }

    @Test
    fun productShareOnlySendsCheckedItemAndDoesNotSendPersonalData() {
        val code = "I" + "z".repeat(22)
        val container = newContainer(CampusListService { route, body, token ->
            assertThat(route).isEqualTo("shares/private")
            assertThat(token).isNull()
            val item = body.getValue("items").jsonArray.single().jsonObject
            assertThat(item.keys).containsExactly("kind", "name", "merchant")
            assertThat(item.getValue("name").jsonPrimitive.content).isEqualTo("可颂")
            buildJsonObject {
                put("code", code)
                put("management", "s".repeat(43))
                put("created", 1760000000)
                put("expires", 1760604800)
            }
        })
        val choices = listOf("贝果", "可颂").map { SharedFood(FoodShareKind.BAKERY, it, "小麦面包") }
        compose.setThemedContent { com.campuseats.ui.settings.FoodShareButton(container, choices, onMessage = {}) }
        compose.waitForTag("share_food").performClick()
        compose.waitForText("可颂").performScrollTo().performClick()
        compose.waitForTag("share_postcard").assertExists()
        compose.waitForText("本次推荐语（可选）").assertExists()
        compose.waitForCondition("share selection available") {
            compose.onAllNodes(hasText("生成并复制") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForText("生成并复制").performClick()
        val port = container.externalLaunchPort as FakeExternalLaunchPort
        compose.waitForCondition("selected product copied") { port.clipboardCopies.isNotEmpty() }
        assertThat(port.clipboardCopies.single().text).isEqualTo(shareMessage(code))
        assertNoTransactions(container)
    }

    @Test
    fun revokedProductCannotCreateMerchantOrPurchase() {
        val container = newContainer(CampusListService { path, _, _ ->
            assertThat(path).isEqualTo("shares/deliver")
            throw CampusServiceError(410, "share_unavailable")
        })
        val item = SharedFood(FoodShareKind.RETAIL, "燕麦奶", "小卖部")
        val preview = FoodPreview(listOf(item), 1760000000, 1760604800, RULE_PACK_VERSION, AppVersion.current)
        compose.setThemedContent {
            androidx.compose.foundation.layout.Column {
                com.campuseats.ui.settings.FoodPreviewPanel(container, "I" + "x".repeat(22), preview, {}, {})
            }
        }
        compose.waitForText("确认时会新建商家「小卖部」。").assertExists()
        compose.waitForText("新建商家并标记想买").performClick()
        compose.waitForText("分享已到期或撤销。").assertExists()
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
        assertThat(runBlocking { container.database.trackedItemDao().getAll() }).isEmpty()
        assertNoTransactions(container)
    }

    @Test
    fun sharedDishCanBeAddedToTomorrowDinnerWithoutCreatingMerchant() {
        val dish = SharedFood(FoodShareKind.DISH, "泰式打抛饭", canteen = "三饭", floor = "二楼",
            stall = "泰岛蛋", priceCents = 1200, reason = "罗勒很香")
        val preview = FoodPreview(listOf(dish), 1760000000, 1760604800, RULE_PACK_VERSION, AppVersion.current)
        val code = "I" + "x".repeat(22)
        val routes = mutableListOf<String>()
        val container = newContainer(CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/preview", "shares/deliver" -> {
                    routes += path
                    assertThat(body.getValue("code").jsonPrimitive.content).isEqualTo(code)
                    Json.encodeToJsonElement(preview).jsonObject
                }
                else -> error(path)
            }
        })
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(code)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForText("三饭 · 二楼 · 泰岛蛋").assertExists()
        compose.waitForText("加入备选").performScrollTo().performClick()
        compose.waitForTag("dish_alt_cancel").performClick()
        assertThat(routes).containsExactly("shares/preview")
        assertThat(runBlocking { container.preferencesRepository.readDishAlternatives() }).isEmpty()
        compose.waitForText("加入备选").performClick()
        compose.waitForTag("dish_alt_day_1").performClick()
        compose.waitForTag("dish_alt_slot_DINNER").performClick()
        compose.waitForTag("dish_alt_confirm").performClick()
        compose.waitForCondition("saved dinner") {
            runBlocking { container.preferencesRepository.readDishAlternatives().isNotEmpty() }
        }
        val saved = runBlocking { container.preferencesRepository.readDishAlternatives().single() }
        val today = java.time.Instant.ofEpochMilli(container.clock.nowEpochMillis()).atZone(container.clock.zoneId())
            .toLocalDate().toEpochDay()
        assertThat(saved.day).isEqualTo(today + 1)
        assertThat(saved.slot.name).isEqualTo("DINNER")
        assertThat(saved.stall).isEqualTo("泰岛蛋")
        assertThat(saved.referencePriceCents).isEqualTo(1200L)
        assertThat(saved.sourceLabel).doesNotContain("罗勒")
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
        assertNoTransactions(container)
    }

    @Test
    fun sharedStallAndProductsAreIdempotentAndKeepPersonalChoices() = runBlocking {
        val container = newContainer(CampusListService { path, _, _ -> error(path) })
        val stall = SharedFood(FoodShareKind.STALL, "泰岛蛋", school = "广工", campus = "大学城",
            canteen = "三饭", floor = "二楼", stall = "泰岛蛋")
        repeat(2) { container.saveSharedStall(stall) }
        assertThat(container.placeRepository.allPlaces().map { it.name }).containsExactly("三饭", "泰岛蛋")
        assertThat(container.merchantRepository.observeAllMerchants().first()).isEmpty()
        val bagel = SharedFood(FoodShareKind.BAKERY, "贝果", merchant = "面包房", reason = "好吃")
        val retail = SharedFood(FoodShareKind.RETAIL, "牛奶", merchant = "小卖部", priceCents = 500)
        val tracked = container.wantSharedFood(bagel, null, null)
        container.wantSharedFood(retail, null, "3 元")
        container.wantSharedFood(bagel, tracked.merchantId, null)
        assertThat(container.database.trackedItemDao().getAll().size).isEqualTo(2)
        assertThat(container.database.trackedItemDao().getAll().single { it.itemName == "牛奶" }.targetPriceNote).isEqualTo("3 元")
        container.trackedItemRepository.setTag(tracked.id, com.campuseats.storage.TrackedItemTag.AVOID)
        assertThat(runCatching { container.wantSharedFood(bagel, tracked.merchantId, null) }.isFailure).isTrue()
        assertNoTransactions(container)
        Unit
    }

    @Test
    fun batchSenderDoesNotExposeLocalIdentifiersOrManagement() {
        val paths = mutableListOf<String>()
        val service = CampusListService { route, body, token ->
            assertThat(token).isNull()
            paths += route
            val items = body.getValue("entries").jsonArray
            assertThat(items.map { it.jsonObject.getValue("merchant").jsonObject.getValue("name").jsonPrimitive.content })
                .containsExactly("面包甲", "面包乙")
            items.forEach {
                assertThat(it.jsonObject.keys).containsExactly("merchant")
                assertThat(it.jsonObject.getValue("merchant").jsonObject.keys).containsNoneOf("id", "contacts", "groups")
            }
            buildJsonObject {
                put("code", "B" + "w".repeat(22))
                put("management", "s".repeat(43))
                put("created", 1760000000)
                put("expires", 1760604800)
            }
        }
        val container = newContainer(service)
        val ids = runBlocking {
            listOf("面包甲", "面包乙").map {
                container.merchantRepository.createQuickMerchant(it, com.campuseats.storage.SupplyMode.ONLINE_BAKERY).merchant.id
            }
        }
        compose.setThemedContent {
            com.campuseats.ui.settings.BatchShopShareDialog(container, ids, {}, {})
        }
        // The first Room catalog and local share history load on IO before the dialog enables sharing.
        compose.waitForText("面包乙", timeoutMillis = 30_000L).assertExists()
        assertThat(paths).isEmpty()
        compose.waitForText("生成并复制").performClick()
        val port = container.externalLaunchPort as FakeExternalLaunchPort
        compose.waitForCondition("batch copied") { port.clipboardCopies.isNotEmpty() }
        assertThat(paths).containsExactly("shares/private")
        assertThat(port.clipboardCopies.single().text).isEqualTo(shareMessage("B" + "w".repeat(22)))
    }

    @Test
    fun mixedImportRecordsOnlyOriginalSources() = runBlocking {
        val container = newContainer(CampusListService { path, _, _ -> error(path) })
        val origin = ShopOrigin(work.id, "e1", work.name, work.author, 2, work.school, work.campus)
        val source = PrivatePreview(
            created = 1760000000, expires = 1760604800, schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current, entries = listOf(
                SharedEntry(0, RulePackMerchant("甲店", "ONLINE_BAKERY"), origin),
                SharedEntry(1, RulePackMerchant("乙店", "ONLINE_BAKERY")),
            ),
        )
        val ids = setOf("0", "1")
        val initial = container.backupService.previewTemplate(source.pack().encode().encodeToByteArray())
        val checked = container.backupService.reviewTemplate(initial, ids)
        container.commitPrivateShare(source, checked, ids)
        val saved = container.database.catalogImportDao().all().single()
        assertThat(saved.workId).isEqualTo(work.id)
        assertThat(saved.entryId).isEqualTo("e1")
        assertThat(saved.author).isEqualTo(work.author)
        assertThat(saved.snapshot).doesNotContain("乙店")
        assertThat(container.campusFollowStore.list()).isEmpty()
        Unit
    }

    @Test
    fun mixedBatchDeliversOnlySelectedPrivateShopAndRetainsPublicAttributionInPreview() {
        val code = "B" + "a".repeat(22)
        val bakery = RulePackMerchant("小麦面包", "ONLINE_BAKERY")
        val shop = RulePackMerchant("南门食铺", "CAMPUS_GROUP_MEAL")
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/preview", "shares/deliver" -> {
                    val preview = path == "shares/preview"
                    if (!preview) {
                        assertThat(body.getValue("indices").jsonArray.map { it.jsonPrimitive.int }).containsExactly(1)
                        assertThat(body.getValue("versions").jsonArray.map { it.jsonPrimitive.int }).containsExactly(2, 0).inOrder()
                    }
                    val items = if (preview) listOf(
                        SharedEntry(0, shop, ShopOrigin(work.id, "e1", work.name, work.author, 2, work.school, work.campus)),
                        SharedEntry(1, bakery, hasContacts = true),
                    ) else listOf(SharedEntry(1, bakery.copy(contacts = listOf(RulePackContact(wechatId = "bakery123")))))
                    Json.encodeToJsonElement(PrivatePreview(
                        created = 1760000000, expires = 1760604800, schemaVersion = RULE_PACK_VERSION,
                        senderAppVersion = AppVersion.current, confirmToken = if (preview) "check" else "", entries = items,
                    )).jsonObject
                }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(code)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForText("甲 · 食堂 · 第 2 版").assertExists()
        compose.waitForText("南门食铺").performClick()
        compose.waitForText("预览所选 1 家的差异").performScrollTo().performClick()
        compose.waitForText("确认导入").performScrollTo().performClick()
        compose.waitForCondition("mixed import") {
            runBlocking { container.merchantRepository.observeAllMerchants().first() }.isNotEmpty()
        }
        val imported = runBlocking { container.backupService.rulePackCatalog() }.choices.single()
        assertThat(imported.merchant.name).isEqualTo("小麦面包")
        assertThat(imported.availableContacts.single().wechatId).isEqualTo("bakery123")
    }

    @Test
    fun twoInstallationsAgainstLoopbackService() {
        val port = System.getenv("JINCHI_TEST_SERVICE_PORT")?.toIntOrNull()
        org.junit.Assume.assumeTrue("Requires isolated campus_service fixture", port != null && port in 1..65535)
        val url = "http://127.0.0.1:$port/v1"
        val sender = newContainer(HttpCampusListService(url))
        val receiver = newContainer(HttpCampusListService(url))
        assertThat(sender.catalogDeviceId).isNotEqualTo(receiver.catalogDeviceId)
        runBlocking {
            val store = sender.privateShopStore
            val entry = RulePackMerchant("测试面包房", "ONLINE_BAKERY", contacts = listOf(RulePackContact(wechatId = "demo_bakery")))
            val issued = store.create(sender.campusListService, entry, 1)
            val row = store.list().single()
            val code = shareCodes(shareMessage(shareCodes(issued).single())).single()
            val service = receiver.campusListService
            assertThat(receiver.privateShopStore.list()).isEmpty()
            val preview = service.previewPrivate(code)
            assertThat(preview.merchant!!.contacts).isEmpty()
            assertThat(sender.campusListService.shareCount(row)).isEqualTo(0)
            val ids = setOf("0")
            var receipt = ""
            val contacts = service.deliverPrivate(code, preview, ids, receipt = { receipt = it })
            val initial = receiver.backupService.previewTemplate(preview.pack().encode().encodeToByteArray())
            val checked = receiver.backupService.reviewTemplate(initial, ids, deliveredContacts = contacts)
            val summary = receiver.commitPrivateShare(preview, checked, ids)
            assertThat(summary.wroteMerchant).isTrue()
            repeat(2) { receiver.recordShareWrite(receipt) }
            assertThat(sender.campusListService.shareCount(row)).isEqualTo(1)
            val again = service.previewPrivate(code)
            store.revoke(sender.campusListService, row)
            assertThat((runCatching { service.previewPrivate(code) }.exceptionOrNull() as CampusServiceError).status).isEqualTo(410)
            assertThat((runCatching { service.deliverPrivate(code, again, ids) }.exceptionOrNull() as CampusServiceError).status).isEqualTo(410)
            val saved = receiver.backupService.rulePackCatalog().choices.single()
            assertThat(saved.availableContacts.single().wechatId).isEqualTo("demo_bakery")
        }
    }

    @Test
    fun incomingPrivatePreviewSurvivesSlowCatalogStartup() {
        val catalog = kotlinx.coroutines.CompletableDeferred<Unit>()
        val code = "S" + "w".repeat(22)
        var previews = 0
        val container = newContainer(CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> {
                    catalog.await()
                    buildJsonObject { put("works", buildJsonArray {}) }
                }
                "shares/preview" -> {
                    previews++
                    Json.encodeToJsonElement(PrivatePreview(
                        merchant = RulePackMerchant("南门贝果", "ONLINE_BAKERY"),
                        created = 1760000000, expires = 1760604800, schemaVersion = RULE_PACK_VERSION,
                        senderAppVersion = AppVersion.current, confirmToken = "check",
                    )).jsonObject
                }
                else -> error(path)
            }
        })
        container.shareInbox.open(code)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "receive",
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code")
        compose.waitForIdle()
        assertThat(container.shareInbox.opening).isEqualTo(code)
        catalog.complete(Unit)
        compose.waitForText("确认导入").assertExists()
        assertThat(previews).isEqualTo(1)
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
    }

    @Test
    fun privatePreviewCancelThenConfirmDoesNotFollowOrImportPublicWork() {
        val code = "S" + "x".repeat(22)
        var deliveries = 0
        var reports = 0
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "shares/preview", "shares/deliver" -> {
                    assertThat(body.getValue("code").jsonPrimitive.content).isEqualTo(code)
                    val preview = path == "shares/preview"
                    if (!preview) {
                        assertThat(body.getValue("confirmToken").jsonPrimitive.content).isEqualTo("check")
                        deliveries++
                    }
                    val result = Json.encodeToJsonElement(PrivatePreview(
                        merchant = RulePackMerchant("新面包房", "ONLINE_BAKERY",
                            contacts = if (preview) emptyList() else listOf(RulePackContact(wechatId = "bakery123"))),
                        created = 1760000000, expires = 1760604800, schemaVersion = RULE_PACK_VERSION,
                        senderAppVersion = AppVersion.current, hasContacts = preview,
                        confirmToken = if (preview) "check" else "",
                    )).jsonObject
                    if (preview) result else JsonObject(result + ("importReceipt" to JsonPrimitive("delivery-proof")))
                }
                "shares/import" -> {
                    assertThat(body.keys).containsExactly("receipt", "deviceToken")
                    assertThat(body.getValue("receipt").jsonPrimitive.content).isEqualTo("delivery-proof")
                    reports++
                    throw IOException("offline after commit")
                }
                else -> error(path)
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        fun preview() {
            compose.waitForTag("open_shop_code").performScrollTo().performClick()
            compose.waitForTag("shop_code_input").performTextInput(code)
            compose.waitForTag("resolve_shop_code").performClick()
            compose.waitForText("确认导入").assertExists()
            compose.onNodeWithText("bakery123", substring = true).assertDoesNotExist()
        }
        preview()
        compose.onNodeWithText("取消").performScrollTo().performClick()
        assertThat(deliveries).isEqualTo(0)
        assertThat(reports).isEqualTo(0)
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
        preview()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForCondition("private import") {
            runBlocking { container.merchantRepository.observeAllMerchants().first() }.isNotEmpty()
        }
        compose.waitForCondition("post commit acknowledgement") { reports == 1 }
        assertThat(deliveries).isEqualTo(1)
        assertThat(runBlocking { container.database.catalogImportDao().all() }).isEmpty()
        assertThat(runBlocking { container.campusFollowStore.list() }).isEmpty()
        val imported = runBlocking { container.backupService.rulePackCatalog() }.choices.single()
        assertThat(imported.availableContacts.single().wechatId).isEqualTo("bakery123")
    }

    @Test
    fun selectsSchoolLocallySearchesPreviewsCancelsThenImportsThreeOfTwentyIntoImportedTab() {
        val requests = mutableListOf<Pair<String, JsonObject>>()
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            requests += path to body
            when (path) {
                "catalog" -> buildJsonObject {
                    put("works", Json.encodeToJsonElement(listOf(work, otherWork)))
                }
                "catalog/select" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    Json.encodeToJsonElement(deliveryFor(work, ids)).jsonObject
                }
                "catalog/deliver" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    assertThat(body.keys).contains("confirmToken")
                    Json.encodeToJsonElement(deliveryFor(work, ids).copy(confirmToken = "")).jsonObject
                }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                "catalog/import" -> buildJsonObject { put("importCount", 1) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        val messages = mutableListOf<String>()
        val openedMerchants = mutableListOf<String>()
        val hostKey = mutableStateOf(0)
        compose.setThemedContent {
            androidx.compose.runtime.key(hostKey.value) {
                CampusListsHost(
                    container = container,
                    startInCreator = false,
                    onMerchant = { openedMerchants += it },
                    onUpdate = {},
                    onBack = {},
                    onMessage = { messages += it },
                )
            }
        }

        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_大学").assertIsDisplayed()
        compose.waitForTag("campus_school_学院").assertIsDisplayed()
        compose.waitForTag("location_anywhere").performClick()
        compose.waitForCondition("anywhere applied") {
            compose.onAllNodesWithTag("campus_guide_card_work-1").fetchSemanticsNodes().isEmpty()
        }
        compose.waitForTag("campus_discovery_search").performTextInput("午餐17")
        compose.onNodeWithText("夜宵").assertDoesNotExist()
        openSchoolCampus()

        compose.waitForCondition("校区偏好已保存") {
            val saved = runBlocking { container.preferencesRepository.observePreferredCampus().first() }
            saved?.school == "大学" && saved.campus == "东区"
        }
        val saved = runBlocking { container.preferencesRepository.observePreferredCampus().first() }
        assertThat(saved?.school).isEqualTo("大学")
        assertThat(saved?.campus).isEqualTo("东区")

        openGuideCard("work-1")
        compose.waitForTag("reader_pick").performClick()
        listOf("午餐1", "午餐9", "午餐17").forEach { label ->
            compose.onNodeWithText(label).performScrollTo().performClick()
        }
        compose.waitForText("预览差异（3 家）").performScrollTo().performClick()
        compose.waitForText("确认导入").assertIsDisplayed()
        compose.onNodeWithText("取消").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()

        compose.waitForText("预览差异（3 家）").performScrollTo().performClick()
        compose.waitForText("确认导入").performScrollTo().performClick()
        compose.waitForTag("catalog_import_success_guide")
        compose.waitForText("收好 3 家新店啦").assertIsDisplayed()
        compose.onNodeWithTag("catalog_import_skip_later").performClick()
        compose.waitForText("食堂").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("甲 · 大学 东区").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("午餐1 · 第2版").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("午餐9 · 第2版").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("午餐17 · 第2版").performScrollTo().assertIsDisplayed()

        val imported = runBlocking { container.database.catalogImportDao().all() }
        assertThat(imported.map { it.entryId }).containsExactly("e1", "e9", "e17")
        val targetLocalId = imported.single { it.entryId == "e9" }.merchantId
        compose.onNodeWithText("午餐9 · 第2版").performScrollTo().performClick()
        assertThat(openedMerchants).containsExactly(targetLocalId)

        val followed = runBlocking { container.campusFollowStore.get(work.id) }
        assertThat(followed?.scope?.kind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
        assertThat(followed?.scope?.entryIds).containsExactly("e1", "e9", "e17")

        // Reopen without touching prefs: saved school and campus load directly.
        hostKey.value = 1
        compose.waitForText("大学 · 东区").assertIsDisplayed()
        assertThat(compose.onAllNodesWithText("食堂").fetchSemanticsNodes()).isNotEmpty()
        assertThat(requests.filter { it.first == "catalog/select" }).hasSize(2)
        requests.filter { it.first == "catalog/select" }.forEach { (_, body) ->
            assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds")
        }
    }

    @Test
    fun readingLinksChapterAuthorAndExplicitAlternativeWithoutImport() {
        val guide = work.copy(
            authorKey = "public-a", sections = listOf("早饭", "夜宵"),
            items = entries.mapIndexed { index, entry ->
                CatalogEntry(id = entry.id, name = entry.name, section = if (index < 10) "早饭" else "夜宵")
            },
        )
        val sibling = guide.copy(id = "more", name = "第二份")
        val container = newContainer(CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(guide))) }
                "catalog/author" -> buildJsonObject {
                    put("profile", buildJsonObject { put("nickname", "小橘") })
                    put("works", Json.encodeToJsonElement(listOf(guide, sibling)))
                }
                else -> error(path)
            }
        })
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {},
                onUpdate = {}, onBack = {}, onMessage = {})
        }
        fun click(tag: String) = compose.waitForTag(tag).performScrollTo().performClick()
        openSchoolCampus()
        openGuideCard(guide.id)
        compose.waitForText("章节目录").performScrollTo().performClick()
        click("reader_fold_夜宵")
        compose.onNodeWithTag("reader_actions_shop:${entries[10].id}").assertDoesNotExist()
        click("reader_chapter_夜宵")
        compose.waitForTag("reader_actions_shop:${entries[10].id}")
        compose.waitForTag("reader_chapter_return").performScrollTo().performClick()
        click("reader_author")
        click("public_author_work_more")
        compose.waitForText("第二份").assertIsDisplayed()
        click("campus_detail_back")
        click("public_author_back")
        click("campus_rec_flip_open")
        click("reader_add_alternative")
        compose.waitForCondition("显式加入备选") {
            runBlocking { container.preferencesRepository.observeDishAlternatives().first().size == 1 }
        }
        assertThat(runBlocking { container.database.catalogImportDao().all() }).isEmpty()
    }

    @Test
    fun searchExpandsOnlyOnRequestAndReturnsToTheSameQuery() {
        val container = newContainer(CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work, otherWork))) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error(path)
            }
        })
        runBlocking { container.preferencesRepository.setPreferredCampus("大学", "东区") }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("campus_guide_card_work-1")
        compose.waitForTag("campus_discovery_search").performTextInput("烧烤摊")
        compose.waitForText("其他地点有 1 份相关食单").performScrollTo().performClick()
        compose.onNodeWithTag("campus_guide_card_work-2").assertDoesNotExist()
        compose.waitForText(SelectedCampus("学院", "西区").displayName).performScrollTo().performClick()
        compose.waitForTag("discovery_mode_MERCHANTS").performClick()
        compose.waitForText("烧烤摊 · 《夜宵》").performScrollTo().performClick()
        compose.waitForTag("campus_detail_back").performScrollTo().performClick()
        compose.waitForTag("campus_discovery_search").assertTextContains("烧烤摊")
        compose.waitForText("烧烤摊 · 《夜宵》").assertExists()
        assertThat(runBlocking { container.preferencesRepository.observePreferredCampus().first() })
            .isEqualTo(SelectedCampus("学院", "西区"))
    }

    @Test
    fun browsingAnotherCampusPersistsAfterSearchAndDetail() {
        val container = newContainer(CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work, otherWork))) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error(path)
            }
        })
        runBlocking { container.preferencesRepository.setPreferredCampus("大学", "东区") }
        val instance = mutableStateOf(0)
        compose.setThemedContent {
            androidx.compose.runtime.key(instance.value) {
                CampusListsHost(container = container, startInCreator = false,
                    onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
            }
        }
        compose.waitForTag("campus_guide_card_work-1")
        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("location_anywhere").performClick()
        compose.waitForCondition("anywhere applied") {
            compose.onAllNodesWithTag("campus_guide_card_work-1").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("campus_guide_card_work-1").assertDoesNotExist()
        compose.onNodeWithTag("campus_guide_card_work-2").assertDoesNotExist()
        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_学院").performClick()
        compose.waitForTag("campus_campus_西区").performClick()
        compose.onNodeWithTag("campus_discovery_search").performTextInput("夜宵")
        openGuideCard("work-2")
        compose.waitForTag("campus_detail_back").performClick()
        compose.waitForTag("campus_guide_card_work-2")
        instance.value++
        compose.waitForTag("campus_guide_card_work-2")
        compose.onNodeWithTag("campus_guide_card_work-1").assertDoesNotExist()
        assertThat(runBlocking { container.preferencesRepository.observePreferredCampus().first() })
            .isEqualTo(SelectedCampus("学院", "西区"))
    }

    @Test
    fun emptySearchResultShowsSearchFallbackAndBackReturnsToDirectory() {
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work, otherWork))) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_学院").performClick()
        compose.waitForTag("campus_campus_西区").performClick()
        compose.onNodeWithTag("campus_discovery_search").performTextInput("不存在的清单")
        compose.waitForText("没有找到匹配的食单，换个词试试，或看看其他地区。").assertIsDisplayed()
        // 搜索无结果只给搜索类提示，不引导换词，也不出现网络/未连接误报。
        assertThat(compose.onAllNodesWithText("没找到相关内容，换个词试试。").fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithText("食堂").assertDoesNotExist()
        compose.onNodeWithText("夜宵").assertDoesNotExist()

        // Clear search, open a guide detail, then back returns to the source directory.
        compose.onNodeWithTag("campus_discovery_search").performTextClearance()
        compose.waitForText("夜宵").performScrollTo().performClick()
        compose.waitForText("烧烤摊").assertIsDisplayed()
        compose.onNodeWithTag("campus_detail_back").performScrollTo().performClick()
        compose.waitForText("夜宵").assertIsDisplayed()
        compose.onNodeWithText("烧烤摊").assertDoesNotExist()
    }

    @Test
    fun emptyCatalogShowsEmptyStateWithoutNetworkOrSearchCopy() {
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(emptyList<CatalogWork>())) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        // 200 且 works=[]：目录为空，走空态，不出现未连接/检查网络/换个词等误报文案。
        compose.waitForText("还没有已发布的食单。").assertIsDisplayed()
        compose.onNodeWithTag("campus_discovery_search").assertExists()
        assertThat(compose.onAllNodesWithText("检查网络").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("没连接").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("换个词").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun catalogFailureThenRetrySuccessLoadsEmptyCatalog() {
        var catalogCalls = 0
        var online = false
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> {
                    catalogCalls++
                    if (!online) throw IOException("offline")
                    buildJsonObject { put("works", Json.encodeToJsonElement(emptyList<CatalogWork>())) }
                }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        // 第一次请求失败：显示连接失败与重试入口，而不是空目录文案。
        compose.waitForTag("catalog_retry").assertIsDisplayed()
        assertThat(compose.onAllNodesWithText("还没有已发布的食单。").fetchSemanticsNodes()).isEmpty()

        online = true
        compose.onNodeWithTag("catalog_retry").performClick()

        // 重试成功且 200 works=[]：切到空目录态，失败文案与重试按钮消失。
        compose.waitForText("还没有已发布的食单。").assertIsDisplayed()
        compose.onNodeWithTag("catalog_retry").assertDoesNotExist()
        assertThat(catalogCalls).isEqualTo(2)
    }

    @Test
    fun olderReceiverRetainsPinnedRevisionAfterUpgradeResumesSameVersionAndRefusesStale() {
        val pendingDir = temp.root.resolve("shared-pending")
        val newerSender = AppVersion(999, "9.9.9")
        var published = work.copy(senderAppVersion = newerSender)
        val unsupported = otherWork.copy(
            id = "work-future", school = "大学", campus = "东区", name = "新版格式",
            schemaVersion = RULE_PACK_VERSION + 1,
        )
        var selectCalls = 0
        val service = CampusListService { path, body, _ ->
            when (path) {
                "catalog" -> buildJsonObject {
                    put("works", Json.encodeToJsonElement(listOf(published, unsupported)))
                }
                "catalog/select" -> {
                    selectCalls++
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    Json.encodeToJsonElement(deliveryFor(published, ids)).jsonObject
                }
                "catalog/deliver" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    assertThat(body.keys).contains("confirmToken")
                    Json.encodeToJsonElement(deliveryFor(published, ids).copy(confirmToken = "")).jsonObject
                }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> error("unexpected path $path")
            }
        }
        val activeContainer = mutableStateOf(newContainer(service, AppVersion(1, "1.0"), pendingDir))
        var updateOpened = 0
        compose.setThemedContent {
            androidx.compose.runtime.key(activeContainer.value) {
                CampusListsHost(
                    container = activeContainer.value,
                    startInCreator = false,
                    onMerchant = {},
                    onUpdate = { updateOpened++ },
                    onBack = {},
                    onMessage = {},
                )
            }
        }

        openSchoolCampus()

        // Unsupported format version is rejected with clear message and zero select calls.
        openGuideCard("work-future")
        compose.waitForTag("reader_pick").performClick()
        compose.onNodeWithText("烧烤摊").performScrollTo().performClick()
        compose.onNodeWithText("预览差异（1 家）").performScrollTo().performClick()
        compose.waitForText("暂不支持此规则包格式，请更新今吃后重试").assertIsDisplayed()
        assertThat(selectCalls).isEqualTo(0)
        compose.onNodeWithTag("campus_detail_back").performScrollTo().performClick()

        // Higher sender app version triggers upgrade dialog and retains pinned revision.
        openGuideCard("work-1")
        compose.waitForTag("reader_pick").performClick()
        listOf("午餐1", "午餐9", "午餐17").forEach { label ->
            compose.onNodeWithText(label).performScrollTo().performClick()
        }
        compose.waitForText("预览差异（3 家）").performScrollTo().performClick()
        compose.waitForText("导入食单需要升级").assertIsDisplayed()
        compose.onNodeWithText("v9.9.9", substring = true).assertIsDisplayed()
        compose.onNodeWithText("v1.0", substring = true).assertIsDisplayed()
        compose.onNodeWithText("前往更新").performClick()
        assertThat(updateOpened).isEqualTo(1)
        assertThat(runBlocking { activeContainer.value.backupService.exportFull().merchants }).isEmpty()

        // Upgrade app, but server moved to v3: pinned v2 must fail with stale error, never substitute v3.
        published = published.copy(contentVersion = 3)
        val upgraded = newContainer(service, newerSender, pendingDir)
        activeContainer.value = upgraded
        val selectCallsBeforeStale = selectCalls
        compose.waitForText("继续导入 食堂 · 第2版").performScrollTo().performClick()
        compose.waitForText("原版次已失效或下架，请刷新目录后重新选择。").assertIsDisplayed()
        assertThat(selectCalls).isEqualTo(selectCallsBeforeStale)
        assertThat(runBlocking { upgraded.backupService.exportFull().merchants }).isEmpty()

        // When exact v2 revision is available again, resuming opens preview before writing.
        published = published.copy(contentVersion = 2)
        compose.onNodeWithText("继续导入 食堂 · 第2版").performScrollTo().performClick()
        compose.waitForText("确认导入").assertIsDisplayed()
        assertThat(runBlocking { upgraded.backupService.exportFull().merchants }).isEmpty()
        compose.onNodeWithText("确认导入").performScrollTo().performClick()
        compose.waitForTag("catalog_import_success_guide")
        compose.onNodeWithTag("catalog_import_skip_later").performClick()
        compose.waitForText("午餐17 · 第2版").performScrollTo().assertIsDisplayed()
        assertThat(runBlocking { upgraded.pendingListImports.entries() }).isEmpty()
    }

    @Test
    fun sharedOpinionsPrioritizeOneAuthorAndFollowOnlyTheirDish() {
        val code = "R" + "r".repeat(22)
        val dish = RecommendedDish("打抛饭", reason = "甲推荐")
        val first = work.copy(
            merchants = listOf(CatalogMerchant("e1", "泰岛蛋")),
            items = listOf(CatalogEntry("e1", "泰岛蛋", placeId = "shared-site", recommendedDish = dish)),
        )
        val second = first.copy(id = "w2", author = "乙", items = listOf(
            first.items.single().copy(recommendedDish = dish.copy(reason = "乙推荐")),
        ))
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(second, first))) }
                "shares/opinions" -> {
                    assertThat(body.getValue("id").jsonPrimitive.content).isEqualTo(first.id)
                    assertThat(body.getValue("focus").jsonPrimitive.boolean).isTrue()
                    buildJsonObject { put("code", code); put("management", "creator-only"); put("created", 100); put("expires", 0) }
                }
                "shares/resolve" -> Json.encodeToJsonElement(OpinionPreview(
                    true, true, "打抛饭", first.school, first.campus,
                    listOf(OpinionRef(first.id, "e1", 2, true), OpinionRef(second.id, "e1", 2, false)),
                )).jsonObject
                "catalog/select" -> {
                    assertThat(body.getValue("id").jsonPrimitive.content).isEqualTo(first.id)
                    val delivery = deliveryFor(first, listOf("e1"))
                    Json.encodeToJsonElement(delivery.copy(content = delivery.content.copy(merchants = listOf(
                        delivery.content.merchants.single().copy(recommendedDish = dish),
                    )))).jsonObject
                }
                else -> error(path)
            }
        }
        val rec = aggregateCatalog(listOf(first)).dishes.single().recommenders.single()
        val container = newContainer(service)
        val text = runBlocking { service.shareOpinions(container.privateShopStore, rec, true, true) }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("open_shop_code").performScrollTo().performClick()
        compose.waitForTag("shop_code_input").performTextInput(text)
        compose.waitForTag("resolve_shop_code").performClick()
        compose.waitForText("分享者指定的作者").assertExists()
        compose.onNodeWithText("乙推荐", substring = true).assertExists()
        compose.onAllNodesWithText("关注这道菜")[0].performScrollTo().performClick()
        compose.waitForCondition("followed dish only") {
            runBlocking { container.campusFollowStore.list().isNotEmpty() }
        }
        val followed = runBlocking { container.campusFollowStore.list().single() }
        assertThat(followed.workId).isEqualTo(first.id)
        assertThat(followed.scope.kind).isEqualTo(FollowScopeKind.SELECTED_DISHES)
        assertThat(followed.scope.dishes.single().dishName).isEqualTo("打抛饭")
        assertThat(runBlocking { container.database.catalogImportDao().all() }).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
    }

    @Test
    fun aggregationModesShowAggregatedMerchantAndDishCardsWithoutContacts() {
        fun entry(id: String, name: String, ruleNote: String, dish: RecommendedDish) = CatalogEntry(
            id = id, name = name, placeId = "shared-site", ruleNote = ruleNote, recommendedDish = dish,
        )
        fun aggWork(id: String, author: String, entries: List<CatalogEntry>) = CatalogWork(
            id = id, school = "大学", campus = "东区", name = author + "合集", author = author,
            note = "", contentVersion = 1, updated = 1_760_000_000L,
            schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
            merchants = entries.map { CatalogMerchant(it.id, it.name) }, items = entries,
        )
        val w1 = aggWork("w1", "甲", listOf(entry("e1", "泰岛蛋", "锅气足",
            RecommendedDish(name = "打抛饭", price = "12 元", location = "二楼", reason = "香辣下饭"))))
        val w2 = aggWork("w2", "乙", listOf(entry("e2", "泰岛蛋", "份量足",
            RecommendedDish(name = "打抛饭", price = "12 元", location = "二楼", reason = "价格划算"))))
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(w1, w2))) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_大学").performClick()
        compose.waitForTag("campus_campus_东区").performClick()

        compose.waitForTag("discovery_mode_MERCHANTS").performScrollTo().performClick()
        compose.waitForText("泰岛蛋").assertIsDisplayed()
        compose.waitForText("2 位同学推荐").assertIsDisplayed()
        compose.onNodeWithText("锅气足", substring = true).assertIsDisplayed()
        compose.onNodeWithText("份量足", substring = true).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("分享泰岛蛋").assertCountEquals(1)
        compose.onNodeWithContentDescription("分享泰岛蛋").performClick()
        compose.waitForText("优先展示乙 · 乙合集").performClick()
        compose.waitForText("分享乙的推荐").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()

        compose.onNodeWithTag("discovery_mode_DISHES").performClick()
        compose.waitForText("打抛饭").assertIsDisplayed()
        compose.onNodeWithText("香辣下饭", substring = true).assertIsDisplayed()
        compose.onNodeWithText("价格划算", substring = true).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("分享打抛饭").assertCountEquals(1)
    }

    @Test
    fun offlineOnboardingCanBeSkippedAndContinuedLaterFromMerchantsTab() {
        var offline = true
        val service = CampusListService { path, _, _ ->
            if (offline) throw IOException("offline")
            check(path == "catalog")
            buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
        }
        val container = newContainer(service)
        compose.setContent {
            CampusEatsApp(container = container)
        }

        compose.waitForTag("meal_planning_onboarding_setup").performClick()
        repeat(5) { compose.waitForTag("onboarding_next").performClick() }
        compose.waitForTag("onboarding_campus_lists").performScrollTo().performClick()
        compose.waitForText("无法完成操作，请检查网络或存储空间后重试。可先返回，稍后从商家页继续。").assertIsDisplayed()
        compose.onNodeWithTag("campus_lists_back").performClick()

        compose.waitForTag("onboarding_campus_lists").assertIsDisplayed()
        compose.waitForTag("onboarding_back").performClick()
        compose.waitForTag("onboarding_next").performClick()
        compose.waitForTag("onboarding_campus_lists").assertIsDisplayed()
        compose.waitForTag("meal_planning_onboarding_skip").performClick()
        compose.waitForCondition("onboarding dismissed") {
            compose.onAllNodesWithTag("meal_planning_onboarding").fetchSemanticsNodes().isEmpty()
        }

        offline = false
        compose.onNodeWithTag("tab_MERCHANTS").performClick()
        compose.waitForTag("merchant_open_places").performClick()
        compose.waitForTag("place_list_title").assertTextEquals("场所")
        compose.waitForTag("place_list_title").assertIsSelected()
        compose.waitForTag("tab_MERCHANTS").assertIsDisplayed()
        compose.waitForTag("merchant_primary").performClick()
        compose.waitForTag("merchant_search_input").assertIsDisplayed()
    }

    @Test
    fun authorCanEditOwnListFromDetailAndCreatorTopWhileOtherListHasNoEditEntry() {
        val liveSubmission = deliveryFor(work, entries.map { it.id }).content
        val live = AuthorWork("work-1", "published", "", work.contentVersion, liveSubmission, entries.map { it.id })
        val service = CampusListService { path, body, token ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "甲")
                    put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(live))) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("restrictions", JsonArray(emptyList()))
                    put("emailNotifications", true)
                }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work, otherWork))) }
                "catalog/select" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    Json.encodeToJsonElement(deliveryFor(work, ids)).jsonObject
                }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        runBlocking { container.authorAccount.login("a@example.org", "123456") }
        compose.setThemedContent {
            CampusListsHost(
                container = container,
                startInCreator = false,
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = {},
            )
        }

        compose.waitForTag("food_home_location").assertIsDisplayed().performClick()
        compose.waitForTag("campus_school_学院").performClick()
        compose.waitForTag("campus_campus_西区").performClick()
        openGuideCard("work-2")
        compose.waitForText("夜宵").assertIsDisplayed()
        compose.onNodeWithText("编辑我的食单").assertDoesNotExist()
        compose.onNodeWithTag("campus_detail_back").performClick()

        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("location_anywhere").performClick()
        compose.waitForCondition("anywhere applied") {
            compose.onAllNodesWithTag("campus_guide_card_work-1").fetchSemanticsNodes().isEmpty()
        }
        openSchoolCampus()
        openGuideCard("work-1")
        compose.waitForTag("campus_detail_edit_own_work").assertIsDisplayed().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()

        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForTag("my_food_list_item_work:work-1").assertIsDisplayed()
        compose.onNodeWithText("食堂").assertIsDisplayed()
        compose.onNodeWithTag("my_food_list_item_work:work-1").performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
    }

    @Test
    fun retainedLocalTemplateResumesFromDiscoverListsCancelsThenCommitsWithoutDuplicate() {
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(emptyList<CatalogWork>())) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1,
            merchants = listOf(RulePackMerchant("午餐档", "DELIVERY")),
            senderAppVersion = AppVersion.current,
            contentVersion = 1,
        )
        runBlocking {
            container.pendingListImports.retain(
                PendingListImport("rules.json", AppVersion.current),
                pack.encode().toByteArray(),
            )
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        // 保留的本地规则包文件在「我的清单」承接：先进入差异预览，取消不写入，条目仍保留。
        compose.waitForText("继续导入 rules.json").performClick()
        compose.waitForText("确认导入").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()
        assertThat(runBlocking { container.pendingListImports.entries() }).hasSize(1)

        // 重新进入预览并确认：只提交一次，导入后待处理条目清除，不产生重复商家。
        compose.waitForText("继续导入 rules.json").performClick()
        compose.waitForText("确认导入").performClick()
        compose.waitForCondition("本地规则包已合并到商家") {
            runBlocking { container.backupService.exportFull().merchants }.singleOrNull()?.name == "午餐档"
        }
        assertThat(runBlocking { container.backupService.exportFull().merchants }).hasSize(1)
        assertThat(runBlocking { container.pendingListImports.entries() }).isEmpty()
    }
}
