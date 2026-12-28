package com.campuseats.ui.merchant

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.campuseats.storage.MerchantStance
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 商家详情页的归档入口与二次确认：入口固定在顶栏，未确认不动数据，确认后才归档。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantDetailArchiveUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun openMoreMenu() {
        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
    }

    @Test
    fun archiveEntry_isVisibleWithoutScrolling() {
        val profile = TestFixtures.merchantProfile(id = "m-1", name = "家常小馆", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }
        composeRule.waitForIdle()

        // 顶栏常驻编辑与更多菜单；归档 / 收进更多菜单，首屏即可展开，不做 performScrollTo。
        composeRule.onNodeWithTag("detail_edit_button").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_more_menu_button").assertIsDisplayed()
        openMoreMenu()
        composeRule.onNodeWithTag("detail_archive_button").assertIsDisplayed()
    }

    @Test
    fun archiveEntry_staysVisibleWithLongHistoryAndPantrySections() {
        val profile = TestFixtures.merchantProfile(id = "m-1", name = "家常小馆", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                // 历史区块往往很长：更多菜单入口不能被它们推走。
                pantrySlot = { mid ->
                    androidx.compose.foundation.layout.Column {
                        repeat(40) { Text("囤货条目 $it：$mid") }
                    }
                },
                recordsSlot = { mid ->
                    androidx.compose.foundation.layout.Column {
                        repeat(120) { Text("用餐记录 $it：$mid") }
                    }
                },
            )
        }
        composeRule.waitForIdle()

        openMoreMenu()
        composeRule.onNodeWithTag("detail_archive_button").assertIsDisplayed()
    }

    @Test
    fun archiveEntry_asksForConfirmationBeforeArchiving() {
        val profile = TestFixtures.merchantProfile(id = "m-1", name = "家常小馆", stance = MerchantStance.TO_EXPLORE)
        val toggles = mutableListOf<Boolean>()

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = { toggles += it },
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }

        openMoreMenu()
        composeRule.onNodeWithTag("detail_archive_button").performClick()

        // 二次确认弹窗出现，此时尚未归档。
        composeRule.waitForTag("merchant_archive_confirm_dialog").assertIsDisplayed()
        assertThat(toggles).isEmpty()

        composeRule.onNodeWithTag("merchant_archive_confirm_button").performClick()

        assertThat(toggles).containsExactly(true)
        assertThat(
            composeRule.onAllNodesWithTag("merchant_archive_confirm_dialog").fetchSemanticsNodes()
        ).isEmpty()
    }

    @Test
    fun cancellingConfirmation_leavesMerchantUnarchived() {
        val profile = TestFixtures.merchantProfile(id = "m-1", name = "家常小馆", stance = MerchantStance.TO_EXPLORE)
        val toggles = mutableListOf<Boolean>()

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = { toggles += it },
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }

        openMoreMenu()
        composeRule.onNodeWithTag("detail_archive_button").performClick()
        composeRule.onNodeWithTag("merchant_archive_cancel_button").performClick()

        assertThat(toggles).isEmpty()
        assertThat(
            composeRule.onAllNodesWithTag("merchant_archive_confirm_dialog").fetchSemanticsNodes()
        ).isEmpty()
    }

    @Test
    fun archivedMerchant_topBarEntryRestoresWithoutConfirmation() {
        val profile = TestFixtures.merchantProfile(
            id = "m-2",
            name = "误建面包店",
            stance = MerchantStance.TO_EXPLORE,
            isArchived = true,
        )
        val toggles = mutableListOf<Boolean>()

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = { toggles += it },
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }
        composeRule.waitForIdle()

        // 同一 tag 承载两种方向：已归档时菜单项是「取消归档」，点击直接恢复。
        openMoreMenu()
        composeRule.onNodeWithTag("detail_archive_button").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_archive_button").performClick()

        assertThat(toggles).containsExactly(false)
        assertThat(
            composeRule.onAllNodesWithTag("merchant_archive_confirm_dialog").fetchSemanticsNodes()
        ).isEmpty()
    }

    @Test
    fun moreMenu_keepsArchiveAndDeleteEachOnce() {
        val profile = TestFixtures.merchantProfile(id = "m-1", name = "家常小馆", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }
        composeRule.waitForIdle()

        // 同一 tag 只能有一处：否则 onNodeWithTag 会二义。
        openMoreMenu()
        assertThat(
            composeRule.onAllNodesWithTag("detail_archive_button").fetchSemanticsNodes()
        ).hasSize(1)
        assertThat(
            composeRule.onAllNodesWithTag("detail_delete_button").fetchSemanticsNodes()
        ).hasSize(1)
    }
}
