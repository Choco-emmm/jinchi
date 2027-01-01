package com.campuseats.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.LocalProfile
import com.campuseats.storage.MealHomeSection
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.OnboardingDraft
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.displayTitle
import com.campuseats.storage.isEligibleForDailyPool
import com.campuseats.storage.TentativeMeal
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.ui.components.AddChannelEntryButton
import com.campuseats.ui.components.JinchiTitle
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.SupplyModePill
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.pantry.PantryHomeCard
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.ToastOrange
import java.time.ZoneId

enum class HomeTab(val label: String, val icon: ImageVector) {
    TODAY("今日", Icons.Default.Restaurant),
    GROUP_BUYS("开团", Icons.AutoMirrored.Filled.EventNote),
    PANTRY("囤货", Icons.Default.Kitchen),
    MERCHANTS("商家", Icons.Default.Store),
    PROFILE("我的", Icons.Default.Person),
}

data class HomeScreenSlots(
    val keepAliveHint: (@Composable () -> Unit)? = null,
    val urgentBanner: (@Composable () -> Unit)? = null,
    val updateBanner: (@Composable () -> Unit)? = null,
    val firstCaptureFeedback: (@Composable () -> Unit)? = null,
    val profileUpdateEntry: (@Composable () -> Unit)? = null,
    val profileUpdatePrompt: (@Composable () -> Unit)? = null,
    val eatQuickCapture: @Composable () -> Unit = {},
    val eatDecisionContent: (@Composable (List<MerchantProfile>, Long, MealSlot) -> Unit)? = null,
    val priceCheckSection: @Composable () -> Unit = {},
    val groupQuickCapture: @Composable () -> Unit = {},
    val groupActivityContent: (@Composable (List<MerchantProfile>, ActivityListSegment, GroupBuyActivityMode?) -> Unit)? = null,
    val groupBottomOverlay: (@Composable () -> Unit)? = null,
    val onConsumeStock: ((PantryItem) -> Unit)? = null,
    val onEditStock: ((PantryItem) -> Unit)? = null,
    val pantryNotice: (@Composable () -> Unit)? = null,
    val pantryBody: @Composable (Modifier, PaddingValues) -> Unit = { _, _ -> },
    val groupTopBarAction: (@Composable () -> Unit)? = null,
    val merchantManagementBody: @Composable () -> Unit = {},
    val tasteProfileEntry: @Composable () -> Unit = {},
    val myListsEntry: (@Composable () -> Unit)? = null,
    val profile: LocalProfile? = null,
    val hideAmounts: Boolean = false,
    val onOpenReview: () -> Unit = {},
    val onOpenCalendar: () -> Unit = {},
    val onOpenOnboarding: (() -> Unit)? = null,
    val onSaveProfile: (LocalProfile) -> Unit = {},
    val onToggleHideAmounts: (Boolean) -> Unit = {},
    val quickAdd: QuickAddActions = QuickAddActions(),
    val pickupEvidence: PickupEvidence = PickupEvidence(),
    val onReadPickup: (String) -> Unit = {},
    val takeoutPlatforms: Set<String>? = null,
    val previousNight: Boolean = false,
    val selectionVersion: Int = 0,
    val onCampusSelection: () -> Unit = {},
    val interacting: (Long, MealSlot) -> Boolean = { _, _ -> false },
    val manualMealTarget: Boolean = false,
    val tentativeChoice: TentativeMeal? = null,
    val completedMeals: List<GroupBuyActivity> = emptyList(),
    val pickedUpOrders: List<TakeoutOrder> = emptyList(),
    val onConfirmTarget: ((String, Long, MealSlot) -> Unit)? = null,
    val clock: com.campuseats.core.Clock? = null,
    val dismissedAdvice: Set<String>? = null,
    val onDismissAdvice: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    merchants: List<MerchantProfile>,
    slots: HomeScreenSlots,
    onOpenMerchants: () -> Unit,
    onCreateMerchant: (SupplyMode) -> Unit,
    onOpenMerchantDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    onOpenBackup: () -> Unit,
    onOpenCampusLists: () -> Unit = {},
    onOpenCreator: () -> Unit = {},
    onOpenContactReport: () -> Unit = {},
    onOpenContactExtraction: () -> Unit = {},
    onOpenByokSettings: () -> Unit,
    onOpenNotifySettings: () -> Unit,
    listenerNeedsRepair: Boolean = false,
    onOpenPickupPoints: () -> Unit = {},
    onOpenScheduleReminder: () -> Unit = {},
    onOpenMealPlanningPreferences: () -> Unit = {},
    mealPlanningPreferences: MealPlanningPreferences = MealPlanningPreferences(),
    todayEpochDay: Int = 0,
    mealTargetEpochDay: Long = todayEpochDay.toLong(),
    mealTargetSlot: MealSlot = MealSlot.LUNCH,
    onMealTargetDateChange: (Long) -> Unit = {},
    onMealTargetSlotChange: (MealSlot) -> Unit = {},
    startupPending: Boolean = false,
    listenerConnected: Boolean = false,
    onStartupDismiss: () -> Unit = {},
    onStartupMeal: () -> Unit = {},
    onStartupGroup: () -> Unit = {},
    onStartupBind: () -> Unit = {},
    mealPlanningOnboardingPending: Boolean = false,
    onFinishMealPlanningOnboarding: (MealPlanningPreferences) -> Unit = {},
    onSkipMealPlanningOnboarding: () -> Unit = {},
    onboardingDraft: OnboardingDraft? = null,
    onSaveOnboardingDraft: (OnboardingDraft?) -> Unit = {},
    onSaveOnboardingTaste: (List<String>, List<String>, Long?) -> Unit = { _, _, _ -> },
    pendingShareCount: Int = 0,
    onPendingShares: () -> Unit = onOpenCampusLists,
    keepAlivePending: Boolean = false,
    defaultProvince: String? = null,
    copyGuideDirectJump: Boolean = false,
    onToggleCopyGuideDirectJump: (Boolean) -> Unit = {},
    onResetCopyGuideDirectJump: () -> Unit = {},
    onOpenProvince: () -> Unit = {},
    onOpenMealLedger: () -> Unit = {},
    onPickCaptureImage: () -> Unit = {},
    onCaptureCamera: () -> Unit = {},
    onPasteCaptureText: () -> Unit = {},
    onOpenPoolRules: () -> Unit = {},
    pantryUrgent: List<PantryItem> = emptyList(),
    pantryStock: List<PantryItem> = emptyList(),
    pantryMerchantNames: Map<String, String> = emptyMap(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    nowEpochMillis: Long = 0L,
    bookableActivities: List<GroupBuyActivity> = emptyList(),
    onlineGroupBuyActivities: List<GroupBuyActivity> = emptyList(),
    pendingVerificationActivities: List<GroupBuyActivity> = emptyList(),
    pendingReceipts: (@Composable () -> Unit)? = null,
    pendingPickupEntries: List<PendingPickupEntry> = emptyList(),
    takeoutOrders: List<com.campuseats.takeout.TakeoutOrder> = emptyList(),
    onMarkTakeoutPickedUp: (String) -> Unit = {},
    onConfirmTakeoutOwnMeal: (String) -> Unit = {},
    onMarkTakeoutOtherPerson: (String) -> Unit = {},
    onMarkTakeoutDrink: (String) -> Unit = {},
    homeMerchantNames: Map<String, String> = emptyMap(),
    onOpenGroupActivity: (GroupBuyActivity) -> Unit = {},
    onCompleteCampusActivity: (String) -> Unit = {},
    pickupPointName: (String?) -> String? = { null },
    onHomeSectionUse: (MealHomeSection) -> Unit = {},
    mealRecords: List<MealRecord> = emptyList(),
    direct: List<com.campuseats.storage.Purchase> = emptyList(),
    purchaseOrders: List<com.campuseats.storage.GroupBuyOrder> = emptyList(),
    purchaseStock: List<com.campuseats.storage.PantryItem> = emptyList(),
) {
    val tabState = rememberSaveableStateHolder()
    var tabName by rememberSaveable { mutableStateOf(HomeTab.TODAY.name) }
    if (mealPlanningOnboardingPending) {
        MealGuide(
            initial = mealPlanningPreferences,
            draft = onboardingDraft,
            onDraftChange = onSaveOnboardingDraft,
            onFinish = onFinishMealPlanningOnboarding,
            onStartPantryAdd = {
                tabState.removeState(HomeTab.PANTRY.name)
                tabName = HomeTab.PANTRY.name
                slots.quickAdd.onAddPantry?.invoke()
            },
            onStartMealRecord = onStartupMeal,
            onSaveOnboardingTaste = onSaveOnboardingTaste,
            onDiscover = onOpenCampusLists,
            onAddMerchant = onCreateMerchant,
            onNotify = onOpenNotifySettings,
            onModel = onOpenByokSettings,
            onRestore = onOpenBackup,
            onSkip = onSkipMealPlanningOnboarding,
            pendingShareCount = pendingShareCount,
            onPendingShares = onPendingShares,
        )
        return
    }
    var campusMeal by rememberSaveable { mutableStateOf<HomeMeal?>(null) }
    // 进入开团 Tab 时分段的预选值：首页兜底直达「待核实」时写入，普通「查看全部」回到可订中。
    var groupInitialMode by rememberSaveable { mutableStateOf<GroupBuyActivityMode?>(null) }
    var groupInitialSegment by rememberSaveable { mutableStateOf(ActivityListSegment.BOOKABLE) }
    var quickAddOpen by rememberSaveable { mutableStateOf(false) }

    val daily = MealPlanningScene.DELIVERY in mealPlanningPreferences.enabledScenes
    val groups = MealPlanningScene.GROUP_BUYS in mealPlanningPreferences.enabledScenes
    val pantry = MealPlanningScene.PANTRY in mealPlanningPreferences.enabledScenes
    val tabs = HomeTab.entries.filter {
        when (it) {
            HomeTab.GROUP_BUYS -> groups
            HomeTab.PANTRY -> pantry
            else -> true
        }
    }
    val selectedTab = tabs.find { it.name == tabName } ?: HomeTab.TODAY
    androidx.compose.runtime.LaunchedEffect(selectedTab, tabName) {
        if (selectedTab.name != tabName) tabName = selectedTab.name
    }

    // 今日直达指定分区或现货时，不能让先前的筛选和滚动位置遮住目标。
    fun openFromToday(tab: HomeTab) {
        tabState.removeState(tab.name)
        tabName = tab.name
    }

    // 使用次数在点牌时就写入，等下次进入今日再重排，避免把刚揭晓的牌移出视口。
    val usageAtEntry = androidx.compose.runtime.remember(
        selectedTab, mealPlanningPreferences.smartHomeOrder,
    ) { mealPlanningPreferences.homeSectionUsage }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = slots.clock
    val now = if (clock == null || selectedTab != HomeTab.TODAY) nowEpochMillis else {
        androidx.compose.runtime.produceState(clock.nowEpochMillis(), clock, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    value = clock.nowEpochMillis()
                    kotlinx.coroutines.delay(30_000)
                }
            }
        }.value
    }
    val today = slots.clock?.let { java.time.Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate().toEpochDay() }
        ?: todayEpochDay.toLong()
    val orders = if (!daily) emptyList() else (takeoutOrders + slots.pickedUpOrders).filter {
        it.manual || slots.takeoutPlatforms == null || it.platform.name in slots.takeoutPlatforms
    }
    val activeOrders = orders.filter { it.isActive && it.cancelledAtEpochMillis == null }
    // 历史订单仍有独立的履约入口，不开启已关闭的团餐推荐模块。
    val entries = pendingPickupEntries.filter { groups || it is PendingPickupEntry.LegacyOrderEntry }
    val arranged = TodayDynamicLayoutPolicy.arranged(
        if (groups) entries.mapNotNull { it.activity } + slots.completedMeals else emptyList(),
        orders, zoneId,
    )
    val requested = if (slots.previousNight) HomeMeal(today - 1, MealSlot.LATE_NIGHT)
        else HomeMeal(mealTargetEpochDay, mealTargetSlot)
    // 不在已揭牌、比较或选择餐次时因时钟刷新切走目标。
    var previousFocus by remember(selectedTab, requested, today, arranged, mealPlanningPreferences.usualMealSlots) {
        mutableStateOf<HomeMeal?>(null)
    }
    val manual = slots.previousNight || slots.manualMealTarget || requested == campusMeal ||
        requested.day > today
    // 回看已有安排时仍可追加。先选定空餐次、随后才确认购买时从该餐次继续。
    val lookingBack = rememberSaveable(requested, manual, slots.selectionVersion) { requested in arranged }
    val target = previousFocus?.takeIf { !manual && slots.interacting(it.day, it.slot) }
        ?: TodayDynamicLayoutPolicy.target(
            requested, today, mealPlanningPreferences, arranged,
            manual = manual && lookingBack,
            nowEpochMillis = now,
            zone = zoneId,
            startAtCurrent = manual,
        )
    androidx.compose.runtime.SideEffect { previousFocus = target }
    val (recent, earlier) = entries.partition { entry ->
        val date = entry.activity?.let { HomeGroupSummary.displayMealDate(it, zoneId) }
        date == null || date.toEpochDay() >= today || date.toEpochDay() == target.day
    }
    val campusOffers = if (!groups) emptyList() else bookableActivities.filter {
        now == 0L || HomeGroupSummary.isHomeBookable(it, now, zoneId)
    }
    val sections = TodayDynamicLayoutPolicy.sections(
        mealPlanningPreferences, usageAtEntry,
        campusAvailable = !daily && campusOffers.any {
            it.mealSlot?.name == target.slot.name &&
                HomeGroupSummary.displayMealDate(it, zoneId)?.toEpochDay() == target.day
        },
    )
    val bookable = if (MealHomeSection.GROUP_OVERVIEW !in sections) emptyList() else
        campusOffers.sortedBy { it.cutoffAtEpochMillis ?: Long.MAX_VALUE }
    val online = if (MealHomeSection.ONLINE_GROUP_BUYS !in sections) emptyList() else
        onlineGroupBuyActivities.filter { now == 0L || HomeGroupSummary.isHomeOnlineOverview(it, now, zoneId) }
            .sortedBy { it.cutoffAtEpochMillis ?: Long.MAX_VALUE }
    var shownAdvice by rememberSaveable { mutableStateOf<String?>(null) }
    val advice = slots.dismissedAdvice?.takeIf { selectedTab == HomeTab.TODAY }?.let { dismissed ->
        com.campuseats.recommend.jubaoProactiveAdvice(
            stock = if (pantry) pantryStock else emptyList(),
            activities = bookable + online,
            favorites = merchants.filter { it.merchant.stance == MerchantStance.FAVORITE }
                .mapTo(mutableSetOf()) { it.merchant.id },
            merchantNames = merchants.filter { it.merchant.stance != MerchantStance.AVOID }
                .associate { it.merchant.id to it.merchant.name },
            pickups = recent.mapNotNull { it.activity },
            pointName = pickupPointName,
            now = now, zone = zoneId, today = today, dismissed = dismissed,
        )?.takeIf { shownAdvice == null || shownAdvice == it.id }
    }
    if (advice != null && shownAdvice == null) {
        androidx.compose.runtime.SideEffect { shownAdvice = advice.id }
    }
    val dailyMerchants = merchants.filter {
        it.merchant.supplyMode.feedsDailyRecommendation &&
            it.merchant.isEligibleForDailyPool(target.day.toInt())
    }
    val groupBuyMerchants = merchants.filter { profile ->
        profile.merchant.supplyMode == SupplyMode.ONLINE_BAKERY ||
            profile.merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (selectedTab != HomeTab.MERCHANTS) TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    JinchiTitle(selectedTab.label, modifier = Modifier.testTag("home_top_bar_title"))
                },
                actions = {
                    if (groups && listenerNeedsRepair &&
                        (selectedTab == HomeTab.TODAY || selectedTab == HomeTab.GROUP_BUYS)
                    ) {
                        IconButton(onClick = onOpenNotifySettings, modifier = Modifier.testTag("repair_listener")) {
                            Icon(Icons.Default.NotificationsOff, "修复监听", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (selectedTab == HomeTab.GROUP_BUYS || selectedTab == HomeTab.PANTRY) {
                        slots.groupTopBarAction?.invoke()
                    }
                    // 双入口之一：今日页右上角直达用餐记录完整列表（另一入口在「我的」页复盘卡片）。
                    if (daily && selectedTab == HomeTab.TODAY) {
                        IconButton(
                            onClick = onOpenMealLedger,
                            modifier = Modifier.testTag("topbar_meal_ledger"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "用餐记录")
                        }
                    }
                    QuickAddButton { quickAddOpen = true }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { tabName = tab.name },
                        icon = {
                            Icon(
                                tab.icon,
                                contentDescription = null,
                                modifier = Modifier.drawBehind {
                                    if (selectedTab == tab) {
                                        val pill = Size(48.dp.toPx(), 32.dp.toPx())
                                        drawRoundRect(
                                            ToastGold,
                                            topLeft = center - Offset(pill.width / 2, pill.height / 2),
                                            size = pill,
                                            cornerRadius = CornerRadius(pill.height / 2),
                                        )
                                    }
                                },
                            )
                        },
                        label = { Text(tab.label, fontWeight = FontWeight.Bold) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Color.Transparent,
                            selectedIconColor = ToastCocoa,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.testTag("tab_${tab.name}"),
                    )
                }
            }
        },
    ) { innerPadding ->
        tabState.SaveableStateProvider(selectedTab.name) {
            when (selectedTab) {
                HomeTab.TODAY -> TodayActionHomeBody(
                    merchants = dailyMerchants,
                    advice = advice,
                    slots = slots.copy(
                        keepAliveHint = slots.keepAliveHint.takeIf { groups },
                        firstCaptureFeedback = slots.firstCaptureFeedback.takeIf { groups },
                        urgentBanner = slots.urgentBanner.takeIf { MealHomeSection.GROUP_OVERVIEW in sections },
                        pantryNotice = slots.pantryNotice.takeIf { pantry },
                    ),
                    contentPadding = innerPadding,
                    onCreateMerchant = { onCreateMerchant(SupplyMode.DELIVERY) },
                    onOpenMerchants = onOpenMerchants,
                    onOpenMerchantDetail = onOpenMerchantDetail,
                    onLaunchPreferred = onLaunchPreferred,
                    onEditMerchant = onEditMerchant,
                    pantryUrgent = if (pantry) pantryUrgent else emptyList(),
                    pantryStock = if (pantry) pantryStock else emptyList(),
                    pantryMerchantNames = pantryMerchantNames,
                    todayEpochDay = today.toInt(),
                    nowEpochMillis = now,
                    overview = TodayDynamicLayoutPolicy.overview(
                        bookable + online, now,
                        urgentBannerVisible = slots.urgentBanner != null && MealHomeSection.GROUP_OVERVIEW in sections,
                    ),
                    zoneId = zoneId,
                    bookableActivities = bookable,
                    onlineGroupBuyActivities = online,
                    orderedHomeSections = sections,
                    onHomeSectionUse = onHomeSectionUse,
                    showGroupOverview = MealHomeSection.GROUP_OVERVIEW in sections,
                    showFlipCards = MealHomeSection.FLIP_CARDS in sections,
                    startupCard = if (!startupPending) null else ({ openPantry ->
                        StartupCard(
                            groups = groups,
                            daily = daily,
                            pantry = pantry,
                            merchantsEmpty = merchants.isEmpty(),
                            connected = listenerConnected,
                            addMerchant = { onCreateMerchant(SupplyMode.DELIVERY) },
                            meal = onStartupMeal,
                            group = onStartupGroup,
                            notify = onOpenNotifySettings,
                            bind = onStartupBind,
                            openPantry = openPantry,
                            restore = onOpenBackup,
                            dismiss = onStartupDismiss,
                        )
                    }),
                    mealTargetEpochDay = target.day,
                    mealTargetSlot = target.slot,
                    campusMeal = campusMeal?.takeIf { it.day >= todayEpochDay },
                    onCampusMealChange = { meal ->
                        campusMeal = meal
                        if (meal != null) {
                            slots.onCampusSelection()
                            onMealTargetDateChange(meal.day)
                            onMealTargetSlotChange(meal.slot)
                        }
                    },
                    pendingVerificationActivities = if (!groups) emptyList() else pendingVerificationActivities.filter {
                        now == 0L || HomeGroupSummary.isHomePendingVerification(it, now, zoneId)
                    },
                    pendingReceipts = pendingReceipts.takeIf { groups },
                    pendingPickupEntries = recent,
                    earlierPickups = earlier,
                    daily = daily,
                    takeoutOrders = activeOrders,
                    onMarkTakeoutPickedUp = onMarkTakeoutPickedUp,
                    onConfirmTakeoutOwnMeal = { id ->
                        slots.onConfirmTarget?.invoke(id, target.day, target.slot) ?: onConfirmTakeoutOwnMeal(id)
                    },
                    onMarkTakeoutOtherPerson = onMarkTakeoutOtherPerson,
                    onMarkTakeoutDrink = onMarkTakeoutDrink,
                    homeMerchantNames = homeMerchantNames,
                    onOpenGroupActivity = onOpenGroupActivity,
                    onCompleteCampusActivity = onCompleteCampusActivity,
                    pickupPointName = pickupPointName,
                    onOpenPantry = {
                        openFromToday(HomeTab.PANTRY)
                    },
                    onOpenAllGroupBuys = {
                        groupInitialSegment = ActivityListSegment.BOOKABLE
                        groupInitialMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL
                        openFromToday(HomeTab.GROUP_BUYS)
                    },
                    onOpenPendingVerification = {
                        groupInitialMode = null
                        groupInitialSegment = ActivityListSegment.PENDING_VERIFICATION
                        openFromToday(HomeTab.GROUP_BUYS)
                    },
                )
                HomeTab.GROUP_BUYS -> Box(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                ) {
                    GroupBuysAndLeadsTabBody(
                        merchants = groupBuyMerchants,
                        slots = slots,
                        contentPadding = PaddingValues(0.dp),
                        initialSegment = groupInitialSegment,
                        initialMode = groupInitialMode,
                        onCreateMerchant = { onCreateMerchant(SupplyMode.ONLINE_BAKERY) },
                        onOpenMerchants = onOpenMerchants,
                        onOpenMerchantDetail = onOpenMerchantDetail,
                        onLaunchPreferred = onLaunchPreferred,
                        onEditMerchant = onEditMerchant,
                        modifier = Modifier.fillMaxSize(),
                    )
                    slots.groupBottomOverlay?.let { overlay ->
                        Box(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        ) {
                            overlay()
                        }
                    }
                }
                HomeTab.PANTRY -> slots.pantryBody(
                    Modifier.fillMaxSize().padding(innerPadding),
                    PaddingValues(0.dp),
                )
                HomeTab.MERCHANTS -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.campuseats.ui.place.LocalDirectoryAction provides { QuickAddButton { quickAddOpen = true } },
                    ) {
                        slots.merchantManagementBody()
                    }
                }
                HomeTab.PROFILE -> {
                    slots.profileUpdatePrompt?.invoke()
                    ProfileTabBody(
                        dailyEnabled = daily,
                        groupsEnabled = groups,
                        pantryEnabled = pantry,
                        contentPadding = innerPadding,
                        keepAlivePending = keepAlivePending,
                        defaultProvince = defaultProvince,
                        onOpenProvince = onOpenProvince,
                        onOpenBackup = onOpenBackup,
                        onOpenCreator = onOpenCreator,
                        onOpenCampusLists = onOpenCampusLists,
                        onOpenContactReport = onOpenContactReport,
                        onOpenContactExtraction = onOpenContactExtraction,
                        onOpenNotifySettings = onOpenNotifySettings,
                        onOpenByokSettings = onOpenByokSettings,
                        onOpenPickupPoints = onOpenPickupPoints,
                        onOpenScheduleReminder = onOpenScheduleReminder,
                        onOpenMealPlanningPreferences = onOpenMealPlanningPreferences,
                        onOpenMealLedger = onOpenMealLedger,
                        onOpenPoolRules = onOpenPoolRules,
                        updateEntry = slots.profileUpdateEntry,
                        tasteProfileEntry = { slots.tasteProfileEntry() },
                        myListsEntry = slots.myListsEntry,
                        mealRecords = mealRecords,
                        merchantNames = homeMerchantNames,
                        direct = direct,
                        purchaseOrders = purchaseOrders,
                        purchaseStock = purchaseStock,
                        profile = slots.profile,
                        hideAmounts = slots.hideAmounts,
                        zoneId = zoneId,
                        nowEpochMillis = nowEpochMillis,
                        onOpenReview = slots.onOpenReview,
                        onOpenCalendar = slots.onOpenCalendar,
                        onOpenOnboarding = slots.onOpenOnboarding,
                        onSaveProfile = slots.onSaveProfile,
                        onToggleHideAmounts = slots.onToggleHideAmounts,
                        copyGuideDirectJump = copyGuideDirectJump,
                        onToggleCopyGuideDirectJump = onToggleCopyGuideDirectJump,
                        onResetCopyGuideDirectJump = onResetCopyGuideDirectJump,
                    )
                }
            }
        }
    }

    if (quickAddOpen) {
        QuickAddSheet(
            entries = buildQuickAddEntries(selectedTab, mealPlanningPreferences.enabledScenes, slots.quickAdd),
            onDismiss = { quickAddOpen = false },
        )
    }
}

