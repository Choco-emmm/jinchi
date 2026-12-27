package com.campuseats.campus

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.ui.settings.rememberRuleSyncFeedback
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RuleSyncUiTest {
    private val compose = createComposeRule()
    @get:Rule val tempFolder = TemporaryFolder()
    @get:Rule val ruleChain: org.junit.rules.TestRule = org.junit.rules.RuleChain
        .outerRule(object : org.junit.rules.ExternalResource() {
            override fun after() {
                if (::container.isInitialized) container.database.close()
                if (::scope.isInitialized) scope.cancel()
            }
        })
        .around(compose)

    private lateinit var scope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var fakeService: UiFakeWorksService
    private lateinit var tokenStore: FakeSecretStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
        val db = TestFixtures.newInMemoryDb(context)
        val prefs = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder("ds"), scope),
            clock,
        )
        fakeService = UiFakeWorksService()
        tokenStore = FakeSecretStore()
        container = AppContainer(
            clock = clock,
            database = db,
            preferencesRepository = prefs,
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = fakeService,
            authorTokenStore = tokenStore,
            campusDraftsDir = tempFolder.newFolder("drafts"),
            campusSyncDir = tempFolder.newFolder("sync"),
        )
        runBlocking {
            container.authorAccount.login("author@example.org", "123456")
        }
    }

    @After
    fun tearDown() {
        // 数据库与协程作用域在 ruleChain 外层关闭，确保 Compose 先释放 Room 流订阅，避免 SQLiteConnectionPool closed 竞态。
    }

    @Test
    fun continuousLocalSavesShowNonBlockingLightHintAndNavigateToCreatorCenter() = runBlocking {
        val merchantId = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "老张轻食",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(lunchRule(11 * 60)),
                channels = emptyList(),
            ),
        ).merchant.id
        publishWork("东区清单", listOf(merchantId))
        publishWork("午餐合集", listOf(merchantId))
        publishWork("全校清单", listOf(merchantId))

        compose.setContent {
            CampusEatsTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                val uiScope = rememberCoroutineScope()
                var openedCreator by remember { mutableStateOf(false) }
                val feedback = rememberRuleSyncFeedback(
                    service = container.campusRuleSyncService,
                    snackbarHostState = snackbarHostState,
                    scope = uiScope,
                    showMessage = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } },
                    onOpenCreatorCenter = { openedCreator = true },
                )
                Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
                    Box(Modifier.fillMaxSize().padding(innerPadding)) {
                        if (openedCreator) {
                            Text("已进入创作中心")
                        } else {
                            Column {
                                Button(onClick = {
                                    uiScope.launch {
                                        val current = container.merchantRepository.getMerchant(merchantId)!!
                                        container.merchantRepository.updateMerchant(
                                            MerchantDraft(
                                                id = merchantId,
                                                name = current.merchant.name,
                                                supplyMode = current.merchant.supplyMode,
                                                notes = "私人备注",
                                                bookingWindowRules = current.merchant.bookingWindowRules,
                                                channels = emptyList(),
                                            ),
                                        )
                                        feedback.onLocalSaved("仅保存私人备注")
                                    }
                                }) { Text("保存私人备注") }
                                Button(onClick = {
                                    uiScope.launch {
                                        container.merchantRepository.updateBookingWindowRules(
                                            merchantId,
                                            listOf(lunchRule(10 * 60 + 30)),
                                        )
                                        feedback.onLocalSaved("已更新常用预订窗口")
                                    }
                                }) { Text("修改截单时间") }
                            }
                        }
                    }
                }
            }
        }

        // Private note save does NOT trigger the affected-list hint.
        compose.onNodeWithText("保存私人备注").performClick()
        compose.waitForNode(hasText("仅保存私人备注"))

        // Shareable booking window save shows light hint with exact work count and 查看 action.
        compose.onNodeWithText("修改截单时间").performClick()
        compose.waitForNode(hasText("已保存，涉及 3 份食单"))
        compose.onNodeWithText("查看").performClick()
        compose.waitForNode(hasText("已进入创作中心"))
    }

    @Test
    fun creatorCenterSelectsTwoOfThreeWorksCutoffTimeStagesBatchSubmitsAndSkipsWithoutRevertingLocal() = runBlocking {
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "老张轻食",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(lunchRule(11 * 60)),
                channels = emptyList(),
            ),
        ).merchant.id
        val source = container.watchSourceRepository.save(m1, "东区一群", WatchSourceType.GROUP_CHAT)
        val w1 = publishWork("东区清单", listOf(m1))
        val w2 = publishWork("午餐合集", listOf(m1))
        val w3 = publishWork("全校清单", listOf(m1))

        // Repeated edits to cutoff (11:00 -> 10:45 -> 10:30) plus block keyword addition.
        container.merchantRepository.updateBookingWindowRules(m1, listOf(lunchRule(10 * 60 + 45)))
        container.merchantRepository.updateBookingWindowRules(m1, listOf(lunchRule(10 * 60 + 30)))
        val updatedWords = container.watchSourceRepository.listForMerchant(m1).single().keywordList
            .addWord(LocalKeywordCategory.BLOCK, "拼单广告")
        container.watchSourceRepository.updateKeywordList(source.id, updatedWords)

        val e1 = w1.entryIds.single()
        val e2 = w2.entryIds.single()
        val e3 = w3.entryIds.single()

        compose.setContent {
            CampusEatsTheme {
                CampusListsHost(
                    container = container,
                    startInCreator = true,
                    onMerchant = {},
                    onUpdate = {},
                    onBack = {},
                    onMessage = {},
                )
            }
        }

        compose.waitForNode(hasText("待同步修改"))
        compose.waitForNode(hasText("原值：每天 · 午餐 09:00 开订 → 11:00 截单 · 取餐 12:00"))
        compose.waitForNode(hasText("当前值：每天 · 午餐 09:00 开订 → 10:30 截单 · 取餐 12:00"))
        // Intermediate 10:45 edit must not appear; only net effective diff shows.
        compose.onNodeWithText("10:45", substring = true).assertDoesNotExist()

        // Pick ONLY BOOKING_WINDOWS on w1 and w2 (leave BLOCK_KEYWORDS and w3 unchecked).
        compose.onNodeWithTag("sync_diff_${w1.id}_${e1}_BOOKING_WINDOWS").performScrollTo().performClick()
        compose.onNodeWithTag("sync_diff_${w2.id}_${e2}_BOOKING_WINDOWS").performScrollTo().performClick()
        compose.onNodeWithTag("sync_stage_drafts").performScrollTo().performClick()

        // Wait for batch submit button to appear; online works are still untouched at v1!
        compose.waitForNode(hasText("批量核对并提交（2）"))
        assertThat(fakeService.currentVersion(w1.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(w2.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(w3.id)).isEqualTo(1)

        // Open batch review dialog and explicitly confirm submission.
        compose.onNodeWithTag("sync_open_batch_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("确认批量提交"))
        compose.onNodeWithTag("batch_confirm_submit").performClick()
        compose.waitUntil(10_000) {
            fakeService.currentVersion(w1.id) == 2 && fakeService.currentVersion(w2.id) == 2
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("确认批量提交").fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        // w1 & w2 updated to v2 with 10:30 cutoff, block keywords untouched; w3 stayed v1 untouched.
        assertThat(fakeService.currentVersion(w1.id)).isEqualTo(2)
        assertThat(fakeService.currentVersion(w2.id)).isEqualTo(2)
        assertThat(fakeService.currentVersion(w3.id)).isEqualTo(1)
        assertThat(fakeService.liveWork(w1.id).content.merchants.single().bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 30)
        assertThat(fakeService.liveWork(w1.id).content.merchants.single().groupTemplates.flatMap { it.block }).isEmpty()
        assertThat(fakeService.liveWork(w3.id).content.merchants.single().bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(11 * 60)

        // Skip w3's cutoff diff -> local merchant still has 10:30!
        compose.onNodeWithTag("sync_diff_${w3.id}_${e3}_BOOKING_WINDOWS").performScrollTo().performClick()
        compose.onNodeWithTag("sync_skip_selected").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("sync_diff_${w3.id}_${e3}_BOOKING_WINDOWS").fetchSemanticsNodes().isEmpty()
        }
        assertThat(
            container.merchantRepository.getMerchant(m1)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay,
        ).isEqualTo(10 * 60 + 30)
    }

    @Test
    fun batchReviewDialogRequiresExplicitContactConfirmationAndRoutesToManualReview(): Unit = runBlocking {
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(name = "早点铺", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val w1 = publishWork("早餐清单", listOf(m1))
        container.merchantContactRepository.save(MerchantContact(merchantId = m1, wechatId = "breakfast_wx"))

        val e1 = w1.entryIds.single()
        compose.setContent {
            CampusEatsTheme {
                CampusListsHost(
                    container = container,
                    startInCreator = true,
                    onMerchant = {},
                    onUpdate = {},
                    onBack = {},
                    onMessage = {},
                )
            }
        }

        compose.waitForNode(hasText("微信号 breakfast_wx", substring = true))
        compose.onNodeWithTag("sync_diff_${w1.id}_${e1}_CONTACTS").performScrollTo().performClick()
        compose.onNodeWithTag("sync_stage_drafts").performScrollTo().performClick()
        compose.waitForNode(hasText("批量核对并提交（1）"))
        compose.onNodeWithTag("sync_open_batch_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("本次提交将进入人工审核"))
        compose.onNode(hasText("微信号 breakfast_wx") and isToggleable()).performScrollTo().performClick()
        compose.onNodeWithTag("batch_confirm_submit").performClick()

        compose.waitUntil(10_000) { fakeService.latestWork(w1.id).status == "pending" }
        compose.waitForIdle()
        // Online release remains v1 while revision waits in pending review with confirmed contact.
        assertThat(fakeService.currentVersion(w1.id)).isEqualTo(1)
        assertThat(fakeService.latestWork(w1.id).status).isEqualTo("pending")
        assertThat(fakeService.latestWork(w1.id).content.merchants.single().contacts)
            .containsExactly(RulePackContact(wechatId = "breakfast_wx"))
    }

    @Test
    fun reenteringCreatorWithRestoredAuthorDoesNotRepeatRestoreOrCatalogOrShowFalseErrors(): Unit = runBlocking {
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        publishWork("广工团餐", listOf(m1))
        saveLocalDraft("广工团餐", listOf(m1))
        val messages = mutableListOf<String>()
        compose.setContent {
            CampusEatsTheme {
                CampusListsHost(
                    container = container,
                    startInCreator = true,
                    onMerchant = {},
                    onUpdate = {},
                    onBack = {},
                    onMessage = { messages += it },
                )
            }
        }

        compose.waitForNode(hasText("本机资料与已提交食单一致，暂无待同步修改。"))
        compose.waitForIdle()
        // 已恢复会话再次进入创作中心：不重复调用 auth/me，也不因临时清空作者状态重发 catalog。
        assertThat(fakeService.authMeCalls).isEqualTo(0)
        assertThat(fakeService.catalogCalls).isEqualTo(1)
        assertThat(messages.filter { it.contains("无法读取待同步修改") }).isEmpty()
        assertThat(compose.onAllNodesWithText("无法检查原食单更新，请检查网络后重试。").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun restoringAuthorDuringCreatorLoadDoesNotCancelCatalogOrLeaveStaleError(): Unit = runBlocking {
        container.authorAccount.logout()
        tokenStore.write("tok-1")
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        saveLocalDraft("广工团餐", listOf(m1))

        val authGate = java.util.concurrent.CountDownLatch(1)
        val catalogGate = java.util.concurrent.CountDownLatch(1)
        fakeService.authGate = authGate
        fakeService.catalogGate = catalogGate
        val messages = mutableListOf<String>()
        compose.setContent {
            CampusEatsTheme {
                CampusListsHost(
                    container = container,
                    startInCreator = true,
                    onMerchant = {},
                    onUpdate = {},
                    onBack = {},
                    onMessage = { messages += it },
                )
            }
        }

        // 访客态先看到本机草稿并发出首个 catalog 请求（阻塞模拟慢网络）。
        compose.waitUntil(5_000) { fakeService.catalogCalls >= 1 }
        authGate.countDown()
        compose.waitForNode(hasText("待同步修改"))
        // 作者恢复完成后，同一个创作中心只保留一次共享的 catalog 请求，不再走双分支重复加载。
        assertThat(fakeService.catalogCalls).isEqualTo(1)
        catalogGate.countDown()
        compose.waitUntil(5_000) { fakeService.catalogCompleted >= 1 }
        compose.waitForIdle()
        assertThat(messages.filter { it.contains("无法读取待同步修改") }).isEmpty()
        assertThat(compose.onAllNodesWithText("无法检查原食单更新，请检查网络后重试。").fetchSemanticsNodes()).isEmpty()
    }

    private suspend fun saveLocalDraft(name: String, merchantIds: List<String>) {
        val catalog = container.backupService.rulePackCatalog()
        val selected = catalog.selectedMerchants(merchantIds.toSet(), emptyMap(), emptyMap(), emptyMap())
        container.campusListDraftStore.save(
            CampusListDraft(
                id = java.util.UUID.randomUUID().toString(),
                name = name,
                author = "作者甲",
                note = "清单说明",
                merchants = selected,
                school = "测试大学",
                campus = "东校区",
            ),
        )
    }

    private suspend fun publishWork(name: String, merchantIds: List<String>): AuthorWork {
        val catalog = container.backupService.rulePackCatalog()
        val selected = catalog.selectedMerchants(merchantIds.toSet(), emptyMap(), emptyMap(), emptyMap())
        val draft = CampusListDraft(
            id = java.util.UUID.randomUUID().toString(),
            name = name,
            author = "作者甲",
            note = "清单说明",
            merchants = selected,
            school = "测试大学",
            campus = "东校区",
            owner = "author-1",
        )
        val submitted = container.authorAccount.submit("author-1", draft, draft.forReview("作者甲"))
        val approved = fakeService.approvePending(submitted.id)
        container.campusRuleSyncService.recordSubmittedWork("author-1", draft, approved)
        return approved
    }

    private fun lunchRule(cutoffMinute: Int) = BookingWindowRule(
        id = "w-lunch",
        slot = CampusMealSlot.LUNCH,
        repeat = BookingRepeat.DAILY,
        openMinuteOfDay = 9 * 60,
        cutoffMinuteOfDay = cutoffMinute,
        pickupMinuteOfDay = 12 * 60,
    )
}

private class UiFakeWorksService : CampusListService {
    private val wire = Json { ignoreUnknownKeys = true }
    private var nextId = 1
    private val latest = linkedMapOf<String, AuthorWork>()
    private val published = linkedMapOf<String, AuthorWork>()
    var authMeCalls = 0
        private set
    var catalogCalls = 0
        private set
    var catalogCompleted = 0
        private set
    var authGate: java.util.concurrent.CountDownLatch? = null
    var catalogGate: java.util.concurrent.CountDownLatch? = null

    fun approvePending(workId: String): AuthorWork {
        val current = latest.getValue(workId)
        val next = current.copy(status = "published", contentVersion = current.contentVersion + 1)
        latest[workId] = next
        published[workId] = next
        return next
    }

    fun currentVersion(workId: String): Int = published.getValue(workId).contentVersion
    fun liveWork(workId: String): AuthorWork = published.getValue(workId)
    fun latestWork(workId: String): AuthorWork = latest.getValue(workId)

    override suspend fun post(path: String, body: JsonObject, token: String?): JsonObject = when (path) {
        "auth/login" -> buildJsonObject {
            put("id", "author-1")
            put("nickname", "作者甲")
            put("token", "tok-1")
        }
        "auth/me" -> {
            authMeCalls++
            authGate?.let { gate -> kotlinx.coroutines.withContext(Dispatchers.IO) { gate.await(5, java.util.concurrent.TimeUnit.SECONDS) } }
            buildJsonObject {
                put("id", "author-1")
                put("nickname", "作者甲")
            }
        }
        "auth/logout" -> buildJsonObject {}
        "catalog" -> {
            catalogCalls++
            catalogGate?.let { gate -> kotlinx.coroutines.withContext(Dispatchers.IO) { gate.await(5, java.util.concurrent.TimeUnit.SECONDS) } }
            catalogCompleted++
            buildJsonObject { put("works", kotlinx.serialization.json.buildJsonArray {}) }
        }
        "works/mine" -> buildJsonObject {
            put("works", wire.encodeToJsonElement(latest.values.toList()))
        }
        "works/contact-restrictions" -> buildJsonObject {}
        "works/feedback" -> buildJsonObject {
            put("feedback", kotlinx.serialization.json.buildJsonArray {})
        }
        "works/submit" -> {
            val content = wire.decodeFromJsonElement(Submission.serializer(), body.getValue("content"))
            val workId = body["id"]?.jsonPrimitive?.content
            val result = if (workId == null) {
                val id = "work-${nextId++}"
                val entries = content.merchants.indices.map { "${id}_e$it" }
                AuthorWork(id, "pending", "", 0, content, entries).also { latest[id] = it }
            } else {
                val existing = latest.getValue(workId)
                val base = published.getValue(workId)
                val entries = body["entryIds"]?.jsonArray?.mapIndexed { idx, el ->
                    if (el is JsonPrimitive && el.isString) el.content else "${workId}_new_$idx"
                } ?: existing.entryIds
                check(body["baseVersion"]?.jsonPrimitive?.int == existing.contentVersion)
                val before = base.entryIds.zip(base.content.merchants).toMap()
                val after = entries.zip(content.merchants).toMap()
                val needsReview = after.any { (k, m) -> m.contacts != before[k]?.contacts.orEmpty() } ||
                    (before.keys + after.keys).count { k -> before[k] != after[k] } >= 10 ||
                    base.content.name != content.name
                if (needsReview) {
                    existing.copy(status = "pending", content = content, entryIds = entries).also { latest[workId] = it }
                } else {
                    existing.copy(
                        status = "published",
                        contentVersion = existing.contentVersion + 1,
                        content = content,
                        entryIds = entries,
                    ).also {
                        latest[workId] = it
                        published[workId] = it
                    }
                }
            }
            wire.encodeToJsonElement(result).jsonObject
        }
        else -> error("Unexpected path: $path")
    }
}
