package com.campuseats.ui.merchant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.MerchantStance
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.common.truth.Truth.assertThat

/**
 * A12（#489）详情页分层布局：概览 / 记录 / 联系人 / 配置，编辑常驻顶栏，归档 / 删除收进更多菜单。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantDetailLayoutUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun mountedProfile() = TestFixtures.merchantProfile(
        id = "m-1",
        name = "家常小馆",
        stance = MerchantStance.FAVORITE,
    )

    @Test
    fun overviewRecordsContactsConfig_sectionsAndCompactHeaderRender() {
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = mountedProfile(),
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                hasRecords = true,
                hasContacts = true,
            )
        }

        // 紧凑头部：名称可见，编辑常驻顶栏。
        composeRule.onNodeWithText("家常小馆").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_edit_button").assertIsDisplayed()

        // 四层信息区各自就位：渠道与位置下含联系人，备注 tab 下含配置。
        composeRule.onNodeWithTag("detail_overview_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_records_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_detail_tab_channels").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_contacts_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_config_section").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun emptyData_hidesEmptyRecordsAndContacts_keepsConfigForDelivery() {
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = mountedProfile(),
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }

        composeRule.onNodeWithTag("detail_overview_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_records_section").assertDoesNotExist()
        composeRule.onNodeWithTag("merchant_detail_tab_channels").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_contacts_section").assertDoesNotExist()
        composeRule.onNodeWithTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_config_section").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun moreMenu_holdsArchiveAndDelete_archiveConfirms_deleteConfirms() {
        val toggles = mutableListOf<Boolean>()
        var softDeletes = 0

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = mountedProfile(),
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = { toggles += it },
                onSoftDelete = { softDeletes += 1 },
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }

        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
        composeRule.onNodeWithTag("detail_archive_button").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_delete_button").assertIsDisplayed()

        // 归档先二次确认；确认前不动数据。
        composeRule.onNodeWithTag("detail_archive_button").performClick()
        composeRule.waitForTag("merchant_archive_confirm_dialog").assertIsDisplayed()
        assertThat(toggles).isEmpty()
        composeRule.onNodeWithTag("merchant_archive_cancel_button").performClick()

        // 删除弹确认；确认后才软删除。
        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
        composeRule.onNodeWithTag("detail_delete_button").performClick()
        composeRule.onNodeWithTag("confirm_delete_button").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_delete_button").performClick()
        assertThat(softDeletes).isEqualTo(1)
    }
}
