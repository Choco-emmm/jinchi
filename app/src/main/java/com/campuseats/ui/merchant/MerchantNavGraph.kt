package com.campuseats.ui.merchant

import com.campuseats.campus.FoodShareKind
import com.campuseats.campus.SharedFood
import com.campuseats.ui.settings.FoodShareButton

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.campuseats.capture.FavoritesImportAnalysis
import com.campuseats.capture.SharedChannelCandidate
import com.campuseats.campus.messageAdviceSources
import com.campuseats.campus.ShareableMerchantSnapshot
import com.campuseats.core.AppContainer
import com.campuseats.ui.lists.MerchantJoinFoodListSheet
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.storage.CanteenSelectionComposer
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DishDetailComposer
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealTargetWindow
import com.campuseats.storage.menuItemLabel
import com.campuseats.ui.dish.CanteenPickerScreen
import com.campuseats.ui.dish.CanteenPickerUnavailableScreen
import com.campuseats.ui.dish.DishDetailScreen
import com.campuseats.ui.home.HomeMeal
import java.time.Instant
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.MealInsights
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.MenuItemPriceHistory
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.Place
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.StanceSuggestion
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.displayTitle
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.capture.SmartCaptureHostState
import com.campuseats.ui.components.ChannelGuideCoordinator
import com.campuseats.ui.eat.DailyRecommendationHost
import com.campuseats.ui.groupbuy.SourceUpgrades
import com.campuseats.ui.lists.formatReferencePrice
import com.campuseats.ui.meal.MerchantRecordsSection
import com.campuseats.ui.pantry.PantryMerchantSectionHost
import com.campuseats.ui.pantry.PantryTrackedHost
import com.campuseats.ui.pantry.TrackedItemsEditorController
import com.campuseats.ui.pantry.TrackedItemsEditorDialogHost
import com.campuseats.ui.pantry.TrackedItemsSectionHost
import com.campuseats.ui.share.ShareImportScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class MerchantBeforeSave(
    val owner: String,
    val merchantId: String,
    val snapshot: ShareableMerchantSnapshot,
)

internal suspend fun AppContainer.captureMerchantForSync(merchantId: String): MerchantBeforeSave? {
    val owner = authorAccount.author.value?.id ?: return null
    return try {
        val choice = backupService.rulePackCatalog().choices.firstOrNull { it.id == merchantId } ?: return null
        MerchantBeforeSave(owner, merchantId, ShareableMerchantSnapshot.fromLocal(choice))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // Reading optional sync data must never prevent a local save.
    }
}

