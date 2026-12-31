package com.campuseats.ui.lists

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.DerivedOrigin
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.Submission
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class FoodListEditorUiTest {
    @get:Rule val tempFolder = TemporaryFolder()
    @get:Rule val compose = createComposeRule()
    @get:Rule val resources = UiResourceLifecycleRule()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val dbs = mutableListOf<com.campuseats.storage.db.CampusEatsDatabase>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        dbs.forEach { it.close() }
        scopes.clear()
        dbs.clear()
    }

    private fun newScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }

    private fun newContainer(
        draftsDir: java.io.File = tempFolder.newFolder("drafts-${dbs.size}"),
        service: CampusListService = CampusListService { _, _, _ ->
            throw IOException("offline")
        },
        token: String? = null,
    ): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbs += db
        scopes += ioScope
        val prefs = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder("prefs-${dbs.size}"), ioScope),
        )
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = prefs,
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = tempFolder.newFolder("pending-${dbs.size}"),
            campusDraftsDir = draftsDir,
            campusFollowsDir = tempFolder.newFolder("follows-${dbs.size}"),
            campusSyncDir = tempFolder.newFolder("sync-${dbs.size}"),
            authorTokenStore = FakeSecretStore(token),
            currentVersion = AppVersion.current,
        )
    }

    @Test
    fun createEditExitAndReopenForShopStandaloneItemAndTitleOnlyDraft() {
        val draftsDir = tempFolder.newFolder("roundtrip-drafts")
        val container = newContainer(draftsDir = draftsDir)
        runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "老王饺子馆",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    stance = MerchantStance.FAVORITE,
                    noteUrl = null,
                    channels = emptyList(),
                    ruleNote = "11点截单",
                ),
            )
        }

        compose.setThemedContent {
            CampusListsHost(
                container = container,
                startInCreator = true,
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = {},
            )
        }

        // 1. 仅起名字的纯标题草稿：快捷新建 -> 打开编辑器 -> 修改简介 -> 返回。
        compose.waitForTag("my_food_lists_empty_cta").performClick()
        compose.waitForTag("my_food_lists_quick_create_name").performTextInput("纯标题灵感单")
        compose.waitForTag("my_food_lists_quick_create_confirm").performClick()
        compose.waitForText("未发布的草稿已收纳到右上角草稿箱（1 份）。").assertIsDisplayed()
        compose.waitForTag("my_food_lists_open_drafts").performClick()
        compose.waitForText("纯标题灵感单").performClick()
        compose.waitForTag("food_list_editor_intro").performClick()
        compose.waitForTag("food_list_editor_intro_input").performTextReplacement("先记名字以后慢慢补")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()
        compose.waitForTag("food_list_editor_back").performClick()
        compose.waitForTag("my_food_lists_open_drafts").performClick()
        compose.waitForText("纯标题灵感单").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()

        // 2. 新建普通商家 + 独立单品草稿 -> 添加本机商家与手动单品 -> 返回。
        compose.waitForTag("my_food_lists_create").performClick()
        compose.waitForTag("my_food_lists_quick_create_name").performTextInput("午饭推荐单")
        compose.waitForTag("my_food_lists_quick_create_confirm").performClick()
        compose.waitForText("未发布的草稿已收纳到右上角草稿箱（2 份）。").assertIsDisplayed()
        compose.waitForTag("my_food_lists_open_drafts").performClick()
        compose.waitForText("午饭推荐单").performClick()

        // 添加独立单品（不填价格/校区/联系方式也可正常保存）。
        compose.waitForTag("food_list_editor_list")
            .performScrollToNode(hasTestTag("food_list_editor_add_recommendation"))
        compose.onNodeWithTag("food_list_editor_add_recommendation").performClick()
        compose.waitForTag("add_recommendation_tab_MANUAL").performClick()
        compose.waitForTag("add_recommendation_manual_name").performTextInput("泰式打抛饭")
        compose.waitForTag("add_recommendation_manual_reason").performTextInput("加煎蛋很香")
        compose.waitForTag("add_recommendation_manual_add").performClick()
        compose.waitForTag("add_recommendation_confirm").performClick()
        compose.waitForText("泰式打抛饭").assertIsDisplayed()

        // 从本机商家选择“老王饺子馆”。
        compose.waitForTag("food_list_editor_list")
            .performScrollToNode(hasTestTag("food_list_editor_add_recommendation"))
        compose.onNodeWithTag("food_list_editor_add_recommendation").performClick()
        compose.waitForTag("add_recommendation_tab_MERCHANTS").performClick()
        compose.waitForText("老王饺子馆").performClick()
        compose.waitForTag("add_recommendation_confirm").performClick()
        compose.waitForText("老王饺子馆").assertIsDisplayed()

        compose.waitForTag("food_list_editor_back").performClick()
        compose.waitForTag("my_food_lists_open_drafts").performClick()
        compose.waitForText("午饭推荐单").assertIsDisplayed()

        // 校验落盘数据，确认重启/重开后完整恢复。
        val persisted = runBlocking { CampusListDraftStore(draftsDir).list() }
        val titleOnly = persisted.first { it.name == "纯标题灵感单" }
        assertThat(titleOnly.note).isEqualTo("先记名字以后慢慢补")
        assertThat(titleOnly.merchants).isEmpty()
        assertThat(titleOnly.recommendations).isEmpty()

        val mixed = persisted.first { it.name == "午饭推荐单" }
        assertThat(mixed.merchants.values.map { it.name }).containsExactly("老王饺子馆")
        assertThat(mixed.recommendations.map { it.name }).containsExactly("泰式打抛饭")
        assertThat(mixed.recommendations.single().reason).isEqualTo("加煎蛋很香")
    }

    @Test
    fun simulatedWriteFailureRetainsEditsAndRetryRecovers() {
        val failWrite = AtomicBoolean(true)
        val saved = CopyOnWriteArrayList<CampusListDraft>()
        val scope = newScope()
        val controller = FoodListAutosaveController(
            initialDraft = newPrivateDraft("原食单"),
            scope = scope,
            saveFn = { draft ->
                if (failWrite.get()) throw IOException("模拟写入失败")
                saved += draft
            },
            clock = { 1_760_000_123_000L },
            debounceMillis = 10L,
        )

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                onBack = {},
                onShareAndPublish = {},
            )
        }

        // 编辑标题触发自动保存失败。
        compose.waitForTag("food_list_editor_title").performClick()
        compose.waitForTag("food_list_editor_title_input").performTextReplacement("失败后仍保留的新标题")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()

        compose.waitForText("保存失败 · 点此重试").assertIsDisplayed()
        compose.waitForText("失败后仍保留的新标题").assertIsDisplayed()
        assertThat(controller.currentDraft.value.name).isEqualTo("失败后仍保留的新标题")
        assertThat(saved).isEmpty()

        // 恢复写入后点击重试芯片。
        failWrite.set(false)
        compose.onNodeWithTag("food_list_editor_save_status").performClick()

        compose.waitForCondition("autosave recovered") {
            controller.saveState.value == FoodListSaveState.SAVED && saved.isNotEmpty()
        }
        compose.waitForText("已保存").assertIsDisplayed()
        assertThat(saved.last().name).isEqualTo("失败后仍保留的新标题")
    }

    @Test
    fun publishedWorkRevisionIsIsolatedLocallyAndNeverTriggersOnlinePublish() {
        val serviceCalls = CopyOnWriteArrayList<String>()
        val publishedWork = AuthorWork(
            id = "work-pub-1",
            status = "approved",
            reason = "",
            contentVersion = 3,
            entryIds = listOf("entry-1"),
            content = Submission(
                school = "广东工业大学",
                campus = "大学城校区",
                name = "广工团餐大全",
                author = "自由基",
                note = "线上原简介",
                merchants = listOf(RulePackMerchant("妈妈的味道", "CAMPUS_GROUP_MEAL", publicIntro = "原推荐语")),
                derivedFrom = DerivedOrigin(workId = "src-work-0", author = "原作者", name = "源食单", version = 1),
                schemaVersion = RULE_PACK_VERSION,
                senderAppVersion = AppVersion.current,
            ),
        )
        val service = CampusListService { path, _, _ ->
            serviceCalls += path
            when (path) {
                "auth/me" -> buildJsonObject {
                    put("id", "author-1")
                    put("nickname", "自由基")
                }
                "works/mine" -> buildJsonObject {
                    put("works", Json.encodeToJsonElement(listOf(publishedWork)))
                }
                "works/contact-restrictions" -> buildJsonObject {
                    put("restrictions", JsonArray(emptyList()))
                    put("emailNotifications", true)
                }
                "works/feedback" -> buildJsonObject {
                    put("feedback", JsonArray(emptyList()))
                }
                "catalog" -> buildJsonObject {
                    put("works", JsonArray(emptyList()))
                }
                "catalog/notices" -> buildJsonObject {
                    put("notices", buildJsonArray {})
                }
                else -> buildJsonObject {}
            }
        }
        val container = newContainer(service = service, token = "token-c02")

        compose.setThemedContent {
            CampusListsHost(
                container = container,
                startInCreator = true,
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = {},
            )
        }

        // 从我的食单打开已发布作品 -> 进入所见即所得编辑器修订。
        compose.waitForTag("my_food_list_item_work:work-pub-1").performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForText("已发布作品修订草稿 · 仅本机保存").assertIsDisplayed()

        // 修改简介并返回，仅落盘为本地修订草稿，绝不调用任何线上投稿/发布接口。
        compose.waitForTag("food_list_editor_intro").performClick()
        compose.waitForTag("food_list_editor_intro_input").performTextReplacement("本机修订后的简介")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()
        compose.waitForTag("food_list_editor_back").performClick()

        compose.waitForTag("my_food_lists_list").assertIsDisplayed()
        val revision = runBlocking { container.campusListDraftStore.list().single() }
        assertThat(revision.workId).isEqualTo("work-pub-1")
        assertThat(revision.baseVersion).isEqualTo(3)
        assertThat(revision.hasRevisionDetails).isTrue()
        assertThat(revision.sourceWorkId).isEqualTo("src-work-0")
        assertThat(revision.note).isEqualTo("本机修订后的简介")
        assertThat(revision.merchants.values.single().name).isEqualTo("妈妈的味道")

        // 严禁产生任何线上投稿/修订提交请求。
        assertThat(serviceCalls.filter { it == "works/submit" || it == "works/revise" || it == "works/publish" })
            .isEmpty()
    }

    @Test
    fun allEditorButtonsRespondWithRealActionsAndNoDeadControls() {
        val scope = newScope()
        var shareTriggered = false
        var backupTriggered = false
        val initial = newPrivateDraft("交互检查食单").copy(
            merchants = mapOf(
                "m1" to RulePackMerchant("北门面家", "ON_SITE", publicIntro = "汤底鲜"),
            ),
            recommendations = listOf(
                ListRecommendation(id = "r1", name = "手打柠檬茶", priceText = "9元", reason = "三分糖"),
            ),
        )
        val controller = FoodListAutosaveController(
            initialDraft = initial,
            scope = scope,
            saveFn = {},
            debounceMillis = 10L,
        )
        val catalog = RulePackCatalog(
            choices = listOf(
                RulePackChoice("m2", RulePackMerchant("十点烘焙", "ON_SITE"), emptyList()),
            ),
            updatedAtEpochMillis = 1L,
        )

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                catalog = catalog,
                onBack = {},
                onShareAndPublish = { shareTriggered = true },
                onOpenBackup = { backupTriggered = true },
            )
        }

        // 1. 预览按钮可用。
        compose.waitForTag("food_list_editor_preview").performClick()
        compose.waitForTag("food_list_editor_preview_dialog").assertIsDisplayed()
        compose.waitForTag("food_list_editor_preview_close").performClick()

        // 2. 适用范围可选 REGION 并展示不承诺跨校区送达说明。
        compose.waitForTag("food_list_editor_scope_row").performClick()
        compose.waitForTag("food_list_editor_scope_option_$SCOPE_REGION").performClick()
        compose.waitForText("地域范围仅用于同地区发现，不承诺跨校区送达。").assertIsDisplayed()
        compose.waitForTag("food_list_editor_scope_confirm").performClick()
        assertThat(controller.currentDraft.value.scopeKind).isEqualTo(SCOPE_REGION)
        assertThat(controller.currentDraft.value.region).isEqualTo(REGION_GZ_UNIVERSITY_TOWN)

        // 3. 批量整理可用：勾选移除一条并应用。
        compose.waitForTag("food_list_editor_batch_manage").performClick()
        compose.waitForTag("food_list_editor_batch_dialog").assertIsDisplayed()
        compose.waitForTag("food_list_editor_batch_check_r_r1").performClick()
        compose.waitForTag("food_list_editor_batch_apply").performClick()
        assertThat(controller.currentDraft.value.recommendations).isEmpty()

        // 4. 分享与发布可用。
        compose.waitForTag("food_list_editor_share_publish").performClick()
        compose.waitForCondition("share callback triggered") { shareTriggered }
        assertThat(shareTriggered).isTrue()

        // 5. 更多菜单中的草稿备份可用。
        compose.waitForTag("food_list_editor_more").performClick()
        compose.waitForTag("food_list_editor_menu_backup").performClick()
        compose.waitForCondition("backup callback triggered") { backupTriggered }
        assertThat(backupTriggered).isTrue()
    }
}