/** 履约和紧急提醒不受选餐目标、普通模块开关或排序影响。 */
@Composable
private fun TodayActionHomeBody(
    merchants: List<MerchantProfile>,
    slots: HomeScreenSlots,
    contentPadding: PaddingValues,
    onCreateMerchant: () -> Unit,
    onOpenMerchants: () -> Unit,
    onOpenMerchantDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    pantryUrgent: List<PantryItem>,
    advice: com.campuseats.recommend.JubaoAdvice?,
    pantryStock: List<PantryItem>,
    pantryMerchantNames: Map<String, String>,
    todayEpochDay: Int,
    nowEpochMillis: Long,
    overview: String,
    zoneId: ZoneId,
    bookableActivities: List<GroupBuyActivity>,
    onlineGroupBuyActivities: List<GroupBuyActivity>,
    showGroupOverview: Boolean,
    showFlipCards: Boolean,
    orderedHomeSections: List<MealHomeSection>,
    onHomeSectionUse: (MealHomeSection) -> Unit,
    startupCard: (@Composable (() -> Unit) -> Unit)?,
    mealTargetEpochDay: Long,
    mealTargetSlot: MealSlot,
    campusMeal: HomeMeal?,
    onCampusMealChange: (HomeMeal?) -> Unit,
    pendingVerificationActivities: List<GroupBuyActivity>,
    pendingReceipts: (@Composable () -> Unit)?,
    pendingPickupEntries: List<PendingPickupEntry>,
    earlierPickups: List<PendingPickupEntry>,
    daily: Boolean,
    takeoutOrders: List<com.campuseats.takeout.TakeoutOrder>,
    onMarkTakeoutPickedUp: (String) -> Unit,
    onConfirmTakeoutOwnMeal: (String) -> Unit,
    onMarkTakeoutOtherPerson: (String) -> Unit,
    onMarkTakeoutDrink: (String) -> Unit,
    homeMerchantNames: Map<String, String>,
    onOpenGroupActivity: (GroupBuyActivity) -> Unit,
    onCompleteCampusActivity: (String) -> Unit = {},
    pickupPointName: (String?) -> String?,
    onOpenPantry: () -> Unit,
    onOpenAllGroupBuys: () -> Unit,
    onOpenPendingVerification: () -> Unit = {},
) {
    var completing by rememberSaveable { mutableStateOf<String?>(null) }
    val pending = pendingPickupEntries + earlierPickups
    val showLogMeal = daily && completing != null &&
        pending.none { "campus-${it.activity?.id}" == completing } &&
        takeoutOrders.none { "takeout-${it.id}" == completing }

    val todayReceipts = pickupReceipts(
        pendingPickupEntries, takeoutOrders, daily, nowEpochMillis, slots.pickupEvidence, zoneId, pickupPointName,
    )
    val ticketState = rememberPickupTicketState(todayReceipts)
    val smallPoster = todayReceipts.any {
        (it.entry is PendingPickupEntry.CampusActivityEntry || it.arrived) && ticketState.isOpen(it)
    }

    @Composable
    fun Receipts(entries: List<PendingPickupEntry>, orders: List<TakeoutOrder>, state: PickupTicketState? = null) {
        HomePickupReceiptsSection(
            ticketState = state,
            entries = entries,
            orders = orders,
            takeoutEnabled = daily,
            todayEpochDay = todayEpochDay.toLong(),
            zoneId = zoneId,
            nowEpochMillis = nowEpochMillis,
            evidence = slots.pickupEvidence,
            pickupPointName = pickupPointName,
            onOpenActivity = {
                slots.onReadPickup(it.id)
                onOpenGroupActivity(it)
            },
            onCompleteCampusActivity = {
                completing = "campus-$it"
                onCompleteCampusActivity(it)
            },
            onMarkedPickedUp = { id ->
                if (orders.any { it.id == id && it.advancesToNextMeal }) completing = "takeout-$id"
                onMarkTakeoutPickedUp(id)
            },
            onConfirmOwnMeal = onConfirmTakeoutOwnMeal,
            onConfirmOwnMealSlot = { order, day, slot ->
                slots.onConfirmTarget?.invoke(order.id, day, slot) ?: onConfirmTakeoutOwnMeal(order.id)
            },
            onMarkOtherPerson = onMarkTakeoutOtherPerson,
            onMarkDrink = onMarkTakeoutDrink,
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .testTag("home_today_action_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (pendingPickupEntries.isNotEmpty() || takeoutOrders.isNotEmpty()) item(key = "pickups") {
            Column(Modifier.testTag("home_today_todos")) {
                Box(if (pendingPickupEntries.isEmpty()) Modifier else Modifier.testTag("home_pending_pickup")) {
                    Box(if (takeoutOrders.isEmpty()) Modifier else Modifier.testTag("home_takeout")) {
                        Receipts(pendingPickupEntries, takeoutOrders, ticketState)
                    }
                }
            }
        }
        if (overview.isNotEmpty() || slots.urgentBanner != null) item(key = "urgent_banner") {
            Column {
                if (overview.isNotEmpty()) Text(
                    overview, Modifier.testTag("home_offline_overview"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                slots.urgentBanner?.invoke()
            }
        }
        fun LazyListScope.mealAdvice() {
            if (advice != null) item(key = "jubao_advice") {
                JubaoAdviceCard(advice) { slots.onDismissAdvice(advice.id) }
            }
        }
        if (!showFlipCards) mealAdvice()
        if (showLogMeal) slots.quickAdd.onRecordMeal?.let { log ->
            item(key = "log_pickup") {
                TextButton(
                    onClick = {
                        completing = null
                        log()
                    },
                    modifier = Modifier.testTag("home_log_pickup"),
                ) {
                    Text("记一餐")
                }
            }
        }
        if (showFlipCards) {
            val choice = slots.tentativeChoice?.takeIf { it.day == mealTargetEpochDay && it.slot == mealTargetSlot }
            val activity = bookableActivities.firstOrNull { it.id == choice?.activityId }
            val merchant = merchants.firstOrNull {
                it.merchant.id == choice?.merchantId && it.merchant.stance != MerchantStance.AVOID
            }
            if (activity != null || (choice?.activityId == null && merchant != null)) {
                item(key = "order_choice") {
                    FilledTonalButton(
                        onClick = {
                            if (activity != null) onOpenGroupActivity(activity)
                            else if (merchant != null) onLaunchPreferred(merchant)
                        },
                        modifier = Modifier.fillMaxWidth().testTag("home_order_choice"),
                    ) {
                        val name = activity?.let { homeMerchantNames[it.merchantId] ?: it.summary }
                            ?: merchant?.merchant?.name
                        Text(if (name.isNullOrBlank()) "去下单" else "去下单 · $name")
                    }
                }
            }
        }
        if (startupCard != null) item(key = "startup") { startupCard(onOpenPantry) }
        slots.firstCaptureFeedback?.let { feedback -> item(key = "first_capture_feedback") { feedback() } }
        slots.pantryNotice?.let { notice -> item(key = "pantry_notice") { notice() } }

        // ② 只筛选可订团餐。翻牌目标、线上团购和履约提醒各自独立。
        val groupOverviewSection: LazyListScope.() -> Unit = {
            if (showGroupOverview && (bookableActivities.isNotEmpty() || campusMeal != null)) item(key = "home_group_overview") {
                val today = todayEpochDay.toLong()
                val visible = remember(bookableActivities, campusMeal, zoneId) {
                    if (campusMeal == null) bookableActivities else bookableActivities.filter {
                        it.mealSlot?.name == campusMeal.slot.name &&
                            HomeGroupSummary.displayMealDate(it, zoneId)?.toEpochDay() == campusMeal.day
                    }
                }
                HomeBookableMealsSection(
                    activities = visible,
                    merchantNames = homeMerchantNames,
                    todayEpochDay = today,
                    targetLabel = campusMeal?.label(today) ?: "全部可订",
                    otherCount = bookableActivities.size - visible.size,
                    onFilter = { dismiss ->
                        CampusMealFilter(today, campusMeal, onCampusMealChange, dismiss)
                    },
                    zoneId = zoneId,
                    onOpenActivity = { activity ->
                        onHomeSectionUse(MealHomeSection.GROUP_OVERVIEW)
                        onOpenGroupActivity(activity)
                    },
                    onOpenAll = {
                        onHomeSectionUse(MealHomeSection.GROUP_OVERVIEW)
                        onOpenAllGroupBuys()
                    },
                    pickupPointName = pickupPointName,
                )
            }
        }
        val onlineSection: LazyListScope.() -> Unit = {
            if (onlineGroupBuyActivities.isNotEmpty()) item(key = "home_online_group_buys") {
                HomeOnlineGroupBuysSection(
                    activities = onlineGroupBuyActivities,
                    merchantNames = homeMerchantNames,
                    zoneId = zoneId,
                    onOpenActivity = { activity ->
                        onHomeSectionUse(MealHomeSection.ONLINE_GROUP_BUYS)
                        onOpenGroupActivity(activity)
                    },
                )
            }
        }

        val flipCardsSection: LazyListScope.() -> Unit = {
            if (slots.eatDecisionContent != null) {
                item(key = "home_flip_cards") {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.campuseats.ui.eat.LocalCompactMealPoster provides smallPoster,
                    ) {
                        slots.eatDecisionContent.invoke(merchants, mealTargetEpochDay, mealTargetSlot)
                    }
                }
            } else if (merchants.isEmpty()) {
                item(key = "home_flip_cards") {
                    HomeEmptyGuideCard(
                        title = "还没有常吃或团餐商家",
                        description = "先加几家常吃的外卖或团餐店，马上开始翻牌。",
                        actionText = "添加第一家商家",
                        onAction = onCreateMerchant,
                        tag = "eat_empty_guide",
                    )
                }
            } else {
                item(key = "home_flip_cards_overview") {
                    val eligibleCount = merchants.count { it.merchant.stance != MerchantStance.AVOID }
                    HomeOverviewBanner(
                        title = "今日可选商家池",
                        subtitle = "共 ${merchants.size} 家（推荐候选 ${eligibleCount} 家，已自动避开避雷商家）",
                        onManageClick = onOpenMerchants,
                    )
                }
                items(merchants.take(6), key = { "home_flip_merchant_${it.merchant.id}" }) { profile ->
                    HomeQuickMerchantCard(
                        profile = profile,
                        onClick = { onOpenMerchantDetail(profile.merchant.id) },
                        onLaunchPreferred = { onLaunchPreferred(profile) },
                        onEdit = { onEditMerchant(profile.merchant.id) },
                    )
                }
            }
        }
        orderedHomeSections.forEach { section ->
            when (section) {
                MealHomeSection.FLIP_CARDS -> if (showFlipCards) {
                    flipCardsSection()
                }
                MealHomeSection.GROUP_OVERVIEW -> groupOverviewSection()
                MealHomeSection.ONLINE_GROUP_BUYS -> onlineSection()
            }
        }
        if (showFlipCards) mealAdvice()
        // ②.5 待核实开团兜底：近 24 小时新落库、缺时间 / 低置信度、尚未归档的活动。
        if (pendingVerificationActivities.isNotEmpty()) item(key = "pending_verification") {
            HomePendingVerificationSection(
                activities = pendingVerificationActivities,
                onClick = onOpenPendingVerification,
            )
        }

        if (pendingReceipts != null) item(key = "pending_receipts") { pendingReceipts() }
        if (pantryStock.isNotEmpty()) item(key = "home_pantry") {
            PantryHomeCard(
                urgent = pantryUrgent,
                stock = pantryStock,
                merchantNames = pantryMerchantNames,
                todayEpochDay = todayEpochDay,
                onClick = onOpenPantry,
                onConsume = slots.onConsumeStock,
                onEdit = slots.onEditStock,
            )
        }
        if (earlierPickups.isNotEmpty()) item(key = "earlier_pickups") {
            Receipts(earlierPickups, emptyList())
        }
        slots.updateBanner?.let { banner -> item(key = "update_banner") { banner() } }
        slots.keepAliveHint?.let { hint -> item(key = "keep_alive_hint") { hint() } }
    }
}

@Composable
private fun GroupBuysAndLeadsTabBody(
    merchants: List<MerchantProfile>,
    slots: HomeScreenSlots,
    contentPadding: PaddingValues,
    initialSegment: ActivityListSegment,
    initialMode: GroupBuyActivityMode?,
    onCreateMerchant: () -> Unit,
    onOpenMerchants: () -> Unit,
    onOpenMerchantDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding),

        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { slots.groupQuickCapture() }

        if (slots.groupActivityContent != null) {
            item { slots.groupActivityContent.invoke(merchants, initialSegment, initialMode) }
        } else if (merchants.isEmpty()) {
            item {
                HomeEmptyGuideCard(
                    title = "还没有开团追踪商家",
                    description = "添加团购店或团餐群，统一追开团与截单。",
                    actionText = "添加开团商家",
                    onAction = onCreateMerchant,
                    tag = "group_empty_guide",
                )
            }
        } else {
            item {
                HomeOverviewBanner(
                    title = "已追踪开团商家",
                    subtitle = "共 ${merchants.size} 家（涵盖校园团餐与线上团购）",
                    onManageClick = onOpenMerchants,
                )
            }
            items(merchants.take(6), key = { it.merchant.id }) { profile ->
                HomeQuickMerchantCard(
                    profile = profile,
                    onClick = { onOpenMerchantDetail(profile.merchant.id) },
                    onLaunchPreferred = { onLaunchPreferred(profile) },
                    onEdit = { onEditMerchant(profile.merchant.id) },
                )
            }
        }
        // 今日页已有保活提示，开团页保留入口并优先展示可订场次。
        slots.keepAliveHint?.let { hint -> item { hint() } }
    }
}