internal suspend fun AppContainer.affectedFoodListCount(before: MerchantBeforeSave?): Int {
    if (before == null || authorAccount.author.value?.id != before.owner) return 0
    return try {
        val diffs = campusRuleSyncService.pendingDiffs(before.owner, savedMerchantId = before.merchantId)
        if (authorAccount.author.value?.id != before.owner) return 0
        diffs.count { work ->
            work.merchants.any { merchant ->
                merchant.localMerchantId == before.merchantId && merchant.fields.any {
                    it.canonicalValue != before.snapshot.canonicalFieldValue(it.field)
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        0
    }
}

internal suspend fun SnackbarHostState.showMerchantSyncPrompt(count: Int, onSync: () -> Unit) {
    if (count <= 0) return
    currentSnackbarData?.dismiss()
    val result = showSnackbar(
        message = "商家资料已保存，涉及 $count 份食单",
        actionLabel = "同步修改",
        withDismissAction = true,
        duration = SnackbarDuration.Long,
    )
    if (result == SnackbarResult.ActionPerformed) onSync()
}

internal fun NavGraphBuilder.merchantDestinations(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    snackbarHostState: SnackbarHostState,
    captureHost: SmartCaptureHostState,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentGroups: () -> List<CustomGroup>,
    currentPreferences: () -> UserPreferences,
    guide: ChannelGuideCoordinator,
    currentGroupBuyActivities: () -> List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    currentPickupPoints: () -> List<PickupPoint>,
    addPickupFavorite: suspend (String) -> PickupPoint?,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    pantryTracked: PantryTrackedHost,
    dailyHost: DailyRecommendationHost,
    watchSourceBinding: WatchSourceBindingCoordinator,
    currentWatchSources: () -> List<WatchSource>,
    upgrades: SourceUpgrades,
    aiCredentialsConfigured: Boolean,
    todayEpochDay: Int,
    archiveMerchant: (String, Boolean) -> Unit,
    restoreArchivedMerchant: (String) -> Unit,
    batchDeleteMerchants: (List<String>) -> Unit = {},
    merchantRecordsSlot: (@Composable (String) -> Unit)?,
    onPickFavorites: () -> Unit,
    onPickGroupList: () -> Unit,
    currentFavoritesImportUris: () -> List<String>,
onShareableSaved: (String?) -> Unit = { msg -> if (!msg.isNullOrBlank()) showMessage(msg) },
    onOpenSourceWizardForMerchant: (String) -> Unit = {},
    onOpenScopedGroupListImport: (String) -> Unit = { onPickGroupList() },
    currentVisionDecision: () -> VisionDecision? = { null },
    onPrefillMeal: (MealRecordDraft) -> Unit = {},
) {
    composable(AppRoutes.MERCHANTS) {
        val preferences = currentPreferences()
        val groups = currentGroups()
        MerchantManagementTab(
            container = container,
            groups = groups,
            onOpenDetail = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
            onOpenSmart = { id -> navController.navigate(AppRoutes.merchantDetail(id) + "?smart=true") },
            onLaunchPreferred = { profile -> guide.launchPreferred(profile, skipGuide = preferences.copyGuideDirectJump) },
            onEditMerchant = { id -> navController.navigate(AppRoutes.merchantEdit(id)) },
            onCreateMerchant = { navController.navigate(AppRoutes.newMerchant()) },
            onOpenPlaces = { navController.navigate(AppRoutes.PLACE_LIST) },
            onCreateGroup = { groupName ->
                scope.launch {
                    runCatching { container.merchantRepository.createGroup(groupName) }
                        .onFailure { showMessage(it.message ?: "创建分组失败") }
                }
            },
            onDeleteGroup = { groupId ->
                scope.launch {
                    container.merchantRepository.deleteGroup(groupId)
                    onShareableSaved(null)
                }
            },
            onRestoreMerchant = restoreArchivedMerchant,
            onBatchDeleteMerchants = batchDeleteMerchants,
            onImportFavorites = onPickFavorites,
            onImportGroupList = onPickGroupList,
            onOpenCampusLists = { navController.navigate(AppRoutes.campusLists()) },
            onBringToListEditor = { ids ->
                container.merchantListSeed.set(ids)
                navController.navigate(AppRoutes.campusLists(creator = true))
            },
            onImportRulePack = { navController.navigate(AppRoutes.BACKUP_TEMPLATE_IMPORT) },
            visionDecision = currentVisionDecision(),
            onBack = { navController.popBackStack() },
            onMessage = showMessage,
        )
    }

    composable(AppRoutes.FAVORITES_IMPORT) {
        val favoritesImportUris = currentFavoritesImportUris()
        var retryToken by remember { mutableStateOf(0) }
        val pendingInput = captureHost.pendingCaptureInput
        val imageUris = favoritesImportUris.ifEmpty {
            pendingInput?.imageUris?.ifEmpty { listOfNotNull(pendingInput.imageUri) }.orEmpty()
        }
        val prefilled = captureHost.prefilledFavorites
        val baseState by produceState<FavoritesImportUiState>(
            initialValue = FavoritesImportUiState.Loading,
            imageUris,
            retryToken,
        ) {
            value = FavoritesImportUiState.Loading
            value = when {
                prefilled != null -> FavoritesImportUiState.Ready(
                    items = container.favoritesImportService.buildPreview(prefilled),
                    warnings = prefilled.warnings,
                    rawText = prefilled.rawText,
                    fallbackHint = prefilled.fallbackHint,
                )
                else -> container.favoritesImportService.analyze(imageUris).fold(
                    onSuccess = { analysis ->
                        FavoritesImportUiState.Ready(
                            items = container.favoritesImportService.buildPreview(analysis),
                            warnings = analysis.warnings,
                            rawText = analysis.rawText,
                            fallbackHint = analysis.fallbackHint,
                        )
                    },
                    onFailure = { error ->
                        when (error) {
                            is VisionEntryDisabledException ->
                                FavoritesImportUiState.Disabled(error.reason.disabledMessage)
                            else -> FavoritesImportUiState.Failed(error.message ?: "识别失败")
                        }
                    },
                )
            }
        }
        LaunchedEffect(baseState) { captureHost.clearPrefillFavorites() }
        var aiItems by remember(imageUris) {
            mutableStateOf<List<com.campuseats.capture.FavoritesImportPreviewItem>>(emptyList())
        }
        var aiState by remember(imageUris) { mutableStateOf<FavoritesAiUi>(FavoritesAiUi.Idle) }
        val displayState = when (val current = baseState) {
            is FavoritesImportUiState.Ready ->
                current.copy(items = current.items + aiItems)
            else -> current
        }

        FavoritesImportScreen(
            state = displayState,
            aiState = aiState,
            onBack = { navController.popBackStack() },
            onRetry = { retryToken += 1 },
            onAssistAi = {
                val current = baseState
                if (current is FavoritesImportUiState.Ready) {
                    scope.launch {
                        aiState = FavoritesAiUi.Running
                        container.favoritesImportService
                            .assistWithAi(current.rawText, platformHint = null)
                            .onSuccess { candidates ->
                                val known = (current.items + aiItems)
                                    .map { com.campuseats.capture.FavoritesImportParser.normalizeName(it.name) }
                                    .toSet()
                                val extras = container.favoritesImportService.buildPreview(
                                    FavoritesImportAnalysis(
                                        candidates = candidates,
                                        warnings = emptyList(),
                                        rawText = "",
                                    )
                                ).filter {
                                    com.campuseats.capture.FavoritesImportParser.normalizeName(it.name) !in known
                                }
                                aiItems = aiItems + extras
                                aiState = FavoritesAiUi.Loaded(extras.size)
                            }
                            .onFailure {
                                aiState = FavoritesAiUi.Failed(it.message ?: "AI 辅助解析失败")
                            }
                    }
                }
            },
            onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onSave = { decisions ->
                scope.launch {
                    runCatching { container.favoritesImportService.save(decisions) }
                        .onSuccess { summary ->
                            withContext(Dispatchers.Main.immediate) {
                                navController.popBackStack()
                            }
                            showMessage(
                                "已导入 ${summary.total} 家（新建 ${summary.created}，合并 ${summary.merged}）"
                            )
                        }
                        .onFailure { showMessage(it.message ?: "导入失败") }
                }
            },
        )
    }

    composable(
        route = AppRoutes.MERCHANT_NEW,
        arguments = listOf(
            navArgument("supplyMode") {
                type = NavType.StringType
                defaultValue = SupplyMode.DELIVERY.code
            }
        ),
    ) { backStackEntry ->
        val groups = currentGroups()
        val existingMerchants = currentActiveMerchants()
        val places by remember { container.placeRepository.observePlaces() }
            .collectAsState(initial = emptyList())
        val initialModeName = backStackEntry.arguments?.getString("supplyMode")
        val initialMode = SupplyMode.fromCode(initialModeName ?: SupplyMode.DELIVERY.code)

        MerchantEditorScreen(
            existingProfile = null,
            initialSupplyMode = initialMode,
            groups = groups,
            existingMerchants = existingMerchants,
            canteens = places.filter { it.isCanteen },
            storefronts = places.filter { it.merchantId == null },
            aiNotes = currentPreferences().aiIncludeMerchantNotes,
            onAiNotes = { enabled ->
                scope.launch { container.preferencesRepository.setAiIncludeMerchantNotes(enabled) }
            },
            onViewExistingMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
            visionDecision = currentVisionDecision(),
            onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onDismissVisionEntry = {
                scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
            },
            onBack = { navController.popBackStack() },
            onCreateGroupInline = { groupName, onCreated ->
                scope.launch {
                    runCatching { container.merchantRepository.createGroup(groupName) }
                        .onSuccess(onCreated)
                        .onFailure { showMessage(it.message ?: "创建分组失败") }
                }
            },
            onRecognizeMenuImage = { uri, onResult ->
                scope.launch {
                    val result = container.menuRecognitionService.recognize(uri)
                    val friendly = result.exceptionOrNull()?.let { error ->
                        if (error is VisionEntryDisabledException) {
                            Result.failure<com.campuseats.capture.MenuRecognition>(
                                IllegalStateException(error.reason.disabledMessage),
                            )
                        } else {
                            result
                        }
                    } ?: result
                    withContext(Dispatchers.Main.immediate) { onResult(friendly) }
                }
            },
            onSave = { draft ->
                scope.launch {
                    runCatching { container.merchantRepository.createMerchant(draft) }
                        .onSuccess {
                            watchSourceBinding.bindFlagged(it.merchant.id, draft)
                            withContext(Dispatchers.Main.immediate) {
                                navController.popBackStack()
                            }
                            showMessage("已保存商家“${it.merchant.name}”")
                        }
                        .onFailure { showMessage(it.message ?: "保存失败") }
                }
            },
        )
    }

    composable(
        route = AppRoutes.MERCHANT_DETAIL,
        arguments = listOf(navArgument("merchantId") { type = NavType.StringType },
            navArgument("smart") { type = NavType.StringType; defaultValue = "false" }),
    ) { backStackEntry ->
        val watchSources = currentWatchSources()
        val pickupPoints = currentPickupPoints()
        val groupBuyActivities = currentGroupBuyActivities()
        val preferences = currentPreferences()
        val activeMerchants = currentActiveMerchants()
        val merchantId = backStackEntry.arguments?.getString("merchantId").orEmpty()
        val merchantTemplates by remember(merchantId) {
            container.watchSourceRepository.observePublicGroupTemplates(merchantId)
        }.collectAsState(initial = emptyList())
        val importedCatalogForMerchant by remember(merchantId) {
            container.database.catalogImportDao().observeForMerchant(merchantId)
        }.collectAsState(initial = emptyList())
        val profile by remember(merchantId) {
            container.merchantRepository.observeMerchant(merchantId)
        }.collectAsState(initial = null)
        val pantryForMerchant by remember(merchantId) {
            container.pantryRepository.observeForMerchant(merchantId)
        }.collectAsState(initial = emptyList())
        val trackedForMerchant by remember(merchantId) {
            container.trackedItemRepository.observeForMerchant(merchantId)
        }.collectAsState(initial = emptyList())
        val contactsForMerchant by remember(merchantId) {
            container.merchantContactRepository.observeForMerchant(merchantId)
        }.collectAsState(initial = emptyList())
        val recordsForMerchant by remember(merchantId) {
            container.mealRecordRepository.observeRecords(merchantId)
        }.collectAsState(initial = emptyList())
        val suspectedForMerchant by remember(merchantId) {
            container.merchantSuspectedRuleRepository.observeActive(merchantId)
        }.collectAsState(initial = emptyList())
        val recentInboxForMerchant by remember(merchantId) {
            container.durableInboxRepository.observeRecentEntries(merchantId)
        }.collectAsState(initial = emptyList())
        val menuItemsForMerchant by remember(merchantId) {
            container.menuItemRepository.observeMenu(merchantId)
        }.collectAsState(initial = emptyList())
        val author by container.authorAccount.author.collectAsState()
        val trackedEditor = remember(merchantId) { TrackedItemsEditorController() }

        val defaultRecordsSlot: @Composable (String) -> Unit = { merchantId ->
            MerchantRecordsHost(
                container = container,
                merchantId = merchantId,
                onAddRecord = { navController.navigate(AppRoutes.newMealRecord(merchantId)) },
                onEditRecord = { record ->
                    navController.navigate(AppRoutes.editMealRecord(record.id, merchantId))
                },
                onAcceptSuggestion = { suggestion ->
                    scope.launch {
                        container.merchantRepository.updateStance(suggestion.merchantId, suggestion.suggestedStance)
                        dailyHost.markDirty()
                        showMessage("已更新商家印象为${suggestion.suggestedStance.displayName}")
                    }
                },
            )
        }

        val merchantGroupBuyInfo = com.campuseats.campus.groupBuyInfoByMerchant(
            groupBuyActivities, container.clock.nowEpochMillis(), container.clock.zoneId(),
        )[merchantId].orEmpty()
        val hasRecords = recordsForMerchant.isNotEmpty() ||
            groupBuyActivities.any { it.merchantId == merchantId } ||
            pantryForMerchant.isNotEmpty() || trackedForMerchant.isNotEmpty()

        MerchantDetailScreen(
            savedEntryFavoriteStore = container.savedEntryFavoriteStore,
            onLogMeal = { navController.navigate(AppRoutes.newMealRecord(merchantId)) },
            hasMenuItems = menuItemsForMerchant.isNotEmpty(),
            aiNotes = preferences.aiIncludeMerchantNotes,
            onAiNotes = { enabled ->
                scope.launch { container.preferencesRepository.setAiIncludeMerchantNotes(enabled) }
            },
            activityStripSlot = { mid ->
                MerchantActivityStrips(
                    merchantId = mid,
                    activities = groupBuyActivities,
                    ordersByActivity = ordersByActivity,
                    nowEpochMillis = container.clock.nowEpochMillis(),
                    zoneId = container.clock.zoneId(),
                    importedOrderIds = pantryTracked.importedOrderIds,
                    onOpenActivity = { activity ->
                        navController.navigate(AppRoutes.groupActivityDetail(activity.id))
                    },
                )
            },
            useAsListReasonSheet = { reason, dismiss ->
                com.campuseats.ui.settings.FavoriteTargets(
                    container = container,
                    item = com.campuseats.ui.settings.localFavorite(
                        "merchant",
                        merchantId,
                        profile?.merchant?.name.orEmpty(),
                        supplyMode = profile?.merchant?.supplyMode?.code.orEmpty(),
                        groupBuyInfo = merchantGroupBuyInfo,
                    ),
                    owner = author?.id,
                    onMessage = showMessage,
                    onDismiss = dismiss,
                    initialReason = reason,
                )
            },
            shareAction = {
                com.campuseats.ui.settings.LocalShopShareButton(container, merchantId, importedCatalogForMerchant, showMessage)
            },
            sourcePreferences = preferences,
            isConfirmedSource = { source ->
                val match = com.campuseats.storage.BoundSourceMatcher.resolve(source.sourceName, watchSources)
                match is com.campuseats.storage.BoundSourceMatch.Bound && match.source.id == source.id
            },
            onGroupMuteChange = { id, mode ->
                scope.launch { container.preferencesRepository.setGroupMuteOverride(id, mode) }
            },
            artHistory = rememberMerchantArtHistory(container)[merchantId].orEmpty(),
            profile = profile,
            hasRecords = hasRecords,
            hasContacts = contactsForMerchant.isNotEmpty(),
            onBack = { navController.popBackStack() },
            onEdit = { navController.navigate(AppRoutes.merchantEdit(merchantId)) },
            membershipEntry = { detail, editing ->
                com.campuseats.ui.lists.MerchantFoodListMemberships(
                    container, merchantId, detail.merchant.name, editing,
                    supplyMode = detail.merchant.supplyMode,
                )
            },
            joinFoodListSheet = { dismiss ->
                MerchantJoinFoodListSheet(
                    container = container,
                    merchantId = merchantId,
                    merchantName = profile?.merchant?.name.orEmpty(),
                    onDismiss = dismiss,
                    onMessage = showMessage,
                    supplyMode = profile?.merchant?.supplyMode,
                    groupBuyInfo = merchantGroupBuyInfo,
                )
            },
            onUpdateStance = { newStance ->
                scope.launch {
                    container.merchantRepository.updateStance(merchantId, newStance)
                    dailyHost.markDirty()
                    showMessage("已更新商家印象为${newStance.displayName}")
                }
            },
            onMarkOpenToday = {
                scope.launch {
                    container.merchantRepository.markOpenToday(merchantId)
                    dailyHost.markDirty()
                    showMessage("已标记该商家今日出摊")
                }
            },
            todayEpochDay = todayEpochDay,
            onToggleArchive = { archived -> archiveMerchant(merchantId, archived) },
            onUpdateBookingWindowRules = { rules ->
                scope.launch {
                    container.merchantRepository.updateBookingWindowRules(merchantId, rules)
                    dailyHost.markDirty()
                    onShareableSaved("已更新常用预订窗口（${rules.size} 条规则）")
                }
            },
            onUpdateOnlineScheduleRule = { rule ->
                scope.launch {
                    container.merchantRepository.updateOnlineScheduleRule(merchantId, rule)
                    dailyHost.markDirty()
                    onShareableSaved(if (rule.isConfigured) "已更新线上发团规律" else "已清空线上发团规律")
                }
            },
            onUpdateRuleNote = { ruleNote ->
                scope.launch {
                    container.merchantRepository.updateRuleNote(merchantId, ruleNote)
                    onShareableSaved(if (ruleNote.isNullOrBlank()) "已清空发团规律说明" else "已保存发团规律说明")
                }
            },
            onUpdateDefaultPickupPoints = { pointIds ->
                scope.launch {
                    runCatching {
                        container.merchantRepository.replaceDefaultPickupPointIds(merchantId, pointIds)
                    }.onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "更新默认取餐点失败") }
                }
            },
            onSoftDelete = {
                scope.launch {
                    container.merchantRepository.softDeleteMerchant(merchantId)
                    withContext(Dispatchers.Main.immediate) {
                        navController.popBackStack()
                    }
                    val result = snackbarHostState.showSnackbar(
                        message = "已删除商家",
                        actionLabel = "撤销",
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        container.merchantRepository.restoreMerchant(merchantId)
                    }
                }
            },
            onLaunchChannel = { entry ->
                guide.launchChannel(
                    entry,
                    profile?.merchant?.name,
                    skipGuide = preferences.copyGuideDirectJump,
                )
            },
            onLaunchNoteUrl = { url ->
                val outcome = container.channelLauncher.launchNoteUrl(url)
                showMessage(outcome.message)
            },
            contacts = {
                MerchantContactsSection(
                    merchantId, container.merchantContactRepository, container.externalLaunchPort, showMessage,
                    onContactsChanged = { onShareableSaved(null) },
                    onOpenContactReport = { navController.navigate(AppRoutes.CONTACT_REPORT) },
                )
            },
            feedback = {
                MerchantCatalogSourceSection(importedCatalogForMerchant, container, showMessage)
                MerchantFeedbackSection(importedCatalogForMerchant, container.campusListService, showMessage)
            },
            messageAdviceSources = importedCatalogForMerchant.messageAdviceSources(),
            favoriteEntry = { detail, organize ->
                com.campuseats.ui.settings.FavoriteActions(
                    container, com.campuseats.ui.settings.localFavorite(
                        "merchant", merchantId, detail.merchant.name,
                        supplyMode = detail.merchant.supplyMode.code,
                        groupBuyInfo = merchantGroupBuyInfo,
                    ), showMessage, onOrganize = organize,
                )
            },
            takeoutEntry = { detail ->
                MerchantTakeoutEntry(
                    profile = detail,
                    launcher = container.channelLauncher,
                    skipGuide = preferences.copyGuideDirectJump,
                    scope = scope,
                    showMessage = showMessage,
                    present = guide::presentOutcome,
                )
            },
            watchSources = watchSources.filter { it.merchantId == merchantId },
            publicTemplates = merchantTemplates,
            onOpenNotificationWizard = { onOpenSourceWizardForMerchant(merchantId) },
            onOpenGroupListImport = { onOpenScopedGroupListImport(merchantId) },
            groupLinkSlot = { detail, sources, onOpenManualBind, onManageSources ->
                val merchantActivities = groupBuyActivities.filter { it.merchantId == detail.merchant.id }
                val firstActive = merchantActivities.firstOrNull { activity ->
                    com.campuseats.storage.MerchantActiveActivitySummary.isVisible(
                        activity = activity,
                        orders = ordersByActivity[activity.id].orEmpty(),
                        importedOrderIds = pantryTracked.importedOrderIds,
                        nowMillis = container.clock.nowEpochMillis(),
                    )
                }
                MerchantGroupLinkSection(
                    merchantId = detail.merchant.id,
                    supplyMode = detail.merchant.supplyMode,
                    contacts = contactsForMerchant,
                    watchSources = sources,
                    inboxEntries = recentInboxForMerchant,
                    activities = merchantActivities,
                    ordersByActivity = ordersByActivity,
                    importedOrderIds = pantryTracked.importedOrderIds,
                    nowEpochMillis = container.clock.nowEpochMillis(),
                    zoneId = container.clock.zoneId(),
                    launcher = container.externalLaunchPort,
                    showMessage = showMessage,
                    onLinkManual = onOpenManualBind,
                    onOpenNotificationWizard = { onOpenSourceWizardForMerchant(merchantId) },
                    onOpenGroupListImport = { onOpenScopedGroupListImport(merchantId) },
                    onManageSources = onManageSources,
                    onOpenFirstActivity = firstActive?.let { activity ->
                        { navController.navigate(AppRoutes.groupActivityDetail(activity.id)) }
                    },
                )
            },
            smartConfig = { detail, sources ->
                SmartConfigSection(
                    container, detail.merchant, sources, aiCredentialsConfigured,
                    focusGuide = backStackEntry.arguments?.getString("smart") == "true",
                    onIgnore = {
                        scope.launch {
                            runCatching { container.preferencesRepository.dismissSmartConfig(merchantId) }
                                .onFailure { showMessage("忽略引导失败，请重试") }
                        }
                    },
                    showMessage = showMessage,
                    onApplied = { count -> onShareableSaved("已应用 $count 项智能配置") },
                )
            },
            pickupPoints = pickupPoints,
            suspectedRules = suspectedForMerchant,
            onPromoteSuspectedRule = { ruleId ->
                scope.launch {
                    runCatching {
                        container.merchantOperatingProfileService.promoteRule(merchantId, ruleId)
                    }.onFailure { showMessage(it.message ?: "锁定规则失败") }
                        .onSuccess { onShareableSaved("已锁定为规则") }
                }
            },
            onEditAndPromoteSuspectedRule = { ruleId, editedText, pickupPointId ->
                scope.launch {
                    runCatching {
                        container.merchantOperatingProfileService.editAndPromoteRule(
                            merchantId = merchantId,
                            ruleId = ruleId,
                            editedText = editedText,
                            pickupPointId = pickupPointId,
                        )
                    }.onFailure { showMessage(it.message ?: "保存锁定规则失败") }
                        .onSuccess { onShareableSaved("已修改并锁定为规则") }
                }
            },
            onIgnoreSuspectedRule = { ruleId ->
                scope.launch {
                    runCatching {
                        container.merchantOperatingProfileService.ignoreRule(merchantId, ruleId)
                    }.onFailure { showMessage(it.message ?: "屏蔽失败") }
                        .onSuccess { showMessage("已划掉屏蔽") }
                }
            },
            onClearActiveSuspectedRules = {
                runCatching {
                    container.merchantOperatingProfileService.clearActiveRules(merchantId)
                }.onFailure { showMessage(it.message ?: "清空推测规律失败") }
                    .onSuccess { showMessage("已清空全部推测规律") }
            },
            globalKeywords = preferences.globalKeywords,
            trialMerchants = activeMerchants,
            onAddWatchSource = { mid, name, type, keywordList, pointIds ->
                watchSourceBinding.addSource(mid, name, type, keywordList, pointIds)
            },
            onAddWatchSourceWithTemplate = { mid, name, type, keywordList, pointIds, templateId, confirmExpansion ->
                watchSourceBinding.addSource(
                    merchantId = mid,
                    name = name,
                    type = type,
                    keywordList = keywordList,
                    pickupPointIds = pointIds,
                    publicTemplateId = templateId,
                    confirmTriggerExpansion = confirmExpansion,
                )
            },
            onApplyPublicTemplate = { sourceId, templateId, confirmExpansion ->
                watchSourceBinding.applyPublicTemplate(
                    sourceId = sourceId,
                    templateId = templateId,
                    globalKeywords = preferences.globalKeywords,
                    confirmTriggerExpansion = confirmExpansion,
                )
            },
            onUpdateWatchSource = { id, name, keywordList, pointIds ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.updateSource(id, name, keywordList, pointIds)
                    }.onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "更新发团来源失败") }
                }
            },
            onToggleWatchSource = { id, enabled ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.setEnabled(id, enabled)
                    }.onFailure { showMessage(it.message ?: "更新发团来源失败") }
                }
            },
            irregularSourceHints = upgrades.hints,
            onUpgradeSourceToAiHosted = upgrades.upgrade,
            onDismissUpgradeHint = upgrades.dismiss,
            onToggleSignalCreatesActivity = { id, enabled ->
                scope.launch {
                    runCatching {
                        container.watchSourceRepository.setSignalCreatesActivity(id, enabled)
                    }.onFailure { showMessage(it.message ?: "更新信号即开团失败") }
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
                        .onFailure { showMessage(it.message ?: "更新配送约定失败") }
                }
            },
            onDeleteWatchSource = { id ->
                scope.launch {
                    runCatching { container.watchSourceRepository.delete(id) }
                        .onSuccess { onShareableSaved(null) }
                        .onFailure { showMessage(it.message ?: "解绑发团来源失败") }
                }
            },
            onAddPickupPoint = { name -> addPickupFavorite(name) },
            recordsSlot = merchantRecordsSlot ?: defaultRecordsSlot,
            activitiesSlot = { mid ->
                MerchantActiveActivitiesSection(
                    importedOrderIds = pantryTracked.importedOrderIds,
                    merchantId = mid,
                    activities = groupBuyActivities,
                    ordersByActivity = ordersByActivity,
                    nowEpochMillis = container.clock.nowEpochMillis(),
                    onOpenActivity = { activity ->
                        navController.navigate(AppRoutes.groupActivityDetail(activity.id))
                    },
                )
            },
            pantrySlot = { mid ->
                PantryMerchantSectionHost(
                    merchantId = mid,
                    merchants = activeMerchants,
                    items = pantryForMerchant,
                    todayEpochDay = todayEpochDay,
                    onConsume = pantryTracked::consumePantryAndAwait,
                    onUndo = pantryTracked::undoPantryGroupAndAwait,
                    onUndoConsumed = pantryTracked::undoConsumed,
                    onLogMeal = pantryTracked::logPantryMeal,
                    onLogConsumed = pantryTracked::logConsumed,
                    onSaveDraft = pantryTracked::savePantryDraft,
                    onQuickCreateMerchant = quickCreateMerchant,
                )
            },
            trackedSlot = { mid ->
                profile?.merchant?.let { shop ->
                    if (shop.supplyMode.feedsPurchaseAdvice && trackedForMerchant.isNotEmpty()) {
                        val kind = if (shop.supplyMode == SupplyMode.RETAIL_BRAND) FoodShareKind.RETAIL else FoodShareKind.BAKERY
                        FoodShareButton(container, trackedForMerchant.map {
                            SharedFood(kind, it.itemName, shop.name, groupBuyInfo = merchantGroupBuyInfo)
                        }.distinct(), showMessage)
                    }
                }
                TrackedItemsSectionHost(
                    merchantId = mid,
                    items = trackedForMerchant,
                    controller = trackedEditor,
                    onSaveDraft = pantryTracked::saveTrackedDraft,
                    onSetTag = pantryTracked::setTrackedTag,
                    onDelete = pantryTracked::deleteTracked,
                    onOpenDish = { item ->
                        navController.navigate(AppRoutes.dishDetail(item.itemName, mid))
                    },
                )
            },
            menuSlot = { mid ->
                MenuItemMenuHost(
                    container = container,
                    merchantId = mid,
                    supplyMode = profile?.merchant?.supplyMode ?: SupplyMode.ON_SITE,
                    onOpenItem = { itemId -> navController.navigate(AppRoutes.menuItemDetail(itemId)) },
                    onMessage = showMessage,
                )
            },
        )

        // 编辑器弹窗在路由级、滚动容器之外发射，避免弹窗挂载在 verticalScroll 子树内触发重组循环。
        TrackedItemsEditorDialogHost(
            merchantId = merchantId,
            controller = trackedEditor,
            onSaveDraft = pantryTracked::saveTrackedDraft,
        )
    }

    composable(
        route = AppRoutes.MERCHANT_EDIT,
        arguments = listOf(navArgument("merchantId") { type = NavType.StringType }),
    ) { backStackEntry ->
        val groups = currentGroups()
        val existingMerchants = currentActiveMerchants()
        val merchantId = backStackEntry.arguments?.getString("merchantId").orEmpty()
        val profile by remember(merchantId) {
            container.merchantRepository.observeMerchant(merchantId)
        }.collectAsState(initial = null)
        val places by remember { container.placeRepository.observePlaces() }
            .collectAsState(initial = emptyList())
        val linkedPlace by produceState<Place?>(initialValue = null, profile?.merchant?.placeId) {
            val placeId = profile?.merchant?.placeId
            value = if (placeId == null) null else container.placeRepository.getPlace(placeId)
        }

        if (profile != null) {
            MerchantEditorScreen(
                existingProfile = profile,
                initialSupplyMode = profile!!.merchant.supplyMode,
                groups = groups,
                existingMerchants = existingMerchants,
                canteens = places.filter { it.isCanteen },
                storefronts = places.filter { it.merchantId == null },
                linkedPlace = linkedPlace,
                aiNotes = currentPreferences().aiIncludeMerchantNotes,
                onAiNotes = { enabled ->
                    scope.launch { container.preferencesRepository.setAiIncludeMerchantNotes(enabled) }
                },
                onViewExistingMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
                visionDecision = currentVisionDecision(),
                onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onDismissVisionEntry = {
                    scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
                },
                onBack = { navController.popBackStack() },
                onCreateGroupInline = { groupName, onCreated ->
                    scope.launch {
                        runCatching { container.merchantRepository.createGroup(groupName) }
                            .onSuccess(onCreated)
                            .onFailure { showMessage(it.message ?: "创建分组失败") }
                    }
                },
                onRecognizeMenuImage = { uri, onResult ->
                    scope.launch {
                        val result = container.menuRecognitionService.recognize(uri)
                        val friendly = result.exceptionOrNull()?.let { error ->
                            if (error is VisionEntryDisabledException) {
                                Result.failure<com.campuseats.capture.MenuRecognition>(
                                    IllegalStateException(error.reason.disabledMessage),
                                )
                            } else {
                                result
                            }
                        } ?: result
                        withContext(Dispatchers.Main.immediate) { onResult(friendly) }
                    }
                },
                onSave = { draft ->
                    scope.launch {
                        val before = container.captureMerchantForSync(merchantId)
                        runCatching { container.merchantRepository.updateMerchant(draft) }
                            .onSuccess {
                                watchSourceBinding.bindFlagged(it.merchant.id, draft)
                                withContext(Dispatchers.Main.immediate) {
                                    navController.popBackStack()
                                }
                                val count = container.affectedFoodListCount(before)
                                if (count > 0) {
                                    snackbarHostState.showMerchantSyncPrompt(count) {
                                        if (container.authorAccount.author.value?.id == before?.owner) {
                                            navController.navigate(AppRoutes.campusLists(creator = true))
                                        }
                                    }
                                } else {
                                    showMessage("已更新商家“${it.merchant.name}”")
                                }
                            }
                            .onFailure { showMessage(it.message ?: "更新失败") }
                    }
                },
            )
        }
    }

    composable(
        route = AppRoutes.CANTEEN_PICKER,
        arguments = listOf(navArgument("merchantId") { type = NavType.StringType }),
    ) { backStackEntry ->
        val incomingId = backStackEntry.arguments?.getString("merchantId").orEmpty()
        var resolved by remember(incomingId) { mutableStateOf(false) }
        val canteenPlace by produceState<Place?>(initialValue = null, incomingId) {
            // 优先按场所稳定 ID 解析；旧入口传入商家 ID 时回退到商家挂靠的场所。
            value = container.placeRepository.getPlace(incomingId) ?: run {
                val linkedPlaceId = container.merchantRepository.getMerchant(incomingId)?.merchant?.placeId
                linkedPlaceId?.let { container.placeRepository.getPlace(it) }
            }
            resolved = true
        }
        val stalls by produceState<List<Place>>(initialValue = emptyList(), canteenPlace?.id) {
            val canteenId = canteenPlace?.id ?: return@produceState
            value = container.placeRepository.allPlaces().filter { it.parentCanteenId == canteenId }
        }
        val records by remember { container.mealRecordRepository.observeAllRecords() }
            .collectAsState(initial = emptyList())
        val trackedItems by remember { container.trackedItemRepository.observeAll() }
            .collectAsState(initial = emptyList())
        val menuItems by remember { container.menuItemRepository.observeAllMenuItems() }
            .collectAsState(initial = emptyList())
        val current = canteenPlace
        if (current != null) {
            val selection = remember(current, stalls, records, trackedItems, menuItems) {
                CanteenSelectionComposer.compose(current, stalls, records, trackedItems, menuItems)
            }
            CanteenPickerScreen(
                selection = selection,
                shareStall = { stall ->
                    FoodShareButton(container, listOf(SharedFood(
                        FoodShareKind.STALL, stall.name, school = current.school, campus = current.campus,
                        canteen = current.name, floor = stall.floor, stall = stall.name,
                    )), showMessage)
                },
                onBack = { navController.popBackStack() },
                onOpenDish = { dishName, merchantId ->
                    navController.navigate(AppRoutes.dishDetail(dishName, merchantId))
                },
                onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
                onOpenMenuItem = { itemId -> navController.navigate(AppRoutes.menuItemDetail(itemId)) },
            )
        } else if (resolved) {
            CanteenPickerUnavailableScreen(onBack = { navController.popBackStack() })
        }
    }

    composable(
        route = AppRoutes.DISH_DETAIL,
        arguments = listOf(
            navArgument("dishName") { type = NavType.StringType },
            navArgument("merchantId") {
                type = NavType.StringType
                defaultValue = ""
            },
        ),
    ) { backStackEntry ->
        val dishName = backStackEntry.arguments?.getString("dishName").orEmpty()
        val merchantId = backStackEntry.arguments?.getString("merchantId")?.takeIf { it.isNotBlank() }
        val records by remember { container.mealRecordRepository.observeAllRecords() }
            .collectAsState(initial = emptyList())
        val trackedItems by remember { container.trackedItemRepository.observeAll() }
            .collectAsState(initial = emptyList())
        val pantryItems by remember { container.pantryRepository.observeAll() }
            .collectAsState(initial = emptyList())
        val catalogImports by remember { container.database.catalogImportDao().observe() }
            .collectAsState(initial = emptyList())
        val storedTarget by remember { container.preferencesRepository.observeMealTarget() }
            .collectAsState(initial = null)
        val dishGroupBuyInfo by produceState("", merchantId) {
            val merchant = merchantId ?: return@produceState
            value = runCatching {
                com.campuseats.campus.groupBuyInfoByMerchant(
                    container.groupBuyRepository.getAllActivities(),
                    container.clock.nowEpochMillis(),
                    container.clock.zoneId(),
                )[merchant].orEmpty()
            }.getOrDefault("")
        }
        val activeMerchants = currentActiveMerchants()
        val detail = remember(
            dishName, merchantId, records, trackedItems, pantryItems, activeMerchants, catalogImports,
        ) {
            DishDetailComposer.compose(
                dishName = dishName,
                merchantId = merchantId,
                records = records,
                trackedItems = trackedItems,
                pantryItems = pantryItems,
                merchants = activeMerchants,
                catalogImports = catalogImports,
            )
        }
        val resolvedTarget = MealTargetWindow.resolve(
            stored = storedTarget,
            usualSlots = currentPreferences().mealPlanning.usualMealSlots,
            today = todayEpochDay.toLong(),
        )
        val initialTarget = HomeMeal(resolvedTarget.epochDay, resolvedTarget.slot)
        DishDetailScreen(
            detail = detail,
            shareAction = {
                val shop = activeMerchants.firstOrNull { it.merchant.id == merchantId }?.merchant
                val kind = when (shop?.supplyMode) {
                    SupplyMode.RETAIL_BRAND -> FoodShareKind.RETAIL
                    SupplyMode.ONLINE_BAKERY -> FoodShareKind.BAKERY
                    else -> FoodShareKind.DISH
                }
                FoodShareButton(container, listOf(SharedFood(
                    kind, detail.dishName, shop?.name ?: detail.merchantName,
                    canteen = detail.canteen, floor = detail.floor, stall = detail.stall,
                    groupBuyInfo = dishGroupBuyInfo,
                )), showMessage)
            },
            todayEpochDay = todayEpochDay.toLong(),
            initialTarget = initialTarget,
            zoneId = container.clock.zoneId(),
            onBack = { navController.popBackStack() },
            onAddAlternative = { day, slot ->
                scope.launch {
                    val now = container.clock.nowEpochMillis()
                    runCatching {
                        container.preferencesRepository.addDishAlternative(
                            detail.toAlternative(day, slot, now),
                        )
                    }.onSuccess {
                        val pickedLabel = HomeMeal(day, slot).label(todayEpochDay.toLong())
                        val currentLabel = initialTarget.label(todayEpochDay.toLong())
                        val keepNote = if (day != initialTarget.day || slot != initialTarget.slot) {
                            "，${currentLabel}不变"
                        } else {
                            ""
                        }
                        showMessage("已把“${detail.dishName}”加入${pickedLabel}备选$keepNote")
                    }.onFailure { showMessage("备选保存失败，请重试") }
                }
            },
            onLogMeal = {
                val draft = MealRecordDraft(
                    merchantId = detail.merchantId,
                    merchantNameSnapshot = detail.merchantName?.takeIf { detail.merchantId == null },
                    itemNames = listOf(detail.dishName),
                    stall = detail.stall,
                )
                onPrefillMeal(draft)
                if (detail.merchantId != null) {
                    navController.navigate(AppRoutes.newMealRecord(detail.merchantId))
                } else {
                    navController.navigate(AppRoutes.newUnboundMealRecord())
                }
            },
            onOpenMerchant = { id -> navController.navigate(AppRoutes.merchantDetail(id)) },
        )
    }

    composable(
        route = AppRoutes.MENU_ITEM_DETAIL,
        arguments = listOf(navArgument("itemId") { type = NavType.StringType }),
    ) { backStackEntry ->
        val itemId = backStackEntry.arguments?.getString("itemId").orEmpty()
        var detailRefresh by remember(itemId) { mutableStateOf(0) }
        val state by produceState<MenuItemDetailUi?>(initialValue = null, itemId, detailRefresh) {
            val entry = container.menuItemRepository.getItem(itemId) ?: return@produceState
            val history = container.menuItemRepository.historyForItem(itemId)
            val mealHistory = container.mealRecordRepository.historyForMenuItem(itemId)
            val merchant = entry.item.merchantId
                ?.let { container.merchantRepository.getMerchant(it) }
            val merchantName = merchant?.merchant?.name
            val itemLabel = merchant?.merchant?.supplyMode?.menuItemLabel() ?: "单品"
            val place = entry.item.placeId?.let { container.placeRepository.getPlace(it) }
            val parent = place?.parentCanteenId?.let { container.placeRepository.getPlace(it) }
            value = MenuItemDetailUi(entry, history, merchantName, place?.name, itemLabel, mealHistory, place, parent)
        }
        val current = state
        val author by container.authorAccount.author.collectAsState()
        val ownerId = author?.id
        val groupBuyInfo by produceState("", itemId, current?.entry?.item?.merchantId) {
            val merchantId = current?.entry?.item?.merchantId ?: return@produceState
            value = runCatching {
                com.campuseats.campus.groupBuyInfoByMerchant(
                    container.groupBuyRepository.getAllActivities(),
                    container.clock.nowEpochMillis(),
                    container.clock.zoneId(),
                )[merchantId].orEmpty()
            }.getOrDefault("")
        }
        val availableDrafts by produceState<List<Pair<String, String>>>(
            initialValue = emptyList(), itemId, ownerId,
        ) {
            value = runCatching { container.campusListDraftStore.list() }
                .getOrDefault(emptyList())
                .filter { it.owner == null || it.owner == ownerId }
                .map { it.id to it.displayTitle() }
        }
        if (current != null) {
            MenuItemDetailScreen(
                favoriteEntry = {
                    com.campuseats.ui.settings.FavoriteActions(
                        container,
                        com.campuseats.ui.settings.localFavorite(
                            "item", itemId, current.entry.item.name,
                            current.merchantName.orEmpty(), current.placeName.orEmpty(),
                            groupBuyInfo = groupBuyInfo,
                        ),
                        showMessage,
                    )
                },
                shareAction = {
                    val item = current.entry.item
                    val shop = currentActiveMerchants().firstOrNull { it.merchant.id == item.merchantId }?.merchant
                    val kind = when (shop?.supplyMode) {
                        SupplyMode.RETAIL_BRAND -> FoodShareKind.RETAIL
                        SupplyMode.ONLINE_BAKERY -> FoodShareKind.BAKERY
                        else -> FoodShareKind.DISH
                    }
                    FoodShareButton(container, listOf(SharedFood(
                        kind, item.name, current.merchantName,
                        school = current.parent?.school ?: current.place?.school,
                        campus = current.parent?.campus ?: current.place?.campus,
                        canteen = current.parent?.name ?: shop?.canteen,
                        floor = current.place?.floor ?: shop?.floor, stall = current.placeName ?: shop?.stall,
                        priceCents = item.referencePriceCents,
                        groupBuyInfo = groupBuyInfo,
                    )), showMessage)
                },
                launcher = container.externalLaunchPort,
                entry = current.entry,
                history = current.history,
                merchantName = current.merchantName,
                placeName = current.placeName,
                zoneId = container.clock.zoneId(),
                onBack = { navController.popBackStack() },
                mealHistory = current.mealHistory,
                availableDrafts = availableDrafts,
                onLogMeal = {
                    val item = current.entry.item
                    val draft = MealRecordDraft(
                        merchantId = item.merchantId,
                        merchantNameSnapshot = current.merchantName?.takeIf { item.merchantId == null },
                        itemNames = listOf(item.name),
                        stall = current.placeName,
                    )
                    onPrefillMeal(draft)
                    if (item.merchantId != null) {
                        navController.navigate(AppRoutes.newMealRecord(item.merchantId))
                    } else {
                        navController.navigate(AppRoutes.newUnboundMealRecord())
                    }
                },
                onWriteReasonToDraft = { draftId, reason ->
                    scope.launch {
                        val item = current.entry.item
                        runCatching {
                            val draft = container.campusListDraftStore.list()
                                .firstOrNull { it.id == draftId }
                                ?: error("食单草稿不存在")
                            container.campusListDraftStore.save(
                                draft.withRecommendationReason(
                                    item = item,
                                    merchantName = current.merchantName,
                                    placeName = current.placeName,
                                    reason = reason,
                                    nowEpochMillis = container.clock.nowEpochMillis(),
                                ),
                            )
                        }.onSuccess {
                            showMessage("已写入食单草稿")
                        }.onFailure {
                            showMessage("写入食单草稿失败，请重试")
                        }
                    }
                },
                onSaveEdit = { draft ->
                    scope.launch {
                        runCatching {
                            val oldName = current.entry.item.name
                            // 改名时保留旧名到别名，便于后续辨认与检索。
                            val draftToSave = if (draft.name.trim() != oldName) {
                                draft.copy(aliases = (draft.aliases + oldName).distinct())
                            } else {
                                draft
                            }
                            val saved = container.menuItemRepository.upsert(draftToSave)
                            // upsert 的 null 参考价表示沿用旧值；编辑时清空参考价需显式清除。
                            if (draft.referencePriceCents == null && saved.item.referencePriceCents != null) {
                                container.menuItemRepository.setReferencePrice(saved.item.id, null)
                            }
                        }.onSuccess {
                            withContext(Dispatchers.Main.immediate) { detailRefresh += 1 }
                            showMessage("已保存${current.itemLabel}“${draft.name.trim()}”")
                        }.onFailure { showMessage(it.message ?: "保存${current.itemLabel}失败") }
                    }
                },
            )
        }
    }
}

