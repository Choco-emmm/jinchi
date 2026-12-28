package com.campuseats.ui.home

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.R
import com.campuseats.core.Money
import com.campuseats.storage.LocalProfile
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealReviewAggregator
import com.campuseats.storage.ProfileGreetingGenerator
import com.campuseats.storage.ReviewPeriod
import com.campuseats.storage.ReviewSummary
import com.campuseats.ui.components.JinchiCard
import java.time.ZoneId

/**
 * 「我的」Tab：问候概览、快捷入口与饮食手账在上，我的食单与常用设置按分组收纳。
 * 商家库在一级「商家」Tab，作者账号收纳在「我的食单」内。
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
    mealRecords: List<MealRecord> = emptyList(),
    merchantNames: Map<String, String> = emptyMap(),
    direct: List<com.campuseats.storage.Purchase> = emptyList(),
    purchaseOrders: List<com.campuseats.storage.GroupBuyOrder> = emptyList(),
    purchaseStock: List<com.campuseats.storage.PantryItem> = emptyList(),
    profile: LocalProfile? = null,
    hideAmounts: Boolean = false,
    zoneId: ZoneId = ZoneId.systemDefault(),
    nowEpochMillis: Long = 0L,
    onOpenReview: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onSaveProfile: (LocalProfile) -> Unit = {},
    onToggleHideAmounts: (Boolean) -> Unit = {},
    onOpenOnboarding: (() -> Unit)? = null,
) {
    var privacyDisclosureOpen by remember { mutableStateOf(false) }
    var profileEditorOpen by remember { mutableStateOf(false) }
    var journalPeriodName by rememberSaveable { mutableStateOf(ReviewPeriod.WEEK.name) }
    val journalPeriod = remember(journalPeriodName) {
        if (journalPeriodName == ReviewPeriod.MONTH.name) ReviewPeriod.MONTH else ReviewPeriod.WEEK
    }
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
    if (profileEditorOpen) {
        ProfileEditorDialog(
            initial = profile,
            onDismiss = { profileEditorOpen = false },
            onSave = {
                onSaveProfile(it)
                profileEditorOpen = false
            },
        )
    }

    val journalSummary = remember(
        mealRecords, journalPeriod, nowEpochMillis, zoneId, merchantNames,
        purchaseOrders, purchaseStock, direct,
    ) {
        MealReviewAggregator.summarize(
            records = mealRecords,
            period = journalPeriod,
            nowEpochMillis = nowEpochMillis,
            zoneId = zoneId,
            merchantNames = merchantNames,
            orders = purchaseOrders,
            pantry = purchaseStock,
            direct = direct,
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
        ProfileGreetingCard(
            records = mealRecords,
            merchantNames = merchantNames,
            direct = direct,
            purchaseOrders = purchaseOrders,
            purchaseStock = purchaseStock,
            profile = profile,
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            hideAmounts = hideAmounts,
            onEditProfile = { profileEditorOpen = true },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (dailyEnabled) {
                ProfileShortcutTile(
                    title = "用餐记录",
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

        if (dailyEnabled || pantryEnabled || groupsEnabled) {
            ProfileDietJournalCard(
                period = journalPeriod,
                summary = journalSummary,
                hideAmounts = hideAmounts,
                onSelectPeriod = { journalPeriodName = it.name },
                onOpenReview = onOpenReview,
            )
        }

        SectionLabel("食单")
        ProfileEntryCard(
            title = "我的食单",
            description = "私人食单、草稿与已发布食单",
            tag = "profile_creator",
            onClick = onOpenCreator,
        )
        myListsEntry?.invoke() ?: ProfileEntryCard(
            title = "食单广场",
            description = "发现公开食单、已导入与关注作者",
            tag = "profile_my_lists",
            onClick = onOpenCampusLists,
        )

        if (dailyEnabled || onOpenOnboarding != null) {
            SectionLabel("常用工具")
        }
        if (dailyEnabled) {
            ProfileGroupedCard {
                ProfileGroupRow(
                    title = "用餐复盘",
                    tag = "profile_meal_review",
                    onClick = onOpenReview,
                )
                GroupRowDivider()
                ProfileGroupRow(
                    title = "饮食日历",
                    tag = "profile_meal_calendar",
                    onClick = onOpenCalendar,
                )
            }
        }
        if (onOpenOnboarding != null) {
            ProfileEntryCard(
                title = "新手引导",
                description = "重新了解用餐场景与常用功能",
                tag = "profile_onboarding",
                onClick = onOpenOnboarding,
            )
        }

        SectionLabel("通知与模型")
        ProfileGroupedCard {
            if (groupsEnabled) {
                ProfileGroupRow(
                    title = "群消息识别",
                    tag = "profile_notify",
                    badge = if (keepAlivePending) "后台保活待处理" else null,
                    badgeTag = "profile_keepalive_badge",
                    onClick = onOpenNotifySettings,
                )
            } else {
                ProfileGroupRow(
                    title = "常用来源",
                    tag = "profile_sources",
                    onClick = onOpenNotifySettings,
                )
            }
            GroupRowDivider()
            ProfileGroupRow(
                title = "AI 模型设置",
                tag = "profile_byok",
                onClick = onOpenByokSettings,
            )
            if (pantryEnabled) {
                GroupRowDivider()
                ProfileGroupRow(
                    title = "定时与提醒",
                    tag = "profile_schedule_reminder",
                    onClick = onOpenScheduleReminder,
                )
            }
        }

        SectionLabel("数据与偏好")
        ProfileGroupedCard {
            ProfileGroupRow(
                title = "个人资料",
                trailingText = profile?.let {
                    if (it.isEmpty) "未填写" else it.displayName.ifBlank { it.subtitleLine() }
                } ?: "未填写",
                tag = "profile_edit",
                onClick = { profileEditorOpen = true },
            )
            GroupRowDivider()
            ProfileSwitchRow(
                title = "隐藏金额",
                subtitle = "概览、账本与复盘不显示价格",
                checked = hideAmounts,
                onCheckedChange = onToggleHideAmounts,
                rowTag = "profile_hide_amounts",
                switchTag = "profile_hide_amounts_switch",
            )
            if (dailyEnabled) {
                GroupRowDivider()
                ProfileGroupRow(
                    title = "推荐候选池规则",
                    tag = "profile_pool_rules",
                    onClick = onOpenPoolRules,
                )
            }
            GroupRowDivider()
            ProfileGroupRow(
                title = "首页模块和显示顺序",
                tag = "profile_meal_planning",
                onClick = onOpenMealPlanningPreferences,
            )
            if (groupsEnabled) {
                GroupRowDivider()
                ProfileGroupRow(
                    title = "默认收货省份",
                    trailingText = defaultProvince ?: "未设置",
                    tag = "profile_province",
                    onClick = onOpenProvince,
                )
            }
            GroupRowDivider()
            ProfileSwitchRow(
                title = "外链跳转引导",
                subtitle = if (copyGuideDirectJump) "直接复制并跳转" else "跳转前先弹确认窗",
                checked = copyGuideDirectJump,
                onCheckedChange = onToggleCopyGuideDirectJump,
                rowTag = "profile_copy_guide",
                switchTag = "profile_copy_guide_switch",
                actionLabel = if (copyGuideDirectJump) "恢复每次引导" else null,
                onAction = onResetCopyGuideDirectJump,
            )
            GroupRowDivider()
            ProfileGroupRow(
                title = "从图文补充联系人",
                tag = "profile_contact_extraction",
                onClick = onOpenContactExtraction,
            )
            GroupRowDivider()
            ProfileGroupRow(
                title = "个人备份与恢复",
                tag = "profile_backup",
                onClick = onOpenBackup,
            )
        }

        SectionLabel("关于")
        ProfileGroupedCard {
            ProfileGroupRow(
                title = "隐私与权限说明",
                tag = "profile_privacy",
                onClick = { privacyDisclosureOpen = true },
            )
            GroupRowDivider()
            ProfileGroupRow(
                title = "商家停止分享请求",
                tag = "profile_contact_report",
                onClick = onOpenContactReport,
            )
        }
        LocalHelpEntry(onOpenByokSettings, onOpenNotifySettings)
        updateEntry?.invoke()
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun ProfileGroupedCard(content: @Composable () -> Unit) {
    JinchiCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun GroupRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun ProfileGroupRow(
    title: String,
    tag: String,
    trailingText: String? = null,
    badge: String? = null,
    badgeTag: String = "profile_entry_badge",
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(badgeTag),
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    rowTag: String,
    switchTag: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(rowTag)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                ) {
                    Text(actionLabel)
                }
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

/**
 * 本周 / 本月饮食手账卡：100% 离线聚合本机记录，仅展示非空字段，点击进入完整复盘页。
 */
