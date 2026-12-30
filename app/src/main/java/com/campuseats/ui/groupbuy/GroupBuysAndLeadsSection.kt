package com.campuseats.ui.groupbuy

import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.capture.BookingWindowSuggestion
import com.campuseats.capture.IrregularSourceUpgradeHint
import com.campuseats.capture.StopClosureLeadClassifier
import com.campuseats.core.Money
import com.campuseats.parser.GroupBuyTimeParser
import com.campuseats.parser.L2AssistOutcome
import com.campuseats.parser.L2Draft
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.OnlineSchedulePlanner
import com.campuseats.storage.ActivitySummary
import com.campuseats.storage.ActivityCardState
import com.campuseats.storage.ActivityListAssembler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.campuseats.storage.ActivityListFilter
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.ActivitySearchable
import com.campuseats.storage.resolveChannelEntry
import com.campuseats.storage.displayTitle
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.toCampusJoinUndoSnapshot
import com.campuseats.storage.OrderFulfillmentState
import com.campuseats.storage.LeadSlot
import com.campuseats.storage.LeadSlotSelection
import com.campuseats.storage.LeadTimeField
import com.campuseats.storage.MealIdentity
import com.campuseats.storage.MealSlot
import com.campuseats.storage.toLeadSlot
import com.campuseats.ui.home.HomeMeal
import com.campuseats.ui.home.MealTargetPickerSheet
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.normalizeLeadSlots
import com.campuseats.storage.TimeSource
import com.campuseats.storage.WatchSource
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.MerchantPickerSheet
import com.campuseats.ui.merchant.BookingRuleDialog
import com.campuseats.ui.theme.tabularNumerals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class GroupView { LIST, CAMPUS, ONLINE }

private val DAY_HEADER_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")

/** 同一未绑定群近 7 天丢弃线索达到该次数时，在线索卡片展示一键屏蔽降噪提示。 */
private const val MUTE_HINT_DISCARD_THRESHOLD = 2

