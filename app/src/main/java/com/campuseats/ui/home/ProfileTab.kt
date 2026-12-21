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
    onOpenCreator: () -> Unit = {},
    onOpenContactReport: () -> Unit = {},
    onOpenContactExtraction: () -> Unit = {},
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
    authorAccountEntry: @Composable () -> Unit = {},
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
            title = "从图文补充联系人",
            description = "核对老板发来的微信、电话或入群说明",
            tag = "profile_contact_extraction",
            onClick = onOpenContactExtraction,
        )
        ProfileEntryCard(
            title = "商家停止分享请求",
            description = "按清单和商家提交，管理员核实",
            tag = "profile_contact_report",
            onClick = onOpenContactReport,
        )
        ProfileEntryCard(
            title = "隐私与权限说明",
            tag = "profile_privacy",
            onClick = { privacyDisclosureOpen = true },
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "用餐复盘",
            tag = "profile_meal_ledger",
            onClick = onOpenMealLedger,
        )
        ProfileEntryCard(
            title = "创作中心",
            description = "制作同校清单 / 本机草稿",
            tag = "profile_creator",
            onClick = onOpenCreator,
        )
        ProfileEntryCard(
            title = "个人备份与恢复",
            description = "备份 / 规则包 / 清空数据",
            tag = "profile_backup",
            onClick = onOpenBackup,
        )
        authorAccountEntry()
        if (groupsEnabled) ProfileEntryCard(
            title = "默认收货省份",
            description = defaultProvince?.let { "当前：$it" } ?: "未设置",
            tag = "profile_province",
            onClick = onOpenProvince,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "常用取餐点",
            tag = "profile_pickup_points",
            onClick = onOpenPickupPoints,
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "推荐候选池规则",
            description = "翻牌来源与取餐窗口",
            tag = "profile_pool_rules",
            onClick = onOpenPoolRules,
        )
        ProfileEntryCard(
            title = "首页模块和显示顺序",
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
            tag = "profile_sources",
            onClick = onOpenNotifySettings,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "群消息识别",
            tag = "profile_notify",
            badge = if (keepAlivePending) "后台保活待处理" else null,
            badgeTag = "profile_keepalive_badge",
            onClick = onOpenNotifySettings,
        )
        ProfileEntryCard(
            title = "AI 模型设置",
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
