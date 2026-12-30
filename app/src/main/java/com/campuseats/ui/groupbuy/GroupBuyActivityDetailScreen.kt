package com.campuseats.ui.groupbuy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextAlign
import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.room.withTransaction
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.AppContainer
import com.campuseats.core.Money
import com.campuseats.core.VisionDecision
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.CampusJoinUndoSnapshot
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.OrderFulfillmentState
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryPatternAnalyzer
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.campuseats.storage.toCampusJoinUndoSnapshot
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.components.JinchiTitle
import com.campuseats.ui.components.MealPhotoPreviewDialog
import com.campuseats.ui.components.MealPhotoThumbnail
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.pantry.PantryEditorDialog
import com.campuseats.ui.theme.tabularNumerals
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DETAIL_MD_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val DETAIL_MEAL_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")

internal fun GroupBuyActivity.mealSessionLabel(zoneId: ZoneId): String {
    val day = com.campuseats.storage.HomeGroupSummary.displayMealDate(this, zoneId)
    return "用餐场次：${day?.format(DETAIL_MEAL_DAY_FORMATTER) ?: "日期待核实"} ${mealSlot?.displayName ?: "未指定"}"
}

private sealed interface DetailActivityState {
    data object Loading : DetailActivityState
    data object NotFound : DetailActivityState
    data class Ready(val activity: GroupBuyActivity) : DetailActivityState
}

private data class ActivityEntryContext(val audit: CaptureAuditLog?, val sources: List<WatchSource>)

/**
 * 开团活动详情页宿主：负责订阅单场活动并执行确认无误、校园跟团/取餐、囤货入库、
 * 线上订单增删改与一键入库，将读写编排收拢在 groupbuy 特征包内。
 */
