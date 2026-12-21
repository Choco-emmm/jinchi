package com.campuseats.campus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.ContactReportSection
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContactReportUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun guestCanSubmitAppReportCheckSupplementAndViewVerifiedResultWithoutAuthorLogin() {
        var submittedBody: JsonObject? = null
        var submittedToken: String? = "unexpected"
        var lastStatusToken: String? = null
        var lastSupplementNote: String? = null
        var reportStatus = ContactReportStatus.SUBMITTED
        var reportReason = ""
        var reportNextStep = ""
        var supplementCount = 0

        val service = CampusListService { path, body, token ->
            when (path) {
                "catalog" -> {
                    assertThat(token).isNull()
                    buildJsonObject {
                        put(
                            "works",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("id", "work-east")
                                        put("school", "示例大学")
                                        put("campus", "东区")
                                        put("name", "东区合集")
                                        put("author", "小林")
                                        put("contentVersion", 1)
                                        put("contactMerchantCount", 1)
                                        put(
                                            "merchants",
                                            JsonArray(
                                                listOf(
                                                    buildJsonObject {
                                                        put("id", "entry-east")
                                                        put("name", "老张轻食")
                                                        put("hasContacts", true)
                                                    },
                                                ),
                                            ),
                                        )
                                    },
                                    buildJsonObject {
                                        put("id", "work-west")
                                        put("school", "示例大学")
                                        put("campus", "西区")
                                        put("name", "西区合集")
                                        put("author", "小陈")
                                        put("contentVersion", 1)
                                        put("contactMerchantCount", 1)
                                        put(
                                            "merchants",
                                            JsonArray(
                                                listOf(
                                                    buildJsonObject {
                                                        put("id", "entry-west")
                                                        put("name", "老张轻食")
                                                        put("hasContacts", true)
                                                    },
                                                ),
                                            ),
                                        )
                                    },
                                ),
                            ),
                        )
                    }
                }
                "reports/submit" -> {
                    submittedBody = body
                    submittedToken = token
                    buildJsonObject {
                        put("id", "rep-1")
                        put("receiptToken", "receipt-secret-1")
                        put("status", reportStatus.wire)
                        put("source", body.getValue("source").jsonPrimitive.content)
                        put("workId", body.getValue("workId").jsonPrimitive.content)
                        put("workName", "东区合集")
                        put("school", "示例大学")
                        put("campus", "东区")
                        put("entryId", body.getValue("entryId").jsonPrimitive.content)
                        put("merchantName", "老张轻食")
                        put("claim", body.getValue("claim").jsonPrimitive.content)
                        put("reason", "")
                        put("nextStep", "")
                        put("supplementCount", 0)
                    }
                }
                "reports/status" -> {
                    lastStatusToken = token
                    if (token != "receipt-secret-1") throw CampusServiceError(403, "forbidden")
                    buildJsonObject {
                        put("id", "rep-1")
                        put("status", reportStatus.wire)
                        put("source", "app")
                        put("workId", "work-east")
                        put("workName", "东区合集")
                        put("school", "示例大学")
                        put("campus", "东区")
                        put("entryId", "entry-east")
                        put("merchantName", "老张轻食")
                        put("reason", reportReason)
                        put("nextStep", reportNextStep)
                        put("supplementCount", supplementCount)
                    }
                }
                "reports/supplement" -> {
                    if (token != "receipt-secret-1") throw CampusServiceError(403, "forbidden")
                    lastSupplementNote = body.getValue("note").jsonPrimitive.content
                    supplementCount += 1
                    reportStatus = ContactReportStatus.SUBMITTED
                    reportReason = ""
                    reportNextStep = ""
                    buildJsonObject {
                        put("id", "rep-1")
                        put("status", reportStatus.wire)
                        put("source", "app")
                        put("workId", "work-east")
                        put("workName", "东区合集")
                        put("school", "示例大学")
                        put("campus", "东区")
                        put("entryId", "entry-east")
                        put("merchantName", "老张轻食")
                        put("reason", "")
                        put("nextStep", "")
                        put("supplementCount", supplementCount)
                    }
                }
                else -> error("unexpected route: $path")
            }
        }

        compose.setScrollableThemedContent {
            ContactReportSection(service = service)
        }

        compose.waitForNode(hasText("东区合集", substring = true))
        compose.onNodeWithText("东区合集", substring = true).performScrollTo().performClick()
        compose.waitForNode(hasText("老张轻食", substring = true))
        compose.onNodeWithText("老张轻食", substring = true).performScrollTo().performClick()

        // Ordinary data correction cannot enter the report flow.
        compose.onNodeWithText("普通资料纠错或补充").performScrollTo().performClick()
        compose.waitForNode(hasText("普通资料纠错不进入举报流程", substring = true))
        compose.onNodeWithTag("report_submit").assertDoesNotExist()
        assertThat(submittedBody).isNull()

        // Switch back to stop sharing and submit from App without author login.
        compose.onNodeWithText("商家要求停止分享联系方式").performScrollTo().performClick()
        compose.onNodeWithTag("report_name").performScrollTo().performTextInput("张老板")
        compose.onNodeWithTag("report_contact").performScrollTo().performTextInput("13900009999")
        compose.onNodeWithTag("report_claim").performScrollTo().performTextInput("要求停止分享东区店微信号")
        compose.onNodeWithTag("report_evidence").performScrollTo().performTextInput("门店营业执照说明")
        compose.onNodeWithTag("report_submit").performScrollTo().performClick()

        compose.waitForNode(hasText("已受理，待核实", substring = true))
        assertThat(submittedToken).isNull()
        assertThat(submittedBody!!.getValue("source").jsonPrimitive.content).isEqualTo("app")
        assertThat(submittedBody!!.getValue("kind").jsonPrimitive.content).isEqualTo("stop_sharing")
        assertThat(submittedBody!!.getValue("workId").jsonPrimitive.content).isEqualTo("work-east")
        assertThat(submittedBody!!.getValue("entryId").jsonPrimitive.content).isEqualTo("entry-east")

        // Admin requests supplement -> reporter queries and submits supplement.
        reportStatus = ContactReportStatus.NEEDS_SUPPLEMENT
        reportReason = "请补充门店招牌照片说明"
        reportNextStep = "补充材料后将继续核实"
        compose.onNodeWithTag("report_lookup_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("待补充材料", substring = true))
        compose.onNodeWithText("请补充门店招牌照片说明", substring = true).assertExists()
        assertThat(lastStatusToken).isEqualTo("receipt-secret-1")

        compose.onNodeWithTag("report_supplement_note").performScrollTo().performTextInput("已核对门店招牌与微信归属")
        compose.onNodeWithTag("report_supplement_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("已补充材料 1 次", substring = true))
        assertThat(lastSupplementNote).isEqualTo("已核对门店招牌与微信归属")

        // Admin verifies and immediately disables the selected contact field -> reporter sees disabled & brief reason.
        reportStatus = ContactReportStatus.DISABLED
        reportReason = "已核实请求人与涉事联系方式关系"
        reportNextStep = "该单项联系方式已停止在线分发，作者可修订或申请复核"
        compose.onNodeWithTag("report_lookup_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("已停用", substring = true))
        compose.onNodeWithText("已核实请求人与涉事联系方式关系", substring = true).assertExists()
        compose.onNodeWithText("该单项联系方式已停止在线分发，作者可修订或申请复核", substring = true).assertExists()
        compose.onNodeWithTag("report_supplement_submit").assertDoesNotExist()

        // Author appeal approved -> brief restored result, still no contact or reporter internals.
        reportStatus = ContactReportStatus.RESTORED
        reportReason = "经复核恢复在线分发"
        reportNextStep = "联系方式已恢复公开"
        compose.onNodeWithTag("report_lookup_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("复核后已恢复", substring = true))
        compose.onNodeWithTag("report_supplement_submit").assertDoesNotExist()
    }

    @Test
    fun rejectedReportAndUnauthorizedReceiptTokenShowClearFeedback() {
        val service = CampusListService { path, _, token ->
            when (path) {
                "catalog" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "reports/status" -> {
                    if (token != "valid-token") throw CampusServiceError(403, "forbidden")
                    buildJsonObject {
                        put("id", "rep-2")
                        put("status", ContactReportStatus.REJECTED.wire)
                        put("source", "app")
                        put("workId", "work-1")
                        put("workName", "午餐合集")
                        put("school", "示例大学")
                        put("campus", "北区")
                        put("entryId", "entry-1")
                        put("merchantName", "老张轻食")
                        put("reason", "证明材料与商家信息不符")
                        put("nextStep", "如为资料纠错请在商家详情向作者反馈")
                        put("supplementCount", 0)
                    }
                }
                else -> error("unexpected route: $path")
            }
        }

        compose.setScrollableThemedContent {
            ContactReportSection(service = service)
        }

        compose.onNodeWithTag("report_lookup_id").performScrollTo().performTextInput("rep-2")
        compose.onNodeWithTag("report_lookup_token").performScrollTo().performTextInput("valid-token")
        compose.onNodeWithTag("report_lookup_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("已驳回", substring = true))
        compose.onNodeWithText("证明材料与商家信息不符", substring = true).assertExists()
        compose.onNodeWithText("如为资料纠错请在商家详情向作者反馈", substring = true).assertExists()
        compose.onNodeWithTag("report_supplement_submit").assertDoesNotExist()

        // Invalid / other role token is rejected cleanly without displaying prior result.
        compose.onNodeWithTag("report_lookup_token").performScrollTo().performTextReplacement("other-person-token")
        compose.onNodeWithTag("report_lookup_submit").performScrollTo().performClick()
        compose.waitForNode(hasText("受理编号或查询回执码无效", substring = true))
        compose.onNodeWithText("证明材料与商家信息不符", substring = true).assertDoesNotExist()
    }
}