/**
 * 把单品短评的推荐语写入食单草稿，其余字段原样保留：
 * 1. 已存在指向该单品的独立推荐条目时，只更新它的推荐理由；
 * 2. 草稿里的该商家条目恰好推荐了这道菜时，更新该推荐菜的理由；
 * 3. 都没有时追加一条指向该单品的独立推荐条目（与食单编辑器批量添加同构）。
 */
internal fun CampusListDraft.withRecommendationReason(
    item: MenuItem,
    merchantName: String?,
    placeName: String?,
    reason: String,
    nowEpochMillis: Long,
): CampusListDraft {
    val trimmedReason = reason.trim()
    val recId = "menu-item:${item.id}"
    val existingRec = recommendations.firstOrNull { it.sourceMenuItemId == item.id || it.id == recId }
    if (existingRec != null) {
        return copy(
            recommendations = recommendations.map {
                if (it.id == existingRec.id) it.copy(reason = trimmedReason.take(ListRecommendation.MAX_REASON)) else it
            },
            updatedAtEpochMillis = nowEpochMillis,
        )
    }
    val merchantId = item.merchantId
    val merchantEntry = merchants[merchantId]
    val merchantDish = merchantEntry?.recommendedDish
    if (merchantEntry != null && merchantDish != null &&
        merchantDish.name.trim() == item.name.trim()
    ) {
        return copy(
            merchants = merchants + (merchantId to merchantEntry.copy(
                recommendedDish = merchantDish.copy(
                    reason = trimmedReason.take(RecommendedDish.MAX_REASON),
                ),
            )),
            updatedAtEpochMillis = nowEpochMillis,
        )
    }
    val newRec = ListRecommendation(
        id = recId,
        kind = ListRecommendation.KIND_ITEM,
        name = item.name.trim(),
        merchantName = merchantName.orEmpty().trim(),
        placeName = placeName.orEmpty().trim(),
        priceText = formatReferencePrice(item.referencePriceCents),
        reason = trimmedReason,
        sourceMenuItemId = item.id,
        sourcePlaceId = item.placeId,
    ).normalized() ?: return this
    return copy(
        recommendations = recommendations + newRec,
        updatedAtEpochMillis = nowEpochMillis,
    )
}

