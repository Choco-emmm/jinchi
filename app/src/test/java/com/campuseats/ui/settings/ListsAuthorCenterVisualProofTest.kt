package com.campuseats.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.ui.place.DirectoryHeader
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.FeedbackItem
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.ui.lists.FoodListCoverTheme
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.ChannelPlatform
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.theme.CampusEatsTheme
import com.campuseats.update.AppVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import com.campuseats.campus.forReview
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * A15 清单管理与创作中心视觉证据：Robolectric 原生绘制浅色 / 深色、360 / 320 dp。
 * 截图落到 build/reports/a15-lists-author/，再由汇报流程复制到 s475-proof/492/。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ListsAuthorCenterVisualProofTest {

    private val composeRule = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, composeRule, temp)

    private fun newContainer(service: CampusListService): AppContainer {
        val db = TestFixtures.newInMemoryDb(androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.database = db
        resources.prefsScope = scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = FakeSecretStore(),
            campusDraftsDir = temp.root.resolve("drafts"),
            campusSyncDir = temp.root.resolve("sync"),
        )
    }

    private fun emptyService() = CampusListService { path, _, _ ->
        when (path) {
            "catalog" -> buildJsonObject { put("works", JsonArray(emptyList())) }
            "catalog/notices" -> buildJsonObject { put("notices", JsonArray(emptyList())) }
            else -> buildJsonObject { put("works", JsonArray(emptyList())) }
        }
    }

    private fun seedCreatorDrafts(container: AppContainer) {
        val samples = listOf(
            Triple("广工夜宵", FoodListCoverTheme.STICKER_COLLAGE, listOf("烧烤摊" to "烤鸡腿", "糖水铺" to "芋圆糖水")),
            Triple("三饭午餐", FoodListCoverTheme.WRAPPING_PAPER, listOf("泰岛蛋" to "泰式打抛饭", "妈妈的味道" to "番茄牛腩饭")),
            Triple("轻食外卖", FoodListCoverTheme.MENU_CHALKBOARD, listOf("青禾好食" to "鸡腿饭", "沙拉站" to "牛油果沙拉")),
            Triple("周边小吃", FoodListCoverTheme.RETRO_POSTER, listOf("南门肠粉" to "蛋肠", "阿婆糖水" to "芝麻糊")),
        )
        runBlocking {
            samples.forEachIndexed { index, (name, theme, shops) ->
                val merchants = shops.mapIndexed { i, (shop, dish) ->
                    "m$i" to RulePackMerchant(
                        name = shop,
                        supplyMode = "CAMPUS_GROUP_MEAL",
                        recommendedDish = RecommendedDish(name = dish, price = "¥15"),
                    )
                }.toMap()
                container.campusListDraftStore.save(
                    CampusListDraft(
                        id = "00000000-0000-0000-0000-00000000000$index",
                        name = name,
                        author = "小满",
                        note = "",
                        merchants = merchants,
                        school = "广工",
                        campus = "大学城校区",
                        cover = ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = theme),
                    ),
                )
            }
        }
    }

    private fun capture(view: View, name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/a15-lists-author/$name.png")
            target.parentFile!!.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun creatorLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer(emptyService())
        seedCreatorDrafts(container)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        DirectoryHeader(
                            places = false, onSwitch = {}, onBack = null, actions = emptyList(),
                            onOpenLists = {}, onOpenCanteens = {}, onWriteList = {},
                        )
                        CampusListsHost(
                            container = container, startInCreator = true, startSection = "create", embedded = true,
                            onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForNode(androidx.compose.ui.test.hasText("还没有公开发布的食单"))
        capture(view, "creator-light-360")
        composeRule.onNodeWithTag("my_food_lists_open_drafts").performClick()
        composeRule.waitForTag("my_food_lists_drafts_list")
        composeRule.waitForNode(androidx.compose.ui.test.hasText("广工夜宵"))
        composeRule.onNodeWithText("关闭").performClick()
        composeRule.runOnIdle { dark = true }
        capture(view, "creator-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun creatorLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer(emptyService())
        seedCreatorDrafts(container)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        DirectoryHeader(
                            places = false, onSwitch = {}, onBack = null, actions = emptyList(),
                            onOpenLists = {}, onOpenCanteens = {}, onWriteList = {},
                        )
                        CampusListsHost(
                            container = container, startInCreator = true, startSection = "create", embedded = true,
                            onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForNode(androidx.compose.ui.test.hasText("还没有公开发布的食单"))
        capture(view, "creator-light-320")
        composeRule.onNodeWithTag("my_food_lists_open_drafts").performClick()
        composeRule.waitForTag("my_food_lists_drafts_list")
        composeRule.waitForNode(androidx.compose.ui.test.hasText("广工夜宵"))
        composeRule.onNodeWithText("关闭").performClick()
        composeRule.runOnIdle { dark = true }
        capture(view, "creator-dark-320")
    }

    @Test
    fun importedLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer(emptyService())
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                CampusListsHost(
                    container = container, startInCreator = false, startSection = "imported",
                    onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                )
            }
        }
        capture(view, "imported-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "imported-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun importedLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer(emptyService())
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                CampusListsHost(
                    container = container, startInCreator = false, startSection = "imported",
                    onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                )
            }
        }
        capture(view, "imported-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "imported-dark-320")
    }

    private fun draftCatalog(): RulePackCatalog {
        val shop = RulePackMerchant(
            name = "柳园早茶", supplyMode = "CAMPUS_GROUP_MEAL",
            channels = listOf(RulePackChannel(ChannelPlatform.WEIDIAN, "正门店", "https://example.com/tea")),
            ruleNote = "只在上课日发团",
        )
        val other = RulePackMerchant("另一家", "DELIVERY")
        return RulePackCatalog(
            listOf(RulePackChoice("a", shop, emptyList()), RulePackChoice("b", other, emptyList())),
            1_760_000_000L,
        )
    }

    @Test
    fun draftLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                RulePackExportScreen(catalog = draftCatalog(), onCancel = {}, onSave = {}, onShare = {})
            }
        }
        capture(view, "draft-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "draft-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun draftLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                RulePackExportScreen(catalog = draftCatalog(), onCancel = {}, onSave = {}, onShare = {})
            }
        }
        capture(view, "draft-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "draft-dark-320")
    }

    @Test
    fun feedbackLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL", ruleNote = "原有规则")
        val draft = CampusListDraft(
            "draft-1", "午餐", "作者", "简介",
            mapOf("local-a" to shop), "学校", "校区", workId = "work-1", owner = "1",
        )
        val work = AuthorWork(
            "work-1", "published", "", 2,
            draft.forReview("作者").copy(merchants = listOf(shop)), listOf("local-a"),
        )
        val items = listOf(
            FeedbackItem(
                id = "f1", workId = "work-1", entryId = "local-a", kind = "correction",
                message = "截单时间应为 20:30", status = "open", workName = "午餐",
                merchantName = "饭团", workVersion = 2, created = 100,
            ),
        )
        val account = AuthorAccount(CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject { put("id", "1"); put("nickname", "作者"); put("token", "token") }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", true); put("restrictions", JsonArray(emptyList()))
                }
                "works/feedback" -> buildJsonObject { put("feedback", Json.encodeToJsonElement(items)) }
                else -> error("unexpected route: $path")
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    PublicationSection(account, emptyList(), onEdit = {}, onLogin = {})
                }
            }
        }
        composeRule.waitForNode(androidx.compose.ui.test.hasText("截单时间应为 20:30"))
        capture(view, "feedback-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "feedback-dark-360")
    }
}
