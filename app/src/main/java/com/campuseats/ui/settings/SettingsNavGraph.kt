package com.campuseats.ui.settings

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.campuseats.ui.home.MealGuide
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.campuseats.core.AppContainer
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.parser.AiModule
import com.campuseats.parser.TokenUsage
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.TasteBudget
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.AiEgressAuditLog
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.eat.DailyRecommendationHost
import com.campuseats.ui.merchant.WatchSourceBindingCoordinator
import com.campuseats.ui.pricecheck.PriceCheckPlanEditorScreen
import com.campuseats.ui.purchase.PurchaseAdviceHostState
import com.campuseats.ui.taste.TasteProfileScreen
import com.campuseats.ui.update.AppUpdateRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun NavGraphBuilder.settingsDestinations(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    dailyHost: DailyRecommendationHost,
    currentPreferences: () -> UserPreferences,
    currentAiAuditLogs: () -> List<AiEgressAuditLog>,
    currentTodayUsage: () -> Map<AiModule, TokenUsage>,
    currentMonthUsage: () -> Map<AiModule, TokenUsage>,
    currentWatchSources: () -> List<WatchSource>,
    openedRulePackUri: String?,
    onRulePackUriConsumed: () -> Unit,
) {
    composable(AppRoutes.MEAL_PLANNING_PREFERENCES) {
        var replay by rememberSaveable { mutableStateOf(false) }
        if (replay) {
            MealGuide(
                initial = currentPreferences().mealPlanning,
                replay = true,
                onSaveOnboardingTaste = { likes, taboos, budgetCents ->
                    scope.launch {
                        val tasteRepo = container.tasteProfileRepository
                        val current = tasteRepo.profile()
                        val locked = current.userLocked
                        tasteRepo.updateUserLocked(
                            locked.copy(
                                lockedLikes = if (likes.isNotEmpty()) likes.distinct() else locked.lockedLikes,
                                hardTaboos = if (taboos.isNotEmpty()) taboos.distinct() else locked.hardTaboos,
                                budget = if (budgetCents != null) TasteBudget(globalMaxCents = budgetCents) else locked.budget,
                            ),
                        )
                    }
                },
                onFinish = { value ->
                    scope.launch {
                        runCatching { container.preferencesRepository.updateMealPlanningPreferences(value) }
                            .onSuccess { replay = false }
                            .onFailure { showMessage(it.message ?: "保存首页设置失败") }
                    }
                },
                onRestore = { navController.navigate(AppRoutes.BACKUP) },
                onDiscover = { navController.navigate(AppRoutes.campusLists()) },
                onAddMerchant = { navController.navigate(AppRoutes.newMerchant(it)) },
                onNotify = { navController.navigate(AppRoutes.SETTINGS_NOTIFY) },
                onModel = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onSkip = { replay = false },
            )
            return@composable
        }
        MealPlanningPreferencesScreen(
            onReplay = { replay = true },
            initial = currentPreferences().mealPlanning,
            onUpdate = { value ->
                scope.launch {
                    runCatching { container.preferencesRepository.updateMealPlanningPreferences(value) }
                        .onFailure { showMessage(it.message ?: "保存选餐习惯失败") }
                }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(AppRoutes.BACKUP) {
        DataBackupHost(
            container = container,
            onBack = { navController.popBackStack() },
            onMessage = { showMessage(it) },
            openedRulePackUri = openedRulePackUri,
            onRulePackUriConsumed = onRulePackUriConsumed,
            onUpdate = { navController.navigate(AppRoutes.UPDATE) },
        )
    }

    composable(AppRoutes.BACKUP_TEMPLATE_IMPORT) {
        DataBackupHost(
            container = container,
            onBack = { navController.popBackStack() },
            onMessage = { showMessage(it) },
            openedRulePackUri = openedRulePackUri,
            onRulePackUriConsumed = onRulePackUriConsumed,
            onUpdate = { navController.navigate(AppRoutes.UPDATE) },
            autoOpenTemplatePicker = true,
        )
    }

    composable(
        AppRoutes.CAMPUS_LISTS,
        arguments = listOf(navArgument("section") { type = NavType.StringType }),
    ) { entry ->
        CampusListsHost(
            container = container,
            startSection = entry.arguments?.getString("section").orEmpty(),
            startInCreator = entry.arguments?.getString("section") == "create",
            onMerchant = { navController.navigate(AppRoutes.merchantDetail(it)) },
            onUpdate = { navController.navigate(AppRoutes.UPDATE) },
            onBack = { navController.popBackStack() },
            onMessage = showMessage,
            onOpenBackup = { navController.navigate(AppRoutes.BACKUP) },
            onStartFlipping = { navController.popBackStack(AppRoutes.HOME, inclusive = false) },
        )
    }

    composable(AppRoutes.CONTACT_EXTRACTION) {
        ContactExtractionScreen(
            container = container,
            onBack = { navController.popBackStack() },
        )
    }

    composable(AppRoutes.CONTACT_REPORT) {
        ContactReportScreen(
            service = container.campusListService,
            onBack = { navController.popBackStack() },
        )
    }

    composable(AppRoutes.TASTE_PROFILE) {
        TasteProfileScreen(
            repository = container.tasteProfileRepository,
            service = container.tasteProfileService,
            onBack = { navController.popBackStack() },
            onDirty = { dailyHost.markDirty() },
        )
    }

    composable(AppRoutes.BYOK_SETTINGS) {
        ModelSettingsHost(
            container = container,
            scope = scope,
            preferences = currentPreferences(),
            aiAuditLogs = currentAiAuditLogs(),
            todayUsage = currentTodayUsage(),
            monthUsage = currentMonthUsage(),
            watchSources = currentWatchSources(),
            onUpdateWatchTriggerConfig = { id, trigger, parse, atAll, senders, attachments, keywords ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.updateTriggerConfig(
                            id, trigger, parse, atAll, senders, attachments, keywords,
                        )
                    }.onFailure { showMessage(it.message ?: "更新识别规则失败") }
                }
            },
            onOpenTasteProfile = { navController.navigate(AppRoutes.TASTE_PROFILE) },
            onOpenScheduleSettings = { navController.navigate(AppRoutes.SETTINGS_SCHEDULE) },
            onOpenNotifySettings = { navController.navigate(AppRoutes.SETTINGS_NOTIFY) },
            onBack = { navController.popBackStack() },
            showMessage = showMessage,
        )
    }

    composable(AppRoutes.UPDATE) {
        AppUpdateRoute(
            service = container.appUpdateService,
            installer = container.apkInstallerPort,
            onBack = { navController.popBackStack() },
            onOpenBrowserDownload = { url ->
                val outcome = container.externalLaunchPort.openUri(url)
                if (outcome != com.campuseats.core.LaunchAttemptResult.LAUNCHED) {
                    showMessage("没有可用的浏览器，请手动复制下载地址")
                }
            },
        )
    }
}

internal fun NavGraphBuilder.notificationSettingsDestination(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    watchSourceBinding: WatchSourceBindingCoordinator,
    currentPreferences: () -> UserPreferences,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentPickupPoints: () -> List<PickupPoint>,
    currentWatchSources: () -> List<WatchSource>,
    currentAuditLogs: () -> List<CaptureAuditLog>,
    currentInboxEntries: () -> List<DurableInboxEntry>,
    currentNotificationHealth: () -> NotificationHealthStatus,
    batteryOptimizationIgnored: () -> Boolean,
    refreshBatteryState: () -> Unit,
    onOpenSourceWizard: () -> Unit,
    onOpenScreenshotImport: () -> Unit,
    onShareableSaved: (String?) -> Unit = { msg -> if (!msg.isNullOrBlank()) showMessage(msg) },
) {
    composable(AppRoutes.SETTINGS_NOTIFY) {
        val preferences = currentPreferences()
        val takeoutCounts by container.takeoutOrderRepository.activeCountByPlatform()
            .collectAsState(initial = emptyMap())
        val failed by container.keepAlivePort.startFailed.collectAsState()
        LaunchedEffect(failed) {
            if (failed) {
                container.preferencesRepository.setKeepAliveNotificationEnabled(false)
                showMessage("后台服务启动受限，请检查电池和通知设置后重试。仍可手动导入。")
            }
        }
        val gateway = container.notificationGateway
        val connection = container.notificationListenerConnectionController
        var granted by remember(gateway) { mutableStateOf(gateway.isPermissionGranted()) }
        var needsReminder by remember(gateway) { mutableStateOf(gateway.needsReminderPermission()) }
        val requestReminder = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        ) { allowed ->
            needsReminder = !allowed
            if (!allowed) showMessage("未开启提醒，仍可手动查看待办。可在系统设置中允许今吃发送通知。")
        }
        var settingsUnavailable by remember(gateway, granted) { mutableStateOf(false) }
        fun openListenerSettings(repair: Boolean) {
            val opened = if (repair) gateway.openListenerRepairSettings() else gateway.openPermissionSettings()
            settingsUnavailable = !opened
        }
        val connected by connection.connectionState.collectAsState()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        fun refresh() {
            granted = gateway.isPermissionGranted()
            needsReminder = gateway.needsReminderPermission()
            refreshBatteryState()
        }
        LaunchedEffect(lifecycle, gateway) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                refresh()
                // Some system settings screens commit the permission after the return animation.
                delay(500)
                refresh()
                delay(1500)
                refresh()
            }
        }
        val boundSources = currentWatchSources()
        NotifyCaptureSettingsScreen(
            sourcePreferences = preferences,
            smartConfig = { merchant, source, onOpenTriggerEditor ->
                androidx.compose.runtime.key(source.id) {
                    com.campuseats.ui.merchant.SmartConfigSection(
                        container, merchant, listOf(source),
                        configured = preferences.l2BaseUrl.isNotBlank() && preferences.l2ModelName.isNotBlank() &&
                            !container.l2SecretStore.read().isNullOrBlank(),
                        onIgnore = {}, showMessage = showMessage, sourceDetail = true,
onOpenTriggerEditor = onOpenTriggerEditor,
                        onApplied = { count -> onShareableSaved("已应用 $count 项智能配置") },
                    )
                }
            },
            onNewSourceAtAll = { enabled -> scope.launch { container.preferencesRepository.setNewSourceAtAll(enabled) } },
            permissionGranted = granted,
            settingsUnavailable = settingsUnavailable && !(granted && connected),
            listenerConnected = connected,
            batteryOptimizationIgnored = batteryOptimizationIgnored(),
            ignoredSources = preferences.ignoredSources,
            watchSources = boundSources,
            merchants = currentActiveMerchants(),
            pickupPoints = currentPickupPoints(),
            mutePreferences = preferences,
            onGlobalMute = { enabled ->
                scope.launch { container.preferencesRepository.setGlobalGroupNotificationMuteDefault(enabled) }
            },
            onGroupMute = { ids, mode ->
                scope.launch { container.watchSourceRepository.setGroupMuteOverrides(ids, mode) }
            },
            onOpenScheduleSettings = { navController.navigate(AppRoutes.SETTINGS_SCHEDULE) },
            onKeepLegacyMuteScope = {
                scope.launch { container.preferencesRepository.keepLegacyMuteScope() }
            },
            onConfirmLegacyMuteScope = { ids ->
                val selected = boundSources.filter { it.id in ids }.associateBy { it.id }
                scope.launch {
                    val current = container.watchSourceRepository.observeAll().first()
                    val unchanged = current.filter { source ->
                        val original = selected[source.id]
                        original != null && original.merchantId == source.merchantId &&
                            original.sourceName == source.sourceName && original.sourceType == source.sourceType
                    }
                    container.preferencesRepository.confirmLegacyMuteScopeMigration(ids, unchanged)
                }
            },
            takeoutPlatformEnabled = ChannelPlatform.MEITUAN.name in preferences.takeoutEnabledPlatforms,
            onToggleTakeoutPlatform = { enabled ->
                scope.launch {
                    container.preferencesRepository.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, enabled)
                }
            },
            taobaoTakeoutEnabled = ChannelPlatform.TAOBAO_SHANGOU.name in preferences.takeoutEnabledPlatforms,
            onToggleTaobaoTakeout = { enabled ->
                scope.launch {
                    container.preferencesRepository.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, enabled)
                }
            },
            takeoutActiveCounts = takeoutCounts.mapKeys { it.key.name },
            showExperimentalTaobao = true,
            diagnosticAvailable = container.takeoutDiagnosticRecorder.isAvailable,
            diagnosticEnabledPackages = container.takeoutDiagnosticRecorder
                .observeEnabledPackages()
                .collectAsState(initial = emptySet()).value,
            diagnosticEntryCount = container.takeoutDiagnosticRecorder
                .observeEntries()
                .collectAsState(initial = emptyList()).value.size,
            onToggleDiagnosticPackage = { pkg, enabled ->
                container.takeoutDiagnosticRecorder.setPackageEnabled(pkg, enabled)
            },
            onExportDiagnostic = { container.takeoutDiagnosticRecorder.exportJsonl() },
            onClearDiagnostic = {
                container.takeoutDiagnosticRecorder.clearAll()
                showMessage("已清空脱敏采样日志")
            },
            notifyGuideSeen = preferences.notifyGuideSeen,
            onGuideDismissed = {
                scope.launch { container.preferencesRepository.markNotifyGuideSeen() }
            },
            keepAliveNotificationEnabled = preferences.keepAliveNotificationEnabled,
            onToggleKeepAlive = { enabled ->
                scope.launch {
                    try {
                        container.keepAlivePort.setKeepAliveNotification(enabled)
                        container.preferencesRepository.setKeepAliveNotificationEnabled(enabled)
                    } catch (_: RuntimeException) {
                        if (!enabled) showMessage("未能停止后台服务，请重试。")
                    }
                }
            },
            notificationHealth = currentNotificationHealth(),
            onClearNotificationHealth = {
                scope.launch { container.preferencesRepository.clearNotificationHealth() }
            },
            onAddWatchSource = { merchantId, name, type, keywordList, pointIds,
                                 triggerMode, parseMode, triggerAtAll, senders, attachments, keywords ->
                watchSourceBinding.addSource(
                    merchantId = merchantId,
                    name = name,
                    type = type,
                    keywordList = keywordList,
                    pickupPointIds = pointIds,
                    triggerMode = triggerMode,
                    parseMode = parseMode,
                    triggerAtAll = triggerAtAll,
                    triggerSenders = senders,
                    triggerAttachments = attachments,
                    triggerKeywords = keywords,
                )
            },
            onRemoveWatchSource = { id ->
                scope.launch {
                    container.watchSourceRepository.delete(id)
                    onShareableSaved(null)
                }
            },
            onUpdateWatchTriggerConfig = { id, mode, parse, atAll, senders, attachments, keywords ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.updateTriggerConfig(
                            id, mode, parse, atAll, senders, attachments, keywords,
                        )
                    }.onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "更新触发条件失败") }
                }
            },
            onUpdateDeliveryConvention = { id, mode, courier ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.setDeliveryConvention(id, mode, courier)
                    }.onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "更新配送通知习惯失败") }
                }
            },
            onToggleWatchSource = { id, enabled ->
                scope.launch { container.watchSourceRepository.setEnabled(id, enabled) }
            },
            onUpdateWatchKeywords = { id, keywordList ->
                scope.launch {
                    container.watchSourceRepository.updateKeywordList(id, keywordList)
                    onShareableSaved("已保存该来源词表（${keywordList.totalCount()} 个词）")
                }
            },
            onUpdateWatchSupportedPoints = { id, pointIds ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.replaceSupportedPointIds(id, pointIds)
                    }.onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "更新来源取餐点失败") }
                }
            },
            onOpenMerchant = { merchantId ->
                navController.navigate(AppRoutes.merchantDetail(merchantId))
            },
            globalKeywords = preferences.globalKeywords,
            auditLogs = currentAuditLogs(),
            inboxEntries = currentInboxEntries(),
            onResubmitInbox = { id ->
                scope.launch { container.durableInboxConsumerService.resubmit(id) }
            },
            zoneId = container.clock.zoneId(),
            nowMillis = container.clock.nowEpochMillis(),
            onBack = {
                refreshBatteryState()
                navController.popBackStack()
            },
            onRequestReminder = if (android.os.Build.VERSION.SDK_INT >= 33 && needsReminder) ({
                requestReminder.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }) else null,
            onRepairListener = { openListenerSettings(repair = true) },
            onOpenPermissionSettings = {
                refresh()
                if (!granted) openListenerSettings(repair = false)
            },
            onRequestBatteryOptimization = {
                if (!container.batteryOptimizationPort.requestIgnoreBatteryOptimizations()) {
                    showMessage("请在系统设置中搜索电池优化，找到今吃")
                }
                refreshBatteryState()
            },
            onOpenAppSettings = {
                if (!container.batteryOptimizationPort.openAppDetailsSettings()) {
                    showMessage("请在系统设置的应用列表里找到今吃")
                }
            },
            onRefreshBatteryStatus = { refresh() },
            onRemoveIgnoredSource = { source ->
                scope.launch { container.preferencesRepository.removeIgnoredSource(source) }
            },
            mutedUnboundGroups = preferences.mutedUnboundGroups,
            onUnmuteUnboundGroup = { group ->
                scope.launch { container.preferencesRepository.removeMutedUnboundGroup(group) }
            },
            onOpenKeywordLexicon = {
                navController.navigate(AppRoutes.SETTINGS_KEYWORDS)
            },
            onClearAuditLogs = {
                scope.launch { container.captureAuditLogRepository.clearAll() }
            },
            onOpenSourceWizard = onOpenSourceWizard,
            onOpenScreenshotImport = onOpenScreenshotImport,
            onOpenMessageHealth = { navController.navigate(AppRoutes.SETTINGS_MESSAGE_HEALTH) },
        )
    }

    composable(AppRoutes.SETTINGS_MESSAGE_HEALTH) {
        val preferences = currentPreferences()
        val gateway = container.notificationGateway
        val connection = container.notificationListenerConnectionController
        var granted by remember(gateway) { mutableStateOf(gateway.isPermissionGranted()) }
        val connected by connection.connectionState.collectAsState()
        var settingsUnavailable by remember(gateway, granted) { mutableStateOf(false) }
        fun openListenerSettings(repair: Boolean) {
            val opened = if (repair) gateway.openListenerRepairSettings() else gateway.openPermissionSettings()
            settingsUnavailable = !opened
        }
        LaunchedEffect(gateway) { granted = gateway.isPermissionGranted() }

        val sources = currentWatchSources()
        val inbox = currentInboxEntries()
        val audits = currentAuditLogs()
        val overview = com.campuseats.notify.MessageHealthDiagnostics.evaluate(
            permissionGranted = granted,
            listenerConnected = connected,
            batteryOptimizationIgnored = batteryOptimizationIgnored(),
            hostingPaused = preferences.notifyHostingPaused,
            sources = sources,
            inboxEntries = inbox,
            auditLogs = audits,
            healthStatus = currentNotificationHealth(),
            nowMillis = container.clock.nowEpochMillis(),
        )
        MessageHealthScreen(
            overview = overview,
            watchSources = sources,
            merchants = currentActiveMerchants(),
            permissionGranted = granted,
            listenerConnected = connected,
            settingsUnavailable = settingsUnavailable,
            zoneId = container.clock.zoneId(),
            onBack = {
                refreshBatteryState()
                navController.popBackStack()
            },
            onOpenPermissionSettings = {
                granted = gateway.isPermissionGranted()
                refreshBatteryState()
                if (!granted) openListenerSettings(repair = false)
            },
            onRepairListener = { openListenerSettings(repair = true) },
            onRequestBatteryOptimization = {
                if (!container.batteryOptimizationPort.requestIgnoreBatteryOptimizations()) {
                    showMessage("请在系统设置中搜索电池优化，找到今吃")
                }
                refreshBatteryState()
            },
            onOpenAppSettings = {
                if (!container.batteryOptimizationPort.openAppDetailsSettings()) {
                    showMessage("请在系统设置的应用列表里找到今吃")
                }
            },
            onRefreshBatteryStatus = { refreshBatteryState() },
            onToggleHostingPaused = { paused ->
                scope.launch { container.preferencesRepository.setNotifyHostingPaused(paused) }
            },
            onToggleSourceEnabled = { id, enabled ->
                scope.launch { container.watchSourceRepository.setEnabled(id, enabled) }
            },
            onOpenMerchant = { merchantId -> navController.navigate(AppRoutes.merchantDetail(merchantId)) },
            onOpenNotifySettings = { navController.navigate(AppRoutes.SETTINGS_NOTIFY) },
        )
    }
}

