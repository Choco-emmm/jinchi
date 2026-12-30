package com.campuseats.ui.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import com.campuseats.ui.place.DirectoryHeader
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.ChannelPlatform
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.ui.theme.CampusEatsTheme
import com.campuseats.update.AppVersion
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * A13 同校清单发现 / 导入预览视觉证据：Robolectric 原生绘制浅色 / 深色、360 / 320 dp。
 * 截图落到 build/reports/campus-lists/，再由汇报流程复制到 s475-proof/490/。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class CampusListsVisualProofTest {

    private val composeRule = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, composeRule, temp)

    private fun newContainer(): AppContainer {
        val db = TestFixtures.newInMemoryDb(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.database = db
        resources.prefsScope = scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = { path, _, _ ->
                when (path) {
                    "catalog" -> buildJsonObject {
                        put("works", Json.encodeToJsonElement(listOf(
                            com.campuseats.campus.CatalogWork(
                                id = "work-1", school = "广工", campus = "大学城校区", name = "广工团餐大全", author = "小满", note = "新生常吃",
                                contentVersion = 2, updated = 1_760_000_000L,
                                schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
                                merchants = listOf(
                                    com.campuseats.campus.CatalogMerchant("e1", "泰岛蛋"),
                                    com.campuseats.campus.CatalogMerchant("e2", "妈妈的味道"),
                                    com.campuseats.campus.CatalogMerchant("e3", "青禾好食"),
                                ),
                                items = listOf(
                                    com.campuseats.campus.CatalogEntry(
                                        id = "e1", name = "泰岛蛋", canteen = "三饭", floor = "二楼",
                                        recommendedDish = com.campuseats.storage.backup.RecommendedDish(
                                            name = "泰式打抛饭", price = "¥12", location = "三饭二楼", reason = "锅气足",
                                        ),
                                    ),
                                    com.campuseats.campus.CatalogEntry(
                                        id = "e2", name = "妈妈的味道", canteen = "三饭", stall = "南门",
                                        recommendedDish = com.campuseats.storage.backup.RecommendedDish(
                                            name = "番茄牛腩饭", price = "¥15", location = "南门档口", reason = "分量大",
                                        ),
                                    ),
                                    com.campuseats.campus.CatalogEntry(
                                        id = "e3", name = "青禾好食", canteen = "二饭", floor = "一楼",
                                        recommendedDish = com.campuseats.storage.backup.RecommendedDish(
                                            name = "鸡腿饭", price = "¥14", location = "二饭一楼", reason = "排队快",
                                        ),
                                    ),
                                ),
                            ),
                            com.campuseats.campus.CatalogWork(
                                id = "work-2", school = "广工", campus = "大学城校区", name = "夜宵", author = "乙",
                                note = "", contentVersion = 1, updated = 1_760_000_000L,
                                schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
                                merchants = listOf(com.campuseats.campus.CatalogMerchant("o1", "烧烤摊")),
                            ),
                        )))
                    }
                    else -> error("unexpected path $path")
                }
            },
            pendingImportsDir = temp.root.resolve("pending"),
            currentVersion = AppVersion.current,
        )
    }

    private fun capture(view: View, name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/campus-lists/$name.png")
            target.parentFile!!.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    private fun awaitDiscoveryCard() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("campus_guide_card_work-1").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun workDetailLight360() {
        lateinit var view: View
        val container = newContainer()
        runBlocking { container.preferencesRepository.setPreferredCampus("广工", "大学城校区") }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = false) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        DirectoryHeader(
                            places = false, onSwitch = {}, onBack = null, actions = emptyList(),
                            onOpenLists = {}, onOpenCanteens = {}, onWriteList = {},
                        )
                        CampusListsHost(
                            container = container, startInCreator = false, embedded = true,
                            onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                        )
                    }
                }
            }
        }
        awaitDiscoveryCard()
        composeRule.onNodeWithTag("campus_guide_card_work-1").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("campus_detail_back").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader_import_all").assertIsDisplayed()
        composeRule.onNodeWithText("食单详情").assertDoesNotExist()
        composeRule.onNodeWithTag("reader_author").assertIsDisplayed()
        capture(view, "work-detail-light-360")
        composeRule.onNodeWithTag("reader_actions_shop:e1").performScrollTo().performClick()
        composeRule.onNodeWithTag("reader_more_e1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("reader_actions_shop:e1").performScrollTo().performClick()
        composeRule.onNodeWithText("排队快").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("campus_detail_back").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_import_all").assertIsDisplayed()
        capture(view, "work-detail-scrolled-light-360")
        composeRule.onNodeWithTag("reader_pick").performClick()
        composeRule.onNodeWithText("青禾好食").performScrollTo().performClick()
        composeRule.onNodeWithText("预览差异（1 家）").assertIsDisplayed()
    }

    @Test
    fun discoveryLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer()
        runBlocking { container.preferencesRepository.setPreferredCampus("广工", "大学城校区") }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        DirectoryHeader(
                            places = false,
                            onSwitch = {},
                            onBack = null,
                            actions = emptyList(),
                            onOpenLists = {},
                            onOpenCanteens = {},
                            onWriteList = {},
                        )
                        CampusListsHost(
                            container = container, startInCreator = false, embedded = true,
                            onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                        )
                    }
                }
            }
        }
        awaitDiscoveryCard()
        capture(view, "discovery-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "discovery-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun discoveryLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer()
        runBlocking { container.preferencesRepository.setPreferredCampus("广工", "大学城校区") }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        DirectoryHeader(
                            places = false,
                            onSwitch = {},
                            onBack = null,
                            actions = emptyList(),
                            onOpenLists = {},
                            onOpenCanteens = {},
                            onWriteList = {},
                        )
                        CampusListsHost(
                            container = container, startInCreator = false, embedded = true,
                            onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
                        )
                    }
                }
            }
        }
        awaitDiscoveryCard()
        capture(view, "discovery-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "discovery-dark-320")
    }

    @Test
    fun previewLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer()
        val pack = previewPack()
        val preview = runBlocking {
            container.backupService.previewTemplate(pack, com.campuseats.storage.backup.MatchCampus("大学", "东区"))
        }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                RulePackImportPreviewScreen(
                    preview = preview,
                    selectedIds = preview.selectableIds,
                    onToggle = {},
                    onCancel = {},
                    onConfirm = {},
                    onDecide = { _, _ -> },
                )
            }
        }
        capture(view, "preview-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "preview-dark-360")
    }

    private fun previewPack(): RulePack = RulePackCatalog(
        listOf(
            RulePackChoice("m1", RulePackMerchant(
                "食堂档口", "CAMPUS_GROUP_MEAL",
                channels = listOf(RulePackChannel(ChannelPlatform.WEIDIAN, "正门店", "https://example.com/canteen")),
                ruleNote = "只在上课日发团",
            ), emptyList()),
            RulePackChoice("m2", RulePackMerchant(
                "糖水铺", "DELIVERY", ruleNote = "甜品可备注糖度", pickupPoints = listOf("东门"),
            ), emptyList()),
        ),
        updatedAtEpochMillis = 1,
    ).preview(
        setOf("m1", "m2"),
        name = "食堂清单", author = "甲", note = "新生常吃",
    )

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun previewLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer()
        val pack = previewPack()
        val preview = runBlocking {
            container.backupService.previewTemplate(pack, com.campuseats.storage.backup.MatchCampus("大学", "东区"))
        }
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                RulePackImportPreviewScreen(
                    preview = preview,
                    selectedIds = preview.selectableIds,
                    onToggle = {},
                    onCancel = {},
                    onConfirm = {},
                    onDecide = { _, _ -> },
                )
            }
        }
        capture(view, "preview-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "preview-dark-320")
    }
}