/**
 * 「开团与线索」主内容：待核实捕获线索收件箱 + 正式开团活动时间线。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GroupBuysAndLeadsSection(
    activities: List<GroupBuyActivity>,
    leads: List<CaptureLead>,
    merchants: List<MerchantProfile>,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    /** 进入区段时默认选中的分段；首页兜底直达时可指定「待核实」。 */
    initialSegment: ActivityListSegment = ActivityListSegment.BOOKABLE,
    initialMode: GroupBuyActivityMode? = null,
    leadConfig: GroupBuyLeadSectionConfig,
    activityActions: GroupBuyActivityActions,
    orderConfig: GroupBuyOrderAndPickupConfig,
    mealCandidateConfig: GroupBuyMealCandidateConfig,
    emptyStateConfig: GroupBuyEmptyStateConfig,
    onOpenCalendar: ((preferOnline: Boolean) -> Unit)? = null,
    onUpdateCutoff: ((GroupBuyActivity, Int) -> Unit)? = null,
    onPickScreenshot: (() -> Unit)? = null,
    onCreateActivity: (() -> Unit)? = null,
) {
    var convertingLead by remember { mutableStateOf<CaptureLead?>(null) }
    var bindingLead by remember { mutableStateOf<CaptureLead?>(null) }
    var stopClosureLead by remember { mutableStateOf<CaptureLead?>(null) }
    var rebindBindAsSource by remember { mutableStateOf(true) }
    var rebindRememberAlias by remember { mutableStateOf(false) }
    var quickChooserOpen by remember { mutableStateOf(false) }
    var quickActivityPickerOpen by remember { mutableStateOf(false) }
    var quickMerchantPickerOpen by remember { mutableStateOf(false) }
    var quickEditor by remember { mutableStateOf<QuickOrderTarget?>(null) }
    var quickFollowFeedback by remember { mutableStateOf<QuickFollowFeedback?>(null) }
    var quickFollowSequence by remember { mutableStateOf(0L) }
    var pendingQuickJoinIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(activities) {
        if (pendingQuickJoinIds.isNotEmpty()) {
            val joinedIds = activities
                .filter { it.disposition == GroupBuyDisposition.JOINED }
                .map { it.id }
                .toSet()
            pendingQuickJoinIds = pendingQuickJoinIds - joinedIds
        }
    }

    val handleQuickFollowEdit: (QuickFollowFeedback) -> Unit = { fb ->
        quickFollowFeedback = null
        orderConfig.quickFollowBarSlot?.feedback = null
        val targetActivity = activities.firstOrNull { it.id == fb.snapshot.activityId }
        if (targetActivity != null) {
            quickEditor = QuickOrderTarget.Existing(targetActivity)
        }
    }

    val handleQuickFollowUndo: (QuickFollowFeedback) -> Unit = { fb ->
        quickFollowFeedback = null
        orderConfig.quickFollowBarSlot?.feedback = null
        pendingQuickJoinIds = pendingQuickJoinIds - fb.snapshot.activityId
        orderConfig.onUndoCampusJoin?.invoke(fb.snapshot)
    }

    val handleQuickFollowDismiss: (Long) -> Unit = { seq ->
        if (quickFollowFeedback?.sequence == seq) {
            quickFollowFeedback = null
        }
        if (orderConfig.quickFollowBarSlot?.feedback?.sequence == seq) {
            orderConfig.quickFollowBarSlot.feedback = null
        }
    }

    val publishQuickFollow: (QuickFollowFeedback) -> Unit = { fb ->
        quickFollowFeedback = fb
        if (orderConfig.quickFollowBarSlot != null) {
            orderConfig.quickFollowBarSlot.feedback = fb
            orderConfig.quickFollowBarSlot.onEdit = { handleQuickFollowEdit(fb) }
            orderConfig.quickFollowBarSlot.onUndo = { handleQuickFollowUndo(fb) }
            orderConfig.quickFollowBarSlot.onDismiss = { handleQuickFollowDismiss(fb.sequence) }
        }
    }

    var selectedMode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var segment by rememberSaveable(initialSegment) { mutableStateOf(initialSegment) }
    // B18：列表 / 日历两种视图切换；日历仅浏览本地活动，不回写系统日历与翻牌目标。
    var view by rememberSaveable { mutableStateOf(GroupView.LIST) }
    val calendarState = rememberSaveableStateHolder()
    var cutoffExpanded by remember { mutableStateOf(false) }
    var keyword by rememberSaveable { mutableStateOf("") }
    // 团餐日期 + 餐段筛选；null 表示全部。清除团餐筛选不影响翻牌目标。
    var mealDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var mealSlot by rememberSaveable { mutableStateOf<CampusMealSlot?>(null) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var mealSheetOpen by remember { mutableStateOf(false) }
    // 待核实线索多选：批量丢弃 / 批量核实使用。
    var selectedLeadIds by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    var settingsDialogOpen by remember { mutableStateOf(false) }
    var showSimulation by remember { mutableStateOf(false) }
    var dismissedExpanded by remember { mutableStateOf(false) }

    val availableTags = remember(activities) {
        activities.flatMap { it.tags }.distinct()
    }

    val bucket = remember(activities, orderConfig.ordersByActivity, orderConfig.importedOrderIds, nowEpochMillis, zoneId) {
        ActivityListAssembler.partition(activities, orderConfig.ordersByActivity, orderConfig.importedOrderIds, nowEpochMillis, zoneId)
    }

    val joinedSessions = remember(bucket.joined, orderConfig.ordersByActivity, orderConfig.importedOrderIds, nowEpochMillis, zoneId) {
        ActivityListAssembler.groupJoined(
            bucket.joined, orderConfig.ordersByActivity, orderConfig.importedOrderIds, nowEpochMillis, zoneId,
        )
    }

    val segmentActivities = when (segment) {
        ActivityListSegment.BOOKABLE -> bucket.bookable.filter {
            (it.cutoffAtEpochMillis ?: Long.MAX_VALUE) > nowEpochMillis
        }
        ActivityListSegment.JOINED -> bucket.joined
        ActivityListSegment.PENDING_VERIFICATION -> bucket.pending
        ActivityListSegment.ALL -> bucket.all
        ActivityListSegment.HISTORY -> bucket.history
    }

    val searchables = remember(activities, merchants, activityActions.sourceNamesByMerchant) {
        activities.map { activity ->
            val profile = merchants.firstOrNull { it.merchant.id == activity.merchantId }
            ActivitySearchable(
                activity = activity,
                merchantName = profile?.merchant?.name,
                aliases = profile?.merchant?.aliases.orEmpty(),
                sourceNames = activityActions.sourceNamesByMerchant[activity.merchantId].orEmpty(),
            )
        }
    }

    // 列表中实际出现的形态：只有两类都出现时才展示类型切换，仅一类时隐藏类型筛选。
    val availableModes = remember(activities) {
        ActivityListFilter.availableModes(activities)
    }
    val showModeFilter = availableModes.size >= 2

    val campusActivities = segmentActivities.filter {
        it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
    }
    val campusDays = campusActivities.mapNotNull { it.mealDateEpochDay }.distinct().sorted()
    val campusSlotsForDay: (Long) -> List<MealSlot> = { day ->
        campusActivities
            .filter { it.mealDateEpochDay == day }
            .mapNotNull { it.mealSlot }
            .distinct()
            .map { it.toMealSlot() }
    }
    // 线上团购隐藏餐段筛选；无校园团餐时也不展示。
    val showMealFilter = selectedMode != GroupBuyActivityMode.ONLINE_GROUP_BUY &&
        campusActivities.isNotEmpty()

    val matchingIds = remember(searchables, selectedMode, selectedTag, keyword, mealDay, mealSlot) {
        ActivityListFilter(
            mode = selectedMode,
            tag = selectedTag,
            keyword = keyword,
            mealDayEpochDay = mealDay,
            mealSlot = mealSlot,
        ).apply(searchables).mapTo(hashSetOf()) { it.activity.id }
    }

    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val todayCutoffActivities = activities.filter { act ->
        val cut = act.cutoffAtEpochMillis ?: return@filter false
        act.id in matchingIds && !act.isClosed && cut <= nowEpochMillis &&
            Instant.ofEpochMilli(cut).atZone(zoneId).toLocalDate() == today
    }
    val filteredActivities = (if (segment == ActivityListSegment.ALL) activities else segmentActivities)
        .filter { it.id in matchingIds }
    var editRule by remember { mutableStateOf<GroupBuyActivity?>(null) }
    editRule?.let { act ->
        CutoffRuleSheet(act, zoneId, { editRule = null }) {
            onUpdateCutoff?.invoke(act, it)
            editRule = null
        }
    }
    val paper = groupPaper()
    val pending = segment == ActivityListSegment.PENDING_VERIFICATION
    var multi by remember(pending) { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    val filterSummary = listOfNotNull(
        selectedMode?.displayName,
        if (mealDay != null || mealSlot != null) mealFilterLabel(mealDay, mealSlot) else null,
        selectedTag,
    ).joinToString(" · ")
    val resetFilters = {
        selectedMode = null
        mealDay = null
        mealSlot = null
        selectedTag = null
        keyword = ""
        filtersOpen = false
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (!pending) emptyStateConfig.laterLink()
        var adjustingSuggestion by remember(activityActions.windowSuggestion?.dedupeKey) {
            mutableStateOf<BookingWindowSuggestion?>(null)
        }
        if (!pending && activityActions.windowSuggestion != null) {
            BookingWindowSuggestionBar(
                suggestion = activityActions.windowSuggestion,
                onApply = activityActions.onApplyWindowSuggestion,
                onAdjust = { adjustingSuggestion = it },
                onDismiss = activityActions.onDismissWindowSuggestion,
            )
        }
        adjustingSuggestion?.let { activeSuggestion ->
            BookingRuleDialog(
                existing = activeSuggestion.proposedRule,
                onDismiss = { adjustingSuggestion = null },
                onSave = { editedRule ->
                    activityActions.onApplyWindowSuggestion(
                        activeSuggestion.copy(
                            slot = editedRule.slot,
                            proposedRule = editedRule,
                        ),
                    )
                    adjustingSuggestion = null
                },
            )
        }
        if (pending) {
            val back = {
                selectedLeadIds = emptySet()
                if (multi) multi = false else segment = ActivityListSegment.BOOKABLE
            }
            androidx.activity.compose.BackHandler(onBack = back)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back, modifier = Modifier.testTag("pending_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = paper.ink)
                }
                Text("待核实消息", Modifier.weight(1f), color = paper.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = { multi = !multi; selectedLeadIds = emptySet() },
                    modifier = Modifier.testTag("lead_multi")) { Text(if (multi) "完成" else "多选", color = paper.hot, fontWeight = FontWeight.SemiBold) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("需要你看一眼", Modifier.weight(1f), color = paper.ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("${leads.size + filteredActivities.size} 条", color = paper.hot, fontWeight = FontWeight.Bold)
            }
            LeadInboxSection(
                multi = multi,
                leads = leads,
                activities = activities,
                merchants = merchants,
                zoneId = zoneId,
                leadL2Outcomes = leadConfig.leadL2Outcomes,
                leadL2Errors = leadConfig.leadL2Errors,
                leadL2NeedsConfig = leadConfig.leadL2NeedsConfig,
                leadSourceNames = leadConfig.leadSourceNames,
                discardCountsBySource = leadConfig.discardCountsBySource,
                selectedLeadIds = selectedLeadIds,
                onToggleSelect = { id ->
                    selectedLeadIds = if (id in selectedLeadIds) {
                        selectedLeadIds - id
                    } else {
                        selectedLeadIds + id
                    }
                },
                onClearSelection = { selectedLeadIds = emptySet() },
                onConvert = { convertingLead = it },
                onBindMerchant = { lead ->
                    rebindBindAsSource = true
                    rebindRememberAlias = false
                    bindingLead = lead
                },
                onStopClosurePick = { stopClosureLead = it },
                onDiscard = leadConfig.onDiscardLead,
                onDiscardLeads = { ids ->
                    leadConfig.onDiscardLeads(ids)
                    selectedLeadIds = emptySet()
                },
                onAssistLead = leadConfig.onAssistLead,
                onOpenByokSettings = leadConfig.onOpenByokSettings,
                onIgnoreSource = leadConfig.onIgnoreSource,
                onMuteGroup = leadConfig.onMuteGroup,
                onOpenKeywordLexicon = leadConfig.onOpenKeywordLexicon,
            )
        }
        val calendarMerchantNames = remember(merchants) {
            merchants.associate { it.merchant.id to it.merchant.name }
        }
        // ---- 开团操作行：仅在嵌入主壳层时于左侧提供轻量识图/新建入口，右侧统一为 + 记跟团与更多菜单 ----
        if (!pending) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (view == GroupView.LIST) {
                    if (onPickScreenshot != null) {
                        TextButton(
                            onClick = onPickScreenshot,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp).testTag("group_capture_pick"),
                        ) {
                            Icon(
                                Icons.Default.AddPhotoAlternate,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = paper.muted,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                "截屏识别",
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.muted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (onCreateActivity != null) {
                        TextButton(
                            onClick = onCreateActivity,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp).testTag("create_group_activity_button"),
                        ) {
                            Text(
                                "新建活动",
                                style = MaterialTheme.typography.labelMedium,
                                color = paper.muted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { quickChooserOpen = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp).testTag("quick_record_order"),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = paper.hot,
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        "记跟团",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = paper.hot,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                var moreMenuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { moreMenuOpen = true },
                        modifier = Modifier.size(32.dp).testTag("group_more_menu"),
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多操作", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(
                        expanded = moreMenuOpen,
                        onDismissRequest = { moreMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("提醒与日历设置") },
                            onClick = {
                                moreMenuOpen = false
                                settingsDialogOpen = true
                            },
                            modifier = Modifier.testTag("group_more_settings"),
                        )
                    }
                }
            }
        }

        if (view == GroupView.LIST && !pending) {
            SegmentTabRow(
                segment = segment,
                pendingCount = bucket.pending.size + leads.size,
                onSegmentChange = { next ->
                    if (next == ActivityListSegment.PENDING_VERIFICATION) resetFilters()
                    if (segment == ActivityListSegment.ALL) keyword = ""
                    segment = next
                    cutoffExpanded = false
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { filtersOpen = !filtersOpen },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    modifier = Modifier.weight(1f).testTag("group_filter_toggle"),
                ) {
                    Text(
                        "${selectedMode?.displayName ?: "全部类型"} ▾",
                        color = paper.ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("|", color = paper.line)
                TextButton(
                    onClick = { mealSheetOpen = true },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    modifier = Modifier.weight(1f).testTag("group_date"),
                ) {
                    Text(
                        if (mealDay == null && mealSlot == null) "全部日期 ▾" else mealFilterLabel(mealDay, mealSlot),
                        color = paper.ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = {
                    val online = (selectedMode ?: availableModes.singleOrNull()) == GroupBuyActivityMode.ONLINE_GROUP_BUY
                    if (onOpenCalendar != null) onOpenCalendar(online)
                    else view = if (online) GroupView.ONLINE else GroupView.CAMPUS
                }, modifier = Modifier.testTag("group_calendar_open")) {
                    Icon(Icons.Default.DateRange, "日历", tint = paper.green)
                }
            }
            HorizontalDivider(color = paper.line.copy(alpha = 0.7f))
            if (filtersOpen || segment == ActivityListSegment.ALL) {
                GroupBuyCompactSearchBar(keyword, { keyword = it; segment = ActivityListSegment.ALL })
            }
            if (filterSummary.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        filterSummary, Modifier.weight(1f).testTag("group_filter_summary"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = resetFilters, modifier = Modifier.testTag("group_clear_filters")) {
                        Text("清除筛选")
                    }
                }
            }
            if (filtersOpen) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().testTag("group_filter_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showModeFilter) {
                        (listOf(null) + GroupBuyActivityMode.entries).forEach { mode ->
                            FilterChip(
                                selected = selectedMode == mode,
                                onClick = {
                                    selectedMode = mode
                                    if (mode != GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
                                        mealDay = null
                                        mealSlot = null
                                    }
                                },
                                label = { Text(mode?.displayName ?: "不限类型") },
                                modifier = Modifier.testTag("filter_mode_${mode?.name ?: "ALL"}"),
                            )
                        }
                    }
                }
                if (availableTags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableTags.forEachIndexed { index, tag ->
                            FilterChip(
                                selected = selectedTag == tag,
                                onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                label = { Text(tag) },
                                modifier = Modifier.testTag("filter_tag_$index"),
                            )
                        }
                    }
                }
            }
        } else if (!pending) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { view = GroupView.LIST }, modifier = Modifier.testTag("group_view_list")) {
                    Text("返回列表")
                }
                // 统一日历视图内的「团餐 / 线上团购」分段切换：分段容器 + 选中态实心药丸。
                Row(
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            RoundedCornerShape(999.dp),
                        )
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf(GroupView.CAMPUS, GroupView.ONLINE).forEach { target ->
                        val campus = target == GroupView.CAMPUS
                        val active = view == target
                        Box(
                            modifier = Modifier
                                .background(
                                    if (active) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        androidx.compose.ui.graphics.Color.Transparent
                                    },
                                    RoundedCornerShape(999.dp),
                                )
                                .selectable(active, role = Role.Tab) { view = target }
                                .testTag(if (campus) "section_view_calendar" else "group_view_calendar")
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (campus) "团餐" else "线上团购",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }

        val timeline: @Composable (List<GroupBuyActivity>) -> Unit = { list ->
            ActivityTimeline(
                activities = list,
                merchants = merchants,
                zoneId = zoneId,
                nowEpochMillis = nowEpochMillis,
                onOpenActivity = activityActions.onOpenActivity,
                onSetDisposition = activityActions.onSetDisposition,
                onConfirmReceipt = activityActions.onConfirmReceipt,
                onCompleteCampus = activityActions.onCompleteCampus,
                onDeleteActivity = activityActions.onDeleteActivity,
                onFollow = activityActions.onFollow,
                onSetReminder = activityActions.onSetReminder,
                onLaunchChannel = activityActions.onLaunchChannel,
                ordersByActivity = orderConfig.ordersByActivity,
                importedOrderIds = orderConfig.importedOrderIds,
                defaultDestinationProvince = orderConfig.defaultDestinationProvince,
                orderPhotoPort = orderConfig.orderPhotoPort,
                orderRecognition = orderConfig.orderRecognition,
                orderAiConfigured = orderConfig.orderAiConfigured,
                visionDecision = orderConfig.visionDecision,
                onOpenAiSettings = orderConfig.onOpenAiSettings,
                onSaveOrder = orderConfig.onSaveOrder,
                onDeleteOrder = orderConfig.onDeleteOrder,
                onJoinCampus = { activity ->
                    val singlePoint = if (activity.disposition != GroupBuyDisposition.JOINED) {
                        singleConfirmedPickupPoint(activity, orderConfig.pickupPointsForMerchant(activity.merchantId))
                    } else {
                        null
                    }
                    if (singlePoint != null) {
                        if (activity.id !in pendingQuickJoinIds) {
                            pendingQuickJoinIds = pendingQuickJoinIds + activity.id
                            val snapshot = activity.toCampusJoinUndoSnapshot()
                            quickFollowSequence += 1L
                            val merchantLabel = merchants.firstOrNull { it.merchant.id == activity.merchantId }?.merchant?.name
                            publishQuickFollow(
                                QuickFollowFeedback(
                                    snapshot = snapshot,
                                    pointName = singlePoint.name,
                                    merchantName = merchantLabel,
                                    sequence = quickFollowSequence,
                                ),
                            )
                            orderConfig.onJoinCampus(activity, activity.merchantId, singlePoint.id, null)
                        }
                    } else {
                        quickEditor = QuickOrderTarget.Existing(activity)
                    }
                },
                pickupPointName = orderConfig.pickupPointName,
                upgradeHintForActivity = activityActions.upgradeHintForActivity,
                onUpgradeSourceToAiHosted = activityActions.onUpgradeSourceToAiHosted,
                onDismissUpgradeHint = activityActions.onDismissUpgradeHint,
                alternativeActivityIds = mealCandidateConfig.alternativeActivityIds,
                onAddAlternative = mealCandidateConfig.onAddAlternative,
                onDismissForMeal = mealCandidateConfig.onDismissForMeal,
            )
        }

        val dismissedInView = remember(filteredActivities, mealCandidateConfig.dismissedActivityIds, segment) {
            if (segment == ActivityListSegment.BOOKABLE || segment == ActivityListSegment.ALL) {
                filteredActivities.filter { it.id in mealCandidateConfig.dismissedActivityIds }
            } else {
                emptyList()
            }
        }
        val activeFilteredActivities = remember(filteredActivities, mealCandidateConfig.dismissedActivityIds, segment) {
            if (segment == ActivityListSegment.BOOKABLE || segment == ActivityListSegment.ALL) {
                filteredActivities.filterNot { it.id in mealCandidateConfig.dismissedActivityIds }
            } else {
                filteredActivities
            }
        }
        if (view == GroupView.LIST && !pending && mealCandidateConfig.alternativeActivityIds.isNotEmpty()) {
            val picks = activities.filter { it.id in mealCandidateConfig.alternativeActivityIds }
            if (picks.isNotEmpty()) {
                TextButton(onClick = { comparing = true },
                    modifier = Modifier.fillMaxWidth().background(paper.mint, RoundedCornerShape(12.dp))) {
                    Text("本餐备选 · ${picks.distinctBy { it.merchantId }.size} 家    去对比 ›", color = paper.green)
                }
                if (comparing) ModalBottomSheet(onDismissRequest = { comparing = false }, containerColor = paper.paper) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { timeline(picks) }
                }
            }
        }
        val dismissedSection: @Composable () -> Unit = {
            if (dismissedInView.isNotEmpty()) {
                MealDismissedSection(
                    activities = dismissedInView,
                    merchantNames = calendarMerchantNames,
                    expanded = dismissedExpanded,
                    onToggleExpanded = { dismissedExpanded = !dismissedExpanded },
                    onRestore = mealCandidateConfig.onRestoreForMeal,
                )
            }
        }

        val filteredIds = filteredActivities.map { it.id }.toSet()

        val calendarOrders = remember(orderConfig.ordersByActivity) {
            orderConfig.ordersByActivity.values.flatten()
        }
        // B21：仅对主动配置了长期规律的线上商家派生预计场次；确认 / 本期取消由规划器比对正式活动得出。
        val calendarPredicted = remember(merchants, activities, orderConfig.todayEpochDay, zoneId) {
            OnlineSchedulePlanner.predict(
                merchants = merchants.map { it.merchant },
                activities = activities,
                todayEpochDay = orderConfig.todayEpochDay.toLong(),
                zoneId = zoneId,
            )
        }

        if (view != GroupView.LIST) {
            calendarState.SaveableStateProvider(view.name) {
                if (view == GroupView.CAMPUS) {
                    CampusMealCalendarView(
                        activities = bucket.all,
                        nowEpochMillis = nowEpochMillis,
                        merchantNames = calendarMerchantNames,
                        todayEpochDay = orderConfig.todayEpochDay.toLong(),
                        zoneId = zoneId,
                        onOpenActivity = activityActions.onOpenActivity,
                    )
                } else {
                    OnlineGroupBuyCalendarView(
                        activities = activities,
                        orders = calendarOrders,
                        merchantNames = calendarMerchantNames,
                        todayEpochDay = orderConfig.todayEpochDay.toLong(),
                        zoneId = zoneId,
                        predictedSessions = calendarPredicted,
                        onOpenActivity = activityActions.onOpenActivity,
                    )
                }
            }
        } else if (filteredActivities.isEmpty() && segmentActivities.isNotEmpty() &&
            (segment == ActivityListSegment.PENDING_VERIFICATION || segment == ActivityListSegment.JOINED)) {
            TextButton(onClick = resetFilters, modifier = Modifier.testTag("group_reset_empty")) {
                Text("没有符合条件的活动，清除筛选")
            }
        } else if (segment == ActivityListSegment.PENDING_VERIFICATION) {
            // 待核实：待补资料 / 待核实活动两级分组（新消息收件箱在列表上方全局区块）。
            val supplement = bucket.pendingSupplement.filter { it.id in filteredIds }
            val pendingNew = bucket.pendingNew.filter { it.id in filteredIds }
            if (supplement.isNotEmpty()) {
                SectionHeader(title = "待补资料", subtitle = "${supplement.size} 场 · 等群里补充本期时间")
                timeline(supplement)
            }
            if (pendingNew.isNotEmpty()) {
                SectionHeader(title = "待核实活动", subtitle = "${pendingNew.size} 场 · 信息不全需核对")
                timeline(pendingNew)
            }
            if (bucket.pending.isEmpty() && leads.isEmpty()) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "暂无待核实活动，缺时间的团会先暂存这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else if (segment == ActivityListSegment.JOINED) {
            val pickup = joinedSessions.awaitingPickup.filter { it.id in filteredIds }
            val receipt = joinedSessions.awaitingReceipt.filter { it.id in filteredIds }
            val other = joinedSessions.other.filter { it.id in filteredIds }
            if (pickup.isNotEmpty()) {
                SectionHeader(title = "待取餐", subtitle = "${pickup.size} 场 · 校园团餐")
                timeline(pickup)
            }
            if (receipt.isNotEmpty()) {
                SectionHeader(title = "待收货", subtitle = "${receipt.size} 笔 · 线上团购")
                timeline(receipt)
            }
            if (other.isNotEmpty()) {
                SectionHeader(title = "其他已跟团", subtitle = "${other.size} 场")
                timeline(other)
            }
            if (joinedSessions.awaitingPickup.isEmpty() &&
                joinedSessions.awaitingReceipt.isEmpty() &&
                joinedSessions.other.isEmpty()
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "还没有跟过的团，可订中选择一场记跟团。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else if (filteredActivities.isEmpty() &&
            !(segment == ActivityListSegment.BOOKABLE && todayCutoffActivities.isNotEmpty())) {
            val hasActiveFilter = selectedMode != null ||
                selectedTag != null ||
                keyword.isNotBlank() ||
                mealDay != null ||
                mealSlot != null
            val hasFilteredOutActivities = hasActiveFilter && segmentActivities.isNotEmpty()
            val hasCutoffActivities = activities.any {
                ActivityStageRules.derive(it, nowEpochMillis, zoneId) == ActivityStage.CUTOFF
            }
            val hasCampusActivities = activities.any {
                it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
            }
            if (segment == ActivityListSegment.HISTORY &&
                !hasFilteredOutActivities
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "暂无历史活动。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                val emptyReason = resolveGroupBuyEmptyState(
                    hasMerchants = merchants.isNotEmpty(),
                    hasEnabledWatchSource = emptyStateConfig.hasEnabledWatchSource,
                    hasNotificationPermission = emptyStateConfig.hasNotificationPermission,
                    hasReceivedNotification = emptyStateConfig.hasReceivedNotification,
                    hasAnyActivities = activities.isNotEmpty(),
                    hasFilteredOutActivities = hasFilteredOutActivities,
                    hasCutoffActivities = hasCutoffActivities,
                    hasCampusActivities = hasCampusActivities,
                    isBookableOrEmptyList = activities.isEmpty() ||
                        segment == ActivityListSegment.BOOKABLE,
                )
                GroupBuyEmptyStateCard(
                    reason = emptyReason,
                    hasCampusActivities = hasCampusActivities,
                    onPrimaryAction = {
                        when (emptyReason) {
                            GroupBuyEmptyReason.FILTER_NO_RESULTS -> {
                                resetFilters()
                            }
                            GroupBuyEmptyReason.ALL_CUTOFF -> {
                                if (hasCampusActivities) {
                                    view = GroupView.CAMPUS
                                } else {
                                    segment = ActivityListSegment.HISTORY
                                }
                            }
                            GroupBuyEmptyReason.NO_MERCHANTS -> emptyStateConfig.onAddMerchant()
                            GroupBuyEmptyReason.NO_WATCH_SOURCES -> emptyStateConfig.onBindWatchSource()
                            GroupBuyEmptyReason.MISSING_NOTIFICATION_PERMISSION ->
                                emptyStateConfig.onRequestNotificationPermission()
                            GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION -> emptyStateConfig.onOpenMessageHealth()
                            GroupBuyEmptyReason.RECEIVED_NO_GROUP_BUY -> emptyStateConfig.onBrowseMerchants()
                        }
                    },
                    onTrySimulation = { showSimulation = true },
                )
            }
        } else when (segment) {
            ActivityListSegment.BOOKABLE -> {
                if (activeFilteredActivities.isNotEmpty()) timeline(activeFilteredActivities)
                if (todayCutoffActivities.isNotEmpty()) {
                    var todayCutoffExpanded by remember { mutableStateOf(false) }
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth().testTag("groupbuy_today_cutoff_section"),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { todayCutoffExpanded = !todayCutoffExpanded }
                                    .testTag("groupbuy_today_cutoff_toggle")
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "今日已截单 ${todayCutoffActivities.size} 场",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (todayCutoffExpanded) "收起" else "展开",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (todayCutoffExpanded) {
                                todayCutoffActivities.forEach { act ->
                                    val mName = calendarMerchantNames[act.merchantId] ?: "未知商家"
                                    val isRuleBased = act.cutoffIsEstimated ||
                                        act.timeSource == TimeSource.HISTORY ||
                                        act.timeSource == TimeSource.ESTIMATE
                                    val cutText = act.cutoffAtEpochMillis?.let {
                                        val prefix = if (isRuleBased) "按规律截单" else "截单"
                                        "$prefix ${compactTimeText(it, zoneId)}"
                                    }.orEmpty()
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = listOfNotNull(mName, act.mealSlot?.displayName).joinToString(" · "),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            if (cutText.isNotBlank()) {
                                                Text(
                                                    text = cutText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        val editable = isRuleBased && act.mealSlot != null &&
                                            act.mealDateEpochDay != null && onUpdateCutoff != null
                                        TextButton(
                                            onClick = { if (editable) editRule = act else activityActions.onOpenActivity(act) },
                                            modifier = Modifier.testTag("groupbuy_edit_rule_${act.id}"),
                                        ) {
                                            Text(if (editable) "改截单规律" else "看本场")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                dismissedSection()
            }
            ActivityListSegment.HISTORY -> timeline(filteredActivities)
            ActivityListSegment.ALL -> {
                val primary = activeFilteredActivities.filter {
                    ActivityStageRules.derive(it, nowEpochMillis, zoneId) != ActivityStage.CUTOFF
                }
                val cutoff = activeFilteredActivities.filter {
                    ActivityStageRules.derive(it, nowEpochMillis, zoneId) == ActivityStage.CUTOFF
                }
                if (primary.isNotEmpty()) timeline(primary)
                if (cutoff.isNotEmpty()) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth().testTag("cutoff_section"),
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable { cutoffExpanded = !cutoffExpanded }
                                .padding(14.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已截单（${cutoff.size}）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (cutoffExpanded) "收起" else "展开",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (cutoffExpanded) timeline(cutoff)
                }
                dismissedSection()
            }
            else -> timeline(filteredActivities)
        }
    }

    if (mealSheetOpen) {
        val selectedMeal: HomeMeal? = if (mealDay == null && mealSlot == null) {
            null
        } else {
            HomeMeal(
                day = mealDay ?: campusDays.firstOrNull() ?: orderConfig.todayEpochDay.toLong(),
                slot = mealSlot?.toMealSlot() ?: MealSlot.LUNCH,
            )
        }
        MealTargetPickerSheet(
            title = "筛选校园团餐",
            todayEpochDay = orderConfig.todayEpochDay.toLong(),
            selected = selectedMeal,
            availableSlots = MealSlot.entries,
            tagPrefix = "group_meal",
            showAll = true,
            availableDays = campusDays,
            availableSlotsForDay = campusSlotsForDay,
            onSelect = { picked ->
                selectedMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL
                mealDay = picked.day
                mealSlot = picked.slot.toCampusMealSlot()
                mealSheetOpen = false
            },
            onShowAll = {
                mealDay = null
                mealSlot = null
                mealSheetOpen = false
            },
            onDismiss = { mealSheetOpen = false },
        )
    }

    var advancedLeadId by remember(convertingLead?.id) { mutableStateOf<String?>(null) }
    var confirmAsOnline by remember(convertingLead?.id) { mutableStateOf(false) }
    val batchTarget = convertingLead
    if (batchTarget != null) {
        val online = confirmAsOnline || merchants.firstOrNull { it.merchant.id == batchTarget.merchantId }
            ?.merchant?.supplyMode?.defaultActivityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY
        val simple = batchTarget.merchantId != null && batchTarget.slots.size <= 1 &&
            leadConfig.leadL2Outcomes[batchTarget.id] == null && !online
        if (simple && advancedLeadId != batchTarget.id) {
            val base = batchTarget.reviewSlot(zoneId)
            val openingOnly = batchTarget.openingWithoutMeal()
            var slot by remember(batchTarget.id) { mutableStateOf(base.mealSlot) }
            ModalBottomSheet(onDismissRequest = { convertingLead = null }, containerColor = paper.paper) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (openingOnly) "确认开团" else if (base.mealSlot == null) "补餐段" else "确认餐段",
                        style = MaterialTheme.typography.titleLarge)
                    if (openingOnly) {
                        TextButton(onClick = { confirmAsOnline = true }) { Text("按线上团购加入") }
                        Text("校园团餐", color = paper.muted)
                    }
                    Text(LocalDate.ofEpochDay(base.dateEpochDay).format(DAY_HEADER_FORMATTER))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CampusMealSlot.entries.forEach { choice ->
                            FilterChip(slot == choice, { slot = choice }, { Text(choice.displayName) })
                        }
                    }
                    Text("只补这条消息，不会修改商家的开团规律。", color = paper.muted)
                    Button(enabled = slot != null, onClick = {
                        convertingLead = null
                        leadConfig.onConvertLead(batchTarget, batchTarget.merchantId,
                            listOf(LeadSlotSelection(base.copy(mealSlot = slot))), null, false, false)
                    }) { Text("加入开团列表") }
                    TextButton(onClick = { advancedLeadId = batchTarget.id }) { Text("修改日期与时间") }
                }
            }
        } else LeadBatchConvertDialog(
            lead = batchTarget,
            online = online,
            onChooseOnline = { confirmAsOnline = true },
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            l2Draft = leadConfig.leadL2Outcomes[batchTarget.id]?.draft,
            onDismiss = { convertingLead = null },
            onConfirm = { merchantId, selections, summary, bindAsSource, rememberAlias ->
                convertingLead = null
                leadConfig.onConvertLead(batchTarget, merchantId, selections, summary, bindAsSource, rememberAlias)
            },
        )
    }

    val bindTarget = bindingLead
    if (bindTarget != null) {
        MerchantPickerSheet(
            merchants = merchants,
            selectedMerchantId = bindTarget.merchantId,
            onSelect = { merchantId ->
                bindingLead = null
                leadConfig.onRebindLead(bindTarget, merchantId, rebindBindAsSource, rebindRememberAlias)
            },
            onDismiss = { bindingLead = null },
            quickCreate = leadConfig.onQuickCreateMerchant,
            tagPrefix = "lead_merchant_picker",
            title = if (bindTarget.merchantId == null) "绑定到哪个商家？" else "改绑到哪个商家？",
            quickCreateDefaultName = bindTarget.candidateMerchantName.orEmpty(),
            bindAsSource = rebindBindAsSource,
            onBindAsSourceChange = { rebindBindAsSource = it },
            rememberAlias = rebindRememberAlias,
            onRememberAliasChange = { rebindRememberAlias = it },
        )
    }

    val stopTarget = stopClosureLead
    if (stopTarget != null) {
        val stopCandidates = StopClosureLeadClassifier.candidates(stopTarget, activities, zoneId)
        var chosen by remember(stopTarget.id, stopCandidates) { mutableStateOf(stopCandidates.singleOrNull()) }
        ModalBottomSheet(onDismissRequest = { stopClosureLead = null }, containerColor = paper.paper) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("核对停接", style = MaterialTheme.typography.titleLarge)
                if (stopCandidates.isEmpty()) Text("暂无匹配的未结束场次，可保留消息待回群核对")
                stopCandidates.forEach { match ->
                    FilterChip(chosen == match, { chosen = match }, {
                        Text("${merchants.firstOrNull { it.merchant.id == match.merchantId }?.merchant?.name.orEmpty()} · " +
                            slotLabel(match.toCandidateSlot(zoneId), zoneId) + " " + match.summary)
                    })
                }
                Text("保留已有跟团和取餐记录。", color = paper.muted)
                Button(enabled = chosen != null, onClick = {
                    chosen?.let { leadConfig.onConfirmStopClosure(stopTarget, it) }
                    stopClosureLead = null
                }) { Text("确认这场已停接") }
            }
        }
    }

    if (settingsDialogOpen) {
        AlertDialog(
            onDismissRequest = { settingsDialogOpen = false },
            title = { Text("提醒与日历设置") },
            text = {
                ReminderSettingsCard(
                    defaultLeadMinutes = activityActions.defaultLeadMinutes,
                    calendarSyncEnabled = activityActions.calendarSyncEnabled,
                    onChangeDefaultLeadMinutes = activityActions.onChangeDefaultLeadMinutes,
                    onToggleCalendarSync = activityActions.onToggleCalendarSync,
                )
            },
            confirmButton = {
                TextButton(onClick = { settingsDialogOpen = false }) { Text("关闭") }
            },
        )
    }

    if (showSimulation) {
        GroupBuySimulationDialog(onDismiss = { showSimulation = false })
    }

    if (quickChooserOpen) {
        QuickOrderEntryDialog(
            onDismiss = { quickChooserOpen = false },
            onPickActivity = {
                quickChooserOpen = false
                quickActivityPickerOpen = true
            },
            onPickMerchant = {
                quickChooserOpen = false
                quickMerchantPickerOpen = true
            },
        )
    }

    if (quickActivityPickerOpen) {
        ActivityPickerSheet(
            activities = activities,
            merchants = merchants,
            onDismiss = { quickActivityPickerOpen = false },
            onSelect = { activity ->
                quickActivityPickerOpen = false
                quickEditor = QuickOrderTarget.Existing(activity)
            },
        )
    }

    if (quickMerchantPickerOpen) {
        MerchantPickerSheet(
            merchants = merchants,
            selectedMerchantId = null,
            onSelect = { merchantId ->
                quickMerchantPickerOpen = false
                quickEditor = QuickOrderTarget.Merchant(merchantId)
            },
            onDismiss = { quickMerchantPickerOpen = false },
            quickCreate = leadConfig.onQuickCreateMerchant,
            tagPrefix = "quick_order_merchant",
            title = "选择商家",
        )
    }

    quickEditor?.let { target ->
        val activity = (target as? QuickOrderTarget.Existing)?.activity
        val merchantId = when (target) {
            is QuickOrderTarget.Existing -> target.activity.merchantId
            is QuickOrderTarget.Merchant -> target.merchantId
        }
        val mode = activity?.activityMode ?: merchants.firstOrNull { it.merchant.id == merchantId }
            ?.merchant?.supplyMode?.defaultActivityMode ?: return@let
        if (mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
            CampusJoinPickupSheet(
                activity = activity,
                points = orderConfig.pickupPointsForMerchant(merchantId),
                rememberedPointId = activity?.let(orderConfig.rememberedPickupPointIdForActivity)
                    ?: orderConfig.rememberedPickupPointIdForMerchant(merchantId),
                onDismiss = { quickEditor = null },
                onConfirm = { point, note ->
                    quickEditor = null
                    orderConfig.onJoinCampus(activity, merchantId, point, note)
                },
            )
            return@let
        }
        GroupBuyOrderEditorDialog(
            activityId = when (target) {
                is QuickOrderTarget.Existing -> target.activity.id
                is QuickOrderTarget.Merchant -> ""
            },
            existing = null,
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            defaultDestinationProvince = orderConfig.defaultDestinationProvince,
            photoPort = orderConfig.orderPhotoPort,
            recognition = orderConfig.orderRecognition,
            aiConfigured = orderConfig.orderAiConfigured,
            visionDecision = orderConfig.visionDecision,
            onOpenAiSettings = orderConfig.onOpenAiSettings,
            onDismiss = { quickEditor = null },
            onSave = { draft ->
                quickEditor = null
                when (target) {
                    is QuickOrderTarget.Existing -> orderConfig.onSaveOrder(draft)
                    is QuickOrderTarget.Merchant -> orderConfig.onSaveQuickOrder(draft, target.merchantId)
                }
            },
            onDelete = { orderConfig.onDeleteOrder(it) },
        )
    }

    if (orderConfig.quickFollowBarSlot == null) {
        quickFollowFeedback?.let { feedback ->
            QuickFollowSnackbarBar(
                feedback = feedback,
                onEdit = { handleQuickFollowEdit(feedback) },
                onUndo = { handleQuickFollowUndo(feedback) },
                onDismiss = { handleQuickFollowDismiss(feedback.sequence) },
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderSettingsCard(
    defaultLeadMinutes: Int,
    calendarSyncEnabled: Boolean,
    onChangeDefaultLeadMinutes: (Int) -> Unit,
    onToggleCalendarSync: (Boolean) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "默认提前提醒 · 日历同步",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.campuseats.reminder.GroupBuyReminderPlanner.PRESET_LEAD_MINUTES.forEach { minutes ->
                        FilterChip(
                            selected = defaultLeadMinutes == minutes,
                            onClick = { onChangeDefaultLeadMinutes(minutes) },
                            label = { Text("$minutes 分") },
                            modifier = Modifier.testTag("default_lead_$minutes"),
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(
                    checked = calendarSyncEnabled,
                    onCheckedChange = onToggleCalendarSync,
                    modifier = Modifier.testTag("calendar_sync_switch"),
                )
                Text(
                    text = "日历",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 列表状态切换，全部包含未归档场次，历史单独查看。 */
@Composable
private fun SegmentTabRow(
    segment: ActivityListSegment,
    pendingCount: Int,
    onSegmentChange: (ActivityListSegment) -> Unit,
) {
    val tabs = listOf(
        ActivityListSegment.BOOKABLE,
        ActivityListSegment.JOINED,
        ActivityListSegment.PENDING_VERIFICATION,
        ActivityListSegment.HISTORY,
    )
    val scrollTabs = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
    Row(if (scrollTabs) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()) {
        tabs.forEach { candidate ->
            val selected = segment == candidate
            Column(
                modifier = Modifier
                    .then(if (scrollTabs) Modifier.padding(horizontal = 8.dp) else Modifier.weight(1f))
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSegmentChange(candidate) },
                    )
                    .testTag("segment_${candidate.name}")
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row {
                    Text(
                    text = candidate.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (!scrollTabs) Modifier.weight(1f, fill = false) else Modifier,
                    )
                    if (candidate == ActivityListSegment.PENDING_VERIFICATION && pendingCount > 0) {
                        Text(pendingCount.toString(), color = groupPaper().hot, fontSize = 10.sp,
                            lineHeight = 11.sp, modifier = Modifier.testTag("pending_count"))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                androidx.compose.ui.graphics.Color.Transparent
                            },
                        ),
                )
            }
        }
    }
}

/** 团餐日期 + 餐段轻量入口；打开共享餐次选择面板。 */
@Composable
private fun MealFilterButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "⌄",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun mealFilterLabel(day: Long?, slot: CampusMealSlot?): String {
    val slotLabel = slot?.displayName ?: "全部餐段"
    val date = day?.let { LocalDate.ofEpochDay(it).format(DAY_HEADER_FORMATTER) }
    return if (date != null) "$slotLabel · $date" else slotLabel
}

private fun CampusMealSlot.toMealSlot(): MealSlot = when (this) {
    CampusMealSlot.BREAKFAST -> MealSlot.BREAKFAST
    CampusMealSlot.LUNCH -> MealSlot.LUNCH
    CampusMealSlot.DINNER -> MealSlot.DINNER
}

private fun MealSlot.toCampusMealSlot(): CampusMealSlot? = when (this) {
    MealSlot.BREAKFAST -> CampusMealSlot.BREAKFAST
    MealSlot.LUNCH -> CampusMealSlot.LUNCH
    MealSlot.DINNER -> CampusMealSlot.DINNER
    else -> null
}

@Composable
private fun SectionHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeadInboxSection(
    multi: Boolean,
    leads: List<CaptureLead>,
    activities: List<GroupBuyActivity>,
    merchants: List<MerchantProfile>,
    zoneId: ZoneId,
    leadL2Outcomes: Map<String, L2AssistOutcome>,
    leadL2Errors: Map<String, String>,
    leadL2NeedsConfig: Set<String>,
    leadSourceNames: Map<String, String>,
    discardCountsBySource: Map<String, Int>,
    selectedLeadIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onClearSelection: () -> Unit,
    onConvert: (CaptureLead) -> Unit,
    onBindMerchant: (CaptureLead) -> Unit,
    onStopClosurePick: (CaptureLead) -> Unit,
    onDiscard: (CaptureLead) -> Unit,
    onDiscardLeads: (List<String>) -> Unit,
    onAssistLead: (CaptureLead) -> Unit,
    onOpenByokSettings: () -> Unit,
    onIgnoreSource: (String) -> Unit,
    onMuteGroup: (String) -> Unit,
    onOpenKeywordLexicon: () -> Unit,
) {
    if (leads.isEmpty()) return
    if (selectedLeadIds.isNotEmpty()) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().testTag("lead_batch_bar"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已选 ${selectedLeadIds.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClearSelection) { Text("清空") }
                    Button(
                        onClick = { onDiscardLeads(selectedLeadIds.toList()) },
                        modifier = Modifier.testTag("lead_batch_discard"),
                    ) { Text("批量忽略") }
                }
            }
        }
    }

    leads.forEachIndexed { index, lead ->
        val outcome = leadL2Outcomes[lead.id]
        val sourceName = leadSourceNames[lead.id]?.takeIf { it.isNotBlank() }
        val discardCount = sourceName?.let { discardCountsBySource[it] } ?: 0
        val stopCandidates = if (StopClosureLeadClassifier.isStopClosureLead(lead)) {
            StopClosureLeadClassifier.candidates(lead, activities, zoneId)
        } else {
            emptyList()
        }
        LeadCard(
            index = index,
            lead = lead,
            sourceName = sourceName,
            merchantName = merchants.firstOrNull { it.merchant.id == lead.merchantId }?.merchant?.name
                ?: lead.candidateMerchantName,
            zoneId = zoneId,
            supportsMealSlot = merchants.firstOrNull { it.merchant.id == lead.merchantId }
                ?.merchant?.supplyMode?.supportsMealSlot ?: true,
            l2Outcome = outcome,
            l2Error = leadL2Errors[lead.id],
            l2NeedsConfig = lead.id in leadL2NeedsConfig,
            stopCandidates = stopCandidates,
            deNoiseHint = discardCount >= MUTE_HINT_DISCARD_THRESHOLD,
            onAssist = { onAssistLead(lead) },
            onOpenSettings = onOpenByokSettings,
            onConvert = { onConvert(lead) },
            onBatchConvert = { onConvert(lead) },
            onBindMerchant = { onBindMerchant(lead) },
            onStopClosurePick = { onStopClosurePick(lead) },
            onDiscard = { onDiscard(lead) },
            onIgnoreSource = sourceName?.let { source -> { onIgnoreSource(source) } },
            onMuteGroup = { sourceName?.let(onMuteGroup) },
            onOpenKeywordLexicon = onOpenKeywordLexicon,
            selected = lead.id in selectedLeadIds,
            onToggleSelect = if (multi) ({ onToggleSelect(lead.id) }) else null,
        )
    }
}

// 开团时刻不等于用餐时刻。商家也可能临时开线上团，交给用户按条确认。
private fun CaptureLead.openingWithoutMeal(): Boolean =
    MealIdentity.declaredMeal(rawText.orEmpty()) == null &&
        slots.none { it.pickupMinuteOfDay != null } &&
        (slots.any { it.openMinuteOfDay != null } || rawText.orEmpty().contains("开团"))

private fun CaptureLead.reviewSlot(zoneId: ZoneId): LeadSlot {
    val receivedDay = Instant.ofEpochMilli(createdAtEpochMillis).atZone(zoneId).toLocalDate()
    val text = rawText.orEmpty()
    val base = slots.singleOrNull()
        ?: LeadSlot(GroupBuyTimeParser.declaredMealDay(text, receivedDay) ?: receivedDay.toEpochDay())
    return base.copy(mealSlot = MealIdentity.declaredMeal(text) ?: base.mealSlot.takeUnless { openingWithoutMeal() })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeadCard(
    index: Int,
    lead: CaptureLead,
    sourceName: String?,
    merchantName: String?,
    zoneId: ZoneId,
    /** 归属商家是否按午 / 晚餐段归场；线上团购线索不展示餐段标签。 */
    supportsMealSlot: Boolean = true,
    l2Outcome: L2AssistOutcome?,
    l2Error: String?,
    l2NeedsConfig: Boolean,
    stopCandidates: List<GroupBuyActivity>,
    onAssist: () -> Unit,
    onOpenSettings: () -> Unit,
    onConvert: () -> Unit,
    onBatchConvert: () -> Unit,
    onBindMerchant: () -> Unit,
    onStopClosurePick: () -> Unit,
    onDiscard: () -> Unit,
    onIgnoreSource: (() -> Unit)?,
    deNoiseHint: Boolean = false,
    onMuteGroup: () -> Unit = {},
    onOpenKeywordLexicon: () -> Unit = {},
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
) {
    val stopClosure = StopClosureLeadClassifier.isStopClosureLead(lead)
    val review = if (supportsMealSlot && !lead.hasMultipleSlots) lead.reviewSlot(zoneId) else null
    val meal = review?.mealSlot
    val openingOnly = lead.openingWithoutMeal()
    val p = groupPaper()
    Card(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, p.line),
        colors = CardDefaults.cardColors(containerColor = p.card),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).testTag("lead_card_$index")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onToggleSelect != null) Checkbox(selected, { onToggleSelect() }, Modifier.testTag("lead_select_$index"))
                com.campuseats.ui.components.FoodArtImage(
                    input = com.campuseats.foodart.FoodArtInput(merchantId = lead.merchantId, item = "", dish = lead.rawText.orEmpty()),
                    modifier = Modifier.size(42.dp))
                Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${sourceName ?: lead.source.displayName} · ${compactTimeText(lead.createdAtEpochMillis, zoneId)}",
                        color = p.muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            stopClosure -> "这场已经停接了吗？"
                            lead.merchantId == null -> "这条消息是哪家店的？"
                            !supportsMealSlot -> "加入线上团购？"
                            lead.hasMultipleSlots -> "要加入哪些开团活动？"
                            meal != null -> "${LocalDate.ofEpochDay(review.dateEpochDay).format(DAY_HEADER_FORMATTER)} · ${meal.displayName}"
                            openingOnly -> "这条消息要加入开团列表吗？"
                            else -> "这条消息是哪一餐？"
                        },
                        fontWeight = FontWeight.Bold,
                        color = p.ink,
                        fontSize = 17.sp,
                    )
                }
            }
            Text(
                lead.rawText ?: lead.hitKeyword.orEmpty(),
                Modifier.fillMaxWidth().background(p.yellow.copy(alpha = 0.45f)).drawBehind {
                    drawRect(WarmPaperPalette.Gold, size = size.copy(width = 3.dp.toPx()))
                }.padding(horizontal = 12.dp, vertical = 10.dp),
                color = p.ink,
            )
            Text("${merchantName ?: "未匹配商家"} · 换商家 ›", color = p.green,
                modifier = Modifier.clickable(onClick = onBindMerchant).padding(vertical = 6.dp).testTag("lead_rebind_$index"))
            l2Outcome?.let { L2LeadDraftCard(index, it, zoneId, supportsMealSlot) }
            l2Error?.let { Text(it, color = p.hot) }
            if (deNoiseHint) MuteSuggestionBar(index, onMuteGroup, onOpenKeywordLexicon)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDiscard, modifier = Modifier.testTag("lead_discard_$index")) {
                    Text("忽略这条", color = p.green, fontWeight = FontWeight.Bold)
                }
                var more by remember(lead.id) { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { more = true }) { Text("···") }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text(if (l2NeedsConfig) "前往配置 AI 模型" else "AI 辅助解析") },
                            onClick = { more = false; if (l2NeedsConfig) onOpenSettings() else onAssist() })
                        onIgnoreSource?.let { ignore ->
                            DropdownMenuItem(text = { Text("忽略此来源") }, onClick = { more = false; ignore() })
                        }
                        if (sourceName != null) DropdownMenuItem(text = { Text("屏蔽此群") },
                            onClick = { more = false; onMuteGroup() })
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = when {
                    lead.merchantId == null -> onBindMerchant
                    stopClosure -> onStopClosurePick
                    lead.hasMultipleSlots -> onBatchConvert
                    else -> onConvert
                }, shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = WarmPaperPalette.GreenLight,
                        contentColor = WarmPaperPalette.White,
                    ),
                    modifier = Modifier.testTag(if (stopClosure) "lead_stop_confirm_$index" else "lead_convert_$index")) {
                    Text(when {
                        stopClosure -> "核对停接 ›"
                        lead.merchantId == null -> "绑定商家"
                        !supportsMealSlot -> "确认开团 ›"
                        lead.hasMultipleSlots -> "核对场次 ›"
                        meal != null -> "确认${meal.displayName} ›"
                        openingOnly -> "确认开团 ›"
                        else -> "补餐段 ›"
                    })
                }
            }
        }
    }
}

