package com.campuseats.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.backup.BackupMode
import com.campuseats.storage.backup.ExportSummary
import com.campuseats.storage.backup.FullImportMode
import com.campuseats.storage.backup.ImportSummary
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.settings.DataBackupScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataBackupScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fullBackupDescriptionCoversPantrySpaceAndAutoGenerate() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
            )
        }

        composeRule.onNodeWithText("个人全量备份", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("export_full_button_info").performScrollTo().performClick()
        composeRule.onNodeWithText("囤货", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("偏好", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("不加密", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("知道了").performClick()
    }

    @Test
    fun restoreExplainsAutomaticArtworkFallbackAndRequestsFullRestore() {
        var mode: FullImportMode? = null
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = { mode = it },
            )
        }
        composeRule.onNodeWithTag("import_full_info").performScrollTo().performClick()
        composeRule.onNodeWithText("清空恢复前会自动留存回滚快照", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("增量合并只补缺并保留本地编辑", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("不提供逐条冲突选择", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("知道了").performClick()
        composeRule.onNodeWithTag("import_full_restore_button").performScrollTo().performClick()
        assertThat(mode).isEqualTo(FullImportMode.RESTORE)
    }

    @Test
    fun snapshotNameIsDisplayedAndRollbackRequiresConfirmation() {
        val rollbackCalls = mutableListOf<String>()
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                snapshots = listOf("rollback-1760000000000.json"),
                onRollback = { rollbackCalls += it },
            )
        }

        composeRule.onNodeWithText("rollback-1760000000000.json", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        // 点回滚先弹二次确认；取消不触发回滚。
        composeRule.onNodeWithTag("snapshot_rollback_button").performScrollTo().performClick()
        composeRule.waitForTag("snapshot_rollback_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("snapshot_rollback_cancel_button").performClick()
        composeRule.onNodeWithTag("snapshot_rollback_confirm_dialog").assertDoesNotExist()
        assertThat(rollbackCalls).isEmpty()

        // 再次确认后才把快照名交给接线层执行回滚。
        composeRule.onNodeWithTag("snapshot_rollback_button").performClick()
        composeRule.onNodeWithTag("snapshot_rollback_confirm_button").performClick()
        assertThat(rollbackCalls).containsExactly("rollback-1760000000000.json")
    }

    @Test
    fun importSummaryShowsAddedSkippedAndConflicts() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                lastImportSummary = ImportSummary(
                    merchantsAdded = 2,
                    channelsAdded = 1,
                    groupsAdded = 1,
                    mealsAdded = 1,
                    plansAdded = 1,
                    activitiesAdded = 1,
                    ordersAdded = 1,
                    skipped = 3,
                    conflicts = 1,
                ),
            )
        }

        composeRule.onNodeWithText("新增：商家 2", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("跳过 3 条；冲突 1 条", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun exportSummaryShowsOverviewCounts() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                exportSummary = ExportSummary(
                    mode = BackupMode.FULL,
                    merchants = 2,
                    channels = 1,
                    groups = 1,
                    meals = 1,
                    plans = 1,
                    activities = 1,
                    orders = 1,
                    pickupPoints = 1,
                    watchSources = 1,
                ),
            )
        }

        composeRule.onNodeWithText("商家 2", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("取餐点 1", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("来源 1", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("含 0 张回看图", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun fullBackupCardShowsZipPrimaryAndJsonSecondaryExportButtons() {
        var zipClicks = 0
        var jsonClicks = 0
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = { zipClicks++ },
                onImportFull = {},
                onExportFullJson = { jsonClicks++ },
            )
        }

        composeRule.onNodeWithTag("export_full_button_info").performScrollTo().performClick()
        composeRule.onNodeWithText("回看配图为 .zip，也可仅导纯文本 JSON", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("知道了").performClick()

        composeRule.onNodeWithTag("export_full_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForTag("export_full_json_button").performScrollTo().assertIsDisplayed().performClick()

        assertThat(zipClicks).isEqualTo(1)
        assertThat(jsonClicks).isEqualTo(1)
    }

    @Test
    fun exportSummaryShowsImageCountForFullAndOmitsForTemplate() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                exportSummary = ExportSummary(
                    mode = BackupMode.FULL,
                    merchants = 1,
                    images = 4,
                ),
            )
        }

        composeRule.onNodeWithText("含 4 张回看图", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun exportSummaryOmitsImageCountForTemplate() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                exportSummary = ExportSummary(
                    mode = BackupMode.TEMPLATE,
                    merchants = 2,
                    images = 0,
                ),
            )
        }

        composeRule.onNodeWithText("商家 2", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("张回看图", substring = true).assertDoesNotExist()
    }

    @Test
    fun clearAllDataCard_confirmDialogRespectsAiConfigCheckbox() {
        val calls = mutableListOf<Boolean>()
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                onClearAllData = { calls += it },
            )
        }

        // 默认不清除 AI 配置
        composeRule.onNodeWithTag("clear_all_data_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForTag("clear_all_data_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("clear_all_data_confirm_button").performClick()
        assertThat(calls).containsExactly(false)

        // 勾选「同时清除 AI 模型配置与 API 密钥」后传 true
        composeRule.onNodeWithTag("clear_all_data_button").performScrollTo().performClick()
        composeRule.waitForTag("clear_ai_config_checkbox").performClick()
        composeRule.onNodeWithTag("clear_all_data_confirm_button").performClick()
        assertThat(calls).containsExactly(false, true).inOrder()
    }

    @Test
    fun personalBackupCardShowsLastSuccessfulBackupTime() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
                lastBackupEpochMillis = 1_760_000_000_000L,
            )
        }

        composeRule.onNodeWithTag("last_backup_time")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("最近成功备份：", substring = true).assertIsDisplayed()
    }

    @Test
    fun personalBackupCardShowsEmptyStateWhenBackupNeverExported() {
        composeRule.setThemedContent {
            DataBackupScreen(
                onBack = {},
                onExportTemplate = {},
                onImportTemplate = {},
                onExportFull = {},
                onImportFull = {},
            )
        }

        composeRule.onNodeWithText("尚未导出过个人备份", substring = true).performScrollTo().assertIsDisplayed()
    }
}
