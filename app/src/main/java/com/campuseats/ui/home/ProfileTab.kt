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
            description = "查看本机保存、群通知、AI 外发、备份和可选权限的用途。",
            tag = "profile_privacy",
            onClick = { privacyDisclosureOpen = true },
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "用餐复盘",
            description = "回看全部用餐记录，补录价格、体感与照片。",
            tag = "profile_meal_ledger",
            onClick = onOpenMealLedger,
        )
        ProfileEntryCard(
            title = "备份与同校分享",
            description = "用带图 .zip 备份换机，或制作同校规则包分享给同学。",
            tag = "profile_backup",
            onClick = onOpenBackup,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "默认收货省份",
            description = defaultProvince?.let { "当前：$it，用于跟团订单预计收货推演。" }
                ?: "未设置，跟团订单无法自动推演跨省时效。",
            tag = "profile_province",
            onClick = onOpenProvince,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "常用取餐点",
            description = "宿舍楼、办公楼、食堂、校门等自提点与匹配别名，仅记自提点不记外卖地址。",
            tag = "profile_pickup_points",
            onClick = onOpenPickupPoints,
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "推荐候选池规则",
            description = "开关外卖 / 校园团餐 / 无活动常驻团餐 / 囤货现货，设定团餐取餐窗口。",
            tag = "profile_pool_rules",
            onClick = onOpenPoolRules,
        )
        Text(
            "选餐习惯",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ProfileEntryCard(
            title = "功能模块、选餐习惯与首页展示",
            description = "选择常用场景、常吃餐次、首页区块和优先来源。隐藏入口会保留数据和提醒。",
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
            description = "查看已绑定的群，管理监听与来源设置。",
            tag = "profile_sources",
            onClick = onOpenNotifySettings,
        )
        if (groupsEnabled) ProfileEntryCard(
            title = "群消息识别",
            description = "管理发团来源、识别方式和异常排查。",
            tag = "profile_notify",
            badge = if (keepAlivePending) "后台保活待处理" else null,
            badgeTag = "profile_keepalive_badge",
            onClick = onOpenNotifySettings,
        )
        ProfileEntryCard(
            title = "AI 模型设置",
            description = "配置所选服务，查看 AI 外发范围、脱敏、用量和审计记录。",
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
            description = "临期汇总、每日 AI 采购建议与查价计划统一在这里管理。",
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
                            "已跳过引导：点击需粘贴 / 搜索的渠道时直接复制并跳转。"
                        } else {
                            "点击需粘贴 / 搜索的渠道时，先复制并弹出引导确认窗。"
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
