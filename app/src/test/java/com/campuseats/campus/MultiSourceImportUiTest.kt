package com.campuseats.campus

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.*
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B12 多来源增量导入：从发现页批量选择多份清单进入统一预览，逐店勾选 / 全选 / 仅未导入、
 * 安全新增默认勾选、覆盖候选需主动选择；取消不写入，确认后事务落库并保留本机个人资料。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class MultiSourceImportUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val dbs = mutableListOf<com.campuseats.storage.db.CampusEatsDatabase>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun closeExtras() {
        scopes.forEach { it.cancel() }
        dbs.forEach { it.close() }
        scopes.clear(); dbs.clear()
    }

    private fun entry(id: String, name: String, reason: String) = CatalogEntry(
        id = id, name = name, supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = reason,
    )

    private fun work(id: String, author: String, name: String, entries: List<CatalogEntry>) = CatalogWork(
        id = id, school = "大学", campus = "东区", name = name, author = author,
        note = "", contentVersion = 2, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = entries.map { CatalogMerchant(it.id, it.name) }, items = entries,
    )

    private val w1 = work("w1", "甲", "午餐合集", listOf(entry("e1", "新鲜店A", "锅气足"), entry("e2", "本机老店", "份量足")))
    private val w2 = work("w2", "乙", "夜宵合集", listOf(entry("e3", "新鲜店B", "出餐快")))

    private fun newContainer(service: CampusListService): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbs += db; scopes += scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = temp.root.resolve("pending"),
            currentVersion = AppVersion.current,
        )
    }

    private fun deliveryFor(
        target: CatalogWork, ids: List<String>, token: String,
        contacts: Map<String, List<RulePackContact>> = emptyMap(),
    ) = CatalogDelivery(
        id = target.id, contentVersion = target.contentVersion, updated = target.updated,
        entryIds = ids, confirmToken = token,
        content = Submission(
            school = target.school, campus = target.campus, name = target.name, author = target.author,
            note = target.note,
            merchants = ids.map { id ->
                RulePackMerchant(
                    name = target.merchants.single { it.id == id }.name,
                    supplyMode = "DELIVERY", ruleNote = "公开规则",
                    contacts = contacts[id].orEmpty(),
                )
            },
            schemaVersion = target.schemaVersion, senderAppVersion = target.senderAppVersion,
        ),
    )

    private fun service() = CampusListService { path, body, _ ->
        when (path) {
            "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(w1, w2))) }
            "catalog/select" -> {
                val id = body.getValue("id").jsonPrimitive.content
                val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                val target = if (id == w1.id) w1 else w2
                Json.encodeToJsonElement(deliveryFor(target, ids, "tok-$id")).jsonObject
            }
            "catalog/deliver" -> {
                val id = body.getValue("id").jsonPrimitive.content
                val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                val target = if (id == w1.id) w1 else w2
                val contacts = ids.associateWith { listOf(RulePackContact(wechatId = "wx-$it")) }
                Json.encodeToJsonElement(deliveryFor(target, ids, "", contacts)).jsonObject
            }
            "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
            "catalog/import" -> buildJsonObject { put("importCount", 1) }
            else -> error("unexpected path $path")
        }
    }

    private fun openBulkPreview(container: AppContainer) {
        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_大学").performClick()
        compose.waitForTag("campus_campus_东区").performClick()
        compose.waitForTag("multi_source_bulk_toggle").performClick()
        compose.waitForTag("multi_source_bulk_select_all").performClick()
        compose.waitForTag("multi_source_open").performScrollTo()
            .assertTextContains("多来源预览（2 份）").assertIsEnabled().performClick()
        compose.waitForText("多来源增量导入")
        // 弹窗标题先出现，待两份食单都完成本地比对后再检查具体选择。
        compose.waitForTag("multi_source_confirm").assertIsDisplayed()
            .assertTextContains("确认导入（2 项安全，0 项需核对）")
    }

    @Test
    fun cancelWritesNothingAndDefaultChecksOnlySafeAdds() {
        val container = newContainer(service())
        // 本机老店带个人备注 / 评价 / 价格，并已有导入记录，应被识别为覆盖候选、不默认勾选。
        val localId = runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    notes = "本人备注", personalReview = "本人印象", menuText = "本人价格",
                    channels = emptyList(),
                ),
            ).merchant.id
        }
        runBlocking {
            container.database.catalogImportDao().save(
                listOf(CatalogImport(w1.id, "e2", localId, w1.contentVersion,
                    w1.school, w1.campus, w1.name, w1.author, "{}")),
            )
        }
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {},
                onUpdate = {}, onBack = {}, onMessage = {})
        }
        openBulkPreview(container)

        // 默认只勾选安全新增：2 项安全，0 项需核对；覆盖候选“本机老店”不被默认选中。
        compose.onNode(hasText("本机老店") and isToggleable()).performScrollTo().assertIsDisplayed().assertIsOff()
        compose.onNodeWithText("本机已保留：备注、评价、价格。").performScrollTo().assertIsDisplayed()

        // 仅看未导入：已导入过的“本机老店”被过滤，两份新店仍在。
        compose.onNodeWithTag("multi_source_only_not_imported").performClick()
        compose.onNode(hasText("本机老店") and isToggleable()).assertDoesNotExist()
        compose.onNode(hasText("新鲜店A") and isToggleable()).performScrollTo().assertIsDisplayed().assertIsOn()
        compose.onNode(hasText("新鲜店B") and isToggleable()).performScrollTo().assertIsDisplayed().assertIsOn()
        compose.onNodeWithTag("multi_source_only_not_imported").performClick()

        // 主动勾选覆盖候选后，需核对计数上升。
        compose.onNode(hasText("本机老店") and isToggleable()).performScrollTo().performClick()
        compose.waitForText("确认导入（2 项安全，1 项需核对）").assertIsDisplayed()

        // 取消：不获取联系方式、不写入本机。
        compose.onNodeWithTag("multi_source_cancel").performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.database.merchantDao().getAllMerchants() }).hasSize(1)
        assertThat(runBlocking { container.database.catalogImportDao().all() }).hasSize(1)
        val kept = runBlocking { container.merchantRepository.getMerchant(localId) }
        assertThat(kept?.merchant?.notes).isEqualTo("本人备注")
    }

    @Test
    fun confirmCommitsSelectedAcrossSourcesAndKeepsLocalPersonalFields() {
        val container = newContainer(service())
        val localId = runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    notes = "本人备注", personalReview = "本人印象", menuText = "本人价格",
                    channels = emptyList(),
                ),
            ).merchant.id
        }
        val messages = mutableListOf<String>()
        compose.setThemedContent {
            CampusListsHost(container = container, startInCreator = false, onMerchant = {},
                onUpdate = {}, onBack = {}, onMessage = { messages += it })
        }
        openBulkPreview(container)

        compose.waitForText("确认导入（2 项安全，0 项需核对）").performClick()
        compose.waitForCondition("committed") {
            runBlocking { container.database.catalogImportDao().all() }.isNotEmpty()
        }
        // U02 导入成功后进入导入完成引导页（含已导入商家计数），并等待本地关注记录落盘。
        compose.waitForTag("catalog_import_success_guide")
        compose.waitForCondition("follow records saved") {
            runBlocking { container.campusFollowStore.list() }.size == 2
        }

        val imported = runBlocking { container.database.catalogImportDao().all() }
        assertThat(imported.map { it.entryId }).containsAtLeast("e1", "e3")
        // 本机老店未被重复新建；个人备注 / 评价 / 价格保留。
        val kept = runBlocking { container.merchantRepository.getMerchant(localId) }
        assertThat(kept?.merchant?.notes).isEqualTo("本人备注")
        assertThat(kept?.merchant?.personalReview).isEqualTo("本人印象")
        assertThat(kept?.merchant?.menuText).isEqualTo("本人价格")
        assertThat(runBlocking { container.database.merchantDao().getAllMerchants() }
            .none { it.id == localId }.not()).isTrue()

        // 关注范围只覆盖勾选的条目：w1 仅 e1（不含未勾选的 e2），w2 仅 e3，不扩大成整份清单。
        val follows = runBlocking { container.campusFollowStore.list() }.associateBy { it.workId }
        assertThat(follows.keys).containsExactly("w1", "w2")
        val w1Follow = follows.getValue("w1")
        assertThat(w1Follow.scope.kind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
        assertThat(w1Follow.scope.entryIds).containsExactly("e1")
        val w2Follow = follows.getValue("w2")
        assertThat(w2Follow.scope.kind).isEqualTo(FollowScopeKind.SELECTED_ENTRIES)
        assertThat(w2Follow.scope.entryIds).containsExactly("e3")
    }
}