internal fun NavGraphBuilder.shareImportDestination(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    currentActiveMerchants: () -> List<MerchantProfile>,
    sharedText: String,
    sharedCandidates: List<SharedChannelCandidate>,
) {
    composable(AppRoutes.SHARE_IMPORT) {
        val activeMerchants = currentActiveMerchants()
        ShareImportScreen(
            sharedText = sharedText,
            candidates = sharedCandidates,
            merchants = activeMerchants,
            onBack = { navController.popBackStack() },
            onAttachToMerchant = { candidate, merchantId ->
                scope.launch {
                    runCatching {
                        container.merchantShareImporter.attachToExisting(candidate, merchantId)
                    }
                        .onSuccess {
                            withContext(Dispatchers.Main.immediate) {
                                navController.popBackStack()
                            }
                            showMessage("已把${candidate.platform.displayName}入口挂到该商家")
                        }
                        .onFailure { showMessage(it.message ?: "挂载失败") }
                }
            },
            onCreateMerchant = { candidate, name ->
                scope.launch {
                    runCatching {
                        container.merchantShareImporter.createMerchant(candidate, name)
                    }
                        .onSuccess {
                            withContext(Dispatchers.Main.immediate) {
                                navController.popBackStack()
                            }
                            showMessage("已新建商家并保存入口")
                        }
                        .onFailure { showMessage(it.message ?: "新建失败") }
                }
            },
        )
    }
}

