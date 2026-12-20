package com.campuseats.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.ui.components.JinchiCard

/**
 * 「我的」Tab：只保留设置与数据动作（备份、默认省份、捕获设置、AI 辅助、关于）。
 * 商家库在一级「商家」Tab；用餐记录通过本页「用餐复盘」卡片与今日顶栏图标双入口进入。
 */
@Composable
fun ProfileTabBody(
    contentPadding: PaddingValues,
    dailyEnabled: Boolean = true,
    groupsEnabled: Boolean = true,
    pantryEnabled: Boolean = true,
    keepAlivePending: Boolean = false,
    defaultProvince: String? = null,
    onOpenProvince: () -> Unit = {},
    onOpenBackup: () -> Unit,
    onOpenNotifySettings: () -> Unit,
    onOpenByokSettings: () -> Unit,
    onOpenPickupPoints: () -> Unit = {},
    onOpenScheduleReminder: () -> Unit = {},
    onOpenMealPlanningPreferences: () -> Unit = {},
    onOpenMealLedger: () -> Unit = {},
    onOpenPoolRules: () -> Unit = {},
    updateEntry: (@Composable () -> Unit)? = null,
    tasteProfileEntry: @Composable () -> Unit = {},
    copyGuideDirectJump: Boolean = false,
    onToggleCopyGuideDirectJump: (Boolean) -> Unit = {},
    onResetCopyGuideDirectJump: () -> Unit = {},
) {
    var privacyDisclosureOpen by remember { mutableStateOf(false) }
    if (privacyDisclosureOpen) {
        PrivacyDisclosureDialog(
            onDismiss = { privacyDisclosureOpen = false },
            onOpenNotifySettings = {
                privacyDisclosureOpen = false
                onOpenNotifySettings()
            },
            onOpenByokSettings = {
                privacyDisclosureOpen = false
                onOpenByokSettings()
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (dailyEnabled) tasteProfileEntry()
        LocalHelpEntry(onOpenByokSettings, onOpenNotifySettings)
        Text(
            "数据与档案",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ProfileEntryCard(
            title = "隐私与权限说明",
            description = "数据存储、权限与 AI 外发说明",
            tag = "profile_privacy",
            onClick = { privacyDisclosureOpen = true },
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "用餐复盘",
            description = "历史用餐记录与照片补录",
            tag = "profile_meal_ledger",
            onClick = onOpenMealLedger,
        )
        ProfileEntryCard(
            title = "备份与同校分享",
            description = "导入导出、规则包与清空数据",
            tag = "profile_backup",
            onClick = onOpenBackup,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "默认收货省份",
            description = defaultProvince?.let { "当前：$it" }
                ?: "未设置，用于预计到货时间",
            tag = "profile_province",
            onClick = onOpenProvince,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "常用取餐点",
            description = "自提点与匹配别名",
            tag = "profile_pickup_points",
            onClick = onOpenPickupPoints,
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "推荐候选池规则",
            description = "设置外卖、团餐与囤货是否参与翻牌",
            tag = "profile_pool_rules",
            onClick = onOpenPoolRules,
        )
        ProfileEntryCard(
            title = "首页模块和显示顺序",
            description = "模块开关与首页排序",
            tag = "profile_meal_planning",
            onClick = onOpenMealPlanningPreferences,
        )
        Text(
            if (groupsEnabled) "自动捕获与解析" else "解析",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!groupsEnabled) ProfileEntryCard(
            title = "常用来源",
            description = "管理已绑定的群与监听",
            tag = "profile_sources",
            onClick = onOpenNotifySettings,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "群消息识别",
            description = "发团来源与监听状态",
            tag = "profile_notify",
            badge = if (keepAlivePending) "后台保活待处理" else null,
            badgeTag = "profile_keepalive_badge",
            onClick = onOpenNotifySettings,
        )
        ProfileEntryCard(
            title = "AI 模型设置",
            description = "模型接入、脱敏与用量",
            tag = "profile_byok",
            onClick = onOpenByokSettings,
        )
        if (pantryEnabled) Text(
            "定时与提醒",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (pantryEnabled) ProfileEntryCard(
            title = "定时与提醒",
            description = "临期汇总、采购建议与查价提醒",
            tag = "profile_schedule_reminder",
            onClick = onOpenScheduleReminder,
        )
        JinchiCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profile_copy_guide"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "外链跳转引导",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (copyGuideDirectJump) {
                            "直接复制并跳转"
                        } else {
                            "跳转前先弹确认窗"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onResetCopyGuideDirectJump) {
                        Text("恢复每次引导")
                    }
                }
                Switch(
                    checked = copyGuideDirectJump,
                    onCheckedChange = onToggleCopyGuideDirectJump,
                    modifier = Modifier.testTag("profile_copy_guide_switch"),
                )
            }
        }
        if (updateEntry != null) {
            Text(
                "关于",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            updateEntry()
        }
    }
}