@Composable
fun GroupBuyActivityDetailHost(
    activityId: String,
    container: AppContainer,
    merchants: List<MerchantProfile>,
    merchantNames: Map<String, String>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    pickupPoints: List<PickupPoint>,
    importedOrderIds: Set<String>,
    preferences: UserPreferences,
    visionDecision: VisionDecision?,
    guide: ChannelGuideCoordinator,
    pickupMemory: (GroupBuyActivity) -> ActivityPickupMemory?,
    onOpenMerchantDetail: (String) -> Unit,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onLogMeal: (MealRecordDraft) -> Unit,
    onSavePantryDraft: (PantryItemDraft) -> Unit,
    onOpenAiSettings: () -> Unit,
    onDismissVisionEntry: (() -> Unit)? = null,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)?,
    onShowMessage: (String) -> Unit,
    onSaveOrder: (GroupBuyOrderDraft, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val externalReturn = LocalExternalReturnConfirm.current
    val state by produceState<DetailActivityState>(DetailActivityState.Loading, activityId) {
        container.groupBuyRepository.observeActivity(activityId).collect { loaded ->
            value = if (loaded == null) DetailActivityState.NotFound else DetailActivityState.Ready(loaded)
        }
    }
    val activity = (state as? DetailActivityState.Ready)?.activity
    val profile = activity?.let { act -> merchants.firstOrNull { it.merchant.id == act.merchantId } }
    val merchantName = activity?.let { merchantNames[it.merchantId] ?: profile?.merchant?.name ?: "未知商家" } ?: ""
    val orders = activity?.let { ordersByActivity[it.id].orEmpty() }.orEmpty()
    val aiConfigured = preferences.l2BaseUrl.isNotBlank() &&
        preferences.l2ModelName.isNotBlank() &&
        container.l2SecretStore.read() != null
    val hasPendingHostedRerun = activity?.let {
        !it.isClosed && preferences.hostedReruns[it.id] != null
    } ?: false

    val entryContext by produceState<ActivityEntryContext?>(null, activity) {
        value = null
        val target = activity ?: return@produceState
        val audit = target.takeUnless { container.preferencesRepository.isActiveImportActivity(it.id) }
            ?.let { container.captureAuditLogRepository.findLatestByActivityId(it.id) }
        container.watchSourceRepository.observeAll().collect { sources ->
            value = ActivityEntryContext(audit, sources.filter { it.merchantId == target.merchantId })
        }
    }
    val audit = entryContext?.audit
    val changes by produceState<List<ActivityChangeEvent>>(emptyList(), activity?.id) {
        value = emptyList()
        val target = activity ?: return@produceState
        container.groupBuyRepository.observeActivityChanges(target.id).collect { value = it }
    }
    val deliveryEvents by produceState<List<DeliveryEvent>>(emptyList(), activity?.id) {
        value = emptyList()
        val target = activity ?: return@produceState
        container.groupBuyRepository.observeDeliveryEvents(target.id).collect { value = it }
    }
    val merchantContacts by produceState<List<MerchantContact>>(emptyList(), activity?.merchantId) {
        value = emptyList()
        val merchantId = activity?.merchantId ?: return@produceState
        container.merchantContactRepository.observeForMerchant(merchantId).collect { value = it }
    }
    val notices = remember { SnackbarHostState() }
    GroupBuyActivityDetailScreen(
        notices = notices,
        onUpdateCutoff = { target, minute ->
            scope.launch {
                runCatching {
                    container.merchantRepository.updateCutoffRule(target, minute, container.groupBuyRepository)
                }.onSuccess {
                    container.groupBuyReminderScheduler.rescheduleAll()
                    onShowMessage("截单规律已更新")
                }.onFailure { onShowMessage(it.message ?: "修改失败") }
            }
        },
        shareAction = {
            if (activity != null && profile != null) {
                com.campuseats.ui.settings.ActivityShareButton(
                    container, activity, profile.merchant.name, pickupPoints.associate { it.id to it.name }, onShowMessage,
                )
            }
        },
        captureAudit = audit,
        changes = changes,
        deliveryEvents = deliveryEvents,
        watchSources = entryContext?.sources,
        merchantContacts = merchantContacts,
        onCopyText = { label, text ->
            container.externalLaunchPort.copyToClipboard(label, text)
            onShowMessage("已复制$label")
        },
        onOpenMerchantDetail = { activity?.let { onOpenMerchantDetail(it.merchantId) } },
        onCopyMerchantName = profile?.let { merchant ->
            { guide.presentOutcome(container.channelLauncher.copyMerchantName(merchant.merchant.name)) }
        },
        activity = activity,
        isLoading = state is DetailActivityState.Loading,
        merchants = merchants,
        merchantName = merchantName,
        channels = profile?.channels.orEmpty(),
        orders = orders,
        pickupPoints = pickupPoints,
        rememberedPickupPointId = activity?.let { pickupMemory(it)?.lastPickupPointId },
        importedOrderIds = importedOrderIds,
        lookupExistingItems = { container.pantryRepository.itemsForOrder(it) },
        zoneId = container.clock.zoneId(),
        nowEpochMillis = container.clock.nowEpochMillis(),
        todayEpochDay = container.clock.today().toEpochDay().toInt(),
        defaultDestinationProvince = preferences.defaultProvince,
        orderPhotoPort = container.mealPhotoPort,
        orderRecognition = container.orderRecognitionService,
        orderAiConfigured = aiConfigured,
        visionDecision = visionDecision,
        onDismissVisionEntry = onDismissVisionEntry,
        hasPendingHostedRerun = hasPendingHostedRerun,
        onRetryHosted = {
            val target = activity ?: return@GroupBuyActivityDetailScreen
            scope.launch {
                runCatching { container.groupBuyCaptureService.retryHostedActivity(target.id) }
                    .onSuccess { outcome ->
                        val landed = outcome is GroupBuyCaptureOutcome.AutoPromoted ||
                            outcome is GroupBuyCaptureOutcome.CutoffUpdated
                        if (landed) {
                            onShowMessage("已重新识别这场活动")
                        } else {
                            onShowMessage("AI 未完成重新识别，可检查来源设置或稍后再试")
                        }
                    }
                    .onFailure { onShowMessage("AI 未完成重新识别，可稍后再试") }
            }
        },
        onBack = onBack,
        onEdit = { activity?.let { onEdit(it.id) } },
        onConfirmWithoutEditing = {
            val target = activity ?: return@GroupBuyActivityDetailScreen
            scope.launch {
                runCatching {
                    val confirmed = container.groupBuyRepository.confirmWithoutEditing(target.id)
                    container.groupBuyReminderScheduler.onActivitySaved(confirmed.id)
                }.onSuccess {
                    onShowMessage("已确认无误")
                }.onFailure {
                    onShowMessage(it.message ?: "确认失败")
                }
            }
        },
        onLaunchChannel = { entry ->
            val target = activity
            guide.launchChannel(
                entry,
                profile?.merchant?.name,
                skipGuide = preferences.copyGuideDirectJump,
                onLaunched = target?.let { launched ->
                    {
                        externalReturn?.arm(
                            activityId = launched.id,
                            merchantName = merchantName,
                            mealSlotLabel = launched.mealSlotLabel(),
                            alreadyJoined = launched.disposition == GroupBuyDisposition.JOINED,
                        )
                    }
                },
            )
        },
        onJoinCampus = { pointId, note ->
            val target = activity ?: return@GroupBuyActivityDetailScreen
            scope.launch {
                runCatching {
                    container.groupBuyRepository.joinCampusActivity(
                        target.id,
                        pointId,
                        note,
                        pickupMemory(target)?.sourceId,
                    )
                }.onSuccess {
                    if (target.disposition == GroupBuyDisposition.JOINED) {
                        onShowMessage("已更新取餐信息")
                    } else if (singleConfirmedPickupPoint(target, pickupPoints) == null) {
                        onShowMessage("已跟团")
                    }
                }.onFailure {
                    onShowMessage(it.message ?: "保存跟团信息失败")
                }
            }
        },
        onUndoCampusJoin = { snapshot ->
            scope.launch {
                runCatching { container.groupBuyRepository.undoCampusJoin(snapshot) }
                    .onSuccess { onShowMessage("已撤销本地跟团记录，微信订单不受影响") }
                    .onFailure { onShowMessage(it.message ?: "撤销失败") }
            }
        },
        onCompleteCampus = {
            val target = activity ?: return@GroupBuyActivityDetailScreen
            scope.launch {
                runCatching {
                    container.groupBuyRepository.completeCampusActivity(target.id)
                }.onSuccess {
                    val completed = it
                    container.groupBuyReminderScheduler.onActivityDismissed(target.id)
                    container.preferencesRepository.clearHostedRerun(target.id)
                    if (notices.showSnackbar("已确认取餐", "撤销") == SnackbarResult.ActionPerformed) {
                        runCatching {
                            container.database.withTransaction {
                                val dao = container.database.groupBuyActivityDao()
                                val row = requireNotNull(dao.getById(target.id))
                                check(row.isClosed && row.updatedAtEpochMillis == completed.updatedAtEpochMillis) {
                                    "场次已有变化，无法撤销"
                                }
                                dao.updateActivity(row.copy(isClosed = false, bookingState = target.bookingState,
                                    updatedAtEpochMillis = container.clock.nowEpochMillis()))
                            }
                            container.groupBuyReminderScheduler.rescheduleAll()
                        }.onFailure { onShowMessage(it.message ?: "撤销失败") }
                    }
                }.onFailure {
                    onShowMessage(it.message ?: "结束失败")
                }
            }
        },
        onLogMeal = onLogMeal,
        onSavePantryDraft = onSavePantryDraft,
        onQuickCreateMerchant = onQuickCreateMerchant,
        onSaveOrder = { draft -> onSaveOrder(draft, merchantName) },
        onDeleteOrder = { order ->
            scope.launch {
                runCatching {
                    container.groupBuyOrderFulfillmentService.delete(order)
                }.onSuccess {
                    onShowMessage("已删除跟团订单")
                }.onFailure {
                    onShowMessage(it.message ?: "删除跟团订单失败")
                }
            }
        },
        onImportOrder = { order, drafts ->
            val imported = container.pantryRepository.importOrderItems(order.id, drafts, order.items)
            onShowMessage("已入库 ${imported.size} 条囤货条目")
        },
        onOrderReceipt = { order, received, removeStock ->
            scope.launch {
                runCatching {
                    container.groupBuyOrderRepository.setReceived(order.id, received, removeStock)
                }.onSuccess {
                    onShowMessage(if (received) "本单已收货" else "已撤销本单收货")
                }.onFailure { onShowMessage(it.message ?: "收货状态更新失败") }
            }
        },
        onRecordReceipt = { order, quantities ->
            scope.launch {
                runCatching {
                    container.groupBuyOrderRepository.recordReceipt(order.id, quantities)
                }.onSuccess {
                    onShowMessage("已记录本次实收")
                }.onFailure { onShowMessage(it.message ?: "记录收货失败") }
            }
        },
        onConfirmReceipt = {
            val target = activity ?: return@GroupBuyActivityDetailScreen
            scope.launch {
                runCatching {
                    container.groupBuyRepository.confirmReceipt(target.id)
                }.onSuccess {
                    container.groupBuyReminderScheduler.onActivityDismissed(target.id)
                    container.preferencesRepository.clearHostedRerun(target.id)
                    onShowMessage("已记录收货，本场结束")
                }.onFailure {
                    onShowMessage(it.message ?: "收货记录失败")
                }
            }
        },
        onOpenAiSettings = onOpenAiSettings,
    )
}

