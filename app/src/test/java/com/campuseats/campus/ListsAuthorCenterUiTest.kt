package com.campuseats.campus

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.CampusEatsApp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
 * A15 清单管理与创作中心的应用宿主层用例：我的 → 已导入/创作中心互通、访客离线草稿、
 * 保存草稿不投稿、无未读依据不造角标、来源页返回。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class ListsAuthorCenterUiTest {

    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private lateinit var database: CampusEatsDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var container: AppContainer
    private val offlineCalls = mutableListOf<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = TestFixtures.newInMemoryDb(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = temp.newFolder("lists_author_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = scope,
        )
        val service = CampusListService { path, _, _ ->
            offlineCalls += path
            when (path) {
                "catalog" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> throw CampusServiceError(0, "offline")
            }
        }
        container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = FakeSecretStore(),
            campusDraftsDir = temp.newFolder("drafts"),
            campusSyncDir = temp.newFolder("sync"),
        )
        resources.database = database
        resources.prefsScope = scope
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
    }

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
    }

    private fun mountApp() {
        compose.setContent { CampusEatsApp(container) }
        compose.waitForTag("tab_PROFILE").performClick()
    }

    private fun seedGuestDraft(): CampusListDraft {
        val local = runBlocking {
            container.merchantRepository.createMerchant(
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
        }
        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "早餐合集",
            author = "",
            note = "清单说明",
            merchants = mapOf(
                local.merchant.id to RulePackMerchant(
                    name = "柳园早茶",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    ruleNote = "本机规则",
                ),
            ),
            owner = null,
        )
        runBlocking { container.campusListDraftStore.save(draft) }
        return draft
    }

    @Test
    fun guestEmptyCreatorCollapsesToCreateEntryWithoutFabricatedBadge() {
        mountApp()

        compose.waitForTag("profile_creator").performScrollTo().performClick()

        // 无创作经历：只留统一的新建食单入口。
        compose.onNodeWithText("新建食单").assertIsDisplayed()
        compose.waitForText("还没有公开发布或在本机编辑的食单").assertIsDisplayed()

        // 没有未读依据：不展示反馈/作品数字角标。
        compose.onNodeWithTag("profile_entry_badge").assertDoesNotExist()
        compose.onNodeWithText("已发布作品").assertDoesNotExist()
        compose.onNodeWithText("收到的反馈").assertDoesNotExist()
    }

    @Test
    fun guestOfflineDraftKeepsEditableAndSavingDoesNotPublish() {
        val draft = seedGuestDraft()

        mountApp()
        compose.waitForTag("profile_creator").performScrollTo().performClick()

        // 访客有草稿：草稿收纳在草稿箱中；不挂载投稿、已发布作品与读者反馈区块。
        compose.waitForText("未发布的草稿已收纳到右上角草稿箱（1 份）。").assertIsDisplayed()
        compose.onNodeWithTag("my_food_lists_open_drafts").performClick()
        compose.waitForText("早餐合集").assertIsDisplayed()
        compose.onNodeWithText("投稿与审核").assertDoesNotExist()
        compose.onNodeWithText("食单反馈").assertDoesNotExist()
        compose.onNodeWithText("投稿 · 早餐合集").assertDoesNotExist()

        // 本机草稿免登录可见并可继续编辑（默认进入所见即所得编辑器）。
        compose.waitForText("早餐合集").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForTag("food_list_editor_title").assertIsDisplayed()

        // 草稿只改本机副本；底层商家本机规则不被发布流程覆盖。
        val persisted = runBlocking { container.campusListDraftStore.list().single() }
        assertThat(persisted.name).isEqualTo("早餐合集")
        assertThat(persisted.merchants.values.single().ruleNote).isEqualTo("本机规则")
        val local = runBlocking {
            container.merchantRepository.getMerchant(draft.merchants.keys.single())
        }
        assertThat(local?.merchant?.ruleNote).isEqualTo("本机规则")

        // 访客路径没有触发投稿/发布接口。
        assertThat(offlineCalls.filter { it == "works/submit" || it.startsWith("works/") })
            .isEmpty()
    }

    @Test
    fun myListsAndCreatorEntriesReturnToProfileAfterBack() {
        mountApp()

        // 广场与私人食单均从「我的」进入，返回时都要保留个人页。
        compose.waitForTag("profile_my_lists").performScrollTo().performClick()
        compose.waitForTag("home_my_lists").assertIsDisplayed()
        compose.waitForTag("campus_lists_back").performClick()
        compose.waitForTag("profile_creator").performScrollTo().performClick()
        compose.waitForText("我的食单").assertIsDisplayed()
        compose.waitForTag("my_food_lists_more").performClick()
        compose.waitForTag("my_food_lists_menu_imported").performClick()
        compose.waitForText("已导入与更新").assertIsDisplayed()
        compose.waitForTag("campus_lists_back").performClick()
        compose.waitForText("我的食单").assertIsDisplayed()
        compose.waitForTag("my_food_lists_back").performClick()
        compose.waitForTag("profile_greeting").performScrollTo().assertIsDisplayed()
    }
}