internal fun NavGraphBuilder.groupListImportDestination(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentPreferences: () -> UserPreferences,
    currentVisionDecision: () -> VisionDecision?,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    currentWatchSources: () -> List<WatchSource> = { emptyList() },
) {
    composable(
        route = AppRoutes.GROUP_LIST_IMPORT,
        arguments = listOf(
            navArgument("uri") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("merchantId") {
                type = NavType.StringType
                defaultValue = ""
            },
        ),
    ) { backStackEntry ->
        var publicTemplates by remember { mutableStateOf<Map<String, List<com.campuseats.storage.db.PublicGroupTemplateEntity>>>(emptyMap()) }
        val visionDecision = currentVisionDecision()
        val preferences = currentPreferences()
        val activeMerchants = currentActiveMerchants()
        val watchSources = currentWatchSources()
        LaunchedEffect(activeMerchants) {
            publicTemplates = activeMerchants.associate { profile ->
                profile.merchant.id to container.watchSourceRepository.publicGroupTemplates(profile.merchant.id)
            }
        }
        val imageUri = backStackEntry.arguments?.getString("uri").orEmpty()
        val scopedMerchantId = backStackEntry.arguments?.getString("merchantId").orEmpty().ifBlank { null }
        GroupListImportDialog(
            launcher = container.externalLaunchPort,
            merchants = activeMerchants,
            publicTemplates = publicTemplates,
            recognition = container.groupListImportService,
            photoPort = container.mealPhotoPort,
            visionDecision = visionDecision,
            onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onDismissVisionEntry = {
                scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
            },
            onDismiss = { navController.popBackStack() },
            onConfirm = { decisions ->
                scope.launch {
                    runCatching {
                        container.groupListImportService.save(decisions, preferences.globalKeywords)
                    }.onSuccess { summary ->
                        withContext(Dispatchers.Main.immediate) {
                            navController.popBackStack()
                        }
                        showMessage("已绑定 ${summary.bound} 个发团来源")
                    }.onFailure {
                        showMessage(it.message ?: "导入失败")
                    }
                }
            },
            onQuickCreateMerchant = quickCreateMerchant,
            initialImageUri = imageUri,
            scopedMerchantId = scopedMerchantId,
            globalKeywords = preferences.globalKeywords,
            defaultTriggerAtAll = preferences.newSourceAtAll,
            existingWatchSources = watchSources,
        )
    }
}

