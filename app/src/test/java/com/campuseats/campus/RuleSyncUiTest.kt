package com.campuseats.campus

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    fun addedMerchantRemainsLinkedAfterPartialPublication(): Unit = runBlocking {
        suspend fun create(name: String) = container.merchantRepository.createMerchant(
            MerchantDraft(name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val first = create("午饭店")
        val added = create("奶茶店")
        val work = publishWork("午饭和奶茶", listOf(first))
        val original = work.correction("author-1")
        val extra = container.backupService.rulePackCatalog()
            .selectedMerchants(setOf(added), emptyMap(), emptyMap(), emptyMap())
        val outcome = submitPartialRevision(
            container.authorAccount, container.campusListDraftStore, "author-1", "作者甲", work,
            original.copy(merchants = original.merchants + extra),
            PartialSubmissionSelection(addedKeys = setOf(PartialChangeKeys.merchantAdded(added))),
            container.campusRuleSyncService,
        )
        assertThat(outcome).isInstanceOf(PartialSubmitOutcome.Published::class.java)
        container.merchantContactRepository.save(
            com.campuseats.storage.MerchantContact(merchantId = added, wechatId = "tea_shop"),
        )
        container.linkedListSync.onMerchantSaved()
        val live = fakeService.liveWork(work.id).content.merchants
        assertThat(live.first().contacts).isEmpty()
        assertThat(live.last().contacts.single().wechatId).isEqualTo("tea_shop")
    }

    @Test
    fun merchantContactsFollowPublishedListsWithoutCopyingImportedContacts(): Unit = runBlocking {
        val id = container.merchantRepository.createMerchant(
            MerchantDraft(name = "午餐店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val work = publishWork("我的午饭", listOf(id))
        val repo = container.merchantContactRepository
        val mine = com.campuseats.storage.MerchantContact(merchantId = id, wechatId = "lunch_shop")
        repo.save(mine.copy(id = "other", wechatId = "other_shop", sourceLabel = "朋友的食单"))
        repo.save(mine)
        container.linkedListSync.onMerchantSaved()
        fun contacts() = fakeService.liveWork(work.id).content.merchants.single().contacts.map { it.wechatId }
        assertThat(contacts()).containsExactly("lunch_shop")
        repo.save(mine.copy(wechatId = "lunch_shop_new"))
        container.linkedListSync.onMerchantSaved()
        assertThat(contacts()).containsExactly("lunch_shop_new")
        repo.remove(id, mine.id)
        container.linkedListSync.onMerchantSaved()
        assertThat(contacts()).isEmpty()
        assertThat(fakeService.currentVersion(work.id)).isEqualTo(4)
    }

    @Test
    fun oneSaveUpdatesPublishedAndLocalListsWithoutPublishingLocalEdits(): Unit = runBlocking {
        val merchant = MerchantDraft(
            name = "轻食店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
            bookingWindowRules = listOf(lunchRule(660)),
        )
        val id = container.merchantRepository.createMerchant(merchant).merchant.id
        val works = listOf("食单甲", "食单乙").map { publishWork(it, listOf(id)) }
        saveLocalDraft("私人合集", listOf(id))
        container.merchantRepository.updateMerchant(merchant.copy(id = id, name = "新轻食店"))
        container.linkedListSync.onMerchantSaved()
        container.linkedListSync.onMerchantSaved()
        works.forEach {
            assertThat(fakeService.currentVersion(it.id)).isEqualTo(2)
            assertThat(fakeService.liveWork(it.id).content.merchants.single().name).isEqualTo("新轻食店")
        }
        val local = container.campusListDraftStore.list().single()
        assertThat(local.name).isEqualTo("私人合集")
        assertThat(local.merchants.getValue(id).name).isEqualTo("新轻食店")
        assertThat(local.workId).isNull()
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

        compose.waitUntil(10_000) { fakeService.catalogCompleted >= 1 }
        compose.waitForTag("my_food_lists_list")
        compose.onNodeWithTag("my_food_lists_menu_sync").assertDoesNotExist()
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
        compose.waitUntil(10_000) { container.authorAccount.author.value != null }
        compose.onNodeWithTag("my_food_lists_menu_sync").assertDoesNotExist()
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
        container.campusRuleSyncService.recordSubmittedWork("author-1", draft, submitted)
        return submitted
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
                AuthorWork(id, "published", "", 1, content, entries).also {
                    latest[id] = it
                    published[id] = it
                }
            } else {
                val existing = latest.getValue(workId)
                val entries = body["entryIds"]?.jsonArray?.mapIndexed { idx, el ->
                    if (el is JsonPrimitive && el.isString) el.content else "${workId}_new_$idx"
                } ?: existing.entryIds
                check(body["baseVersion"]?.jsonPrimitive?.int == existing.contentVersion)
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
            wire.encodeToJsonElement(result).jsonObject
        }
        else -> error("Unexpected path: $path")
    }
}
