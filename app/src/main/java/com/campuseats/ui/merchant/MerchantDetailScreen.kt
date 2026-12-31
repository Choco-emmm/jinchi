package com.campuseats.ui.merchant

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.campuseats.campus.SavedEntryFavorite
import com.campuseats.campus.SavedEntryFavoriteStore
import com.campuseats.campus.SavedEntryTaste
import com.campuseats.campus.localMerchantFavorite

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.campus.MerchantMessageAdviceSource
import com.campuseats.core.PlatformSchemes
import com.campuseats.ui.components.InfoHintIcon
import com.campuseats.ui.settings.triggerParseSummary
import com.campuseats.parser.ParseMode
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.StoredKeywordList
import com.campuseats.ui.settings.KeywordOverridesHint
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.WORKDAY_WEEKDAYS
import com.campuseats.storage.OnlineRepeat
import com.campuseats.storage.OnlineScheduleRule
import com.campuseats.storage.isWorkdays
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.NoteKind
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.OnSiteState
import com.campuseats.storage.onSiteState
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SuspectedRule
import com.campuseats.storage.SuspectedRuleCategory
import com.campuseats.storage.SuspectedRuleStatus
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.menuSectionTitle
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.storage.previewPublicTemplate
import com.campuseats.capture.IrregularSourceUpgradeHint
import com.campuseats.capture.LockedRuleEntry
import com.campuseats.storage.displayTitle
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.parseWatchKeywords
import com.campuseats.ui.components.AddChannelEntryButton
import com.campuseats.ui.components.CollapsibleSectionHeader
import com.campuseats.ui.components.NoteVisibilityTag
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.SupplyModePill

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MerchantDetailScreen(
    profile: MerchantProfile?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onUpdateStance: (MerchantStance) -> Unit,
    onToggleArchive: (Boolean) -> Unit,
    onSoftDelete: () -> Unit,
    /** 临时出摊：点「今天出摊了」把该商家标记为今日在场；常驻商家不展示入口。 */
    onMarkOpenToday: () -> Unit = {},
    todayEpochDay: Int = 0,
    /** 常用预订窗口规则集合整体回写：增 / 改 / 删后由父层持久化。 */
    onUpdateBookingWindowRules: (List<BookingWindowRule>) -> Unit = {},
    /** B21：线上团购长期发团规律整体回写；不定期 / 未配置即清空预计场次来源。 */
    onUpdateOnlineScheduleRule: (OnlineScheduleRule) -> Unit = {},
    /** 商家锁定规则层默认常用取餐点集合整体回写（未绑定发团来源也可直接配置）。 */
    onUpdateDefaultPickupPoints: (List<String>) -> Unit = {},
    onLaunchChannel: (ChannelEntry) -> Unit,
    onLaunchNoteUrl: (String) -> Unit,
    favoriteEntry: @Composable (MerchantProfile, () -> Unit) -> Unit = { _, _ -> },
    takeoutEntry: @Composable (MerchantProfile) -> Unit = {},
    contacts: @Composable () -> Unit = {},
    feedback: @Composable () -> Unit = {},
    messageAdviceSources: List<MerchantMessageAdviceSource> = emptyList(),
    watchSources: List<WatchSource> = emptyList(),
    publicTemplates: List<PublicGroupTemplateEntity> = emptyList(),
    isConfirmedSource: (WatchSource) -> Boolean = { it.merchantId.isNotBlank() },
    onGroupMuteChange: (String, GroupNotificationMuteOverride) -> Unit = { _, _ -> },
    sourcePreferences: com.campuseats.storage.UserPreferences = com.campuseats.storage.UserPreferences(),
    smartConfig: @Composable (MerchantProfile, List<WatchSource>) -> Unit = { _, _ -> },
    groupLinkSlot: @Composable (
        profile: MerchantProfile,
        sources: List<WatchSource>,
        onOpenManualBind: () -> Unit,
        onManageSources: () -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    pickupPoints: List<PickupPoint> = emptyList(),
    globalKeywords: StoredKeywordList = StoredKeywordList(),
    /** B16：识别试跑可比对的本机商家清单；为空时回退到当前商家。 */
    trialMerchants: List<MerchantProfile> = emptyList(),
    onAddWatchSource: (merchantId: String, name: String, type: WatchSourceType, keywordList: StoredKeywordList, pickupPointIds: List<String>) -> Unit = { _, _, _, _, _ -> },
    onAddWatchSourceWithTemplate: ((merchantId: String, name: String, type: WatchSourceType, keywordList: StoredKeywordList, pickupPointIds: List<String>, publicTemplateId: String?, confirmTriggerExpansion: Boolean) -> Unit)? = null,
    onApplyPublicTemplate: (sourceId: String, templateId: String, confirmTriggerExpansion: Boolean) -> Unit = { _, _, _ -> },
    onOpenNotificationWizard: (() -> Unit)? = null,
    onOpenGroupListImport: (() -> Unit)? = null,
    onUpdateWatchSource: (id: String, name: String, keywordList: StoredKeywordList, pickupPointIds: List<String>) -> Unit = { _, _, _, _ -> },
    onToggleWatchSource: (id: String, enabled: Boolean) -> Unit = { _, _ -> },
    onToggleSignalCreatesActivity: (id: String, enabled: Boolean) -> Unit = { _, _ -> },
    onUpdateWatchTriggerConfig: (
        id: String,
        triggerMode: TriggerMode,
        parseMode: ParseMode,
        triggerAtAll: Boolean,
        triggerSenders: List<String>,
        triggerAttachments: List<TriggerAttachmentKind>,
        triggerKeywords: List<String>,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onUpdateDeliveryConvention: (
        id: String,
        mode: com.campuseats.delivery.DeliveryMessageMode,
        courier: String?,
    ) -> Unit = { _, _, _ -> },
    onDeleteWatchSource: (id: String) -> Unit = {},
    /** 来源编辑里就地新增常用取餐点；返回新建的点，选择器自动勾选。 */
    onAddPickupPoint: suspend (String) -> PickupPoint? = { null },
    recordsSlot: @Composable (String) -> Unit = {},
    artHistory: List<String> = emptyList(),
    pantrySlot: @Composable (String) -> Unit = {},
    trackedSlot: @Composable (String) -> Unit = {},
    /** 食堂档口分区插槽：宿主注入挂在该食堂下的具名档口列表。 */
    stallsSlot: @Composable (MerchantProfile) -> Unit = {},
    /** #560 结构化菜单分区插槽：宿主注入该商家的单品档案（名称 / 别名 / 参考价 / 规格数）。 */
    menuSlot: @Composable (String) -> Unit = {},
    /** 「正在开的团」区块插槽：宿主注入该商家的开团活动列表。 */
    activitiesSlot: @Composable (String) -> Unit = {},
    /** AI 推测规律（ACTIVE）；锁定规则由商家资料与来源常用取餐点只读汇总。 */
    suspectedRules: List<SuspectedRule> = emptyList(),
    /** 升格：把某条推测规律写入对应锁定字段 / 追加进发团规律说明并移出推测区。 */
    onPromoteSuspectedRule: (String) -> Unit = {},
    /** #261：编辑后直接升格为锁定规则，并屏蔽原推测文案防复活。 */
    onEditAndPromoteSuspectedRule: (ruleId: String, editedText: String, pickupPointId: String?) -> Unit = { _, _, _ -> },
    /** 划掉屏蔽：置为 IGNORED，后续提炼不得复活同一条。 */
    onIgnoreSuspectedRule: (String) -> Unit = {},
    /** 一键清空该店全部生效中推测规律；`IGNORED` 永久屏蔽项保留，不写入新屏蔽。 */
    onClearActiveSuspectedRules: suspend () -> Unit = {},
    /** #237：在商家详情页或编辑发团来源弹窗里直接保存/清空「发团规律说明」。 */
    onUpdateRuleNote: (String?) -> Unit = {},
    /** #262：不规律本地来源按需升级 AI 托管提示（按来源 id 索引）。 */
    irregularSourceHints: Map<String, IrregularSourceUpgradeHint> = emptyMap(),
    onUpgradeSourceToAiHosted: (WatchSource) -> Unit = {},
    onDismissUpgradeHint: (String) -> Unit = {},
    /** B08：记录分区是否有内容（用餐 / 订单 / 囤货 / 关注单品）；为空隐藏。 */
    hasRecords: Boolean = false,
    /** B08：联系人分区是否有本机维护或确认导入资料；为空隐藏。 */
    hasContacts: Boolean = false,
    shareAction: @Composable () -> Unit = {},
    membershipEntry: @Composable (MerchantProfile, Boolean) -> Unit = { _, _ -> },
    savedEntryFavoriteStore: SavedEntryFavoriteStore? = null,
    joinFoodListSheet: @Composable (onDismiss: () -> Unit) -> Unit = {},
    onLogMeal: () -> Unit = {},
    hasMenuItems: Boolean = false,
    aiNotes: Boolean = true,
    onAiNotes: (Boolean) -> Unit = {},
    activityStripSlot: @Composable (String) -> Unit = {},
    useAsListReasonSheet: @Composable (reason: String, onDismiss: () -> Unit) -> Unit = { _, _ -> },
) {
    var showJoinSheet by remember { mutableStateOf(false) }
    var showUseAsReasonSheet by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showArchiveConfirm by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showAddSource by remember { mutableStateOf(false) }
    var managingGroups by remember(profile?.merchant?.id) { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<WatchSource?>(null) }
    var trialSource by remember { mutableStateOf<WatchSource?>(null) }
    var applyingTemplateForSourceId by remember { mutableStateOf<String?>(null) }
    var showApplyTemplateDialog by remember { mutableStateOf(false) }
    var showRuleDialog by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<BookingWindowRule?>(null) }
    var showOnlineRuleDialog by remember { mutableStateOf(false) }
    var showRuleNoteDialog by remember { mutableStateOf(false) }
    var editingSuspectedRule by remember { mutableStateOf<SuspectedRule?>(null) }
    // 空来源区块默认收起；已有来源时默认展开。数量变化（新增 / 解绑）时按当前是否有内容重置默认态。
    var sourceExpanded by remember(watchSources.size) { mutableStateOf(watchSources.isNotEmpty()) }

    val merchantTemplates = remember(profile?.merchant?.id, publicTemplates) {
        val mid = profile?.merchant?.id ?: return@remember emptyList()
        publicTemplates.filter { it.merchantId == mid }
    }

    val plainGroupChannels = profile?.channels.orEmpty().filter {
        it.platform == ChannelPlatform.WECHAT_GROUP && PlatformSchemes.isPlainWechatGroupTarget(it.rawTarget)
    }

    // B08：配置分区按供给形态决定；零售品牌无群规则 / 发团规律配置分区。记录 / 联系人空区隐藏。
    // Spec2-9：到店子类型（食堂 / 普通餐厅 / 饮品店 / 通用）决定食堂档口 / 推荐菜 / 菜单分流。
    val sections = DetailSections.resolve(
        supplyMode = profile?.merchant?.supplyMode ?: SupplyMode.DELIVERY,
        venueKind = profile?.merchant?.venueKind ?: OnSiteKind.GENERIC,
        hasRecords = hasRecords,
        hasContacts = hasContacts,
    )

    val merchantObj = profile?.merchant
    val groupMode = merchantObj?.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL ||
        merchantObj?.supplyMode == SupplyMode.ONLINE_BAKERY
    val hasMenuContent = hasMenuItems || !merchantObj?.menuText.isNullOrBlank()
    var activeDetailTab by rememberSaveable(merchantObj?.id, hasMenuContent) {
        mutableStateOf(if (hasMenuContent) 0 else 1)
    }

    Scaffold(
        containerColor = Paper.page,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Paper.page,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("merchant_detail_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = profile?.merchant?.let { merchant ->
                            if (merchant.supplyMode == SupplyMode.ON_SITE) {
                                merchant.venueKind.displayName
                            } else {
                                merchant.supplyMode.displayName
                            }
                        } ?: "商家详情",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Paper.ink,
                    )
                },
                actions = {
                    if (profile != null) {
                        Box(Modifier.testTag("detail_favorite_button")) {
                            favoriteEntry(profile) { showJoinSheet = true }
                        }
                        shareAction()
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.testTag("detail_edit_button"),
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "编辑商家",
                                tint = Paper.ink,
                            )
                        }
                        // 低频管理（归档 / 恢复、删除）收进顶栏更多菜单，不随记录区块被推走。
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("detail_more_menu_button"),
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                            ) {
                                val archived = profile.merchant.isArchived
                                DropdownMenuItem(
                                    text = { Text(if (archived) "取消归档" else "归档商家") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (archived) Icons.Default.Unarchive else Icons.Default.Archive,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        if (archived) onToggleArchive(false) else showArchiveConfirm = true
                                    },
                                    modifier = Modifier.testTag("detail_archive_button"),
                                )
                                DropdownMenuItem(
                                    text = { Text("删除商家") },
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        showDeleteConfirm = true
                                    },
                                    modifier = Modifier.testTag("detail_delete_button"),
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (profile != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Paper.page)
                        .navigationBarsPadding(),
                ) {
                    HorizontalDivider(color = Paper.edge)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        PaperAction(
                            label = "记一餐",
                            onClick = onLogMeal,
                            modifier = Modifier.testTag("merchant_detail_log_meal"),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        if (profile == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("未找到该商家信息", style = MaterialTheme.typography.titleMedium)
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val heroModeLabel = if (profile.merchant.supplyMode == SupplyMode.ON_SITE) {
                profile.merchant.venueKind.displayName
            } else {
                profile.merchant.supplyMode.displayName
            }
            val heroPlaceText = listOfNotNull(
                profile.merchant.canteen?.takeIf { it.isNotBlank() },
                profile.merchant.floor?.takeIf { it.isNotBlank() },
                profile.merchant.stall?.takeIf { it.isNotBlank() },
                profile.merchant.school?.takeIf { it.isNotBlank() },
                profile.merchant.campus?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            val preferredChannel = profile.channels.firstOrNull { it.isPreferred } ?: profile.channels.firstOrNull()
            val heroSummary = profile.merchant.publicIntro?.trim()?.takeIf { it.isNotEmpty() }
                ?: heroPlaceText.takeIf { it.isNotEmpty() }
                ?: preferredChannel?.platform?.displayName
            val stripeInk = WarmPaperPalette.StripeInk

            Card(
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 10.dp, bottomEnd = 10.dp),
                colors = CardDefaults.cardColors(containerColor = Paper.yellow),
                border = BorderStroke(1.dp, Paper.edge),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("merchant_hero_card"),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val stripHeight = 8.dp.toPx()
                            val step = 10.dp.toPx()
                            var x = -stripHeight
                            while (x < size.width + stripHeight) {
                                drawLine(
                                    color = stripeInk,
                                    start = Offset(x, stripHeight),
                                    end = Offset(x + 3.dp.toPx(), 0f),
                                    strokeWidth = 2.dp.toPx(),
                                )
                                x += step
                            }
                        }
                        .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "$heroModeLabel · ${profile.merchant.schedule.displayName} · ${profile.merchant.stance.displayName}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Paper.green,
                            )
                            Text(
                                text = profile.merchant.name,
                                fontSize = 28.sp,
                                lineHeight = 31.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Paper.ink,
                            )
                            if (!heroSummary.isNullOrBlank()) {
                                Text(
                                    text = heroSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("merchant_hero_summary"),
                                )
                            }
                            if (profile.merchant.aliases.isNotEmpty()) {
                                Text(
                                    text = profile.merchant.aliases.joinToString(" / "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        MerchantArt(profile, 84.dp, artHistory, editable = true)
                    }
                    if (profile.merchant.schedule == MerchantSchedule.TEMPORARY) {
                        val onSiteState = profile.merchant.onSiteState(todayEpochDay)
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            onClick = onMarkOpenToday,
                            enabled = onSiteState != OnSiteState.ON_SITE,
                            modifier = Modifier.testTag("mark_open_today"),
                        ) {
                            Text(
                                if (onSiteState == OnSiteState.ON_SITE) "今日已出摊" else "今天出摊了",
                                color = Paper.green,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    PaperDash()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showJoinSheet = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("merchant_join_food_list"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = null,
                                tint = Paper.green,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                "加入食单",
                                fontWeight = FontWeight.Bold,
                                color = Paper.green,
                                fontSize = 14.sp,
                            )
                        }
                        if (preferredChannel != null) {
                            TextButton(
                                onClick = { onLaunchChannel(preferredChannel) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("merchant_hero_launch_channel"),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = Paper.green,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    "直达${preferredChannel.platform.displayName}",
                                    fontWeight = FontWeight.Bold,
                                    color = Paper.green,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            activityStripSlot(profile.merchant.id)

            val tabLabels = listOf(
                "本期菜单",
                "渠道与位置",
                if (groupMode) "备注与规律" else "商家备注",
            )
            val tabTags = listOf(
                "merchant_detail_tab_menu",
                "merchant_detail_tab_channels",
                "merchant_detail_tab_notes",
            )
            val tabOrange = WarmPaperPalette.ActionOrange
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tabLabels.forEachIndexed { index, label ->
                    val selected = activeDetailTab == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 46.dp)
                            .clickable { activeDetailTab = index }
                            .drawBehind {
                                if (selected) {
                                    val y = size.height - 1.5.dp.toPx()
                                    drawLine(
                                        color = tabOrange,
                                        start = Offset(6.dp.toPx(), y),
                                        end = Offset(size.width - 6.dp.toPx(), y),
                                        strokeWidth = 3.dp.toPx(),
                                    )
                                }
                            }
                            .testTag(tabTags[index]),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (selected) Paper.ink else Paper.muted,
                            maxLines = 1,
                        )
                    }
                }
            }

            when (activeDetailTab) {
                0 -> PaperCard {
                    DetailSectionHeader(profile.merchant.supplyMode.menuSectionTitle(), "detail_menu_section")
                    menuSlot(profile.merchant.id)
                    profile.merchant.menuText?.takeIf { it.isNotBlank() }?.let { menu ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Paper.page,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("merchant_menu_card"),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("本期菜单", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                                Text(menu, style = MaterialTheme.typography.bodyMedium, color = Paper.ink)
                            }
                        }
                    }
                    if (sections.stallsVisible) {
                        DetailSectionHeader("档口", "detail_stalls_section")
                        stallsSlot(profile)
                    }
                    if (sections.recommendedDishesVisible) {
                        DetailSectionHeader("推荐菜", "detail_recommended_dishes_section")
                        trackedSlot(profile.merchant.id)
                    }
                }
                1 -> PaperCard {
                    if (heroPlaceText.isNotEmpty()) {
                        Text(
                            text = heroPlaceText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Paper.ink,
                        )
                        PaperDash()
                    }
                    Text(
                        text = "渠道入口（${profile.channels.size}）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Paper.ink,
                    )
                    if (profile.channels.isEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "尚未配置渠道入口，补充后可一键直达",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Paper.muted,
                                modifier = Modifier.weight(1f),
                            )
                            AddChannelEntryButton(onEdit = onEdit)
                        }
                    } else {
                        profile.channels.forEachIndexed { index, channel ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = channel.displayTitle(),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Paper.ink,
                                        )
                                        if (channel.isPreferred) {
                                            StatusPill(
                                                text = "首选",
                                                containerColor = Paper.yellow,
                                                contentColor = Paper.hot,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${channel.platform.displayName} · ${channel.rawTarget}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Paper.muted,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onLaunchChannel(channel) },
                                    modifier = Modifier.testTag("detail_launch_channel_$index"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("直达")
                                }
                            }
                            if (index < profile.channels.lastIndex) PaperDash()
                        }
                    }
                    profile.merchant.noteUrl?.let { url ->
                        OutlinedButton(
                            onClick = { onLaunchNoteUrl(url) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开攻略 / 菜单链接")
                        }
                    }
                    groupLinkSlot(
                        profile,
                        watchSources,
                        {
                            sourceExpanded = true
                            showAddSource = true
                        },
                        { managingGroups = true },
                    )
                    if (sections.contactsVisible) {
                        PaperDash()
                        DetailSectionHeader("联系人", "detail_contacts_section")
                        contacts()
                    }
                }
                else -> PaperCard {
                    profile.merchant.publicIntro?.takeIf { it.isNotBlank() }?.let { intro ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Paper.page,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("merchant_public_intro_card"),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("可分享介绍", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                                Text(intro, style = MaterialTheme.typography.bodyMedium, color = Paper.ink)
                            }
                        }
                    }
                    val mergedNotes = combinedNotes(profile.merchant.notes, profile.merchant.personalReview)
                    val hasLegacyReview = !profile.merchant.personalReview.isNullOrBlank()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Paper.page,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("merchant_notes_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("私人备注", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                                NoteVisibilityTag(NoteKind.MERCHANT_PRIVATE)
                            }
                            Text(
                                text = mergedNotes.ifBlank { "还没有备注" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (mergedNotes.isBlank()) Paper.muted else Paper.ink,
                            )
                            if (hasLegacyReview) {
                                Text(
                                    text = "已合并旧版“本人评价”，仍保留仅本机可见边界，不会自动外发。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.muted,
                                    modifier = Modifier.testTag("merchant_legacy_review_hint"),
                                )
                            }
                            if (mergedNotes.isNotBlank()) {
                                TextButton(
                                    onClick = { showUseAsReasonSheet = true },
                                    modifier = Modifier.testTag("merchant_notes_use_as_reason"),
                                ) {
                                    Text("用作食单推荐语", color = Paper.green, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                TextButton(
                                    onClick = onEdit,
                                    modifier = Modifier.testTag("merchant_notes_add_button"),
                                ) {
                                    Text("＋ 写备注", color = Paper.green, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    NotesPrivacy(aiNotes, onAiNotes)
                    if (sections.configVisible) {
                        PaperDash()
                        DetailSectionHeader("配置", "detail_config_section")
                        feedback()
                        MerchantMessageAdviceSection(messageAdviceSources)
                        smartConfig(profile, watchSources)

                        OperatingProfileSection(
                            merchantId = profile.merchant.id,
                            lockedRules = buildLockedRules(profile, watchSources, pickupPoints),
                            suspectedRules = if (watchSources.any { it.parseMode == ParseMode.AI_HOSTED }) {
                                suspectedRules.filter { it.status == SuspectedRuleStatus.ACTIVE }
                            } else emptyList(),
                            pickupPoints = pickupPoints,
                            merchantDefaultPointIds = profile.merchant.defaultPickupPointIds,
                            onUpdateDefaultPickupPoints = onUpdateDefaultPickupPoints,
                            onAddPickupPoint = onAddPickupPoint,
                            onPromote = onPromoteSuspectedRule,
                            onEdit = { editingSuspectedRule = it },
                            onIgnore = onIgnoreSuspectedRule,
                            onClearActive = onClearActiveSuspectedRules,
                            onEditRuleNote = { showRuleNoteDialog = true },
                        )

                        Text(
                            text = "常用预订窗口（${profile.merchant.bookingWindowRules.size}）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        profile.merchant.bookingWindowRules.forEach { rule ->
                            BookingRuleCard(
                                rule = rule,
                                onEdit = { editingRule = rule; showRuleDialog = true },
                                onRemove = {
                                    onUpdateBookingWindowRules(
                                        profile.merchant.bookingWindowRules.filterNot { it.id == rule.id },
                                    )
                                },
                            )
                        }
                        FilledTonalButton(
                            onClick = { editingRule = null; showRuleDialog = true },
                            modifier = Modifier.testTag("detail_booking_rules_add"),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("添加规则")
                        }

                        if (profile.merchant.supplyMode == SupplyMode.ONLINE_BAKERY) {
                            val onlineRule = profile.merchant.onlineScheduleRule
                            Text(
                                text = "线上发团规律",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                onlineRule.describe(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Paper.muted,
                                modifier = Modifier.testTag("detail_online_rule_summary"),
                            )
                            FilledTonalButton(
                                onClick = { showOnlineRuleDialog = true },
                                modifier = Modifier.testTag("detail_online_rule_edit"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("编辑线上规律")
                            }
                        }

                        MerchantReferenceRulesCard(
                            merchantId = profile.merchant.id,
                            templates = merchantTemplates,
                            watchSources = watchSources,
                            onOpenNotificationWizard = onOpenNotificationWizard,
                            onOpenGroupListImport = onOpenGroupListImport,
                            onOpenManualBind = { showAddSource = true },
                            onOpenApplyToExisting = { source ->
                                applyingTemplateForSourceId = source?.id
                                showApplyTemplateDialog = true
                            },
                        )

                        CollapsibleSectionHeader(
                            title = "发团来源（${watchSources.size}）",
                            expanded = sourceExpanded,
                            onToggle = { sourceExpanded = !sourceExpanded },
                            expandTag = "detail_source_expand",
                            modifier = Modifier.testTag("detail_source_section"),
                        ) {
                            FilledTonalButton(
                                onClick = { showAddSource = true },
                                modifier = Modifier.testTag("detail_add_source_button"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("绑定来源")
                            }
                        }

                        if (sourceExpanded) {
                            if (watchSources.isEmpty()) {
                                Text(
                                    text = "未绑定发团来源，绑定后可自动抓开团。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.muted,
                                )
                            }

                            watchSources.forEachIndexed { index, source ->
                                Card(
                                    onClick = { editingSource = source },
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = Paper.page),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("detail_source_card_$index"),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                source.sourceName,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                source.sourceType.displayName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Paper.muted,
                                            )
                                            Text(
                                                source.keywordListSummary(globalKeywords),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Paper.muted,
                                            )
                                            Text(
                                                source.triggerParseSummary(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Paper.muted,
                                                modifier = Modifier.testTag("detail_source_mode_summary_$index"),
                                            )
                                            Text(
                                                source.pickupPointSummary(
                                                    points = pickupPoints,
                                                    merchantDefaultPointIds = profile.merchant.defaultPickupPointIds,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Paper.muted,
                                            )
                                            if (source.hasEmptyCondition) {
                                                Text(
                                                    "未设置触发条件 · 暂不解析",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.testTag("detail_empty_condition_$index"),
                                                )
                                            }
                                            if (merchantTemplates.isNotEmpty()) {
                                                TextButton(
                                                    onClick = {
                                                        applyingTemplateForSourceId = source.id
                                                        showApplyTemplateDialog = true
                                                    },
                                                    modifier = Modifier.testTag("detail_source_apply_template_$index"),
                                                ) {
                                                    Text("套用参考规则")
                                                }
                                            }
                                            TextButton(
                                                onClick = { trialSource = source },
                                                modifier = Modifier.testTag("detail_source_trial_$index"),
                                            ) {
                                                Text("识别试跑")
                                            }
                                        }
                                        Checkbox(
                                            checked = source.enabled,
                                            onCheckedChange = { onToggleWatchSource(source.id, it) },
                                            modifier = Modifier.testTag("detail_source_switch_$index"),
                                        )
                                    }
                                    irregularSourceHints[source.id]?.let { hint ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp)
                                                .padding(bottom = 12.dp)
                                                .testTag("source_upgrade_hint_${source.id}"),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = hint.message,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    TextButton(
                                                        onClick = { onDismissUpgradeHint(source.id) },
                                                        modifier = Modifier.testTag("upgrade_hint_dismiss_${source.id}"),
                                                    ) {
                                                        Text("忽略")
                                                    }
                                                    FilledTonalButton(
                                                        onClick = { onUpgradeSourceToAiHosted(source) },
                                                        modifier = Modifier.testTag("upgrade_hint_enable_${source.id}"),
                                                    ) {
                                                        Text("查看智能增强")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            membershipEntry(profile, showJoinSheet)

            DetailSectionHeader("概览", "detail_overview_section")
            PaperCard {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SupplyModePill(profile.merchant.supplyMode)
                    if (savedEntryFavoriteStore == null) StancePill(profile.merchant.stance)
                    if (profile.merchant.isArchived) {
                        StatusPill(
                            text = "已归档",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    profile.groups.forEach { group ->
                        StatusPill(
                            text = "#${group.name}",
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (profile.merchant.supplyMode == SupplyMode.DELIVERY) {
                    takeoutEntry(profile)
                }

                Text(
                    text = "商家印象",
                    style = MaterialTheme.typography.labelMedium,
                    color = Paper.muted,
                )
                if (savedEntryFavoriteStore != null) {
                    SavedEntryActions(
                        savedEntryFavoriteStore,
                        localMerchantFavorite(profile.merchant.id, profile.merchant.name),
                        profile.merchant.stance,
                        onUpdateStance,
                        showFavoriteChip = false,
                    )
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MerchantStance.entries.forEach { item ->
                        FilterChip(
                            selected = profile.merchant.stance == item,
                            onClick = { onUpdateStance(item) },
                            label = { Text(item.displayName) },
                        )
                    }
                }
            }

            if (sections.recordsVisible) {
                DetailSectionHeader("记录", "detail_records_section")
                activitiesSlot(profile.merchant.id)
                pantrySlot(profile.merchant.id)
                if (sections.trackedSlotInRecords()) {
                    trackedSlot(profile.merchant.id)
                }
                recordsSlot(profile.merchant.id)
            }

            if (showRuleDialog) {
                BookingRuleDialog(
                    existing = editingRule,
                    onDismiss = { showRuleDialog = false },
                    onSave = { saved ->
                        val current = profile.merchant.bookingWindowRules
                        val next = editingRule
                            ?.let { current.map { if (it.id == saved.id) saved else it } }
                            ?: current + saved
                        onUpdateBookingWindowRules(next)
                        showRuleDialog = false
                    },
                )
            }

            if (showOnlineRuleDialog) {
                OnlineScheduleRuleDialog(
                    existing = profile.merchant.onlineScheduleRule,
                    onDismiss = { showOnlineRuleDialog = false },
                    onSave = { saved ->
                        onUpdateOnlineScheduleRule(saved)
                        showOnlineRuleDialog = false
                    },
                )
            }

            Spacer(Modifier.height(72.dp))
        }
    }

    if (showJoinSheet) {
        joinFoodListSheet { showJoinSheet = false }
    }

    if (showUseAsReasonSheet && profile != null) {
        val mergedNotes = combinedNotes(profile.merchant.notes, profile.merchant.personalReview)
        if (mergedNotes.isNotBlank()) {
            useAsListReasonSheet(mergedNotes) { showUseAsReasonSheet = false }
        }
    }

    if (showArchiveConfirm) {
        MerchantArchiveConfirmDialog(
            merchantName = profile?.merchant?.name.orEmpty(),
            onDismiss = { showArchiveConfirm = false },
            onConfirm = {
                showArchiveConfirm = false
                onToggleArchive(true)
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除商家") },
            text = { Text("确定要删除“${profile?.merchant?.name.orEmpty()}”吗？删除后可在下方提示中一键撤销。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onSoftDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_button"),
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (managingGroups) {
        ManageMerchantGroupsDialog(
            sources = watchSources,
            hasRules = merchantTemplates.isNotEmpty(),
            onEdit = {
                managingGroups = false
                editingSource = it
            },
            onApply = {
                managingGroups = false
                applyingTemplateForSourceId = it.id
                showApplyTemplateDialog = true
            },
            onAdd = {
                managingGroups = false
                showAddSource = true
            },
            onDismiss = { managingGroups = false },
        )
    }

    if (showAddSource) {
        WatchSourceAddDialog(
            prefills = plainGroupChannels.map { it.rawTarget },
            points = pickupPoints,
            merchantDefaultPointIds = profile?.merchant?.defaultPickupPointIds.orEmpty(),
            globalKeywords = globalKeywords,
            defaultTriggerAtAll = sourcePreferences.newSourceAtAll,
            publicTemplates = merchantTemplates,
            onOpenNotificationWizard = onOpenNotificationWizard?.let { open ->
                {
                    showAddSource = false
                    open()
                }
            },
            onOpenGroupListImport = onOpenGroupListImport?.let { open ->
                {
                    showAddSource = false
                    open()
                }
            },
            onDismiss = { showAddSource = false },
            onAddPickupPoint = onAddPickupPoint,
            onConfirm = { name, type, keywordList, pointIds, templateId, confirmExpansion ->
                profile?.let {
                    if (onAddWatchSourceWithTemplate != null) {
                        onAddWatchSourceWithTemplate(
                            it.merchant.id,
                            name,
                            type,
                            keywordList,
                            pointIds,
                            templateId,
                            confirmExpansion,
                        )
                    } else {
                        onAddWatchSource(it.merchant.id, name, type, keywordList, pointIds)
                    }
                }
                showAddSource = false
            },
        )
    }

    if (showApplyTemplateDialog && merchantTemplates.isNotEmpty() && watchSources.isNotEmpty()) {
        ApplyPublicTemplateDialog(
            watchSources = watchSources,
            initialSourceId = applyingTemplateForSourceId,
            templates = merchantTemplates,
            globalKeywords = globalKeywords,
            onDismiss = {
                showApplyTemplateDialog = false
                applyingTemplateForSourceId = null
            },
            onConfirm = { sourceId, templateId, confirmExpansion ->
                onApplyPublicTemplate(sourceId, templateId, confirmExpansion)
                showApplyTemplateDialog = false
                applyingTemplateForSourceId = null
            },
        )
    }

    editingSource?.let { source ->
        WatchSourceEditDialog(
            sourcePreferences = sourcePreferences,
            onGroupMuteChange = if (source.sourceType == WatchSourceType.GROUP_CHAT && isConfirmedSource(source)) {
                { mode -> onGroupMuteChange(source.id, mode) }
            } else null,
            source = source,
            points = pickupPoints,
            merchantDefaultPointIds = profile?.merchant?.defaultPickupPointIds.orEmpty(),
            globalKeywords = globalKeywords,
            initialRuleNote = profile?.merchant?.ruleNote.orEmpty(),
            onDismiss = { editingSource = null },
            onAddPickupPoint = onAddPickupPoint,
            onSave = { name, keywordList, pointIds, ruleNoteDraft ->
                onUpdateWatchSource(source.id, name, keywordList, pointIds)
                onUpdateRuleNote(ruleNoteDraft)
                editingSource = null
            },
            onDelete = {
                onDeleteWatchSource(source.id)
                editingSource = null
            },
            onSaveTrigger = { mode, parse, atAll, senders, attachments, keywords ->
                onUpdateWatchTriggerConfig(source.id, mode, parse, atAll, senders, attachments, keywords)
                editingSource = null
            },
            onSaveDeliveryConvention = { mode, courier ->
                onUpdateDeliveryConvention(source.id, mode, courier)
            },
        )
    }

    trialSource?.let { trial ->
        MessageTrialDialog(
            merchants = trialMerchants.ifEmpty { listOfNotNull(profile) },
            source = trial,
            onDismiss = { trialSource = null },
        )
    }

    editingSuspectedRule?.let { rule ->
        EditAndPromoteSuspectedRuleDialog(
            rule = rule,
            pickupPoints = pickupPoints,
            onDismiss = { editingSuspectedRule = null },
            onConfirm = { editedText, pickupPointId ->
                onEditAndPromoteSuspectedRule(rule.id, editedText, pickupPointId)
                editingSuspectedRule = null
            },
        )
    }

    if (showRuleNoteDialog) {
        var ruleNoteDraft by remember(profile?.merchant?.ruleNote) {
            mutableStateOf(profile?.merchant?.ruleNote.orEmpty())
        }
        AlertDialog(
            onDismissRequest = { showRuleNoteDialog = false },
            modifier = Modifier.testTag("detail_rule_note_dialog"),
            title = { Text("发团规律说明") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "仅作发团与识图参考（不会发给推荐或采购 AI）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = ruleNoteDraft,
                        onValueChange = { ruleNoteDraft = it },
                        label = { Text("发团规律说明（选填）") },
                        placeholder = { Text("如：每天中午 12 点开团、周三不出摊") },
                        minLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_rule_note_input"),
                    )
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onUpdateRuleNote(ruleNoteDraft.trim().takeIf { it.isNotEmpty() })
                        showRuleNoteDialog = false
                    },
                    modifier = Modifier.testTag("detail_rule_note_save"),
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRuleNoteDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DetailSectionHeader(title: String, tag: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(tag),
    )
}

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

private fun repeatShortLabel(repeat: BookingRepeat): String = when (repeat) {
    BookingRepeat.DAILY -> "每天"
    BookingRepeat.WEEKLY -> "每周"
    BookingRepeat.MONTHLY -> "每月"
}

private fun repeatDetailLabel(rule: BookingWindowRule): String? = when (rule.repeat) {
    BookingRepeat.DAILY -> null
    BookingRepeat.WEEKLY -> if (rule.isWorkdays) {
        "工作日"
    } else {
        rule.weekDays.sorted()
            .joinToString("、") { WEEKDAY_LABELS[(it - 1).coerceIn(0, 6)] }
            .let { "每周 $it" }
    }
    BookingRepeat.MONTHLY -> rule.monthDays.sorted().joinToString("、") { "${it} 日" }
        .let { "每月 $it" }
}

private fun offsetLabel(offset: Int): String = when {
    offset <= 0 -> ""
    offset == 1 -> "，前一日傍晚开订"
    else -> "，提前 $offset 天开订"
}

@Composable
private fun BookingRuleCard(
    rule: BookingWindowRule,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_booking_rule_${rule.id}_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(
                    text = rule.slot.displayName,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    repeatShortLabel(rule.repeat),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("detail_booking_rule_${rule.id}_edit"),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑规则")
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("detail_booking_rule_${rule.id}_remove"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "删除规则")
                }
            }
            val openText = rule.openMinuteOfDay?.let { "${MealBookingWindow.formatMinute(it)} 开订" }
            val cutoffText = rule.cutoffMinuteOfDay?.let { "${MealBookingWindow.formatMinute(it)} 截单" }
            val pickupText = rule.pickupMinuteOfDay?.let { "取餐 ${MealBookingWindow.formatMinute(it)}" }
            val windowPart = when {
                openText != null && cutoffText != null -> "$openText → $cutoffText${offsetLabel(rule.openDayOffset)}"
                openText != null -> "$openText${offsetLabel(rule.openDayOffset)}"
                cutoffText != null -> cutoffText
                else -> null
            }
            val cutoffOffset = if (rule.cutoffDayOffset > 0 && cutoffText != null) {
                "提前 ${rule.cutoffDayOffset} 天截单"
            } else null
            val summaryLine = listOfNotNull(windowPart, cutoffOffset, pickupText).joinToString(" · ")
            Text(
                text = summaryLine.ifEmpty { "未配置时刻" },
                style = MaterialTheme.typography.bodyMedium,
            )
            repeatDetailLabel(rule)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private enum class BookingTimeTarget { OPEN, CUTOFF, PICKUP }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BookingRuleDialog(
    existing: BookingWindowRule?,
    onDismiss: () -> Unit,
    onSave: (BookingWindowRule) -> Unit,
) {
    var slot by remember { mutableStateOf(existing?.slot ?: CampusMealSlot.LUNCH) }
    var repeat by remember { mutableStateOf(existing?.repeat ?: BookingRepeat.DAILY) }
    var weekDays by remember { mutableStateOf(existing?.weekDays?.toSet() ?: emptySet()) }
    var monthDays by remember { mutableStateOf(existing?.monthDays?.toSet() ?: emptySet()) }
    var openMinute by remember {
        mutableStateOf<Int?>(if (existing == null) 9 * 60 else existing.openMinuteOfDay)
    }
    var cutoffMinute by remember {
        mutableStateOf<Int?>(if (existing == null) 11 * 60 else existing.cutoffMinuteOfDay)
    }
    var pickupMinute by remember { mutableStateOf<Int?>(existing?.pickupMinuteOfDay) }
    var openDayOffset by remember {
        mutableStateOf((existing?.openDayOffset ?: 0).coerceIn(0, MAX_CUSTOM_OPEN_DAY_OFFSET))
    }
    var cutoffDayOffset by remember { mutableStateOf(existing?.cutoffDayOffset ?: 0) }
    var customOffsetExpanded by remember {
        mutableStateOf((existing?.openDayOffset ?: 0) >= MIN_CUSTOM_OPEN_DAY_OFFSET)
    }
    var timePickerTarget by remember { mutableStateOf<BookingTimeTarget?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val openDayMode = if (customOffsetExpanded) OpenDayMode.CUSTOM else openDayModeFor(openDayOffset)
    val previewText = formatBookingRulePreview(
        repeat = repeat,
        weekDays = weekDays,
        monthDays = monthDays,
        openMinuteOfDay = openMinute,
        cutoffMinuteOfDay = cutoffMinute,
        openDayOffset = openDayOffset,
        cutoffDayOffset = cutoffDayOffset,
        pickupMinuteOfDay = pickupMinute,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "添加预订规则" else "编辑预订规则") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "常用快捷预设",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BOOKING_WINDOW_PRESETS.forEach { preset ->
                        val matched = slot == preset.slot &&
                            openMinute == preset.openMinuteOfDay &&
                            cutoffMinute == preset.cutoffMinuteOfDay &&
                            openDayOffset == preset.openDayOffset && cutoffDayOffset == 0
                        FilterChip(
                            selected = matched,
                            onClick = {
                                slot = preset.slot
                                openMinute = preset.openMinuteOfDay
                                cutoffMinute = preset.cutoffMinuteOfDay
                                openDayOffset = preset.openDayOffset
                                cutoffDayOffset = 0
                                customOffsetExpanded = preset.openDayOffset >= MIN_CUSTOM_OPEN_DAY_OFFSET
                                validationError = null
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("rule_dialog_preset_${preset.id}"),
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CampusMealSlot.entries.forEach { s ->
                        FilterChip(
                            selected = slot == s,
                            onClick = { slot = s },
                            label = { Text(s.displayName) },
                            modifier = Modifier.testTag("rule_dialog_slot_${s.name.lowercase()}"),
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BookingRepeat.entries.forEach { r ->
                        FilterChip(
                            selected = repeat == r,
                            onClick = { repeat = r; validationError = null },
                            label = { Text(repeatShortLabel(r)) },
                            modifier = Modifier.testTag("rule_dialog_repeat_${r.name.lowercase()}"),
                        )
                    }
                }
                if (repeat == BookingRepeat.WEEKLY) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = weekDays.sorted().distinct() == WORKDAY_WEEKDAYS,
                            onClick = {
                                weekDays = if (weekDays.sorted().distinct() == WORKDAY_WEEKDAYS) {
                                    emptySet()
                                } else {
                                    WORKDAY_WEEKDAYS.toSet()
                                }
                                validationError = null
                            },
                            label = { Text("工作日") },
                            modifier = Modifier.testTag("rule_dialog_workdays"),
                        )
                        WEEKDAY_LABELS.forEachIndexed { index, label ->
                            val iso = index + 1
                            FilterChip(
                                selected = iso in weekDays,
                                onClick = {
                                    weekDays = if (iso in weekDays) weekDays - iso else weekDays + iso
                                    validationError = null
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("rule_dialog_weekday_$iso"),
                            )
                        }
                    }
                }
                if (repeat == BookingRepeat.MONTHLY) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..31).forEach { day ->
                            FilterChip(
                                selected = day in monthDays,
                                onClick = {
                                    monthDays = if (day in monthDays) monthDays - day else monthDays + day
                                    validationError = null
                                },
                                label = { Text(day.toString()) },
                                modifier = Modifier.testTag("rule_dialog_monthday_$day"),
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { timePickerTarget = BookingTimeTarget.OPEN },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("rule_dialog_open_time"),
                        ) {
                            Text(
                                openMinute?.let { "开订 ${MealBookingWindow.formatMinute(it)}" }
                                    ?: "开订 未设",
                            )
                        }
                        if (openMinute != null) {
                            TextButton(
                                onClick = {
                                    openMinute = null
                                    validationError = null
                                },
                                modifier = Modifier.testTag("rule_dialog_open_clear"),
                            ) {
                                Text("×")
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { timePickerTarget = BookingTimeTarget.CUTOFF },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("rule_dialog_cutoff_time"),
                        ) {
                            Text(
                                cutoffMinute?.let { "截单 ${MealBookingWindow.formatMinute(it)}" }
                                    ?: "截单 未设",
                            )
                        }
                        if (cutoffMinute != null) {
                            TextButton(
                                onClick = {
                                    cutoffMinute = null
                                    validationError = null
                                },
                                modifier = Modifier.testTag("rule_dialog_cutoff_clear"),
                            ) {
                                Text("×")
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { timePickerTarget = BookingTimeTarget.PICKUP },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("booking_rule_pickup_time"),
                        ) {
                            Text(
                                pickupMinute?.let { "取餐 ${MealBookingWindow.formatMinute(it)}" }
                                    ?: "常规取餐 未设（选填）",
                            )
                        }
                        if (pickupMinute != null) {
                            TextButton(
                                onClick = {
                                    pickupMinute = null
                                    validationError = null
                                },
                                modifier = Modifier.testTag("booking_rule_pickup_clear"),
                            ) {
                                Text("×")
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = openDayMode == OpenDayMode.SAME_DAY,
                        onClick = {
                            openDayOffset = 0
                            customOffsetExpanded = false
                        },
                        label = { Text(OpenDayMode.SAME_DAY.label) },
                        modifier = Modifier.testTag("rule_dialog_offset_same_day"),
                    )
                    FilterChip(
                        selected = openDayMode == OpenDayMode.PREVIOUS_DAY,
                        onClick = {
                            openDayOffset = 1
                            customOffsetExpanded = false
                        },
                        label = { Text(OpenDayMode.PREVIOUS_DAY.label) },
                        modifier = Modifier.testTag("rule_dialog_offset_prev_day"),
                    )
                    FilterChip(
                        selected = openDayMode == OpenDayMode.CUSTOM,
                        onClick = {
                            customOffsetExpanded = true
                            if (openDayOffset < MIN_CUSTOM_OPEN_DAY_OFFSET) {
                                openDayOffset = MIN_CUSTOM_OPEN_DAY_OFFSET
                            }
                        },
                        label = { Text(OpenDayMode.CUSTOM.label) },
                        modifier = Modifier.testTag("rule_dialog_offset_custom"),
                    )
                }
                if (customOffsetExpanded) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.testTag("rule_dialog_offset_stepper"),
                    ) {
                        OutlinedButton(
                            onClick = {
                                openDayOffset = (openDayOffset - 1).coerceAtLeast(MIN_CUSTOM_OPEN_DAY_OFFSET)
                            },
                            enabled = openDayOffset > MIN_CUSTOM_OPEN_DAY_OFFSET,
                            modifier = Modifier.testTag("rule_dialog_offset_dec"),
                        ) {
                            Text("-")
                        }
                        Text(
                            text = "提前 $openDayOffset 天开订",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("rule_dialog_offset_value"),
                        )
                        OutlinedButton(
                            onClick = {
                                openDayOffset = (openDayOffset + 1).coerceAtMost(MAX_CUSTOM_OPEN_DAY_OFFSET)
                            },
                            enabled = openDayOffset < MAX_CUSTOM_OPEN_DAY_OFFSET,
                            modifier = Modifier.testTag("rule_dialog_offset_inc"),
                        ) {
                            Text("+")
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { cutoffDayOffset--; validationError = null },
                        enabled = cutoffDayOffset > 0,
                        modifier = Modifier.testTag("rule_dialog_cutoff_offset_dec"),
                    ) { Text("−") }
                    Text(if (cutoffDayOffset == 0) "用餐当天截单" else "提前 $cutoffDayOffset 天截单")
                    TextButton(
                        onClick = { cutoffDayOffset++; validationError = null },
                        enabled = cutoffDayOffset < MAX_CUSTOM_OPEN_DAY_OFFSET,
                        modifier = Modifier.testTag("rule_dialog_cutoff_offset_inc"),
                    ) { Text("+") }
                }
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("rule_dialog_preview"),
                    )
                }
                val livePickupError = BookingWindowRule(
                    id = existing?.id ?: "",
                    slot = slot,
                    openMinuteOfDay = openMinute,
                    cutoffMinuteOfDay = cutoffMinute,
                    openDayOffset = openDayOffset,
                    cutoffDayOffset = cutoffDayOffset,
                    pickupMinuteOfDay = pickupMinute,
                ).validatePickupAfterCutoff()
                val displayedError = validationError ?: livePickupError
                if (displayedError != null) {
                    Text(
                        displayedError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("rule_dialog_error"),
                    )
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    val weekdayOk = repeat != BookingRepeat.WEEKLY || weekDays.isNotEmpty()
                    val monthdayOk = repeat != BookingRepeat.MONTHLY || monthDays.isNotEmpty()
                    val candidate = BookingWindowRule(
                        id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                        slot = slot,
                        repeat = repeat,
                        weekDays = weekDays.sorted(),
                        monthDays = monthDays.sorted(),
                        openMinuteOfDay = openMinute,
                        cutoffMinuteOfDay = cutoffMinute,
                        openDayOffset = openDayOffset,
                        cutoffDayOffset = cutoffDayOffset,
                        pickupMinuteOfDay = pickupMinute,
                    )
                    val pickupError = candidate.validatePickupAfterCutoff()
                    when {
                        !weekdayOk || !monthdayOk -> {
                            validationError = "每周 / 每月规则需至少选择一天"
                        }
                        !candidate.isConfigured -> {
                            validationError = "请至少设置开订、截单或常规取餐时刻之一"
                        }
                        pickupError != null -> {
                            validationError = pickupError
                        }
                        else -> {
                            onSave(candidate)
                        }
                    }
                },
                modifier = Modifier.testTag("rule_dialog_save"),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("rule_dialog_cancel"),
            ) {
                Text("取消")
            }
        },
    )

    timePickerTarget?.let { target ->
        val initialMinute = when (target) {
            BookingTimeTarget.OPEN -> openMinute ?: (9 * 60)
            BookingTimeTarget.CUTOFF -> cutoffMinute ?: (11 * 60)
            BookingTimeTarget.PICKUP -> pickupMinute ?: when (slot) {
                CampusMealSlot.BREAKFAST -> 7 * 60 + 30
                CampusMealSlot.LUNCH -> 12 * 60
                CampusMealSlot.DINNER -> 18 * 60
            }
        }
        val pickerState = rememberTimePickerState(
            initialHour = initialMinute / 60,
            initialMinute = initialMinute % 60,
            is24Hour = true,
        )
        var useKeyboardInput by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { timePickerTarget = null },
            modifier = Modifier.testTag("rule_dialog_time_picker"),
            title = {
                Text(
                    when (target) {
                        BookingTimeTarget.OPEN -> "选择开订时间"
                        BookingTimeTarget.CUTOFF -> "选择截单时间"
                        BookingTimeTarget.PICKUP -> "选择常规取餐时间"
                    },
                )
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    TextButton(
                        onClick = { useKeyboardInput = !useKeyboardInput },
                        modifier = Modifier.testTag("rule_dialog_time_picker_toggle_input"),
                    ) {
                        Text(if (useKeyboardInput) "切回表盘选择" else "切换数字输入")
                    }
                    if (useKeyboardInput) {
                        TimeInput(state = pickerState)
                    } else {
                        TimePicker(state = pickerState)
                    }
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        val chosen = pickerState.hour * 60 + pickerState.minute
                        when (target) {
                            BookingTimeTarget.OPEN -> openMinute = chosen
                            BookingTimeTarget.CUTOFF -> cutoffMinute = chosen
                            BookingTimeTarget.PICKUP -> pickupMinute = chosen
                        }
                        validationError = null
                        val openVal = openMinute
                        val cutoffVal = cutoffMinute
                        if (target != BookingTimeTarget.PICKUP && openVal != null && cutoffVal != null) {
                            val nextOffset = inferOpenDayOffset(openVal, cutoffVal, openDayOffset)
                            openDayOffset = nextOffset
                            if (nextOffset >= MIN_CUSTOM_OPEN_DAY_OFFSET) {
                                customOffsetExpanded = true
                            }
                        }
                        timePickerTarget = null
                    },
                    modifier = Modifier.testTag("rule_dialog_time_picker_confirm"),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { timePickerTarget = null },
                    modifier = Modifier.testTag("rule_dialog_time_picker_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun WatchSourceAddDialog(
    prefills: List<String>,
    points: List<PickupPoint>,
    merchantDefaultPointIds: List<String>,
    globalKeywords: StoredKeywordList,
    defaultTriggerAtAll: Boolean,
    publicTemplates: List<PublicGroupTemplateEntity>,
    onOpenNotificationWizard: (() -> Unit)?,
    onOpenGroupListImport: (() -> Unit)?,
    onDismiss: () -> Unit,
    onAddPickupPoint: suspend (String) -> PickupPoint?,
    onConfirm: (
        name: String,
        type: WatchSourceType,
        keywordList: StoredKeywordList,
        pointIds: List<String>,
        publicTemplateId: String?,
        confirmTriggerExpansion: Boolean,
    ) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(WatchSourceType.GROUP_CHAT) }
    var selectedPointIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var templateChoice by remember { mutableStateOf<GroupTemplateChoice?>(null) }
    val selectedTemplateId = if (type == WatchSourceType.GROUP_CHAT) {
        templateChoice.resolveFor(publicTemplates.firstOrNull()?.merchantId, publicTemplates)
    } else null
    var confirmTriggerExpansion by remember(name, type, selectedTemplateId) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selectedTemplate = publicTemplates.firstOrNull { it.id == selectedTemplateId }
    val templatePreview = remember(selectedTemplate, globalKeywords, defaultTriggerAtAll) {
        selectedTemplate?.let { previewPublicTemplate(null, it, globalKeywords, defaultTriggerAtAll) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("绑定发团来源") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WatchSourceType.entries.forEach { option ->
                            FilterChip(
                                selected = type == option,
                                onClick = { type = option },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("detail_source_type_${option.name}"),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            error = null
                        },
                        label = { Text("通知里的群名 / 好友名") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_source_name_input"),
                    )
                    if (prefills.isNotEmpty()) {
                        TextButton(
                            onClick = { name = prefills.first() },
                            modifier = Modifier.testTag("detail_source_prefill_button"),
                        ) {
                            Text("从微信群渠道入口带入")
                        }
                    }
                    if (onOpenNotificationWizard != null || onOpenGroupListImport != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            onOpenNotificationWizard?.let { open ->
                                OutlinedButton(
                                    onClick = open,
                                    modifier = Modifier.testTag("detail_source_add_from_notifications"),
                                ) { Text("从最近通知选群") }
                            }
                            onOpenGroupListImport?.let { open ->
                                OutlinedButton(
                                    onClick = open,
                                    modifier = Modifier.testTag("detail_source_add_from_screenshot"),
                                ) { Text("从群列表截图导入") }
                            }
                        }
                    }
                    Text(
                        "默认跟随全局词表（${globalKeywords.totalCount()} 个词），新群从纯本地识别开始。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (type == WatchSourceType.GROUP_CHAT && publicTemplates.isNotEmpty()) {
                        PublicTemplatePicker(
                            templates = publicTemplates,
                            selectedId = selectedTemplateId,
                            declined = templateChoice == GroupTemplateChoice(null),
                            onSelect = { id ->
                                templateChoice = GroupTemplateChoice(id)
                                confirmTriggerExpansion = false
                                error = null
                            },
                            tagPrefix = "detail_source_add_template",
                            globalKeywords = globalKeywords,
                            defaultTriggerAtAll = defaultTriggerAtAll,
                            confirmTriggerExpansion = confirmTriggerExpansion,
                            onConfirmTriggerExpansionChange = null,
                        )
                    }
                    SourcePickupPointPicker(
                        points = points,
                        selectedIds = selectedPointIds,
                        onToggle = { id ->
                            selectedPointIds = if (id in selectedPointIds) selectedPointIds - id else selectedPointIds + id
                        },
                        onAddPickupPoint = onAddPickupPoint,
                        tagPrefix = "detail_source_add",
                        merchantDefaultPointIds = merchantDefaultPointIds,
                        onRestoreMerchantDefault = { selectedPointIds = emptySet() },
                    )
                }
                if (templatePreview?.expandsTriggerScope == true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = confirmTriggerExpansion,
                            onCheckedChange = {
                                confirmTriggerExpansion = it
                                error = null
                            },
                            modifier = Modifier.testTag("detail_source_add_template_confirm_expand"),
                        )
                        Text(
                            text = "确认扩大触发范围",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("detail_source_add_error"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleaned = name.trim()
                    when {
                        cleaned.isEmpty() -> error = "请填写通知里的群名或好友名"
                        type == WatchSourceType.GROUP_CHAT && needsRuleChoice(
                            templateChoice, publicTemplates.firstOrNull()?.merchantId, publicTemplates,
                        ) -> error = GROUP_RULE_CHOICE_HINT
                        templatePreview?.expandsTriggerScope == true && !confirmTriggerExpansion ->
                            error = "请先确认扩大触发范围后再绑定"
                        else -> onConfirm(
                            cleaned,
                            type,
                            globalKeywords,
                            selectedPointIds.toList(),
                            selectedTemplateId,
                            confirmTriggerExpansion,
                        )
                    }
                },
                modifier = Modifier.testTag("detail_source_add_confirm"),
            ) {
                Text("绑定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchSourceEditDialog(
    onGroupMuteChange: ((GroupNotificationMuteOverride) -> Unit)?,
    sourcePreferences: com.campuseats.storage.UserPreferences,
    source: WatchSource,
    points: List<PickupPoint>,
    merchantDefaultPointIds: List<String>,
    globalKeywords: StoredKeywordList,
    initialRuleNote: String = "",
    onDismiss: () -> Unit,
    onAddPickupPoint: suspend (String) -> PickupPoint?,
    onSave: (name: String, keywordList: StoredKeywordList, pointIds: List<String>, ruleNote: String?) -> Unit,
    onDelete: () -> Unit,
    onSaveTrigger: (
        triggerMode: TriggerMode,
        parseMode: ParseMode,
        triggerAtAll: Boolean,
        triggerSenders: List<String>,
        triggerAttachments: List<TriggerAttachmentKind>,
        triggerKeywords: List<String>,
    ) -> Unit,
    onSaveDeliveryConvention: (
        mode: com.campuseats.delivery.DeliveryMessageMode,
        courier: String?,
    ) -> Unit,
) {
    var name by remember(source.id) { mutableStateOf(source.sourceName) }
    var blockDraft by remember(source.id) {
        mutableStateOf(source.keywordList.block.joinToString("，"))
    }
    var selectedPointIds by remember(source.id) { mutableStateOf(source.pickupPointIds.toSet()) }
    var draftMode by remember(source.id) {
        mutableStateOf(if (source.needsAiReview) TriggerMode.CONDITIONAL else source.triggerMode)
    }
    var draftParse by remember(source.id) { mutableStateOf(source.parseMode) }
    var draftAtAll by remember(source.id) { mutableStateOf(source.triggerAtAll) }
    var draftSenders by remember(source.id) { mutableStateOf(source.triggerSenders.joinToString("，")) }
    var draftAttachments by remember(source.id) { mutableStateOf(source.triggerAttachments.toSet()) }
    var draftKeywords by remember(source.id) {
        mutableStateOf(source.unifiedTriggerKeywords.joinToString("，"))
    }
    var ruleNoteDraft by remember(source.id, initialRuleNote) { mutableStateOf(initialRuleNote) }
    var draftDeliveryMode by remember(source.id) { mutableStateOf(source.deliveryMessageMode) }
    var draftCourier by remember(source.id) { mutableStateOf(source.deliveryCourier.orEmpty()) }
    val parsedDraftKeywords = parseWatchKeywords(draftKeywords)
    val draft = source.keywordList
        .setWords(LocalKeywordCategory.OPEN, parsedDraftKeywords)
        .setWords(LocalKeywordCategory.BLOCK, parseWatchKeywords(blockDraft))
        .withGlobalOverrides(globalKeywords)
    val followingGlobal = LocalKeywordCategory.OPEN in draft.followsGlobal.orEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 620.dp)
                .testTag("detail_source_edit_dialog"),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "编辑发团来源",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .testTag("detail_source_edit_scroll_body"),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("群名 / 好友名") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_source_edit_name_input"),
                    )
                    SourcePickupPointPicker(
                        points = points,
                        selectedIds = selectedPointIds,
                        onToggle = { id ->
                            selectedPointIds = if (id in selectedPointIds) selectedPointIds - id else selectedPointIds + id
                        },
                        onAddPickupPoint = onAddPickupPoint,
                        tagPrefix = "detail_source_edit",
                        merchantDefaultPointIds = merchantDefaultPointIds,
                        onRestoreMerchantDefault = { selectedPointIds = emptySet() },
                    )

                    Text(
                        text = "第一步：选择识别模式",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    com.campuseats.ui.settings.SourceParseModeExplanation(draftParse)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ParseMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftParse == option,
                                onClick = {
                                    draftParse = option
                                    if (option == ParseMode.AI_ENHANCED) draftMode = TriggerMode.CONDITIONAL
                                },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("detail_source_edit_parse_${option.name}"),
                            )
                        }
                    }

                    Text(
                        text = "第二步：设置触发条件",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (draftParse == ParseMode.AI_HOSTED || draftMode == TriggerMode.ANY_NOTIFICATION) {
                            "收到即识别（仍按正文判断是否开团）。"
                        } else {
                            "命中开团词 / @所有人 / 指定发送人时触发，适合闲聊群。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (draftParse == ParseMode.LOCAL_ONLY) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TriggerMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftMode == option,
                                onClick = { draftMode = option },
                                label = { Text(option.displayName, maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("detail_source_edit_mode_${option.name}"),
                            )
                        }
                    }
                    if (draftParse == ParseMode.AI_HOSTED || draftMode == TriggerMode.ANY_NOTIFICATION) {
                        com.campuseats.ui.settings.HostedSenderField(draftSenders, { draftSenders = it }, "detail_source_hosted_senders")
                    } else if (draftMode == TriggerMode.CONDITIONAL) {
                        OutlinedTextField(
                            value = draftKeywords,
                            onValueChange = { draftKeywords = it },
                            label = { Text("开团触发词（逗号分隔）") },
                            supportingText = {
                                Text(
                                    when {
                                        parsedDraftKeywords.isEmpty() -> "未填触发词，若未勾选其他条件将暂不解析"
                                        followingGlobal -> "跟随全局，生效 ${parsedDraftKeywords.size} 词"
                                        else -> "已自定义本群开团触发词（${parsedDraftKeywords.size} 词）"
                                    },
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_source_edit_keywords"),
                        )
                        KeywordOverridesHint(draft, LocalKeywordCategory.OPEN)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draftAtAll,
                                onCheckedChange = { draftAtAll = it },
                                modifier = Modifier.testTag("detail_source_edit_at_all"),
                            )
                            Text("@所有人 全员消息", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedTextField(
                            value = draftSenders,
                            onValueChange = { draftSenders = it },
                            label = { Text("仅处理这些发送人（可选）") },
                            supportingText = { Text("多个昵称用逗号隔开，设置后仅处理这些人。") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_source_edit_senders"),
                        )
                        Text("附件载体", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TriggerAttachmentKind.entries.forEach { option ->
                                FilterChip(
                                    selected = option in draftAttachments,
                                    onClick = {
                                        draftAttachments = if (option in draftAttachments) {
                                            draftAttachments - option
                                        } else {
                                            draftAttachments + option
                                        }
                                    },
                                    label = { Text(option.displayName) },
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .testTag("detail_source_edit_attachment_${option.name}"),
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = blockDraft,
                        onValueChange = { blockDraft = it },
                        label = { Text("屏蔽词（逗号 / 空格分隔）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_source_edit_block_input"),
                    )
                    KeywordOverridesHint(draft, LocalKeywordCategory.BLOCK)
                    OutlinedTextField(
                        value = ruleNoteDraft,
                        onValueChange = { ruleNoteDraft = it },
                        label = { Text("发团规律说明（用于 AI 托管、AI 识图与智能配置）") },
                        placeholder = { Text("如：每天 11 点截单、周三不发团") },
                        minLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_source_edit_rule_note"),
                    )

                    if (onGroupMuteChange != null) {
                        val muted = sourcePreferences.effectiveGroupMute(source.id)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .testTag("detail_source_group_mute")
                                .toggleable(muted, role = androidx.compose.ui.semantics.Role.Switch) { enabled ->
                                    onGroupMuteChange(
                                        if (enabled) GroupNotificationMuteOverride.MUTE else GroupNotificationMuteOverride.KEEP,
                                    )
                                },
                        ) {
                            Text("屏蔽微信群通知", modifier = Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = muted, onCheckedChange = null)
                        }
                        if (muted != sourcePreferences.globalGroupNotificationMuteDefault) {
                            TextButton(onClick = { onGroupMuteChange(GroupNotificationMuteOverride.FOLLOW_DEFAULT) }) {
                                Text("恢复跟随默认")
                            }
                        }
                    }

                    Text(
                        text = "配送通知习惯",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "未约定时不凭裸地点文字判断到餐；只发图片的通知不会猜图内地点。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.campuseats.delivery.DeliveryMessageMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftDeliveryMode == option,
                                onClick = { draftDeliveryMode = option },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("detail_source_edit_delivery_mode_${option.name}"),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draftCourier,
                        onValueChange = { draftCourier = it },
                        label = { Text("指定送餐员（可选）") },
                        supportingText = { Text("设置后仅处理该昵称发送的配送通知。") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_source_edit_delivery_courier"),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                HorizontalDivider()
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("detail_source_edit_footer"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.testTag("detail_source_edit_delete"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("解绑", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(
                            onClick = com.campuseats.ui.settings.sourceSaveAction(name.trim(), draftParse, sourcePreferences) {
                                draftKeywords = globalKeywords.open.joinToString("，")
                                blockDraft = globalKeywords.block.joinToString("，")
                                onSave(
                                    name.trim(),
                                    globalKeywords.withGlobalOverrides(globalKeywords),
                                    selectedPointIds.toList(),
                                    ruleNoteDraft.trim().takeIf { it.isNotEmpty() },
                                )
                                onSaveTrigger(
                                    draftMode,
                                    draftParse,
                                    draftAtAll,
                                    parseWatchKeywords(draftSenders),
                                    draftAttachments.toList(),
                                    globalKeywords.open,
                                )
                                onSaveDeliveryConvention(
                                    draftDeliveryMode,
                                    draftCourier.trim().takeIf { it.isNotEmpty() },
                                )
                            },
                            modifier = Modifier.testTag("detail_source_edit_restore_global"),
                        ) {
                            Text("恢复全局词表", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("detail_source_edit_cancel"),
                        ) {
                            Text("取消", maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = com.campuseats.ui.settings.sourceSaveAction(name.trim(), draftParse, sourcePreferences) {
                                val unifiedOpen = draft.open
                                onSave(
                                    name.trim(),
                                    draft,
                                    selectedPointIds.toList(),
                                    ruleNoteDraft.trim().takeIf { it.isNotEmpty() },
                                )
                                onSaveTrigger(
                                    draftMode,
                                    draftParse,
                                    draftAtAll,
                                    parseWatchKeywords(draftSenders),
                                    draftAttachments.toList(),
                                    unifiedOpen,
                                )
                                onSaveDeliveryConvention(
                                    draftDeliveryMode,
                                    draftCourier.trim().takeIf { it.isNotEmpty() },
                                )
                            },
                            modifier = Modifier.testTag("detail_source_edit_save"),
                        ) {
                            Text("保存", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OperatingProfileSection(
    merchantId: String,
    lockedRules: List<LockedRuleEntry>,
    suspectedRules: List<SuspectedRule>,
    pickupPoints: List<PickupPoint>,
    merchantDefaultPointIds: List<String>,
    onUpdateDefaultPickupPoints: (List<String>) -> Unit,
    onAddPickupPoint: suspend (String) -> PickupPoint?,
    onPromote: (String) -> Unit,
    onEdit: (SuspectedRule) -> Unit,
    onIgnore: (String) -> Unit,
    onClearActive: suspend () -> Unit,
    onEditRuleNote: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var showClearActiveConfirm by remember(merchantId) { mutableStateOf(false) }
    var addedPoints by remember(merchantId) { mutableStateOf<List<PickupPoint>>(emptyList()) }
    var showNewPointInput by remember(merchantId) { mutableStateOf(false) }
    var draftPointName by remember(merchantId) { mutableStateOf("") }
    var selectedDefaultPointIds by remember(merchantId, merchantDefaultPointIds) {
        mutableStateOf(merchantDefaultPointIds)
    }
    val allPoints = remember(pickupPoints, addedPoints) {
        (pickupPoints + addedPoints).distinctBy { it.id }
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_locked_rules_section"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "锁定规则",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onEditRuleNote,
                    modifier = Modifier.testTag("detail_edit_rule_note_button"),
                ) {
                    Text("编辑发团规律")
                }
            }
            if (lockedRules.isEmpty()) {
                Text(
                    "暂无锁定规则，可点右上角补充。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                lockedRules.forEach { entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            entry.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            HorizontalDivider()
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("merchant_default_pickup_points"),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "默认常用取餐点",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    InfoHintIcon(
                        title = "默认常用取餐点",
                        text = "未单独指定取餐点的发团来源默认继承这里，勾选即保存。",
                        tag = "merchant_default_points_info",
                    )
                }
                if (allPoints.isEmpty()) {
                    Text(
                        "尚无常用取餐点，可在下方新建。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("merchant_default_points_empty"),
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allPoints.forEach { point ->
                            val selected = point.id in selectedDefaultPointIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val next = if (selected) {
                                        selectedDefaultPointIds.filterNot { it == point.id }
                                    } else {
                                        (selectedDefaultPointIds + point.id).distinct()
                                    }
                                    selectedDefaultPointIds = next
                                    onUpdateDefaultPickupPoints(next)
                                },
                                label = { Text(point.name) },
                                modifier = Modifier.testTag("merchant_default_point_chip_${point.id}"),
                            )
                        }
                    }
                }
                if (!showNewPointInput) {
                    TextButton(
                        onClick = { showNewPointInput = true },
                        modifier = Modifier.testTag("merchant_default_point_new_trigger"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建常用取餐点")
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = draftPointName,
                            onValueChange = { draftPointName = it },
                            label = { Text("新建常用取餐点") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("merchant_default_point_new_input"),
                        )
                        TextButton(
                            onClick = {
                                val name = draftPointName.trim()
                                if (name.isEmpty()) return@TextButton
                                scope.launch {
                                    onAddPickupPoint(name)?.let { created ->
                                        addedPoints = (addedPoints + created).distinctBy { it.id }
                                        val next = (selectedDefaultPointIds + created.id).distinct()
                                        selectedDefaultPointIds = next
                                        onUpdateDefaultPickupPoints(next)
                                    }
                                    draftPointName = ""
                                    showNewPointInput = false
                                }
                            },
                            modifier = Modifier.testTag("merchant_default_point_new_confirm"),
                        ) {
                            Text("新建")
                        }
                        TextButton(
                            onClick = {
                                draftPointName = ""
                                showNewPointInput = false
                            },
                            modifier = Modifier.testTag("merchant_default_point_new_cancel"),
                        ) {
                            Text("取消")
                        }
                    }
                }
            }
        }
    }

    if (suspectedRules.isEmpty()) return
    var expanded by remember(merchantId) { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().testTag("detail_suspected_rules_section"),
    ) {
        Text("AI 托管 · 已记住 ${suspectedRules.size} 条修正 " + if (expanded) "⌃" else ">")
    }
    if (!expanded) return

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI 推测规律", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { showClearActiveConfirm = true },
                    modifier = Modifier.testTag("detail_suspected_clear_all"),
                ) {
                    Text("清空全部")
                }
            }
            suspectedRules.forEach { rule ->
                SuspectedRuleRow(rule, onPromote, onEdit, onIgnore)
            }
        }
    }

    if (showClearActiveConfirm) {
        AlertDialog(
            onDismissRequest = { showClearActiveConfirm = false },
            title = { Text("清空全部推测规律？") },
            text = {
                Text("仅清除当前生效的推测规律，已屏蔽项保持屏蔽。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearActiveConfirm = false
                        scope.launch { onClearActive() }
                    },
                    modifier = Modifier.testTag("detail_suspected_clear_confirm"),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearActiveConfirm = false },
                    modifier = Modifier.testTag("detail_suspected_clear_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SuspectedRuleRow(
    rule: SuspectedRule,
    onPromote: (String) -> Unit,
    onEdit: (SuspectedRule) -> Unit,
    onIgnore: (String) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_suspected_rule_${rule.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = rule.category.displayName,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = { onEdit(rule) },
                    modifier = Modifier.testTag("detail_suspected_edit_${rule.id}"),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑并锁定")
                }
                IconButton(
                    onClick = { onPromote(rule.id) },
                    modifier = Modifier.testTag("detail_suspected_promote_${rule.id}"),
                ) {
                    Icon(Icons.Default.Check, contentDescription = "锁定为规则")
                }
                IconButton(
                    onClick = { onIgnore(rule.id) },
                    modifier = Modifier.testTag("detail_suspected_ignore_${rule.id}"),
                ) {
                    Icon(Icons.Default.Block, contentDescription = "划掉屏蔽")
                }
            }
            Text(rule.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditAndPromoteSuspectedRuleDialog(
    rule: SuspectedRule,
    pickupPoints: List<PickupPoint>,
    onDismiss: () -> Unit,
    onConfirm: (editedText: String, pickupPointId: String?) -> Unit,
) {
    var text by remember(rule.id) { mutableStateOf(rule.text) }
    var selectedPointId by remember(rule.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑并锁定规则") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "保存后写入锁定规则（AI 不会覆盖），原推测将自动隐藏。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        selectedPointId = null
                    },
                    label = { Text(rule.category.displayName) },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("suspected_rule_edit_input"),
                )
                if (rule.category == SuspectedRuleCategory.PICKUP_POINT && pickupPoints.isNotEmpty()) {
                    Text(
                        text = "或直接绑定已有常用取餐点",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pickupPoints.forEach { point ->
                            FilterChip(
                                selected = selectedPointId == point.id,
                                onClick = {
                                    selectedPointId = if (selectedPointId == point.id) null else point.id
                                    if (selectedPointId != null) {
                                        text = point.name
                                    }
                                },
                                label = { Text(point.name) },
                                modifier = Modifier.testTag("suspected_rule_pickup_chip_${point.id}"),
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text.trim(), selectedPointId) },
                enabled = text.isNotBlank() || selectedPointId != null,
                modifier = Modifier.testTag("suspected_rule_edit_confirm"),
            ) {
                Text("保存并锁定")
            }
        },
    )
}

private fun buildLockedRules(
    profile: MerchantProfile,
    watchSources: List<WatchSource>,
    pickupPoints: List<PickupPoint>,
): List<LockedRuleEntry> {
    val locked = mutableListOf<LockedRuleEntry>()
    profile.merchant.ruleNote?.trim()?.takeIf { it.isNotEmpty() }?.let {
        locked += LockedRuleEntry("发团规律说明", it)
    }
    windowSummary(profile.merchant.bookingWindowRules).let {
        if (it.isNotEmpty()) locked += LockedRuleEntry("预订窗口", it)
    }
    val defaultIds = profile.merchant.defaultPickupPointIds
    val effectivePointIds = if (watchSources.isEmpty()) {
        defaultIds
    } else {
        watchSources.flatMap { it.pickupPointIds.ifEmpty { defaultIds } }.distinct()
    }
    val pointNames = effectivePointIds.mapNotNull { id ->
        pickupPoints.firstOrNull { p -> p.id == id }?.name
    }
    if (pointNames.isNotEmpty()) locked += LockedRuleEntry("常用取餐点", pointNames.joinToString("、"))
    return locked
}

private fun windowSummary(rules: List<BookingWindowRule>): String {
    if (rules.isEmpty()) return ""
    return rules.joinToString("；") { rule ->
        val open = MealBookingWindow.formatMinute(rule.openMinuteOfDay)
        val cutoff = MealBookingWindow.formatMinute(rule.cutoffMinuteOfDay)
        val pickup = MealBookingWindow.formatMinute(rule.pickupMinuteOfDay)
        buildString {
            append(rule.slot.displayName)
            if (open.isNotEmpty()) append(" ").append(open).append(" 开订")
            if (cutoff.isNotEmpty()) append(" ").append(cutoff).append(" 截单")
            if (pickup.isNotEmpty()) append(" · 取餐 ").append(pickup)
        }
    }
}

private fun WatchSource.pickupPointSummary(
    points: List<PickupPoint>,
    merchantDefaultPointIds: List<String> = emptyList(),
): String {
    if (pickupPointIds.isNotEmpty()) {
        val names = pickupPointIds.mapNotNull { id -> points.firstOrNull { it.id == id }?.name }
        if (names.isEmpty()) return "取餐点：未配置（点开来源可添加）"
        return if (merchantDefaultPointIds.isNotEmpty()) {
            "取餐点（本群单独指定）：${names.joinToString("、")}"
        } else {
            "取餐点：${names.joinToString("、")}"
        }
    }
    val defaultNames = merchantDefaultPointIds.mapNotNull { id -> points.firstOrNull { it.id == id }?.name }
    return if (defaultNames.isNotEmpty()) {
        "取餐点（继承商家默认）：${defaultNames.joinToString("、")}"
    } else {
        "取餐点：未配置（点开来源可添加）"
    }
}

private fun WatchSource.keywordListSummary(globalKeywords: StoredKeywordList): String {
    val openWords = unifiedTriggerKeywords
    if (openWords.isEmpty()) {
        return "词表：未配置开团词 · 停接 ${keywordList.stop.size} · 屏蔽 ${keywordList.block.size}"
    }
    if (globalKeywords.open.isNotEmpty() && openWords == globalKeywords.open) {
        return "词表：跟随全局开团词（${openWords.size} 词）"
    }
    return "群词表：开团 ${openWords.size} · 停接 ${keywordList.stop.size} · 屏蔽 ${keywordList.block.size}"
}

private enum class OnlineRuleTimeTarget { OPEN, CUTOFF }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OnlineScheduleRuleDialog(
    existing: OnlineScheduleRule,
    onDismiss: () -> Unit,
    onSave: (OnlineScheduleRule) -> Unit,
) {
    var pattern by remember { mutableStateOf(existing.pattern) }
    var weekDays by remember { mutableStateOf(existing.weekDays.toSet()) }
    var monthDays by remember { mutableStateOf(existing.monthDays.toSet()) }
    var openMinute by remember { mutableStateOf(existing.openMinuteOfDay) }
    var cutoffMinute by remember { mutableStateOf(existing.cutoffMinuteOfDay) }
    var shipOffset by remember { mutableStateOf(existing.shipDayOffset.coerceIn(0, 7)) }
    var timeTarget by remember { mutableStateOf<OnlineRuleTimeTarget?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val valid = when (pattern) {
        OnlineRepeat.IRREGULAR -> true
        OnlineRepeat.WEEKLY -> weekDays.isNotEmpty()
        OnlineRepeat.MONTHLY -> monthDays.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑线上发团规律") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OnlineRepeat.entries.forEach { repeat ->
                        FilterChip(
                            selected = pattern == repeat,
                            onClick = { pattern = repeat; validationError = null },
                            label = {
                                Text(
                                    when (repeat) {
                                        OnlineRepeat.WEEKLY -> "每周"
                                        OnlineRepeat.MONTHLY -> "每月"
                                        OnlineRepeat.IRREGULAR -> "不定期"
                                    },
                                )
                            },
                            modifier = Modifier.testTag("online_rule_pattern_${repeat.name.lowercase()}"),
                        )
                    }
                }

                if (pattern == OnlineRepeat.WEEKLY) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WEEKDAY_LABELS.forEachIndexed { index, label ->
                            val iso = index + 1
                            FilterChip(
                                selected = iso in weekDays,
                                onClick = {
                                    weekDays = if (iso in weekDays) weekDays - iso else weekDays + iso
                                    validationError = null
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("online_rule_weekday_$iso"),
                            )
                        }
                    }
                }
                if (pattern == OnlineRepeat.MONTHLY) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..31).forEach { day ->
                            FilterChip(
                                selected = day in monthDays,
                                onClick = {
                                    monthDays = if (day in monthDays) monthDays - day else monthDays + day
                                    validationError = null
                                },
                                label = { Text(day.toString()) },
                                modifier = Modifier.testTag("online_rule_monthday_$day"),
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { timeTarget = OnlineRuleTimeTarget.OPEN },
                        modifier = Modifier.weight(1f).testTag("online_rule_open_time"),
                    ) { Text(openMinute?.let { MealBookingWindow.formatMinute(it) } ?: "开团时间") }
                    OutlinedButton(
                        onClick = { timeTarget = OnlineRuleTimeTarget.CUTOFF },
                        modifier = Modifier.weight(1f).testTag("online_rule_cutoff_time"),
                    ) { Text(cutoffMinute?.let { MealBookingWindow.formatMinute(it) } ?: "截单时间") }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("发货偏移天数", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { shipOffset = (shipOffset - 1).coerceAtLeast(0) }) { Text("−") }
                    Text("$shipOffset", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { shipOffset = (shipOffset + 1).coerceAtMost(7) }) { Text("+") }
                }

                validationError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    if (!valid) {
                        validationError = when (pattern) {
                            OnlineRepeat.WEEKLY -> "请选择每周命中的星期"
                            OnlineRepeat.MONTHLY -> "请选择每月命中的日期"
                            OnlineRepeat.IRREGULAR -> null
                        }
                        return@FilledTonalButton
                    }
                    val saved = if (pattern == OnlineRepeat.IRREGULAR) {
                        OnlineScheduleRule()
                    } else {
                        OnlineScheduleRule(
                            pattern = pattern,
                            weekDays = weekDays.sorted(),
                            monthDays = monthDays.sorted(),
                            openMinuteOfDay = openMinute,
                            cutoffMinuteOfDay = cutoffMinute,
                            shipDayOffset = shipOffset,
                        )
                    }
                    onSave(saved)
                },
                modifier = Modifier.testTag("online_rule_save"),
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("online_rule_cancel")) { Text("取消") }
        },
    )

    timeTarget?.let { target ->
        val initialMinute = when (target) {
            OnlineRuleTimeTarget.OPEN -> openMinute ?: (10 * 60)
            OnlineRuleTimeTarget.CUTOFF -> cutoffMinute ?: (12 * 60)
        }
        val pickerState = rememberTimePickerState(initialHour = initialMinute / 60, initialMinute = initialMinute % 60, is24Hour = true)
        var useKeyboardInput by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { timeTarget = null },
            title = { Text(if (target == OnlineRuleTimeTarget.OPEN) "选择开团时间" else "选择截单时间") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                        Text(if (useKeyboardInput) "切回表盘选择" else "切换数字输入")
                    }
                    if (useKeyboardInput) TimeInput(state = pickerState) else TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                FilledTonalButton(onClick = {
                    val chosen = pickerState.hour * 60 + pickerState.minute
                    when (target) {
                        OnlineRuleTimeTarget.OPEN -> openMinute = chosen
                        OnlineRuleTimeTarget.CUTOFF -> cutoffMinute = chosen
                    }
                    timeTarget = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { timeTarget = null }) { Text("取消") } },
        )
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedEntryActions(
    store: SavedEntryFavoriteStore,
    entry: SavedEntryFavorite,
    legacy: MerchantStance? = null,
    onUpdateStance: (MerchantStance) -> Unit = {},
    showFavoriteChip: Boolean = true,
) {
    val key = entry.key
    val revision by store.changes.collectAsState()
    var selection by remember(store, key) { mutableStateOf<Pair<Boolean, SavedEntryTaste?>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(store, key, legacy, revision) {
        selection = store.selection(key, legacy)
    }
    val (starred, taste) = selection ?: return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showFavoriteChip) {
            FilterChip(
                selected = starred,
                onClick = { scope.launch { if (starred) store.remove(key) else store.add(entry) } },
                label = { Text(if (starred) "★ 已收藏" else "☆ 收藏") },
                modifier = Modifier.testTag("saved_entry_star"),
            )
        }
        SavedEntryTaste.entries.forEach { option ->
            FilterChip(
                selected = taste == option,
                onClick = {
                    scope.launch {
                        if (legacy == null) {
                            store.setTaste(key, option)
                        } else {
                            store.setLocalTaste(key.entryId, option)
                            onUpdateStance(option.recommendationStance)
                        }
                    }
                },
                label = { Text(option.displayName) },
            )
        }
    }
}