@Composable
private fun HomeEmptyGuideCard(
    title: String,
    description: String,
    actionText: String,
    onAction: () -> Unit,
    tag: String,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAction) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(actionText)
            }
        }
    }
}

@Composable
private fun HomeOverviewBanner(
    title: String,
    subtitle: String,
    onManageClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onManageClick,
                modifier = Modifier.testTag("home_manage_merchants"),
            ) {
                Text("全部")
            }
        }
    }
}

@Composable
private fun HomeQuickMerchantCard(
    profile: MerchantProfile,
    onClick: () -> Unit,
    onLaunchPreferred: () -> Unit,
    onEdit: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = profile.merchant.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SupplyModePill(profile.merchant.supplyMode)
                    StancePill(profile.merchant.stance)
                }
                profile.preferredChannel?.let { preferred ->
                    Text(
                        text = "首选入口：${preferred.displayTitle()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (profile.channels.isEmpty()) {
                AddChannelEntryButton(onEdit = onEdit)
            } else {
                FilledTonalButton(
                    onClick = onLaunchPreferred,
                    modifier = Modifier.testTag("launch_preferred_button"),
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
        }
    }
}

@Composable
private fun StartupCard(
    groups: Boolean, daily: Boolean, pantry: Boolean, merchantsEmpty: Boolean, connected: Boolean,
    addMerchant: () -> Unit,
    meal: () -> Unit, group: () -> Unit, notify: () -> Unit, bind: () -> Unit,
    openPantry: () -> Unit, restore: () -> Unit, dismiss: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().testTag("startup_card"), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(when {
                groups -> "先记一场团，或自动追踪群消息"
                daily -> "今天吃了什么？"
                pantry -> "从冰箱里的第一样食物开始"
                else -> "从已有记录开始"
            }, style = MaterialTheme.typography.titleMedium)
            if (groups) {
                Button(onClick = group, modifier = Modifier.testTag("startup_group")) { Text("手动添加开团") }
                TextButton(onClick = if (connected) bind else notify, modifier = Modifier.testTag(if (connected) "startup_bind" else "startup_notify")) {
                    Text(if (connected) "绑定常用群" else "可选 · 接入群通知")
                }
            }
            if (daily && merchantsEmpty) {
                Button(onClick = addMerchant, modifier = Modifier.testTag("startup_add_merchant")) {
                    Text("添加第一家商家")
                }
            }
            if (daily) TextButton(onClick = meal, modifier = Modifier.testTag("startup_record_meal")) {
                Text("记下第一餐")
            }
            if (pantry && !daily && !groups) Button(onClick = openPantry) { Text("去囤货页添加") }
            Row {
                TextButton(onClick = restore) { Text("恢复个人备份") }
                TextButton(onClick = dismiss, modifier = Modifier.testTag("startup_dismiss")) { Text("不再提示") }
            }
        }
    }
}

@Composable
private fun QuickAddButton(open: () -> Unit) {
    IconButton(
        onClick = open,
        modifier = Modifier.testTag("topbar_smart_capture"),
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = "智能捕获",
            tint = ToastCocoa,
            modifier = Modifier.drawBehind {
                drawCircle(ToastCocoa, 18.dp.toPx(), center + Offset(2.dp.toPx(), 2.dp.toPx()))
                drawCircle(ToastCocoa, 18.dp.toPx())
                drawCircle(ToastOrange, 16.dp.toPx())
            },
        )
    }
}
