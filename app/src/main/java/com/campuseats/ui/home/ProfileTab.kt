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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.window.DialogProperties
import com.campuseats.R
import com.campuseats.core.Money
import com.campuseats.storage.LocalProfile
import com.campuseats.storage.MealRecord
import com.campuseats.storage.ProfileGreetingGenerator
import com.campuseats.ui.components.JinchiCard
import java.time.ZoneId

/**
 * 「我的」Tab：问候概览与快捷入口在上，「我的食单」「常用管理」分区罗列。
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
) {
    var privacyDisclosureOpen by remember { mutableStateOf(false) }
    var profileEditorOpen by remember { mutableStateOf(false) }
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

        SectionLabel("我的食单")
        myListsEntry?.invoke() ?: ProfileEntryCard(
            title = "我的食单",
            description = "查看私人草稿、已发布食单、已导入与关注",
            tag = "profile_my_lists",
            onClick = onOpenCampusLists,
        )
        ProfileEntryCard(
            title = "创作中心",
            description = "新建私人食单、续写草稿与管理已发布",
            tag = "profile_creator",
            onClick = onOpenCreator,
        )
        authorAccountEntry()

        SectionLabel("常用管理")
        LocalHelpEntry(onOpenByokSettings, onOpenNotifySettings)
        ProfileEntryCard(
            title = "个人资料",
            description = profile?.let { if (it.isEmpty) "未填写" else it.displayName.ifBlank { it.subtitleLine() } } ?: "可选昵称、学校与校区",
            tag = "profile_edit",
            onClick = { profileEditorOpen = true },
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "用餐复盘",
            description = "周 / 月 / 年支出、均价与常吃商家单品",
            tag = "profile_meal_review",
            onClick = onOpenReview,
        )
        if (dailyEnabled) ProfileEntryCard(
            title = "饮食日历",
            description = "按日历回顾每天吃过的餐，可补记",
            tag = "profile_meal_calendar",
            onClick = onOpenCalendar,
        )
        JinchiCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profile_hide_amounts"),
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
                        "隐藏金额",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "概览、账本与复盘不显示价格",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = hideAmounts,
                    onCheckedChange = onToggleHideAmounts,
                    modifier = Modifier.testTag("profile_hide_amounts_switch"),
                )
            }
        }
        ProfileEntryCard(
            title = "从图文补充联系人",
            description = "核对老板发来的微信、电话或入群说明",
            tag = "profile_contact_extraction",
            onClick = onOpenContactExtraction,
        )
        ProfileEntryCard(
            title = "商家停止分享请求",
            description = "按食单和商家提交，管理员核实",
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
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 问候概览：问候由真实记录推导；只有存在真实用餐记录时才展示餐数、支出与店数。 */
@Composable
private fun ProfileGreetingCard(
    records: List<MealRecord>,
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
    val month = com.campuseats.storage.MealReviewAggregator.summarize(
        records, com.campuseats.storage.ReviewPeriod.MONTH, nowEpochMillis, zoneId,
        emptyMap(), purchaseOrders, purchaseStock, direct,
    )
    val mealCount = month.eatenCount
    val spentCents = month.spentCents
    val shopCount = month.records.filterNot { it.gifted }
        .mapNotNull { it.merchantId ?: it.merchantNameSnapshot?.takeIf(String::isNotBlank) }
        .distinct()
        .size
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
                        label = "已记餐数",
                        tag = "profile_stat_meals",
                        modifier = Modifier.weight(1f),
                    )
                    ProfileStatTile(
                        value = if (hideAmounts) "—" else spentCents?.let { Money.formatYuan(it) } ?: "—",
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