/** 连续丢弃降噪提示：给出一键屏蔽与跳转识别词表两条出口。 */
@Composable
private fun MuteSuggestionBar(
    index: Int,
    onMute: () -> Unit,
    onOpenLexicon: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lead_denoise_hint_$index"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "该群近 7 天已产生多条被丢弃线索，可一键屏蔽，或先调整识别词表。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onMute,
                    modifier = Modifier.testTag("lead_mute_hint_$index"),
                ) {
                    Text("屏蔽此群")
                }
                TextButton(
                    onClick = onOpenLexicon,
                    modifier = Modifier.testTag("lead_lexicon_hint_$index"),
                ) {
                    Text("调整词表")
                }
            }
        }
    }
}

@Composable
private fun L2LeadDraftCard(index: Int, outcome: L2AssistOutcome, zoneId: ZoneId, supportsMealSlot: Boolean) {
    val draft = outcome.draft
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lead_l2_draft_$index"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "AI 草稿 · 待确认，不会自动转活动",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "候选商家：${draft.merchantName ?: "未识别到"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (draft.slots.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.slots.forEach { slot ->
                        SlotCandidatePill(slot = slot.toLeadSlot(), zoneId = zoneId, showSlot = supportsMealSlot)
                    }
                }
            }
            draft.summary?.let { summary ->
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 候选场次 Chip：归一化日期 / 餐段 / 时刻为主标签，原文片段附在下方便于回溯来源。 */
@Composable
private fun SlotCandidatePill(slot: LeadSlot, zoneId: ZoneId, showSlot: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StatusPill(
            text = slotLabel(slot, zoneId, showSlot),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        slot.rawText?.takeIf { it.isNotBlank() }?.let { raw ->
            Text(
                text = raw,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun slotLabel(slot: LeadSlot, zoneId: ZoneId, showSlot: Boolean = true): String {
    val date = LocalDate.ofEpochDay(slot.dateEpochDay)
    val open = slot.openMinuteOfDay?.let { "%02d:%02d".format(it / 60, it % 60) }
    val cutoff = slot.cutoffMinuteOfDay?.let { "%02d:%02d".format(it / 60, it % 60) }
    val pickup = slot.pickupMinuteOfDay?.let { "%02d:%02d".format(it / 60, it % 60) }
    return buildString {
        append(date.format(DateTimeFormatter.ofPattern("M/d")))
        if (showSlot) slot.mealSlot?.let { append(" ${it.displayName}") }
        open?.let { append(" 开团 $it") }
        cutoff?.let { append(" 截单 $it") }
        if (showSlot) pickup?.let { append(" 取餐 $it") }
    }
}

/** 在册活动映射为候选场次 Chip 展示；时刻与餐段缺省时由锚点时刻推演，与仓储归场口径一致。 */
private fun GroupBuyActivity.toCandidateSlot(zoneId: ZoneId): LeadSlot {
    val date = mealDateEpochDay
        ?: MealIdentity.mealDateEpochDay(openAtEpochMillis, cutoffAtEpochMillis, pickupAtEpochMillis, zoneId)
        ?: 0L
    fun minuteOf(millis: Long?): Int? = millis?.let {
        java.time.Instant.ofEpochMilli(it).atZone(zoneId).toLocalTime()
            .let { time -> time.hour * 60 + time.minute }
    }
    return LeadSlot(
        dateEpochDay = date,
        openMinuteOfDay = minuteOf(openAtEpochMillis),
        cutoffMinuteOfDay = minuteOf(cutoffAtEpochMillis),
        pickupMinuteOfDay = minuteOf(pickupAtEpochMillis),
        mealSlot = mealSlot,
        rawText = summary.takeIf { it.isNotBlank() },
    )
}

@Composable
private fun ActivityTimeline(
    activities: List<GroupBuyActivity>,
    merchants: List<MerchantProfile>,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onSetDisposition: (GroupBuyActivity, GroupBuyDisposition) -> Unit,
    onConfirmReceipt: (GroupBuyActivity) -> Unit = { },
    onCompleteCampus: (GroupBuyActivity) -> Unit = { },
    onDeleteActivity: (GroupBuyActivity) -> Unit,
    onFollow: (GroupBuyActivity, Boolean) -> Unit,
    onSetReminder: (GroupBuyActivity, Int?, Long?) -> Unit,
    onLaunchChannel: (GroupBuyActivity) -> Unit,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    importedOrderIds: Set<String> = emptySet(),
    defaultDestinationProvince: String?,
    orderPhotoPort: com.campuseats.capture.MealPhotoPort?,
    orderRecognition: com.campuseats.order.OrderRecognitionService?,
    orderAiConfigured: Boolean,
    visionDecision: com.campuseats.core.VisionDecision?,
    onOpenAiSettings: () -> Unit,
    onSaveOrder: (GroupBuyOrderDraft) -> Unit,
    onDeleteOrder: (GroupBuyOrder) -> Unit,
    onJoinCampus: (GroupBuyActivity) -> Unit,
    pickupPointName: (String?) -> String?,
    upgradeHintForActivity: (GroupBuyActivity) -> IrregularSourceUpgradeHint? = { null },
    onUpgradeSourceToAiHosted: (WatchSource) -> Unit = {},
    onDismissUpgradeHint: (String) -> Unit = {},
    alternativeActivityIds: Set<String> = emptySet(),
    onAddAlternative: (GroupBuyActivity) -> Unit = {},
    onDismissForMeal: (GroupBuyActivity) -> Unit = {},
) {
    val nameById = merchants.associate { it.merchant.id to it.merchant.name }
    val channelsByMerchant = merchants.associate { it.merchant.id to it.channels }
    Column {
        activities.forEachIndexed { flatIndex, activity ->
            ActivityCard(
                    index = flatIndex,
                    activity = activity,
                    merchantName = nameById[activity.merchantId] ?: "未知商家",
                    zoneId = zoneId,
                    nowEpochMillis = nowEpochMillis,
                    onClick = { onOpenActivity(activity) },
                    onSetDisposition = { onSetDisposition(activity, it) },
                    onConfirmReceipt = { onConfirmReceipt(activity) },
                    onCompleteCampus = { onCompleteCampus(activity) },
                    onDelete = { onDeleteActivity(activity) },
                    onFollow = { followed -> onFollow(activity, followed) },
                    onSetReminder = { lead, absolute -> onSetReminder(activity, lead, absolute) },
                    onLaunchChannel = { onLaunchChannel(activity) },
                    channelEntry = activity.resolveChannelEntry(channelsByMerchant[activity.merchantId].orEmpty()),
                    orders = ordersByActivity[activity.id].orEmpty(),
                    importedOrderIds = importedOrderIds,
                    defaultDestinationProvince = defaultDestinationProvince,
                    orderPhotoPort = orderPhotoPort,
                    orderRecognition = orderRecognition,
                    orderAiConfigured = orderAiConfigured,
                    visionDecision = visionDecision,
                    onOpenAiSettings = onOpenAiSettings,
                    onSaveOrder = onSaveOrder,
                    onDeleteOrder = onDeleteOrder,
                    onJoinCampus = onJoinCampus,
                    pickupPointName = pickupPointName,
                    upgradeHint = upgradeHintForActivity(activity),
                    onUpgradeSourceToAiHosted = onUpgradeSourceToAiHosted,
                    onDismissUpgradeHint = onDismissUpgradeHint,
                    isAlternative = activity.id in alternativeActivityIds,
                    onAddAlternative = { onAddAlternative(activity) },
                    onDismissForMeal = { onDismissForMeal(activity) },
                )
            if (flatIndex < activities.lastIndex) PaperDivider()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityCard(
    index: Int,
    activity: GroupBuyActivity,
    merchantName: String,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    onClick: () -> Unit,
    onSetDisposition: (GroupBuyDisposition) -> Unit,
    onConfirmReceipt: () -> Unit,
    onCompleteCampus: () -> Unit = {},
    onDelete: () -> Unit,
    onFollow: (Boolean) -> Unit,
    onSetReminder: (Int?, Long?) -> Unit,
    onLaunchChannel: () -> Unit,
    /** 活动三态选择解析出的可跳转入口；null 表示无入口，不显示跳转操作。 */
    channelEntry: ChannelEntry?,
    orders: List<GroupBuyOrder>,
    importedOrderIds: Set<String> = emptySet(),
    defaultDestinationProvince: String?,
    orderPhotoPort: com.campuseats.capture.MealPhotoPort?,
    orderRecognition: com.campuseats.order.OrderRecognitionService?,
    orderAiConfigured: Boolean,
    visionDecision: com.campuseats.core.VisionDecision?,
    onOpenAiSettings: () -> Unit,
    onSaveOrder: (GroupBuyOrderDraft) -> Unit,
    onDeleteOrder: (GroupBuyOrder) -> Unit,
    onJoinCampus: (GroupBuyActivity) -> Unit,
    pickupPointName: (String?) -> String?,
    upgradeHint: IrregularSourceUpgradeHint? = null,
    onUpgradeSourceToAiHosted: (WatchSource) -> Unit = {},
    onDismissUpgradeHint: (String) -> Unit = {},
    isAlternative: Boolean = false,
    onAddAlternative: () -> Unit = {},
    onDismissForMeal: () -> Unit = {},
) {
    var orderDialogOpen by remember(activity.id) { mutableStateOf(false) }
    val campus = activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
    var reminderDialogOpen by remember(activity.id) { mutableStateOf(false) }
    var overflowOpen by remember(activity.id) { mutableStateOf(false) }
    val cardState = activity.cardState(nowEpochMillis)
    val cutoff = activity.cutoffAtEpochMillis
    val stage = ActivityStageRules.derive(activity, nowEpochMillis, zoneId)
    val p = groupPaper()
    val joined = activity.disposition == GroupBuyDisposition.JOINED
    val pending = stage == ActivityStage.PENDING_VERIFICATION
    val expired = stage == ActivityStage.CUTOFF || stage == ActivityStage.ENDED ||
        (cutoff != null && cutoff <= nowEpochMillis)
    val day = com.campuseats.storage.HomeGroupSummary.displayMealDate(activity, zoneId)
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val date = when (day) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        else -> day?.format(DAY_HEADER_FORMATTER).orEmpty()
    }
    val locations = activity.offeredPickupPointIds.mapNotNull { pickupPointName(it) }.joinToString("、")
    val quota = Regex("满 *([0-9]+) *单").find(activity.summary)?.groupValues?.get(1)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)
        .testTag("activity_card_$index")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            ActivityFoodArt(activity, orders, Modifier.size(46.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(merchantName, color = p.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val session = if (campus) date + (activity.mealSlot?.displayName ?: "团餐") else "线上团购"
                Text(listOf(session, locations.ifBlank { activity.pickupPointRaw.orEmpty() })
                    .filter { it.isNotBlank() }.joinToString(" · "), color = p.green, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("activity_pickup_label_${activity.id}"))
                if (activity.summary.isNotBlank()) Text(activity.summary, color = p.muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pending && ActivityStageRules.waitingForSupplement(activity)) Text("等待群里补充", color = p.muted)
                if (joined) Text(joinedCompactSummary(activity, orders, importedOrderIds, today.toEpochDay(), pickupPointName),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = p.muted, fontSize = 12.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (activity.cutoffIsEstimated && cutoff != null) Text("按规律截单", color = p.muted, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        cutoff != null -> compactTimeText(cutoff, zoneId)
                        quota != null -> "满 $quota 单"
                        else -> GroupBuyTimes.cutoffMissingLabel(activity.bookingState)
                    }, fontWeight = FontWeight.Bold, color = p.hot, fontSize = if (cutoff != null) 21.sp else 13.sp)
                    if (!activity.cutoffIsEstimated && (cutoff != null || quota != null)) Text(" 截单", color = p.hot, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val preview = cardState == ActivityCardState.UPCOMING_PREVIEW && !expired
                    val label = when {
                        joined -> "已跟团"
                        pending -> "查看与核实"
                        preview -> if (activity.followed) "设提醒" else "关注"
                        expired -> "补记已下单"
                        campus -> "我已下单"
                        else -> "记跟团"
                    }
                    val tag = when {
                        joined -> "card_main_joined_"
                        pending -> "verify_"
                        preview -> "card_main_preview_reminder_"
                        else -> "record_order_"
                    }
                    Text(label, color = p.green, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(if (joined) p.mint else p.yellow, RoundedCornerShape(10.dp))
                            .clickable {
                                when {
                                    joined || pending -> onClick()
                                    preview -> if (activity.followed) reminderDialogOpen = true else onFollow(true)
                                    campus -> onJoinCampus(activity)
                                    else -> orderDialogOpen = true
                                }
                            }.padding(horizontal = 7.dp, vertical = 7.dp).testTag(tag + activity.id))
                    Box {
                        Text("···", color = p.ink, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { overflowOpen = true }.padding(7.dp)
                                .testTag("activity_overflow_${activity.id}"))
                        DropdownMenu(overflowOpen, { overflowOpen = false }) {
                            @Composable fun action(title: String, click: () -> Unit) {
                                DropdownMenuItem(text = { Text(title) }, onClick = { overflowOpen = false; click() })
                            }
                            if (!joined && !pending && !expired) {
                                if (!isAlternative) action("加入备选", onAddAlternative)
                                action("这次不考虑", onDismissForMeal)
                            }
                            if (channelEntry != null) action("打开下单入口", onLaunchChannel)
                            if (campus && ActivityStageRules.isAwaitingPickup(activity, nowEpochMillis, zoneId))
                                action("确认取餐", onCompleteCampus)
                            if (orders.isEmpty() && ActivityStageRules.shouldShowReceiptConfirm(activity, nowEpochMillis, zoneId))
                                action("已收到货", onConfirmReceipt)
                            if (preview) {
                                action("设提醒") { reminderDialogOpen = true }
                                if (activity.followed) action("取消关注") { onFollow(false) }
                            }
                            if (!joined) action("跳过") { onSetDisposition(GroupBuyDisposition.SKIPPED) }
                            action("删除活动", onDelete)
                        }
                    }
                }
            }
        }

        if (stage == ActivityStage.PENDING_VERIFICATION && upgradeHint != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 44.dp)
                    .testTag("activity_upgrade_hint_${upgradeHint.source.id}"),
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = upgradeHint.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { onDismissUpgradeHint(upgradeHint.source.id) },
                            modifier = Modifier.testTag("upgrade_hint_dismiss_${upgradeHint.source.id}"),
                        ) {
                            Text("忽略")
                        }
                        FilledTonalButton(
                            onClick = { onUpgradeSourceToAiHosted(upgradeHint.source) },
                            modifier = Modifier.testTag("upgrade_hint_enable_${upgradeHint.source.id}"),
                        ) {
                            Text("查看智能增强")
                        }
                    }
                }
            }
        }
    }

    if (orderDialogOpen && !campus) {
        GroupBuyOrderEditorDialog(
            activityId = activity.id,
            existing = null,
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            defaultDestinationProvince = defaultDestinationProvince,
            photoPort = orderPhotoPort,
            recognition = orderRecognition,
            aiConfigured = orderAiConfigured,
            visionDecision = visionDecision,
            onOpenAiSettings = onOpenAiSettings,
            onDismiss = { orderDialogOpen = false },
            onSave = { draft ->
                orderDialogOpen = false
                onSaveOrder(draft)
            },
            onDelete = { order ->
                orderDialogOpen = false
                onDeleteOrder(order)
            },
        )
    }

    if (reminderDialogOpen) {
        val presets = com.campuseats.reminder.GroupBuyReminderPlanner.PRESET_LEAD_MINUTES
        AlertDialog(
            onDismissRequest = { reminderDialogOpen = false },
            title = { Text("开团提醒") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "相对开订时刻提前提醒，或到开订时刻提醒；二者二选一。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        presets.forEach { minutes ->
                            FilterChip(
                                selected = activity.openLeadMinutesOverride == minutes,
                                onClick = {
                                    onSetReminder(minutes, null)
                                    reminderDialogOpen = false
                                },
                                label = { Text("提前 $minutes 分") },
                                modifier = Modifier.testTag("reminder_lead_${activity.id}_$minutes"),
                            )
                        }
                    }
                    activity.openAtEpochMillis?.let { openAt ->
                        TextButton(
                            onClick = {
                                onSetReminder(null, openAt)
                                reminderDialogOpen = false
                            },
                            modifier = Modifier.testTag("reminder_absolute_${activity.id}"),
                        ) {
                            Text("到开订时刻提醒")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { reminderDialogOpen = false }) { Text("关闭") } },
        )
    }
}

@Composable
private fun MealDismissedSection(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRestore: (GroupBuyActivity) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .padding(vertical = 8.dp)
                .testTag("meal_dismissed_section"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "本餐暂不考虑（${activities.size}）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (expanded) {
            activities.forEach { activity ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = merchantNames[activity.merchantId] ?: "未知商家",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detail = buildList {
                            activity.mealSlot?.displayName?.let(::add)
                            activity.summary.takeIf { it.isNotBlank() }?.let(::add)
                        }.joinToString(" · ")
                        if (detail.isNotBlank()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(
                        onClick = { onRestore(activity) },
                        modifier = Modifier.testTag("restore_for_meal_${activity.id}"),
                    ) {
                        Text("找回")
                    }
                }
            }
        }
    }
}

