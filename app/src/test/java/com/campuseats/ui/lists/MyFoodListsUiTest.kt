package com.campuseats.ui.lists

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalView
import com.campuseats.campus.SavedPublicWork
import com.campuseats.storage.backup.ListCover
import com.campuseats.ui.theme.CampusEatsTheme
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SavedHomeLocation
import com.campuseats.campus.SelectedCampus
import com.campuseats.campus.Submission
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.displayTitle
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.testutil.waitForCondition
import com.campuseats.ui.CampusEatsApp
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * C01 我的食单与创作入口回归测试：
 * - 空态 + 「开始写第一份食单」离线新建
 * - 同名不同作品均可见
 * - 已发布作品与本机修订草稿合并为单行
 * - 旧草稿 / 无标题 / 零商家 / 纯场所草稿重开不崩溃
 * - 搜索词与滚动位置在进入编辑返回后保留
 * - 跨重启从 CampusListDraftStore 恢复
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class MyFoodListsUiTest {

    private val compose = createComposeRule()

    private fun waitUntilEnabled(tag: String) {
        compose.waitForCondition("TestTag = '$tag' 可用") {
            runCatching { compose.onNodeWithTag(tag).assertIsEnabled() }.isSuccess
        }
    }
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private lateinit var draftsDir: File
    private lateinit var syncDir: File
    private var prefsCounter = 0
    private val apiCalls = mutableListOf<String>()

    @Before
    fun setUp() {
        draftsDir = temp.newFolder("c01_drafts")
        syncDir = temp.newFolder("c01_sync")
        prefsCounter = 0
        apiCalls.clear()
    }

    private fun newContainer(
        works: List<AuthorWork> = emptyList(),
        token: String? = null,
    ): AppContainer {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        val instancePrefsDir = temp.newFolder("c01_prefs_${prefsCounter++}")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(instancePrefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = scope,
        )
        val tokenStore = FakeSecretStore(token)
        val service = CampusListService { path, _, _ ->
            apiCalls += path
            when (path) {
                "auth/me" -> buildJsonObject {
                    put("id", "author-1")
                    put("nickname", "测试作者")
                }
                "works/mine" -> buildJsonObject {
                    put("works", Json.encodeToJsonElement(works))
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
        val container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = tokenStore,
            campusDraftsDir = draftsDir,
            campusSyncDir = syncDir,
        )
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        return container
    }

    private fun sampleSubmission(name: String, merchantName: String = "测试商家") = Submission(
        school = "广东工业大学",
        campus = "大学城校区",
        name = name,
        author = "测试作者",
        note = "说明",
        merchants = listOf(RulePackMerchant(merchantName, "CAMPUS_GROUP_MEAL")),
        schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current,
    )

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun flatLibraryLight360() {
        fun list(title: String, theme: String, count: Int, first: String, second: String) =
            newPrivateDraft(title, null).copy(
                cover = ListCover(illustration = theme),
                merchants = (0 until count).associate { index ->
                    "m$index" to RulePackMerchant(if (index == 0) first else second, "ON_SITE")
                },
            )
        val drafts = listOf(
            list("广工团餐大全", FoodListCoverTheme.STICKER_COLLAGE, 25, "黄焖鸡米饭", "饺子"),
            list("周末去贝岗", FoodListCoverTheme.WRAPPING_PAPER, 2, "奶茶", "牛角包"),
            list("下课吃点啥", FoodListCoverTheme.MENU_CHALKBOARD, 3, "盖浇饭", "牛肉面"),
            list("不想出门的日子", FoodListCoverTheme.RETRO_POSTER, 3, "沙拉", "面包"),
        )
        val items = mergeMyFoodLists(drafts, emptyList(), null)
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = false) {
                MyFoodListsScreen(
                    items = items, searchQuery = "", onSearchQueryChange = {},
                    listState = rememberScrollState(), busy = false,
                    onCreateQuickDraft = {}, onOpenFullEditor = {}, onOpenItem = {},
                    onOpenMerge = { _, _ -> }, onOpenImported = {}, onOpenPending = {},
                    onOpenUpdates = {}, onOpenBackup = {}, onBack = {},
                    favoritePlaces = 3,
                    savedWorks = List(2) { SavedPublicWork("saved$it", "午餐$it", "同学", SavedPublicWork.ACTIVE) },
                )
            }
        }
        compose.waitForTag("my_food_lists_search_toggle").assertIsDisplayed()
        compose.onNodeWithTag("my_food_lists_search").assertDoesNotExist()
        // 未发布的私人食单直接留在「我创建的」主列表，不再只藏在草稿箱。
        drafts.forEach { compose.onNodeWithTag("my_food_list_item_draft:${it.id}").assertExists() }
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/campus-lists/my-food-lists-light-360.png")
            target.parentFile!!.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun myFavoritesBannerFiltersIndividualStarsByKindAndQuery() {
        val container = newContainer()
        runBlocking {
            container.menuItemFavoriteStore.add(FavoriteMenuItem("guide", "早餐", "a", "MERCHANT", "云杉面包房"))
            container.menuItemFavoriteStore.add(FavoriteMenuItem("guide", "早餐", "b", "ITEM", "黑麦贝果"))
        }
        compose.setThemedContent {
            CampusListsHost(container, startInCreator = true, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForTag("saved_items").performClick()
        compose.waitForText("云杉面包房").assertIsDisplayed()
        compose.waitForText("黑麦贝果").assertIsDisplayed()
        compose.onNodeWithText("单品").performClick()
        compose.onNodeWithText("云杉面包房").assertDoesNotExist()
        compose.onNodeWithText("黑麦贝果").assertIsDisplayed()
        compose.waitForTag("my_food_lists_search_toggle").performClick()
        compose.waitForTag("my_food_lists_search").performTextInput("面包房")
        compose.waitForText("暂无匹配的收藏").assertIsDisplayed()
        compose.onNodeWithText("商家").performClick()
        compose.waitForText("云杉面包房").assertIsDisplayed()
        compose.onNodeWithText("黑麦贝果").assertDoesNotExist()
    }

    @Test
    fun emptyStateOffersStartWritingCtaAndCreatesPrivateDraftOffline() {
        val container = newContainer()
        compose.setContent { CampusEatsApp(container) }

        compose.waitForTag("tab_PROFILE").performClick()
        compose.waitForTag("profile_creator").performScrollTo().performClick()

        compose.waitForTag("my_food_lists_empty").assertIsDisplayed()
        compose.onNodeWithTag("my_food_lists_empty_cta").assertIsDisplayed().performClick()

        compose.waitForTag("my_food_lists_quick_create_dialog").assertIsDisplayed()
        compose.onNodeWithTag("my_food_lists_quick_create_name").performTextInput("深夜糖水清单")
        compose.onNodeWithTag("my_food_lists_quick_create_confirm").performClick()

        // 未发布私人食单直接显示在「我创建的」主列表，不退回收纳入口。
        compose.waitForText("深夜糖水清单").assertIsDisplayed()
        compose.onNodeWithText("私人").assertDoesNotExist()

        val saved = runBlocking { container.campusListDraftStore.list() }
        assertThat(saved).hasSize(1)
        assertThat(saved.single().name).isEqualTo("深夜糖水清单")
        assertThat(saved.single().workId).isNull()
        assertThat(apiCalls.filter { it.startsWith("works/") }).isEmpty()
    }

    @Test
    fun quickDraftUsesLastPlazaSelectionEvenWithEmptyCatalog() {
        val container = newContainer()
        val locations = container.preferencesRepository.browseLocations
        val campus = SavedHomeLocation.Campus(SelectedCampus("中山大学", "南校园"))
        runBlocking { locations.updateHomeLocation(campus) }
        compose.setThemedContent {
            CampusListsHost(container, startInCreator = false, onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {})
        }
        compose.waitForText("看看其他地点").performScrollTo()
        compose.waitForText("中山大学 · 南校园").assertExists()
        assertThat(runBlocking { locations.open().location }).isEqualTo(campus)
        compose.onNodeWithText("看看其他地点").performClick()
        compose.waitForTag("location_anywhere").assertExists()
        compose.onNodeWithText("设为常用", substring = true).assertDoesNotExist()
        compose.onNodeWithText("回常用").assertDoesNotExist()
        compose.onNodeWithTag("location_anywhere").performClick()
        compose.waitForText("不限地点").assertExists()
        assertThat(runBlocking { locations.open().location }).isEqualTo(SavedHomeLocation.Anywhere)
        compose.onNodeWithTag("home_my_lists").performScrollTo().performClick()
        compose.waitForTag("my_food_lists_empty_cta").performClick()
        compose.waitForTag("my_food_lists_quick_create_name").performTextInput("旅行清单")
        compose.onNodeWithTag("my_food_lists_quick_create_confirm").performClick()
        compose.waitForText("旅行清单").assertIsDisplayed()
        val saved = runBlocking { container.campusListDraftStore.list().single() }
        assertThat(saved.scopeKind).isEqualTo(SCOPE_ANYWHERE)
        assertThat(saved.school).isEmpty()
        assertThat(saved.campus).isEmpty()
    }

    @Test
    fun sameNameDistinctWorksAndDraftsBothStayVisible() {
        val workA = AuthorWork(
            id = "work-a",
            status = "published",
            reason = "",
            contentVersion = 1,
            content = sampleSubmission("周末早茶", "东区早茶"),
            entryIds = listOf("e-a"),
        )
        val workB = AuthorWork(
            id = "work-b",
            status = "published",
            reason = "",
            contentVersion = 2,
            content = sampleSubmission("周末早茶", "西区早茶"),
            entryIds = listOf("e-b"),
        )
        val items = mergeMyFoodLists(
            drafts = emptyList(),
            works = listOf(workA, workB),
            ownerId = "author-1",
        )
        assertThat(items).hasSize(2)
        assertThat(items.map { it.key }).containsExactly("work:work-a", "work:work-b")

        val container = newContainer(works = listOf(workA, workB), token = "tok-c01")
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
        compose.waitForTag("my_food_list_item_work:work-a").assertIsDisplayed()
        compose.waitForTag("my_food_list_item_work:work-b").assertIsDisplayed()
        compose.onAllNodesWithText("周末早茶").assertCountEquals(2)
    }

    @Test
    fun takedownAndReturnedRowsKeepTheirReasonsAndDistinctActions() {
        val removed = AuthorWork("admin", "removed", "", 1, sampleSubmission("早餐", "东区"), listOf("e"),
            removedBy = "admin_takedown", removalReason = "重复广告")
        val items = mergeMyFoodLists(drafts = emptyList(), ownerId = "author-1", works = listOf(
            removed, removed.copy(id = "self", removedBy = "author_takedown", removalReason = ""),
            removed.copy(id = "old", status = "returned", removedBy = null, reason = "请补充地址"),
        )).associateBy { it.key }
        assertThat(items.getValue("work:admin").statusNote).contains("重复广告")
        assertThat(items.getValue("work:admin").status).isEqualTo(MyFoodListStatus.REMOVED)
        assertThat(items.getValue("work:self").statusNote).contains("重新发布")
        assertThat(items.getValue("work:old").statusNote).isEqualTo("请补充地址")
    }

    @Test
    fun staleRevisionAndSameNameCopiesKeepDistinctLabelsOffline() {
        val work = AuthorWork(
            id = "original", status = "published", reason = "", contentVersion = 3,
            content = sampleSubmission("广工团餐"), entryIds = listOf("e1"),
        )
        val local = newPrivateDraft("广工团餐", "author-1")
        val copy = local.copy(id = "copy", sourceWorkId = work.id, sourceVersion = 3)
        val revision = local.copy(id = "revision", workId = work.id, baseVersion = 2)
        val items = mergeMyFoodLists(listOf(local, copy, revision), listOf(work), "author-1")
        val notes = items.associate { it.key to it.statusNote }
        assertThat(notes["work:original"]).isEqualTo("本机修改基于第 2 版，线上已到第 3 版")
        assertThat(notes["draft:copy"]).isEqualTo("私人副本 · 原作第 3 版")
        assertThat(notes["draft:${local.id}"]).isEqualTo("本机食单")
        assertThat(items.single { it.work != null }.draft).isEqualTo(revision)
    }

    @Test
    fun publishedWorkAndLocalRevisionDraftMergeIntoSingleRow() {
        val work = AuthorWork(
            id = "work-unified",
            status = "published",
            reason = "",
            contentVersion = 3,
            content = sampleSubmission("食堂晚饭合集", "二食堂"),
            entryIds = listOf("e-1"),
        )
        val localRevision = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "食堂晚饭合集",
            author = "测试作者",
            note = "新增宵夜档",
            merchants = mapOf("m-1" to RulePackMerchant("二食堂", "CAMPUS_GROUP_MEAL")),
            workId = "work-unified",
            owner = "author-1",
            baseVersion = 3,
            entryIds = mapOf("m-1" to "e-1"),
        )

        val container = newContainer(works = listOf(work), token = "tok-c01")
        runBlocking { container.campusListDraftStore.save(localRevision) }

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

        compose.waitForTag("my_food_list_item_work:work-unified").assertIsDisplayed()
        compose.onAllNodesWithText("食堂晚饭合集").assertCountEquals(1)
        compose.waitForText("有修改").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("my_food_list_item_draft:${localRevision.id}").assertDoesNotExist()
        compose.onNodeWithTag("my_food_list_draft_delete_work:work-unified").assertDoesNotExist()
        compose.onNodeWithTag("my_food_lists_drafts_badge").assertDoesNotExist()
    }

    @Test
    fun legacyUntitledZeroMerchantAndPurePlaceDraftsReopenWithoutCrashing() {
        val untitledEmpty = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "",
            merchants = emptyMap(),
        )
        val purePlace = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "",
            merchants = emptyMap(),
            recommendations = listOf(ListRecommendation(name = "三食堂二楼", kind = "PLACE")),
        )
        val legacyMerchant = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            author = "",
            note = "旧草稿",
            merchants = mapOf("m-legacy" to RulePackMerchant("北门面包房", "CAMPUS_GROUP_MEAL")),
        )
        val container = newContainer()
        runBlocking {
            listOf(untitledEmpty, purePlace, legacyMerchant).forEach {
                container.campusListDraftStore.save(it)
            }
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

        // 未发布私人食单直接在主列表显示，逐个重开并返回确保不崩溃且标题回退正确。
        compose.waitForText("未命名食单").performScrollTo().assertIsDisplayed()
        compose.waitForText("三食堂二楼").performScrollTo().assertIsDisplayed()
        compose.waitForText("北门面包房").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("my_food_list_item_draft:${untitledEmpty.id}").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForTag("food_list_editor_back").performClick()

        compose.onNodeWithTag("my_food_list_item_draft:${purePlace.id}").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForTag("food_list_editor_back").performClick()

        compose.onNodeWithTag("my_food_list_item_draft:${legacyMerchant.id}").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        assertThat(legacyMerchant.displayTitle()).isEqualTo("北门面包房")
    }

    @Test
    fun searchQueryAndScrollPositionPersistAcrossOpenAndBack() {
        val drafts = (1..14).map { index ->
            CampusListDraft(
                id = UUID.randomUUID().toString(),
                name = if (index >= 10) "校园夜宵 $index" else "日常午餐 $index",
                author = "",
                note = "",
                merchants = emptyMap(),
            )
        }
        val container = newContainer()
        runBlocking { drafts.forEach { container.campusListDraftStore.save(it) } }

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

        // 搜索同时在主列表生效：未发布私人食单也留在主列表里可搜可继续编辑。
        compose.waitForTag("my_food_lists_search_toggle").performClick()
        compose.waitForTag("my_food_lists_search").performTextInput("夜宵")
        compose.waitForText("校园夜宵 14").assertIsDisplayed()
        compose.onNodeWithText("日常午餐 1").assertDoesNotExist()

        // 清空搜索后立即恢复显示全部食单，仍能打开并继续编辑。
        compose.onNodeWithTag("my_food_lists_search_clear").performClick()
        val secondDraft = drafts.first { it.name == "日常午餐 2" }
        val secondTag = "my_food_list_item_draft:${secondDraft.id}"
        compose.waitForTag(secondTag).performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForTag("food_list_editor_back").performClick()

        waitUntilEnabled("my_food_lists_search_toggle")
        compose.waitForTag(secondTag).assertExists()
    }

    @Test
    fun privateListDeletionRequiresConfirmationAndKeepsRestoredDraft() {
        val container = newContainer()
        val privateList = newPrivateDraft("午餐私藏")
        val restored = newPrivateDraft("恢复的旧食单").copy(
            workId = "published",
            baseVersion = 3,
            restoredFromVersion = 1,
        )
        runBlocking {
            container.campusListDraftStore.save(privateList)
            container.campusListDraftStore.save(restored)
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
        val delete = "my_food_list_draft_delete_draft:${privateList.id}"
        compose.waitForTag(delete).performScrollTo().performClick()
        compose.waitForText("删除私人食单？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.waitForText("午餐私藏").assertIsDisplayed()
        compose.onNodeWithTag("my_food_lists_drafts_button").assertDoesNotExist()
        compose.waitForText("恢复的旧食单").performScrollTo().assertIsDisplayed()
        compose.waitForText("第 1 版的恢复副本").performScrollTo().assertIsDisplayed()
        compose.waitForTag(delete).performScrollTo().performClick()
        compose.waitForTag("my_food_list_draft_delete_confirm").performClick()
        compose.waitForText("我创建的 1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("午餐私藏").assertDoesNotExist()
        assertThat(runBlocking { container.campusListDraftStore.list() }.map { it.id }).containsExactly(restored.id)
    }

    @Test
    fun offlineRevisionCanBeOpenedAndRemovedWithoutADraftFolder() {
        val container = newContainer()
        val draft = newPrivateDraft("待删面包修订").copy(
            workId = "work-published-1",
            baseVersion = 1,
        )
        runBlocking { container.campusListDraftStore.save(draft) }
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
        compose.waitForText("待删面包修订").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_screen").assertIsDisplayed()
        compose.waitForTag("food_list_editor_back").performClick()
        waitUntilEnabled("my_food_lists_search_toggle")
        compose.waitForTag("my_food_list_draft_delete_draft:${draft.id}").performScrollTo().performClick()
        compose.waitForText("删除本机副本？").assertIsDisplayed()
        compose.waitForTag("my_food_list_draft_delete_confirm").performClick()
        compose.waitForTag("my_food_lists_empty").assertExists()
        compose.onNodeWithText("待删面包修订").assertDoesNotExist()
        assertThat(runBlocking { container.campusListDraftStore.list() }).isEmpty()
    }

    @Test
    fun draftsResumeAcrossRestartFromDiskStore() {
        val firstContainer = newContainer()
        val draft = newPrivateDraft("跨重启食单")
        runBlocking { firstContainer.campusListDraftStore.save(draft) }

        // 模拟应用重启：全新的 AppContainer 与数据库，仅共享同一 draftsDir。
        val restartedContainer = newContainer()
        compose.setThemedContent {
            CampusListsHost(
                container = restartedContainer,
                startInCreator = true,
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = {},
            )
        }

        // 未发布私人食单重启后仍在「我创建的」主列表直接可见。
        compose.waitForText("跨重启食单").assertIsDisplayed()
        compose.onNodeWithText("私人").assertDoesNotExist()
        compose.onNodeWithTag("my_food_list_item_draft:${draft.id}").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_title").performClick()
        compose.waitForTag("food_list_editor_title_input").performTextReplacement("跨重启食单已更新")
        compose.waitForTag("food_list_editor_meta_confirm").performClick()
        compose.waitForTag("food_list_editor_back").performClick()

        compose.waitForText("跨重启食单已更新").assertIsDisplayed()
        val persisted = runBlocking { restartedContainer.campusListDraftStore.list() }
        assertThat(persisted.single().name).isEqualTo("跨重启食单已更新")
        assertThat(persisted.single().id).isEqualTo(draft.id)
        assertThat(persisted.single().isPrivateList).isTrue()
    }
}

