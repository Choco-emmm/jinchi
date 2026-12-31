package com.campuseats.campus

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.displayTitle
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.CampusEatsApp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * F04 (#607) 空标题与独立推荐草稿恢复 UI 用例：
 * - 四类空标题草稿（纯单品、纯场所、完全空草稿、旧商家草稿）与正常草稿在创作中心与投稿区均可渲染不崩溃；
 * - 从现有列表进入编辑、重命名、保存、取消修改、重载后均能恢复；
 * - 不生成占位商家、不复制 draft ID、不触发投稿/发布请求。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class DraftRecoveryUiTest {

    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private lateinit var database: CampusEatsDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var draftsDir: File
    private lateinit var container: AppContainer
    private val tokenStore = FakeSecretStore()
    private val serviceCalls = mutableListOf<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = TestFixtures.newInMemoryDb(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        draftsDir = temp.newFolder("drafts")
        container = buildContainer()
        resources.database = database
        resources.prefsScope = scope
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
    }

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
    }

    private fun buildContainer(): AppContainer {
        val prefsDir = temp.newFolder("draft_recovery_prefs_${UUID.randomUUID()}")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = scope,
        )
        val service = CampusListService { path, _, _ ->
            serviceCalls += path
            when (path) {
                "catalog" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                "auth/me" -> buildJsonObject {
                    put("id", "author-f04")
                    put("nickname", "测试作者")
                }
                "works/mine" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "contact-restrictions" -> buildJsonObject {
                    put("restrictions", JsonArray(emptyList()))
                    put("emailNotifications", true)
                }
                "feedback/mine" -> buildJsonObject { put("items", JsonArray(emptyList())) }
                else -> throw CampusServiceError(0, "offline:$path")
            }
        }
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = tokenStore,
            campusDraftsDir = draftsDir,
            campusSyncDir = temp.newFolder("sync_${UUID.randomUUID()}"),
        )
    }

    private data class SeededDrafts(
        val pureItem: CampusListDraft,
        val purePlace: CampusListDraft,
        val emptyDraft: CampusListDraft,
        val legacyMerchant: CampusListDraft,
        val normalDraft: CampusListDraft,
        val merchantId: String,
    )

    private fun seedDrafts(): SeededDrafts = runBlocking {
        val local = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "柳园早茶",
                aliases = emptyList(),
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.FAVORITE,
                noteUrl = null,
                channels = emptyList(),
                ruleNote = "本机规则",
            ),
        )
        val pureItem = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "",
            merchants = emptyMap(),
            recommendations = listOf(
                ListRecommendation(kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭"),
            ),
        )
        val purePlace = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "  ",
            author = "",
            note = "",
            merchants = emptyMap(),
            recommendations = listOf(
                ListRecommendation(kind = ListRecommendation.KIND_PLACE, name = "二食堂"),
            ),
        )
        val emptyDraft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "",
            merchants = emptyMap(),
            recommendations = emptyList(),
        )
        val legacyMerchant = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "",
            merchants = mapOf(
                local.merchant.id to RulePackMerchant(
                    name = "柳园早茶",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    ruleNote = "本机规则",
                ),
            ),
        )
        val normalDraft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "正常食单草稿",
            author = "作者",
            note = "正常说明",
            merchants = mapOf(
                local.merchant.id to RulePackMerchant(
                    name = "柳园早茶",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    ruleNote = "本机规则",
                ),
            ),
        )
        val store = container.campusListDraftStore
        listOf(pureItem, purePlace, emptyDraft, legacyMerchant, normalDraft).forEach { store.save(it) }
        SeededDrafts(pureItem, purePlace, emptyDraft, legacyMerchant, normalDraft, local.merchant.id)
    }

    private fun openCreatorCenter() {
        compose.waitForTag("tab_PROFILE").performClick()
        compose.waitForTag("profile_creator").performScrollTo().performClick()
        compose.waitForTag("my_food_lists_list")
    }

    private fun openDraftBox() {
        compose.waitForTag("my_food_lists_open_drafts").performClick()
        compose.waitForTag("my_food_lists_drafts_list").assertIsDisplayed()
    }

    private fun waitAndScrollToText(text: String): androidx.compose.ui.test.SemanticsNodeInteraction {
        compose.waitForCondition("draft item '$text'") {
            runCatching {
                compose.onNodeWithTag("my_food_lists_drafts_list")
                    .performScrollToNode(hasText(text, substring = true))
            }.isSuccess
        }
        return compose.onNodeWithText(text, substring = true).performScrollTo()
    }

    @Test
    fun emptyTitleAndStandaloneDraftsRecoverRenameCancelAndReloadWithoutPublishing() {
        val seeded = seedDrafts()
        compose.setContent { CampusEatsApp(container) }
        openCreatorCenter()
        openDraftBox()

        // 四类空标题草稿与正常草稿均可见且不崩溃。
        waitAndScrollToText("泰式打抛饭").assertIsDisplayed()
        waitAndScrollToText("二食堂").assertIsDisplayed()
        waitAndScrollToText("未命名食单草稿").assertIsDisplayed()
        waitAndScrollToText("柳园早茶").assertIsDisplayed()
        waitAndScrollToText("正常食单草稿").assertIsDisplayed()

        // 1. 重开纯单品草稿 -> 重命名 -> 自动保存返回。
        waitAndScrollToText("泰式打抛饭").performClick()
        compose.waitForTag("food_list_editor_title").performClick()
        compose.waitForTag("food_list_editor_title_input").performTextReplacement("单品午餐合集")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()
        compose.waitForTag("food_list_editor_back").performClick()
        openDraftBox()
        waitAndScrollToText("单品午餐合集").assertIsDisplayed()

        // 2. 重开完全空草稿 -> 重命名 -> 自动保存返回（无需商家或推荐也能保存）。
        waitAndScrollToText("未命名食单草稿").performClick()
        compose.waitForTag("food_list_editor_title").performClick()
        compose.waitForTag("food_list_editor_title_input").performTextReplacement("待补充食单")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()
        compose.waitForTag("food_list_editor_back").performClick()
        openDraftBox()
        waitAndScrollToText("待补充食单").assertIsDisplayed()

        // 3. 重开纯场所草稿 -> 修改标题 -> 取消修改 -> 返回，原显示标题保持不变。
        waitAndScrollToText("二食堂").performClick()
        compose.waitForTag("food_list_editor_title").performClick()
        compose.waitForTag("food_list_editor_title_input").performTextReplacement("不要保存的标题")
        compose.waitForTag("food_list_editor_meta_cancel").performClick()
        compose.waitForTag("food_list_editor_back").performClick()
        openDraftBox()
        waitAndScrollToText("二食堂").assertIsDisplayed()
        compose.onNodeWithText("不要保存的标题").assertDoesNotExist()

        // 4. 校验持久化结果：ID 不重复、不产生占位商家、无发布请求。
        val persisted = runBlocking { container.campusListDraftStore.list() }
        assertThat(persisted.map { it.id }).containsExactly(
            seeded.pureItem.id,
            seeded.purePlace.id,
            seeded.emptyDraft.id,
            seeded.legacyMerchant.id,
            seeded.normalDraft.id,
        )
        val byId = persisted.associateBy { it.id }
        assertThat(byId.getValue(seeded.pureItem.id).displayTitle()).isEqualTo("单品午餐合集")
        assertThat(byId.getValue(seeded.pureItem.id).merchants).isEmpty()
        assertThat(byId.getValue(seeded.emptyDraft.id).displayTitle()).isEqualTo("待补充食单")
        assertThat(byId.getValue(seeded.emptyDraft.id).merchants).isEmpty()
        assertThat(byId.getValue(seeded.purePlace.id).displayTitle()).isEqualTo("二食堂")
        assertThat(byId.getValue(seeded.purePlace.id).merchants).isEmpty()
        assertThat(byId.getValue(seeded.normalDraft.id).displayTitle()).isEqualTo("正常食单草稿")

        val allMerchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        assertThat(allMerchants.map { it.merchant.id }).containsExactly(seeded.merchantId)
        assertThat(serviceCalls.filter { it == "works/submit" || it.startsWith("works/") }).isEmpty()

        // 5. 返回再重新进入我的食单（模拟重载），所有草稿仍可访问。
        compose.waitForTag("my_food_lists_back").performClick()
        compose.waitForTag("profile_creator").performScrollTo().performClick()
        compose.waitForTag("my_food_lists_list")
        openDraftBox()
        waitAndScrollToText("单品午餐合集").assertIsDisplayed()
        waitAndScrollToText("待补充食单").assertIsDisplayed()
        waitAndScrollToText("二食堂").assertIsDisplayed()
        waitAndScrollToText("柳园早茶").assertIsDisplayed()
        waitAndScrollToText("正常食单草稿").assertIsDisplayed()
    }

    @Test
    fun signedInPublicationSectionRendersEmptyTitleDraftsWithoutCrashing() {
        seedDrafts()
        tokenStore.write("token-f04")
        compose.setContent { CampusEatsApp(container) }
        openCreatorCenter()
        openDraftBox()

        // 已按 Q4 移除「我的食单」内重复的旧版「投稿与审核」列表；验证所有空标题草稿直接安全渲染在草稿箱中。
        compose.onNodeWithText("投稿与审核").assertDoesNotExist()
        waitAndScrollToText("泰式打抛饭").assertIsDisplayed()
        waitAndScrollToText("二食堂").assertIsDisplayed()
        waitAndScrollToText("未命名食单草稿").assertIsDisplayed()
        waitAndScrollToText("柳园早茶").assertIsDisplayed()
        waitAndScrollToText("正常食单草稿").assertIsDisplayed()

        assertThat(serviceCalls.filter { it == "works/submit" }).isEmpty()
    }
}
