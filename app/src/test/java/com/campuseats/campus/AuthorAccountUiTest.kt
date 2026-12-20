package com.campuseats.campus

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.AuthorAccountSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class AuthorAccountUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val directory = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, directory)

    @Test
    fun guestCanRetryCodeRenameAndSwitchAccountsEvenIfOfflineDuringLogout() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.prefsScope = scope
        val container = AppContainer(
            clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS),
            database = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
                .also { resources.database = it },
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(directory.root, scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = CampusListService { path, body, token ->
                buildJsonObject {
                    when (path) {
                        "auth/code" -> Unit
                        "auth/login" -> {
                            if (body["code"]?.jsonPrimitive?.content != "234567") {
                                throw CampusServiceError(400, "invalid_code")
                            }
                            val first = body["email"]?.jsonPrimitive?.content == "alice@example.org"
                            put("id", if (first) "1" else "2")
                            put("nickname", if (first) "作者甲" else "作者乙")
                            put("token", if (first) "alice-token" else "bob-token")
                        }
                        "auth/rename" -> {
                            if (token != "alice-token") throw CampusServiceError(401, "login_required")
                            put("id", "1")
                            put("nickname", body.getValue("nickname"))
                        }
                        "auth/logout" -> throw IOException()
                        else -> error("Unexpected request")
                    }
                }
            },
        )
        compose.setScrollableThemedContent { AuthorAccountSection(container) }
        fun enter(field: String, value: String) {
            compose.onNodeWithTag(field).performScrollTo().performTextReplacement(value)
        }
        fun click(label: String) {
            compose.onNodeWithText(label).performScrollTo().performClick()
        }
        compose.onNodeWithTag("author_account").performClick()
        enter("author_email", "alice@example.org")
        click("发送验证码")
        compose.waitForNode(hasText("验证码已发送", substring = true))
        enter("author_code", "111111")
        click("注册或登录")
        compose.waitForNode(hasText("验证码错误或已过期", substring = true))
        enter("author_code", "234567")
        click("注册或登录")
        compose.waitForNode(hasText("作者甲"))
        enter("author_nickname", "食堂常客")
        click("保存昵称")
        compose.waitForNode(hasText("昵称已保存"))
        click("退出登录")
        compose.waitForNode(hasText("已退出登录"))
        compose.onNodeWithText("食堂常客").assertDoesNotExist()
        enter("author_email", "bob@example.org")
        enter("author_code", "234567")
        click("注册或登录")
        compose.waitForNode(hasText("作者乙"))
        compose.onNodeWithText("食堂常客").assertDoesNotExist()
        compose.onNodeWithText("bob@example.org").assertDoesNotExist()
    }
}
