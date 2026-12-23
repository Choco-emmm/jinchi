package com.campuseats.ui.merchant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantMatchKind
import com.campuseats.storage.MerchantMatchReason
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantBatchManagementUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun mount(
        reasons: Map<String, List<MerchantMatchReason>> = emptyMap(),
        onBatchSetStance: (List<String>, MerchantStance) -> Unit = { _, _ -> },
        onBatchSetArchived: (List<String>, Boolean) -> Unit = { _, _ -> },
        onBatchAssignGroup: (List<String>, String, com.campuseats.storage.GroupAssignMode) -> Unit = { _, _, _ -> },
        onBringToListEditor: (List<String>) -> Unit = {},
    ) {
        val a = TestFixtures.merchantProfile(id = "m-1", name = "卷满满", supplyMode = SupplyMode.DELIVERY)
        val b = TestFixtures.merchantProfile(id = "m-2", name = "花溪王", supplyMode = SupplyMode.DELIVERY)
        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = listOf(a, b),
                groups = listOf(CustomGroup(id = "g-1", name = "聚餐", sortOrder = 0, createdAtEpochMillis = 0L)),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                reasons = reasons,
                onBatchSetStance = onBatchSetStance,
                onBatchSetArchived = onBatchSetArchived,
                onBatchAssignGroup = onBatchAssignGroup,
                onBringToListEditor = onBringToListEditor,
                showTopBar = false,
            )
        }
    }

    @Test
    fun reasonLabelIsShownOnCard() {
        mount(
            reasons = mapOf(
                "m-1" to listOf(
                    MerchantMatchReason(MerchantMatchKind.NAME, "名称"),
                    MerchantMatchReason(MerchantMatchKind.ALIAS, "别名：卷卷"),
                )
            )
        )
        composeRule.onNodeWithText("别名：卷卷").assertIsDisplayed()
    }

    @Test
    fun longPressSelectsTwoAndBatchStanceAppliesToBoth() {
        var applied: Pair<List<String>, MerchantStance>? = null
        mount(onBatchSetStance = { ids, stance -> applied = ids to stance })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.waitForTag("merchant_selection_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_card_m-2").performClick()

        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_stance").performClick()
        composeRule.waitForTag("merchant_batch_stance_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_stance_option_FAVORITE").performClick()

        assertThat(applied!!.first).containsExactly("m-1", "m-2")
        assertThat(applied!!.second).isEqualTo(MerchantStance.FAVORITE)
    }

    @Test
    fun cancelStanceCommitsNothing() {
        var calls = 0
        mount(onBatchSetStance = { _, _ -> calls++ })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_stance").performClick()
        composeRule.waitForTag("merchant_batch_stance_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_stance_cancel").performClick()

        assertThat(calls).isEqualTo(0)
    }

    @Test
    fun batchGroupAttachConfirms() {
        var applied: Triple<List<String>, String, com.campuseats.storage.GroupAssignMode>? = null
        mount(onBatchAssignGroup = { ids, gid, mode -> applied = Triple(ids, gid, mode) })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_group").performClick()
        composeRule.waitForTag("merchant_batch_group_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_group_option_g-1").performClick()
        composeRule.onNodeWithTag("merchant_batch_group_confirm").performClick()

        assertThat(applied!!.first).containsExactly("m-1")
        assertThat(applied!!.second).isEqualTo("g-1")
        assertThat(applied!!.third).isEqualTo(com.campuseats.storage.GroupAssignMode.ATTACH)
    }

    @Test
    fun cancelGroupDoesNotCommit() {
        var cancelCalls = 0
        mount(onBatchAssignGroup = { _, _, _ -> cancelCalls++ })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_group").performClick()
        composeRule.waitForTag("merchant_batch_group_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_group_cancel").performClick()
        assertThat(cancelCalls).isEqualTo(0)
    }

    @Test
    fun batchArchiveConfirms() {
        var archived: Pair<List<String>, Boolean>? = null
        mount(onBatchSetArchived = { ids, archivedFlag -> archived = ids to archivedFlag })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_archive").performClick()
        composeRule.waitForTag("merchant_batch_archive_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_archive_confirm").performClick()
        assertThat(archived!!.first).containsExactly("m-1")
        assertThat(archived!!.second).isTrue()
    }

    @Test
    fun cancelArchiveDoesNotCommit() {
        var cancelCalls = 0
        mount(onBatchSetArchived = { _, _ -> cancelCalls++ })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_archive").performClick()
        composeRule.waitForTag("merchant_batch_archive_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_archive_cancel").performClick()
        assertThat(cancelCalls).isEqualTo(0)
    }

    @Test
    fun bringToListHandsSelectedIdsToEditor() {
        var handed: List<String>? = null
        mount(onBringToListEditor = { handed = it })

        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("merchant_card_m-2").performClick()
        composeRule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        composeRule.onNodeWithTag("merchant_batch_action_list").performClick()

        assertThat(handed).containsExactly("m-1", "m-2")
    }
}
