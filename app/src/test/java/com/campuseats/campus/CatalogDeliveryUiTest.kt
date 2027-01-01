package com.campuseats.campus

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantContact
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
class CatalogDeliveryUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val entries = listOf(
        CatalogMerchant("e1", "团餐老板"),
        CatalogMerchant("e2", "新店"),
        CatalogMerchant("e3", "未选店"),
    )
    private val work = CatalogWork(
        id = "work-1", school = "大学", campus = "东区", name = "午餐合集", author = "甲",
        note = "新生常吃", contentVersion = 2, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current, merchants = entries,
    )

    private fun newContainer(service: CampusListService): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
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
        ids: List<String>,
        contacts: Map<String, List<RulePackContact>> = emptyMap(),
        token: String = "confirm-token",
    ) = CatalogDelivery(
        id = work.id,
        contentVersion = work.contentVersion,
        updated = work.updated,
        entryIds = ids,
        confirmToken = token,
        content = Submission(
            school = work.school, campus = work.campus, name = work.name, author = work.author, note = work.note,
            merchants = ids.map { id ->
                RulePackMerchant(
                    name = entries.single { it.id == id }.name,
                    supplyMode = "DELIVERY",
                    ruleNote = "公开规则",
                    contacts = contacts[id].orEmpty(),
                )
            },
            schemaVersion = work.schemaVersion, senderAppVersion = work.senderAppVersion,
        ),
    )

    private suspend fun seedLocalMerchant(
        container: AppContainer, name: String = "本机老店", contact: MerchantContact? = null,
    ): String {
        val created = container.merchantRepository.createMerchant(
            MerchantDraft(name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        if (contact != null) {
            container.merchantContactRepository.save(contact.copy(merchantId = created))
        }
        return created
    }

    private fun com.campuseats.storage.db.CampusEatsDatabase.merchantCount(): Int =
        runBlocking { merchantDao().getAllMerchants().size }

    private fun navigateAndSelect(target: List<String>, composeAction: () -> Unit) {
        compose.waitForTag("food_home_location").performClick()
        compose.waitForTag("campus_school_大学").performClick()
        compose.waitForTag("campus_campus_东区").performClick()
        compose.waitForTag("campus_guide_card_work-1").performScrollTo().performClick()
        compose.waitForTag("work_report_menu").assertExists()
        compose.waitForTag("reader_pick").performClick()
        target.forEach { label -> compose.onNodeWithText(label).performScrollTo().performClick() }
        compose.onNodeWithText("预览差异（${target.size} 家）").performScrollTo().performClick()
        composeAction()
    }

    @Test
    fun confirmationFetchesOnlySelectedContactsThenLocalDuplicateNeedsDecisionAndKeepsLocalUntouched() {
        var selectCalls = 0
        var deliverCalls = 0
        var deliveredIds: List<String>? = null
        var deliveredToken: String? = null
        val noticeRequests = mutableListOf<JsonObject>()
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "catalog/select" -> {
                    selectCalls++
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds")
                    Json.encodeToJsonElement(deliveryFor(ids, token = "tok-$selectCalls")).jsonObject
                }
                "catalog/deliver" -> {
                    deliverCalls++
                    assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds", "confirmToken")
                    deliveredIds = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    deliveredToken = body.getValue("confirmToken").jsonPrimitive.content
                    Json.encodeToJsonElement(
                        deliveryFor(
                            deliveredIds!!,
                            contacts = mapOf(
                                "e1" to listOf(RulePackContact(wechatId = "shared_wx")),
                                "e2" to listOf(RulePackContact(phone = "13900001111")),
                            ),
                            token = "",
                        ),
                    ).jsonObject
                }
                "catalog/notices" -> {
                    noticeRequests += body
                    buildJsonObject { put("notices", buildJsonArray {}) }
                }
                "catalog/import" -> buildJsonObject { put("importCount", 1) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        val localId = runBlocking {
            seedLocalMerchant(container, contact = MerchantContact("", wechatId = "shared_wx"))
        }
        val messages = mutableListOf<String>()
        compose.setThemedContent {
            CampusListsHost(
                container = container, startInCreator = false, onMerchant = {}, onUpdate = {},
                onBack = {}, onMessage = { messages += it },
            )
        }

        navigateAndSelect(listOf("团餐老板", "新店")) {
            compose.waitForText("确认导入").assertIsDisplayed()
            compose.onNodeWithText("点击确认导入后才会获取所选商家的联系方式", substring = true).assertExists()
            // Cancel before confirming never requests contacts or writes local data.
            compose.onNodeWithText("取消").performClick()
            compose.waitForIdle()
        }
        assertThat(selectCalls).isEqualTo(1)
        assertThat(deliverCalls).isEqualTo(0)
        assertThat(container.database.merchantCount()).isEqualTo(1)
        assertThat(runBlocking { container.merchantContactRepository.listAll() }).hasSize(1)

        // Preview again and confirm: contacts fetched only for the selected two merchants and exact scope.
        compose.onNodeWithText("预览差异（2 家）").performScrollTo().performClick()
        compose.waitForText("确认导入").performClick()
        compose.waitForText("共享联系人可能对应不同配送范围，请核对后确认。")
        assertThat(deliverCalls).isEqualTo(1)
        assertThat(deliveredIds).containsExactly("e1", "e2").inOrder()
        assertThat(deliveredToken).isEqualTo("tok-2")
        compose.onNodeWithText("合并到 1. 本机老店", substring = true).assertExists()
        compose.onNodeWithText("保留独立商家").assertExists()
        // While duplicate is undecided, local merchant/contact are untouched and nothing committed.
        assertThat(container.database.merchantCount()).isEqualTo(1)
        assertThat(runBlocking { container.merchantContactRepository.listForMerchant(localId) }.map { it.wechatId to it.phone })
            .containsExactly("shared_wx" to "")

        compose.onNodeWithText("保留独立商家").performClick()
        compose.waitForCondition("separate decision applied") {
            runCatching { compose.onNodeWithText("保留独立商家").assertIsNotEnabled() }.isSuccess
        }
        compose.onNodeWithText("确认导入").performClick()
        compose.waitForTag("catalog_import_success_guide")
        compose.waitForText("收好 2 家新店啦").assertIsDisplayed()
        compose.onNodeWithTag("catalog_import_skip_later").performClick()
        compose.waitForText("午餐合集")
        compose.waitForText("甲 · 大学 东区")
        compose.waitForText("团餐老板 · 第2版")
        compose.waitForText("新店 · 第2版")
        assertThat(deliverCalls).isEqualTo(1)
        val imported = runBlocking { container.database.catalogImportDao().all() }
        assertThat(imported.map { it.entryId }).containsExactly("e1", "e2")
        assertThat(imported.none { it.merchantId == localId }).isTrue()
        val localContacts = runBlocking { container.merchantContactRepository.listForMerchant(localId) }
        assertThat(localContacts.map { it.wechatId to it.phone }).containsExactly("shared_wx" to "")
        val newContacts = runBlocking { container.merchantContactRepository.listAll() }
        assertThat(newContacts.map { it.wechatId }).contains("shared_wx")
        assertThat(newContacts.map { it.phone }).contains("13900001111")
        assertThat(newContacts.any { it.wechatId == "neighbor" }).isFalse()
        assertThat(container.database.merchantCount()).isEqualTo(3)
        // Notices check sent only imported work/entry identifiers, never local merchant IDs or contacts.
        compose.waitForCondition("notices requested") { noticeRequests.isNotEmpty() }
        val noticeBody = noticeRequests.last().toString()
        assertThat(noticeBody).contains("work-1")
        assertThat(noticeBody).doesNotContain("shared_wx")
        assertThat(noticeBody).doesNotContain("13900001111")
    }

    @Test
    fun mergingDuplicateContactIntoLocalMerchantPreservesLocalNameAndDoesNotDuplicateContact() {
        var deliverCalls = 0
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "catalog/select" -> {
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    Json.encodeToJsonElement(deliveryFor(ids, token = "tok-1")).jsonObject
                }
                "catalog/deliver" -> {
                    deliverCalls++
                    val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                    Json.encodeToJsonElement(
                        deliveryFor(
                            ids,
                            contacts = mapOf("e1" to listOf(RulePackContact(wechatId = "shared_wx"))),
                            token = "",
                        ),
                    ).jsonObject
                }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                "catalog/import" -> buildJsonObject { put("importCount", 1) }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        val localId = runBlocking {
            seedLocalMerchant(
                container, name = "本机老店",
                contact = MerchantContact("", wechatId = "shared_wx", phone = "13700000000"),
            )
        }
        compose.setThemedContent {
            CampusListsHost(
                container = container, startInCreator = false, onMerchant = {}, onUpdate = {},
                onBack = {}, onMessage = {},
            )
        }
        navigateAndSelect(listOf("团餐老板")) {
            compose.waitForText("确认导入").performClick()
        }
        compose.waitForText("共享联系人可能对应不同配送范围，请核对后确认。")
        compose.onNodeWithText("合并到 1. 本机老店", substring = true).performClick()
        compose.waitForCondition("merge decision applied") {
            runCatching {
                compose.onNodeWithText("合并到 1. 本机老店", substring = true).assertIsNotEnabled()
            }.isSuccess
        }
        compose.onNodeWithText("确认导入").performClick()
        compose.waitForText("本机老店 · 第2版")
        assertThat(deliverCalls).isEqualTo(1)
        val localMerchant = runBlocking {
            container.backupService.rulePackCatalog().choices.single { it.id == localId }
        }
        assertThat(localMerchant.merchant.name).isEqualTo("本机老店")
        val imported = runBlocking { container.database.catalogImportDao().all() }.single()
        assertThat(imported.entryId).isEqualTo("e1")
        assertThat(imported.merchantId).isEqualTo(localId)
        val contacts = runBlocking { container.merchantContactRepository.listForMerchant(localId) }
        assertThat(contacts.map { it.wechatId to it.phone })
            .containsExactly("shared_wx" to "13700000000")
        // Local phone/name kept, no duplicate contact added because incoming is already covered.
        assertThat(container.database.merchantCount()).isEqualTo(1)
    }

    @Test
    fun importedListsShowsDisabledContactNoticeWithoutTouchingLocalContactsOrBindings() {
        val noticeBodies = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        val service = CampusListService { path, body, token ->
            assertThat(token).isNull()
            when (path) {
                "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "catalog/notices" -> {
                    noticeBodies += body
                    buildJsonObject {
                        put("notices", buildJsonArray {
                            add(buildJsonObject {
                                put("workId", "work-1")
                                put("entryId", "e1")
                                put("field", "wechatId")
                                put("updated", 1_760_000_500L)
                            })
                        })
                    }
                }
                else -> error("unexpected path $path")
            }
        }
        val container = newContainer(service)
        val localId = runBlocking {
            val id = seedLocalMerchant(container, contact = MerchantContact("", wechatId = "local_keep"))
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-1", "e1", id, 2, "大学", "东区", "午餐合集", "甲", "{}"),
            ))
            id
        }
        val opened = mutableListOf<String>()
        compose.setThemedContent {
            CampusListsHost(
                container = container, startInCreator = false, onMerchant = { opened += it },
                onUpdate = {}, onBack = {}, onMessage = {},
            )
        }
        compose.waitForTag("home_my_lists").performClick()
        compose.waitForTag("my_food_lists_more").performClick()
        compose.waitForTag("my_food_lists_menu_imported").performClick()
        compose.waitForText("联系方式停用提醒")
        compose.waitForCondition("notice rendered") {
            runCatching {
                compose.onNodeWithText("《午餐合集》· 本机老店 · 微信号已停止在线分发", substring = true)
                    .assertExists()
            }.isSuccess
        }
        compose.onNodeWithText("独立保存的联系方式和群绑定不会被自动修改", substring = true).assertExists()
        assertThat(noticeBodies).isNotEmpty()
        assertThat(noticeBodies.last().toString()).contains("work-1")
        assertThat(noticeBodies.last().toString()).doesNotContain(localId)
        assertThat(noticeBodies.last().toString()).doesNotContain("local_keep")
        // Notice is informational only: local contact still independent and preserved.
        assertThat(runBlocking { container.merchantContactRepository.listForMerchant(localId) }.map { it.wechatId })
            .containsExactly("local_keep")
        compose.onNodeWithText("查看本机商家").performScrollTo().performClick()
        assertThat(opened).containsExactly(localId)
        val beforeRefresh = noticeBodies.size
        compose.onNodeWithText("更新设置").performScrollTo().performClick()
        compose.onNodeWithText("刷新已导入与停用提醒").performScrollTo().performClick()
        compose.waitForCondition("刷新已重新请求停用提醒") { noticeBodies.size > beforeRefresh }
        compose.waitForText("联系方式停用提醒")
        assertThat(noticeBodies.size).isAtLeast(2)
    }
}