/**
 * 读/写分离的「开团活动详情」页：上方为只读活动详情（以及待核实快速确认条），
 * 下方按活动形态分流为校园团餐轻量闭环或线上团购跟团订单全量履约管理。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GroupBuyActivityDetailScreen(
    activity: GroupBuyActivity?,
    isLoading: Boolean = false,
    merchants: List<MerchantProfile>,
    merchantName: String,
    channels: List<ChannelEntry>,
    orders: List<GroupBuyOrder>,
    pickupPoints: List<PickupPoint>,
    rememberedPickupPointId: String?,
    importedOrderIds: Set<String>,
    /** 查询已关联到指定跟团订单的囤货批次，供收货入库前核对已入库量。 */
    lookupExistingItems: suspend (String) -> List<PantryItem> = { emptyList() },
    zoneId: ZoneId,
    nowEpochMillis: Long,
    todayEpochDay: Int,
    defaultDestinationProvince: String? = null,
    orderPhotoPort: MealPhotoPort? = null,
    orderRecognition: OrderRecognitionService? = null,
    orderAiConfigured: Boolean = false,
    visionDecision: VisionDecision? = null,
    hasPendingHostedRerun: Boolean = false,
    onRetryHosted: () -> Unit = {},
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onConfirmWithoutEditing: () -> Unit = {},
    onLaunchChannel: (ChannelEntry) -> Unit = {},
    watchSources: List<WatchSource>? = emptyList(),
    merchantContacts: List<MerchantContact> = emptyList(),
    onCopyText: ((label: String, text: String) -> Unit)? = null,
    onOpenMerchantDetail: () -> Unit = {},
    onCopyMerchantName: (() -> Unit)? = null,
    onJoinCampus: (String?, String?) -> Unit = { _, _ -> },
    onUndoCampusJoin: (CampusJoinUndoSnapshot) -> Unit = {},
    onCompleteCampus: () -> Unit = {},
    onLogMeal: (MealRecordDraft) -> Unit = {},
    onSavePantryDraft: (PantryItemDraft) -> Unit = {},
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    onSaveOrder: (GroupBuyOrderDraft) -> Unit = {},
    onDeleteOrder: (GroupBuyOrder) -> Unit = {},
    onImportOrder: suspend (GroupBuyOrder, List<PantryItemDraft>) -> Unit = { _, _ -> },
    onOrderReceipt: (GroupBuyOrder, Boolean, Boolean) -> Unit = { _, _, _ -> },
    onRecordReceipt: (GroupBuyOrder, List<Int>) -> Unit = { _, _ -> },
    onConfirmReceipt: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onDismissVisionEntry: (() -> Unit)? = null,
    captureAudit: CaptureAuditLog? = null,
    changes: List<ActivityChangeEvent> = emptyList(),
    deliveryEvents: List<DeliveryEvent> = emptyList(),
    notices: SnackbarHostState? = null,
    onUpdateCutoff: ((GroupBuyActivity, Int) -> Unit)? = null,
    shareAction: @Composable () -> Unit = {},
) {
    var joinDialogOpen by remember(activity?.id) { mutableStateOf(false) }
    var quickFollowFeedback by remember(activity?.id) { mutableStateOf<QuickFollowFeedback?>(null) }
    var quickFollowSequence by remember(activity?.id) { mutableStateOf(0L) }
    var quickJoining by remember(activity?.id) { mutableStateOf(false) }
    LaunchedEffect(activity?.disposition) {
        if (activity?.disposition == GroupBuyDisposition.JOINED) {
            quickJoining = false
        }
    }
    var pantryDialogOpen by remember(activity?.id) { mutableStateOf(false) }
    var orderDialogOpen by remember(activity?.id) { mutableStateOf(false) }
    var editingOrder by remember(activity?.id) { mutableStateOf<GroupBuyOrder?>(null) }
    var checkInTarget by remember(activity?.id) { mutableStateOf<GroupBuyOrder?>(null) }
    var importTarget by remember(activity?.id) { mutableStateOf<GroupBuyOrder?>(null) }
    var receiptTarget by remember(activity?.id) { mutableStateOf<GroupBuyOrder?>(null) }
    var previewImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var previewIndex by remember { mutableIntStateOf(0) }
    var moreMenuExpanded by remember(activity?.id) { mutableStateOf(false) }

    val pointNameById = remember(pickupPoints) {
        pickupPoints.associate { it.id to it.name }
    }

    val p = groupPaper()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var ordersY by remember(activity?.id) { mutableIntStateOf(0) }
    var confirmUndo by remember(activity?.id) { mutableStateOf(false) }
    var editingRule by remember(activity?.id) { mutableStateOf(false) }
    var sourcesOpen by remember(activity?.id) { mutableStateOf(false) }
    val joined = activity?.disposition == GroupBuyDisposition.JOINED
    val logMeal: () -> Unit = {
        if (activity != null) {
            onLogMeal(
                MealRecordDraft(
                    merchantId = activity.merchantId,
                    mealSlot = when (activity.mealSlot) {
                        CampusMealSlot.BREAKFAST -> MealSlot.BREAKFAST
                        CampusMealSlot.LUNCH -> MealSlot.LUNCH
                        CampusMealSlot.DINNER -> MealSlot.DINNER
                        null -> null
                    },
                    eatenAtEpochMillis = activity.pickupAtEpochMillis
                        ?: activity.cutoffAtEpochMillis,
                ),
            )
        }
    }
    if (activity != null && editingRule) {
        CutoffRuleSheet(activity, zoneId, { editingRule = false }) {
            onUpdateCutoff?.invoke(activity, it)
            editingRule = false
        }
    }
    if (activity != null && confirmUndo) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("撤销本地跟团记录？") },
            text = { Text("将清除本场的本地跟团、取餐点和速记，微信订单不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUndo = false
                    quickFollowFeedback = null
                    onUndoCampusJoin(activity.toCampusJoinUndoSnapshot().copy(
                        previousDisposition = GroupBuyDisposition.PENDING,
                        previousActualPickupPointId = null, previousPickupNote = null))
                }) { Text("确认撤销") }
            },
            dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("取消") } },
        )
    }
    if (sourcesOpen && activity != null) {
        val rules = merchants.firstOrNull { it.merchant.id == activity.merchantId }?.merchant?.bookingWindowRules.orEmpty()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { sourcesOpen = false },
            title = { Text("来源与开团规律") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(captureAudit?.title ?: watchSources.orEmpty().filter { it.merchantId == activity.merchantId }
                        .joinToString("、") { it.sourceName }.ifBlank { "暂无关联来源" })
                    Text(rules.joinToString("\n") { it.describeRule() }.ifBlank { "尚未设置开团规律" })
                }
            },
            confirmButton = { TextButton(onClick = { sourcesOpen = false; onOpenMerchantDetail() }) { Text("查看商家") } },
        )
    }
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = p.paper,
            bottomBar = {
                if (activity != null) {
                    val campus = activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
                    val expired = activity.isClosed || (activity.cutoffAtEpochMillis ?: Long.MAX_VALUE) <= nowEpochMillis ||
                        ActivityStageRules.derive(activity, nowEpochMillis, zoneId) in listOf(ActivityStage.CUTOFF, ActivityStage.ENDED)
                    Column(
                        Modifier.fillMaxWidth().background(p.paper).navigationBarsPadding(),
                    ) {
                        HorizontalDivider(color = p.line)
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                        when {
                            !campus -> PaperButton(onClick = {
                                if (orders.isEmpty()) {
                                    editingOrder = null
                                    orderDialogOpen = true
                                } else scope.launch { scroll.animateScrollTo(ordersY) }
                            }, modifier = Modifier.fillMaxWidth().testTag(if (orders.isEmpty()) "detail_bottom_add_order" else "detail_view_orders")) {
                                Text(if (orders.isEmpty()) "记跟团订单" else "查看跟团记录")
                            }
                            joined && activity.isClosed -> PaperButton(logMeal, Modifier.fillMaxWidth().testTag("activity_detail_log_meal")) {
                                Text("记一餐")
                            }
                            joined -> PaperButton(onCompleteCampus, Modifier.fillMaxWidth().testTag("activity_detail_complete")) {
                                Text("确认取餐")
                            }
                            else -> {
                                if (!expired) watchSources?.let {
                                    ActivityDetailEntry(
                            activity = activity,
                            channels = channels,
                            watchSources = it,
                            captureTitle = captureAudit?.title,
                            onLaunch = onLaunchChannel,
                            onOpenMerchantDetail = onOpenMerchantDetail,
                            onCopyMerchantName = onCopyMerchantName,
                            merchantContacts = merchantContacts,
                            onCopyText = onCopyText,
                        )
                                }
                                val join: () -> Unit = {
                                val singlePoint = if (activity.disposition != GroupBuyDisposition.JOINED) {
                                    singleConfirmedPickupPoint(activity, pickupPoints)
                                } else {
                                    null
                                }
                                if (singlePoint != null) {
                                    if (!quickJoining) {
                                        quickJoining = true
                                        val snapshot = activity.toCampusJoinUndoSnapshot()
                                        quickFollowSequence += 1L
                                        quickFollowFeedback = QuickFollowFeedback(
                                            snapshot = snapshot,
                                            pointName = singlePoint.name,
                                            merchantName = merchantName,
                                            sequence = quickFollowSequence,
                                        )
                                        onJoinCampus(singlePoint.id, null)
                                    }
                                } else {
                                    joinDialogOpen = true
                                }
                                }
                                val modifier = Modifier.fillMaxWidth().testTag("activity_detail_campus_join")
                                if (expired) PaperButton(join, modifier) { Text("我已下单，补记跟团") }
                                else OutlinedButton(
                                    onClick = join,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.5.dp, WarmPaperPalette.InkLight),
                                    modifier = modifier,
                                ) { Text("我已下单", fontWeight = FontWeight.Bold) }
                            }
                        }
                        }
                    }
                }
            },
            snackbarHost = {
                notices?.let { SnackbarHost(it) }
                quickFollowFeedback?.let { feedback ->
                    QuickFollowSnackbarBar(
                        feedback = feedback,
                        onEdit = {
                            quickFollowFeedback = null
                            joinDialogOpen = true
                        },
                        onUndo = {
                            quickFollowFeedback = null
                            quickJoining = false
                            onUndoCampusJoin(feedback.snapshot)
                        },
                        onDismiss = {
                            if (quickFollowFeedback?.sequence == feedback.sequence) {
                                quickFollowFeedback = null
                            }
                        },
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .navigationBarsPadding(),
                    )
                }
            },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = p.paper,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("activity_detail_back"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    title = {
                        Text(
                            text = "开团活动详情",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = p.ink,
                            modifier = Modifier.testTag("activity_detail_title"),
                        )
                    },
                    actions = {
                        if (activity != null) {
                            Box {
                                IconButton(
                                    onClick = { moreMenuExpanded = true },
                                    modifier = Modifier.testTag("activity_detail_more"),
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "更多")
                                }
                                DropdownMenu(
                                    expanded = moreMenuExpanded,
                                    onDismissRequest = { moreMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("来源与开团规律") },
                                        onClick = { moreMenuExpanded = false; sourcesOpen = true },
                                        modifier = Modifier.testTag("activity_detail_more_source_info"),
                                    )
                                    DropdownMenuItem(text = { Text("记一餐") },
                                        onClick = { moreMenuExpanded = false; logMeal() })
                                    if (activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
                                        DropdownMenuItem(text = { Text("记入囤货") },
                                            onClick = { moreMenuExpanded = false; pantryDialogOpen = true })
                                        if (joined) {
                                            DropdownMenuItem(text = { Text("修改取餐点 / 速记") },
                                                onClick = { moreMenuExpanded = false; joinDialogOpen = true })
                                            DropdownMenuItem(text = { Text("撤销本地跟团记录", color = p.hot) },
                                                onClick = { moreMenuExpanded = false; confirmUndo = true })
                                        }
                                    }
                                    shareAction()
                                    DropdownMenuItem(
                                        text = { Text("查看商家") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            onOpenMerchantDetail()
                                        },
                                        modifier = Modifier.testTag("activity_detail_more_merchant"),
                                    )
                                    onCopyMerchantName?.let { copy ->
                                        DropdownMenuItem(
                                            text = { Text("复制店名") },
                                            onClick = {
                                                moreMenuExpanded = false
                                                copy()
                                            },
                                            modifier = Modifier.testTag("activity_detail_more_copy_merchant"),
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("编辑活动") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            onEdit()
                                        },
                                        modifier = Modifier.testTag("activity_detail_more_edit"),
                                    )
                                }
                            }
                        }
                    },
                )
            },
        ) { innerPadding ->
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            } else if (activity == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "该开团活动已删除或不存在",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("activity_detail_missing"),
                    )
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("activity_detail_missing_back"),
                    ) {
                        Text("返回")
                    }
                }
            } else {
                val stage = ActivityStageRules.derive(activity, nowEpochMillis, zoneId)
                val isCampus = activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(scroll)
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (hasPendingHostedRerun) {
                        HostedRerunBar(onRetry = onRetryHosted)
                    }

                    if (stage == ActivityStage.PENDING_VERIFICATION) {
                        PendingVerificationBar(
                            waiting = ActivityStageRules.waitingForSupplement(activity),
                            onConfirmOk = onConfirmWithoutEditing,
                            onEditComplete = onEdit,
                        )
                    }

                    ReadOnlyActivityHeader(
                        activity = activity,
                        merchantName = merchantName,
                        stage = stage,
                        orders = orders,
                        pickupPoints = pickupPoints,
                        zoneId = zoneId,
                        onChangePoint = { joinDialogOpen = true },
                        onChangeRule = {
                            if (onUpdateCutoff != null && activity.mealSlot != null && activity.mealDateEpochDay != null)
                                editingRule = true else onOpenMerchantDetail()
                        },
                    )
                    captureAudit?.let { audit ->
                        if (!audit.bodyPreview.isNullOrBlank()) {
                            ActivityRawMessageSection(
                                body = audit.bodyPreview,
                                recordedAtEpochMillis = audit.createdAtEpochMillis,
                                zoneId = zoneId,
                            )
                        }
                    }
                    if (isCampus) {
                        CampusMealDetailBlock(
                            orders = orders,
                            pointNameById = pointNameById,
                            onCheckInLegacyOrder = { checkInTarget = it },
                            onDeleteLegacyOrder = onDeleteOrder,
                        )
                    } else {
                        Spacer(Modifier.onGloballyPositioned {
                            ordersY = it.positionInParent().y.toInt()
                        })
                        OnlineGroupBuyDetailBlock(
                            activity = activity,
                            merchantName = merchantName,
                            orders = orders,
                            importedOrderIds = importedOrderIds,
                            todayEpochDay = todayEpochDay.toLong(),
                            onOrderReceipt = onOrderReceipt,
                            onRequestReceipt = { receiptTarget = it },
                            showReceiptConfirm = orders.isEmpty() && ActivityStageRules.shouldShowReceiptConfirm(
                                activity,
                                nowEpochMillis,
                                zoneId,
                            ),
                            onConfirmReceipt = onConfirmReceipt,
                            onAddOrder = {
                                editingOrder = null
                                orderDialogOpen = true
                            },
                            onEditOrder = {
                                editingOrder = it
                                orderDialogOpen = true
                            },
                            onDeleteOrder = onDeleteOrder,
                            onCheckInOrder = { checkInTarget = it },
                            onImportOrder = { importTarget = it },
                            onPreviewPhoto = { paths, idx ->
                                previewImages = paths
                                previewIndex = idx
                            },
                        )
                    }

                    ActivityChangeTimelineSection(
                        activity = activity,
                        changes = changes,
                        pointNameById = pointNameById,
                        zoneId = zoneId,
                    )
                    DeliveryTimelineSection(
                        activity = activity,
                        deliveryEvents = deliveryEvents,
                        pointNameById = pointNameById,
                        zoneId = zoneId,
                    )
                }
            }
        }

        if (previewImages.isNotEmpty()) {
            MealPhotoPreviewDialog(
                paths = previewImages,
                initialIndex = previewIndex,
                onDismiss = { previewImages = emptyList() },
            )
        }
    }

    if (joinDialogOpen && activity != null) {
        CampusJoinPickupSheet(
            activity = activity,
            points = pickupPoints,
            rememberedPointId = rememberedPickupPointId,
            onDismiss = { joinDialogOpen = false },
            onConfirm = { pointId, note ->
                joinDialogOpen = false
                onJoinCampus(pointId, note)
            },
        )
    }

    if (pantryDialogOpen && activity != null) {
        PantryEditorDialog(
            existing = null,
            merchants = merchants,
            todayEpochDay = todayEpochDay,
            initialMerchantId = activity.merchantId,
            onQuickCreateMerchant = onQuickCreateMerchant,
            onDismiss = { pantryDialogOpen = false },
            onSave = { draft ->
                pantryDialogOpen = false
                onSavePantryDraft(draft)
            },
        )
    }

    if (orderDialogOpen && activity != null && activity.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY) {
        GroupBuyOrderEditorDialog(
            activityId = activity.id,
            existing = editingOrder,
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            defaultDestinationProvince = defaultDestinationProvince,
            photoPort = orderPhotoPort,
            recognition = orderRecognition,
            aiConfigured = orderAiConfigured,
            visionDecision = visionDecision,
            onOpenAiSettings = onOpenAiSettings,
            onDismissVisionEntry = onDismissVisionEntry,
            onDismiss = {
                orderDialogOpen = false
                editingOrder = null
            },
            onSave = { draft ->
                orderDialogOpen = false
                editingOrder = null
                onSaveOrder(draft)
            },
            onDelete = { order ->
                orderDialogOpen = false
                editingOrder = null
                onDeleteOrder(order)
            },
        )
    }

    checkInTarget?.let { order ->
        val current = activity ?: return@let
        OrderCheckInDialog(
            order = order,
            onDismiss = { checkInTarget = null },
            onConfirm = { name, price, _ ->
                checkInTarget = null
                onLogMeal(
                    MealRecordDraft(
                        merchantId = current.merchantId,
                        itemNames = listOf(name),
                        paidPriceCents = price,
                    ),
                )
            },
        )
    }

    importTarget?.let { order ->
        val current = activity ?: return@let
        val existingItems by produceState<List<PantryItem>>(emptyList(), order.id) {
            value = lookupExistingItems(order.id)
        }
        OrderPantryImportDialog(
            order = order,
            merchantId = current.merchantId,
            merchantName = merchantName,
            todayEpochDay = todayEpochDay,
            alreadyImported = order.id in importedOrderIds,
            existingItems = existingItems,
            onDismiss = { importTarget = null },
            onConfirm = { drafts ->
                onImportOrder(order, drafts)
            },
        )
    }

    receiptTarget?.let { order ->
        val existingItems by produceState<List<PantryItem>>(emptyList(), order.id) {
            value = lookupExistingItems(order.id)
        }
        val stockedByName = existingItems
            .filter { it.sourceOrderId == order.id }
            .groupBy { it.itemName.trim() }
            .mapValues { (_, linked) -> linked.sumOf { it.quantity } }
        OrderReceiptDialog(
            order = order,
            stockedByName = stockedByName,
            onDismiss = { receiptTarget = null },
            onConfirm = { quantities ->
                receiptTarget = null
                onRecordReceipt(order, quantities)
            },
        )
    }
}