@Composable
private fun ProfileDietJournalCard(
    period: ReviewPeriod,
    summary: ReviewSummary,
    hideAmounts: Boolean,
    onSelectPeriod: (ReviewPeriod) -> Unit,
    onOpenReview: () -> Unit,
) {
    JinchiCard(
        onClick = onOpenReview,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_diet_journal"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${period.label}饮食手账",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (summary.periodLabel.isNotBlank()) {
                        Text(
                            text = summary.periodLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("profile_journal_period_label"),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ReviewPeriod.WEEK, ReviewPeriod.MONTH).forEach { candidate ->
                        val isSelected = period == candidate
                        Surface(
                            onClick = { onSelectPeriod(candidate) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                            },
                            modifier = Modifier
                                .testTag("profile_journal_period_${candidate.name}")
                                .semantics { selected = isSelected },
                        ) {
                            Text(
                                text = candidate.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            if (!summary.hasData) {
                Text(
                    text = "这个周期还没有饮食记录，记一餐就会自动生成手账。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("profile_journal_empty"),
                )
            } else {
                if (summary.merchants.isNotEmpty()) {
                    JournalDetailLine(
                        label = "常吃商家",
                        value = summary.merchants.take(3).joinToString(" · ") { "${it.name} ${it.count}次" },
                        tag = "profile_journal_merchants",
                    )
                }
                if (summary.dishes.isNotEmpty()) {
                    JournalDetailLine(
                        label = "常吃单品",
                        value = summary.dishes.take(3).joinToString(" · ") { "${it.name} ${it.count}次" },
                        tag = "profile_journal_dishes",
                    )
                }
                if (summary.newMerchants.isNotEmpty()) {
                    JournalDetailLine(
                        label = "新发现的店",
                        value = summary.newMerchants.take(3).joinToString("、") { it.name },
                        tag = "profile_journal_new_merchants",
                    )
                }
                if (!hideAmounts && summary.spentCents != null) {
                    val parts = buildList {
                        summary.mealSpentCents?.let { add("用餐 ${Money.formatYuan(it)}") }
                        summary.purchaseSpentCents?.let { add("采购 ${Money.formatYuan(it)}") }
                    }
                    val spendText = if (parts.size > 1) {
                        "${Money.formatYuan(summary.spentCents)}（${parts.joinToString(" · ")}）"
                    } else {
                        parts.firstOrNull() ?: Money.formatYuan(summary.spentCents)
                    }
                    JournalDetailLine(
                        label = "支出构成",
                        value = spendText,
                        tag = "profile_journal_spend",
                    )
                }
                if (summary.depletedPantryCount > 0) {
                    JournalDetailLine(
                        label = "清空囤货",
                        value = "${summary.depletedPantryCount} 件",
                        tag = "profile_journal_depleted",
                    )
                }
                summary.factComment?.let { comment ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = comment,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("profile_journal_comment"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalDetailLine(
    label: String,
    value: String,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .testTag(tag),
        )
    }
}

/** 问候概览：问候由真实记录推导；只有存在真实记录时才展示本月统计。 */
@Composable
private fun ProfileGreetingCard(
    records: List<MealRecord>,
    merchantNames: Map<String, String>,
    direct: List<com.campuseats.storage.Purchase> = emptyList(),
    purchaseOrders: List<com.campuseats.storage.GroupBuyOrder>,
    purchaseStock: List<com.campuseats.storage.PantryItem>,
    profile: LocalProfile?,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    hideAmounts: Boolean,
    onEditProfile: () -> Unit,
) {
    val greeting = remember(records, profile, nowEpochMillis, zoneId) {
        ProfileGreetingGenerator.generate(records, profile, nowEpochMillis, zoneId)
    }
    val month = remember(records, nowEpochMillis, zoneId, merchantNames, purchaseOrders, purchaseStock, direct) {
        MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.MONTH,
            nowEpochMillis = nowEpochMillis,
            zoneId = zoneId,
            merchantNames = merchantNames,
            orders = purchaseOrders,
            pantry = purchaseStock,
            direct = direct,
        )
    }
    val mealCount = month.eatenCount
    val spentCents = month.spentCents
    val shopCount = month.merchants.size
    val subtitleLine = profile?.subtitleLine().orEmpty()
    // 未填写昵称时回退通用问候；有昵称才把时段称呼 + 昵称作为标题。
    val headline = if (!profile?.displayName.isNullOrBlank()) greeting.title else "今天也要好好吃饭呀"

    JinchiCard(
        onClick = onEditProfile,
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
                        headline,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        greeting.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (subtitleLine.isNotBlank()) {
                        Text(
                            subtitleLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (month.hasData) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProfileStatTile(
                        value = "$mealCount",
                        label = "本月餐数",
                        tag = "profile_stat_meals",
                        modifier = Modifier.weight(1f),
                    )
                    ProfileStatTile(
                        value = if (hideAmounts) "—" else spentCents?.let { Money.formatYuan(it) } ?: "—",
                        label = "本月支出",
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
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

/** 可选个人资料编辑：昵称 / 学校 / 校区 / 备注；留空即清除，不保留残留字段。 */
@Composable
internal fun ProfileEditorDialog(
    initial: LocalProfile?,
    onDismiss: () -> Unit,
    onSave: (LocalProfile) -> Unit,
) {
    var nickname by remember { mutableStateOf(initial?.nickname ?: "") }
    var school by remember { mutableStateOf(initial?.school ?: "") }
    var campus by remember { mutableStateOf(initial?.campus ?: "") }
    var note by remember { mutableStateOf(initial?.greetingNote ?: "") }
    var pickupLabels by remember {
        mutableStateOf(initial?.pickupPointLabels?.joinToString("、") ?: "")
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = onDismiss,
        title = { Text("个人资料") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("昵称（可选）") },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_field_nickname"),
                )
                OutlinedTextField(
                    value = school,
                    onValueChange = { school = it },
                    label = { Text("学校（可选）") },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_field_school"),
                )
                OutlinedTextField(
                    value = campus,
                    onValueChange = { campus = it },
                    label = { Text("校区 / 楼栋（可选）") },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_field_campus"),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注问候（可选）") },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_field_note"),
                )
                OutlinedTextField(
                    value = pickupLabels,
                    onValueChange = { pickupLabels = it },
                    label = { Text("常用取餐点（顿号分隔，可选）") },
                    singleLine = true,
                    modifier = Modifier.testTag("profile_field_pickup"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val labels = pickupLabels.split("、", ",").map { it.trim() }.filter { it.isNotBlank() }
                onSave(
                    LocalProfile(
                        nickname = nickname.trim().ifBlank { null },
                        school = school.trim().ifBlank { null },
                        campus = campus.trim().ifBlank { null },
                        greetingNote = note.trim().ifBlank { null },
                        pickupPointLabels = labels,
                    ),
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