private fun joinedCompactSummary(
    activity: GroupBuyActivity,
    orders: List<GroupBuyOrder>,
    importedOrderIds: Set<String>,
    todayEpochDay: Long,
    pickupPointName: (String?) -> String?,
): String {
    if (activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
        return buildList {
            add("已跟团")
            pickupPointName(activity.actualPickupPointId)?.takeIf { it.isNotBlank() }?.let(::add)
            activity.pickupNote?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        }.joinToString(" · ")
    }
    if (orders.isEmpty()) return "已跟团 · 暂无订单"
    val totalCents = orders.sumOf { it.effectiveTotalCents }
    val totalItems = orders.sumOf { it.itemCount }
    val fmt = DateTimeFormatter.ofPattern("M/d")
    val earliestEta = orders.mapNotNull { it.etaStartEpochDay }.minOrNull()
    val earliestShip = orders.mapNotNull { it.shipDateEpochDay }.minOrNull()
    val suffix = when {
        earliestEta != null -> " · 预计 ${LocalDate.ofEpochDay(earliestEta).format(fmt)} 到货"
        earliestShip != null -> " · ${LocalDate.ofEpochDay(earliestShip).format(fmt)} 发货"
        else -> ""
    }
    val states = orders.map { it.fulfillmentState(importedOrderIds, todayEpochDay) }
    val stateLabel = when {
        states.all { it == OrderFulfillmentState.IMPORTED } -> OrderFulfillmentState.IMPORTED.displayName
        states.any { it == OrderFulfillmentState.AWAITING_IMPORT } -> OrderFulfillmentState.AWAITING_IMPORT.displayName
        states.any { it == OrderFulfillmentState.PENDING_SHIPMENT } -> OrderFulfillmentState.PENDING_SHIPMENT.displayName
        else -> OrderFulfillmentState.IN_TRANSIT.displayName
    }
    val note = orders.firstOrNull { !it.notes.isNullOrBlank() }?.notes?.take(12)
    return "已跟团 · ${orders.size} 笔 ${totalItems} 件 ${Money.formatYuan(totalCents)} · $stateLabel$suffix" +
        (note?.let { " · 备注：$it" } ?: "")
}