@Composable
private fun HostedRerunBar(onRetry: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_detail_hosted_rerun_bar"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "AI 未完成识别，已使用本地规则",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier.testTag("activity_detail_retry_hosted"),
            ) {
                Text("重试 AI 解析")
            }
        }
    }
}

@Composable
private fun PendingVerificationBar(
    waiting: Boolean,
    onConfirmOk: () -> Unit,
    onEditComplete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_detail_pending_bar"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (waiting) "等待群里补充开订或截单时间。已有准确信息也可以手动补全。"
                else "该活动处于待核实阶段：可直接确认时间与内容无误，或前往编辑补全。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onConfirmOk,
                    modifier = Modifier.testTag("activity_detail_confirm_ok"),
                ) {
                    Text("确认无误")
                }
                OutlinedButton(
                    onClick = onEditComplete,
                    modifier = Modifier.testTag("activity_detail_edit_complete"),
                ) {
                    Text("编辑补全")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadOnlyActivityHeader(
    activity: GroupBuyActivity,
    merchantName: String,
    stage: ActivityStage,
    orders: List<GroupBuyOrder>,
    pickupPoints: List<PickupPoint>,
    zoneId: ZoneId,
    onChangePoint: () -> Unit,
    onChangeRule: () -> Unit,
) {
    val p = groupPaper()
    val campus = activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
    val joined = campus && activity.disposition == GroupBuyDisposition.JOINED
    val points = pickupPoints.associate { it.id to it.name }
    val offered = activity.offeredPickupPointIds.mapNotNull { points[it] }.joinToString("、")
        .ifBlank { activity.pickupPointRaw ?: "待确认" }
    val cutoff = activity.cutoffAtEpochMillis?.let { compactTimeText(it, zoneId) }
        ?: GroupBuyTimes.cutoffMissingLabel(activity.bookingState)
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.card).border(1.dp, p.line, shape)
        .testTag("activity_detail_header")) {
        Row(Modifier.fillMaxWidth().background(if (joined) p.mint else p.yellow).drawBehind {
            var x = 0f
            while (x < size.width) {
                drawLine(p.muted.copy(alpha = .19f), androidx.compose.ui.geometry.Offset(x, 0f),
                    androidx.compose.ui.geometry.Offset(x - 4.dp.toPx(), 7.dp.toPx()), 2.dp.toPx())
                x += 9.dp.toPx()
            }
        }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val meta = listOfNotNull(
                    if (campus) activity.mealSessionLabel(zoneId) else "线上团购",
                    if (joined) (if (activity.isClosed) "已取餐" else "已跟团") else stage.displayName,
                ).joinToString(" · ")
                Text(meta, color = p.muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(merchantName, color = p.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            }
            ActivityFoodArt(activity, orders, Modifier.size(72.dp))
        }
        PaperDivider(true)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (joined) Icons.Default.LocationOn else Icons.Default.Schedule,
                contentDescription = null,
                tint = p.ink,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (joined) "我的取餐点" else if (activity.cutoffIsEstimated) "按规律截单" else "截单",
                color = p.ink,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (joined) points[activity.actualPickupPointId] ?: "未选择" else cutoff,
                color = if (joined) p.green else p.hot,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).testTag(if (joined) "activity_detail_actual_point" else "activity_detail_cutoff"),
            )
        }
        PaperDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (joined) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (activity.cutoffIsEstimated) "按规律截单" else "截单", color = p.muted, fontSize = 13.sp)
                    Text(cutoff, Modifier.weight(1f), textAlign = TextAlign.End, color = p.hot, fontWeight = FontWeight.Bold)
                }
            }
            if (activity.summary.isNotBlank()) Text(activity.summary, color = p.ink)
            activity.openAtEpochMillis?.let {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("开订", color = p.muted, fontSize = 13.sp)
                    Text(GroupBuyTimes.instantText(it, zoneId), Modifier.weight(1f), textAlign = TextAlign.End, color = p.ink, fontWeight = FontWeight.Medium)
                }
            }
            activity.pickupAtEpochMillis?.let {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (campus) "取餐" else "派送", color = p.muted, fontSize = 13.sp)
                    Text(GroupBuyTimes.instantText(it, zoneId), Modifier.weight(1f), textAlign = TextAlign.End, color = p.ink, fontWeight = FontWeight.Medium)
                }
            }
            if (campus) {
                if (!joined) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("取餐点", color = p.muted, fontSize = 13.sp)
                        Text(offered, Modifier.weight(1f).padding(start = 12.dp), textAlign = TextAlign.End, color = p.ink, fontWeight = FontWeight.Bold)
                    }
                }
                if (joined && !activity.pickupNote.isNullOrBlank())
                    Text(activity.pickupNote.orEmpty(), Modifier.testTag("activity_detail_pickup_note"), color = p.ink)
                PaperDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text("餐段依据", color = p.muted, fontSize = 13.sp)
                    Text(
                        "${activity.timeSource.displayName} · ${activity.mealSlot?.displayName ?: "待核实"}",
                        Modifier.weight(1f).padding(start = 12.dp).testTag("activity_detail_time_source"),
                        textAlign = TextAlign.End,
                        color = p.ink,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (activity.cutoffIsEstimated) TextButton(onClick = onChangeRule) { Text("修改商家截单规律", color = p.green) }
                else if (joined) TextButton(onClick = onChangePoint, modifier = Modifier.testTag("activity_detail_campus_join")) {
                    Text("修改取餐点 / 速记", color = p.green)
                }
            } else {
                activity.deliveryStartEpochMillis?.let { Text("配送开始    ${GroupBuyTimes.instantText(it, zoneId)}") }
                activity.deliveryEndEpochMillis?.let { Text("配送结束    ${GroupBuyTimes.instantText(it, zoneId)}") }
            }
            if (activity.tags.isNotEmpty()) Text(activity.tags.joinToString(" · "), color = p.muted)
        }
    }
}