internal fun NavGraphBuilder.scheduleAndPreferenceDestinations(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    purchaseHost: PurchaseAdviceHostState,
    currentPreferences: () -> UserPreferences,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentGroups: () -> List<CustomGroup>,
    currentPickupPoints: () -> List<PickupPoint>,
    currentPriceCheckPlans: () -> List<PriceCheckPlan>,
    showNewSeedHint: () -> Boolean,
    acknowledgeSeedHint: () -> Unit,
    onShareableSaved: (String?) -> Unit = { msg -> if (!msg.isNullOrBlank()) showMessage(msg) },
) {
    composable(AppRoutes.SETTINGS_SCHEDULE) {
        val preferences = currentPreferences()
        val gateway = container.notificationGateway
        val reminder = container.groupBuyReminderPort
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var needsReminder by remember(gateway) { mutableStateOf(gateway.needsReminderPermission()) }
        var channelWarning by remember(reminder) { mutableStateOf<String?>(null) }
        LaunchedEffect(lifecycle, gateway, reminder) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                needsReminder = gateway.needsReminderPermission()
                channelWarning = reminder.channelWarning()
            }
        }
        ScheduleReminderSettingsScreen(
            channelWarning = channelWarning,
            onTestOpenReminder = {
                if (needsReminder) {
                    if (!gateway.openAppNotificationSettings()) showMessage("请在系统设置中允许今吃发送通知")
                } else {
                    runCatching { reminder.sendTestReminder() }
                        .onFailure { showMessage("试发失败，请检查系统通知设置") }
                }
            },
            onOpenReminderSettings = {
                if ((needsReminder || !reminder.openChannelSettings()) && !gateway.openAppNotificationSettings()) {
                    showMessage("请在系统设置中查看今吃的开团提醒")
                }
            },
            captureAlertsEnabled = preferences.captureAlertsEnabled,
            onToggleCaptureAlerts = { enabled ->
                scope.launch { container.preferencesRepository.setCaptureAlertsEnabled(enabled) }
            },
            deliveryPreferences = preferences,
            onTogglePersonalMention = { enabled ->
                scope.launch { container.preferencesRepository.setPersonalMentionReminderEnabled(enabled) }
            },
            onDeliveryToggle = { kind, enabled ->
                scope.launch { container.preferencesRepository.setDeliveryReminderEnabled(kind, enabled) }
            },
            onDeliveryOverride = { id, kind, mode ->
                scope.launch { container.preferencesRepository.setDeliveryOverride(id, kind, mode) }
            },
            merchants = currentActiveMerchants(),
            openScope = preferences.newGroupBuyReminderScope,
            openIds = preferences.newGroupBuyReminderMerchantIds,
            cutoffScope = preferences.cutoffSoonReminderScope,
            cutoffIds = preferences.cutoffSoonReminderMerchantIds,
            onOpenScope = { mode, ids ->
                scope.launch { container.preferencesRepository.setNewGroupBuyReminderScope(mode, ids) }
            },
            onCutoffScope = { mode, ids ->
                scope.launch { container.preferencesRepository.setCutoffSoonReminderScope(mode, ids) }
            },
            groupBuyRemindersMasterEnabled = preferences.groupBuyRemindersMasterEnabled,
            onToggleGroupBuyReminders = { enabled ->
                scope.launch { container.preferencesRepository.setGroupBuyRemindersMasterEnabled(enabled) }
            },
            needsReminderPermission = needsReminder,
            expirySummaryEnabled = preferences.expirySummaryEnabled,
            expirySummaryHour = preferences.expirySummaryHour,
            expirySummaryMinute = preferences.expirySummaryMinute,
            onToggleExpirySummary = { enabled ->
                scope.launch {
                    container.preferencesRepository.setExpirySummaryEnabled(enabled)
                    container.expiryReminderScheduler.onEnabledToggled(enabled)
                }
            },
            onSetExpirySummaryTime = { hour, minute ->
                scope.launch {
                    container.preferencesRepository.setExpirySummaryTime(hour, minute)
                    container.expiryReminderScheduler.onTimeChanged()
                }
            },
            adviceAutoGenerateEnabled = preferences.adviceAutoGenerateEnabled,
            adviceDailyHour = preferences.adviceDailyHour,
            adviceDailyMinute = preferences.adviceDailyMinute,
            adviceNotifyEnabled = preferences.adviceNotifyEnabled,
            onToggleAdviceAutoGenerate = { enabled ->
                purchaseHost.toggleAutoGenerate(enabled)
            },
            onSetAdviceTime = { hour, minute ->
                purchaseHost.setDailyTime(hour, minute)
            },
            onToggleAdviceNotify = { enabled ->
                scope.launch {
                    container.preferencesRepository.setAdviceNotifyEnabled(enabled)
                }
            },
            plans = currentPriceCheckPlans(),
            onCreatePlan = { navController.navigate(AppRoutes.PRICE_CHECK_NEW) },
            onOpenPlan = { plan -> navController.navigate(AppRoutes.priceCheckEdit(plan.id)) },
            onTogglePlan = { plan, enabled ->
                scope.launch {
                    runCatching {
                        container.priceCheckPlanRepository.setEnabled(plan.id, enabled)
                        container.priceCheckScheduler.onPlanSaved(plan.id)
                    }
                        .onFailure { showMessage(it.message ?: "保存失败") }
                }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(AppRoutes.SETTINGS_PICKUP_POINTS) {
        PickupPointsScreen(
            points = currentPickupPoints(),
            onBack = { navController.popBackStack() },
            onSave = { draft ->
                scope.launch {
                    runCatching { container.pickupPointRepository.upsert(draft) }
                        .onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "保存失败") }
                }
            },
            onDelete = { point ->
                scope.launch {
                    container.pickupPointRepository.delete(point.id)
                    onShareableSaved(null)
                }
            },
            onMoveUp = { point ->
                scope.launch { container.pickupPointRepository.moveUp(point.id) }
            },
            onMoveDown = { point ->
                scope.launch { container.pickupPointRepository.moveDown(point.id) }
            },
        )
    }

    composable(AppRoutes.SETTINGS_KEYWORDS) {
        val preferences = currentPreferences()
        KeywordLexiconScreen(
            globalKeywords = preferences.globalKeywords,
            onBack = { navController.popBackStack() },
            onAddKeyword = { category, keyword ->
                scope.launch {
                    container.watchSourceRepository.prepareLegacyKeywordInheritance()
                    container.preferencesRepository.addGlobalKeyword(category, keyword)
                }
            },
            onRemoveKeyword = { category, keyword ->
                scope.launch {
                    container.watchSourceRepository.prepareLegacyKeywordInheritance()
                    container.preferencesRepository.removeGlobalKeyword(category, keyword)
                }
            },
            onRestoreAllDefaults = {
                scope.launch {
                    container.watchSourceRepository.prepareLegacyKeywordInheritance()
                    container.preferencesRepository.restoreDefaultGlobalKeywords()
                }
            },
            newSeedHintVisible = showNewSeedHint(),
            onNewSeedHintAcknowledged = {
                scope.launch {
                    container.preferencesRepository.markNewDefaultKeywordHintShown()
                    acknowledgeSeedHint()
                }
            },
        )
    }

    composable(AppRoutes.PRICE_CHECK_NEW) {
        PriceCheckPlanEditorScreen(
            plan = null,
            groups = currentGroups(),
            merchants = currentActiveMerchants(),
            onBack = { navController.popBackStack() },
            onSave = { draft ->
                scope.launch {
                    runCatching {
                        val saved = container.priceCheckPlanRepository.upsert(draft)
                        container.priceCheckScheduler.onPlanSaved(saved.id)
                        saved
                    }
                        .onSuccess {
                            withContext(Dispatchers.Main.immediate) {
                                navController.popBackStack()
                            }
                            showMessage("已保存查价计划")
                        }
                        .onFailure { showMessage(it.message ?: "保存失败") }
                }
            },
        )
    }

    composable(
        route = AppRoutes.PRICE_CHECK_EDIT,
        arguments = listOf(navArgument("planId") { type = NavType.StringType }),
    ) { backStackEntry ->
        val planId = backStackEntry.arguments?.getString("planId").orEmpty()
        val plan by remember(planId) {
            container.priceCheckPlanRepository.observePlan(planId)
        }.collectAsState(initial = null)

        if (plan != null) {
            PriceCheckPlanEditorScreen(
                plan = plan,
                groups = currentGroups(),
                merchants = currentActiveMerchants(),
                onBack = { navController.popBackStack() },
                onSave = { draft ->
                    scope.launch {
                        runCatching {
                            val saved = container.priceCheckPlanRepository.upsert(draft)
                            container.priceCheckScheduler.onPlanSaved(saved.id)
                            saved
                        }
                            .onSuccess {
                                withContext(Dispatchers.Main.immediate) {
                                    navController.popBackStack()
                                }
                                showMessage("已更新查价计划")
                            }
                            .onFailure { showMessage(it.message ?: "保存失败") }
                    }
                },
                onDelete = { id ->
                    scope.launch {
                        container.priceCheckPlanRepository.delete(id)
                        container.priceCheckScheduler.onPlanDeleted(id)
                        withContext(Dispatchers.Main.immediate) {
                            navController.popBackStack()
                        }
                        showMessage("已删除这个查价计划")
                    }
                },
            )
        }
    }
}
