package com.campuseats.ui.merchant

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.PlatformPackages
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h900dp")
class MerchantTakeoutEntryUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private val port = FakeExternalLaunchPort()
    private lateinit var app: AppContainer

    @Before
    fun setUp() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.prefsScope = scope
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        resources.database = db
        app = AppContainer(
            clock = FakeClock(),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
            externalLaunchPort = port,
        )
    }

    @Test
    fun nameOnly_copyIsExplicit_andGuidedSearchDoesNotRecordPurchase() {
        val profile = runBlocking {
            app.merchantRepository.createMerchant(
                MerchantDraft(name = "青禾小馆", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
            )
        }
        openMerchant("青禾小馆")
        compose.waitForTag("add_channel_button").assertExists()
        assertThat(port.clipboardCopies).isEmpty()
        tap("复制店名")
        assertThat(port.clipboardCopies.single().text).isEqualTo("青禾小馆")
        assertThat(port.launchedPackages).isEmpty()
        tap("复制店名并打开美团")
        assertThat(port.clipboardCopies.map { it.text }).containsExactly("青禾小馆", "青禾小馆")
        assertThat(port.launchedPackages).isEmpty()
        compose.waitForText("前往美团").performClick()
        assertThat(port.launchedPackages).containsExactly(PlatformPackages.MEITUAN)
        backToMerchants()
        runBlocking {
            assertThat(app.merchantRepository.getMerchant(profile.merchant.id)?.channels).isEmpty()
            assertThat(app.groupBuyOrderRepository.observeOrders().first()).isEmpty()
            assertThat(app.mealRecordRepository.observeAllRecords().first()).isEmpty()
            assertThat(app.pantryRepository.observeAll().first()).isEmpty()
        }
    }

    @Test
    fun savedPlatformSurvivesReentry_butSwitchingForOneSearchDoesNotReplaceIt() {
        runBlocking {
            app.preferencesRepository.setCopyGuideDirectJump(true)
            for (name in listOf("青禾小馆", "栗子屋")) {
                app.merchantRepository.createMerchant(
                    MerchantDraft(name = name, supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
                )
            }
        }
        openMerchant("青禾小馆")
        tap("淘宝闪购")
        tap("设为常用平台")
        compose.waitForText("取消常用平台")
        assertThat(port.clipboardCopies).isEmpty()
        backToMerchants()

        tap("栗子屋")
        compose.waitForText("复制店名并打开淘宝闪购")
        tap("美团")
        tap("复制店名并打开美团")
        assertThat(port.launchedPackages).containsExactly(PlatformPackages.MEITUAN)
        assertThat(port.clipboardCopies.single().text).isEqualTo("栗子屋")
        backToMerchants()

        tap("青禾小馆")
        tap("复制店名并打开淘宝闪购")
        assertThat(port.launchedPackages.last()).isEqualTo(PlatformPackages.TAOBAO)
        assertThat(port.clipboardCopies.last().text).isEqualTo("青禾小馆")
        tap("取消常用平台")
        compose.waitForText("设为常用平台")
        backToMerchants()
        tap("栗子屋")
        compose.waitForText("复制店名并打开美团")
    }

    @Test
    fun merchantEntryWinsOverSavedPlatform_andTemporarySearchLeavesItsChannelsIntact() {
        val uri = "imeituan://www.meituan.com/merchant?id=42"
        val configured = runBlocking {
            app.preferencesRepository.setCopyGuideDirectJump(true)
            app.merchantRepository.createMerchant(
                MerchantDraft(name = "栗子屋", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
            )
            app.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "青禾小馆",
                    supplyMode = SupplyMode.DELIVERY,
                    channels = listOf(ChannelEntryDraft(platform = ChannelPlatform.MEITUAN, rawTarget = uri)),
                ),
            )
        }
        openMerchant("栗子屋")
        tap("淘宝闪购")
        tap("设为常用平台")
        compose.waitForText("取消常用平台")
        backToMerchants()

        tap("青禾小馆")
        tap("打开美团店铺")
        assertThat(port.openedUris.single()).isEqualTo(FakeExternalLaunchPort.OpenedUri(uri, PlatformPackages.MEITUAN))
        assertThat(port.clipboardCopies).isEmpty()
        tap("淘宝闪购")
        tap("复制店名并打开淘宝闪购")
        assertThat(port.clipboardCopies.single().text).isEqualTo("青禾小馆")
        assertThat(port.launchedPackages).containsExactly(PlatformPackages.TAOBAO)
        backToMerchants()
        tap("青禾小馆")
        compose.waitForText("打开美团店铺")
        compose.waitForTag("detail_launch_channel_0").assertExists()
        runBlocking {
            assertThat(app.merchantRepository.getMerchant(configured.merchant.id)?.channels).isEqualTo(configured.channels)
        }
    }

    @Test
    fun unusableShopLink_allowsNameSearchWithoutReplacingTheManualEntry() {
        val uri = "tbopen://merchant/42"
        port.packagesMissingUriHandler.add(PlatformPackages.TAOBAO)
        runBlocking {
            app.preferencesRepository.setCopyGuideDirectJump(true)
            app.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "栗子屋",
                    supplyMode = SupplyMode.DELIVERY,
                    channels = listOf(ChannelEntryDraft(platform = ChannelPlatform.TAOBAO_SHANGOU, rawTarget = uri)),
                ),
            )
        }
        openMerchant("栗子屋")
        tap("打开淘宝闪购店铺")
        assertThat(port.openedUris.single().uri).isEqualTo(uri)
        assertThat(port.launchedPackages).isEmpty()
        tap("复制店名并打开淘宝闪购")
        assertThat(port.clipboardCopies.last().text).isEqualTo("栗子屋")
        assertThat(port.launchedPackages).containsExactly(PlatformPackages.TAOBAO)
        compose.waitForTag("detail_launch_channel_0").performScrollTo().assertIsDisplayed().performClick()
        assertThat(port.openedUris.map { it.uri }).containsExactly(uri, uri)
    }

    @Test
    fun missingPlatform_keepsNameAndLetsUserTryAnotherPlatformOrReturn() {
        port.installedPackages.remove(PlatformPackages.MEITUAN)
        runBlocking {
            app.preferencesRepository.setCopyGuideDirectJump(true)
            app.merchantRepository.createMerchant(
                MerchantDraft(name = "青禾小馆", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
            )
        }
        openMerchant("青禾小馆")
        tap("复制店名并打开美团")
        compose.waitForText("已复制店名，未检测到美团")
        assertThat(port.clipboardCopies.single().text).isEqualTo("青禾小馆")
        tap("淘宝闪购")
        tap("复制店名并打开淘宝闪购")
        assertThat(port.launchedPackages).containsExactly(PlatformPackages.MEITUAN, PlatformPackages.TAOBAO).inOrder()
        assertThat(port.clipboardCopies.last().text).isEqualTo("青禾小馆")
        backToMerchants()
    }

    private fun openMerchant(name: String) {
        val store = TestFixtures.newTestDataStore(temp.root, checkNotNull(resources.prefsScope), "takeout.preferences_pb")
        compose.setContent {
            CompositionLocalProvider(LocalTakeoutPreferences provides store) {
                CampusEatsApp(container = app)
            }
        }
        compose.waitForTag("tab_MERCHANTS").performClick()
        tap(name)
    }

    private fun backToMerchants() {
        compose.waitForTag("merchant_detail_back").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForTag("tab_MERCHANTS").assertIsDisplayed()
    }

    private fun tap(text: String) {
        compose.waitForText(text).performScrollTo().assertIsDisplayed().performClick()
    }
}
