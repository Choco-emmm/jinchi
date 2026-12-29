package com.campuseats.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import com.campuseats.ui.components.ProvideFoodArt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.ui.platform.testTag
import androidx.navigation.compose.rememberNavController
import com.campuseats.capture.asKind
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.ContextHint
import com.campuseats.capture.ShareTextParser
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealTargetWindow
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.StoredMealTarget
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TasteBudget
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.resolveChannelEntry
import com.campuseats.ui.capture.CaptureRedirectBanner
import com.campuseats.ui.capture.MealL2AssistUi
import com.campuseats.ui.capture.SmartCaptureDialogs
import com.campuseats.ui.capture.rememberImportPickers
import com.campuseats.ui.capture.rememberSmartCaptureHost
import com.campuseats.ui.components.MerchantPickerSheet
import com.campuseats.ui.components.rememberChannelGuideCoordinator
import com.campuseats.ui.eat.PoolRulesHost
import com.campuseats.ui.eat.rememberDailyRecommendationHost
import com.campuseats.ui.groupbuy.ActivityPickupMemory
import com.campuseats.ui.groupbuy.ExternalReturnConfirmHost
import com.campuseats.ui.groupbuy.LocalCalendarPermission
import com.campuseats.ui.groupbuy.LocalExternalReturnConfirm
import com.campuseats.ui.groupbuy.rememberExternalReturnConfirmCoordinator
import com.campuseats.ui.groupbuy.activityDeletionHandler
import com.campuseats.ui.groupbuy.activityPickupMemory
import com.campuseats.ui.groupbuy.groupActivityDestinations
import com.campuseats.ui.groupbuy.groupCalendarDestination
import com.campuseats.ui.groupbuy.LocalGroupCalendarNavigator
import com.campuseats.ui.groupbuy.groupCaptureDestination
import com.campuseats.ui.groupbuy.rememberCalendarCoordinator
import com.campuseats.ui.groupbuy.rememberGroupBuyHomeSlots
import com.campuseats.ui.groupbuy.rememberSourceUpgrades
import com.campuseats.ui.groupbuy.shareOrderDestination
import com.campuseats.ui.groupbuy.supportedPickupPointsFor
import com.campuseats.ui.home.HomeScreen
import com.campuseats.ui.home.rememberFirstSteps
import com.campuseats.ui.home.pendingReceiptContent
import com.campuseats.ui.home.HomeScreenSlots
import com.campuseats.ui.home.rememberActivityStageTime
import com.campuseats.ui.home.rememberDefaultHomeSlots
import com.campuseats.ui.meal.mealDestinations
import com.campuseats.ui.meal.pantryImportDestination
import com.campuseats.ui.merchant.MerchantActions
import com.campuseats.ui.merchant.SwipeDismissSnackbarHost
import com.campuseats.ui.merchant.NotificationSourceWizardHost
import com.campuseats.ui.merchant.groupListImportDestination
import com.campuseats.ui.merchant.merchantDestinations
import com.campuseats.ui.place.placeDestinations
import com.campuseats.ui.merchant.rememberNotificationSourceWizardHost
import com.campuseats.ui.merchant.rememberWatchSourceBindingCoordinator
import com.campuseats.ui.merchant.shareImportDestination
import com.campuseats.ui.pantry.rememberPantryTrackedHost
import com.campuseats.ui.purchase.PurchaseAdviceSheet
import com.campuseats.ui.purchase.rememberPurchaseAdviceHost
import com.campuseats.ui.settings.ProvincePickerDialogHost
import com.campuseats.ui.settings.notificationSettingsDestination
import com.campuseats.ui.settings.rememberProvincePickerController
import com.campuseats.ui.settings.rememberRuleSyncFeedback
import com.campuseats.ui.settings.scheduleAndPreferenceDestinations
import com.campuseats.ui.settings.settingsDestinations
import com.campuseats.ui.theme.CampusEatsTheme
import com.campuseats.ui.update.AppUpdateLaunchEffect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object AppRoutes {
    const val HOME = "home"
    const val MERCHANTS = "merchants"
    const val MERCHANT_NEW = "merchant/new?supplyMode={supplyMode}"
    const val MERCHANT_DETAIL = "merchant/{merchantId}?smart={smart}"
    const val MERCHANT_EDIT = "merchant/{merchantId}/edit"
    const val CANTEEN_PICKER = "canteen/{merchantId}"
    const val PLACE_DETAIL = "place/{placeId}"
    const val PLACE_LIST = "places"
    const val NEW_CANTEEN = "place/new-canteen"
    const val PLACE_NEW = "place/new?parent={parentCanteenId}"
    const val PLACE_EDIT = "place/{placeId}/edit"
    const val DISH_DETAIL = "dish/{dishName}?merchantId={merchantId}"
    const val MENU_ITEM_DETAIL = "menuItem/{itemId}"
    const val MEAL_NEW = "meal/new?merchantId={merchantId}"
    const val MEAL_NEW_UNBOUND = "meal/new/unbound"
    const val MEAL_EDIT = "meal/{recordId}/edit?merchantId={merchantId}"
    const val GROUP_CALENDAR = "groupbuy/calendar"
    const val GROUP_ACTIVITY_NEW = "groupbuy/new"
    const val GROUP_ACTIVITY_DETAIL = "groupbuy/{activityId}"
    const val GROUP_ACTIVITY_EDIT = "groupbuy/{activityId}/edit"
    const val SHARE_IMPORT = "share/import"
    const val SHARE_ORDER = "share/order"
    const val FAVORITES_IMPORT = "favorites/import"
    const val PANTRY_IMPORT = "pantry/import?uri={uri}"
    const val GROUP_LIST_IMPORT = "group-list/import?uri={uri}&merchantId={merchantId}"
    const val PRICE_CHECK_NEW = "pricecheck/new"
    const val PRICE_CHECK_EDIT = "pricecheck/{planId}/edit"
    const val MEAL_CAPTURE = "capture/meal?uri={uri}"
    const val TASTE_PROFILE = "taste/profile"
    const val BACKUP = "settings/backup"
    const val BACKUP_TEMPLATE_IMPORT = "settings/backup/template"
    const val CAMPUS_LISTS = "campus-lists/{section}"
    const val CONTACT_REPORT = "settings/contact-report"
    const val CONTACT_EXTRACTION = "settings/contact-extraction"
    const val BYOK_SETTINGS = "settings/l2"
    const val SETTINGS_NOTIFY = "settings/notify"
    const val SETTINGS_MESSAGE_HEALTH = "settings/notify-health"
    const val SETTINGS_SCHEDULE = "settings/schedule"
    const val SETTINGS_PICKUP_POINTS = "settings/pickup-points"
    const val MEAL_PLANNING_PREFERENCES = "settings/meal-planning"
    const val SETTINGS_KEYWORDS = "settings/keywords"
    const val UPDATE = "settings/update"
    const val GROUP_CAPTURE = "capture/groupbuy?uri={uri}"
    const val MEAL_LEDGER = "meals"
    const val MEAL_REVIEW = "meals/review"
    const val MEAL_CALENDAR = "meals/calendar"

    fun newMerchant(supplyMode: SupplyMode = SupplyMode.DELIVERY): String =
        "merchant/new?supplyMode=${supplyMode.code}"

    fun merchantDetail(merchantId: String): String = "merchant/$merchantId"
    fun campusLists(creator: Boolean = false) = if (creator) "campus-lists/create" else "campus-lists/discover"

    /** 食单宿主分区：`discover` 发现、`imported` 已导入与关注、`create` 创作中心。路由模式不变。 */
    fun campusListsSection(section: String) = "campus-lists/$section"
    fun merchantEdit(merchantId: String): String = "merchant/$merchantId/edit"
    fun canteenPicker(merchantId: String): String = "canteen/$merchantId"
    fun placeDetail(placeId: String): String = "place/$placeId"
    fun placeNew(parentCanteenId: String? = null): String =
        if (parentCanteenId.isNullOrBlank()) "place/new" else "place/new?parent=${Uri.encode(parentCanteenId)}"
    fun placeEdit(placeId: String): String = "place/$placeId/edit"
    fun dishDetail(dishName: String, merchantId: String? = null): String =
        "dish/${Uri.encode(dishName)}?merchantId=${Uri.encode(merchantId.orEmpty())}"
    fun menuItemDetail(itemId: String): String = "menuItem/$itemId"
    fun newMealRecord(merchantId: String): String = "meal/new?merchantId=$merchantId"
    fun newUnboundMealRecord(): String = MEAL_NEW_UNBOUND
    fun editMealRecord(recordId: String, merchantId: String?): String =
        if (merchantId.isNullOrBlank()) "meal/$recordId/edit" else "meal/$recordId/edit?merchantId=$merchantId"
    fun newGroupActivity(): String = "groupbuy/new"
    fun groupActivityDetail(activityId: String): String = "groupbuy/$activityId"
    fun editGroupActivity(activityId: String): String = "groupbuy/$activityId/edit"
    fun priceCheckEdit(planId: String): String = "pricecheck/$planId/edit"
    fun mealCapture(uri: String): String = "capture/meal?uri=${Uri.encode(uri)}"

    fun groupCapture(uri: String): String = "capture/groupbuy?uri=${Uri.encode(uri)}"

    fun pantryImport(uri: String): String = "pantry/import?uri=${Uri.encode(uri)}"

    fun groupListImport(uri: String = "", merchantId: String = ""): String =
        "group-list/import?uri=${Uri.encode(uri)}&merchantId=${Uri.encode(merchantId)}"
}

