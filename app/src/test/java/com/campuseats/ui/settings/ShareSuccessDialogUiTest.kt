package com.campuseats.ui.settings

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.*
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class ShareSuccessDialogUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val code = "I" + "z".repeat(22)
    private val items = listOf(SharedFood(FoodShareKind.BAKERY, "可颂", "面包店"))
    private val creates = AtomicInteger()
    private val port = FakeExternalLaunchPort()

    private fun container(expires: Long = 1760604800L, failure: Exception? = null, failCreate: Boolean = false, entryCount: Int = 1): AppContainer {
        val db = TestFixtures.newInMemoryDb(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        return AppContainer(
            clock = FakeClock(1760000000000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope)),
            externalLaunchPort = port,
            pendingImportsDir = temp.newFolder(),
            privateSharesDir = temp.newFolder(),
            campusListService = CampusListService { route, body, _ ->
                when (route) {
                    "shares/private" -> buildJsonObject {
                        creates.incrementAndGet()
                        if (failCreate) throw IOException()
                        put("code", code)
                        put("management", "s".repeat(43))
                        put("created", 1759999900L)
                        put("expires", expires)
                    }
                    "shares/overview" -> {
                        assertThat(body.getValue("code").jsonPrimitive.content).isEqualTo(code)
                        if (failure != null) throw failure
                        buildJsonObject {
                            put("private", true)
                            putJsonArray("entries") {
                                repeat(entryCount) { i ->
                                    addJsonObject {
                                        put("name", if (i == 0) "可颂" else "推荐 $i")
                                        put("phone", "隐藏联系方式")
                                        put("note", "私人备注")
                                    }
                                }
                            }
                        }
                    }
                    else -> error(route)
                }
            },
        )
    }

    private fun render(dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { content() }
                }
            }
        }
    }

    private fun click(label: String) {
        val matcher = hasText(label) and isEnabled() and hasClickAction()
        compose.waitForNode(matcher)
        val node = compose.onNode(matcher)
        if (!node.isDisplayed()) node.performScrollTo()
        node.assertIsDisplayed().performClick()
    }

    private fun history(container: AppContainer) {
        runBlocking { container.privateShopStore.shareFood(container.campusListService, items, 7) }
        render(true) { MyShares(container, emptyMap(), emptyList()) {} }
        compose.waitForTag("my_shares").performClick()
    }

    @Test fun lightCreationPersistsAndPreviewBackAndCloseNeverSendOrReissue() {
        val container = container()
        render(false) { FoodShareButton(container, items, onMessage = {}) }
        compose.waitForTag("share_food").performClick()
        compose.waitForNode(hasText("生成并复制") and isEnabled())
        compose.onNodeWithText("生成并复制").assertIsDisplayed().performClick()
        compose.waitForText("分享成功").assertExists()
        compose.mainClock.advanceTimeBy(10000)
        compose.waitForText(code).assertExists()
        assertThat(port.clipboardCopies.single().text).isEqualTo(shareMessage(code))
        click("复制口令")
        compose.waitForText("已复制口令").assertExists()
        assertThat(port.clipboardCopies.last().text).isEqualTo(code)
        click("海报预览")
        compose.waitForText("分享海报").assertIsDisplayed()
        compose.onNodeWithText("保存到相册").assertIsDisplayed()
        compose.onNodeWithContentDescription("含分享二维码的海报").assertIsDisplayed().performClick()
        compose.waitForTag("poster_full_width").assertIsDisplayed()
        compose.onNodeWithText("分享海报").assertIsDisplayed()
        compose.onNodeWithContentDescription("含分享二维码的海报").performClick()
        compose.waitForTag("poster_fit").assertIsDisplayed()
        click("返回")
        compose.waitForText(code).assertExists()
        click("关闭")
        compose.waitForIdle()
        assertThat(creates.get()).isEqualTo(1)
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test fun expandedGuideScrollsWithoutMovingActionsAndNextPageStartsFitted() {
        history(container(entryCount = 6))
        click("海报与二维码")
        click("海报预览")
        click("长图攻略")
        compose.waitForText("1 / 2").assertIsDisplayed()
        val save = compose.waitForText("保存当前页").assertIsDisplayed()
        val initial = save.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("含分享二维码的海报").performClick()
        val expanded = compose.waitForTag("poster_full_width")
        expanded.performTouchInput { swipeUp() }
        compose.waitForIdle()
        val range = expanded.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        assertThat(range.value()).isGreaterThan(0f)
        assertThat(save.assertIsDisplayed().fetchSemanticsNode().boundsInRoot).isEqualTo(initial)
        click("下一张")
        compose.waitForText("2 / 2").assertIsDisplayed()
        compose.waitForTag("poster_fit").assertIsDisplayed()
        assertThat(creates.get()).isEqualTo(1)
    }

    @Test fun darkHistoryReusesCodeAndOnlyExplicitForwardSendsCanonicalText() {
        history(container())
        click("海报与二维码")
        compose.waitForText(code).assertExists()
        click("海报预览")
        compose.waitForText("分享海报").assertExists()
        click("返回")
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        click("转发文字")
        val chooser = requireNotNull(shadowOf(app).nextStartedActivity)
        assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
        val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertThat(send.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo(shareMessage(code))
        assertThat(creates.get()).isEqualTo(1)
    }

    @Test fun editedIntroSurvivesChangingPosterStyleAndKeepsOneRecognizableLink() {
        history(container())
        click("海报与二维码")
        compose.waitForTag("share_intro").performScrollTo().performTextReplacement("周末一起吃可颂？")
        click("海报预览")
        click("代表推荐")
        click("长图攻略")
        compose.waitForText("保存到相册").assertIsDisplayed()
        click("返回")
        click("复制全文")
        val text = port.clipboardCopies.last().text
        assertThat(text).startsWith("周末一起吃可颂？")
        assertThat(text).contains(SHARE_URL + code)
        assertThat(shareCodes(text)).containsExactly(code)
        assertThat(text).doesNotContain("隐藏联系方式")
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        click("转发文字")
        val send = shadowOf(app).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertThat(send?.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo(text)
        assertThat(creates.get()).isEqualTo(1)
    }

    @Test fun hostOpensSuccessImmediatelyAndCopyingJustTheLinkDoesNotReopenIt() {
        val container = container()
        runBlocking { container.privateShopStore.shareFood(container.campusListService, items, 7) }
        render(false) { ShareInboxHost(container, true, remember { SnackbarHostState() }) {} }
        compose.runOnIdle { container.copyShare(code) }
        compose.waitForText("分享成功").assertExists()
        click("复制链接")
        assertThat(port.clipboardCopies.last().text).isEqualTo(SHARE_URL + code)
        click("关闭")
        compose.waitForIdle()
        compose.onNodeWithText("分享成功").assertDoesNotExist()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test fun creationFailureKeepsEditorAndDoesNotCopyOrSend() {
        val container = container(failCreate = true)
        render(false) { FoodShareButton(container, items, onMessage = {}) }
        compose.waitForTag("share_food").performClick()
        compose.waitForNode(hasText("生成并复制") and isEnabled())
        compose.onNodeWithText("生成并复制").performClick()
        compose.waitForText("暂时无法完成，请检查网络后重试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("分享成功").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        assertThat(port.clipboardCopies).isEmpty()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test fun expiredHistoryHasNoPosterEntry() {
        history(container(expires = 1760000000L))
        compose.waitForText("重新生成").assertExists()
        compose.onNodeWithText("已过期", substring = true).assertExists()
        compose.onNodeWithText("海报与二维码").assertDoesNotExist()
    }

    @Test fun revokedPreviewBlocksFurtherSending() {
        history(container(failure = CampusServiceError(410, "revoked")))
        click("海报与二维码")
        click("海报预览")
        compose.waitForText("分享已到期或撤销。").assertExists()
        compose.onNodeWithText("分享海报").assertDoesNotExist()
        compose.onNodeWithText("转发文字").assertDoesNotExist()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test fun failedPosterCanReturnToOriginalCode() {
        history(container(failure = IOException()))
        click("海报与二维码")
        click("海报预览")
        compose.waitForText("海报生成失败，请返回后重试。").assertExists()
        click("返回")
        compose.waitForText(code).assertExists()
        assertThat(creates.get()).isEqualTo(1)
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }
}
