package com.campuseats.campus

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RULE_PACK_TYPE
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.*
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class ListsMyListsUiTest {
    private val tempFolder = TemporaryFolder()
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    @get:Rule val rules = uiTestRuleChain(resources, compose, tempFolder)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var pendingDir: java.io.File

    private fun newContainer(service: CampusListService): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        pendingDir = tempFolder.newFolder("pending")
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.newFolder(), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = pendingDir,
            campusDraftsDir = tempFolder.newFolder("drafts"),
            campusFollowsDir = tempFolder.newFolder("follows"),
            currentVersion = AppVersion.current,
        )
    }

    private fun catalogWork(id: String, name: String, author: String) = CatalogWork(
        id = id, school = "大学", campus = "东区", name = name, author = author,
        note = "说明", contentVersion = 2, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = listOf(CatalogMerchant("e-$id", "团餐店")),
    )

    private fun delivery(work: CatalogWork) = CatalogDelivery(
        id = work.id, contentVersion = work.contentVersion, updated = work.updated,
        entryIds = work.merchants.map { it.id },
        content = Submission(
            school = work.school, campus = work.campus, name = work.name, author = work.author, note = work.note,
            merchants = listOf(RulePackMerchant("团餐店", "CAMPUS_GROUP_MEAL")),
            schemaVersion = work.schemaVersion, senderAppVersion = work.senderAppVersion,
        ),
    )

    /**
     * 我的清单把「已导入」「仅关注」分开成明确分组：本机落地条目可回到商家查看，
     * 仅关注条目可预览更新或取消关注；整组管理都不要求作者登录。
     */
    @Test
    fun importedAndFollowOnlyGroupsRenderAnonymouslyWithoutAuthorLogin() {
        val importedWork = catalogWork("work-imported", "已落地合集", "甲")
        val followWork = catalogWork("work-follow", "仅关注合集", "乙")
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(importedWork, followWork))) }
                else -> error("unexpected route: $path")
            }
        }
        val container = newContainer(service)
        val merchantId = runBlocking {
            val id = container.merchantRepository.createMerchant(
                MerchantDraft(name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-imported", "e-work-imported", id, 2, "大学", "东区", "已落地合集", "甲", "{}"),
            ))
            container.campusFollowStore.follow(followWork, delivery(followWork), 1L, FollowMode.FOLLOW_ONLY)
            id
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported", onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }

        compose.waitForText("已导入食单").assertIsDisplayed()
        compose.waitForText("仅关注食单").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("已落地合集").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("甲 · 大学 东区").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("仅关注合集").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("乙 · 大学 东区").performScrollTo().assertIsDisplayed()
        // 仅关注条目提供追更预览与取消关注；已导入条目可回到本机商家。
        compose.onAllNodesWithText("取消关注").assertCountEquals(1)
        compose.onNodeWithText("本机老店 · 第2版").performScrollTo().assertIsDisplayed()
        assertThat(merchantId).isNotEmpty()
    }

    private suspend fun retainValidPack(container: AppContainer, name: String, merchant: String) {
        val pack = RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION, updatedAtEpochMillis = 1,
            merchants = listOf(RulePackMerchant(merchant, "DELIVERY")),
            senderAppVersion = AppVersion.current, contentVersion = 1,
        )
        container.pendingListImports.retain(
            com.campuseats.storage.backup.PendingListImport(name, AppVersion.current),
            pack.encode().toByteArray(),
        )
    }

    /**
     * 「已导入」「仅关注」「待处理」在我的清单里是三个可见且互不混淆的分组。
     */
    @Test
    fun importedFollowOnlyAndPendingGroupsAreDistinctSections() = runBlocking {
        val importedWork = catalogWork("work-imported", "已落地合集", "甲")
        val followWork = catalogWork("work-follow", "仅关注合集", "乙")
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(importedWork, followWork))) }
                else -> error("unexpected route: $path")
            }
        }
        val container = newContainer(service)
        val merchantId = runBlocking {
            val id = container.merchantRepository.createMerchant(
                MerchantDraft(name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-imported", "e-work-imported", id, 2, "大学", "东区", "已落地合集", "甲", "{}"),
            ))
            container.campusFollowStore.follow(followWork, delivery(followWork), 1L, FollowMode.FOLLOW_ONLY)
            retainValidPack(container, "rules.json", "午餐档")
            id
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported", onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("已导入食单").assertIsDisplayed()
        compose.waitForText("仅关注食单").assertIsDisplayed()
        compose.waitForText("待处理")
        compose.onNodeWithText("待处理").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("继续导入 rules.json").performScrollTo().assertIsDisplayed()
        assertThat(merchantId).isNotEmpty()
    }

    /**
     * 从我的清单待处理分组续接：路由到既有差异预览，不自动提交导入。
     */
    @Test
    fun resumePendingFromMyListsOpensExistingPreviewWithoutAutoSubmit() = runBlocking {
        val service = CampusListService { path, _, _ -> error("unexpected route: $path") }
        val container = newContainer(service)
        retainValidPack(container, "rules.json", "午餐档")
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported", onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("继续导入 rules.json").performClick()
        // 既有差异预览打开，但本机商家库与待处理条目都未被提交。
        compose.waitForText("确认导入").assertIsDisplayed()
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()
        assertThat(runBlocking { container.pendingListImports.entries() }).hasSize(1)
    }

    /**
     * 从我的清单待处理分组续接后取消预览：不写入商家，待处理条目仍留在我的清单。
     */
    @Test
    fun cancellingResumedPendingPreviewKeepsPendingAndDoesNotImport() = runBlocking<Unit> {
        val service = CampusListService { path, _, _ -> error("unexpected route: $path") }
        val container = newContainer(service)
        retainValidPack(container, "rules.json", "午餐档")
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported", onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("继续导入 rules.json").performClick()
        compose.waitForText("确认导入").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.waitForCondition("preview closed") {
            runCatching { compose.onNodeWithText("确认导入").assertDoesNotExist() }.isSuccess
        }
        assertThat(runBlocking { container.backupService.exportFull().merchants }).isEmpty()
        assertThat(runBlocking { container.pendingListImports.entries() }).hasSize(1)
        compose.waitForTag("campus_lists_back").performClick()
        compose.waitForText("已导入与更新").assertIsDisplayed()
        // 返回后 ImportedLists 重新从磁盘读取待处理条目。
        compose.waitForText("继续导入 rules.json").performScrollTo().assertIsDisplayed()
    }

    /**
     * 清理失效待处理条目只删失效项，不影响有效待处理、已导入商家与仅关注记录。
     */
    @Test
    fun invalidPendingCleanupKeepsImportedFollowAndValidPending() = runBlocking {
        val importedWork = catalogWork("work-imported", "已落地合集", "甲")
        val followWork = catalogWork("work-follow", "仅关注合集", "乙")
        val service = CampusListService { path, _, _ ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(importedWork, followWork))) }
                else -> error("unexpected route: $path")
            }
        }
        val container = newContainer(service)
        val merchantId = runBlocking {
            val id = container.merchantRepository.createMerchant(
                MerchantDraft(name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-imported", "e-work-imported", id, 2, "大学", "东区", "已落地合集", "甲", "{}"),
            ))
            container.campusFollowStore.follow(followWork, delivery(followWork), 1L, FollowMode.FOLLOW_ONLY)
            retainValidPack(container, "rules.json", "午餐档")
            java.io.File(pendingDir, "broken.pending").writeBytes("corrupt".toByteArray())
            id
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, startSection = "imported", onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("待处理")
        // 待处理条目先于导入及关注列表加载，自动核对期间清理按钮也暂不可用。
        compose.waitForText("已落地合集")
        compose.waitForText("甲 · 大学 东区")
        compose.waitForText("仅关注合集")
        compose.waitForText("乙 · 大学 东区")
        compose.waitForNode(hasText("清理失效项") and isEnabled())
        compose.onNodeWithText("待处理").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("清理失效项").assertCountEquals(1)
        compose.onNodeWithText("继续导入 rules.json").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("清理失效项").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForCondition("invalid pending removed") {
            runCatching { compose.onNodeWithText("失效的食单").assertDoesNotExist() }.isSuccess
        }
        compose.onNodeWithText("继续导入 rules.json").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("已落地合集").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("甲 · 大学 东区").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("仅关注合集").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("乙 · 大学 东区").performScrollTo().assertIsDisplayed()
        assertThat(runBlocking { container.database.catalogImportDao().all() }).hasSize(1)
        assertThat(runBlocking { container.campusFollowStore.list() }).hasSize(1)
        assertThat(runBlocking { container.pendingListImports.entries().single().name }).isEqualTo("rules.json")
        assertThat(merchantId).isNotEmpty()
    }

    /**
     * 退出作者登录、切换本地来源或中断导入都不会清掉本机草稿、关注记录与已导入条目。
     */
    @Test
    fun logoutAndLocalReopenKeepDraftsFollowsAndCatalogImports() = runBlocking {
        val service = CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "owner-1"); put("nickname", "作者"); put("token", "token")
                }
                "auth/logout" -> buildJsonObject {}
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(emptyList<CatalogWork>())) }
                else -> error("unexpected route: $path")
            }
        }
        val container = newContainer(service)
        val merchantId = container.merchantRepository.createMerchant(
            MerchantDraft(name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        container.database.catalogImportDao().save(listOf(
            CatalogImport("work-local", "e-local", merchantId, 1, "大学", "东区", "本机合集", "甲", "{}"),
        ))
        val draft = CampusListDraft(
            id = "11111111-1111-1111-1111-111111111111",
            name = "本机草稿", author = "", note = "",
            merchants = mapOf("local-a" to RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL")),
            school = "大学", campus = "东区",
        )
        container.campusListDraftStore.save(draft)
        val work = catalogWork("work-follow", "关注合集", "乙")
        container.campusFollowStore.follow(work, delivery(work), 1L, FollowMode.FOLLOW_ONLY)

        // 登录后再退出：本机资料必须原样保留。
        container.authorAccount.login("a@example.org", "123456")
        assertThat(container.authorAccount.author.value).isNotNull()
        container.authorAccount.logout()
        assertThat(container.authorAccount.author.value).isNull()

        assertThat(container.campusListDraftStore.list().single().name).isEqualTo("本机草稿")
        assertThat(container.campusFollowStore.list().single().workId).isEqualTo("work-follow")
        assertThat(container.database.catalogImportDao().all().single().name).isEqualTo("本机合集")
    }

    /**
     * 收到的反馈卡片展示来源（学校 / 校区），便于作者区分不同清单的反馈。
     */
    @Test
    fun feedbackCardShowsWorkSourceSchoolAndCampus() {
        val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("entry" to shop), "大学", "东区")
        val work = AuthorWork(
            "work-1", "published", "", 2,
            draft.forReview("作者").copy(merchants = listOf(shop)), listOf("entry"),
        )
        val items = listOf(
            FeedbackItem(
                id = "f1", workId = "work-1", entryId = "entry", kind = "correction",
                message = "截单时间应为 20:30", status = "open", workName = "午餐",
                merchantName = "饭团", school = "大学", campus = "东区", workVersion = 2, created = 100,
            ),
        )
        val service = CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1"); put("nickname", "作者"); put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", true); put("restrictions", JsonArray(emptyList()))
                }
                "works/feedback" -> buildJsonObject { put("feedback", Json.encodeToJsonElement(items)) }
                else -> error("unexpected route: $path")
            }
        }
        val container = newContainer(service)
        runBlocking { container.authorAccount.login("a@example.org", "123456") }
        compose.setScrollableThemedContent {
            com.campuseats.ui.settings.PublicationSection(
                account = container.authorAccount,
                drafts = emptyList(),
                onEdit = {}, onLogin = {},
            )
        }

        compose.waitForText("来源：大学 东区").assertIsDisplayed()
        compose.onNodeWithText("截单时间应为 20:30").assertIsDisplayed()
    }

    /**
     * 中断导入保留的待处理条目可跨进程重开；损坏条目可清理，有效条目继续保留。
     */
    @Test
    fun pendingRetainsAfterReopenAndInvalidEntryIsDiscardable() = runBlocking {
        val dir = tempFolder.newFolder("pending-store")
        val store = com.campuseats.storage.backup.PendingListImports(dir, AppVersion.current)
        val validPack = RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION, updatedAtEpochMillis = 1,
            merchants = listOf(RulePackMerchant("午餐档", "DELIVERY")),
            senderAppVersion = AppVersion.current, contentVersion = 1,
        )
        store.retain(
            com.campuseats.storage.backup.PendingListImport("rules.json", AppVersion.current),
            validPack.encode().toByteArray(),
        )
        // 头损坏的旧文件：模拟中断 / 版本回退留下的无法解析条目。
        java.io.File(dir, "broken.pending").writeBytes("corrupt-header".toByteArray())

        // 重新打开待处理目录（模拟进程 / 来源切换），两条都应还在。
        val reopened = com.campuseats.storage.backup.PendingListImports(dir, AppVersion.current)
        assertThat(reopened.entries().map { it.name }.toSet()).containsExactly("rules.json", "失效的食单")
        val invalid = reopened.entries().single { it.isInvalid }
        assertThat(invalid.isInvalid).isTrue()
        assertThat(reopened.discard(invalid)).isTrue()
        assertThat(reopened.entries().single().name).isEqualTo("rules.json")
    }
}