// Tests observe the completed DSL before NavGraph indexes destinations by ID.
internal val LocalGraphObserver = staticCompositionLocalOf<((NavGraphBuilder, NavHostController) -> Unit)?> { null }

@Composable
fun CampusEatsApp(
    container: AppContainer,
    homeSlots: HomeScreenSlots? = null,
    merchantRecordsSlot: (@Composable (String) -> Unit)? = null,
    sharedText: String? = null,
    sharedImageUris: List<String> = emptyList(),
    openGroupActivityId: String? = null,
    openPurchaseAdvice: Boolean = false,
    openedRulePackUri: String? = null,
    onRulePackUriConsumed: () -> Unit = {},
    onSharedTextConsumed: () -> Unit = {},
    onSharedImagesConsumed: () -> Unit = {},
) {
    val externalReturn = rememberExternalReturnConfirmCoordinator(container.clock)
    CompositionLocalProvider(
        LocalCalendarPermission provides container.calendarPermissionPort,
        LocalExternalReturnConfirm provides externalReturn,
        com.campuseats.ui.home.LocalOnboardingLocations provides container.preferencesRepository.browseLocations,
    ) {
        ProvideFoodArt(container.preferencesRepository) {
            CampusEatsContent(container, homeSlots, merchantRecordsSlot, sharedText, sharedImageUris, openGroupActivityId, openPurchaseAdvice, openedRulePackUri, onRulePackUriConsumed, onSharedTextConsumed, onSharedImagesConsumed)
        }
    }
}