@Composable
private fun ActivityRawMessageSection(
    body: String,
    recordedAtEpochMillis: Long,
    zoneId: ZoneId,
) {
    val canExpand = body.length > 56 || body.contains('\n')
    var expanded by remember(body) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_detail_raw_message"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "群消息摘录 · ${GroupBuyTimes.instantText(recordedAtEpochMillis, zoneId)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (canExpand) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("activity_detail_raw_toggle"),
                    ) {
                        Text(if (expanded) "收起原文" else "展开原文")
                    }
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded || !canExpand) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityChangeTimelineSection(
    activity: GroupBuyActivity,
    changes: List<ActivityChangeEvent>,
    pointNameById: Map<String, String>,
    zoneId: ZoneId,
) {
    if (changes.isEmpty()) return
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_detail_changes"),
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
                Text(
                    text = "本场变动",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "最近更新 ${GroupBuyTimes.instantText(activity.updatedAtEpochMillis, zoneId)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("activity_detail_last_updated"),
                )
            }
            changes.forEachIndexed { index, change ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_detail_change_$index"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = change.kind.displayName,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    )
                    val pointLabel = change.pointId?.let { pointNameById[it] }
                    val detail = listOfNotNull(change.detail, pointLabel)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    Text(
                        text = if (detail.isNotBlank()) detail else change.kind.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = GroupBuyTimes.instantText(change.recordedAtEpochMillis, zoneId),
                        style = MaterialTheme.typography.bodySmall.tabularNumerals(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 配送进展时间线（B30）：按本机收到的配送证据展示出发 / 将到 / 已到与最近更新时刻；
 * 纯图片、歧义与未匹配条目原样保留，不猜图内地点，也不据此标记取餐完成。
 */
@Composable
private fun DeliveryTimelineSection(
    activity: GroupBuyActivity,
    deliveryEvents: List<DeliveryEvent>,
    pointNameById: Map<String, String>,
    zoneId: ZoneId,
) {
    if (deliveryEvents.isEmpty()) return
    val pattern = remember(deliveryEvents, activity.actualPickupPointId) {
        DeliveryPatternAnalyzer.summarize(
            events = deliveryEvents,
            chosenPointId = activity.actualPickupPointId,
        )
    }
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_detail_delivery"),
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
                Text(
                    text = "配送进展",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "最近更新 ${GroupBuyTimes.instantText(activity.updatedAtEpochMillis, zoneId)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 第一层：本次消息（逐事件证据）——以本机收到的明确配送消息为准。
            Text(
                text = "本次消息",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("activity_detail_delivery_evidence_label"),
            )
            deliveryEvents.forEachIndexed { index, event ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_detail_delivery_$index"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = event.stage.displayName,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    )
                    val pointLabel = event.pointId?.let { pointNameById[it] }
                    val evidenceLabel = event.evidenceKind.displayName
                    val meta = listOfNotNull(
                        evidenceLabel.takeIf { event.evidenceKind != DeliveryEvidenceKind.TEXT },
                        pointLabel,
                        event.detail,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(
                        text = meta.ifBlank { event.stage.displayName },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = GroupBuyTimes.instantText(event.recordedAtEpochMillis, zoneId),
                        style = MaterialTheme.typography.bodySmall.tabularNumerals(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 第二层：通常规律（仅供参考）——历史归纳，不作本次送达依据；
            // 样本不足时不出路线 / 间隔，避免编造位置或精确倒计时。
            if (pattern.sufficientSample) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_detail_delivery_pattern"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "通常规律 · 仅供参考",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val routeText = pattern.commonPointIds
                        .mapNotNull { pointNameById[it] }
                        .joinToString(" → ")
                    if (routeText.isNotBlank()) {
                        Text(
                            text = "常见路线：$routeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    pattern.typicalIntervalMillis?.let { intervalMillis ->
                        val minutes = (intervalMillis / 60_000L).toInt()
                        Text(
                            text = "历史间隔约 $minutes 分钟",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (pattern.cautionNote != null) {
                Text(
                    text = pattern.cautionNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("activity_detail_delivery_pattern_note"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CampusMealDetailBlock(
    orders: List<GroupBuyOrder>,
    pointNameById: Map<String, String>,
    onCheckInLegacyOrder: (GroupBuyOrder) -> Unit,
    onDeleteLegacyOrder: (GroupBuyOrder) -> Unit,
) {
    if (orders.isNotEmpty()) {
        JinchiCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "历史跟团订单（${orders.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                orders.forEachIndexed { index, order ->
                    if (index > 0) HorizontalDivider()
                    val itemText = if (order.items.isNotEmpty()) {
                        order.items.joinToString("、") { "${it.name}×${it.quantity}" } +
                            " · 实付 ${Money.formatYuan(order.effectiveTotalCents)}"
                    } else {
                        "实付 ${Money.formatYuan(order.effectiveTotalCents)}"
                    }
                    Text(
                        text = itemText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("detail_legacy_order_summary_$index"),
                    )
                    order.pickupPointId?.let { pointNameById[it] }?.let { name ->
                        Text(
                            text = "取餐点：$name",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { onCheckInLegacyOrder(order) },
                            modifier = Modifier.testTag("detail_checkin_order_$index"),
                        ) {
                            Text("去打卡")
                        }
                        TextButton(
                            onClick = { onDeleteLegacyOrder(order) },
                            modifier = Modifier.testTag("detail_delete_order_$index"),
                        ) {
                            Text("删除订单", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnlineGroupBuyDetailBlock(
    activity: GroupBuyActivity,
    merchantName: String,
    orders: List<GroupBuyOrder>,
    importedOrderIds: Set<String>,
    todayEpochDay: Long,
    onOrderReceipt: (GroupBuyOrder, Boolean, Boolean) -> Unit,
    onRequestReceipt: (GroupBuyOrder) -> Unit,
    showReceiptConfirm: Boolean,
    onConfirmReceipt: () -> Unit,
    onAddOrder: () -> Unit,
    onEditOrder: (GroupBuyOrder) -> Unit,
    onDeleteOrder: (GroupBuyOrder) -> Unit,
    onCheckInOrder: (GroupBuyOrder) -> Unit,
    onImportOrder: (GroupBuyOrder) -> Unit,
    onPreviewPhoto: (List<String>, Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "跟团订单（${orders.size}）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showReceiptConfirm) {
                FilledTonalButton(
                    onClick = onConfirmReceipt,
                    modifier = Modifier.testTag("detail_confirm_receipt"),
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("已收到货")
                }
            }
            if (orders.isNotEmpty()) Button(
                onClick = onAddOrder,
                modifier = Modifier.testTag("detail_add_order"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (orders.isEmpty()) "记跟团订单" else "再记一单")
            }
        }
    }

    if (orders.isEmpty()) {
        JinchiCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "暂无跟团订单，点下方记跟团订单可记录商品明细、订单截图或预计收货日。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    } else {
        orders.forEachIndexed { orderIndex, order ->
            JinchiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_order_card_$orderIndex"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (order.orderImagePaths.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            order.orderImagePaths.forEachIndexed { photoIdx, path ->
                                MealPhotoThumbnail(
                                    path = path,
                                    index = photoIdx,
                                    tagPrefix = "detail_order_${orderIndex}_photo",
                                    onClick = { onPreviewPhoto(order.orderImagePaths, photoIdx) },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = merchantName.ifBlank { activity.summary },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OrderStatusPill(order, importedOrderIds, todayEpochDay, orderIndex)
                    }

                    if (order.items.isNotEmpty()) {
                        val allItems = order.items
                        var expanded by remember(order.id) { mutableStateOf(false) }
                        val visibleItems = if (expanded || allItems.size <= 3) allItems else allItems.take(3)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            visibleItems.forEach { item ->
                                val ordered = item.quantity.coerceAtLeast(1)
                                val received = item.receivedQuantity.coerceIn(0, ordered)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = buildString {
                                            append("${item.name} ×$ordered")
                                            if (received > 0) append(" · 已收 $received")
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = Money.formatYuan(item.subtotalCents),
                                        style = MaterialTheme.typography.bodyMedium.tabularNumerals(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (allItems.size > 3) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                modifier = Modifier.testTag("detail_order_expand_$orderIndex"),
                            ) {
                                Text(if (expanded) "收起" else "查看全部商品 ›")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = buildString {
                                append("实付 ${Money.formatYuan(order.effectiveTotalCents)}")
                                if (order.totalManuallyOverridden) append("（手改）")
                            },
                            style = MaterialTheme.typography.titleSmall.tabularNumerals(),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${order.itemCount} 件",
                            style = MaterialTheme.typography.titleSmall.tabularNumerals(),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    val pending = order.awaitsReceipt(importedOrderIds)
                    val awaitingImport = order.awaitingPantryImport(importedOrderIds)
                    var undo by remember(order.id) { mutableStateOf(false) }
                    val isImported = order.id in importedOrderIds
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (pending) {
                            Button(
                                onClick = { onRequestReceipt(order) },
                                modifier = Modifier.testTag("detail_order_receipt_$orderIndex"),
                            ) { Text("记收货") }
                        } else {
                            TextButton(
                                onClick = {
                                    if (isImported) undo = true
                                    else onOrderReceipt(order, false, false)
                                },
                                modifier = Modifier.testTag("detail_order_receipt_$orderIndex"),
                            ) { Text("已收货 · 撤销") }
                            if (order.partiallyReceived) {
                                TextButton(onClick = { onRequestReceipt(order) }) { Text("补收货") }
                            }
                        }
                        if (awaitingImport) {
                            Button(
                                onClick = { if (!isImported) onImportOrder(order) },
                                enabled = !isImported,
                                modifier = Modifier.testTag("detail_import_order_$orderIndex"),
                            ) {
                                Text(if (isImported) "已入库" else "一键入库")
                            }
                        } else {
                            TextButton(
                                onClick = { if (!isImported) onImportOrder(order) },
                                enabled = !isImported,
                                modifier = Modifier.testTag("detail_import_order_$orderIndex"),
                            ) {
                                Text(if (isImported) "已入库" else "一键入库")
                            }
                        }
                    }
                    if (undo) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { undo = false },
                            title = { Text("撤销这笔订单的收货？") },
                            text = { Text("保留库存会保留订单关联。有消费记录的库存不能直接删除。") },
                            confirmButton = {
                                TextButton(onClick = { undo = false; onOrderReceipt(order, false, false) }) {
                                    Text("撤销并保留库存")
                                }
                            },
                            dismissButton = {
                                Row {
                                    TextButton(onClick = { undo = false }) { Text("取消") }
                                    TextButton(onClick = { undo = false; onOrderReceipt(order, false, true) }) {
                                        Text("同时撤销入库")
                                    }
                                }
                            },
                        )
                    }
                    val metaParts = buildList {
                        add(
                            order.shipDateEpochDay?.let {
                                LocalDate.ofEpochDay(it).format(DETAIL_MD_FORMATTER) + " 发货"
                            } ?: "未填发货日期",
                        )
                        order.courier?.let { add(it.displayName) }
                        order.origin?.takeIf { it.isNotBlank() }?.let { add("发货地：$it") }
                        order.etaStartEpochDay?.let { start ->
                            val end = order.etaEndEpochDay
                            val rangeText = LocalDate.ofEpochDay(start).format(DETAIL_MD_FORMATTER) +
                                (end?.takeIf { it != start }?.let {
                                    "–" + LocalDate.ofEpochDay(it).format(DETAIL_MD_FORMATTER)
                                } ?: "")
                            add("预计 $rangeText 收货" + if (order.etaManuallyOverridden) "（手填）" else "")
                        }
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    StatusPill(
                        text = if (order.calendarEventId != null) {
                            "已同步日历"
                        } else {
                            "未同步日历"
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    order.notes?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = "备注：$note",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = { onEditOrder(order) },
                            modifier = Modifier.testTag("detail_edit_order_$orderIndex"),
                        ) {
                            Text("编辑")
                        }
                        TextButton(
                            onClick = { onDeleteOrder(order) },
                            modifier = Modifier.testTag("detail_delete_order_$orderIndex"),
                        ) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(
                            onClick = { onCheckInOrder(order) },
                            modifier = Modifier.testTag("detail_checkin_order_$orderIndex"),
                        ) {
                            Text("去打卡")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderStatusPill(
    order: GroupBuyOrder,
    importedOrderIds: Set<String>,
    todayEpochDay: Long,
    orderIndex: Int,
) {
    val state = order.fulfillmentState(importedOrderIds, todayEpochDay)
    val isImported = state == OrderFulfillmentState.IMPORTED
    val (text, container, content) = when (state) {
        OrderFulfillmentState.IMPORTED -> Triple(
            "已入库",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        OrderFulfillmentState.AWAITING_IMPORT -> Triple(
            if (order.partiallyReceived) "部分收货 · 待入库" else "已收货 · 待入库",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        OrderFulfillmentState.IN_TRANSIT -> Triple(
            "运输中",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OrderFulfillmentState.PENDING_SHIPMENT -> Triple(
            "待发货",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    StatusPill(
        text = text,
        containerColor = container,
        contentColor = content,
        modifier = if (isImported) Modifier.testTag("detail_order_imported_badge_$orderIndex") else Modifier,
    )
}
