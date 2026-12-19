package com.campuseats.ui.home

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavHostController
import com.campuseats.recommend.MealAiDeck
import com.campuseats.recommend.MealAiTarget
import com.campuseats.recommend.MealAiOption
import com.campuseats.recommend.RecommendationSource
import com.campuseats.core.AppContainer
import com.campuseats.core.ChannelLaunchStatus
import com.campuseats.core.VisionDecision
import com.campuseats.ui.eat.MealDeck
import com.campuseats.reminder.PriceCheckChainLauncher
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealPlanningSource
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferences
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.capture.EatQuickCaptureBar
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.campuseats.ui.eat.DailyRecommendationHost
import com.campuseats.ui.eat.DailyRecommendationSection
import com.campuseats.ui.eat.WhatToEatSection
import com.campuseats.ui.eat.mealAlternativeKeysForTarget
import com.campuseats.ui.groupbuy.GroupBuyHomeSlots
import com.campuseats.ui.groupbuy.UrgentGroupMealBanner
import com.campuseats.ui.merchant.MerchantManagementTab
import com.campuseats.ui.pantry.PantryTabContent
import com.campuseats.ui.pantry.PantryTrackedHost
import com.campuseats.ui.pricecheck.PriceCheckSection
import com.campuseats.ui.purchase.PurchaseAdviceEntryCard
import com.campuseats.ui.purchase.PurchaseAdviceGuideBar
import com.campuseats.ui.purchase.PurchaseAdviceHostState
import com.campuseats.ui.settings.KeepAliveHintBar
import com.campuseats.ui.taste.TasteProfileEntryCard
import com.campuseats.ui.update.HomeUpdateBanner
import com.campuseats.ui.update.ProfileUpdateEntry
import kotlinx.coroutines.CoroutineScope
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
    onOpenPoolRules: () -> Unit,
    restoreArchivedMerchant: (String) -> Unit,
    onPickFavorites: () -> Unit,
    onPickGroupList: () -> Unit,
): HomeScreenSlots {
    val urgentActivities by remember {
        container.groupBuyRepository.observeUrgentActivities()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val chainLauncher = remember {
        PriceCheckChainLauncher(container.channelLauncher)
    }

    val decks = remember(todayEpochDay) { mutableMapOf<Pair<Long, MealSlot>, MealDeck>() }
    val deck = decks.getOrPut(mealTargetEpochDay to mealTargetSlot) { MealDeck() }
    val aiDeck = remember(todayEpochDay) { MealAiDeck { container.clock.nowEpochMillis() } }
    val compareAiDeck = remember(todayEpochDay) { MealAiDeck { container.clock.nowEpochMillis() } }
    val target = MealAiTarget(mealTargetEpochDay, mealTargetSlot)
    val latestTarget by rememberUpdatedState(target)
    val eatFilters = deck.filters
    val alternatives by remember(container) {
        container.preferencesRepository.observeMealAlternatives()
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scopedAlternativeKeys = mealAlternativeKeysForTarget(
        alternatives, mealTargetEpochDay, mealTargetSlot,
    ).toSet()
    val latestAlternativeKeys by rememberUpdatedState(scopedAlternativeKeys + deck.kept.map { it.profile.merchant.id to it.activityId })
    val recommendations = androidx.compose.runtime.key(eatFilters, mealTargetEpochDay, mealTargetSlot) {
        val flow = remember { container.recommendationService.observeRecommendations(eatFilters, mealTargetEpochDay, mealTargetSlot) }
        flow.collectAsStateWithLifecycle(initialValue = emptyList(), minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED).value
    }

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

    val keepAliveHintSlot: (@Composable () -> Unit)? = if (!keepAlivePending) {
        null
    } else {
        {
            KeepAliveHintBar(
                onOpenSettings = {
                    refreshBatteryState()
                    navController.navigate(AppRoutes.SETTINGS_NOTIFY)
                },
            )
        }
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

    return HomeScreenSlots(
        keepAliveHint = keepAliveHintSlot,
        updateBanner = {
            HomeUpdateBanner(
                service = container.appUpdateService,
                onOpenUpdate = { navController.navigate(AppRoutes.UPDATE) },
            )
        },
        profileUpdateEntry = {
            ProfileUpdateEntry(
                service = container.appUpdateService,
                onOpenUpdate = { navController.navigate(AppRoutes.UPDATE) },
            )
        },
        tasteProfileEntry = {
            TasteProfileEntryCard(
                repository = container.tasteProfileRepository,
                service = container.tasteProfileService,
                onClick = { navController.navigate(AppRoutes.TASTE_PROFILE) },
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
            val activities by remember(container) { container.groupBuyRepository.observeActivities() }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val pickupPoints by remember(container) { container.pickupPointRepository.observeAll() }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val pickupPointNames = pickupPoints.associate { it.id to it.name }
            val pickupLocations = activities.associate { activity ->
                activity.id to (activity.offeredPickupPointIds.mapNotNull(pickupPointNames::get).joinToString("、")
                    .ifBlank { activity.pickupPointRaw.orEmpty() })
            }.filterValues { it.isNotBlank() }
            val options = recommendations.filter { pick ->
                val mode = pick.profile.merchant.supplyMode
                val source = when (mode) {
                    SupplyMode.DELIVERY -> MealPlanningSource.DELIVERY
                    SupplyMode.CAMPUS_GROUP_MEAL -> MealPlanningSource.CAMPUS_GROUP_MEAL
                    else -> null
                }
                source in preferences.mealPlanning.preferredSources &&
                    (deck.source == null || deck.source == mode) &&
                    pick.profile.merchant.stance != com.campuseats.storage.MerchantStance.AVOID
            }.map { MealAiOption(it.profile.merchant.id, it.activityId, it.session?.cutoff) }
            val latest = androidx.compose.runtime.key(target) {
                androidx.compose.runtime.rememberUpdatedState(options)
            }
            val reasonCache = deck.reasonCache
            fun reasons(result: com.campuseats.recommend.DailyRecommendationResult, eligible: List<MealAiOption>) =
                result.items.filter { it.modelReason }.mapNotNull { item ->
                    // The model selects merchants. Never broadcast one reason to multiple sessions.
                    val option = eligible.singleOrNull { it.merchantId == item.profile.merchant.id } ?: return@mapNotNull null
                    (option.merchantId to option.activityId) to item.reason
                }.toMap()
            val coordinator = dailyHost.coordinator
            val demand = coordinator.oneShotInput.trim()
            val active = deck.aiOrder.any { key -> options.any { it.merchantId == key.first && it.activityId == key.second } }
            TextButton(
                modifier = Modifier.testTag("meal_flip_ai"),
                enabled = !deck.aiLoading && (active || options.isNotEmpty()),
                onClick = {
                    if (active) {
                        aiDeck.local(target)
                        deck.applyAiOrder(emptyList())
                    } else {
                        val requestRevision = deck.configurationRevision
                        deck.aiLoading = true
                        scope.launch {
                            try {
                                var generated: com.campuseats.recommend.DailyRecommendationResult? = null
                                val ok = aiDeck.request(target, "${requestRevision}:$demand", coordinator.aiAvailable, { latest.value }) { eligible ->
                                    val result = container.dailyRecommendationService.recommend(
                                        slot = target.slot, targetEpochDay = target.epochDay,
                                        oneShotDemand = demand, manual = true, forceRefresh = true,
                                        flipMerchantIds = eligible.mapTo(mutableSetOf()) { it.merchantId },
                                    )
                                    if (result.source != RecommendationSource.AI) emptyList() else {
                                        generated = result
                                        if (requestRevision == deck.configurationRevision) reasonCache[demand] = reasons(result, eligible)
                                        result.items.flatMap { item -> eligible.filter { it.merchantId == item.profile.merchant.id } }
                                    }
                                }
                                if (requestRevision != deck.configurationRevision) return@launch
                                deck.applyAiOrder(aiDeck.current(target, latest.value).map { it.merchantId to it.activityId }, reasonCache[demand].orEmpty())
                                if (ok) {
                                    generated?.let { response ->
                                        val live = response.items.filter { item ->
                                            deck.aiOrder.any { it.first == item.profile.merchant.id }
                                        }
                                        if (live.isNotEmpty()) {
                                            container.lastAiRecommendationStore.saveSuccess(
                                                demand, target.slot, response.copy(items = live),
                                            )
                                            coordinator.recallLastAi(container.lastAiRecommendationStore.recall())
                                        }
                                    }
                                } else showMessage("本次未取得 AI 建议，可继续本地翻牌")
                            } finally {
                                if (requestRevision == deck.configurationRevision) deck.aiLoading = false
                            }
                        }
                    }
                },
            ) {
                Text(when {
                    deck.aiLoading -> "正在为这餐选牌…"
                    active -> "AI 已排好 · 切回本地翻牌"
                    else -> "让 AI 帮这餐排牌"
                })
            }
            WhatToEatSection(
                targetLabel = "${java.time.LocalDate.ofEpochDay(targetEpochDay).let { it.monthValue.toString() + "月" + it.dayOfMonth + "日" }} ${targetSlot.displayName}",
                recommendations = recommendations,
                groups = groups,
                filters = eatFilters,
                merchants = merchants,
                onFiltersChange = { deck.filters = it },
                state = deck,
                onAskAiForRound = { phrase ->
                    deck.temporaryDemand = phrase
                    deck.dismissGuidance()
                    val requestRevision = deck.configurationRevision
                    deck.aiLoading = true
                    scope.launch {
                        try {
                            val ok = aiDeck.request(target, "${requestRevision}:$phrase", coordinator.aiAvailable, { latest.value }) { eligible ->
                                val result = container.dailyRecommendationService.recommend(
                                    slot = target.slot, targetEpochDay = target.epochDay,
                                    oneShotDemand = phrase, manual = true, forceRefresh = true,
                                    flipMerchantIds = eligible.mapTo(mutableSetOf()) { it.merchantId },
                                )
                                if (result.source != RecommendationSource.AI) emptyList()
                                else {
                                    if (requestRevision == deck.configurationRevision) reasonCache[phrase] = reasons(result, eligible)
                                    result.items.flatMap { item -> eligible.filter { it.merchantId == item.profile.merchant.id } }
                                }
                            }
                            if (requestRevision != deck.configurationRevision) return@launch
                            deck.applyAiOrder(aiDeck.current(target, latest.value).map { it.merchantId to it.activityId }, reasonCache[phrase].orEmpty())
                            if (!ok) showMessage("本次未取得 AI 建议，仍可用本地条件翻牌")
                        } finally {
                            if (requestRevision == deck.configurationRevision) deck.aiLoading = false
                        }
                    }
                },
                zone = container.clock.zoneId(),
                aiAvailable = coordinator.aiAvailable,
                alternatives = mealAlternativeKeysForTarget(alternatives, targetEpochDay, targetSlot),
                onFlip = {
                    scope.launch {
                        container.preferencesRepository.recordHomeSectionUse(com.campuseats.storage.MealHomeSection.FLIP_CARDS)
                    }
                },
                onKeep = { pick ->
                    scope.launch {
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
                onAskAiForAlternatives = { candidates, complete ->
                    if (candidates.isEmpty()) {
                        showMessage("本餐没有仍可选择的备选")
                        complete(null)
                    } else {
                        scope.launch {
                            val currentKeys = candidates.map { it.profile.merchant.id to it.activityId }.toSet()
                            val candidateOptions = candidates.map {
                                MealAiOption(it.profile.merchant.id, it.activityId, it.session?.cutoff)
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
                            guide.launchPreferred(current, skipGuide = preferences.copyGuideDirectJump)
                        }
                    }
                },
                onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                onAddMerchant = { navController.navigate(AppRoutes.newMerchant(SupplyMode.DELIVERY)) },
                onOpenMerchantList = { navController.navigate(AppRoutes.MERCHANTS) },
                dailySection = {
                    DailyRecommendationSection(
                        coordinator = dailyHost.coordinator,
                        activeStatuses = dailyHost.activeStatuses,
                        onOpenProfile = { navController.navigate(AppRoutes.TASTE_PROFILE) },
                        onMerchantClick = { profile ->
                            navController.navigate(AppRoutes.merchantDetail(profile.merchant.id))
                        },
                        zoneId = container.clock.zoneId(),
                    )
                },
                rulesAction = {
                    TextButton(
                        onClick = onOpenPoolRules,
                        modifier = Modifier.testTag("pool_rules_entry"),
                    ) {
                        Text("规则")
                    }
                },
            )
        },
        groupQuickCapture = groupSlots.groupQuickCapture,
        groupActivityContent = groupSlots.groupActivityContent,
        pantryBody = { bodyModifier, contentPadding ->
            PantryTabContent(
                onOpenActivity = { id -> navController.navigate(AppRoutes.groupActivityDetail(id)) },
                stock = pantryTracked.stock,
                depleted = pantryTracked.depleted,
                merchants = activeMerchants,
                replenishment = pantryTracked.replenishment,
                todayEpochDay = todayEpochDay,
                contentPadding = contentPadding,
                modifier = bodyModifier,
                onConsume = pantryTracked::consumePantryAndAwait,
                onUndo = pantryTracked::undoPantryAndAwait,
                onSaveDraft = pantryTracked::savePantryDraft,
                onEditStock = { original, draft ->
                    val saved = container.pantryRepository.editStock(original, draft)
                    showMessage("已更新「${saved.itemName}」")
                },
                onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                onLogMeal = pantryTracked::logPantryMeal,
                onLaunchReplenishment = pantryTracked::launchReplenishment,
                onStapleFromPantry = pantryTracked::staplePantryAsStaple,
                spaceSnapshot = pantryTracked.spaceSnapshot,
                onSetSpaceStatus = pantryTracked::setSpaceStatus,
                onSetSpaceCap = pantryTracked::setSpaceCap,
                onSetSpaceNote = pantryTracked::setSpaceNote,
                onQuickCreateMerchant = quickCreateMerchant,
                recognition = container.orderRecognitionService,
                photoPort = container.mealPhotoPort,
                visionDecision = visionDecision,
                onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onImportPantryItems = { drafts ->
                    val imported = container.pantryRepository.importPantryItems(drafts)
                    showMessage("已入库 ${imported.size} 条囤货条目")
                },
            )
        },
        pantryPurchaseEntry = {
            PurchaseAdviceEntryCard(onClick = { purchaseHost.open() })
        },
        groupPurchaseGuide = {
            if (purchaseHost.pendingOnlineActivities.isNotEmpty()) {
                PurchaseAdviceGuideBar(onClick = { purchaseHost.open() })
            }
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
                onImportFavorites = onPickFavorites,
                onImportGroupList = onPickGroupList,
            )
        },
    )
}
