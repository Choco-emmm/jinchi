package com.campuseats.ui.meal

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.campuseats.capture.ParsedBillOrder
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.notify.computeWeeklyNotificationStats
import com.campuseats.parser.L2Draft
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MenuItemDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.AppRoutes
import com.campuseats.ui.capture.MealCaptureScreen
import com.campuseats.ui.capture.MealCaptureUiState
import com.campuseats.ui.capture.MealL2AssistUi
import com.campuseats.ui.capture.SmartCaptureHostState
import com.campuseats.ui.eat.DailyRecommendationHost
import com.campuseats.ui.pantry.PantryScreenshotImportDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun NavGraphBuilder.mealDestinations(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentVisionDecision: () -> VisionDecision?,
    currentMealRecords: () -> List<MealRecord>,
    currentMerchantNames: () -> Map<String, String>,
    prefill: MutableState<MealRecordDraft?>,
    assist: MutableState<MealL2AssistUi>,
    dailyHost: DailyRecommendationHost,
    captureHost: SmartCaptureHostState,
    onCreateRecord: () -> Unit,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    onMealSaved: (MealRecordDraft) -> Unit = { showMessage("已记录这一餐") },
) {
    var mealPrefill by prefill
    var mealL2State by assist

    fun requestMealL2(rawText: String) {
        if (rawText.isBlank()) return
        scope.launch {
            val config = container.l2AssistedParseService.currentConfig()
            if (!config.isConfigured) {
                mealL2State = MealL2AssistUi.NotConfigured
                return@launch
            }
            mealL2State = MealL2AssistUi.Running
            val result = container.l2AssistedParseService.assist(rawText)
            result.onSuccess { mealL2State = MealL2AssistUi.Ready(it) }
                .onFailure { mealL2State = MealL2AssistUi.Failed(it.message ?: "AI 辅助解析失败") }
        }
    }

    // 编辑器识图入口的商家新建回调：与首页快捷区同一套 service，新建后记住别名。
    val createMealMerchant: suspend (ParsedBillOrder, String) -> String? = { order, name ->
        runCatching { container.merchantRepository.createQuickMerchant(name, SupplyMode.DELIVERY) }
            .onSuccess { created ->
                if (order.merchantName.isNotBlank()) {
                    container.mealCaptureService.rememberAlias(created.merchant.id, order.merchantName)
                }
            }.getOrNull()?.merchant?.id
    }
    val quickCreateMealMerchant: suspend (String, SupplyMode) -> String? = { name, mode ->
        runCatching { container.merchantRepository.createQuickMerchant(name, mode) }
            .getOrNull()?.merchant?.id
    }

    fun startMealRecord(
        order: ParsedBillOrder,
        merchantId: String,
        sourceImageUri: String? = null,
    ) {
        mealPrefill = container.mealCaptureService.toDraft(
            order,
            merchantId,
            sourcePhotoUri = sourceImageUri,
        )
        navController.navigate(AppRoutes.newMealRecord(merchantId)) {
            popUpTo(AppRoutes.MEAL_CAPTURE) { inclusive = true }
        }
    }

    /** L2 草稿回填：仍走既有商家匹配 / 新建流程，用户在编辑器点保存才落库。 */
    fun applyMealL2Draft(draft: L2Draft) {
        val order = ParsedBillOrder(
            merchantName = draft.merchantName ?: "",
            paidPriceCents = draft.paidPriceCents,
            couponNote = draft.couponNote,
            itemNames = draft.itemNames,
            cancelled = false,
            nonFood = false,
        )
        val matched = container.mealCaptureService.matchMerchant(order.merchantName, currentActiveMerchants())
        if (matched != null) {
            startMealRecord(order, matched.merchant.id)
            return
        }
        scope.launch {
            runCatching {
                container.merchantRepository.createMerchant(
                    com.campuseats.storage.MerchantDraft(
                        name = order.merchantName.ifBlank { "未命名商家" },
                        supplyMode = SupplyMode.DELIVERY,
                        aliases = emptyList(),
                        channels = emptyList(),
                    )
                )
            }.onSuccess { created ->
                startMealRecord(order, created.merchant.id)
                showMessage("已新建商家，记得补上真实渠道入口")
            }.onFailure { showMessage(it.message ?: "新建商家失败") }
        }
    }

    composable(AppRoutes.MEAL_LEDGER) {
        MealLedgerScreen(
            records = currentMealRecords(),
            merchantNames = currentMerchantNames(),
            zoneId = container.clock.zoneId(),
            onEditRecord = { record ->
                navController.navigate(AppRoutes.editMealRecord(record.id, record.merchantId))
            },
            onCreateRecord = onCreateRecord,
            onBack = { navController.popBackStack() },
        )
    }

    composable(AppRoutes.MEAL_REVIEW) {
        val hideAmounts by remember {
            container.preferencesRepository.observeHideAmounts()
        }.collectAsState(initial = false)
        val purchases by remember { container.groupBuyOrderRepository.observeOrders() }.collectAsState(initial = emptyList())
        val inventory by remember { container.pantryRepository.observeAll() }.collectAsState(initial = emptyList())
        val direct by remember { container.pantryRepository.observePurchases() }.collectAsState(initial = emptyList())
        var editingPantry by remember { mutableStateOf<com.campuseats.storage.PantryItem?>(null) }
        var editingDepletedSpend by remember { mutableStateOf<com.campuseats.storage.PantryItem?>(null) }
        val zone = container.clock.zoneId()
        val now = container.clock.nowEpochMillis()
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val weeklyStats by remember(container, today, zone) {
            // 与用餐复盘一致，按本地日期覆盖今天和此前六天。
            val start = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            combine(
                container.captureAuditLogRepository.observeLogs(),
                container.groupBuyRepository.observeActivities(),
            ) { logs, activities ->
                computeWeeklyNotificationStats(logs, activities, start, end)
            }.flowOn(Dispatchers.Default)
        }.collectAsState(initial = null)
        MealReviewScreen(
            weeklyStats = weeklyStats,
            onRepeat = { record ->
                mealPrefill = MealRecordDraft(
                    merchantId = record.merchantId, merchantNameSnapshot = record.merchantNameSnapshot,
                    placeId = record.placeId, stall = record.stall, itemNames = record.itemNames,
                    items = record.items.map {
                        it.copy(paidPriceCents = null, sentiment = null, reviewNote = null,
                            consumeId = null, consumeValueCents = null, pantryBatchId = null)
                    },
                )
                navController.navigate(record.merchantId?.let { AppRoutes.newMealRecord(it) } ?: AppRoutes.MEAL_NEW_UNBOUND)
            },
            direct = direct,
            orders = purchases,
            pantry = inventory,
            records = currentMealRecords(),
            merchantNames = currentMerchantNames(),
            zoneId = zone,
            nowEpochMillis = now,
            hideAmounts = hideAmounts,
            onEditRecord = { record ->
                navController.navigate(AppRoutes.editMealRecord(record.id, record.merchantId))
            },
            onOpenActivity = { activityId ->
                navController.navigate(AppRoutes.groupActivityDetail(activityId))
            },
            onEditPantryItem = { item ->
                if (item.isDepleted) {
                    editingDepletedSpend = item
                } else {
                    editingPantry = item
                }
            },
            onBack = { navController.popBackStack() },
        )
        editingPantry?.let { target ->
            com.campuseats.ui.pantry.PantryEditorDialog(
                existing = target,
                merchants = currentActiveMerchants(),
                todayEpochDay = container.clock.today().toEpochDay().toInt(),
                onDismiss = { editingPantry = null },
                onSave = { draft ->
                    container.pantryRepository.editStock(target, draft)
                    editingPantry = null
                },
                onDelete = {
                    container.pantryRepository.delete(target.id)
                    editingPantry = null
                },
            )
        }
        editingDepletedSpend?.let { target ->
            var amountText by remember(target.id) {
                mutableStateOf(
                    target.allocatedPaidCents?.let { com.campuseats.core.Money.formatYuanPlain(it) }.orEmpty(),
                )
            }
            var errorText by remember(target.id) { mutableStateOf<String?>(null) }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { editingDepletedSpend = null },
                title = { androidx.compose.material3.Text("更正囤货支出") },
                text = {
                    androidx.compose.foundation.layout.Column(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.Text(
                            "${target.itemName}（已用完批次）当前计入支出 ${com.campuseats.core.Money.formatYuan(target.allocatedPaidCents)}。留空保存可从支出中移除。",
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it; errorText = null },
                            label = { androidx.compose.material3.Text("这批实付总额（元，留空清除）") },
                            singleLine = true,
                        )
                        errorText?.let {
                            androidx.compose.material3.Text(
                                it,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.Button(
                        onClick = {
                            val trimmed = amountText.trim()
                            val parsed = if (trimmed.isEmpty()) null else com.campuseats.core.Money.parseYuanToCents(trimmed)
                            if (trimmed.isNotEmpty() && (parsed == null || parsed < 0)) {
                                errorText = "请输入有效金额"
                            } else {
                                scope.launch {
                                    runCatching { container.pantryRepository.updateStandaloneAllocatedPaid(target.id, parsed) }
                                        .onSuccess {
                                            editingDepletedSpend = null
                                            showMessage("已更新该批囤货支出")
                                        }
                                        .onFailure { showMessage(it.message ?: "更新失败") }
                                }
                            }
                        },
                    ) { androidx.compose.material3.Text("保存") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { editingDepletedSpend = null }) {
                        androidx.compose.material3.Text("取消")
                    }
                },
            )
        }
    }

    composable(AppRoutes.MEAL_CALENDAR) {
        val hideAmounts by remember {
            container.preferencesRepository.observeHideAmounts()
        }.collectAsState(initial = false)
        MealCalendarScreen(
            records = currentMealRecords(),
            merchantNames = currentMerchantNames(),
            zoneId = container.clock.zoneId(),
            nowEpochMillis = container.clock.nowEpochMillis(),
            hideAmounts = hideAmounts,
            onEditRecord = { record ->
                navController.navigate(AppRoutes.editMealRecord(record.id, record.merchantId))
            },
            onCreateRecordForDay = { day ->
                val zone = container.clock.zoneId()
                mealPrefill = MealRecordDraft(
                    eatenAtEpochMillis = day.atStartOfDay(zone).toInstant().toEpochMilli(),
                )
                navController.navigate(AppRoutes.newUnboundMealRecord())
            },
            onBack = { navController.popBackStack() },
        )
    }

    val savingMeal = java.util.concurrent.atomic.AtomicBoolean()
    fun saveNewMeal(draft: MealRecordDraft) {
        if (!savingMeal.compareAndSet(false, true)) return
        scope.launch {
            runCatching { container.mealRecordRepository.upsert(draft) }
                .onSuccess {
                    mealPrefill = null
                    dailyHost.markDirty()
                    withContext(Dispatchers.Main.immediate) {
                        navController.popBackStack()
                    }
                    onMealSaved(draft)
                }
                .onFailure { showMessage(it.message ?: "保存失败") }
        }.invokeOnCompletion { savingMeal.set(false) }
    }

    composable(
        route = AppRoutes.MEAL_NEW,
        arguments = listOf(navArgument("merchantId") { type = NavType.StringType }),
    ) { backStackEntry ->
        DisposableEffect(Unit) {
            onDispose { mealPrefill = null }
        }
        val merchantId = backStackEntry.arguments?.getString("merchantId").orEmpty()
        val profile by remember(merchantId) {
            container.merchantRepository.observeMerchant(merchantId)
        }.collectAsState(initial = null)
        val mealSuggestions by remember(merchantId) {
            combine(
                container.trackedItemRepository.observeForMerchant(merchantId),
                container.mealRecordRepository.observeRecords(merchantId),
            ) { tracked, records ->
                MealSuggestions.from(tracked, records, container.clock.nowEpochMillis())
            }
        }.collectAsState(initial = emptyList())
        val menuItems by remember {
            container.menuItemRepository.observeAllMenuItems()
        }.collectAsState(initial = emptyList())

        profile?.let { merchantProfile ->
            MealRecordEditorScreen(
            history = currentMealRecords(),
                merchant = merchantProfile,
                existing = null,
                nowEpochMillis = container.clock.nowEpochMillis(),
                zoneId = container.clock.zoneId(),
                photoPort = container.mealPhotoPort,
                prefill = mealPrefill?.takeIf { it.merchantId == merchantId },
                suggestions = mealSuggestions,
                availableMerchants = currentActiveMerchants(),
                menuItems = menuItems,
                loadSources = { rememberMealSources(container, menuItems) },
                merchantNames = currentMerchantNames(),
                mealCaptureService = container.mealCaptureService,
                visionDecision = currentVisionDecision(),
                onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onDismissVisionEntry = {
                    scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
                },
                mealL2State = mealL2State,
                onRequestMealL2 = { requestMealL2(it) },
                onApplyMealL2Draft = { applyMealL2Draft(it) },
                onDismissMealL2 = { mealL2State = MealL2AssistUi.Idle },
                onCreateMealMerchant = createMealMerchant,
                onQuickCreateMealMerchant = quickCreateMealMerchant,
                onCreateMenuItem = { merchantId, name ->
                    runCatching {
                        container.menuItemRepository.upsert(
                            MenuItemDraft(merchantId = merchantId, name = name),
                        ).item
                    }.getOrNull()
                },
                onBack = { mealPrefill = null; navController.popBackStack() },
                onSave = ::saveNewMeal,
            )
        }
    }

    composable(
        route = AppRoutes.MEAL_NEW_UNBOUND,
    ) {
        val menuItems by remember {
            container.menuItemRepository.observeAllMenuItems()
        }.collectAsState(initial = emptyList())
        DisposableEffect(Unit) {
            onDispose { mealPrefill = null }
        }
        MealRecordEditorScreen(
            history = currentMealRecords(),
            merchant = null,
            existing = null,
            nowEpochMillis = container.clock.nowEpochMillis(),
            zoneId = container.clock.zoneId(),
            photoPort = container.mealPhotoPort,
            prefill = mealPrefill?.takeIf { it.merchantId.isNullOrBlank() },
            suggestions = emptyList(),
            availableMerchants = currentActiveMerchants(),
            menuItems = menuItems,
                loadSources = { rememberMealSources(container, menuItems) },
            merchantNames = currentMerchantNames(),
            mealCaptureService = container.mealCaptureService,
            visionDecision = currentVisionDecision(),
            onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onDismissVisionEntry = {
                    scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
                },
            mealL2State = mealL2State,
            onRequestMealL2 = { requestMealL2(it) },
            onApplyMealL2Draft = { applyMealL2Draft(it) },
            onDismissMealL2 = { mealL2State = MealL2AssistUi.Idle },
            onCreateMealMerchant = createMealMerchant,
            onQuickCreateMealMerchant = quickCreateMealMerchant,
            onCreateMenuItem = { merchantId, name ->
                runCatching {
                    container.menuItemRepository.upsert(
                        MenuItemDraft(merchantId = merchantId, name = name),
                    ).item
                }.getOrNull()
            },
            onBack = { mealPrefill = null; navController.popBackStack() },
            onSave = ::saveNewMeal,
        )
    }

    composable(
        route = AppRoutes.MEAL_EDIT,
        arguments = listOf(
            navArgument("recordId") { type = NavType.StringType },
            navArgument("merchantId") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
        ),
    ) { backStackEntry ->
        val merchantIdArg = backStackEntry.arguments?.getString("merchantId")
        val recordId = backStackEntry.arguments?.getString("recordId").orEmpty()
        val record by remember(recordId) {
            container.mealRecordRepository.observeRecord(recordId)
        }.collectAsState(initial = null)
        val boundMerchantId = record?.merchantId ?: merchantIdArg
        val profile by remember(boundMerchantId) {
            container.merchantRepository.observeMerchant(boundMerchantId ?: "")
        }.collectAsState(initial = null)
        val mealSuggestions by remember(boundMerchantId) {
            if (boundMerchantId == null) {
                flowOf(emptyList())
            } else {
                combine(
                    container.trackedItemRepository.observeForMerchant(boundMerchantId),
                    container.mealRecordRepository.observeRecords(boundMerchantId),
                ) { tracked, records ->
                    MealSuggestions.from(tracked, records, container.clock.nowEpochMillis())
                }
            }
        }.collectAsState(initial = emptyList())
        val menuItems by remember {
            container.menuItemRepository.observeAllMenuItems()
        }.collectAsState(initial = emptyList())

        if (record != null && (boundMerchantId == null || profile != null)) {
            MealRecordEditorScreen(
            history = currentMealRecords(),
                merchant = profile,
                existing = record,
                onUndoConsumption = { ids ->
                    scope.launch {
                        val restored = container.pantryRepository.undoLinkedConsumption(ids)
                        if (restored) {
                            navController.popBackStack()
                            showMessage("已恢复库存并解除关联，用餐记录和评价已保留")
                        } else showMessage("库存已经变化，无法撤销")
                    }
                },
                nowEpochMillis = container.clock.nowEpochMillis(),
                zoneId = container.clock.zoneId(),
                photoPort = container.mealPhotoPort,
                suggestions = mealSuggestions,
                availableMerchants = currentActiveMerchants(),
                menuItems = menuItems,
                loadSources = { rememberMealSources(container, menuItems) },
                merchantNames = currentMerchantNames(),
                mealCaptureService = container.mealCaptureService,
                visionDecision = currentVisionDecision(),
                onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
                onDismissVisionEntry = {
                    scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
                },
                mealL2State = mealL2State,
                onRequestMealL2 = { requestMealL2(it) },
                onApplyMealL2Draft = { applyMealL2Draft(it) },
                onDismissMealL2 = { mealL2State = MealL2AssistUi.Idle },
                onCreateMealMerchant = createMealMerchant,
                onQuickCreateMealMerchant = quickCreateMealMerchant,
                onCreateMenuItem = { merchantId, name ->
                    runCatching {
                        container.menuItemRepository.upsert(
                            MenuItemDraft(merchantId = merchantId, name = name),
                        ).item
                    }.getOrNull()
                },
                onBack = { navController.popBackStack() },
                onSave = { draft ->
                    if (savingMeal.compareAndSet(false, true)) scope.launch {
                        runCatching { container.mealRecordRepository.upsert(draft) }
                            .onSuccess {
                                dailyHost.markDirty()
                                withContext(Dispatchers.Main.immediate) {
                                    navController.popBackStack()
                                }
                                showMessage("已更新用餐记录")
                            }
                            .onFailure { showMessage(it.message ?: "保存失败") }
                    }.invokeOnCompletion { savingMeal.set(false) }
                },
                onDelete = { id ->
                    scope.launch {
                        try {
                            container.mealRecordRepository.delete(id)
                        } catch (e: IllegalArgumentException) {
                            showMessage(e.message ?: "删除失败")
                            return@launch
                        }
                        withContext(Dispatchers.Main.immediate) {
                            navController.popBackStack()
                        }
                        showMessage("已删除用餐记录")
                    }
                },
            )
        }
    }

    composable(
        route = AppRoutes.MEAL_CAPTURE,
        arguments = listOf(navArgument("uri") { type = NavType.StringType }),
    ) { backStackEntry ->
        val imageUri = backStackEntry.arguments?.getString("uri").orEmpty()
        var retryToken by remember { mutableStateOf(0) }
        val prefilled = captureHost.prefilledMeal
        val state by produceState<MealCaptureUiState>(
            initialValue = MealCaptureUiState.Loading,
            imageUri,
            retryToken,
        ) {
            value = MealCaptureUiState.Loading
            value = when {
                prefilled != null -> MealCaptureUiState.Ready(prefilled)
                else -> runCatching { container.mealCaptureService.analyze(imageUri) }
                    .fold(
                        onSuccess = { result ->
                            result.fold(
                                onSuccess = { MealCaptureUiState.Ready(it) },
                                onFailure = { error ->
                                    when (error) {
                                        is VisionEntryDisabledException ->
                                            MealCaptureUiState.Disabled(error.reason.disabledMessage)
                                        else -> MealCaptureUiState.Failed(error.message ?: "识别失败")
                                    }
                                },
                            )
                        },
                        onFailure = { error ->
                            when (error) {
                                is VisionEntryDisabledException ->
                                    MealCaptureUiState.Disabled(error.reason.disabledMessage)
                                else -> MealCaptureUiState.Failed(error.message ?: "识别失败")
                            }
                        },
                    )
            }
        }
        LaunchedEffect(state) { captureHost.clearPrefillMeal() }

        LaunchedEffect(imageUri, retryToken) { mealL2State = MealL2AssistUi.Idle }

        MealCaptureScreen(
            state = state,
            merchants = currentActiveMerchants(),
            l2State = mealL2State,
            onBack = { navController.popBackStack() },
            onRetry = { retryToken += 1 },
            onManual = {
                mealPrefill = null
                navController.navigate(AppRoutes.newUnboundMealRecord()) {
                    popUpTo(AppRoutes.MEAL_CAPTURE) { inclusive = true }
                }
            },
            onRequestL2 = {
                val rawText = (state as? MealCaptureUiState.Ready)?.result?.rawText.orEmpty()
                requestMealL2(rawText)
            },
            onApplyL2Draft = { draft -> applyMealL2Draft(draft) },
            onOpenByokSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onDismissL2 = { mealL2State = MealL2AssistUi.Idle },
            onUseOrder = { order, merchantId, rememberAlias ->
                scope.launch {
                    if (rememberAlias) {
                        runCatching {
                            container.mealCaptureService.rememberAlias(merchantId, order.merchantName)
                        }
                    }
                    withContext(Dispatchers.Main.immediate) {
                        startMealRecord(order, merchantId, sourceImageUri = imageUri)
                    }
                }
            },
            onCreateMerchant = { order, name, rememberAlias ->
                scope.launch {
                    runCatching {
                        val created = container.merchantRepository.createQuickMerchant(
                            name = name,
                            supplyMode = SupplyMode.DELIVERY,
                        )
                        if (rememberAlias && order.merchantName.isNotBlank()) {
                            container.mealCaptureService.rememberAlias(
                                created.merchant.id,
                                order.merchantName,
                            )
                        }
                        created
                    }
                        .onSuccess { created ->
                            withContext(Dispatchers.Main.immediate) {
                                startMealRecord(order, created.merchant.id, sourceImageUri = imageUri)
                            }
                            showMessage("已新建商家，记得补上真实渠道入口")
                        }
                        .onFailure { showMessage(it.message ?: "新建商家失败") }
                }
            },
            onQuickCreateMerchant = quickCreateMerchant,
        )
    }
}

internal fun NavGraphBuilder.pantryImportDestination(
    container: AppContainer,
    navController: NavHostController,
    showMessage: (String) -> Unit,
    currentActiveMerchants: () -> List<MerchantProfile>,
    currentVisionDecision: () -> VisionDecision?,
    quickCreateMerchant: suspend (String, SupplyMode) -> String?,
    todayEpochDay: Int,
) {
    composable(
        route = AppRoutes.PANTRY_IMPORT,
        arguments = listOf(navArgument("uri") { type = NavType.StringType }),
    ) { backStackEntry ->
        val imageUri = backStackEntry.arguments?.getString("uri").orEmpty()
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        PantryScreenshotImportDialog(
            merchants = currentActiveMerchants(),
            todayEpochDay = todayEpochDay,
            recognition = container.orderRecognitionService,
            photoPort = container.mealPhotoPort,
            visionDecision = currentVisionDecision(),
            onOpenAiSettings = { navController.navigate(AppRoutes.BYOK_SETTINGS) },
            onDismissVisionEntry = {
                scope.launch { container.preferencesRepository.setAiVisionEntryDismissed(true) }
            },
            onDismiss = { navController.popBackStack() },
            onConfirm = { drafts ->
                val imported = container.pantryRepository.importPantryItems(drafts)
                showMessage("已入库 ${imported.size} 条囤货条目")
            },
            onQuickCreateMerchant = quickCreateMerchant,
            initialImageUri = imageUri,
        )
    }
}
