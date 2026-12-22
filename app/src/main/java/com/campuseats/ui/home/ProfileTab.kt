package com.campuseats.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Place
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.campuseats.R
import com.campuseats.core.Money
import com.campuseats.storage.MealRecord
import com.campuseats.ui.components.JinchiCard

/**
 * 「我的」Tab：问候概览与快捷入口在上，「我的清单」「常用管理」分区罗列。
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
    onOpenCampusLists: () -> Unit = {},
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
    myListsEntry: (@Composable () -> Unit)? = null,
    copyGuideDirectJump: Boolean = false,
    onToggleCopyGuideDirectJump: (Boolean) -> Unit = {},
    onResetCopyGuideDirectJump: () -> Unit = {},
    authorAccountEntry: @Composable () -> Unit = {},
    mealRecords: List<MealRecord> = emptyList(),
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
        ProfileGreetingCard(records = mealRecords)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (dailyEnabled) {
                ProfileShortcutTile(
                    title = "用餐复盘",
                    icon = Icons.AutoMirrored.Filled.ReceiptLong,
                    tag = "profile_meal_ledger",
                    onClick = onOpenMealLedger,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
            if (dailyEnabled) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) { tasteProfileEntry() }
            }
            if (groupsEnabled) {
                ProfileShortcutTile(
                    title = "常用取餐点",
                    icon = Icons.Default.Place,
                    tag = "profile_pickup_points",
                    onClick = onOpenPickupPoints,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        SectionLabel("我的清单")
        myListsEntry?.invoke() ?: ProfileEntryCard(
            title = "发现同校清单",
            description = "浏览、导入与关注同校清单，制作本机草稿",
            tag = "profile_my_lists",
            onClick = onOpenCampusLists,
        )
        ProfileEntryCard(
            title = "创作中心",
            description = "制作同校清单 / 本机草稿",
            tag = "profile_creator",
            onClick = onOpenCreator,
        )
        authorAccountEntry()

        SectionLabel("常用管理")
        LocalHelpEntry(onOpenByokSettings, onOpenNotifySettings)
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
        if (groupsEnabled) ProfileEntryCard(
            title = "默认收货省份",
            description = defaultProvince?.let { "当前：$it" } ?: "未设置",
            tag = "profile_province",
            onClick = onOpenProvince,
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
        ProfileEntryCard(
            title = "个人备份与恢复",
            description = "备份本机资料、规则包，可清空数据",
            tag = "profile_backup",
            onClick = onOpenBackup,
        )

        if (updateEntry != null) {
            SectionLabel("关于")
            updateEntry()
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 问候概览：橘饱问候在上；只有存在真实用餐记录时才展示餐数、支出与店数。 */
@Composable
private fun ProfileGreetingCard(records: List<MealRecord>) {
    val mealCount = records.size
    val spentCents = records.mapNotNull { it.paidPriceCents }.sum()
    val shopCount = records
        .mapNotNull { it.merchantId ?: it.merchantNameSnapshot?.takeIf(String::isNotBlank) }
        .distinct()
        .size

    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_greeting"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                androidx.compose.foundation.Image(
                    painter = painterResource(R.drawable.jubao_loaf),
                    contentDescription = null,
                    modifier = Modifier.width(64.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "今天也要好好吃饭呀",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        "记一餐、看复盘，偏好和取餐点都在这里",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (records.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProfileStatTile(
                        value = "$mealCount",
                        label = "已记餐数",
                        tag = "profile_stat_meals",
                        modifier = Modifier.weight(1f),
                    )
                    ProfileStatTile(
                        value = Money.formatYuan(spentCents),
                        label = "已记支出",
                        tag = "profile_stat_spent",
                        modifier = Modifier.weight(1f),
                    )
                    ProfileStatTile(
                        value = "$shopCount",
                        label = "吃过的店",
                        tag = "profile_stat_shops",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileStatTile(
    value: String,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    JinchiCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
            )
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
