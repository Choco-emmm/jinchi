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
                                id = "work-1", school = "大学", campus = "东区", name = "食堂", author = "甲",
                                note = "新生常吃", contentVersion = 2, updated = 1_760_000_000L,
                                schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
                                merchants = listOf(
                                    com.campuseats.campus.CatalogMerchant("e1", "食堂档口"),
                                    com.campuseats.campus.CatalogMerchant("e2", "糖水铺"),
                                ),
                            ),
                            com.campuseats.campus.CatalogWork(
                                id = "work-2", school = "学院", campus = "西区", name = "夜宵", author = "乙",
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

    @Test
    fun discoveryLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        val container = newContainer()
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
