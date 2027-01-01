package com.campuseats.core

import kotlinx.coroutines.flow.map

import android.content.Context
import com.campuseats.capture.AndroidMealPhotoPort
import com.campuseats.capture.GroupBuyActiveImportService
import com.campuseats.capture.GroupBuyCaptureService
import com.campuseats.capture.GroupBuyDismissalPort
import com.campuseats.capture.CoroutineDurableInboxScheduler
import com.campuseats.capture.DurableInboxConsumerService
import com.campuseats.capture.L2AssistedParseService
import com.campuseats.capture.SourceSmartConfigService
import com.campuseats.capture.SourceSmartConfigApplier
import com.campuseats.capture.MealPhotoPort
import com.campuseats.capture.MealCaptureService
import com.campuseats.capture.MerchantLearningService
import com.campuseats.capture.MerchantOperatingProfileService
import com.campuseats.capture.MerchantShareImporter
import com.campuseats.groupbuy.GroupBuyOrderFulfillmentService
import com.campuseats.groupbuy.GroupBuyUrgentProvider
import com.campuseats.parser.AndroidSecretStore
import com.campuseats.parser.ByokConfig
import com.campuseats.parser.AuditedL2Transport
import com.campuseats.parser.HttpUrlConnectionL2Transport
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.L2Transport
import com.campuseats.parser.OpenAiCompatibleL2Client
import com.campuseats.parser.SecretStore
import com.campuseats.notify.ActiveNotificationSource
import com.campuseats.notify.AndroidActiveNotificationSource
import com.campuseats.notify.AndroidNotificationGateway
import com.campuseats.notify.AndroidKeepAlivePort
import com.campuseats.notify.AndroidNotificationReconnectPort
import com.campuseats.notify.AndroidWakeLockPort
import com.campuseats.notify.KeepAlivePort
import com.campuseats.notify.NoOpActiveNotificationSource
import com.campuseats.notify.AndroidNotificationDismissPort
import com.campuseats.notify.NoOpKeepAlivePort
import com.campuseats.notify.NoOpNotificationGateway
import com.campuseats.notify.NoOpNotificationReconnectPort
import com.campuseats.notify.NoOpWakeLockPort
import com.campuseats.notify.NotificationCaptureOrchestrator
import com.campuseats.takeout.TakeoutOrderService
import com.campuseats.notify.NotificationGateway
import com.campuseats.notify.NotificationListenerConnectionController
import com.campuseats.notify.NotificationReconnectPort
import com.campuseats.notify.WakeLockPort
import com.campuseats.reminder.AndroidCalendarPermission
import com.campuseats.reminder.CalendarPermissionPort
import com.campuseats.reminder.NoCalendarPermission
import com.campuseats.reminder.AndroidCalendarPort
import com.campuseats.reminder.AndroidExpiryAlarmPort
import com.campuseats.reminder.AndroidGroupBuyReminderPort
import com.campuseats.reminder.AndroidReminderPort
import com.campuseats.reminder.CalendarPort
import com.campuseats.reminder.ExpiryAlarmPort
import com.campuseats.reminder.ExpiryReminderScheduler
import com.campuseats.reminder.ExpirySummaryService
import com.campuseats.reminder.GroupBuyReminderGate
import com.campuseats.reminder.GroupBuyReminderScheduler
import com.campuseats.reminder.GroupBuyReminderTrigger
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.reminder.NoOpCalendarPort
import com.campuseats.reminder.NoOpExpiryAlarmPort
import com.campuseats.reminder.NoOpGroupBuyReminderPort
import com.campuseats.reminder.PriceCheckPlanScheduler
import com.campuseats.reminder.PriceCheckTrigger
import com.campuseats.reminder.NoOpReminderPort
import com.campuseats.reminder.ReminderPort
import com.campuseats.purchase.AdviceAlarmPort
import com.campuseats.purchase.AdviceChangeDetector
import com.campuseats.purchase.AdviceReminderScheduler
import com.campuseats.purchase.AndroidAdviceAlarmPort
import com.campuseats.purchase.NoOpAdviceAlarmPort
import com.campuseats.purchase.PurchaseAdviceService
import com.campuseats.purchase.ScheduledAdviceService
import com.campuseats.recommend.DailyRecommendationService
import com.campuseats.recommend.LastAiRecommendationStore
import com.campuseats.recommend.RecommendationEngine
import com.campuseats.recommend.RecommendationService
import com.campuseats.recommend.UrgentGroupMealProvider
import com.campuseats.storage.backup.AndroidBackupDocumentStore
import com.campuseats.storage.backup.BackupFileStore
import com.campuseats.storage.backup.BackupPhotoPort
import com.campuseats.storage.backup.BackupService
import com.campuseats.storage.backup.DirectoryBackupFileStore
import com.campuseats.storage.backup.DirectoryBackupPhotoStore
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.AiEgressAuditRepository
import com.campuseats.storage.AiTokenUsageRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.GroupBuyOrderRepository
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantContactRepository
import com.campuseats.storage.MerchantLearningSampleRepository
import com.campuseats.storage.MerchantSuspectedRuleRepository
import com.campuseats.storage.PantryRepository
import com.campuseats.storage.PriceCheckPlanRepository
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.TasteProfileRepository
import com.campuseats.storage.TrackedItemRepository
import com.campuseats.storage.PreferencesVisionOverrideStore
import com.campuseats.storage.PreferencesVisionProbeCache
import com.campuseats.storage.ReplenishmentListProvider
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import kotlinx.coroutines.flow.first

