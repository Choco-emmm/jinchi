package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.campuseats.notify.NoOpNotificationGateway
import com.campuseats.notify.NotificationGateway
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.OnboardingDraft
import com.campuseats.storage.OnboardingStep
import com.campuseats.storage.WatchSource
import com.campuseats.ui.home.MealGuide
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class GroupMealNotificationSetupUiTest {
    @get:Rule val compose = createComposeRule()
    private val group = WatchSource("g", "m", "午餐群", WatchSourceType.GROUP_CHAT, true, createdAtEpochMillis = 1L)
    private val dm = group.copy(id = "dm", sourceName = "客服", sourceType = WatchSourceType.MERCHANT_DM)
    private val grants = mutableListOf<WatchSource>()
    private var granted = false
    private var needsPost = true
    private var opened = false
    private var appOpened = false
    private val gateway = object : NotificationGateway by NoOpNotificationGateway {
        override fun isPermissionGranted() = granted
        override fun needsReminderPermission() = needsPost
        override fun openAppNotificationSettings(): Boolean {
            appOpened = true
            return true
        }
        override fun openPermissionSettings(): Boolean {
            opened = true
            return true
        }
    }
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun render(groups: List<WatchSource> = listOf(group, dm), dark: Boolean = false) {
        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalDensity provides Density(LocalDensity.current.density, 1.6f),
            ) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Surface {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            GroupSetupContent(gateway, groups, {}) { grants.addAll(it) }
                        }
                    }
                }
            }
        }
    }

    @Test fun boundGroupNeedsExplicitConfirmation() {
        render()
        compose.onNodeWithText("客服").assertDoesNotExist()
        compose.onNodeWithTag("group_setup_confirm").assertIsNotEnabled()
        compose.onNodeWithText("午餐群").performScrollTo().performClick()
        compose.runOnIdle { assertThat(grants).isEmpty() }
        compose.onNodeWithTag("group_setup_confirm").performScrollTo().performClick()
        compose.runOnIdle { assertThat(grants).containsExactly(group) }
    }

    @Test fun noBoundGroupOffersNoAuthorization() {
        render(listOf(dm, group.copy(merchantId = "")))
        compose.onNodeWithText("暂无已绑定", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("group_setup_confirm").assertDoesNotExist()
    }

    @Test fun skipAdvancesWithoutConfirmationAndBackDoesNotRepeatSetup() {
        var saved: OnboardingDraft? = null
        compose.setContent {
            MealGuide(
                initial = MealPlanningPreferences(onboardingCompleted = false),
                draft = OnboardingDraft(sceneOptions = listOf("CAMPUS"), activeStep = OnboardingStep.NOTIFY.name),
                onDraftChange = { saved = it },
                groupSetup = { close ->
                    GroupSetupContent(gateway, listOf(group), close) { grants.addAll(it) }
                },
                onFinish = {}, onRestore = {}, onSkip = {}, onDiscover = {},
                onAddMerchant = {}, onNotify = {}, onModel = {},
            )
        }
        compose.onNodeWithText("午餐群").performScrollTo().performClick()
        compose.onNodeWithTag("group_setup_confirm").assertIsEnabled()
        compose.onNodeWithText("跳过团餐通知设置").performClick()
        compose.runOnIdle {
            assertThat(grants).isEmpty()
            assertThat(saved?.groupSetupSeen).isTrue()
            assertThat(saved?.activeStep).isEqualTo(OnboardingStep.READY.name)
        }
        compose.onNodeWithTag("onboarding_back").performClick()
        compose.onNodeWithText("团餐通知设置").assertDoesNotExist()
    }

    @Test fun deniedPermissionsRefreshIndependentlyOnResume() {
        render()
        compose.onNodeWithText("设置今吃提醒通知").performScrollTo().performClick()
        compose.runOnIdle {
            assertThat(appOpened).isTrue()
            assertThat(opened).isFalse()
        }
        compose.onNodeWithText("设置通知使用权").performScrollTo().performClick()
        compose.runOnIdle {
            assertThat(opened).isTrue()
            granted = true
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.onNodeWithText("通知使用权已开启").assertExists()
        compose.onNodeWithText("今吃缺少发送通知权限", substring = true).assertExists()
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            needsPost = false
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.onNodeWithText("无需申请发送通知权限", substring = true).assertExists()
        compose.onNodeWithText("无法核实微信设置", substring = true).assertExists()
    }

    private fun checkLayout(dark: Boolean) {
        render(dark = dark)
        listOf("检查微信系统通知", "设置通知使用权", "设置今吃提醒通知", "午餐群", "确认屏蔽所选群").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun narrowLargeFontLight() = checkLayout(false)
    @Test fun narrowLargeFontDark() = checkLayout(true)
}
