package com.campuseats.ui.groupbuy

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import com.campuseats.capture.ContextHint
import com.campuseats.capture.IrregularSourceUpgradeEvaluator
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionDecision
import com.campuseats.parser.L2AssistOutcome
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.LeadSlotSelection
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealTargetWindow
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.campuseats.storage.resolveChannelEntry
import com.campuseats.storage.toLeadSlot
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.capture.SmartCaptureHostState
import com.campuseats.ui.home.HomeMeal
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.campuseats.ui.pantry.PantryTrackedHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class GroupBuyHomeSlots(
    val groupQuickCapture: @Composable () -> Unit,
    val groupActivityContent: @Composable (List<MerchantProfile>, ActivityListSegment, GroupBuyActivityMode?) -> Unit,
    val groupBottomOverlay: @Composable () -> Unit = {},
)

// Keep draft results and subscriptions alive across tab and destination changes.
@Composable
internal fun rememberGroupBuyHomeSlots(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    guide: ChannelGuideCoordinator,
    preferences: UserPreferences,
    visionDecision: VisionDecision?,
    merchantNames: Map<String, String>,
    todayEpochDay: Int,
    pantryTracked: PantryTrackedHost,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    calendar: CalendarCoordinator,
    groupBuyActivities: List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    recentMerchantIds: List<String>,
    stageTime: Long,
    auditLogs: List<CaptureAuditLog>,
    watchSources: List<WatchSource>,
    upgrades: SourceUpgrades,
    pickupPoints: List<PickupPoint>,
    pickupMemory: (GroupBuyActivity) -> ActivityPickupMemory?,
    rememberedPickupPointId: (String?) -> String?,
    deleteActivity: suspend (GroupBuyActivity, () -> Unit) -> Unit,
    mealPrefillState: MutableState<MealRecordDraft?>,
    captureHost: SmartCaptureHostState,
    /** B18：日历视图「为这顿」回写翻牌目标；浏览不触发。 */
    onPickCampusMeal: (HomeMeal) -> Unit = {},
): GroupBuyHomeSlots {
    val pendingLeads by remember {
        container.captureLeadRepository.observePendingLeads()
    }.collectAsState(initial = emptyList())
    val unboundDiscardCounts by remember {
        container.preferencesRepository.observeUnboundGroupDiscardCounts()
    }.collectAsState(initial = emptyMap())
    val persistedMealTarget by remember(container) {
        container.preferencesRepository.observeMealTarget()
    }.collectAsState(initial = null)
    val resolvedMealTarget = MealTargetWindow.resolve(
        stored = persistedMealTarget,
        usualSlots = preferences.mealPlanning.usualMealSlots,
        today = todayEpochDay.toLong(),
    )
    val targetDay = resolvedMealTarget.epochDay
    val targetSlot = resolvedMealTarget.slot
    val mealAlternatives by remember(container) {
        container.preferencesRepository.observeMealAlternatives()
    }.collectAsState(initial = emptyList())
    val dismissedMealActivities by remember(container) {
        container.preferencesRepository.observeDismissedMealActivities()
    }.collectAsState(initial = emptyList())
    val alternativeActivityIds = remember(mealAlternatives, groupBuyActivities, targetDay, targetSlot) {
        val savedTargets = mealAlternatives.mapNotNull { alt ->
            alt.activityId?.let { Triple(alt.day, alt.slot, it) }
        }.toSet()
        groupBuyActivities
            .filter { activity ->
                val (altDay, altSlot) = com.campuseats.ui.eat.resolveActivityAlternativeTarget(
                    activity, targetDay, targetSlot,
                )
                Triple(altDay, altSlot, activity.id) in savedTargets
            }
            .map { it.id }
            .toSet()
    }
    val dismissedActivityIds = remember(dismissedMealActivities, targetDay, targetSlot) {
        dismissedMealActivities
            .filter { it.day == targetDay && it.slot == targetSlot }
            .map { it.activityId }
            .toSet()
    }
    val listenerConnected by container.notificationListenerConnectionController.connectionState.collectAsState()
    val quickFollowBarSlot = remember { QuickFollowBarSlot() }
    val externalReturn = LocalExternalReturnConfirm.current

    val groupImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            // 开团 Tab 快捷识图：先验「开团活动」，底层统一走智能捕获路由。
            captureHost.runCaptureImage(uri.toString(), ContextHint.GROUP_BUY)
        }
    }

    var leadL2Outcomes by remember { mutableStateOf<Map<String, L2AssistOutcome>>(emptyMap()) }
    var leadL2Errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var leadL2NeedsConfig by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun requestLeadL2(lead: CaptureLead) {
        val rawText = lead.rawText
        if (rawText.isNullOrBlank()) return
        scope.launch {
            val config = container.l2AssistedParseService.currentConfig()
            if (!config.isConfigured) {
                leadL2NeedsConfig = leadL2NeedsConfig + lead.id
                showMessage("尚未配置 AI 辅助解析端点，请先前往设置")
                return@launch
            }
            val result = container.l2AssistedParseService.assist(rawText)
            result.onSuccess { outcome ->
                leadL2Outcomes = leadL2Outcomes + (lead.id to outcome)
                leadL2Errors = leadL2Errors - lead.id
                leadL2NeedsConfig = leadL2NeedsConfig - lead.id
            }.onFailure {
                leadL2Errors = leadL2Errors + (lead.id to (it.message ?: "AI 辅助解析失败"))
            }
        }
    }

    // 捕获日志的 leadId → 来源名（群 / 客服 / 小程序），供线索卡片一键屏蔽来源。
    val leadSourceNames = remember(auditLogs) {
        auditLogs
            .sortedBy { it.createdAtEpochMillis }
            .mapNotNull { log ->
                val source = log.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                log.leadId?.let { it to source }
            }
            .toMap()
    }

    return GroupBuyHomeSlots(
        groupQuickCapture = {
            GroupQuickCaptureBar(
                onCreateActivity = { navController.navigate(AppRoutes.newGroupActivity()) },
                leadCount = pendingLeads.size,
                onPickScreenshot = {
                    groupImagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
            )
        },
        groupActivityContent = { merchants, initialSegment, initialMode ->
            GroupBuysAndLeadsSection(
                activities = groupBuyActivities,
                leads = pendingLeads,
                merchants = merchants,
                zoneId = container.clock.zoneId(),
                nowEpochMillis = stageTime,
                initialSegment = initialSegment,
                initialMode = initialMode,
                leadConfig = GroupBuyLeadSectionConfig(
                    onQuickCreateMerchant = quickCreateMerchant,
                    recentMerchantIds = recentMerchantIds,
                    onConvertLead = { lead, merchantIdOverride, selections, summary, bindAsSource, rememberAlias ->
                        scope.launch {
                            runCatching {
                                val targetId = merchantIdOverride ?: lead.merchantId
                                    ?: error("请先为这条线索指定商家")
                                // 别名只在用户显式勾选后写入；绑定来源不会自动覆盖既有别名。
                                if (rememberAlias) {
                                    lead.candidateMerchantName?.let {
                                        container.groupBuyCaptureService.rememberAlias(targetId, it)
                                    }
                                }
                                // 单条转换不能丢掉 AI 识别结果：未勾选题次时，回退采用 AI 草稿场次。
                                val l2Draft = leadL2Outcomes[lead.id]?.draft
                                val effectiveSelections = selections.ifEmpty {
                                    l2Draft?.slots?.map {
                                        LeadSlotSelection(it.toLeadSlot(), timeSource = TimeSource.AI)
                                    } ?: emptyList()
                                }
                                val conversion = if (effectiveSelections.isEmpty()) {
                                    container.captureLeadRepository.convertSingleDetailed(lead.id, targetId)
                                } else {
                                    container.captureLeadRepository.convertDetailed(lead.id, targetId, effectiveSelections, summary)
                                }
                                // 仓储会把补全后的时间锁定为 MANUAL，按勾选场次保留补全前的来源。
                                if (bindAsSource) {
                                    val sourceName = leadSourceNames[lead.id]?.takeIf { it.isNotBlank() }
                                    if (!sourceName.isNullOrBlank()) {
                                        container.watchSourceRepository.save(
                                            merchantId = targetId,
                                            sourceName = sourceName,
                                            sourceType = WatchSourceType.GROUP_CHAT,
                                        )
                                    }
                                }
                                // 学习是旁路：放在绑定来源之后，避免慢请求拖住配置生效。
                                recordLeadConversionLearning(container, lead, conversion.activities, effectiveSelections)
                                conversion
                            }
                                .onSuccess { conversion ->
                                    container.groupBuyReminderScheduler.rescheduleAll()
                                    showMessage(
                                        when {
                                            conversion.createdCount == 0 -> "已匹配已有活动，未新增"
                                            conversion.matchedExistingCount > 0 ->
                                                "已生成 ${conversion.createdCount} 场，匹配 ${conversion.matchedExistingCount} 场已有活动"
                                            else -> "已生成开团活动"
                                        }
                                    )
                                }
                                .onFailure { showMessage(it.message ?: "转化失败") }
                        }
                    },
                    onRebindLead = { lead, merchantId, bindAsSource, rememberAlias ->
                        scope.launch {
                            runCatching {
                                if (rememberAlias) {
                                    lead.candidateMerchantName?.let {
                                        container.groupBuyCaptureService.rememberAlias(merchantId, it)
                                    }
                                }
                                container.captureLeadRepository.rebindMerchant(lead.id, merchantId)
                                if (bindAsSource) {
                                    val sourceName = leadSourceNames[lead.id]?.takeIf { it.isNotBlank() }
                                    if (!sourceName.isNullOrBlank()) {
                                        container.watchSourceRepository.save(
                                            merchantId = merchantId,
                                            sourceName = sourceName,
                                            sourceType = WatchSourceType.GROUP_CHAT,
                                        )
                                    }
                                }
                            }
                                .onSuccess { showMessage("已改绑商家，未生成开团活动") }
                                .onFailure { showMessage(it.message ?: "改绑失败") }
                        }
                    },
                    onConfirmStopClosure = { lead, activity ->
                        scope.launch {
                            runCatching {
                                container.captureLeadRepository.confirmStopClosure(lead.id, activity.id)
                            }.onSuccess { closed ->
                                if (closed != null) {
                                    container.groupBuyReminderScheduler.onActivityDismissed(activity.id)
                                    showMessage("已停接所选场次")
                                } else {
                                    showMessage("所选场次不可停接")
                                }
                            }.onFailure { showMessage(it.message ?: "停接失败") }
                        }
                    },
                    onDiscardLead = { lead ->
                        scope.launch {
                            container.captureLeadRepository.discard(lead.id)
                            leadSourceNames[lead.id]?.takeIf { it.isNotBlank() }?.let { source ->
                                container.preferencesRepository.recordUnboundGroupDiscard(source)
                            }
                            showMessage("已丢弃该线索")
                        }
                    },
                    onDiscardLeads = { leadIds ->
                        scope.launch {
                            runCatching {
                                container.captureLeadRepository.discardMany(leadIds)
                            }.onSuccess { discarded ->
                                showMessage("已丢弃 ${discarded.size} 条线索")
                            }.onFailure { showMessage(it.message ?: "批量丢弃失败") }
                        }
                    },
                    onAssistLead = { lead -> requestLeadL2(lead) },
                    leadL2Outcomes = leadL2Outcomes,
                    leadL2Errors = leadL2Errors,
                    leadL2NeedsConfig = leadL2NeedsConfig,
                    onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                    leadSourceNames = leadSourceNames,
                    onIgnoreSource = { source ->
                        scope.launch {
                            container.preferencesRepository.addIgnoredSource(source)
                            showMessage("已忽略“$source”，后续不再捕获")
                        }
                    },
                    discardCountsBySource = unboundDiscardCounts,
                    onMuteGroup = { source ->
                        scope.launch {
                            container.preferencesRepository.addMutedUnboundGroup(source)
                            pendingLeads.filter {
                                leadSourceNames[it.id]?.let { name ->
                                    com.campuseats.storage.BoundSourceMatcher.normalizeName(name)
                                } == com.campuseats.storage.BoundSourceMatcher.normalizeName(source)
                            }.forEach { container.captureLeadRepository.discard(it.id) }
                            showMessage("已屏蔽“$source”，后续不再捕获")
                        }
                    },
                    onOpenKeywordLexicon = { navController.navigate(AppRoutes.SETTINGS_KEYWORDS) },
                ),
                activityActions = GroupBuyActivityActions(
                    onOpenActivity = { activity ->
                        navController.navigate(AppRoutes.groupActivityDetail(activity.id))
                    },
                    onCreateActivity = { navController.navigate(AppRoutes.newGroupActivity()) },
                    onSetDisposition = { activity, disposition ->
                        scope.launch {
                            container.groupBuyRepository.setDisposition(activity.id, disposition)
                            container.groupBuyReminderScheduler.onActivitySaved(activity.id)
                            showMessage("已切换为${disposition.displayName}")
                        }
                    },
                    onConfirmReceipt = { activity ->
                        scope.launch {
                            runCatching {
                                container.groupBuyRepository.confirmReceipt(activity.id)
                            }.onSuccess {
                                container.groupBuyReminderScheduler.onActivityDismissed(activity.id)
                                showMessage("已记录收货，本场结束")
                            }.onFailure { showMessage(it.message ?: "收货记录失败") }
                        }
                    },
                    onCompleteCampus = { activity ->
                        scope.launch {
                            runCatching {
                                container.groupBuyRepository.completeCampusActivity(activity.id)
                            }.onSuccess {
                                container.groupBuyReminderScheduler.onActivityDismissed(activity.id)
                                showMessage("已取餐，本场结束")
                            }.onFailure { showMessage(it.message ?: "取餐记录失败") }
                        }
                    },
                    onDeleteActivity = { activity ->
                        scope.launch { deleteActivity(activity) {} }
                    },
                    onFollow = { activity, followed ->
                        scope.launch {
                            container.groupBuyRepository.setFollowed(activity.id, followed)
                            container.groupBuyReminderScheduler.onActivitySaved(activity.id)
                            showMessage(if (followed) "已关注预告" else "已取消关注")
                        }
                    },
                    onSetReminder = { activity, leadMinutes, reminderAt ->
                        scope.launch {
                            container.groupBuyRepository.setReminder(activity.id, leadMinutes, reminderAt)
                            container.groupBuyReminderScheduler.onActivitySaved(activity.id)
                        }
                    },
                    onLaunchChannel = { activity ->
                        val profile = merchants.firstOrNull { it.merchant.id == activity.merchantId }
                        val entry = activity.resolveChannelEntry(profile?.channels.orEmpty())
                        if (entry != null) {
                            guide.launchChannel(
                                entry,
                                profile?.merchant?.name,
                                skipGuide = preferences.copyGuideDirectJump,
                                onLaunched = {
                                    externalReturn?.arm(
                                        activityId = activity.id,
                                        merchantName = profile?.merchant?.name ?: "本次商家",
                                        mealSlotLabel = activity.mealSlotLabel(),
                                        alreadyJoined = activity.disposition == GroupBuyDisposition.JOINED,
                                    )
                                },
                            )
                        } else if (profile == null) {
                            showMessage("该商家已不存在")
                        }
                    },
                    defaultLeadMinutes = preferences.defaultReminderLeadMinutes,
                    calendarSyncEnabled = preferences.calendarSyncEnabled,
                    onChangeDefaultLeadMinutes = { minutes ->
                        scope.launch {
                            container.preferencesRepository.updateDefaultReminderLeadMinutes(minutes)
                        }
                    },
                    onToggleCalendarSync = calendar::toggle,
                    sourceNamesByMerchant = watchSources.groupBy { it.merchantId }
                        .mapValues { entry -> entry.value.map { it.sourceName } },
                    upgradeHintForActivity = { activity ->
                        IrregularSourceUpgradeEvaluator.hintForMerchant(upgrades.hints, activity.merchantId)
                    },
                    onUpgradeSourceToAiHosted = upgrades.upgrade,
                    onDismissUpgradeHint = upgrades.dismiss,
                    onPickCampusMeal = { day, slot -> onPickCampusMeal(HomeMeal(day, slot)) },
                ),
                orderConfig = GroupBuyOrderAndPickupConfig(
                    ordersByActivity = ordersByActivity,
                    defaultDestinationProvince = preferences.defaultProvince,
                    orderPhotoPort = container.mealPhotoPort,
                    orderRecognition = container.orderRecognitionService,
                    orderAiConfigured = preferences.l2BaseUrl.isNotBlank() &&
                        preferences.l2ModelName.isNotBlank() &&
                        container.l2SecretStore.read() != null,
                    visionDecision = visionDecision,
                    onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                    onSaveOrder = { draft ->
                        val activity = groupBuyActivities.firstOrNull { it.id == draft.activityId }
                        calendar.saveOrder(draft, activity?.merchantId?.let { merchantNames[it] } ?: "商家")
                    },
                    onSaveQuickOrder = { draft, merchantId ->
                        calendar.saveOrder(draft, merchantNames[merchantId] ?: "商家", merchantId)
                    },
                    onDeleteOrder = { order ->
                        scope.launch {
                            runCatching { container.groupBuyOrderFulfillmentService.delete(order) }
                                .onSuccess { showMessage("已删除跟团订单") }
                                .onFailure { showMessage(it.message ?: "删除跟团订单失败") }
                        }
                    },
                    onCheckInOrder = { activity, order, name, price ->
                        mealPrefillState.value = MealRecordDraft(
                            merchantId = activity.merchantId,
                            itemNames = listOf(name),
                            paidPriceCents = price,
                        )
                        navController.navigate(AppRoutes.newMealRecord(activity.merchantId))
                    },
                    todayEpochDay = todayEpochDay,
                    importedOrderIds = pantryTracked.importedOrderIds,
                    onImportOrder = { _, order, drafts ->
                        scope.launch {
                            runCatching { container.pantryRepository.importOrderItems(order.id, drafts, order.items) }
                                .onSuccess { showMessage("已入库 ${it.size} 条囤货条目") }
                                .onFailure { showMessage(it.message ?: "入库失败") }
                        }
                    },
                    pickupPointsForMerchant = { pickupPoints },
                    rememberedPickupPointIdForMerchant = { mid -> rememberedPickupPointId(mid) },
                    rememberedPickupPointIdForActivity = { act -> pickupMemory(act)?.lastPickupPointId },
                    onJoinCampus = { activity, merchantId, point, note ->
                        scope.launch {
                            runCatching {
                                if (activity == null) {
                                    container.groupBuyRepository.quickJoinCampusActivity(merchantId, point, note)
                                } else {
                                    container.groupBuyRepository.joinCampusActivity(
                                        activity.id, point, note, pickupMemory(activity)?.sourceId,
                                    )
                                }
                            }.onSuccess {
                                if (activity == null || note != null) {
                                    showMessage("已跟团")
                                }
                            }.onFailure { showMessage(it.message ?: "跟团失败") }
                        }
                    },
                    onUndoCampusJoin = { snapshot ->
                        scope.launch {
                            runCatching { container.groupBuyRepository.undoCampusJoin(snapshot) }
                                .onSuccess { showMessage("已撤销本地跟团记录，微信订单不受影响") }
                                .onFailure { showMessage(it.message ?: "撤销失败") }
                        }
                    },
                    quickFollowBarSlot = quickFollowBarSlot,
                    pickupPointName = { id -> pickupPoints.find { it.id == id }?.name },
                ),
                mealCandidateConfig = GroupBuyMealCandidateConfig(
                    alternativeActivityIds = alternativeActivityIds,
                    dismissedActivityIds = dismissedActivityIds,
                    onAddAlternative = { activity ->
                        val (altDay, altSlot) = com.campuseats.ui.eat.resolveActivityAlternativeTarget(
                            activity, targetDay, targetSlot,
                        )
                        scope.launch {
                            container.preferencesRepository.keepAlternative(
                                day = altDay,
                                slot = altSlot,
                                merchantId = activity.merchantId,
                                activityId = activity.id,
                            )
                            val label = if (altDay == targetDay && altSlot == targetSlot) {
                                "已加入本餐备选"
                            } else {
                                val dayWord = when (altDay - todayEpochDay.toLong()) {
                                    0L -> "今天"
                                    1L -> "明天"
                                    else -> java.time.LocalDate.ofEpochDay(altDay).format(
                                        java.time.format.DateTimeFormatter.ofPattern("M月d日"),
                                    )
                                }
                                "已加入${dayWord}${altSlot.displayName}备选"
                            }
                            showMessage(label)
                        }
                    },
                    onDismissForMeal = { activity ->
                        scope.launch {
                            container.preferencesRepository.dismissMealActivity(
                                day = targetDay,
                                slot = targetSlot,
                                activityId = activity.id,
                            )
                            showMessage("本餐已收起，可在底部找回")
                        }
                    },
                    onRestoreForMeal = { activity ->
                        scope.launch {
                            container.preferencesRepository.restoreMealActivity(
                                day = targetDay,
                                slot = targetSlot,
                                activityId = activity.id,
                            )
                            showMessage("已找回本餐活动")
                        }
                    },
                ),
                emptyStateConfig = GroupBuyEmptyStateConfig(
                    hasEnabledWatchSource = watchSources.any { it.enabled },
                    hasNotificationPermission = listenerConnected,
                    hasReceivedNotification = auditLogs.isNotEmpty(),
                    onAddMerchant = { navController.navigate(AppRoutes.campusListsSection("discover")) },
                    onBindWatchSource = { navController.navigate(AppRoutes.MERCHANTS) },
                    onRequestNotificationPermission = { navController.navigate(AppRoutes.SETTINGS_NOTIFY) },
                    onOpenMessageHealth = { navController.navigate(AppRoutes.SETTINGS_MESSAGE_HEALTH) },
                    onBrowseMerchants = { navController.navigate(AppRoutes.MERCHANTS) },
                ),
            )
        },
        groupBottomOverlay = {
            quickFollowBarSlot.feedback?.let { feedback ->
                QuickFollowSnackbarBar(
                    feedback = feedback,
                    onEdit = quickFollowBarSlot.onEdit,
                    onUndo = quickFollowBarSlot.onUndo,
                    onDismiss = quickFollowBarSlot.onDismiss,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        },
    )
}
