package com.campuseats.ui.lists

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.RestorePart
import com.campuseats.campus.Submission
import com.campuseats.campus.WorkComparison
import com.campuseats.campus.WorkVersion
import com.campuseats.campus.WorkVersionDiff
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForText
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class WorkHistoryAndTakedownUiTest {
    private val compose = createComposeRule()
    @get:Rule val rules = uiTestRuleChain(UiResourceLifecycleRule(), compose, TemporaryFolder())
    private val work = AuthorWork(
        "w", "published", "", 2,
        Submission("学校", "北区", "午餐", "作者", "说明", emptyList(), RULE_PACK_VERSION, AppVersion.current),
        emptyList(),
    )
    private var takedowns = 0
    private var restored = emptySet<RestorePart>()

    private fun show(item: AuthorWork = work) {
        compose.setThemedContent {
            WorkActions(
                work = item,
                versions = { listOf(WorkVersion(1, 100, "旧版午餐")) },
                compare = {
                    WorkComparison(item, item.copy(contentVersion = 1), WorkVersionDiff(
                        listOf("themes"), listOf("cover"), listOf("name"), listOf("merchants.x.contacts.0.phone"),
                    ))
                },
                onRestore = { _, parts -> restored = parts },
                onResubmit = {},
                onTakeDown = { takedowns++ },
                onError = { error("unexpected failure") },
            )
        }
        click("更多")
    }

    private fun click(label: String) {
        compose.waitForText(label).performClick()
    }

    @Test fun historyShowsFourKindsAndRequiresExplicitDraftConfirmation() {
        show()
        click("历史版本")
        compose.onNodeWithText("旧版午餐", substring = true).performClick()
        compose.waitForText("新增 · 主题")
        compose.waitForText("移除 · 封面")
        compose.waitForText("修改 · 名称")
        compose.waitForText("受限（不可恢复） · 电话")
        click("恢复到草稿")
        compose.waitForText("新建待核对修订草稿？")
        assertThat(restored).isEmpty()
        click("确认新建草稿")
        compose.runOnIdle { assertThat(restored).isEqualTo(RestorePart.values().toSet()) }
    }

    @Test fun cancelDoesNothingAndConfirmCallsTakedownOnce() {
        show()
        click("自行下架")
        click("取消")
        compose.runOnIdle { assertThat(takedowns).isEqualTo(0) }
        click("更多")
        click("自行下架")
        click("确认下架")
        compose.runOnIdle { assertThat(takedowns).isEqualTo(1) }
    }

    @Test fun authorRemovalAllowsReview() {
        show(work.copy(status = "removed", removedBy = "author_takedown", reason = "主动撤回", nextStep = "可随时重新发布"))
        compose.waitForText("作者自行下架 · 主动撤回")
        compose.waitForText("可随时重新发布")
        compose.waitForText("重新发布")
    }

    @Test fun adminRemovalShowsReasonWithoutResubmitAction() {
        show(work.copy(status = "removed", removedBy = "admin_takedown", reason = "违规", nextStep = "如需恢复请联系管理员"))
        compose.waitForText("管理员下架 · 违规")
        compose.waitForText("如需恢复请联系管理员")
        compose.onNodeWithText("重新发布").assertDoesNotExist()
        compose.onNodeWithText("自行下架").assertDoesNotExist()
    }
}