/**
 * 一对多批量转化：逐项勾选并用 `HH:mm` 微调时间。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LeadBatchConvertDialog(
    lead: CaptureLead,
    online: Boolean,
    onChooseOnline: () -> Unit,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    l2Draft: L2Draft? = null,
    onDismiss: () -> Unit,
    onConfirm: (String?, List<LeadSlotSelection>, String?, Boolean, Boolean) -> Unit,
) {
    val draftSlots = l2Draft?.slots?.takeIf { it.isNotEmpty() }?.map { it.toLeadSlot() }
    // 草稿与本地识别结果互补合并：只补字段、不吞掉已识别的取餐时间；同一场的重复候选只留最全的一条。
    val baseSlots = remember(lead, draftSlots, online, zoneId) {
        val candidates = (lead.slots + draftSlots.orEmpty()).ifEmpty { listOf(lead.reviewSlot(zoneId)) }
        normalizeLeadSlots(if (online) candidates.map { it.copy(mealSlot = null, pickupMinuteOfDay = null) } else candidates)
    }
    // 必须用 SnapshotStateList：原地改 MutableList 不会触发重组，勾选与时间微调会静默失效。
    val selections = remember(lead.id, baseSlots, draftSlots, online) {
        LeadSlotSelection.defaultsOf(baseSlots).map {
            it.copy(timeSource = if (draftSlots == null) null else TimeSource.AI, confirmAsOnline = online)
        }.toMutableStateList()
    }
    var summary by remember(lead.id, l2Draft?.summary) {
        mutableStateOf(l2Draft?.summary ?: lead.rawText?.lineSequence()?.firstOrNull().orEmpty())
    }
    var bindAsSource by remember(lead.id, online) { mutableStateOf(!online) }
    // 别名只在用户显式勾选后写入，默认不记，避免覆盖既有商家别名。
    var rememberAlias by remember(lead.id) { mutableStateOf(false) }
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (online) "确认线上团购" else if (baseSlots.size > 1) "批量转为开团活动" else "转为开团活动") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (!online) TextButton(onClick = onChooseOnline) { Text("按线上团购加入") }
                if (!online) Text(
                    text = if (baseSlots.size > 1) "勾选要生成的场次，时间可用 HH:mm 微调。"
                    else "确认已识别的场次信息，缺失或不准的时间可用 HH:mm 微调。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!online && baseSlots.isNotEmpty()) {
                    Text(
                        text = "已识别场次：" + baseSlots.joinToString("；") { slotLabel(it, zoneId) },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("lead_convert_recognized_slots"),
                    )
                }
                selections.forEachIndexed { index, selection ->
                    val slot = selection.slot
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!online || selections.size > 1) Checkbox(
                            checked = selection.createActivity,
                            onCheckedChange = { checked ->
                                selections[index] = selection.copy(createActivity = checked)
                            },
                            modifier = Modifier.testTag("lead_slot_checkbox_$index"),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val mealDate = selection.mealDateEpochDay?.let(LocalDate::ofEpochDay)
                            Text(
                                text = slotLabel(slot, zoneId, showSlot = !online),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("lead_slot_summary_$index"),
                            )
                            if (!online) Text(
                                text = mealDate?.format(DAY_HEADER_FORMATTER) ?: "用餐日待核实",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (!online) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(-1L, 0L, 1L).forEach { offset ->
                                    val candidate = today.plusDays(offset)
                                    FilterChip(
                                        selected = selection.mealDateEpochDay == candidate.toEpochDay(),
                                        onClick = {
                                            selections[index] = selection.copy(
                                                mealDateEpochDay = candidate.toEpochDay()
                                            )
                                        },
                                        label = {
                                            Text(
                                                when (offset) {
                                                    -1L -> "昨天"
                                                    0L -> "今天"
                                                    else -> "明天"
                                                }
                                            )
                                        },
                                        modifier = Modifier.testTag(
                                            "lead_slot_date_${index}_${offset}"
                                        ),
                                    )
                                }
                                FilterChip(
                                    selected = selection.mealDateEpochDay == null,
                                    onClick = {
                                        selections[index] = selection.copy(mealDateEpochDay = null)
                                    },
                                    label = { Text("不清楚") },
                                    modifier = Modifier.testTag("lead_slot_date_${index}_unknown"),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SlotTimeField(
                                    label = "开团",
                                    initialMinuteOfDay = slot.openMinuteOfDay,
                                    tag = "lead_slot_open_$index",
                                ) { minute ->
                                    selections[index] = selections[index].copy(
                                        slot = selections[index].slot.copy(openMinuteOfDay = minute),
                                        manualTimes = selections[index].manualTimes + LeadTimeField.OPEN,
                                    )
                                }
                                SlotTimeField(
                                    label = "截单",
                                    initialMinuteOfDay = slot.cutoffMinuteOfDay,
                                    tag = "lead_slot_cutoff_$index",
                                ) { minute ->
                                    selections[index] = selections[index].copy(
                                        slot = selections[index].slot.copy(cutoffMinuteOfDay = minute),
                                        manualTimes = selections[index].manualTimes + LeadTimeField.CUTOFF,
                                    )
                                }
                                if (!online) SlotTimeField(
                                    label = "取餐",
                                    initialMinuteOfDay = slot.pickupMinuteOfDay,
                                    tag = "lead_slot_pickup_$index",
                                ) { minute ->
                                    selections[index] = selections[index].copy(
                                        slot = selections[index].slot.copy(pickupMinuteOfDay = minute),
                                        manualTimes = selections[index].manualTimes + LeadTimeField.PICKUP,
                                    )
                                }
                            }
                            if (!online) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CampusMealSlot.entries.forEach { candidate ->
                                    FilterChip(
                                        selected = slot.mealSlot == candidate,
                                        onClick = {
                                            selections[index] = selections[index].copy(
                                                slot = slot.copy(
                                                    mealSlot = if (slot.mealSlot == candidate) null else candidate
                                                )
                                            )
                                        },
                                        label = { Text(candidate.displayName) },
                                        modifier = Modifier.testTag(
                                            "lead_slot_meal_${index}_${candidate.name}"
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text("活动摘要 / 备注") },
                    minLines = 2,
                    maxLines = 5,
                    supportingText = {
                        Text(
                            if (ActivitySummary.isTooLong(summary)) {
                                "已填 ${summary.trim().length}/${ActivitySummary.MAX_LENGTH}，超长请精简"
                            } else {
                                "${summary.trim().length}/${ActivitySummary.MAX_LENGTH}"
                            }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lead_batch_summary"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = bindAsSource,
                        onCheckedChange = { bindAsSource = it },
                        modifier = Modifier.testTag("lead_bind_source_checkbox"),
                    )
                    Text(
                        "同时绑定为发团来源",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = rememberAlias,
                        onCheckedChange = { rememberAlias = it },
                        modifier = Modifier.testTag("lead_alias_checkbox"),
                    )
                    Text(
                        "把候选名记为商家别名",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(lead.merchantId, selections.toList(), summary, bindAsSource, rememberAlias) },
                enabled = selections.any { it.createActivity },
                modifier = Modifier.testTag("lead_batch_confirm"),
            ) {
                Text(if (online) "加入线上团购" else "生成 ${selections.count { it.createActivity }} 场")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun SlotTimeField(
    label: String,
    initialMinuteOfDay: Int?,
    tag: String,
    onMinuteChange: (Int?) -> Unit,
) {
    var text by remember {
        mutableStateOf(initialMinuteOfDay?.let { "%02d:%02d".format(it / 60, it % 60) }.orEmpty())
    }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            onMinuteChange(parseMinuteOfDay(raw))
        },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        modifier = Modifier
            .width(96.dp)
            .testTag(tag),
    )
}

private fun parseMinuteOfDay(raw: String): Int? {
    val cleaned = raw.trim().replace('：', ':')
    if (cleaned.isEmpty()) return null
    val parts = cleaned.split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

@Composable
private fun QuickOrderEntryDialog(
    onDismiss: () -> Unit,
    onPickActivity: () -> Unit,
    onPickMerchant: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记跟团", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "可以挂到已有开团活动，也可以直接选一家商家记一笔；未绑定活动时会自动补建当日已跟团活动。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onPickActivity,
                modifier = Modifier.testTag("quick_order_pick_activity"),
            ) { Text("选择已有活动") }
        },
        dismissButton = {
            TextButton(
                onClick = onPickMerchant,
                modifier = Modifier.testTag("quick_order_pick_merchant"),
            ) { Text("选商家直接记") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActivityPickerSheet(
    activities: List<GroupBuyActivity>,
    merchants: List<MerchantProfile>,
    onDismiss: () -> Unit,
    onSelect: (GroupBuyActivity) -> Unit,
    title: String = "选择已有开团活动",
    filter: (GroupBuyActivity) -> Boolean = { true },
    emptyHint: String = "暂无可选活动",
) {
    val nameById = merchants.associate { it.merchant.id to it.merchant.name }
    // 只能挂到进行中的开团活动：已跳过 / 已关闭的场次不进入选择列表。
    val selectable = activities.filter {
        !it.isClosed && it.disposition != GroupBuyDisposition.SKIPPED && filter(it)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("quick_activity_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (selectable.isEmpty()) {
                Text(
                    text = emptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("activity_picker_empty"),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(selectable, key = { it.id }) { activity ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(activity) }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .testTag("quick_activity_row_${activity.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = nameById[activity.merchantId] ?: "未知商家",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "${activity.title()} · ${activity.disposition.displayName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                text = activity.disposition.displayName,
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface QuickOrderTarget {
    data class Existing(val activity: GroupBuyActivity) : QuickOrderTarget
    data class Merchant(val merchantId: String) : QuickOrderTarget
}

/**
 * 30 分钟临期校园团餐紧急条：无满足条件活动时完全不渲染。
 */
@Composable
fun UrgentGroupMealBanner(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    onClick: (GroupBuyActivity) -> Unit,
) {
    if (activities.isEmpty()) return
    // 紧急条只服务校园团餐分支；线上团购即使 30 分钟内截单也不占首页。
    val campusFirst = activities.firstOrNull { it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL }
        ?: return
    val first = campusFirst
    val minutesLeft = ((first.cutoffAtEpochMillis ?: nowEpochMillis) - nowEpochMillis) / 60_000L
    val name = merchantNames[first.merchantId] ?: "校园团餐"
    Card(
        onClick = { onClick(first) },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("urgent_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "“$name”${if (minutesLeft <= 0) "正在截单" else "${minutesLeft} 分钟后截单"}",
                    style = MaterialTheme.typography.titleSmall.tabularNumerals(),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = if (activities.size > 1) {
                        "还有 ${activities.size - 1} 场校园团餐即将截单 · 点击直达"
                    } else {
                        "点击直达渠道入口，别错过选品"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