@Composable
private fun MerchantRecordsHost(
    container: AppContainer,
    merchantId: String,
    onAddRecord: () -> Unit,
    onEditRecord: (MealRecord) -> Unit,
    onAcceptSuggestion: (StanceSuggestion) -> Unit,
) {
    val profile by remember(merchantId) {
        container.merchantRepository.observeMerchant(merchantId)
    }.collectAsState(initial = null)
    val records by remember(merchantId) {
        container.mealRecordRepository.observeRecords(merchantId)
    }.collectAsState(initial = emptyList())
    val insights by remember(merchantId) {
        container.mealRecordRepository.observeInsights(merchantId)
    }.collectAsState(initial = MealInsights.from(merchantId, emptyList()))
    val suggestion by remember(merchantId) {
        container.mealRecordRepository.observeStanceSuggestion(merchantId)
    }.collectAsState(initial = null)

    val currentProfile: MerchantProfile? = profile
    if (currentProfile != null) {
        MerchantRecordsSection(
            profile = currentProfile,
            records = records,
            insights = insights,
            suggestion = suggestion,
            zoneId = container.clock.zoneId(),
            onAddRecord = onAddRecord,
            onEditRecord = onEditRecord,
            onAcceptSuggestion = onAcceptSuggestion,
        )
    }
}

private data class MenuItemDetailUi(
    val entry: MenuItemEntry,
    val history: List<MenuItemPriceHistory>,
    val merchantName: String?,
    val placeName: String?,
    val itemLabel: String,
    val mealHistory: List<com.campuseats.storage.MenuItemMealHistoryEntry> = emptyList(),
    val place: Place? = null,
    val parent: Place? = null,
)
