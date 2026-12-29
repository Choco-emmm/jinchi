package com.campuseats.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.campuseats.core.AppContainer
import com.campuseats.core.ChannelLaunchStatus
import com.campuseats.core.VisionDecision
import com.campuseats.recommend.MealAiDeck
import com.campuseats.recommend.MealAiOption
import com.campuseats.recommend.MealAiTarget
import com.campuseats.recommend.MealCompareContext
import com.campuseats.recommend.RecommendationSource
import com.campuseats.reminder.PriceCheckChainLauncher
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.MealPlanningSource
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealTargetWindow
import com.campuseats.storage.BookingState
import com.campuseats.storage.ChangeEvidenceSource
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.TentativeMeal
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.capture.ContextHint
import com.campuseats.storage.PantryImportRow
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferences
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.capture.EatQuickCaptureBar
import com.campuseats.ui.capture.SmartCaptureHostState
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.campuseats.ui.eat.DailyRecommendationHost
import com.campuseats.ui.eat.DailyRecommendationSection
import com.campuseats.ui.eat.MealDeck
import com.campuseats.ui.eat.PantryEatConfirmDialog
import com.campuseats.ui.eat.WhatToEatSection
import com.campuseats.ui.eat.mealAlternativeKeysForTarget
import com.campuseats.ui.groupbuy.GroupBuyHomeSlots
import com.campuseats.ui.groupbuy.UrgentGroupMealBanner
import com.campuseats.ui.merchant.MerchantManagementTab
import com.campuseats.ui.pantry.PantryConsumeResultBar
import com.campuseats.ui.pantry.PantryEditorDialog
import com.campuseats.ui.pantry.PantryScreenshotImportDialog
import com.campuseats.ui.pantry.PantryTabContent
import com.campuseats.ui.pantry.PantryTrackedHost
import com.campuseats.ui.place.PlaceListScreen
import com.campuseats.ui.pricecheck.PriceCheckSection
import com.campuseats.ui.purchase.PurchaseAdviceHostState
import com.campuseats.ui.purchase.PurchaseAdviceTopBarAction
import com.campuseats.ui.settings.KeepAliveHintBar
import com.campuseats.ui.taste.TasteProfileEntryCard
import com.campuseats.ui.update.HomeUpdateBanner
import com.campuseats.ui.update.ProfileUpdateAutoPrompt
import com.campuseats.ui.update.ProfileUpdateEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberDefaultHomeSlots(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    guide: ChannelGuideCoordinator,
    preferences: UserPreferences,
    visionDecision: VisionDecision?,
    merchantNames: Map<String, String>,
    todayEpochDay: Int,
    mealTargetEpochDay: Long,
    mealTargetSlot: MealSlot,
    mealTargetOutOfRange: Boolean = false,
    onMealTargetDateChange: (Long) -> Unit = {},
    onMealTargetSlotChange: (MealSlot) -> Unit = {},
    pantryTracked: PantryTrackedHost,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    groupSlots: GroupBuyHomeSlots,
    dailyHost: DailyRecommendationHost,
    purchaseHost: PurchaseAdviceHostState,
    activeMerchants: List<MerchantProfile>,
    groups: List<CustomGroup>,
    priceCheckPlans: List<PriceCheckPlan>,
    keepAlivePending: Boolean,
    refreshBatteryState: () -> Unit,
    onPickImage: () -> Unit,
    onQuickImport: () -> Unit,
    restoreArchivedMerchant: (String) -> Unit,
    batchDeleteMerchants: (List<String>) -> Unit = {},
    onPickFavorites: () -> Unit,
    onPickGroupList: () -> Unit,
    onOpenPoolRules: () -> Unit,
    captureHost: SmartCaptureHostState,
    onPrefillMeal: (MealRecordDraft) -> Unit = {},
): HomeScreenSlots {
    val urgentActivities by remember {
        container.groupBuyRepository.observeUrgentActivities()
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    // 只在确实有更新横幅可展示时才发射 slot，避免首页空条目产生额外顶部间距。
    val updateState by container.appUpdateService.state.collectAsStateWithLifecycle()

    val chainLauncher = remember {
        PriceCheckChainLauncher(container.channelLauncher)
    }

    val decks = remember(todayEpochDay) { mutableMapOf<Pair<Long, MealSlot>, MealDeck>() }
    val allPlaces by remember(container) {
        container.placeRepository.observePlaces()
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val canteenPlaces = remember(allPlaces) {
        allPlaces.filter { it.kind == com.campuseats.storage.PlaceKind.CANTEEN }
    }
    val initializedCanteenDecks = remember(todayEpochDay) { mutableSetOf<Pair<Long, MealSlot>>() }
    var showMealTargetPicker by remember { mutableStateOf(false) }
    var writeListRequest by remember { mutableStateOf(0) }
    var consumedItems by remember { mutableStateOf(emptyList<PantryItem>()) }
    val consumedPantryNotice = consumedItems.lastOrNull()

    // 与囤货页一致：扣减结果浮条约 3.5 秒自动收起；新的扣减会重置计时。
    LaunchedEffect(consumedItems) {
        if (consumedPantryNotice != null) {
            delay(3_500)
            consumedItems = emptyList()
        }
    }

    val compareAiDeck = remember(todayEpochDay) { MealAiDeck { container.clock.nowEpochMillis() } }
    fun launchPlanChain(plan: PriceCheckPlan, merchants: List<MerchantProfile>) {
        val targets = merchants.filter { plan.includes(it) }
        if (targets.isEmpty()) {
            showMessage("这个计划还没有可查价的商家")
            return
        }
        scope.launch {
            val outcomes = chainLauncher.launchChain(
                targets,
                skipGuide = preferences.copyGuideDirectJump,
            )
            outcomes.firstOrNull { it.status == ChannelLaunchStatus.AWAITING_CONFIRMATION }
                ?.let { guide.presentOutcome(it) }
            showMessage("已按顺序拉起 ${targets.size} 家商家")
        }
    }

    fun logDishAlternativeMeal(alt: DishAlternative) {
        val draft = MealRecordDraft(
            merchantId = alt.merchantId,
            merchantNameSnapshot = alt.merchantName?.takeIf { alt.merchantId == null },
            itemNames = listOf(alt.dishName),
            stall = alt.stall,
        )
        onPrefillMeal(draft)
        if (alt.merchantId != null) {
            navController.navigate(AppRoutes.newMealRecord(alt.merchantId))
        } else {
            navController.navigate(AppRoutes.newUnboundMealRecord())
        }
    }

    /** 实际选定临时备选时可按快照保存商家，再把备选关联到新商家（不重复建店）。 */
    fun saveDishAlternativeMerchant(alt: DishAlternative) {
        val name = alt.merchantName?.trim()?.takeIf { it.isNotEmpty() }
            ?: alt.stall?.trim()?.takeIf { it.isNotEmpty() }
            ?: alt.canteen?.trim()?.takeIf { it.isNotEmpty() }
        if (name == null) {
            showMessage("这条备选没有可保存的商家名")
            return
        }
        val isCanteenLocation = !alt.canteen.isNullOrBlank() || !alt.stall.isNullOrBlank()
        scope.launch {
            runCatching {
                container.merchantRepository.createMerchant(
                    MerchantDraft(
                        name = name,
                        supplyMode = if (isCanteenLocation) SupplyMode.ON_SITE else SupplyMode.DELIVERY,
                        venueKind = if (isCanteenLocation) OnSiteKind.CANTEEN else null,
                        canteen = alt.canteen,
                        floor = alt.floor,
                        stall = alt.stall,
                        channels = emptyList(),
                    ),
                )
            }.onSuccess { created ->
                runCatching {
                    container.preferencesRepository.removeDishAlternative(alt)
                    container.preferencesRepository.addDishAlternative(
                        alt.copy(
                            merchantId = created.merchant.id,
                            merchantName = created.merchant.name,
                        ),
                    )
                }
                showMessage("已保存商家“${created.merchant.name}”")
            }.onFailure { showMessage(it.message ?: "保存商家失败") }
        }
    }

    fun eatPantryItem(item: PantryItem) {
        scope.launch {
            val consumed = pantryTracked.consumePantryAndAwait(item)
            if (!consumed) {
                showMessage("这批囤货已经吃完了")
                return@launch
            }
            consumedItems = consumedItems + item
        }
    }

    // 保活配置提示本会话内可关闭；底层状态完成后提示自动消失，重要异常（监听修复等）不走此提示。
    var keepAliveHintDismissed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(keepAlivePending) {
        if (!keepAlivePending) keepAliveHintDismissed = false
    }
    val keepAliveHintSlot: (@Composable () -> Unit)? = if (!keepAlivePending || keepAliveHintDismissed) {
        null
    } else {
        {
            KeepAliveHintBar(
                onOpenSettings = {
                    refreshBatteryState()
                    navController.navigate(AppRoutes.SETTINGS_NOTIFY)
                },
                onDismiss = { keepAliveHintDismissed = true },
            )
        }
    }

    // 首次真实捕获开团反馈（U06）：仅在真实通知首次新增开团后展示一次，展示即持久化防重复，活动已删则静默跳过。
    val firstCapturedState by remember(container) {
        container.preferencesRepository.observeFirstCapturedGroupBuy()
    }.collectAsStateWithLifecycle(initialValue = com.campuseats.storage.FirstCapturedGroupBuyState())
    var sessionFirstCaptureActivityId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(firstCapturedState.activityId, firstCapturedState.feedbackShown) {
        val pendingId = firstCapturedState.activityId
        if (pendingId != null && !firstCapturedState.feedbackShown && sessionFirstCaptureActivityId == null) {
            val loaded = container.groupBuyRepository.getActivity(pendingId)
            if (loaded != null) {
                sessionFirstCaptureActivityId = pendingId
            }
            container.preferencesRepository.markFirstCapturedGroupBuyFeedbackShown()
        }
    }
    val latchedFirstCaptureActivity by remember(container, sessionFirstCaptureActivityId) {
        val id = sessionFirstCaptureActivityId
        if (id == null) {
            kotlinx.coroutines.flow.flowOf(null)
        } else {
            container.groupBuyRepository.observeActivity(id)
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val firstCaptureFeedbackSlot: (@Composable () -> Unit)? =
        latchedFirstCaptureActivity?.let { activity ->
            val activityTitle = merchantNames[activity.merchantId]
                ?.takeIf { it.isNotBlank() }
                ?: activity.title()
            val slot: @Composable () -> Unit = {
                FirstCaptureFeedbackBanner(
                    activityTitle = activityTitle,
                    onViewActivity = {
                        sessionFirstCaptureActivityId = null
                        navController.navigate(AppRoutes.groupActivityDetail(activity.id))
                    },
                    onDismiss = {
                        sessionFirstCaptureActivityId = null
                    },
                )
            }
            slot
        }

    // 紧急截单条只在真有临期开团活动时占位，避免首页首屏留出空白条目。
    val urgentBannerSlot: (@Composable () -> Unit)? = if (urgentActivities.isEmpty()) {
        null
    } else {
        {
            UrgentGroupMealBanner(
                activities = urgentActivities,
                merchantNames = merchantNames,
                zoneId = container.clock.zoneId(),
                nowEpochMillis = container.clock.nowEpochMillis(),
                onClick = { activity ->
                    val profile = activeMerchants.firstOrNull { it.merchant.id == activity.merchantId }
                    if (profile != null) {
                        guide.launchPreferred(profile, skipGuide = preferences.copyGuideDirectJump)
                    } else {
                        showMessage("该商家已不存在")
                    }
                },
            )
        }
    }

    // 顶栏「+」入库：打开统一入库表单（表单内提供截图批量提取与手填），不再提供全局截图入库入口。
    var pantryManualImport by remember { mutableStateOf(false) }

    // 食品柜和翻牌共用确认后的结果。即使库存归零或翻牌已隐藏，仍可撤回。
    var editingStock by remember { mutableStateOf<PantryItem?>(null) }
    var eatingStock by remember { mutableStateOf<PantryItem?>(null) }
    editingStock?.let { item ->
        PantryEditorDialog(
            existing = item,
            merchants = activeMerchants,
            todayEpochDay = todayEpochDay,
            onDismiss = { editingStock = null },
            onSave = { draft ->
                val saved = container.pantryRepository.editStock(item, draft)
                editingStock = null
                showMessage("已更新“${saved.itemName}”")
            },
        )
    }
    eatingStock?.let { item ->
        PantryEatConfirmDialog(
            item = item,
            todayEpochDay = todayEpochDay,
            sourceName = merchantNames[item.merchantId],
            onDismiss = { eatingStock = null },
            onConfirm = {
                eatingStock = null
                eatPantryItem(item)
            },
        )
    }
    if (pantryManualImport) {
        PantryScreenshotImportDialog(
            merchants = activeMerchants,
            todayEpochDay = todayEpochDay,
            recognition = container.orderRecognitionService,
            photoPort = container.mealPhotoPort,
            visionDecision = visionDecision,
            onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onDismissVisionEntry = {
                scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
            },
            onDismiss = { pantryManualImport = false },
            onConfirm = { drafts ->
                val imported = container.pantryRepository.importPantryItems(drafts)
                showMessage("已入库 ${imported.size} 条囤货条目")
                pantryManualImport = false
            },
            onQuickCreateMerchant = quickCreateMerchant,
            initialImageUri = null,
            manual = pantryManualImport,
            initialRows = if (pantryManualImport) {
                listOf(
                    PantryImportRow(
                        name = "",
                        quantityText = "1",
                        unit = "份",
                        priceText = "",
                        storageType = PantryStorageType.FRIDGE,
                    ),
                )
            } else {
                emptyList()
            },
        )
    }

    val activities by remember(container) { container.groupBuyRepository.observeActivities() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val orders by remember(container) { container.takeoutOrderRepository.observeAll() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val stored by remember(container) { container.preferencesRepository.observeMealTarget() }
        .collectAsStateWithLifecycle(initialValue = null)
    var previousNight by rememberSaveable(todayEpochDay) { mutableStateOf(false) }
    var selectionVersion by rememberSaveable { mutableStateOf(0) }
    var choice by remember { mutableStateOf<TentativeMeal?>(null) }
    val changes = mutableListOf<com.campuseats.storage.ActivityChangeEvent>()
    val deliveries = mutableListOf<PickupDelivery>()
    if (MealPlanningScene.GROUP_BUYS in preferences.mealPlanning.enabledScenes) {
        for (activity in activities.filter(HomeGroupSummary::isPendingCampusPickup)) {
            androidx.compose.runtime.key(activity.id) {
                val history by remember(container) { container.groupBuyRepository.observeActivityChanges(activity.id) }
                    .collectAsStateWithLifecycle(initialValue = emptyList())
                changes.addAll(history)
                val merchant = activeMerchants.firstOrNull { it.merchant.id == activity.merchantId }?.merchant
                val school = preferences.preferredSchool?.trim()
                // 配送记录本身没有学校字段。场次商家的学校、校区必须与用户选择一致。
                if (!school.isNullOrBlank() && merchant != null && merchant.school?.trim() == school &&
                    merchant.campus.orEmpty().trim() == preferences.preferredCampus.orEmpty().trim()
                ) {
                    val events by remember(container) { container.groupBuyRepository.observeDeliveryEvents(activity.id) }
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    events.mapTo(deliveries) { PickupDelivery(it, confirmedOwnSchool = true) }
                }
            }
        }
    }
    var seenChanges by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val unread = changes.filter { it.evidenceSource == ChangeEvidenceSource.CAPTURED && it.id !in seenChanges }
    val dismissedAdvice by remember(container) {
        container.preferencesRepository.observeDismissedAdvice()
    }.collectAsStateWithLifecycle(initialValue = null)
    return HomeScreenSlots(
        dismissedAdvice = dismissedAdvice,
        onDismissAdvice = { id -> scope.launch { container.preferencesRepository.dismissAdvice(id) } },
        clock = container.clock,
        pickupEvidence = PickupEvidence(
            changes = changes,
            unreadChangeIds = unread.mapTo(mutableSetOf()) { it.id },
            deliveries = deliveries,
        ),
        takeoutPlatforms = preferences.takeoutEnabledPlatforms,
        interacting = { day, slot ->
            showMealTargetPicker || decks[day to slot]?.history?.isNotEmpty() == true
        },
        onCampusSelection = { previousNight = false; selectionVersion++ },
        previousNight = previousNight && MealSlot.LATE_NIGHT in preferences.mealPlanning.usualMealSlots,
        selectionVersion = selectionVersion,
        manualMealTarget = stored?.epochDay == mealTargetEpochDay && stored?.slot == mealTargetSlot,
        tentativeChoice = choice?.takeUnless { candidate ->
            activities.any { it.id == candidate.activityId && HomeGroupSummary.isPendingCampusPickup(it) }
        },
        completedMeals = activities.filter { it.isClosed && it.bookingState == BookingState.CLOSED },
        pickedUpOrders = orders.filter { it.status == TakeoutOrderStatus.PICKED_UP },
        onConfirmTarget = { id, day, slot ->
            scope.launch {
                try {
                    val confirmed = container.takeoutOrderRepository.confirmOwnMeal(id, day, slot)
                    if (confirmed?.advancesToNextMeal == true &&
                        confirmed.status != TakeoutOrderStatus.CANCELLED &&
                        day == mealTargetEpochDay &&
                        slot == mealTargetSlot
                    ) {
                        choice = null
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showMessage(e.message ?: "操作失败")
                }
            }
        },
        onReadPickup = { id ->
            seenChanges = ArrayList(seenChanges + unread.filter { it.activityId == id }.map { it.id })
        },
        firstCaptureFeedback = firstCaptureFeedbackSlot,
        pantryNotice = consumedPantryNotice?.let { current ->
            {
                PantryConsumeResultBar(
                    count = consumedItems.size,
                    item = current,
                    onUndo = {
                        scope.launch {
                            if (pantryTracked.undoConsumed(consumedItems)) {
                                consumedItems = emptyList()
                            } else {
                                showMessage("这次消耗已无法撤回")
                            }
                        }
                    },
                    onLogMeal = {
                        pantryTracked.logConsumed(consumedItems)
                        consumedItems = emptyList()
                    },
                    onDismiss = { consumedItems = emptyList() },
                )
            }
        },
        keepAliveHint = keepAliveHintSlot,
        updateBanner = if (updateState.bannerVisible && updateState.latest != null) {
            {
                HomeUpdateBanner(
                    service = container.appUpdateService,
                    onOpenUpdate = { navController.navigate(AppRoutes.UPDATE) },
                )
            }
        } else {
            null
        },
        profileUpdateEntry = {
            ProfileUpdateEntry(
                service = container.appUpdateService,
                onOpenUpdate = { navController.navigate(AppRoutes.UPDATE) },
            )
        },
        profileUpdatePrompt = {
            ProfileUpdateAutoPrompt(
                service = container.appUpdateService,
                installer = container.apkInstallerPort,
                onOpenBrowserDownload = { url ->
                    val outcome = container.externalLaunchPort.openUri(url)
                    if (outcome != com.campuseats.core.LaunchAttemptResult.LAUNCHED) {
                        showMessage("没有可用的浏览器，请手动复制下载地址")
                    }
                },
            )
        },
        tasteProfileEntry = {
            TasteProfileEntryCard(
                repository = container.tasteProfileRepository,
                service = container.tasteProfileService,
                onClick = { navController.navigate(AppRoutes.TASTE_PROFILE) },
            )
        },
        profile = preferences.localProfile,
        hideAmounts = preferences.hideAmounts,
        onOpenReview = { navController.navigate(AppRoutes.MEAL_REVIEW) },
        onOpenCalendar = { navController.navigate(AppRoutes.MEAL_CALENDAR) },
        onOpenOnboarding = { navController.navigate(AppRoutes.MEAL_PLANNING_PREFERENCES) },
        onSaveProfile = { value ->
            scope.launch { container.preferencesRepository.setLocalProfile(value) }
        },
        onToggleHideAmounts = { enabled ->
            scope.launch { container.preferencesRepository.setHideAmounts(enabled) }
        },
        myListsEntry = {
            ProfileEntryCard(
                title = "食单广场",
                description = "发现公开食单、已导入与关注作者",
                tag = "profile_my_lists",
                onClick = { navController.navigate(AppRoutes.campusLists()) },
            )
        },
        eatQuickCapture = {
            EatQuickCaptureBar(
                onPickImage = onPickImage,
                onQuickImport = onQuickImport,
            )
        },
        urgentBanner = urgentBannerSlot,
        priceCheckSection = {
            PriceCheckSection(
                plans = priceCheckPlans,
                zoneId = container.clock.zoneId(),
                nowEpochMillis = container.clock.nowEpochMillis(),
                onLaunchPlan = { plan -> launchPlanChain(plan, activeMerchants) },
                onOpenCoupon = { plan ->
                    val url = plan.couponUrl
                    if (url.isNullOrBlank()) {
                        showMessage("这个计划还没配置神券入口")
                    } else {
                        showMessage(container.channelLauncher.launchNoteUrl(url).message)
                    }
                },
            )
        },
        eatDecisionContent = { merchants, targetEpochDay, targetSlot ->
            val deckKey = targetEpochDay to targetSlot
            val deck = decks.getOrPut(deckKey) { MealDeck() }
            val savedSlotDefaultCanteens = preferences.mealPlanning.defaultCanteenIdsBySlot[targetSlot].orEmpty()
            LaunchedEffect(deckKey, savedSlotDefaultCanteens, canteenPlaces, activeMerchants) {
                if (deckKey !in initializedCanteenDecks && savedSlotDefaultCanteens.isNotEmpty()) {
                    val validIds = buildSet {
                        canteenPlaces.forEach { add(it.id) }
                        activeMerchants.filter {
                            it.merchant.supplyMode == SupplyMode.ON_SITE &&
                                it.merchant.venueKind == OnSiteKind.CANTEEN &&
                                it.merchant.placeId == null
                        }.forEach { add(it.merchant.id) }
                    }
                    val effective = savedSlotDefaultCanteens.intersect(validIds)
                    if (effective.isNotEmpty()) {
                        deck.filters = deck.filters.copy(canteenPlaceIds = effective)
                        initializedCanteenDecks += deckKey
                    } else if (validIds.isNotEmpty()) {
                        initializedCanteenDecks += deckKey
                    }
                }
            }
            val target = MealAiTarget(targetEpochDay, targetSlot)
            val latestTarget by rememberUpdatedState(target)
            val eatFilters = deck.filters
            val alternatives by remember(container) {
                container.preferencesRepository.observeMealAlternatives()
            }.collectAsStateWithLifecycle(initialValue = emptyList())
            val scopedAlternativeKeys = mealAlternativeKeysForTarget(
                alternatives, targetEpochDay, targetSlot,
            ).toSet()
            val dishAlternatives by remember(container) {
                container.preferencesRepository.observeDishAlternatives()
            }.collectAsStateWithLifecycle(initialValue = emptyList())
            val latestAlternativeKeys by rememberUpdatedState(scopedAlternativeKeys + deck.kept.map { it.profile.merchant.id to it.activityId })
            val recommendations = androidx.compose.runtime.key(eatFilters, targetEpochDay, targetSlot) {
                val flow = remember { container.recommendationService.observeRecommendations(eatFilters, targetEpochDay, targetSlot) }
                flow.collectAsStateWithLifecycle(initialValue = emptyList(), minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED).value
            }
            val pickupPoints by remember(container) { container.pickupPointRepository.observeAll() }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val pickupPointNames = pickupPoints.associate { it.id to it.name }
            val pickupLocations = activities.associate { activity ->
                activity.id to (activity.offeredPickupPointIds.mapNotNull(pickupPointNames::get).joinToString("、")
                    .ifBlank { activity.pickupPointRaw.orEmpty() })
            }.filterValues { it.isNotBlank() }
            val availableMealSlots = remember(preferences.mealPlanning.usualMealSlots, targetSlot) {
                MealTargetWindow.availableSlots(
                    usualSlots = preferences.mealPlanning.usualMealSlots,
                    activeSlot = targetSlot,
                )
            }
            WhatToEatSection(
                targetEpochDay = targetEpochDay,
                mealSlot = targetSlot,
                targetSelector = {
                    Box(Modifier.testTag("meal_target_selector")) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MealTargetButton(
                                label = HomeMeal(targetEpochDay, targetSlot).label(todayEpochDay.toLong()),
                                onClick = { showMealTargetPicker = true },
                            )
                            if (mealTargetOutOfRange) {
                                Text(
                                    "所选日期已超出可选范围，已回到今天",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (showMealTargetPicker) {
                            MealTargetPickerSheet(
                                title = "想选哪一餐？",
                                todayEpochDay = todayEpochDay.toLong(),
                                selected = HomeMeal(targetEpochDay, targetSlot),
                                availableSlots = availableMealSlots,
                                tagPrefix = "meal_target",
                                availableDays = if (MealSlot.LATE_NIGHT in availableMealSlots) {
                                    (todayEpochDay - 1L..todayEpochDay + 6L).toList()
                                } else null,
                                availableSlotsForDay = { day ->
                                    if (day < todayEpochDay) listOf(MealSlot.LATE_NIGHT) else availableMealSlots
                                },
                                onSelect = { picked ->
                                    selectionVersion++
                                    previousNight = picked.day < todayEpochDay
                                    if (!previousNight) {
                                        onMealTargetDateChange(picked.day)
                                        onMealTargetSlotChange(picked.slot)
                                    }
                                    showMealTargetPicker = false
                                },
                                onDismiss = { showMealTargetPicker = false },
                            )
                        }
                    }
                },
                recommendations = recommendations,
                groups = groups,
                filters = eatFilters,
                merchants = merchants,
                onEatPantry = ::eatPantryItem,
                onOpenPoolRules = onOpenPoolRules,
                onFiltersChange = { deck.filters = it },
                state = deck,
                zone = container.clock.zoneId(),
                alternatives = mealAlternativeKeysForTarget(alternatives, targetEpochDay, targetSlot),
                dishAlternatives = dishAlternatives.filter {
                    it.day == targetEpochDay && it.slot == targetSlot
                },
                onRemoveDishAlternative = { alt ->
                    scope.launch {
                        runCatching { container.preferencesRepository.removeDishAlternative(alt) }
                            .onFailure { showMessage("移除备选失败，请重试") }
                    }
                },
                onChooseDishAlternative = ::logDishAlternativeMeal,
                onSaveDishMerchant = ::saveDishAlternativeMerchant,
                onOpenDish = { dishName, merchantId ->
                    navController.navigate(AppRoutes.dishDetail(dishName, merchantId))
                },
                onOpenCanteen = { id -> navController.navigate(AppRoutes.canteenPicker(id)) },
                canteenPlaces = canteenPlaces,
                onOpenCanteenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
                defaultCanteenIds = savedSlotDefaultCanteens,
                targetSlotLabel = targetSlot.displayName,
                onSaveDefaultCanteens = { ids ->
                    scope.launch {
                        val updatedMap = preferences.mealPlanning.defaultCanteenIdsBySlot.toMutableMap()
                        if (ids.isEmpty()) updatedMap.remove(targetSlot) else updatedMap[targetSlot] = ids
                        container.preferencesRepository.updateMealPlanningPreferences(
                            preferences.mealPlanning.copy(defaultCanteenIdsBySlot = updatedMap),
                        )
                        showMessage(
                            if (ids.isEmpty()) "已恢复${targetSlot.displayName}默认纳入全部食堂"
                            else "已保存${targetSlot.displayName}默认食堂范围（${ids.size} 个）",
                        )
                    }
                },
                onFlip = {
                    scope.launch {
                        container.preferencesRepository.recordHomeSectionUse(com.campuseats.storage.MealHomeSection.FLIP_CARDS)
                    }
                },
                onKeep = { pick ->
                    scope.launch {
                        val pantry = pick.pantryItem
                        if (pantry != null) {
                            val stillInStock = container.pantryRepository.stockPantryItems()
                                .any { it.id == pantry.id && it.quantity > 0 && it.depletedAtEpochMillis == null }
                            if (stillInStock) {
                                container.preferencesRepository.keepAlternative(
                                    targetEpochDay, targetSlot, pick.profile.merchant.id, null,
                                )
                                showMessage("已把囤货“${pantry.itemName}”留作备选")
                            } else {
                                deck.kept = deck.kept.filterNot {
                                    it.profile.merchant.id == pick.profile.merchant.id && it.activityId == pick.activityId
                                }
                                showMessage("囤货已吃完，未加入备选")
                            }
                            return@launch
                        }
                        val activityId = pick.activityId
                        val merchant = container.merchantRepository.getMerchant(pick.profile.merchant.id)
                        val merchantEligible = merchant != null &&
                            merchant.merchant.stance != com.campuseats.storage.MerchantStance.AVOID &&
                            merchant.merchant.supplyMode == if (activityId == null) SupplyMode.DELIVERY
                                else SupplyMode.CAMPUS_GROUP_MEAL
                        val activityEligible = activityId == null ||
                            container.groupBuyRepository.getActivity(activityId)?.let { activity ->
                                activity.merchantId == pick.profile.merchant.id &&
                                    com.campuseats.storage.HomeGroupSummary.isHomeBookable(
                                        activity, container.clock.nowEpochMillis(), container.clock.zoneId(),
                                    )
                            } == true
                        if (merchantEligible && activityEligible) {
                            container.preferencesRepository.keepAlternative(
                                targetEpochDay, targetSlot, pick.profile.merchant.id, activityId,
                            )
                        } else {
                            deck.kept = deck.kept.filterNot {
                                it.profile.merchant.id == pick.profile.merchant.id && it.activityId == activityId
                            }
                            showMessage(if (activityId == null) "商家当前不可用，未加入备选" else "本场已不可订，未加入备选")
                        }
                    }
                },
                onRemoveAlternative = { (merchantId, activityId) ->
                    scope.launch {
                        container.preferencesRepository.removeAlternative(
                            targetEpochDay, targetSlot, merchantId, activityId,
                        )
                    }
                },
                nowEpochMillis = container.clock.nowEpochMillis(),
                aiConfigured = dailyHost.coordinator.aiAvailable,
                onAskAiForAlternatives = { candidates, complete ->
                    if (candidates.isEmpty()) {
                        showMessage("本餐没有仍可选择的备选")
                        complete(null)
                    } else {
                        scope.launch {
                            val coordinator = dailyHost.coordinator
                            val currentKeys = candidates.map { it.profile.merchant.id to it.activityId }.toSet()
                            val candidateOptions = candidates.map {
                                MealAiOption(
                                    merchantId = it.profile.merchant.id,
                                    activityId = it.activityId,
                                    cutoff = it.session?.cutoff,
                                    pickup = it.session?.pickup,
                                    pickupLocation = it.activityId?.let(pickupLocations::get),
                                    summary = it.session?.summary?.takeIf { text -> text.isNotBlank() },
                                )
                            }
                            val merchantCounts = candidateOptions.groupingBy { it.merchantId }.eachCount()
                            val ok = compareAiDeck.request(
                                target = target,
                                context = "本餐备选比较:${target.epochDay}:${target.slot.name}",
                                authorized = coordinator.aiAvailable,
                                pool = { candidateOptions },
                            ) { eligible ->
                                val ids = eligible.mapTo(mutableSetOf()) { it.merchantId }
                                val result = container.dailyRecommendationService.recommend(
                                    slot = target.slot,
                                    targetEpochDay = target.epochDay,
                                    oneShotDemand = "从本餐备选中选择最合适的一家",
                                    manual = true,
                                    forceRefresh = true,
                                    flipMerchantIds = ids,
                                    compareContexts = eligible.map { option ->
                                        MealCompareContext(
                                            merchantId = option.merchantId,
                                            summary = option.summary,
                                            pickupAtEpochMillis = option.pickup,
                                            cutoffAtEpochMillis = option.cutoff,
                                            pickupLocation = option.pickupLocation,
                                        )
                                    },
                                )
                                if (result.source != RecommendationSource.AI) emptyList()
                                else result.items.flatMap { item ->
                                    eligible.filter { option ->
                                        option.merchantId == item.profile.merchant.id &&
                                            merchantCounts[option.merchantId] == 1
                                    }
                                }
                            }
                            val winner = if (ok && latestTarget == target) compareAiDeck.current(target, candidateOptions)
                                .firstOrNull()?.let { it.merchantId to it.activityId }
                                ?.takeIf { it in currentKeys && it in latestAlternativeKeys }
                            else null
                            if (winner == null) showMessage("本次 AI 比较未取得有效建议，可继续本地比较")
                            complete(winner)
                        }
                    }
                },
                onReviewSession = { id -> navController.navigate(AppRoutes.groupActivityDetail(id)) },
                pickupLocations = pickupLocations,
                onSession = { id ->
                    scope.launch {
                        val activity = container.groupBuyRepository.getActivity(id)
                        if (activity != null && com.campuseats.storage.HomeGroupSummary.isHomeBookable(
                                activity, container.clock.nowEpochMillis(), container.clock.zoneId(),
                            )) {
                            choice = TentativeMeal(targetEpochDay, targetSlot, activity.merchantId, id)
                            navController.navigate(AppRoutes.groupActivityDetail(id))
                        } else showMessage("本场已不可订")
                    }
                },
                onLaunch = { profile ->
                    scope.launch {
                        val current = container.merchantRepository.getMerchant(profile.merchant.id)
                        if (current == null || current.merchant.supplyMode != SupplyMode.DELIVERY ||
                            current.merchant.stance == com.campuseats.storage.MerchantStance.AVOID
                        ) {
                            showMessage("商家当前不可用，请重新选择")
                        } else {
                            choice = TentativeMeal(targetEpochDay, targetSlot, current.merchant.id)
                            guide.launchPreferred(current, skipGuide = preferences.copyGuideDirectJump)
                        }
                    }
                },
                onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                onAddMerchant = { navController.navigate(AppRoutes.newMerchant(SupplyMode.DELIVERY)) },
                onOpenMerchantList = { navController.navigate(AppRoutes.MERCHANTS) },
                targetMealLabel = HomeMeal(targetEpochDay, targetSlot).label(todayEpochDay.toLong()),
                dailySection = {
                    DailyRecommendationSection(
                        coordinator = dailyHost.coordinator,
                        activeStatuses = dailyHost.activeStatuses,
                        onOpenProfile = { navController.navigate(AppRoutes.TASTE_PROFILE) },
                        onMerchantClick = { profile ->
                            navController.navigate(AppRoutes.merchantDetail(profile.merchant.id))
                        },
                        zoneId = container.clock.zoneId(),
                        onEatPantry = ::eatPantryItem,
                        nowEpochMillis = container.clock.nowEpochMillis(),
                        onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                    )
                },
            )
        },
        groupQuickCapture = groupSlots.groupQuickCapture,
        groupActivityContent = groupSlots.groupActivityContent,
        groupBottomOverlay = groupSlots.groupBottomOverlay,
        onConsumeStock = { eatingStock = it },
        onEditStock = { editingStock = it },
        pantryBody = { bodyModifier, contentPadding ->
            val grid by remember(container) {
                container.preferencesRepository.observePantryGrid()
            }.collectAsStateWithLifecycle(initialValue = true)
            PantryTabContent(
                purchaseSection = { history ->
                    com.campuseats.ui.pantry.PurchaseSection(container.pantryRepository, history, showMessage)
                },
                grid = grid,
                onGridChange = { enabled ->
                    scope.launch {
                        try {
                            container.preferencesRepository.setPantryGrid(enabled)
                        } catch (_: java.io.IOException) {
                            showMessage("囤货布局保存失败，请重试")
                        }
                    }
                },
                onOpenActivity = { id -> navController.navigate(AppRoutes.groupActivityDetail(id)) },
                stock = pantryTracked.stock,
                depleted = pantryTracked.depleted,
                merchants = activeMerchants,
                replenishment = pantryTracked.replenishment,
                todayEpochDay = todayEpochDay,
                contentPadding = contentPadding,
                modifier = bodyModifier,
                onConsume = pantryTracked::consumePantryAndAwait,
                onConsumeGroup = pantryTracked::consumeGroupAndAwait,
                onUndo = pantryTracked::undoPantryGroupAndAwait,
                    onUndoConsumed = pantryTracked::undoConsumed,
                onSaveDraft = pantryTracked::savePantryDraft,
                onAdjustStock = { item, newQuantity, reason ->
                    val saved = container.pantryRepository.adjustQuantity(item, newQuantity, reason)
                    showMessage("已调整“${saved.itemName}”")
                },
                onEditStock = { original, draft ->
                    val saved = container.pantryRepository.editStock(original, draft)
                    showMessage("已更新“${saved.itemName}”")
                },
                onDeleteStock = { item ->
                    container.pantryRepository.delete(item.id)
                    showMessage("已删除“${item.itemName}”")
                },
                onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                onLogMeal = pantryTracked::logPantryMeal,
                    onLogConsumed = pantryTracked::logConsumed,
                onLaunchReplenishment = pantryTracked::launchReplenishment,
                onStapleFromPantry = pantryTracked::staplePantryAsStaple,
                priceCheckPlans = pantryTracked.priceCheckPlans,
                onSetAvoid = pantryTracked::setTrackedAvoid,
                onToggleLink = pantryTracked::toggleTrackedLink,
                onLaunchPlan = { plan -> launchPlanChain(plan, activeMerchants) },
                onSaveTrackedDraft = pantryTracked::saveTrackedDraft,
                spaceSnapshot = pantryTracked.spaceSnapshot,
                onSetSpaceStatus = pantryTracked::setSpaceStatus,
                onSetSpaceCap = pantryTracked::setSpaceCap,
                onSetSpaceNote = pantryTracked::setSpaceNote,
                onQuickCreateMerchant = quickCreateMerchant,
                recognition = container.orderRecognitionService,
                photoPort = container.mealPhotoPort,
                visionDecision = visionDecision,
                onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onDismissVisionEntry = {
                    scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
                },
                onImportPantryItems = { drafts ->
                    val imported = container.pantryRepository.importPantryItems(drafts)
                    showMessage("已入库 ${imported.size} 条囤货条目")
                },
            )
        },
        groupTopBarAction = {
            PurchaseAdviceTopBarAction(onClick = { purchaseHost.open() })
        },
        merchantManagementBody = {
            MerchantManagementTab(
                container = container,
                groups = groups,
                onOpenDetail = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                onOpenSmart = { id -> navController.navigate(AppRoutes.merchantDetail(id) + "?smart=true") },
                onLaunchPreferred = { profile -> guide.launchPreferred(profile, skipGuide = preferences.copyGuideDirectJump) },
                onEditMerchant = { id -> navController.navigate(AppRoutes.merchantEdit(id)) },
                onCreateMerchant = { navController.navigate(AppRoutes.newMerchant(SupplyMode.DELIVERY)) },
                onOpenPlaces = { navController.navigate(AppRoutes.PLACE_LIST) },
                placesContent = { onSwitchToMerchants, onLists ->
                    val places by remember { container.placeRepository.observePlaces() }
                        .collectAsState(initial = emptyList())
                    PlaceListScreen(
                        places = places,
                        onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
                        onAddPlace = { navController.navigate(AppRoutes.NEW_CANTEEN) },
                        onSwitchToMerchants = onSwitchToMerchants,
                        onOpenLists = onLists,
                        onManagePlaces = { navController.navigate(AppRoutes.PLACE_LIST) },
                    )
                },
                squareContent = { onBack ->
                    com.campuseats.ui.settings.CampusListsHost(
                        container = container,
                        startInCreator = false,
                        embedded = true,
                        createRequest = writeListRequest,
                        onMerchant = { navController.navigate(AppRoutes.merchantDetail(it)) },
                        onUpdate = { navController.navigate(AppRoutes.UPDATE) },
                        onBack = onBack,
                        onMessage = showMessage,
                        onOpenBackup = { navController.navigate(AppRoutes.BACKUP) },
                    )
                },
                onWriteList = { writeListRequest++ },
                onCreateGroup = { groupName ->
                    scope.launch {
                        runCatching { container.merchantRepository.createGroup(groupName) }
                            .onFailure { showMessage(it.message ?: "创建分组失败") }
                    }
                },
                onDeleteGroup = { groupId ->
                    scope.launch { container.merchantRepository.deleteGroup(groupId) }
                },
                onRestoreMerchant = restoreArchivedMerchant,
                onBatchDeleteMerchants = batchDeleteMerchants,
                onImportFavorites = onPickFavorites,
                onImportGroupList = onPickGroupList,
                onImportRulePack = { navController.navigate(AppRoutes.BACKUP_TEMPLATE_IMPORT) },
                onMessage = showMessage,
                onOpenCampusLists = { navController.navigate(AppRoutes.campusLists()) },
                onBringToListEditor = { ids ->
                    container.merchantListSeed.set(ids)
                    navController.navigate(AppRoutes.campusLists(creator = true))
                },
            )
        },
        quickAdd = QuickAddActions(
            onAddMerchant = { navController.navigate(AppRoutes.newMerchant(SupplyMode.DELIVERY)) },
            onRecordMeal = { navController.navigate(AppRoutes.newUnboundMealRecord()) },
            onRecordGroup = { navController.navigate(AppRoutes.newGroupActivity()) },
            onRecordOrder = { navController.navigate(AppRoutes.SHARE_ORDER) },
            onAddPantry = { pantryManualImport = true },
        ),
    )
}
