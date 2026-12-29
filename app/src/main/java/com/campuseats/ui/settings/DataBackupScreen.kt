package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.backup.BackupMode
import com.campuseats.storage.backup.CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING
import com.campuseats.storage.backup.ExportSummary
import com.campuseats.storage.backup.FullImportMode
import com.campuseats.storage.backup.ImportSummary
import com.campuseats.ui.components.InfoHintIcon
import com.campuseats.ui.components.JinchiCard

/**
 * 双模式备份与食单导入导出入口（ADR-0002 / ADR-0019）。
 * 文件选择与读写由上层 `DataBackupHost` 经薄端口封装，本页只负责动作分发与提示。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DataBackupScreen(
    onBack: () -> Unit,
    onExportTemplate: () -> Unit,
    onImportTemplate: () -> Unit,
    onExportFull: () -> Unit,
    onImportFull: (FullImportMode) -> Unit,
    onExportFullJson: () -> Unit = {},
    exportSummary: ExportSummary? = null,
    lastBackupEpochMillis: Long? = null,
    snapshots: List<String> = emptyList(),
    lastImportSummary: ImportSummary? = null,
    onRollback: (String) -> Unit = {},
    pendingLists: @Composable () -> Unit = {},
    onClearAllData: (clearAiConfig: Boolean) -> Unit = {},
    draftCount: Int = 0,
    onExportDraftBackup: () -> Unit = {},
    onRestoreDraftBackup: () -> Unit = {},
    onExportPersonal: () -> Unit = {},
    onImportPersonal: () -> Unit = {},
) {
    var showLists by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = showLists) { showLists = false }
    var pendingRollback by remember { mutableStateOf<String?>(null) }
    var warnPersonal by remember { mutableStateOf(false) }
    if (warnPersonal) {
        AlertDialog(
            onDismissRequest = { warnPersonal = false },
            title = { Text("导出明文个人食单备份？") },
            text = { Text("包含个人资料与文字联系方式，请勿当作公开食单分享") },
            confirmButton = {
                TextButton(onClick = {
                    warnPersonal = false
                    onExportPersonal()
                }) { Text("继续导出") }
            },
            dismissButton = { TextButton(onClick = { warnPersonal = false }) { Text("取消") } },
        )
    }
    var showClearConfirm by remember { mutableStateOf(false) }
    var clearAiConfig by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = { if (showLists) showLists = false else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        if (showLists) "制作与导入食单" else "个人备份与恢复",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pendingLists()
            if (showLists) {
                BackupCard(
                    icon = Icons.Default.Share,
                    title = "食单规则包",
                    infoHint = "挑选商家、渠道、发团规律与群规则分享给同学，不带个人备注、私聊和用餐记录。",
                    exportLabel = "制作规则包",
                    importLabel = "导入食单",
                    onExport = onExportTemplate,
                    onImport = onImportTemplate,
                    exportTag = "export_template_button",
                    importTag = "import_template_button",
                )

                return@Column
            }
            TextButton(onClick = { showLists = true }) { Text("前往制作与导入食单") }

            BackupCard(
                icon = Icons.Default.Backup,
                title = "个人食单备份（跨端结构化 JSON）",
                infoHint = "包含私人食单、收藏与口味、查价计划、追更和未公开修订。增量合并保留本机编辑，不会发布作品。",
                exportLabel = "导出个人食单",
                importLabel = "增量合并个人食单",
                onExport = { warnPersonal = true },
                onImport = onImportPersonal,
                exportTag = "export_personal_lists",
                importTag = "import_personal_lists",
            )
            BackupCard(
                icon = Icons.Default.Backup,
                title = "个人全量备份（旧版完整格式）",
                infoHint = "包含商家、渠道、发团来源、记录、囤货、偏好与食单。回看配图为 .zip，也可仅导纯文本 JSON。文件不加密，请妥善保管。",
                exportLabel = "导出全量备份",
                importLabel = null,
                onExport = onExportFull,
                onImport = null,
                exportTag = "export_full_button",
                importTag = null,
                secondaryExportLabel = "仅导纯文本 JSON",
                onSecondaryExport = onExportFullJson,
                secondaryExportTag = "export_full_json_button",
                statusLine = formatLastBackup(lastBackupEpochMillis),
                statusTag = "last_backup_time",
            )

            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "导入全量备份",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        InfoHintIcon(
                            title = "导入全量备份",
                            text = "增量合并只补缺并保留本地编辑；清空恢复前会自动留存回滚快照，再写回备份；不提供逐条冲突选择。",
                            tag = "import_full_info",
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { onImportFull(FullImportMode.MERGE) },
                            modifier = Modifier.testTag("import_full_merge_button"),
                        ) {
                            Text("增量合并")
                        }
                        OutlinedButton(
                            onClick = { onImportFull(FullImportMode.RESTORE) },
                            modifier = Modifier.testTag("import_full_restore_button"),
                        ) {
                            Text("清空恢复")
                        }
                    }
                }
            }

            BackupCard(
                icon = Icons.Default.Backup,
                title = "创作者草稿备份",
                infoHint = "$CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING 恢复时自动保留本机较新修改，不触发发布。",
                exportLabel = "导出草稿备份",
                importLabel = "增量恢复草稿",
                onExport = onExportDraftBackup,
                onImport = onRestoreDraftBackup,
                exportTag = "export_draft_backup_button",
                importTag = "import_draft_backup_button",
                statusLine = if (draftCount > 0) "本机共 $draftCount 份食单草稿" else "本机暂无食单草稿",
                statusTag = "draft_backup_count",
            )

            exportSummary?.let { summary ->
                ExportSummaryCard(summary)
            }

            lastImportSummary?.let { summary ->
                ImportSummaryCard(summary)
            }

            SnapshotCard(
                snapshots = snapshots,
                onRollback = { name -> pendingRollback = name },
            )

            ClearAllDataCard(
                onRequestClear = {
                    clearAiConfig = false
                    showClearConfirm = true
                },
            )
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            modifier = Modifier.testTag("clear_all_data_confirm_dialog"),
            title = { Text("清空全部本地数据？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "将清空食单、修订草稿、收藏、追更、商家、查价、开团、订单、用餐、囤货与偏好并恢复引导。清空前会自动留存本地快照，可随时回滚。",
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Checkbox(
                            checked = clearAiConfig,
                            onCheckedChange = { clearAiConfig = it },
                            modifier = Modifier.testTag("clear_ai_config_checkbox"),
                        )
                        Text(
                            text = "同时清除 AI 模型配置与 API 密钥",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val includeAi = clearAiConfig
                        showClearConfirm = false
                        onClearAllData(includeAi)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("clear_all_data_confirm_button"),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirm = false },
                    modifier = Modifier.testTag("clear_all_data_cancel_button"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    pendingRollback?.let { snapshotName ->
        AlertDialog(
            onDismissRequest = { pendingRollback = null },
            modifier = Modifier.testTag("snapshot_rollback_confirm_dialog"),
            title = { Text("回滚到该快照？") },
            text = {
                Text(
                    "将用快照“$snapshotName”替换当前商家、查价、记录、追更与偏好，含食单的快照还会替换草稿与收藏。回滚前会自动再留存一份当前数据，之后仍可退回。",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRollback(snapshotName)
                        pendingRollback = null
                    },
                    modifier = Modifier.testTag("snapshot_rollback_confirm_button"),
                ) {
                    Text("回滚")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRollback = null },
                    modifier = Modifier.testTag("snapshot_rollback_cancel_button"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun ExportSummaryCard(summary: ExportSummary) {
    val baseLine = "商家 ${summary.merchants} · 渠道 ${summary.channels} · 分组 ${summary.groups} · " +
        "用餐记录 ${summary.meals} · 计划 ${summary.plans} · 活动 ${summary.activities} · " +
        "订单 ${summary.orders} · 取餐点 ${summary.pickupPoints} · 来源 ${summary.watchSources}"
    val summaryText = if (summary.mode == BackupMode.FULL) {
        "$baseLine · 含 ${summary.images} 张回看图"
    } else {
        baseLine
    }
    JinchiCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "本次导出概览",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ImportSummaryCard(summary: ImportSummary) {
    JinchiCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "上次导入结果",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (summary.merchantsFilled != null) {
                Text(summary.listImportResult(), style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            Text(
                "新增：商家 ${summary.merchantsAdded}、入口 ${summary.channelsAdded}、分组 ${summary.groupsAdded}、" +
                    "记录 ${summary.mealsAdded}、计划 ${summary.plansAdded}、活动 ${summary.activitiesAdded}、" +
                    "订单 ${summary.ordersAdded}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "跳过 ${summary.skipped} 条；冲突 ${summary.conflicts} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SnapshotCard(
    snapshots: List<String>,
    onRollback: (String) -> Unit,
) {
    val latest = snapshots.lastOrNull()
    JinchiCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "本地回滚快照",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                InfoHintIcon(
                    title = "本地回滚快照",
                    text = "快照仅保存在本机应用目录，不会上传。每次回滚前都会自动再留一份当前数据，防止误回滚。",
                    tag = "snapshot_info",
                )
            }
            if (latest != null) {
                Text(
                    "最新快照：$latest",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("snapshot_latest_name"),
                )
                OutlinedButton(
                    onClick = { onRollback(latest) },
                    modifier = Modifier.testTag("snapshot_rollback_button"),
                ) {
                    Text("回滚到最新快照")
                }
            } else {
                Text(
                    "暂无本地快照；执行一次清空恢复或增量合并后会自动留存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ClearAllDataCard(
    onRequestClear: () -> Unit,
) {
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("clear_all_data_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.DeleteForever,
                    contentDescription = null,
                    modifier = Modifier.width(20.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "一键清空数据",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
                InfoHintIcon(
                    title = "一键清空数据",
                    text = "清空全部商家、开团、订单、用餐、囤货与偏好并重置引导；默认保留 AI 配置，清空前自动留存可回滚快照。",
                    tag = "clear_all_data_info",
                )
            }
            OutlinedButton(
                onClick = onRequestClear,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier.testTag("clear_all_data_button"),
            ) {
                Text("清空全部本地数据")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupCard(
    icon: ImageVector,
    title: String,
    infoHint: String,
    exportLabel: String,
    importLabel: String?,
    onExport: () -> Unit,
    onImport: (() -> Unit)?,
    exportTag: String,
    importTag: String?,
    secondaryExportLabel: String? = null,
    onSecondaryExport: (() -> Unit)? = null,
    secondaryExportTag: String? = null,
    statusLine: String? = null,
    statusTag: String? = null,
) {
    JinchiCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.width(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                InfoHintIcon(title = title, text = infoHint, tag = "${exportTag}_info")
            }
            if (statusLine != null) {
                Text(
                    statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = statusTag?.let { Modifier.testTag(it) } ?: Modifier,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onExport, modifier = Modifier.testTag(exportTag)) {
                    Text(exportLabel)
                }
                if (secondaryExportLabel != null && onSecondaryExport != null && secondaryExportTag != null) {
                    OutlinedButton(
                        onClick = onSecondaryExport,
                        modifier = Modifier.testTag(secondaryExportTag),
                    ) {
                        Text(secondaryExportLabel)
                    }
                }
                if (importLabel != null && onImport != null && importTag != null) {
                    OutlinedButton(onClick = onImport, modifier = Modifier.testTag(importTag)) {
                        Text(importLabel)
                    }
                }
            }
        }
    }
}

/** 格式化最近成功备份时间；未导出过时给出空态文案。 */
internal fun formatLastBackup(epochMillis: Long?): String? {
    if (epochMillis == null) return "尚未导出过个人备份"
    val formatted = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(epochMillis))
    return "最近成功备份：$formatted"
}
