package com.campuseats.ui.groupbuy

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.ChannelLauncher
import com.campuseats.core.PlatformPackages
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.TestScope
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExternalReturnConfirmTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var clock: FakeClock
    private lateinit var port: FakeExternalLaunchPort
    private lateinit var launcher: ChannelLauncher
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var coordinator: ExternalReturnConfirmCoordinator
    private lateinit var guide: ChannelGuideCoordinator
    private val messages = mutableListOf<String>()

    private val wechatGroupEntry = ChannelEntry(
        id = "c1",
        merchantId = "m1",
        platform = ChannelPlatform.WECHAT_GROUP,
        label = "午餐群",
        rawTarget = "交大午餐接龙群",
        isPreferred = true,
        createdAtEpochMillis = 0L,
    )

    private val secondEntry = ChannelEntry(
        id = "c2",
        merchantId = "m2",
        platform = ChannelPlatform.WECHAT_GROUP,
        label = "晚餐群",
        rawTarget = "南门晚餐接龙群",
        isPreferred = true,
        createdAtEpochMillis = 0L,
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clock = FakeClock(1_760_000_000_000L, ZoneId.of("Asia/Shanghai"))
        port = FakeExternalLaunchPort()
        launcher = ChannelLauncher(port)
        prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), TestScope()))
        coordinator = ExternalReturnConfirmCoordinator(clock)
        messages.clear()
        guide = ChannelGuideCoordinator(
            launcher = launcher,
            preferences = prefs,
            scope = TestScope(),
            onMessage = { messages += it },
        )
    }

    @Test
    fun directLaunchSuccess_backgroundAndForeground_promptsOnceWithMerchantAndMealSlot() {
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "阿婆拌面",
            skipGuide = true,
            onLaunched = {
                coordinator.arm(
                    activityId = "a1",
                    merchantName = "阿婆拌面",
                    mealSlotLabel = "午餐",
                    alreadyJoined = false,
                )
            },
        )

        // Not yet backgrounded: foreground callback must not trigger prompt early.
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()

        coordinator.onBackground()
        coordinator.onForeground()

        val prompt = coordinator.prompt
        assertThat(prompt).isNotNull()
        assertThat(prompt!!.activityId).isEqualTo("a1")
        assertThat(prompt.merchantName).isEqualTo("阿婆拌面")
        assertThat(prompt.mealSlotLabel).isEqualTo("午餐")

        // Dismiss and receive repeated foreground callbacks: never re-prompts.
        coordinator.dismiss()
        assertThat(coordinator.prompt).isNull()
        coordinator.onBackground()
        coordinator.onForeground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()
    }

    @Test
    fun ordinaryBackgrounding_withoutExternalLaunch_neverPrompts() {
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()
    }

    @Test
    fun guideDialogCancelled_neverPromptsOnReturn() {
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "阿婆拌面",
            skipGuide = false,
            onLaunched = {
                coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
            },
        )
        assertThat(guide.pendingGuide).isNotNull()

        guide.dismiss()
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()
    }

    @Test
    fun launchFailureOrAppNotInstalled_neverPromptsOnReturn() {
        port.installedPackages.remove(PlatformPackages.WECHAT)
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "阿婆拌面",
            skipGuide = true,
            onLaunched = {
                coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
            },
        )
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()

        // Also test guide-confirmed failure path when WeChat is missing.
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "阿婆拌面",
            skipGuide = false,
            onLaunched = {
                coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
            },
        )
        guide.confirm()
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()
    }

    @Test
    fun consecutiveLaunchesForDifferentActivities_neverCrossTalk() {
        // First activity launches successfully.
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "第一家",
            skipGuide = true,
            onLaunched = {
                coordinator.arm("a1", "第一家", "午餐", alreadyJoined = false)
            },
        )
        // Before returning, user triggers second activity launch which overwrites the armed slot.
        guide.launchChannel(
            entry = secondEntry,
            merchantName = "第二家",
            skipGuide = true,
            onLaunched = {
                coordinator.arm("a2", "第二家", "晚餐", alreadyJoined = false)
            },
        )

        coordinator.onBackground()
        coordinator.onForeground()

        assertThat(coordinator.prompt?.activityId).isEqualTo("a2")
        assertThat(coordinator.prompt?.merchantName).isEqualTo("第二家")
        assertThat(coordinator.prompt?.mealSlotLabel).isEqualTo("晚餐")

        // Second activity opens a guide dialog while prompt for a2 is visible, then user cancels:
        // stale callback from earlier launch must never fire.
        guide.launchChannel(
            entry = wechatGroupEntry,
            merchantName = "第一家",
            skipGuide = false,
            onLaunched = {
                coordinator.arm("a1", "第一家", "午餐", alreadyJoined = false)
            },
        )
        guide.dismiss()
        // Calling a plain launch without callback must also clear any previous pending callback.
        guide.launchChannel(entry = secondEntry, merchantName = "第二家", skipGuide = true)
        coordinator.dismiss()
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()
    }

    @Test
    fun alreadyJoinedActivity_isNeverArmedOrPromptedOnReturn() {
        coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = true)
        coordinator.onBackground()
        coordinator.onForeground()
        assertThat(coordinator.prompt).isNull()

        // Even if armed before joining, marking joined before foreground cancels the prompt.
        coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
        coordinator.onBackground()
        coordinator.onForeground(isAlreadyJoined = { it == "a1" })
        assertThat(coordinator.prompt).isNull()
    }
}
