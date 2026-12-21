package com.campuseats.campus

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.merchant.MerchantFeedbackSection
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantFeedbackUiTest {
    @get:Rule val compose = createComposeRule()

    private fun catalogImport(workId: String, entryId: String, version: Int, name: String, author: String) =
        CatalogImport(
            workId, entryId, "local-1", version, "示例大学", "北区", name, author, "{}",
        )

    @Test
    fun multipleListsRequireChoosingTargetAndSubmitOnlySendsListMerchantAndMessage() {
        var sentPath: String? = null
        var sentToken: String? = "unset"
        var sentBody: JsonObject? = null
        val service = CampusListService { path, body, token ->
            sentPath = path
            sentToken = token
            sentBody = body
            buildJsonObject {
                put("id", "feedback-1")
                put("status", "open")
                put("workId", body.getValue("workId"))
                put("entryId", body.getValue("entryId"))
                put("kind", body.getValue("kind"))
                put("message", body.getValue("message"))
                put("workName", "清单乙")
                put("merchantName", "饭团")
            }
        }
        val imports = listOf(
            catalogImport("work-2", "entry-2", 2, "清单乙", "作者乙"),
            catalogImport("work-1", "entry-1", 1, "清单甲", "作者甲"),
        )
        val messages = mutableStateListOf<String>()
        compose.setScrollableThemedContent {
            MerchantFeedbackSection(imports, service) { messages.add(it) }
        }
        compose.waitForNode(hasText("向清单作者反馈"))
        compose.onNodeWithText("这家商家来自 2 份清单", substring = true).assertExists()
        compose.onNodeWithTag("merchant_feedback_open").performScrollTo().performClick()
        compose.waitForNode(hasText("清单乙", substring = true))
        compose.onNodeWithText("作者：作者甲", substring = true).assertExists()
        compose.onNodeWithTag("feedback_submit").assertIsNotEnabled()

        compose.onNodeWithTag("feedback_target_work-1").performClick()
        compose.onNodeWithTag("feedback_kind_supplement").performClick()
        compose.onNodeWithTag("feedback_message").performTextInput("  ￥12 两荤一素，周三不开团  ")
        compose.onNodeWithText("看不到作者的登录邮箱", substring = true).assertExists()
        assertThat(sentPath).isNull()
        compose.onNodeWithTag("feedback_submit").performClick()

        compose.waitForCondition("feedback message callback") { messages.isNotEmpty() }
        assertThat(sentPath).isEqualTo("feedback/submit")
        assertThat(sentToken).isNull()
        val body = sentBody!!
        assertThat(body.keys).containsExactly("workId", "entryId", "kind", "message")
        assertThat(body.getValue("workId").jsonPrimitive.content).isEqualTo("work-1")
        assertThat(body.getValue("entryId").jsonPrimitive.content).isEqualTo("entry-1")
        assertThat(body.getValue("kind").jsonPrimitive.content).isEqualTo("supplement")
        assertThat(body.getValue("message").jsonPrimitive.content).isEqualTo("￥12 两荤一素，周三不开团")
        assertThat(messages).containsExactly("已发送给《清单甲》作者")
        compose.waitForIdle()
        compose.onNodeWithText("向清单作者反馈").assertExists()
        compose.onNodeWithText("发送反馈").assertDoesNotExist()
    }

    @Test
    fun staleListShowsRecoverableErrorAndDoesNotClaimSent() {
        val service = CampusListService { _, _, _ ->
            throw CampusServiceError(404, "not_found")
        }
        val messages = mutableStateListOf<String>()
        compose.setScrollableThemedContent {
            MerchantFeedbackSection(
                listOf(catalogImport("work-1", "entry-1", 1, "清单甲", "")),
                service,
            ) { messages.add(it) }
        }
        compose.onNodeWithTag("merchant_feedback_open").performScrollTo().performClick()
        compose.waitForNode(hasText("反馈给《清单甲》", substring = true))
        compose.onNodeWithTag("feedback_message").performTextInput("改价了")
        compose.onNodeWithTag("feedback_submit").performClick()
        compose.waitForNode(hasText("该清单或商家已更新，请刷新后重试。"))
        assertThat(messages).isEmpty()
        compose.onNodeWithTag("feedback_submit").assertIsEnabled()
    }
}