/**
 * Manual dependency container for the single `:app` module.
 * All outer seams (Clock, ExternalLaunchPort) are injectable for deterministic testing.
 */
open class AppContainer(
    val clock: Clock,
    val database: CampusEatsDatabase,
    val preferencesRepository: UserPreferencesRepository,
    val externalLaunchPort: ExternalLaunchPort,
    val mealPhotoPort: MealPhotoPort? = null,
    private val mealPhotoFilePort: com.campuseats.capture.MealPhotoFilePort? = null,
    val reminderPort: ReminderPort = NoOpReminderPort,
    val groupBuyReminderPort: GroupBuyReminderPort = NoOpGroupBuyReminderPort,
    val calendarPermissionPort: CalendarPermissionPort = NoCalendarPermission,
    val calendarPort: CalendarPort = NoOpCalendarPort,
    val expiryAlarmPort: ExpiryAlarmPort = NoOpExpiryAlarmPort,
    val adviceAlarmPort: AdviceAlarmPort = NoOpAdviceAlarmPort,
    val batteryOptimizationPort: BatteryOptimizationPort = NoOpBatteryOptimizationPort,
    val provinceLocatorPort: ProvinceLocatorPort = NoOpProvinceLocatorPort,
    val captureAlertPort: com.campuseats.capture.CaptureAlertPort =
        com.campuseats.capture.NoOpCaptureAlertPort,
    val networkAvailabilityPort: NetworkAvailabilityPort = NoOpNetworkAvailabilityPort,
    /** 本地图片 → 多模态 data URL；默认离线返回 null。 */
    val imageDataUrlProvider: suspend (String) -> String? = { null },
        urgentGroupMealProviderOverride: UrgentGroupMealProvider? = null,
    backupFileStore: BackupFileStore? = null,
    backupDocumentStoreOverride: AndroidBackupDocumentStore? = null,
    secretStoreOverride: SecretStore? = null,
    l2TransportOverride: L2Transport? = null,
    l2ClientOverride: L2ParserClient? = null,
    notificationGateway: NotificationGateway = NoOpNotificationGateway,
    wakeLockPort: WakeLockPort = NoOpWakeLockPort,
    reconnectPort: NotificationReconnectPort = NoOpNotificationReconnectPort,
    keepAlivePort: KeepAlivePort = NoOpKeepAlivePort,
    activeNotificationSource: ActiveNotificationSource = NoOpActiveNotificationSource,
    appUpdateTransportOverride: com.campuseats.update.AppUpdateTransport? = null,
    accountBalanceTransportOverride: AccountBalanceTransport? = null,
    val apkInstallerPort: com.campuseats.update.ApkInstallerPort =
        com.campuseats.update.NoOpApkInstallerPort,
    private val updatesDir: java.io.File =
        java.io.File(System.getProperty("java.io.tmpdir"), "campus-eats-updates"),
    private val backupPhotoPort: BackupPhotoPort? = null,
    val campusListService: com.campuseats.campus.CampusListService =
        com.campuseats.campus.HttpCampusListService(com.campuseats.BuildConfig.CAMPUS_LIST_SERVICE_URL),
    val takeoutDiagnosticRecorder: com.campuseats.takeout.TakeoutDiagnosticRecorder =
        com.campuseats.takeout.NoOpTakeoutDiagnosticRecorder,
    authorTokenStore: SecretStore = MemoryOnlySecretStore(),
    pendingImportsDir: java.io.File = java.io.File(updatesDir.parentFile, "pending-" + java.util.UUID.randomUUID()),
    campusDraftsDir: java.io.File = java.io.File(updatesDir.parentFile, "campus-drafts-" + java.util.UUID.randomUUID()),
    campusSyncDir: java.io.File = java.io.File(updatesDir.parentFile, "campus-sync-" + java.util.UUID.randomUUID()),
    privateSharesDir: java.io.File = java.io.File(updatesDir.parentFile, "private-shares-" + java.util.UUID.randomUUID()),
    campusFollowsDir: java.io.File = java.io.File(updatesDir.parentFile, "campus-follows-" + java.util.UUID.randomUUID()),
    menuItemFavoritesDir: java.io.File = java.io.File(updatesDir.parentFile, "menu-favorites-" + java.util.UUID.randomUUID()),
    private val currentVersion: com.campuseats.update.AppVersion = com.campuseats.update.AppVersion.current,
    val catalogDeviceId: String = java.util.UUID.randomUUID().toString(),
    private val orderImageDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) {
    internal val pendingListImports = com.campuseats.storage.backup.PendingListImports(pendingImportsDir, currentVersion)
    /** 商家多选带入清单创作的一次性内存传递状态（不落库）。 */
    val merchantListSeed = MerchantListSeedHolder()
    val authorAccount = com.campuseats.campus.AuthorAccount(campusListService, authorTokenStore)
    val campusListDraftStore = com.campuseats.storage.backup.CampusListDraftStore(campusDraftsDir)
    internal val contactChecks = com.campuseats.campus.ContactChecks(privateSharesDir.resolve("checks"))
    internal val pendingShareCodes = com.campuseats.campus.PendingShareCodes(pendingImportsDir.resolve("share-codes"))
    internal val shareInbox = com.campuseats.campus.ShareInbox()
    internal val privateShopStore = com.campuseats.campus.PrivateShopStore(privateSharesDir)
    val campusFollowStore = com.campuseats.campus.CampusFollowStore(campusFollowsDir)
    val workFavoriteStore = com.campuseats.campus.WorkFavoriteStore(menuItemFavoritesDir.resolve("works"))
    val menuItemFavoriteStore = com.campuseats.campus.MenuItemFavoriteStore(menuItemFavoritesDir)
    val savedEntryFavoriteStore = com.campuseats.campus.SavedEntryFavoriteStore(menuItemFavoritesDir.resolve("saved-entries"))
    val legacyGroupMigrator: com.campuseats.campus.LegacyGroupMigrator by lazy {
        com.campuseats.campus.LegacyGroupMigrator(
            database = database,
            draftStore = campusListDraftStore,
            preferencesRepository = preferencesRepository,
            markerDir = campusDraftsDir.resolve("legacy-group-migration"),
        )
    }
    val legacyFavoriteMigrator: com.campuseats.campus.LegacyFavoriteMigrator by lazy {
        com.campuseats.campus.LegacyFavoriteMigrator(
            database = database,
            savedEntryFavoriteStore = savedEntryFavoriteStore,
        )
    }
    val campusCatalogUpdateService: com.campuseats.campus.CampusCatalogUpdateService by lazy {
        com.campuseats.campus.CampusCatalogUpdateService(database, backupService, campusFollowStore, clock)
    }
    val catalogFollowCheckService: com.campuseats.campus.CatalogFollowCheckService by lazy {
        com.campuseats.campus.CatalogFollowCheckService(
            campusFollowStore, campusListService, preferencesRepository, clock,
        )
    }
    private val campusRuleSyncStore = com.campuseats.campus.CampusRuleSyncStore(campusSyncDir)
    val campusRuleSyncService: com.campuseats.campus.CampusRuleSyncService by lazy {
        com.campuseats.campus.CampusRuleSyncService(
            backupService = backupService,
            authorAccount = authorAccount,
            draftStore = campusListDraftStore,
            syncStore = campusRuleSyncStore,
        )
    }
    val linkedListSync by lazy {
        com.campuseats.campus.LinkedListSync(backupService, campusListDraftStore, authorAccount, campusRuleSyncService)
    }
    private val injectedNotificationGateway: NotificationGateway = notificationGateway
    private val injectedWakeLockPort: WakeLockPort = wakeLockPort
    private val injectedReconnectPort: NotificationReconnectPort = reconnectPort
    private val injectedKeepAlivePort: KeepAlivePort = keepAlivePort
    private val injectedActiveNotificationSource: ActiveNotificationSource = activeNotificationSource
    private val injectedAppUpdateTransport = appUpdateTransportOverride
    private val injectedAccountBalanceTransport = accountBalanceTransportOverride
    private val injectedUrgentProvider: UrgentGroupMealProvider? = urgentGroupMealProviderOverride
    private val injectedSecretStore: SecretStore? = secretStoreOverride
    private val injectedL2Transport: L2Transport? = l2TransportOverride
    private val injectedL2Client: L2ParserClient? = l2ClientOverride

    val groupBuyRepository: GroupBuyRepository by lazy {
        GroupBuyRepository(
            database,
            clock,
            suppressionPort = object : com.campuseats.capture.AutoCaptureSuppressionPort {
                override suspend fun suppressSession(sessionKey: String) {
                    preferencesRepository.suppressAutoCaptureSession(sessionKey)
                }

                override suspend fun consumeSuppression(sessionKey: String): Boolean =
                    preferencesRepository.consumeAutoCaptureSession(sessionKey)
            },
        )
    }

    val watchSourceRepository: com.campuseats.storage.WatchSourceRepository by lazy {
        com.campuseats.storage.WatchSourceRepository(
            database, clock, preferencesRepository.observeGlobalKeywords(),
            preferencesRepository.observePreferences().map { it.newSourceAtAll },
            preferences = preferencesRepository,
        )
    }

    val groupBuyOrderRepository: GroupBuyOrderRepository by lazy {
        GroupBuyOrderRepository(database, clock)
    }

    val takeoutOrderRepository: TakeoutOrderRepository by lazy {
        TakeoutOrderRepository(database, clock)
    }

    val takeoutOrderService: TakeoutOrderService by lazy {
        TakeoutOrderService(
            repository = takeoutOrderRepository,
            preferences = preferencesRepository,
            l2Client = l2Client,
            allowedPlatforms = setOf(
                com.campuseats.storage.ChannelPlatform.MEITUAN,
                com.campuseats.storage.ChannelPlatform.TAOBAO_SHANGOU,
            ),
        )
    }

    /** 校园团餐配送跟踪编排（B30 / B31）：归类配送通知并落库进展证据，不标记取餐完成；AI 仅在授权放行时辅助提取。 */
    val deliveryTrackingService: com.campuseats.delivery.DeliveryTrackingService by lazy {
        com.campuseats.delivery.DeliveryTrackingService(
            activities = groupBuyRepository,
            watchSources = watchSourceRepository,
            pickupPoints = pickupPointRepository,
            deliveryPreferences = { preferencesRepository.observePreferences().first() },
            claimReminder = preferencesRepository::claimDeliveryReminder,
            remindersEnabled = {
                GroupBuyReminderGate.canNotify(preferencesRepository.observePreferences().first())
            },
            aiAssist = com.campuseats.delivery.L2DeliveryAssistAdapter(l2Client),
            permissionResolver = com.campuseats.delivery.DefaultDeliveryAiPermissionResolver(
                preferencesRepository,
                com.campuseats.core.ByokConfigResolver(preferencesRepository, l2SecretStore),
                networkAvailabilityPort,
            ),
        )
    }

    val groupBuyOrderFulfillmentService: GroupBuyOrderFulfillmentService by lazy {
        GroupBuyOrderFulfillmentService(
            database = database,
            orders = groupBuyOrderRepository,
            activities = groupBuyRepository,
            calendarPort = calendarPort,
            clock = clock,
        )
    }

    val captureLeadRepository: CaptureLeadRepository by lazy {
        CaptureLeadRepository(database, clock, groupBuyRepository)
    }

    val urgentGroupMealProvider: UrgentGroupMealProvider by lazy {
        injectedUrgentProvider ?: GroupBuyUrgentProvider(groupBuyRepository)
    }

    /** 此刻可订中团餐摘要来源：推荐候选池按取餐窗口实时准入。 */
    val bookableActivityProvider: com.campuseats.recommend.BookableActivityProvider by lazy {
        com.campuseats.groupbuy.GroupBuyBookableActivityProvider(groupBuyRepository)
    }

    val merchantRepository: MerchantRepository by lazy {
        MerchantRepository(database, clock)
    }

    /** 场所仓库（食堂 / 档口 / 餐厅 / 饮品店 / 通用场所，ADR-0029）。 */
    val placeRepository: com.campuseats.storage.PlaceRepository by lazy {
        com.campuseats.storage.PlaceRepository(database, clock)
    }

    /** 单品档案仓库（ADR-0031）：商家可选菜单、规格与参考价历史。 */
    val menuItemRepository: com.campuseats.storage.MenuItemRepository by lazy {
        com.campuseats.storage.MenuItemRepository(database, clock)
    }

    val merchantContactRepository: MerchantContactRepository by lazy {
        MerchantContactRepository(database)
    }

    val mealRecordRepository: MealRecordRepository by lazy {
        MealRecordRepository(database, clock, mealPhotoFilePort)
    }

    val pantryRepository: PantryRepository by lazy {
        PantryRepository(database, clock)
    }

    val trackedItemRepository: TrackedItemRepository by lazy {
        TrackedItemRepository(database, clock)
    }

    val pickupPointRepository: PickupPointRepository by lazy {
        PickupPointRepository(database, clock)
    }

    val replenishmentListProvider: ReplenishmentListProvider by lazy {
        ReplenishmentListProvider(
            tracked = trackedItemRepository,
            pantry = pantryRepository,
            merchants = merchantRepository,
        )
    }

    /** 三温区空间摘要与在途排单聚合：囤货页面板与 AI 采购建议上下文共用。 */
    val pantrySpaceInflightService: com.campuseats.storage.PantrySpaceInflightService by lazy {
        com.campuseats.storage.PantrySpaceInflightService(
            pantry = pantryRepository,
            orders = groupBuyOrderRepository,
            activities = groupBuyRepository,
            merchants = merchantRepository,
            preferences = preferencesRepository,
        )
    }

    val tasteProfileRepository: TasteProfileRepository by lazy {
        TasteProfileRepository(database, clock)
    }

    /** 商家 AI 推测规律仓库（#245 商家运行画像 AI 推测区）。 */
    val merchantSuspectedRuleRepository: MerchantSuspectedRuleRepository by lazy {
        MerchantSuspectedRuleRepository(database, clock)
    }

    /** 商家学习反馈样本仓库。 */
    val merchantLearningSampleRepository: MerchantLearningSampleRepository by lazy {
        MerchantLearningSampleRepository(database, clock)
    }

    /** 商家运行画像编排：锁定规则读取、推测升格 / 屏蔽与双区上下文组装。 */
    val merchantOperatingProfileService: MerchantOperatingProfileService by lazy {
        MerchantOperatingProfileService(
            merchants = merchantRepository,
            watchSources = watchSourceRepository,
            suspectedRules = merchantSuspectedRuleRepository,
            pickupPoints = pickupPointRepository,
        )
    }

    val sourceSmartConfigService by lazy {
        SourceSmartConfigService(
            ByokConfigResolver(preferencesRepository, l2SecretStore), durableInboxRepository,
            merchantRepository, watchSourceRepository, merchantSuspectedRuleRepository,
            preferencesRepository, l2Client, clock, groupBuyRepository,
        )
    }

    val sourceSmartConfigApplier by lazy {
        SourceSmartConfigApplier(
            merchantRepository, watchSourceRepository, merchantSuspectedRuleRepository, preferencesRepository,
        )
    }

    /** 仅 AI 托管纠偏触发提炼，合并出口走运行画像服务。 */
    val merchantLearningService: MerchantLearningService by lazy {
        MerchantLearningService(
            samples = merchantLearningSampleRepository,
            operatingProfile = merchantOperatingProfileService,
            preferences = preferencesRepository,
            secretStore = l2SecretStore,
            l2Client = l2Client,
            clock = clock,
            watchSources = watchSourceRepository,
            isActiveImportActivity = { preferencesRepository.isActiveImportActivity(it) },
        )
    }

    val tasteProfileService: com.campuseats.taste.TasteProfileService by lazy {
        com.campuseats.taste.TasteProfileService(
            profileRepository = tasteProfileRepository,
            mealRecordRepository = mealRecordRepository,
            merchantRepository = merchantRepository,
            preferences = preferencesRepository,
            secretStore = l2SecretStore,
            l2Client = l2Client,
            clock = clock,
        )
    }

    val recommendationService: RecommendationService by lazy {
        RecommendationService(
            merchantRepository = merchantRepository,
            mealRecordRepository = mealRecordRepository,
            urgentProvider = urgentGroupMealProvider,
            clock = clock,
            engine = RecommendationEngine(),
            bookableProvider = bookableActivityProvider,
            policyFlow = preferencesRepository.observePoolPolicy(),
            pantryStockFlow = pantryRepository.observeStock(),
            placeFlow = placeRepository.observePlaces(),
            savedEntryFavoriteStore = savedEntryFavoriteStore,
        )
    }

    /** 上次成功手动 AI 推荐的跨日回看快照接缝。 */
    val lastAiRecommendationStore: LastAiRecommendationStore by lazy {
        LastAiRecommendationStore(
            preferences = preferencesRepository,
            merchants = merchantRepository,
            clock = clock,
            pantryContext = pantryRepository,
        )
    }

    val dailyRecommendationService: DailyRecommendationService by lazy {
        DailyRecommendationService(
            merchantRepository = merchantRepository,
            mealRecordRepository = mealRecordRepository,
            urgentProvider = urgentGroupMealProvider,
            preferencesRepository = preferencesRepository,
            secretStore = l2SecretStore,
            transport = l2Transport,
            tasteProfileRepository = tasteProfileRepository,
            clock = clock,
            pantryContext = pantryRepository,
            trackedContext = trackedItemRepository,
            lastAiStore = lastAiRecommendationStore,
            bookableProvider = bookableActivityProvider,
        )
    }

    /** AI 采购建议编排：零售品牌补货与线上团购跟团决策，与 AI 每日推荐职责互补。 */
    val purchaseAdviceService: PurchaseAdviceService by lazy {
        PurchaseAdviceService(
            merchantRepository = merchantRepository,
            trackedItemRepository = trackedItemRepository,
            groupBuyRepository = groupBuyRepository,
            pantryRepository = pantryRepository,
            mealRecordRepository = mealRecordRepository,
            tasteProfileRepository = tasteProfileRepository,
            preferencesRepository = preferencesRepository,
            secretStore = l2SecretStore,
            transport = l2Transport,
            snapshotProvider = pantrySpaceInflightService,
            replenishmentProvider = replenishmentListProvider,
            clock = clock,
        )
    }

    val channelLauncher: ChannelLauncher by lazy {
        ChannelLauncher(externalLaunchPort)
    }

    val merchantShareImporter: MerchantShareImporter by lazy {
        MerchantShareImporter(merchantRepository)
    }

    /** 美团 / 淘宝闪购收藏页截图批量导入：视觉模型直出结构化候选，失败不回退本地 OCR。 */
    val favoritesImportService: com.campuseats.capture.FavoritesImportService by lazy {
        com.campuseats.capture.FavoritesImportService(
            merchants = merchantRepository,
            preferences = preferencesRepository,
            secretStore = l2SecretStore,
            l2Client = l2Client,
            resolveVision = { visionEnvironmentResolver.current() },
            imageDataUrlProvider = { imageDataUrlProvider(it) },
        )
    }

    /** 微信群列表截图批量归属 / 绑定来源：视觉模型识别群名，失败不回退本地 OCR。 */
    val groupListImportService: com.campuseats.capture.GroupListImportService by lazy {
        com.campuseats.capture.GroupListImportService(
            merchants = merchantRepository,
            watchSources = watchSourceRepository,
            l2Client = l2Client,
            resolveVision = { visionEnvironmentResolver.current() },
            imageDataUrlProvider = { imageDataUrlProvider(it) },
        )
    }

    val mealCaptureService: MealCaptureService by lazy {
        MealCaptureService(
            merchants = merchantRepository,
            clock = clock,
            resolveVision = { visionEnvironmentResolver.current() },
            l2Client = l2Client,
            imageDataUrlProvider = { imageDataUrlProvider(it) },
        )
    }

    val groupBuyCaptureService: GroupBuyCaptureService by lazy {
        GroupBuyCaptureService(
            merchants = merchantRepository,
            leadRepository = captureLeadRepository,
            groupBuyRepository = groupBuyRepository,
            clock = clock,
            dismissalPort = object : GroupBuyDismissalPort {
                override suspend fun dismissActivity(activityId: String) {
                    groupBuyReminderScheduler.onActivityDismissed(activityId)
                }
            },
            activitySavedPort = object : com.campuseats.capture.GroupBuyActivitySavePort {
                override suspend fun onActivitySaved(activityId: String) {
                    groupBuyReminderScheduler.onActivitySaved(activityId)
                }
            },
            globalKeywordsProvider = {
                preferencesRepository.observeGlobalKeywords().first()
            },
            redactBeforeSendProvider = {
                preferencesRepository.observePreferences().first().aiRedactBeforeSend
            },
            watchSources = watchSourceRepository,
            alerts = captureAlertPort,
            alertsEnabled = {
                val prefs = preferencesRepository.observePreferences().first()
                prefs.captureAlertsEnabled && prefs.groupBuyRemindersMasterEnabled
            },
            ignoredSourcesProvider = { preferencesRepository.observePreferences().first().ignoredSources },
            mutedUnboundGroupsProvider = {
                preferencesRepository.observePreferences().first().mutedUnboundGroups.toSet()
            },
            hostedRerunStore = preferencesRepository,
            captureAudit = captureAuditLogRepository,
            resolveVision = { visionEnvironmentResolver.current() },
            l2Client = l2Client,
            imageDataUrlProvider = { imageDataUrlProvider(it) },
            operatingProfile = merchantOperatingProfileService,
            pickupPoints = pickupPointRepository,
        )
    }

    /** 主动识图 / 主动文本导入：AI 直出结构化字段，命中熟店直接落活动，新店走确认卡。 */
    val groupBuyActiveImportService: GroupBuyActiveImportService by lazy {
        GroupBuyActiveImportService(
            merchants = merchantRepository,
            groupBuys = groupBuyRepository,
            clock = clock,
            resolveVision = { visionEnvironmentResolver.current() },
            l2Client = l2Client,
            imageDataUrlProvider = { imageDataUrlProvider(it) },
            activitySavedPort = object : com.campuseats.capture.GroupBuyActivitySavePort {
                override suspend fun onActivitySaved(activityId: String) {
                    groupBuyReminderScheduler.onActivitySaved(activityId)
                }
            },
            operatingProfile = merchantOperatingProfileService,
            watchSources = watchSourceRepository,
            pickupPoints = pickupPointRepository,
            activeImportRecorder = { preferencesRepository.markActiveImportActivity(it) },
        )
    }

    /** 商家本期菜单截图识别：只由用户授权的视觉模型提取菜名与价格，不回退本地 OCR。 */
    val menuRecognitionService: com.campuseats.capture.MenuRecognitionService by lazy {
        com.campuseats.capture.MenuRecognitionService(
            l2Client = l2Client,
            resolveVision = { visionEnvironmentResolver.current() },
            imageDataUrlProvider = { imageDataUrlProvider(it) },
        )
    }

    val notificationGateway: NotificationGateway by lazy { injectedNotificationGateway }

    val captureAuditLogRepository: CaptureAuditLogRepository by lazy {
        CaptureAuditLogRepository(database, clock)
    }

    /** 持久化通知短期收件箱仓储（48h TTL 队列 + 退避重试）。 */
    val durableInboxRepository: DurableInboxRepository by lazy {
        DurableInboxRepository(database, clock)
    }

    /** 持久化收件箱消费段：拉取到点条目回喂既有捕获链路，退避重试 / 超限降级本地兜底。 */
    val durableInboxConsumerService: DurableInboxConsumerService by lazy {
        val scheduler = CoroutineDurableInboxScheduler(
            scanAction = { durableInboxConsumerService.processDue() },
        )
        DurableInboxConsumerService(
            inbox = durableInboxRepository,
            sink = groupBuyCaptureService,
            scheduler = scheduler,
            clock = clock,
            auditRepository = captureAuditLogRepository,
            watchSources = watchSourceRepository,
            resolveVision = { visionEnvironmentResolver.current() },
            deliveryTrackingService = deliveryTrackingService,
            groupBuyReminderPort = groupBuyReminderPort,
            preferences = preferencesRepository,
            dismissPort = AndroidNotificationDismissPort(),
        )
    }

    val notificationOrchestrator: NotificationCaptureOrchestrator by lazy {
        NotificationCaptureOrchestrator(
            clock = clock,
            sink = groupBuyCaptureService,
            auditRepository = captureAuditLogRepository,
            preferences = preferencesRepository,
            wakeLockPort = injectedWakeLockPort,
            inboxEnqueuer = durableInboxConsumerService,
            watchSources = watchSourceRepository,
            dismissPort = AndroidNotificationDismissPort(),
            takeoutService = takeoutOrderService,
            takeoutDiagnosticRecorder = takeoutDiagnosticRecorder,
            deliveryTrackingService = deliveryTrackingService,
            groupBuyReminderPort = groupBuyReminderPort,
        )
    }

    val notificationListenerConnectionController: NotificationListenerConnectionController by lazy {
        NotificationListenerConnectionController(
            reconnectPort = injectedReconnectPort,
            hasPermission = notificationGateway::isPermissionGranted,
            preferences = preferencesRepository,
            clock = clock,
        )
    }

    val keepAlivePort: KeepAlivePort
        get() = injectedKeepAlivePort

    /** 通知栏活跃会话读取端口（冷启动导群双来源之一）。 */
    val activeNotificationSource: ActiveNotificationSource
        get() = injectedActiveNotificationSource

    val orderRecognitionService: com.campuseats.order.OrderRecognitionService by lazy {
        com.campuseats.order.OrderRecognitionService(
            l2Client = l2Client,
            clock = clock,
            resolveVision = { visionEnvironmentResolver.current() },
            imageDataUrlProvider = { path -> imageDataUrlProvider(path) },
            imageDispatcher = orderImageDispatcher,
        )
    }

    /**
     * 统一智能捕获意图路由：顶栏全局「+」与各 Tab 快捷识图入口共用；
     * 四类结构化解析分别委托既有服务，路由只做意图判别、先验纠偏与离线降级。
     */
    val smartCaptureRouter: com.campuseats.capture.SmartCaptureRouter by lazy {
        com.campuseats.capture.SmartCaptureRouter(
            enabledScenes = { preferencesRepository.observePreferences().first().mealPlanning.enabledScenes },
            groupBuyService = groupBuyActiveImportService,
            mealService = mealCaptureService,
            orderService = orderRecognitionService,
            favoritesService = favoritesImportService,
            redactBeforeSend = { preferencesRepository.observePreferences().first().aiRedactBeforeSend },
            imageDataUrlProvider = imageDataUrlProvider,
            l2Client = l2Client,
            resolveVision = { visionEnvironmentResolver.current() },
        )
    }

    val priceCheckPlanRepository: PriceCheckPlanRepository by lazy {
        PriceCheckPlanRepository(database, clock)
    }

    val priceCheckScheduler: PriceCheckPlanScheduler by lazy {
        PriceCheckPlanScheduler(priceCheckPlanRepository, reminderPort, clock)
    }

    val priceCheckTrigger: PriceCheckTrigger by lazy {
        PriceCheckTrigger(
            plans = priceCheckPlanRepository,
            meals = mealRecordRepository,
            merchants = merchantRepository,
            reminderPort = reminderPort,
            scheduler = priceCheckScheduler,
            clock = clock,
        )
    }

    private val injectedBackupFileStore: BackupFileStore? = backupFileStore

    val backupFileStore: BackupFileStore by lazy {
        injectedBackupFileStore
            ?: DirectoryBackupFileStore(java.io.File(System.getProperty("java.io.tmpdir"), "campus-eats-backups"))
    }

    val backupDocumentStore: AndroidBackupDocumentStore? = backupDocumentStoreOverride

    val backupService: BackupService by lazy {
        BackupService(
            database,
            clock,
            merchants = merchantRepository,
            profiles = tasteProfileRepository,
            keywords = preferencesRepository,
            preferences = preferencesRepository,
            photoPort = backupPhotoPort,
            followStore = campusFollowStore,
            currentVersion = currentVersion,
        )
    }

    /** L2 BYOK 密钥端口：真机走 Android Keystore；测试可注入内存实现。 */
    val l2SecretStore: SecretStore by lazy {
        injectedSecretStore ?: MemoryOnlySecretStore()
    }

    /** AI 外发审计日志仓储（7 天滚动，设置页可查看 / 一键清空）。 */
    val aiEgressAuditRepository: AiEgressAuditRepository by lazy {
        AiEgressAuditRepository(database, clock)
    }

    /** 本地 Token 用量统计仓储（今日 / 本月 × 功能维度）。 */
    val aiTokenUsageRepository: AiTokenUsageRepository by lazy {
        AiTokenUsageRepository(database, clock)
    }

    private val l2Transport: L2Transport by lazy {
        val audited = injectedL2Transport ?: AuditedL2Transport(
            delegate = HttpUrlConnectionL2Transport(clock),
            auditRepository = aiEgressAuditRepository,
            usageRepository = aiTokenUsageRepository,
            clock = clock,
            redactBeforeSend = { preferencesRepository.observePreferences().first().aiRedactBeforeSend },
        )
        com.campuseats.parser.LimitedL2Transport(audited)
    }

    val l2Client: L2ParserClient by lazy {
        injectedL2Client ?: OpenAiCompatibleL2Client(
            configProvider = {
                val prefs = preferencesRepository.observePreferences().first()
                ByokConfig(
                    baseUrl = prefs.l2BaseUrl,
                    modelName = prefs.l2ModelName,
                    apiKey = l2SecretStore.read(),
                )
            },
            transport = l2Transport,
        )
    }

    /** 设置页「测试连接 / 测试识图」探测编排；实测缓存与手改标记落 DataStore，不碰 Room 与 Key 存储。 */
    val modelSettingsProbeService: ModelSettingsProbeService by lazy {
        ModelSettingsProbeService(
            transport = l2Transport,
            cache = PreferencesVisionProbeCache(preferencesRepository),
            overrideStore = PreferencesVisionOverrideStore(preferencesRepository),
        )
    }

    /** 账户余额查询编排：只对注册服务商发官方接口，60 秒冷却，失败降级提示。 */
    val accountBalanceService: AccountBalanceService by lazy {
        AccountBalanceService(
            transport = injectedAccountBalanceTransport ?: HttpUrlConnectionAccountBalanceTransport(),
            preferences = preferencesRepository,
            clock = clock,
        )
    }

    /** 月度用量 / 花销阈值提醒编排：超阈只提醒一次，标记持久化在 DataStore。 */
    val usageThresholdReminder: UsageThresholdReminder by lazy {
        UsageThresholdReminder(preferences = preferencesRepository, clock = clock)
    }

    /** 三档识图策略所需的环境快照：偏好档位 + BYOK 配置 + 能力判定 + 联网状态，四条链路共用。 */
    val visionEnvironmentResolver: VisionEnvironmentResolver by lazy {
        VisionEnvironmentResolver(
            preferences = preferencesRepository,
            secretStore = l2SecretStore,
            probe = modelSettingsProbeService,
            online = networkAvailabilityPort,
        )
    }

    val l2AssistedParseService: L2AssistedParseService by lazy {
        L2AssistedParseService(
            preferences = preferencesRepository,
            secretStore = l2SecretStore,
            l2Client = l2Client,
            clock = clock,
        )
    }

    val groupBuyReminderScheduler: GroupBuyReminderScheduler by lazy {
        GroupBuyReminderScheduler(
            activities = groupBuyRepository,
            reminderPort = groupBuyReminderPort,
            calendarPort = calendarPort,
            preferences = preferencesRepository,
            clock = clock,
        )
    }

    val groupBuyReminderTrigger: GroupBuyReminderTrigger by lazy {
        GroupBuyReminderTrigger(
            activities = groupBuyRepository,
            reminderPort = groupBuyReminderPort,
            preferences = preferencesRepository,
            clock = clock,
        )
    }

    val expirySummaryService: ExpirySummaryService by lazy {
        ExpirySummaryService(
            pantry = pantryRepository,
            preferences = preferencesRepository,
            notificationGateway = notificationGateway,
            clock = clock,
        )
    }

    val expiryReminderScheduler: ExpiryReminderScheduler by lazy {
        ExpiryReminderScheduler(
            preferences = preferencesRepository,
            alarmPort = expiryAlarmPort,
            clock = clock,
        )
    }

    /** 采购建议本地变更指纹比对：纯本地读取，不发任何网络请求。 */
    val adviceChangeDetector: AdviceChangeDetector by lazy {
        AdviceChangeDetector(
            groupBuyRepository = groupBuyRepository,
            pantryRepository = pantryRepository,
            trackedItemRepository = trackedItemRepository,
        )
    }

    val scheduledAdviceService: ScheduledAdviceService by lazy {
        ScheduledAdviceService(
            adviceService = purchaseAdviceService,
            preferences = preferencesRepository,
            detector = adviceChangeDetector,
            notificationGateway = notificationGateway,
            secretStore = l2SecretStore,
            clock = clock,
        )
    }

    val adviceReminderScheduler: AdviceReminderScheduler by lazy {
        AdviceReminderScheduler(
            preferences = preferencesRepository,
            alarmPort = adviceAlarmPort,
            clock = clock,
        )
    }

    /** 端内版本追踪：默认读构建注入的更新源，测试注入内存传输实现即可完全离线。 */
    val appUpdateService: com.campuseats.update.AppUpdateService by lazy {
        com.campuseats.update.AppUpdateService(
            clock = clock,
            preferences = preferencesRepository,
            transport = injectedAppUpdateTransport
                ?: com.campuseats.update.HttpUrlConnectionAppUpdateTransport(),
            manifestUrl = com.campuseats.BuildConfig.UPDATE_MANIFEST_URL,
            currentVersion = currentVersion,
            deviceSdk = android.os.Build.VERSION.SDK_INT,
            updatesDir = updatesDir,
        )
    }

    companion object {
        fun createDefault(context: Context): AppContainer {
            val appContext = context.applicationContext
            val clock = SystemClock()
            return AppContainer(
                clock = clock,
                database = CampusEatsDatabase.create(appContext),
                preferencesRepository = UserPreferencesRepository.create(appContext, clock),
                externalLaunchPort = AndroidExternalLaunchPort(appContext),
                mealPhotoPort = AndroidMealPhotoPort(appContext),
                mealPhotoFilePort = com.campuseats.capture.LocalMealPhotoFileStore(
                    java.io.File(appContext.filesDir, "meal_photos"),
                ),
                reminderPort = AndroidReminderPort(appContext),
                groupBuyReminderPort = AndroidGroupBuyReminderPort(appContext),
                calendarPermissionPort = AndroidCalendarPermission,
                calendarPort = AndroidCalendarPort(appContext, clock),
                expiryAlarmPort = AndroidExpiryAlarmPort(appContext),
                adviceAlarmPort = AndroidAdviceAlarmPort(appContext),
                batteryOptimizationPort = AndroidBatteryOptimizationPort(appContext),
                provinceLocatorPort = AndroidProvinceLocatorPort(appContext),
                captureAlertPort = com.campuseats.capture.AndroidCaptureAlertPort(appContext),
                networkAvailabilityPort = AndroidNetworkAvailabilityPort(appContext),
                imageDataUrlProvider = com.campuseats.order.AndroidImageDataUrlProvider(appContext)::toDataUrl,
                backupFileStore = DirectoryBackupFileStore(java.io.File(appContext.filesDir, "backups")),
                backupDocumentStoreOverride = AndroidBackupDocumentStore(appContext),
                secretStoreOverride = AndroidSecretStore(appContext),
                authorTokenStore = AndroidSecretStore(
                    appContext,
                    prefsName = "campus_author_" + java.util.Base64.getUrlEncoder()
                        .encodeToString(com.campuseats.BuildConfig.CAMPUS_LIST_SERVICE_URL.toByteArray()),
                    keyAlias = "campus-eats-author-key",
                ),
                notificationGateway = AndroidNotificationGateway(appContext),
                wakeLockPort = AndroidWakeLockPort(appContext),
                reconnectPort = AndroidNotificationReconnectPort(),
                keepAlivePort = AndroidKeepAlivePort(appContext),
                activeNotificationSource = AndroidActiveNotificationSource(),
                apkInstallerPort = com.campuseats.update.AndroidApkInstallerPort(appContext),
                takeoutDiagnosticRecorder = if (com.campuseats.BuildConfig.DEBUG) {
                    com.campuseats.takeout.FileTakeoutDiagnosticRecorder(
                        dir = appContext.noBackupFilesDir.resolve("takeout-diagnostics"),
                        clock = clock,
                    )
                } else {
                    com.campuseats.takeout.NoOpTakeoutDiagnosticRecorder
                },
                pendingImportsDir = appContext.noBackupFilesDir.resolve("pending-list-imports"),
                campusDraftsDir = appContext.noBackupFilesDir.resolve("campus-list-drafts"),
                campusSyncDir = appContext.noBackupFilesDir.resolve("campus-list-sync"),
                privateSharesDir = appContext.noBackupFilesDir.resolve("private-shares"),
                campusFollowsDir = appContext.noBackupFilesDir.resolve("campus-follows"),
                menuItemFavoritesDir = appContext.noBackupFilesDir.resolve("menu-favorites"),
                updatesDir = java.io.File(appContext.cacheDir, "updates"),
                backupPhotoPort = DirectoryBackupPhotoStore(java.io.File(appContext.filesDir, "meal_photos")),
                catalogDeviceId = run {
                    val prefs = appContext.getSharedPreferences("campus_catalog_device", Context.MODE_PRIVATE)
                    prefs.getString("id", null) ?: java.util.UUID.randomUUID().toString().also {
                        prefs.edit().putString("id", it).apply()
                    }
                },
            )
        }
    }
}

/**
 * 仅用于未注入密钥端口的测试 / 装配兜底：明文留在进程内存，不落盘。
 * 生产路径 [AppContainer.createDefault] 始终提供 [AndroidSecretStore]。
 */
private class MemoryOnlySecretStore : SecretStore {
    private var value: String? = null

    override fun read(): String? = value

    override fun write(value: String) {
        this.value = value
    }

    override fun clear() {
        value = null
    }
}