@Composable
private fun CampusEatsContent(
    container: AppContainer,
    homeSlots: HomeScreenSlots?,
    merchantRecordsSlot: (@Composable (String) -> Unit)?,
    sharedText: String?,
    sharedImageUris: List<String>,
    openGroupActivityId: String?,
    openPurchaseAdvice: Boolean,
    openedRulePackUri: String?,
    onRulePackUriConsumed: () -> Unit,
    onSharedTextConsumed: () -> Unit,
    onSharedImagesConsumed: () -> Unit,
) {
    CampusEatsTheme {
        val navController = rememberNavController()
        val graphObserver = LocalGraphObserver.current
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            runCatching { container.preferencesRepository.migrateLegacyDeliveryBlockKeywords() }
            runCatching { container.legacyGroupMigrator.migrate() }
            runCatching { container.legacyFavoriteMigrator.migrate() }
        }

        LaunchedEffect(openedRulePackUri) {
            if (openedRulePackUri != null) {
                navController.currentBackStackEntryFlow.first()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    if (navController.currentDestination?.route != AppRoutes.BACKUP) navController.navigate(AppRoutes.BACKUP)
                }
            }
        }

        var consumedAlertActivityId by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(openGroupActivityId) {
            val target = openGroupActivityId
            if (target != null && target != consumedAlertActivityId) {
                navController.currentBackStackEntryFlow.first()
                consumedAlertActivityId = target
                navController.navigate(AppRoutes.groupActivityDetail(target))
            }
        }

        val mealPrefillState = remember { mutableStateOf<MealRecordDraft?>(null) }

        fun showMessage(message: String) {
            scope.launch {
                snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            }
        }

        val mealSaved = com.campuseats.ui.meal.rememberMealListAction(container, snackbarHostState, ::showMessage)
        val calendar = rememberCalendarCoordinator(container, ::showMessage)

        // 智能捕获协调：分桶预填 / 纠偏条 / 类型选择条 / 面板与相机状态由宿主持有。
        val captureRoutes = remember {
            setOf(AppRoutes.GROUP_CAPTURE, AppRoutes.MEAL_CAPTURE, AppRoutes.SHARE_ORDER, AppRoutes.FAVORITES_IMPORT)
        }
        fun navigateCapture(route: String) {
            val previous = navController.currentDestination?.route
            navController.navigate(route) {
                if (previous != null && previous in captureRoutes) popUpTo(previous) { inclusive = true }
            }
        }
        val captureHost = rememberSmartCaptureHost(
            container = container,
            scope = scope,
            openPantry = { navigateCapture(AppRoutes.pantryImport(it)) },
            openGroupList = { navigateCapture(AppRoutes.groupListImport(it)) },
            onNavigate = { kind, input ->
                when (kind) {
                    CaptureKind.GROUP_BUY ->
                        navigateCapture(AppRoutes.groupCapture(input.imageUri.orEmpty()))
                    CaptureKind.MEAL ->
                        navigateCapture(AppRoutes.mealCapture(input.imageUri.orEmpty()))
                    CaptureKind.ORDER -> navigateCapture(AppRoutes.SHARE_ORDER)
                    CaptureKind.FAVORITES -> navigateCapture(AppRoutes.FAVORITES_IMPORT)
                }
            },
            onShowMessage = ::showMessage,
        )

        val activeMerchants by container.merchantRepository.observeMerchants()
            .collectAsState(initial = emptyList())
        val groups by container.merchantRepository.observeGroups()
            .collectAsState(initial = emptyList())

        val groupBuyActivities by remember {
            container.groupBuyRepository.observeActivities()
        }.collectAsState(initial = emptyList())
        val mealRecords by remember {
            container.mealRecordRepository.observeAllRecords()
        }.collectAsState(initial = emptyList())
        val todayEpochDay = container.clock.today().toEpochDay().toInt()
        val groupBuyOrders by remember {
            container.groupBuyOrderRepository.observeOrders()
        }.collectAsState(initial = emptyList())
        val takeoutOrders by remember {
            container.takeoutOrderRepository.observeActive()
        }.collectAsState(initial = emptyList())
        val ordersByActivity = remember(groupBuyOrders) {
            groupBuyOrders
                .groupBy { it.activityId }
                .mapValues { (_, list) ->
                    list.sortedWith(compareBy(nullsLast()) { it.shipDateEpochDay })
                }
        }
        val auditLogs by remember {
            container.captureAuditLogRepository.observeLogs()
        }.collectAsState(initial = emptyList())
        val inboxEntries by remember {
            container.durableInboxConsumerService.observeInbox()
        }.collectAsState(initial = emptyList())
        val aiAuditLogs by remember {
            container.aiEgressAuditRepository.observeLogs()
        }.collectAsState(initial = emptyList())
        val todayUsage by remember {
            container.aiTokenUsageRepository.observeTodayByModule()
        }.collectAsState(initial = emptyMap())
        val monthUsage by remember {
            container.aiTokenUsageRepository.observeMonthByModule()
        }.collectAsState(initial = emptyMap())
        val priceCheckPlans by remember {
            container.priceCheckPlanRepository.observePlans()
        }.collectAsState(initial = emptyList())
        val loadedPreferences by remember {
            container.preferencesRepository.observePreferences()
        }.collectAsState(initial = null)
        val preferences = loadedPreferences ?: UserPreferences()
        val onboardingDraft by remember(container) {
            container.preferencesRepository.observeOnboardingDraft()
        }.collectAsState(initial = null)
        val persistedMealTarget by remember(container) {
            container.preferencesRepository.observeMealTarget()
        }.collectAsState(initial = null)
        val resolvedMealTarget = MealTargetWindow.resolve(
            stored = persistedMealTarget,
            usualSlots = preferences.mealPlanning.usualMealSlots,
            today = todayEpochDay.toLong(),
        )
        var mealTargetEpochDay by rememberSaveable { mutableStateOf(resolvedMealTarget.epochDay) }
        var mealTargetSlot by rememberSaveable { mutableStateOf(resolvedMealTarget.slot) }
        // 持久化目标加载 / 偏好变更后，把回退后的日期与餐次同步到会话状态；过期目标不静默改选。
        LaunchedEffect(resolvedMealTarget.epochDay, resolvedMealTarget.slot) {
            mealTargetEpochDay = resolvedMealTarget.epochDay
            mealTargetSlot = resolvedMealTarget.slot
        }
        // 升级后种子新增默认词的一次性提示；确认后记录指纹，不再静默写入任何词表。
        var seedHintAcknowledged by remember { mutableStateOf(false) }
        val showNewSeedHint by produceState(
            initialValue = false,
            preferences.globalKeywords,
            seedHintAcknowledged,
        ) {
            value = !seedHintAcknowledged &&
                runCatching { container.preferencesRepository.shouldShowNewDefaultKeywordHint() }
                    .getOrDefault(false)
        }
        val notificationHealth by remember {
            container.preferencesRepository.observeNotificationHealth()
        }.collectAsState(initial = NotificationHealthStatus.EMPTY)
        val aiCredentialsConfigured = preferences.l2BaseUrl.isNotBlank() &&
            preferences.l2ModelName.isNotBlank() &&
            !container.l2SecretStore.read().isNullOrBlank()
        val visionDecision by produceState<VisionDecision?>(initialValue = null,
            preferences.aiVisionEnabled,
            preferences.aiTextParseEnabled,
            preferences.visionPrivacyAcknowledged,
            preferences.aiVisionEntryDismissed,
            preferences.l2BaseUrl,
            preferences.l2ModelName,
            aiCredentialsConfigured,
        ) {
            value = runCatching { container.visionEnvironmentResolver.current() }
                .map { VisionRecognitionPolicy.decideEntry(it) }
                .getOrNull()
        }
        val watchSources by remember {
            container.watchSourceRepository.observeAll()
        }.collectAsState(initial = emptyList())
        val upgrades = rememberSourceUpgrades(
            container, watchSources, groupBuyActivities, aiCredentialsConfigured, ::showMessage,
        )
        val deleteActivity = activityDeletionHandler(
            container, snackbarHostState, upgrades.hints, upgrades.upgrade, upgrades.dismiss,
        )
        val pickupPoints by remember {
            container.pickupPointRepository.observeAll()
        }.collectAsState(initial = emptyList())

        fun supportedPickupPoints(merchantId: String?): List<PickupPoint> =
            supportedPickupPointsFor(
                watchSources, pickupPoints, merchantId,
                merchant = activeMerchants.firstOrNull { it.merchant.id == merchantId }?.merchant,
            )

        // 定位活动归属的发团来源：多来源商家按关联入口名 / 活动摘要匹配，定位不到就当作没有记忆。
        fun pickupMemory(activity: GroupBuyActivity): ActivityPickupMemory? {
            val channels = activeMerchants.firstOrNull { it.merchant.id == activity.merchantId }
                ?.channels.orEmpty()
            val entry = activity.resolveChannelEntry(channels)
            return activityPickupMemory(
                watchSources = watchSources,
                merchantId = activity.merchantId,
                channelTexts = entry?.let { listOf(it.label, it.rawTarget) }.orEmpty(),
                summary = activity.summary,
            )
        }

        fun rememberedPickupPointId(merchantId: String?): String? =
            watchSources.filter { it.merchantId == merchantId }.singleOrNull()?.lastPickupPointId
                ?: groupBuyActivities.asSequence()
                    .filter { it.merchantId == merchantId && it.actualPickupPointId != null }
                    .maxByOrNull { it.updatedAtEpochMillis }?.actualPickupPointId

        suspend fun addPickupFavorite(name: String): PickupPoint? =
            runCatching {
                container.pickupPointRepository.addFavoritePoint(name.trim(), emptyList())
            }.getOrNull()
        var quickImportText by rememberSaveable { mutableStateOf<String?>(null) }
        var quickImportHint by rememberSaveable { mutableStateOf<ContextHint?>(null) }
        var mealMerchantPickerVisible by rememberSaveable { mutableStateOf(false) }
        var batteryOptimizationIgnored by remember {
            mutableStateOf(container.batteryOptimizationPort.isIgnoringBatteryOptimizations())
        }
        val refreshBatteryState = {
            batteryOptimizationIgnored = container.batteryOptimizationPort.isIgnoringBatteryOptimizations()
        }
        val keepAlivePending = !batteryOptimizationIgnored
        val receivedCodes = remember(sharedText) { sharedText?.let { com.campuseats.campus.shareCodes(it) }.orEmpty() }
        val inbox = container.shareInbox
        val queuedCodes by inbox.pending.collectAsState()
        var checkedStartupShares by rememberSaveable { mutableStateOf(false) }

        // 入站分享压在原目标上。只在冷启动恢复一次，避免离线失败后按返回又打开同一条。
        LaunchedEffect(queuedCodes, loadedPreferences != null, openedRulePackUri, receivedCodes) {
            if (openedRulePackUri != null) {
                checkedStartupShares = true
                return@LaunchedEffect
            }
            if (loadedPreferences == null) return@LaunchedEffect
            val entry = navController.currentBackStackEntryFlow.first()
            if (entry.destination.route == AppRoutes.CAMPUS_LISTS &&
                entry.arguments?.getString("section") == "receive"
            ) {
                checkedStartupShares = true
                return@LaunchedEffect
            }
            val startup = !checkedStartupShares
            if (!startup && preferences.mealPlanning.onboardingCompleted) return@LaunchedEffect
            val code = receivedCodes.singleOrNull()
                ?: inbox.opening?.takeIf { startup }
                ?: queuedCodes.singleOrNull()
                ?: if (startup && queuedCodes.isEmpty() && receivedCodes.isEmpty()) {
                    container.pendingShareCodes.entries().firstOrNull()
                } else null
            if (startup && code == null && container.pendingListImports.readyFile() != null &&
                navController.currentDestination?.route != AppRoutes.BACKUP
            ) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    navController.navigate(AppRoutes.BACKUP)
                }
            }
            checkedStartupShares = true
            if (code == null || com.campuseats.campus.parseShopCode(code) != code) return@LaunchedEffect

            inbox.open(code)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                navController.navigate(AppRoutes.campusListsSection("receive"))
                navController.currentBackStackEntry?.savedStateHandle?.set("onboarding_share_preview", true)
            }
        }
        val sharedCandidates = remember(sharedText, quickImportText) {
            if (quickImportText == null && receivedCodes.isNotEmpty()) return@remember emptyList()
            (quickImportText ?: sharedText)?.let { ShareTextParser.parse(it) } ?: emptyList()
        }

        val dailyHost = rememberDailyRecommendationHost(
            container = container,
            slot = mealTargetSlot,
            targetEpochDay = mealTargetEpochDay,
        )

        var showPoolRules by rememberSaveable { mutableStateOf(false) }

        val guide = rememberChannelGuideCoordinator(
            launcher = container.channelLauncher,
            preferences = container.preferencesRepository,
            scope = scope,
            onMessage = { showMessage(it) },
        )

        val purchaseHost = rememberPurchaseAdviceHost(
            container = container,
            onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onNavigateToMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
            onLaunchPreferred = { profile -> guide.launchPreferred(profile, skipGuide = preferences.copyGuideDirectJump) },
        )
        LaunchedEffect(openPurchaseAdvice) {
            if (openPurchaseAdvice) purchaseHost.open()
        }

        val ruleSyncFeedback = rememberRuleSyncFeedback(
            service = container.campusRuleSyncService,
            snackbarHostState = snackbarHostState,
            scope = scope,
            showMessage = ::showMessage,
            onOpenCreatorCenter = { navController.navigate(AppRoutes.campusLists(creator = true)) },
        )

        val watchSourceBinding = rememberWatchSourceBindingCoordinator(
            repository = container.watchSourceRepository,
            scope = scope,
            onMessage = { showMessage(it) },
            onShareableSaved = ruleSyncFeedback::onLocalSaved,
        )

        val provincePicker = rememberProvincePickerController(
            locator = container.provinceLocatorPort,
            preferences = container.preferencesRepository,
            scope = scope,
            onMessage = { showMessage(it) },
        )

        val pantryTracked = rememberPantryTrackedHost(
            container = container,
            merchants = activeMerchants,
            guide = guide,
            copyGuideDirectJump = preferences.copyGuideDirectJump,
            onMessage = { showMessage(it) },
            onPrefillMeal = { mealPrefillState.value = it },
            onNavigateToMealRecord = { merchantId ->
                if (merchantId != null) navController.navigate(AppRoutes.newMealRecord(merchantId))
                else navController.navigate(AppRoutes.newUnboundMealRecord())
            },
            onNavigateToMerchantDetail = { navController.navigate(AppRoutes.merchantDetail(it)) },
        )

        // 历史回看用名称索引：包含已归档商家，避免历史活动 / 订单 / 用餐记录显示「商家已删除」。
        val merchantNames by remember {
            container.merchantRepository.observeMerchantNameIndex()
        }.collectAsState(initial = emptyMap())

        // 首页「现在可订」：按当前可订状态汇总校园团餐，支持当天晚餐与次日午餐同时出现。
        val stageTime = rememberActivityStageTime(groupBuyActivities, container.clock)
        val homeBookableActivities = remember(groupBuyActivities, stageTime) {
            val zoneId = container.clock.zoneId()
            groupBuyActivities.filter { activity ->
                HomeGroupSummary.isHomeBookable(activity, stageTime, zoneId)
            }
        }
        val homeOnlineGroupBuyActivities = remember(groupBuyActivities, stageTime) {
            groupBuyActivities.filter { activity ->
                HomeGroupSummary.isHomeOnlineOverview(activity, stageTime, container.clock.zoneId())
            }.sortedBy { it.cutoffAtEpochMillis ?: Long.MAX_VALUE }
        }

        // 首页只统计需判断的场次，等待群里补充的活动留在开团管理。
        val homePendingVerificationActivities = remember(groupBuyActivities, stageTime) {
            val now = container.clock.nowEpochMillis()
            groupBuyActivities.filter { HomeGroupSummary.isHomePendingVerification(it, now, container.clock.zoneId()) }
        }

        val pendingPickupEntries = remember(groupBuyActivities, groupBuyOrders, merchantNames, pickupPoints) {
            HomeGroupSummary.pendingPickupEntries(
                activities = groupBuyActivities,
                orders = groupBuyOrders,
                merchantNames = merchantNames,
                pickupPoints = pickupPoints,
            )
        }

        val merchantActions = MerchantActions(container, scope, snackbarHostState, dailyHost, ::showMessage)
        val quickCreateMerchant = merchantActions.quickCreateMerchant
        val archiveMerchant = merchantActions.archiveMerchant
        val restoreArchivedMerchant = merchantActions.restoreArchivedMerchant
        val batchDeleteMerchants = merchantActions.batchDeleteMerchants
        val recentMerchantIds = remember(groupBuyActivities) {
            groupBuyActivities
                .sortedByDescending { it.updatedAtEpochMillis }
                .map { it.merchantId }
                .distinct()
        }
        val existingActivityTags = remember(groupBuyActivities) {
            groupBuyActivities.flatMap { it.tags }.distinct()
        }

        // 系统分享文本：先展示内容预览与适用用途，由用户指定或主动触发智能判断。
        LaunchedEffect(sharedText) {
            if (!sharedText.isNullOrBlank()) {
                if (receivedCodes.isNotEmpty()) container.shareInbox.offer(receivedCodes)
                else captureHost.receiveSharedText(sharedText)
                onSharedTextConsumed()
            }
        }
        val incomingSharedUris = remember(sharedImageUris) {
            sharedImageUris.filter { it.isNotBlank() }.distinct()
        }
        // 系统分享图片：先展示内容预览与适用用途，由用户指定或主动触发智能判断。
        LaunchedEffect(incomingSharedUris) {
            if (incomingSharedUris.isNotEmpty()) {
                captureHost.receiveSharedImages(incomingSharedUris)
                onSharedImagesConsumed()
            }
        }

        AppUpdateLaunchEffect(container.appUpdateService)

        val pickers = rememberImportPickers(captureHost, navController)

        // 冷启动导群向导：候选合并 / 勾选归属 / 批量建源确认状态由宿主持有。
        val wizardHost = rememberNotificationSourceWizardHost(
            container = container,
            scope = scope,
            activeMerchants = activeMerchants,
            auditLogs = auditLogs,
            watchSources = watchSources,
            preferences = preferences,
            onQuickCreateMerchant = quickCreateMerchant,
            onOpenScreenshotImport = pickers.pickGroupList,
            onShowMessage = ::showMessage,
            onOpenScopedScreenshotImport = { merchantId ->
                navController.navigate(AppRoutes.groupListImport(merchantId = merchantId))
            },
        )

        // L2 手动辅助解析状态：未触发时零外网请求；草稿只回填确认表单，不静默写库。
        val mealAssistState = remember { mutableStateOf<MealL2AssistUi>(MealL2AssistUi.Idle) }

        val groupSlots = rememberGroupBuyHomeSlots(
            container = container,
            navController = navController,
            scope = scope,
            showMessage = ::showMessage,
            guide = guide,
            preferences = preferences,
            visionDecision = visionDecision,
            merchantNames = merchantNames,
            todayEpochDay = todayEpochDay,
            pantryTracked = pantryTracked,
            quickCreateMerchant = quickCreateMerchant,
            calendar = calendar,
            groupBuyActivities = groupBuyActivities,
            ordersByActivity = ordersByActivity,
            recentMerchantIds = recentMerchantIds,
            stageTime = stageTime,
            auditLogs = auditLogs,
            watchSources = watchSources,
            upgrades = upgrades,
            pickupPoints = pickupPoints,
            pickupMemory = ::pickupMemory,
            rememberedPickupPointId = ::rememberedPickupPointId,
            deleteActivity = deleteActivity,
            mealPrefillState = mealPrefillState,
            captureHost = captureHost,
        )
        val defaultSlots = rememberDefaultHomeSlots(
            container = container,
            navController = navController,
            scope = scope,
            showMessage = ::showMessage,
            guide = guide,
            preferences = preferences,
            visionDecision = visionDecision,
            merchantNames = merchantNames,
            todayEpochDay = todayEpochDay,
            mealTargetEpochDay = mealTargetEpochDay,
            mealTargetSlot = mealTargetSlot,
            mealTargetOutOfRange = resolvedMealTarget.wasOutOfRange,
            onMealTargetDateChange = { selected ->
                mealTargetEpochDay = selected
                scope.launch { container.preferencesRepository.setMealTarget(selected, mealTargetSlot) }
            },
            onMealTargetSlotChange = { slot ->
                mealTargetSlot = slot
                scope.launch { container.preferencesRepository.setMealTarget(mealTargetEpochDay, slot) }
            },
            pantryTracked = pantryTracked,
            quickCreateMerchant = quickCreateMerchant,
            groupSlots = groupSlots,
            dailyHost = dailyHost,
            purchaseHost = purchaseHost,
            activeMerchants = activeMerchants,
            groups = groups,
            priceCheckPlans = priceCheckPlans,
            keepAlivePending = keepAlivePending,
            refreshBatteryState = refreshBatteryState,
            onPickImage = pickers.pickImage,
            onQuickImport = { quickImportHint = ContextHint.FAVORITES },
            restoreArchivedMerchant = restoreArchivedMerchant,
            batchDeleteMerchants = batchDeleteMerchants,
            onPickFavorites = pickers.pickFavorites,
            onPickGroupList = pickers.pickGroupList,
            onOpenPoolRules = { showPoolRules = true },
            captureHost = captureHost,
            onPrefillMeal = { mealPrefillState.value = it },
        )
        val currentHomeSlots by rememberUpdatedState(homeSlots ?: defaultSlots)

        val scenes = preferences.mealPlanning.enabledScenes
        SmartCaptureDialogs(
            scenes = scenes,
            captureHost = captureHost,
            quickImportHint = quickImportHint,
            onHintChange = { quickImportHint = it },
            onCreateManually = { navController.navigate(AppRoutes.newMerchant(SupplyMode.DELIVERY)) },
            onNavigateCapture = ::navigateCapture,
        )
        ProvincePickerDialogHost(provincePicker)

        guide.Dialog()

        if (purchaseHost.dialogOpen) {
            PurchaseAdviceSheet(
                host = purchaseHost,
                onOpenActivity = { id ->
                    purchaseHost.dismiss()
                    navController.navigate(AppRoutes.groupActivityDetail(id))
                },
                onDismiss = { purchaseHost.dismiss() },
            )
        }

        NotificationSourceWizardHost(wizardHost)

        if (showPoolRules) {
            PoolRulesHost(container, scope, dailyHost, preferences) { showPoolRules = false }
        }

        fun openMealPicker() {
            mealMerchantPickerVisible = true
        }

        fun acknowledgeSeedHint() {
            seedHintAcknowledged = true
        }

        val calendarBrowseState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        fun NavGraphBuilder.registerDestinations() {
            composable(AppRoutes.HOME) {
                val connected by container.notificationListenerConnectionController.connectionState.collectAsState()
                if (loadedPreferences == null || !checkedStartupShares) return@composable
                val firstSteps = rememberFirstSteps(
                    container, scope, preferences.mealPlanning.onboardingCompleted, activeMerchants,
                    hasRecords = mealRecords.isNotEmpty() || groupBuyActivities.isNotEmpty() ||
                        pantryTracked.stock.isNotEmpty() || pantryTracked.depleted.isNotEmpty(),
                    monitoring = connected && watchSources.any { it.enabled },
                    showMessage = ::showMessage,
                )
                var pendingShareCount by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(Unit) {
                    pendingShareCount = runCatching { container.pendingListImports.entries().size + container.pendingShareCodes.entries().size }.getOrDefault(0)
                }
                if (!preferences.mealPlanning.onboardingCompleted && !firstSteps.welcome) return@composable
                HomeScreen(
                    startupPending = firstSteps.next,
                    listenerConnected = connected,
                    onStartupDismiss = firstSteps.dismiss,
                    onStartupMeal = { navController.navigate(AppRoutes.newUnboundMealRecord()) },
                    onStartupBind = wizardHost::open,
                    onStartupGroup = { navController.navigate(firstSteps.groupRoute) },
                    listenerNeedsRepair = !connected && watchSources.any { it.enabled },
                    merchants = activeMerchants,
                    slots = currentHomeSlots,
                    onOpenMerchants = { navController.navigate(AppRoutes.MERCHANTS) },
                    onCreateMerchant = { mode -> navController.navigate(AppRoutes.newMerchant(mode)) },
                    onOpenMerchantDetail = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                    onLaunchPreferred = { profile -> guide.launchPreferred(profile, skipGuide = preferences.copyGuideDirectJump) },
                    onEditMerchant = { id -> navController.navigate(AppRoutes.merchantEdit(id)) },
                    onOpenBackup = { navController.navigate(AppRoutes.BACKUP) },
                    onOpenCampusLists = { navController.navigate(AppRoutes.campusListsSection("discover")) },
                    onOpenCreator = { navController.navigate(AppRoutes.campusListsSection("create")) },
                    onOpenContactReport = { navController.navigate(AppRoutes.CONTACT_REPORT) },
                    onOpenContactExtraction = { navController.navigate(AppRoutes.CONTACT_EXTRACTION) },
                    onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                    onOpenNotifySettings = { navController.navigate(AppRoutes.SETTINGS_NOTIFY) },
                    onOpenPickupPoints = { navController.navigate(AppRoutes.SETTINGS_PICKUP_POINTS) },
                    onOpenScheduleReminder = { navController.navigate(AppRoutes.SETTINGS_SCHEDULE) },
                    mealPlanningPreferences = preferences.mealPlanning,
                    onHomeSectionUse = { section ->
                        scope.launch { container.preferencesRepository.recordHomeSectionUse(section) }
                    },
                    mealTargetEpochDay = mealTargetEpochDay,
                    mealTargetSlot = mealTargetSlot,
                    onMealTargetDateChange = { selected ->
                        mealTargetEpochDay = selected
                        scope.launch { container.preferencesRepository.setMealTarget(selected, mealTargetSlot) }
                    },
                    onMealTargetSlotChange = { slot ->
                        mealTargetSlot = slot
                        scope.launch { container.preferencesRepository.setMealTarget(mealTargetEpochDay, slot) }
                    },
                    mealPlanningOnboardingPending = firstSteps.welcome,
                    onFinishMealPlanningOnboarding = { value ->
                        firstSteps.configure(value)
                        scope.launch { container.preferencesRepository.saveOnboardingDraft(null) }
                    },
                    onOpenMealPlanningPreferences = { navController.navigate(AppRoutes.MEAL_PLANNING_PREFERENCES) },
                    onSkipMealPlanningOnboarding = {
                        firstSteps.skip()
                        scope.launch { container.preferencesRepository.saveOnboardingDraft(null) }
                    },
                    onboardingDraft = onboardingDraft,
                    pendingShareCount = pendingShareCount,
                    onPendingShares = { navController.navigate(AppRoutes.campusListsSection("imported")) },
                    onSaveOnboardingDraft = { draft ->
                        scope.launch { container.preferencesRepository.saveOnboardingDraft(draft) }
                    },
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
                    keepAlivePending = keepAlivePending,
                    defaultProvince = preferences.defaultProvince,
                    copyGuideDirectJump = preferences.copyGuideDirectJump,
                    onToggleCopyGuideDirectJump = { enabled ->
                        scope.launch { container.preferencesRepository.setCopyGuideDirectJump(enabled) }
                    },
                    onResetCopyGuideDirectJump = {
                        scope.launch { container.preferencesRepository.setCopyGuideDirectJump(false) }
                    },
                    onOpenProvince = {
                        provincePicker.open(preferences.defaultProvince)
                    },
                    onOpenMealLedger = { navController.navigate(AppRoutes.MEAL_LEDGER) },
                    onPickCaptureImage = pickers.pickForPurpose,
                    onCaptureCamera = { captureHost.launchCameraCapture() },
                    onPasteCaptureText = { quickImportHint = ContextHint.NONE },
                    onOpenPoolRules = { showPoolRules = true },
                    pantryUrgent = pantryTracked.urgent,
                    pantryStock = pantryTracked.stock,
                    pantryMerchantNames = activeMerchants.associate { it.merchant.id to it.merchant.name },
                    todayEpochDay = todayEpochDay,
                    zoneId = container.clock.zoneId(),
                    nowEpochMillis = container.clock.nowEpochMillis(),
                    bookableActivities = homeBookableActivities,
                    onlineGroupBuyActivities = homeOnlineGroupBuyActivities,
                    pendingVerificationActivities = homePendingVerificationActivities,
                    pendingReceipts = pendingReceiptContent(
                        groupBuyActivities, groupBuyOrders, pantryTracked.importedOrderIds, merchantNames,
                        container.groupBuyOrderRepository, ::showMessage,
                    ) { navController.navigate(AppRoutes.groupActivityDetail(it)) },
                    pendingPickupEntries = pendingPickupEntries,
                    takeoutOrders = takeoutOrders,
                    onMarkTakeoutPickedUp = { orderId ->
                        scope.launch {
                            runCatching { container.takeoutOrderRepository.confirmPickedUp(orderId) }
                                .onSuccess { showMessage("已标记取走") }
                                .onFailure { showMessage(it.message ?: "操作失败") }
                        }
                    },
                    onConfirmTakeoutOwnMeal = { orderId ->
                        scope.launch {
                            try {
                                com.campuseats.ui.home.confirmTakeoutMeal(
                                    container, orderId, StoredMealTarget(mealTargetEpochDay, mealTargetSlot),
                                    preferences.mealPlanning.usualMealSlots, todayEpochDay.toLong(),
                                )?.let { next ->
                                    mealTargetEpochDay = next.epochDay
                                    mealTargetSlot = next.slot
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                showMessage(e.message ?: "操作失败")
                            }
                        }
                    },
                    onMarkTakeoutOtherPerson = { orderId ->
                        scope.launch {
                            runCatching { container.takeoutOrderRepository.markOtherPerson(orderId) }
                                .onFailure { showMessage(it.message ?: "操作失败") }
                        }
                    },
                    onMarkTakeoutDrink = { orderId ->
                        scope.launch {
                            runCatching { container.takeoutOrderRepository.markDrink(orderId) }
                                .onFailure { showMessage(it.message ?: "操作失败") }
                        }
                    },
                    homeMerchantNames = merchantNames,
                    mealRecords = mealRecords,
                    direct = pantryTracked.purchases,
                    purchaseOrders = groupBuyOrders,
                    purchaseStock = pantryTracked.stock + pantryTracked.depleted,
                    onOpenGroupActivity = { activity ->
                        navController.navigate(AppRoutes.groupActivityDetail(activity.id))
                    },
                    onCompleteCampusActivity = { activityId ->
                        scope.launch {
                            runCatching { container.groupBuyRepository.completeCampusActivity(activityId) }
                                .onSuccess {
                                    container.groupBuyReminderScheduler.onActivityDismissed(activityId)
                                    showMessage("已取餐，本场结束")
                                }
                                .onFailure { showMessage(it.message ?: "结束失败") }
                        }
                    },
                    pickupPointName = { id -> pickupPoints.find { it.id == id }?.name },
                )
            }

            // Keep these segments interleaved: static paths must precede ID routes.
            // Providers defer snapshot reads until the destination is composed.
            merchantDestinations(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                snackbarHostState = snackbarHostState,
                captureHost = captureHost,
                currentActiveMerchants = { activeMerchants },
                currentGroups = { groups },
                currentPreferences = { preferences },
                guide = guide,
                currentGroupBuyActivities = { groupBuyActivities },
                ordersByActivity = ordersByActivity,
                currentPickupPoints = { pickupPoints },
                addPickupFavorite = ::addPickupFavorite,
                quickCreateMerchant = quickCreateMerchant,
                pantryTracked = pantryTracked,
                dailyHost = dailyHost,
                watchSourceBinding = watchSourceBinding,
                currentWatchSources = { watchSources },
                upgrades = upgrades,
                aiCredentialsConfigured = aiCredentialsConfigured,
                todayEpochDay = todayEpochDay,
                archiveMerchant = archiveMerchant,
                restoreArchivedMerchant = restoreArchivedMerchant,
                batchDeleteMerchants = batchDeleteMerchants,
                merchantRecordsSlot = merchantRecordsSlot,
                onPickFavorites = pickers.pickFavorites,
                onPickGroupList = pickers.pickGroupList,
                currentFavoritesImportUris = pickers.currentFavoritesImportUris,
onShareableSaved = ruleSyncFeedback::onLocalSaved,
                onOpenSourceWizardForMerchant = wizardHost::openForMerchant,
                onOpenScopedGroupListImport = { merchantId ->
                    navController.navigate(AppRoutes.groupListImport(merchantId = merchantId))
                },
                currentVisionDecision = { visionDecision },
                onPrefillMeal = { mealPrefillState.value = it },
            )

            placeDestinations(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                onPrefillMeal = { mealPrefillState.value = it },
                onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
            )

            mealDestinations(
                container = container,
                navController = navController,
                scope = scope,
                onMealSaved = { mealSaved(it, merchantNames) },
                showMessage = ::showMessage,
                currentActiveMerchants = { activeMerchants },
                currentVisionDecision = { visionDecision },
                quickCreateMerchant = quickCreateMerchant,
                currentMealRecords = { mealRecords },
                currentMerchantNames = { merchantNames },
                prefill = mealPrefillState,
                assist = mealAssistState,
                dailyHost = dailyHost,
                captureHost = captureHost,
                onCreateRecord = ::openMealPicker,
            )

            groupCaptureDestination(
                currentMerchants = { activeMerchants },
                currentVisionDecision = { visionDecision },
                quickCreate = quickCreateMerchant,
                pickupPoints = ::supportedPickupPoints,
                addPickup = ::addPickupFavorite,
                showMessage = ::showMessage,
                container = container,
                navController = navController,
                captureHost = captureHost,
            )

            shareImportDestination(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                currentActiveMerchants = { activeMerchants },
                sharedText = (quickImportText ?: sharedText.takeIf { receivedCodes.isEmpty() }).orEmpty(),
                sharedCandidates = sharedCandidates,
            )

            shareOrderDestination(
                container = container,
                navController = navController,
                captureHost = captureHost,
                currentPreferences = { preferences },
                currentVisionDecision = { visionDecision },
                calendar = calendar,
                currentGroupBuyActivities = { groupBuyActivities },
                currentMerchantNames = { merchantNames },
            )

            pantryImportDestination(
                container = container,
                navController = navController,
                showMessage = ::showMessage,
                currentActiveMerchants = { activeMerchants },
                currentVisionDecision = { visionDecision },
                quickCreateMerchant = quickCreateMerchant,
                todayEpochDay = todayEpochDay,
            )

            groupListImportDestination(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                currentActiveMerchants = { activeMerchants },
                currentPreferences = { preferences },
                currentVisionDecision = { visionDecision },
                quickCreateMerchant = quickCreateMerchant,
                currentWatchSources = { watchSources },
            )

            settingsDestinations(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                dailyHost = dailyHost,
                currentPreferences = { preferences },
                currentAiAuditLogs = { aiAuditLogs },
                currentTodayUsage = { todayUsage },
                currentMonthUsage = { monthUsage },
                currentWatchSources = { watchSources },
                openedRulePackUri = openedRulePackUri,
                onRulePackUriConsumed = onRulePackUriConsumed,
            )

            notificationSettingsDestination(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                watchSourceBinding = watchSourceBinding,
                currentPreferences = { preferences },
                currentActiveMerchants = { activeMerchants },
                currentPickupPoints = { pickupPoints },
                currentWatchSources = { watchSources },
                currentAuditLogs = { auditLogs },
                currentInboxEntries = { inboxEntries },
                currentNotificationHealth = { notificationHealth },
                batteryOptimizationIgnored = { batteryOptimizationIgnored },
                refreshBatteryState = refreshBatteryState,
                onOpenSourceWizard = wizardHost::open,
                onOpenScreenshotImport = pickers.pickGroupList,
                onShareableSaved = ruleSyncFeedback::onLocalSaved,
            )

            scheduleAndPreferenceDestinations(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                purchaseHost = purchaseHost,
                currentPreferences = { preferences },
                currentActiveMerchants = { activeMerchants },
                currentGroups = { groups },
                currentPickupPoints = { pickupPoints },
                currentPriceCheckPlans = { priceCheckPlans },
                showNewSeedHint = { showNewSeedHint },
                acknowledgeSeedHint = ::acknowledgeSeedHint,
                onShareableSaved = ruleSyncFeedback::onLocalSaved,
            )

            groupCalendarDestination(
                container, navController, calendarBrowseState,
                activities = { groupBuyActivities },
                orders = { groupBuyOrders },
                names = { merchantNames },
                merchants = { activeMerchants },
                stageTime = { stageTime },
            )
            groupActivityDestinations(
                container = container,
                navController = navController,
                scope = scope,
                showMessage = ::showMessage,
                currentActiveMerchants = { activeMerchants },
                currentPreferences = { preferences },
                currentVisionDecision = { visionDecision },
                guide = guide,
                calendar = calendar,
                ordersByActivity = ordersByActivity,
                currentMerchantNames = { merchantNames },
                currentPickupPoints = { pickupPoints },
                addPickupFavorite = ::addPickupFavorite,
                quickCreateMerchant = quickCreateMerchant,
                pantryTracked = pantryTracked,
                supportedPickupPoints = ::supportedPickupPoints,
                rememberedPickupPointId = ::rememberedPickupPointId,
                pickupMemory = ::pickupMemory,
                recentMerchantIds = recentMerchantIds,
                existingActivityTags = existingActivityTags,
                deleteActivity = deleteActivity,
                onLogMeal = { draft ->
                    mealPrefillState.value = draft
                    draft.merchantId?.let { navController.navigate(AppRoutes.newMealRecord(it)) }
                },
            )

            graphObserver?.invoke(this, navController)
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0.dp),
            snackbarHost = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    SwipeDismissSnackbarHost(hostState = snackbarHostState)
                }
            },
        ) { outerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(outerPadding),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    val currentEntry by navController.currentBackStackEntryAsState()
                    val inCapture = currentEntry?.destination?.route in captureRoutes
                    com.campuseats.ui.settings.ShareInboxHost(
                        container,
                        safe = currentEntry?.destination?.route in setOf(AppRoutes.HOME, AppRoutes.MERCHANTS) &&
                            !mealMerchantPickerVisible &&
                            captureHost.task.status == null && openedRulePackUri == null && sharedImageUris.isEmpty(),
                        snackbar = snackbarHostState,
                    ) { navController.navigate(AppRoutes.campusListsSection("receive")) }
                    com.campuseats.ui.capture.CaptureProgress(captureHost.task) {
                        navController.navigate(AppRoutes.newUnboundMealRecord())
                    }
                    if (captureHost.task.status == null && inCapture && !captureHost.captureKindPickerOpen && captureHost.pendingCaptureInput != null) {
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                        ) {
                            androidx.compose.material3.TextButton(
                                onClick = captureHost::changePurpose,
                                modifier = Modifier.testTag("capture_change_purpose"),
                            ) { androidx.compose.material3.Text("认错了？换用途") }
                        }
                    }
                    if (inCapture && !captureHost.captureKindPickerOpen && captureHost.task.status == null) captureHost.captureRedirect?.let { redirect ->
                        CaptureRedirectBanner(
                            redirect = redirect,
                            onSwitchBack = { redirect.originalHint.asKind()?.let { captureHost.recaptureAs(it) } },
                            onDismiss = captureHost::dismissRedirect,
                        )
                    }
                    CompositionLocalProvider(LocalGroupCalendarNavigator provides { online ->
                        navController.navigate("${AppRoutes.GROUP_CALENDAR}?preferOnline=$online")
                    }) {
                        NavHost(
                            navController = navController,
                            startDestination = AppRoutes.HOME,
                            modifier = Modifier.weight(1f),
                        ) {
                            registerDestinations()
                        }
                    }
                    // 自动打开的分享从系统返回直接回到原目标，与接收页顶部返回一致。
                    androidx.activity.compose.BackHandler(
                        enabled = currentEntry?.savedStateHandle?.get<Boolean>("onboarding_share_preview") == true,
                    ) {
                        navController.popBackStack()
                    }
                    androidx.activity.compose.BackHandler(
                        enabled = captureHost.task.status != null && !captureHost.task.minimized,
                        onBack = captureHost.task::cancel,
                    )
                }

                if (mealMerchantPickerVisible) {
                    MerchantPickerSheet(
                        merchants = activeMerchants,
                        selectedMerchantId = null,
                        onSelect = { merchantId ->
                            mealMerchantPickerVisible = false
                            navController.navigate(AppRoutes.newMealRecord(merchantId))
                        },
                        onDismiss = { mealMerchantPickerVisible = false },
                        quickCreate = quickCreateMerchant,
                        tagPrefix = "meal_merchant_picker",
                        title = "这餐吃的是哪家？",
                        onSkip = {
                            mealMerchantPickerVisible = false
                            navController.navigate(AppRoutes.newUnboundMealRecord())
                        },
                    )
                }
                LocalExternalReturnConfirm.current?.let { returnConfirm ->
                    ExternalReturnConfirmHost(
                        coordinator = returnConfirm, activities = groupBuyActivities, pickupPoints = pickupPoints,
                        supportedPointsFor = { supportedPickupPoints(it.merchantId) }, rememberedPointIdFor = { pickupMemory(it)?.lastPickupPointId },
                        onJoinCampus = { target, pointId, note -> runCatching { container.groupBuyRepository.joinCampusActivity(target.id, pointId, note, pickupMemory(target)?.sourceId); Unit } },
                        onUndoCampusJoin = { snapshot -> runCatching { container.groupBuyRepository.undoCampusJoin(snapshot); Unit } },
                        onShowMessage = ::showMessage, modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}
