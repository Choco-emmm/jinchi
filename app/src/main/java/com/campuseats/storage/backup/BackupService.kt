package com.campuseats.storage.backup

import androidx.room.withTransaction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.campuseats.campus.CampusFollowStore
import com.campuseats.core.Clock
import com.campuseats.foodart.FoodArtChoice
import com.campuseats.foodart.foodPictures
import com.campuseats.foodart.normalizeFoodName
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityChannelChoice
import com.campuseats.storage.ActivityChannelChoiceCodec
import com.campuseats.storage.ActivityCustomEntry
import com.campuseats.storage.ActivityCustomEntryDto
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingState
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.BookingWindowRulesEnvelope
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.legacyRules
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CourierType
import com.campuseats.storage.ActivityTags
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.ChangeEvidenceSource
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.purchase
import com.campuseats.storage.StoredMealTarget
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TasteProfile
import com.campuseats.storage.TimeSource
import com.campuseats.storage.TasteProfileRepository
import com.campuseats.storage.TrackedItemTag
import com.campuseats.storage.db.ActivityChangeEventEntity
import com.campuseats.storage.db.DeliveryEventEntity
import com.campuseats.storage.db.ActivityPickupPointEntity
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.CatalogImport
import com.campuseats.storage.db.ChannelEntryEntity
import com.campuseats.storage.db.CustomGroupEntity
import com.campuseats.storage.db.GroupBuyActivityEntity
import com.campuseats.storage.db.GroupBuyOrderEntity
import com.campuseats.storage.db.MealRecordEntity
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.MerchantGroupCrossRef
import com.campuseats.storage.db.MerchantPickupPointEntity
import com.campuseats.storage.db.MerchantSuspectedRuleEntity
import com.campuseats.storage.db.MenuItemEntity
import com.campuseats.storage.db.MenuItemVariantEntity
import com.campuseats.storage.db.MenuItemPriceHistoryEntity
import com.campuseats.storage.db.PantryItemEntity
import com.campuseats.storage.db.PantryConsumeSnapshotEntity
import com.campuseats.storage.db.PriceCheckPlanEntity
import com.campuseats.storage.db.PlaceEntity
import com.campuseats.storage.db.PickupPointEntity
import com.campuseats.storage.db.SourcePickupPointEntity
import com.campuseats.storage.db.TrackedItemEntity
import com.campuseats.storage.db.TakeoutOrderEntity
import com.campuseats.storage.db.WatchSourceEntity
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.storage.db.toDomain
import com.campuseats.storage.db.toEntity
import com.campuseats.storage.db.dayMaskToDays
import com.campuseats.storage.db.daysToDayMask
import com.campuseats.update.AppVersion
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.time.DayOfWeek

/** 全量备份导入方式。 */
enum class FullImportMode {
    /** 非破坏性增量合并：已存在的记录保留本地编辑，只补缺。 */
    MERGE,

    /** 清空恢复：先落回滚快照，再清库写入备份内容。 */
    RESTORE,
}

data class ImportSummary(
    var merchantsAdded: Int = 0,
    var channelsAdded: Int = 0,
    var groupsAdded: Int = 0,
    var mealsAdded: Int = 0,
    var plansAdded: Int = 0,
    var activitiesAdded: Int = 0,
    var ordersAdded: Int = 0,
    /**
     * 增量合并时因本地已存在（同 id 或归一化同名）而跳过、保留本地编辑的记录条数。
     * 清空恢复不跳过任何记录，该计数恒为 0。
     */
    var skipped: Int = 0,
    /**
     * 增量合并时因父记录（商家 / 活动 / 取餐点）在本机缺失、无法落地而放弃的记录条数，
     * 避免外键悬空。清空恢复整库替换，该计数恒为 0。
     */
    var conflicts: Int = 0,
    /** 导入前写入的回滚快照名；MERGE 与 RESTORE 两种模式都会留存。 */
    var snapshotName: String? = null,
    /** 仅食单按商家统计补缺，个人备份保留原有条目统计。 */
    var merchantsFilled: Int? = null,
    val localMerchantIds: MutableMap<String, String> = mutableMapOf(),
)

/**
 * 导出概览：本次备份文件各条目类型的条数，直接用 [BackupFile] 各列表 size 计算，
 * 让用户导出后能看见「这次备份包含什么」。
 */
data class ExportSummary(
    val mode: BackupMode,
    val merchants: Int = 0,
    val channels: Int = 0,
    val groups: Int = 0,
    val meals: Int = 0,
    val plans: Int = 0,
    val activities: Int = 0,
    val orders: Int = 0,
    val pickupPoints: Int = 0,
    val watchSources: Int = 0,
    val followedLists: Int = 0,
    val catalogImports: Int = 0,
    val images: Int = 0,
) {
    companion object {
        fun from(
            file: BackupFile,
            images: Int = file.meals.sumOf { it.photoEntries.size } +
                file.groupBuyOrders.sumOf { it.orderImageEntries.size },
        ): ExportSummary = ExportSummary(
            mode = file.mode,
            merchants = file.merchants.size,
            channels = file.channels.size,
            groups = file.groups.size,
            meals = file.meals.size,
            plans = file.priceCheckPlans.size,
            activities = file.groupBuyActivities.size,
            orders = file.groupBuyOrders.size,
            pickupPoints = file.pickupPoints.size,
            watchSources = file.watchSources.size,
            followedLists = file.followedLists.size,
            catalogImports = file.catalogImports.size,
            images = images,
        )
    }
}

/** `.zip` 个人全量备份导出产物：二进制归档字节流与实际打入包内的概览计数。 */
data class ArchiveExportResult(
    val bytes: ByteArray,
    val summary: ExportSummary,
)

/** 规范化去重键：去空白、转小写。 */
internal fun normalizeName(raw: String): String =
    raw.trim().lowercase().replace(Regex("\\s+"), "")

/** Public channel types permitted in a shareable campus template. */
internal val TEMPLATE_CHANNEL_PLATFORMS = setOf(
    ChannelPlatform.MEITUAN,
    ChannelPlatform.TAOBAO_SHANGOU,
    ChannelPlatform.TAOBAO_TMALL,
    ChannelPlatform.JD,
    ChannelPlatform.PDD,
    ChannelPlatform.OFFLINE_MARKET,
    ChannelPlatform.WECHAT_GROUP,
    ChannelPlatform.MINI_PROGRAM,
    ChannelPlatform.WEIDIAN,
)

private val URI_SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal fun templateChannelTarget(platform: ChannelPlatform, rawTarget: String): String {
    val target = rawTarget.trim()
    return if (platform == ChannelPlatform.WECHAT_GROUP && URI_SCHEME_PREFIX.containsMatchIn(target)) {
        ""
    } else {
        target
    }
}

/** 取餐点原文归一：空串 / 纯空白回退 null。 */
internal fun normalizePickupRaw(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }

/**
 * 双模式 JSON 导入导出核心（ADR-0002）。
 *
 * - 导出全部经白名单 DTO 构造，不直接序列化 Room entity；
 * - 模板模式剥离立场、私人备注与用餐记录；
 * - 导入软去重键：稳定 UUID，退化时「平台 + 规范化名称」；
 * - 清空恢复必须先落盘并读回校验回滚快照，失败则中止清库。
 */
class BackupService(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
    private val merchants: MerchantRepository,
    /** 饮食偏好读写；为 null 时备份文件不携带也不写入偏好。 */
    private val profiles: TasteProfileRepository? = null,
    /** 「本地识别词表」定制读写；为 null 时备份文件不携带也不写入词表。 */
    private val keywords: LocalKeywordStore? = null,
    /** 个人偏好（三温区空间配置、采购建议自动生成）读写；为 null 时备份文件不携带也不写入。 */
    private val preferences: PersonalPreferencesBackupStore? = null,
    /** 本地回看图字节读写端口；为 null 时仅做结构化 JSON 往返，不读写图片文件。 */
    private val photoPort: BackupPhotoPort? = null,
    /** 个人追更清单读写端口；为 null 时备份文件不携带也不写回追更记录。 */
    private val followStore: CampusFollowStore? = null,
    private val currentVersion: AppVersion = AppVersion.current,
    private val listStores: PersonalFoodListStores? = null,
) {
    internal var onAfterClearBeforeCommit: suspend () -> Unit = {}

    internal fun withListStores(stores: PersonalFoodListStores) = BackupService(
        database, clock, merchants, profiles, keywords, preferences, photoPort, followStore, currentVersion, stores,
    )

    suspend fun exportPersonalBackup(): BackupFile {
        checkNotNull(listStores) { "个人食单存储未初始化" }
        return exportFull().portableLists()
    }

    suspend fun importPersonalBackupIncremental(file: BackupFile): ImportSummary {
        requireSupportedSchema(file)
        require(file.mode == BackupMode.PERSONAL_FOOD_LIST_BACKUP) { "请选择个人食单备份" }
        val data = file.portableLists()
        validateLists(data)
        val stores = checkNotNull(listStores)
        return database.withTransaction {
            val before = stores.read()
            val follows = followStore?.backupFollows().orEmpty()
            try {
                val mapped = data.remapMerchants(
                    merchantDao.getAllMerchants().map { it.id }.toSet(),
                    catalogImportDao.all().map { it.toDto() },
                )
                val result = mergeFull(mapped, emptyMap())
                data.localProfile?.let { if (preferences?.readLocalProfile() == null) preferences?.writeLocalProfile(it) }
                result
            } catch (failure: Throwable) {
                withContext(NonCancellable) {
                    runCatching { stores.write(before, true) }.onFailure { if (it !== failure) failure.addSuppressed(it) }
                    runCatching { followStore?.replaceAll(follows) }.onFailure { if (it !== failure) failure.addSuppressed(it) }
                }
                throw failure
            }
        }
    }

    private fun validateLists(file: BackupFile) {
        file.personalLists?.validate()
        require(file.personalLists == null || listStores != null) { "个人食单存储未初始化" }
        require(file.personalLists == null || file.followedLists.isEmpty() || followStore != null) { "追更存储未初始化" }
        if (file.personalLists != null) {
            val ids = file.merchants.map { it.id }.toSet()
            require(file.catalogImports.all { it.merchantId in ids } &&
                file.catalogImports.distinctBy { it.workId to it.entryId }.size == file.catalogImports.size &&
                file.groups.distinctBy { it.id }.size == file.groups.size &&
                ids.none { it.isBlank() }
            ) { "食单来源关联损坏" }
        }
        require(file.followedLists.distinctBy { it.workId }.size == file.followedLists.size &&
            file.followedLists.none { it.workId.isBlank() } &&
            file.merchants.distinctBy { it.id }.size == file.merchants.size &&
            file.priceCheckPlans.distinctBy { it.id }.size == file.priceCheckPlans.size
        ) { "备份标识重复或缺失" }
    }

    private val merchantDao get() = database.merchantDao()
    private val contacts = MerchantContactRepository(database)
    private val groupDao get() = database.customGroupDao()
    private val channelDao get() = database.merchantDao()
    private val mealDao get() = database.mealRecordDao()
    private val activityDao get() = database.groupBuyActivityDao()
    private val orderDao get() = database.groupBuyOrderDao()
    private val changeEventDao get() = database.activityChangeEventDao()
    private val deliveryEventDao get() = database.deliveryEventDao()
    private val planDao get() = database.priceCheckPlanDao()
    private val pantryDao get() = database.pantryItemDao()
    private val snapshotDao get() = database.pantryConsumeSnapshotDao()
    private val trackedDao get() = database.trackedItemDao()
    private val pickupPointDao get() = database.pickupPointDao()
    private val watchSourceDao get() = database.watchSourceDao()
    private val sourceLinkDao get() = database.sourcePickupPointDao()
    private val activityLinkDao get() = database.activityPickupPointDao()
    private val merchantPickupPointDao get() = database.merchantPickupPointDao()
    private val merchantSuspectedRuleDao get() = database.merchantSuspectedRuleDao()
    private val takeoutOrderDao get() = database.takeoutOrderDao()
    private val placeDao get() = database.placeDao()
    private val menuItemDao get() = database.menuItemDao()
    private val menuItemVariantDao get() = database.menuItemVariantDao()
    private val menuItemPriceHistoryDao get() = database.menuItemPriceHistoryDao()
    private val catalogImportDao get() = database.catalogImportDao()

    // ---------------------------------------------------------------------
    // 导出
    // ---------------------------------------------------------------------

    suspend fun rulePackCatalog(): RulePackCatalog = database.readRulePackCatalog(clock.nowEpochMillis(), currentVersion)

    /** 食单模板：商家与渠道使用文件内编号，不携带本机标识或分组。 */
    suspend fun exportTemplate(): BackupFile {
        val merchants = merchantDao.getAllMerchants()
            .filter { it.deletedAtEpochMillis == null }
            .map { it.toDomain() }
        val merchantIds = merchants.mapIndexed { index, shop -> shop.id to "merchant-$index" }.toMap()
        val channels = channelDao.getAllChannels()
            .filter { it.merchantId in merchantIds && it.platform in TEMPLATE_CHANNEL_PLATFORMS }

        return BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.TEMPLATE,
            exportedAtEpochMillis = clock.nowEpochMillis(),
            merchants = merchants.map { m ->
                MerchantDto(
                    id = merchantIds.getValue(m.id),
                    name = m.name,
                    aliases = m.aliases,
                    supplyMode = m.supplyMode.code,
                    venueKind = m.venueKind.code,
                    stance = null,
                    noteUrl = null,
                    // 同校模板不携带个人归档标记：不写该字段，导入方按未归档处理。
                )
            },
            // 食单模板剥离场所：places 固定为空，导入方不据此挂靠。
            places = emptyList(),
            channels = channels.mapIndexed { index, channel ->
                channel.toDto().copy(
                    id = "channel-$index", merchantId = merchantIds.getValue(channel.merchantId),
                    rawTarget = templateChannelTarget(channel.platform, channel.rawTarget),
                    isPreferred = false,
                )
            },
        )
    }

    /** 个人全量备份（纯文本 JSON）：全部结构化业务记录；不含本机回看配图字节或路径。 */
    suspend fun exportFull(): BackupFile {
        val merchants = merchantDao.getAllMerchants()
            .filter { it.deletedAtEpochMillis == null }
            .map { it.toDomain() }
        val merchantIds = merchants.map { it.id }.toSet()
        val channels = channelDao.getAllChannels().filter { it.merchantId in merchantIds }
        val groups = groupDao.getAllGroups()
        val refs = merchantDao.getAllCrossRefs()
        val merchantDefaultPoints = merchantPickupPointDao.listAll().groupBy { it.merchantId }
        val suspectedRules = merchants.flatMap { merchant ->
            merchantSuspectedRuleDao.listForMerchant(merchant.id).map { it.toDto() }
        }
        val activities = activityDao.getAllActivities().filter { it.merchantId in merchantIds }
        val activityIds = activities.map { it.id }.toSet()
        val activityLinks = activityLinkDao.listAll().groupBy { it.activityId }
        val activityChanges = changeEventDao.listAll().groupBy { it.activityId }
        val deliveryEvents = deliveryEventDao.listAll().groupBy { it.activityId }
        val pantryItems = pantryDao.getAll()
            .filter { it.merchantId == null || it.merchantId in merchantIds }
            .map { it.toDto() }

        return BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = clock.nowEpochMillis(),
            merchants = merchants.map { m ->
                MerchantDto(
                    id = m.id,
                    name = m.name,
                    aliases = m.aliases,
                    supplyMode = m.supplyMode.code,
                    venueKind = m.venueKind.code,
                    stance = m.stance.name,
                    noteUrl = m.noteUrl,
                    notes = m.notes,
                    personalReview = m.personalReview,
                    publicIntro = m.publicIntro,
                    menuText = m.menuText,
                    ruleNote = m.ruleNote,
                    school = m.school,
                    campus = m.campus,
                    placeId = m.placeId,
                    canteen = m.canteen,
                    floor = m.floor,
                    stall = m.stall,
                    lunchBookingWindow = m.lunchBookingWindow.encodeWindow(),
                    dinnerBookingWindow = m.dinnerBookingWindow.encodeWindow(),
                    bookingWindowRules = m.bookingWindowRules.map { it.toDto() },
                    onlineSchedule = m.onlineScheduleRule.takeIf { it.isConfigured },
                    schedule = m.schedule.code,
                    openOnEpochDay = m.openOnEpochDay,
                    groupIds = refs.filter { it.merchantId == m.id }.map { it.groupId }.distinct(),
                    defaultPickupPointIds = merchantDefaultPoints[m.id].orEmpty().map { it.pickupPointId },
                    isArchived = m.isArchived,
                )
            },
            channels = channels.map { it.toDto() },
            places = placeDao.getAll().map { it.toDto() },
            menuItems = exportMenuItems(merchantIds),
            groups = groups.map { GroupDto(id = it.id, name = it.name, sortOrder = it.sortOrder) },
            meals = mealDao.getAllRecords()
                // 未归属餐不挂商家，必须随全量备份一起带走（#208）。
                .filter { it.merchantId == null || it.merchantId in merchantIds }
                .map { it.toDto() },
            priceCheckPlans = planDao.getAllPlans().map { it.toDto() },
            groupBuyActivities = activities.map { activity ->
                activity.toDto(
                    providedPointIds = activityLinks[activity.id].orEmpty().map { it.pickupPointId },
                    changes = activityChanges[activity.id].orEmpty().map { it.toDto() },
                    deliveryEvents = deliveryEvents[activity.id].orEmpty().map { it.toDto() },
                )
            },
            groupBuyOrders = orderDao.getAllOrders()
                .filter { it.activityId in activityIds }
                .map { it.toDto() },
            takeoutOrders = takeoutOrderDao.getAll().map { it.toDto() },
            // 私人来源囤货条目归属为空，同样随全量备份保留；模板导出整段剥离。
            pantryItems = pantryItems,
            purchases = database.purchaseDao().all().map { it.purchase() },
            trackedItems = trackedDao.getAll()
                .filter { it.merchantId in merchantIds }
                .map { it.toDto() },
            // 词表显式清空也要随全量备份往返。旧备份缺字段时不改写本机词表。
            tasteProfile = profiles?.profile()?.toBackupDto(),
            localKeywords = keywords?.readKeywords(),
            pickupPoints = pickupPointDao.getAll().map { it.toDto() },
            pantrySpaceConfigs = preferences?.readSpaceConfigs() ?: emptyList(),
            adviceAutoGenerate = preferences?.readAdviceAutoGenerate()?.takeUnless { it.isDefault },
            tentativeMeals = preferences?.readTentativeMeals(),
            mealPlanning = preferences?.readMealPlanning(),
            mealAlternatives = preferences?.readMealAlternatives().orEmpty(),
            dishAlternatives = preferences?.readDishAlternatives().orEmpty(),
            notifyHosting = preferences?.readNotifyHosting()?.takeUnless { it.isDefault },
            mealTarget = preferences?.readMealTarget()?.let {
                MealTargetDto(it.epochDay, it.slot?.name)
            },
            foodArtChoices = preferences?.readFoodArtChoices().orEmpty().validChoices(merchantIds, pantryItems),
            localProfile = preferences?.readLocalProfile(),
            hideAmounts = preferences?.readHideAmounts(),
            watchSources = watchSourceDao.getAll().map { it.toDto(sourceLinkDao.listPointIdsForSource(it.id)) },
            merchantSuspectedRules = suspectedRules,
            merchantContacts = contacts.listAll().filter { it.merchantId in merchantIds }.map {
                MerchantContactDto(
                    it.id, it.merchantId, it.wechatId, it.phone, "", it.joinInstructions,
                    sourceLabel = it.sourceLabel,
                )
            },
            pendingPantryConsumes = run {
                val exportedIds = pantryItems.map { it.id }.toSet()
                snapshotDao.all().filter { it.itemId in exportedIds }.map { it.toDto() }
            },
            // 个人追更清单与多来源采纳出处随全量备份带走；模板导出两段均为空，不外发。
            personalLists = listStores?.read()?.portable(),
            followedLists = followStore?.backupFollows().orEmpty(),
            catalogImports = catalogImportDao.all().filter { it.merchantId in merchantIds }.map { it.toDto() },
        )
    }

    /** 个人全量备份（带图 `.zip` 归档）：打包 `backup.json` 与存在的本地回看配图；缺失图片静默跳过并按实际打包数计数。 */
    suspend fun exportFullArchive(): ArchiveExportResult {
        val base = exportFull()
        val images = linkedMapOf<String, ByteArray>()

        val mealEntities = mealDao.getAllRecords().associateBy { it.id }
        val updatedMeals = base.meals.map { dto ->
            val paths = mealEntities[dto.id]?.photoPaths.orEmpty()
            val entries = packImages("meals", dto.id, paths, images)
            dto.copy(photoEntries = entries, localPhotoPaths = null)
        }

        val orderEntities = orderDao.getAllOrders().associateBy { it.id }
        val updatedOrders = base.groupBuyOrders.map { dto ->
            val paths = orderEntities[dto.id]?.orderImagePaths.orEmpty()
            val entries = packImages("orders", dto.id, paths, images)
            dto.copy(orderImageEntries = entries, localOrderImagePaths = null)
        }

        val archiveFile = base.copy(
            meals = updatedMeals,
            groupBuyOrders = updatedOrders,
        )
        val jsonText = encode(archiveFile)
        val zipBytes = BackupArchiveCodec.encodeArchive(jsonText, images)
        val summary = ExportSummary.from(archiveFile, images = images.size)
        return ArchiveExportResult(bytes = zipBytes, summary = summary)
    }

    /**
     * 本机无损回滚快照：保留用餐记录与跟团订单的本机私有图片路径引用，
     * 供清空恢复后回滚时原样恢复旧图引用（清空恢复不删除私有目录图片文件）。
     */
    internal suspend fun exportFullSnapshot(): BackupFile {
        val base = exportFull()
        val mealEntities = mealDao.getAllRecords().associateBy { it.id }
        val orderEntities = orderDao.getAllOrders().associateBy { it.id }
        return base.copy(
            personalLists = listStores?.read(),
            notifyHosting = preferences?.readNotifyHosting(),
            meals = base.meals.map { dto ->
                dto.copy(localPhotoPaths = mealEntities[dto.id]?.photoPaths.orEmpty())
            },
            groupBuyOrders = base.groupBuyOrders.map { dto ->
                dto.copy(localOrderImagePaths = orderEntities[dto.id]?.orderImagePaths.orEmpty())
            },
        )
    }

    private suspend fun packImages(
        bucket: String,
        recordId: String,
        localPaths: List<String>,
        outImages: MutableMap<String, ByteArray>,
    ): List<String> {
        val port = photoPort ?: return emptyList()
        if (localPaths.isEmpty()) return emptyList()
        val entries = mutableListOf<String>()
        for ((index, path) in localPaths.withIndex()) {
            val bytes = port.readBytes(path) ?: continue
            val ext = path.substringAfterLast('.', "")
                .lowercase()
                .replace(Regex("[^a-z0-9]"), "")
                .ifEmpty { "jpg" }
            val entryName = "photos/$bucket/${recordId}_$index.$ext"
            outImages[entryName] = bytes
            entries += entryName
        }
        return entries
    }

    fun encode(file: BackupFile): String =
        backupJson.encodeToString(BackupFile.serializer(), file)

    fun decode(text: String): BackupFile =
        backupJson.decodeFromString(BackupFile.serializer(), text)

    /**
     * 备份契约版本门禁：接受 v1（缺新字段按默认值回退）与当前版本；
     * 高于当前支持版本的文件明确拒绝并给可读原因，不静默降级丢字段。
     */
    private fun MealBookingWindow?.encodeWindow(): String? =
        this?.takeIf { it.isConfigured }?.let { backupJson.encodeToString(it) }

    private fun decodeWindow(raw: String?): MealBookingWindow? {
        if (raw.isNullOrBlank()) return null
        return runCatching { backupJson.decodeFromString<MealBookingWindow>(raw) }.getOrNull()
    }

    /** 规则集合优先；旧备份只有午 / 晚窗口时兼容转换为每天重复规则。 */
    private fun decodeRules(dto: MerchantDto): List<BookingWindowRule> =
        dto.bookingWindowRules?.mapNotNull { it.toRule() }
            ?: legacyRules(decodeWindow(dto.lunchBookingWindow), decodeWindow(dto.dinnerBookingWindow))

    private fun BookingWindowRule.toDto(): BookingWindowRuleDto = BookingWindowRuleDto(
        id = id,
        slot = slot.name,
        repeat = repeat.name,
        weekDays = weekDays,
        monthDays = monthDays,
        openMinuteOfDay = openMinuteOfDay,
        cutoffMinuteOfDay = cutoffMinuteOfDay,
        openDayOffset = openDayOffset,
        cutoffDayOffset = cutoffDayOffset,
        pickupMinuteOfDay = pickupMinuteOfDay,
    )

    private fun BookingWindowRuleDto.toRule(): BookingWindowRule? {
        val slot = CampusMealSlot.fromName(slot) ?: return null
        val repeat = runCatching { BookingRepeat.valueOf(this.repeat) }.getOrDefault(BookingRepeat.DAILY)
        return BookingWindowRule(
            id = id,
            slot = slot,
            repeat = repeat,
            weekDays = weekDays.filter { it in 1..7 },
            monthDays = monthDays.filter { it in 1..31 },
            openMinuteOfDay = openMinuteOfDay,
            cutoffMinuteOfDay = cutoffMinuteOfDay,
            openDayOffset = openDayOffset.coerceAtLeast(0),
            cutoffDayOffset = cutoffDayOffset.coerceAtLeast(0),
            pickupMinuteOfDay = pickupMinuteOfDay,
        )
    }

    private fun requireSupportedSchema(file: BackupFile) {
        require(file.schemaVersion in BACKUP_SCHEMA_MIN_SUPPORTED..BACKUP_SCHEMA_VERSION) {
            "备份文件版本 ${file.schemaVersion} 高于当前应用支持的版本 ${BACKUP_SCHEMA_VERSION}，请升级应用后再导入"
        }
    }

    // ---------------------------------------------------------------------
    // 导入
    // ---------------------------------------------------------------------

    /** Legacy programmatic import uses the same whitelist and transaction as the file picker. */
    suspend fun importTemplate(file: BackupFile): ImportSummary {
        val preview = previewPublicPack(file.publicPack().validated())
        return confirmTemplate(preview, preview.selectableIds)
    }

    suspend fun previewTemplate(
        bytes: ByteArray,
        campus: MatchCampus? = null,
        localCampuses: Map<String, Set<MatchCampus>> = emptyMap(),
    ): TemplateImportPreview = previewPublicPack(decodePublicFile(bytes), MatchContext(campus, localCampuses))

    suspend fun previewTemplate(
        pack: RulePack,
        campus: MatchCampus? = null,
        localCampuses: Map<String, Set<MatchCampus>> = emptyMap(),
    ): TemplateImportPreview = previewPublicPack(pack.validated(), MatchContext(campus, localCampuses))

    private suspend fun previewPublicPack(pack: RulePack, context: MatchContext = MatchContext()): TemplateImportPreview {
        pack.checkCompatibility(currentVersion)
        return database.withTransaction { database.previewPublicPack(pack, context) }
    }

    suspend fun reviewTemplate(
        preview: TemplateImportPreview,
        selectedIds: Set<String>,
        decisions: Map<String, MatchDecision> = emptyMap(),
        deliveredContacts: Map<String, List<RulePackContact>>? = null,
    ): TemplateImportPreview {
        require(preview.merchants.map { it.sourceId }.toSet().containsAll(selectedIds))
        require(selectedIds.containsAll(decisions.keys))
        require(preview.reviewedIds == null || preview.reviewedIds == selectedIds)
        val pack = if (deliveredContacts == null) preview.pack else {
            preview.pack.withDeliveredContacts(selectedIds, deliveredContacts)
        }
        return previewPublicPack(pack, preview.context.copy(selected = selectedIds.toSet(), decisions = decisions.toMap()))
    }

    suspend fun confirmTemplate(preview: TemplateImportPreview, selectedIds: Set<String>): ImportSummary {
        preview.pack.checkCompatibility(currentVersion)
        return database.commitPublicPack(preview, selectedIds.toSet(), clock.nowEpochMillis())
    }

    /** 全量备份导入（纯结构化）：增量合并或清空恢复；两种模式执行前都强制在本地留存可读回的回滚快照。 */
    suspend fun importFull(
        file: BackupFile,
        mode: FullImportMode,
        store: BackupFileStore,
    ): ImportSummary {
        return importArchive(BackupArchive(file), mode, store)
    }

    /** 全量备份导入（自动识别 `.zip` 归档与纯文本 `.json`）：解压图片并落地前强制留存无损回滚快照。 */
    suspend fun importFullArchive(
        bytes: ByteArray,
        mode: FullImportMode,
        store: BackupFileStore,
    ): ImportSummary {
        val archive = BackupArchiveCodec.decodeAuto(bytes, ::decode)
        return importArchive(archive, mode, store)
    }

    private suspend fun importArchive(
        archive: BackupArchive,
        mode: FullImportMode,
        store: BackupFileStore,
        local: Boolean = false,
    ): ImportSummary {
        val file = if (local) archive.file else stripUntrustedLocalPaths(archive.file)
        requireSupportedSchema(file)
        require(file.mode != BackupMode.PERSONAL_FOOD_LIST_BACKUP) { PERSONAL_LIST_ERROR }
        require(file.mode == BackupMode.FULL) { "这是规则包，请从导入食单打开" }
        validateLists(file)
        if (mode == FullImportMode.RESTORE) {
            return guardedRestore(store) { snapshot ->
                restoreFull(file, archive.images, trustLocalPaths = local).copy(snapshotName = snapshot)
            }
        }
        val snapshot = writeRollbackSnapshot(store)
        val summary = mergeFull(file, archive.images)
        persistPreferences(file)
        return summary.copy(snapshotName = snapshot.name)
    }

    /**
     * 一键清空全部本机业务数据：先落盘并读回校验一份回滚快照，再清空 Room 全部数据表与备份关联偏好。
     * 返回新留存的回滚快照名，误操作时可通过 [restoreSnapshot] 完整退回。
     */
    suspend fun clearAllData(store: BackupFileStore): String = guardedRestore(store) { name ->
        database.clearAllTables()
        listStores?.write(PersonalFoodListBackup(emptyList(), emptyList(), emptyList()), true)
        followStore?.replaceAll(emptyList())
        preferences?.let { prefStore ->
            prefStore.writeFoodArtChoices(emptyList())
            prefStore.writeSpaceConfigs(emptyList())
            prefStore.writeAdviceAutoGenerate(AdviceAutoGenerateDto())
            prefStore.writeTentativeMeals(emptyList())
            prefStore.writeMealAlternatives(emptyList())
            prefStore.writeDishAlternatives(emptyList())
            prefStore.writeNotifyHosting(NotifyHostingDto())
        }
        name
    }

    /** 列出本地已留存的回滚快照名（最新在后）。 */
    suspend fun listSnapshots(store: BackupFileStore): List<String> = store.listSnapshots()

    /**
     * 回滚到指定快照：读回并校验快照 → **回滚前再留一份当前状态快照**（防「回滚错了」无法退回）→ 清库写回。
     * 返回的 [ImportSummary.snapshotName] 是回滚前新留存的这份快照名，可再次回滚。
     */
    suspend fun restoreSnapshot(name: String, store: BackupFileStore): ImportSummary {
        val text = store.readSnapshot(name)
            ?: throw IllegalArgumentException("找不到该备份快照：$name")
        return importArchive(BackupArchive(decode(text)), FullImportMode.RESTORE, store, local = true)
    }

    /** 外部导入统一剥离未受信任的本机文件路径字段，避免外部 JSON 伪造或劫持本机私有目录引用。 */
    private fun stripUntrustedLocalPaths(file: BackupFile): BackupFile = file.copy(
        meals = file.meals.map { it.copy(localPhotoPaths = null) },
        groupBuyOrders = file.groupBuyOrders.map { it.copy(localOrderImagePaths = null) },
    )

    /** 词表与个人偏好的落盘；模板 / 旧备份缺字段时保留本机现有定制。 */
    private suspend fun persistPreferences(file: BackupFile) {
        // 旧版备份与同校模板不含词表字段：保留本机现有定制，不视为「清空词表」。
        file.localKeywords?.let { keywords?.writeKeywords(it) }
        // 缺字段的旧备份安全回退出厂默认：空间全部未设置、自动生成关闭；词表字段仍保留本机定制。
        preferences?.let { store ->
            if (file.pantrySpaceConfigs.isEmpty()) {
                store.writeSpaceConfigs(emptyList())
            } else {
                store.writeSpaceConfigs(file.pantrySpaceConfigs)
            }
            store.writeAdviceAutoGenerate(file.adviceAutoGenerate ?: AdviceAutoGenerateDto())
            file.tentativeMeals?.let { store.writeTentativeMeals(it) }
            file.mealPlanning?.let { store.writeMealPlanning(it) }
            file.notifyHosting?.let { store.writeNotifyHosting(it) }
            store.writeMealAlternatives(file.mealAlternatives)
            store.writeDishAlternatives(file.dishAlternatives)
            file.mealTarget?.let { dto ->
                store.writeMealTarget(
                    StoredMealTarget(dto.epochDay, MealSlot.fromRaw(dto.slot)),
                )
            }
            file.localProfile?.let { store.writeLocalProfile(it) }
            file.hideAmounts?.let { store.writeHideAmounts(it) }
        }
    }

    /**
     * 导入前把当前库导成全量快照并落盘；读回校验通过前绝不改动库内容。
     * 增量合并与清空恢复共用同一道回滚保底。
     */
    private data class VerifiedSnapshot(val name: String, val file: BackupFile)

    private suspend fun writeRollbackSnapshot(store: BackupFileStore): VerifiedSnapshot {
        val snapshot = exportFullSnapshot()
        val snapshotText = encode(snapshot)
        fun checksum(text: String) = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        val expected = checksum(snapshotText)
        val snapshotName = store.writeSnapshot("rollback-${clock.nowEpochMillis()}-${java.util.UUID.randomUUID()}.json", snapshotText)
        val readback = store.readSnapshot(snapshotName)
        require(!readback.isNullOrBlank()) { "回滚快照写入失败，已中止导入" }
        val parsedSnapshot = runCatching { decode(readback) }.getOrNull()
        requireNotNull(parsedSnapshot) { "回滚快照读回校验失败，已中止导入" }
        // 字节内容与解码后的全部字段双重比对，包含各集合的顺序与计数。
        require(checksum(readback).contentEquals(expected) && parsedSnapshot == snapshot) { "回滚快照内容校验失败，已中止导入" }
        validateLists(parsedSnapshot)
        return VerifiedSnapshot(snapshotName, parsedSnapshot)
    }

    // 保持 Room 事务直到文件和偏好写完。失败时 Room 原样撤销（包括未导出的本地列）。
    private suspend fun <T> guardedRestore(store: BackupFileStore, write: suspend (String) -> T): T {
        var verified: VerifiedSnapshot? = null
        try {
            return database.withTransaction {
                val snapshot = writeRollbackSnapshot(store)
                verified = snapshot
                val result = write(snapshot.name)
                onAfterClearBeforeCommit()
                result
            }
        } catch (failure: Throwable) {
            verified?.file?.let { original ->
                withContext(NonCancellable) {
                    suspend fun recover(action: suspend () -> Unit) {
                        runCatching { action() }.onFailure { if (it !== failure) failure.addSuppressed(it) }
                    }
                    recover { restoreFollowedLists(original) }
                    recover { original.personalLists?.let { listStores?.write(it, true) } }
                    recover { preferences?.writeFoodArtChoices(original.foodArtChoices) }
                    recover { persistPreferences(original) }
                    recover { preferences?.writeLocalProfile(original.localProfile) }
                    recover {
                        if (original.mealTarget == null && preferences?.readMealTarget() != null) {
                            preferences?.writeMealTarget(StoredMealTarget(null, null))
                        }
                    }
                }
            }
            throw failure
        }
    }

    private suspend fun mergeFull(
        file: BackupFile,
        archiveImages: Map<String, ByteArray>,
    ): ImportSummary {
        val summary = ImportSummary()
        val stableIds = file.mode == BackupMode.PERSONAL_FOOD_LIST_BACKUP || file.personalLists != null
        val groupIdMap = mergeGroups(file.groups, summary, stableIds)
        val knownPlaceIds = placeDao.getAll().map { it.id }.toMutableSet()
        mergePlaces(file.places, knownPlaceIds)

        val existingMerchants = merchantDao.getAllMerchants().toMutableList()
        val existingChannels = channelDao.getAllChannels().toMutableList()
        val merchantIdMap = mutableMapOf<String, String>()
        val newlyAddedMerchants = mutableListOf<MerchantDto>()

        for (dto in file.merchants) {
            val match = existingMerchants.firstOrNull { it.id == dto.id }
                ?: if (stableIds) null else existingMerchants.firstOrNull { candidate ->
                    normalizeName(candidate.name) == normalizeName(dto.name) &&
                        sameCampus(candidate, dto) &&
                        sharesPlatform(candidate.id, dto, file, existingChannels)
                }
            if (match != null) {
                // 非破坏性：本地已有记录保留本地编辑，只补缺渠道与分组归属。
                merchantIdMap[dto.id] = match.id
                summary.skipped++
                insertMissingChannels(dto, match.id, file, existingChannels, summary)
                attachGroups(dto, match.id, groupIdMap)
                continue
            }

            val now = clock.nowEpochMillis()
            val entity = MerchantEntity(
                id = dto.id,
                name = dto.name.trim(),
                aliases = dto.aliases,
                supplyMode = parseSupplyMode(dto.supplyMode),
                venueKind = parseOnSiteKind(dto.venueKind),
                stance = parseStance(dto.stance),
                noteUrl = dto.noteUrl?.trim()?.takeIf { it.isNotEmpty() },
                notes = dto.notes?.trim()?.takeIf { it.isNotEmpty() },
                personalReview = dto.personalReview?.trim()?.takeIf { it.isNotEmpty() },
                publicIntro = dto.publicIntro?.trim()?.takeIf { it.isNotEmpty() },
                menuText = dto.menuText?.trim()?.takeIf { it.isNotEmpty() },
                ruleNote = dto.ruleNote?.trim()?.takeIf { it.isNotEmpty() },
                school = dto.school?.trim()?.takeIf { it.isNotEmpty() },
                campus = dto.campus?.trim()?.takeIf { it.isNotEmpty() },
                placeId = dto.placeId?.takeIf { it in knownPlaceIds },
                canteen = dto.canteen?.trim()?.takeIf { it.isNotEmpty() },
                floor = dto.floor?.trim()?.takeIf { it.isNotEmpty() },
                stall = dto.stall?.trim()?.takeIf { it.isNotEmpty() },
                lunchBookingWindow = BookingWindowRulesEnvelope(decodeRules(dto)),
                dinnerBookingWindow = null,
                onlineSchedule = dto.onlineSchedule,
                schedule = parseSchedule(dto.schedule),
                openOnEpochDay = dto.openOnEpochDay,
                isArchived = dto.isArchived ?: false,
                deletedAtEpochMillis = null,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            )
            merchants.upsertMerchantEntity(entity)
            existingMerchants.add(entity)
            merchantIdMap[dto.id] = entity.id
            newlyAddedMerchants += dto
            summary.merchantsAdded++
            insertMissingChannels(dto, entity.id, file, existingChannels, summary)
            attachGroups(dto, entity.id, groupIdMap)
        }

        for (contact in file.merchantContacts) {
            val target = merchantIdMap[contact.merchantId] ?: continue
            if (database.merchantContactDao().owner(contact.id) == null) {
                contacts.save(contact.toContact(target))
            }
        }
        insertMenuItems(file.menuItems) { merchantIdMap[it] }
        mergePlans(file, merchantIdMap, groupIdMap, summary)
        // 父表先于子表：先合并取餐点，再补商家默认取餐点、推测规律与发团来源，最后合并活动 / 订单。
        mergePickupPoints(file, summary)
        mergeMerchantDefaultPickupPoints(newlyAddedMerchants)
        mergeSuspectedRules(file, merchantIdMap)
        mergeWatchSources(file, summary)
        val activityIdMap = mergeActivities(file, merchantIdMap, summary)
        mergeOrders(file, activityIdMap, archiveImages, summary)
        val addedBatches = mergePantry(file, merchantIdMap)
        mergeMeals(file, merchantIdMap, archiveImages, summary, knownPlaceIds, addedBatches)
        mergeTracked(file, merchantIdMap, summary)
        mergeCatalogImports(file, merchantIdMap, summary)
        file.personalLists?.let { listStores?.write(it, false) }
        if (stableIds) {
            val existing = followStore?.backupFollows().orEmpty().map { it.workId }.toSet()
            file.followedLists.filterNot { it.workId in existing }.forEach { followStore?.save(it) }
        } else {
            mergeFollowedLists(file)
        }
        preferences?.let { store ->
            val incoming = file.foodArtChoices.validChoices(merchantIdMap.keys, file.pantryItems).map { choice ->
                val target = choice.target
                val localId = target.merchantId?.let { merchantIdMap.getValue(it) }
                choice.copy(target = target.copy(merchantId = localId))
            }
            if (incoming.isNotEmpty()) {
                val local = store.readFoodArtChoices().filter { it.pictureKey in foodPictures }
                store.writeFoodArtChoices((local + incoming).distinctBy { it.target })
            }
        }
        // 增量合并保留本机画像手改，不被备份覆盖；画像随清空恢复路径整行覆写。
        return summary
    }

    private fun List<FoodArtChoice>.validChoices(
        merchantIds: Set<String>,
        pantryItems: List<PantryItemDto>,
    ): List<FoodArtChoice> {
        if (isEmpty()) return emptyList()
        val privateItems = pantryItems.filter { it.merchantId == null }.associateBy { it.id }
        return filter { choice ->
            val (merchantId, fullName, pantryId) = choice.target
            choice.pictureKey in foodPictures && when {
                !merchantId.isNullOrBlank() -> pantryId == null && merchantId in merchantIds
                merchantId == null && !pantryId.isNullOrBlank() && fullName.isNotBlank() ->
                    privateItems[pantryId]?.let { normalizeFoodName(it.itemName) } == fullName
                else -> false
            }
        }
    }

    private suspend fun restoreFull(
        file: BackupFile,
        archiveImages: Map<String, ByteArray>,
        trustLocalPaths: Boolean,
    ): ImportSummary {
        // 先于事务完成图片解包落盘（绝不删旧图，写新唯一文件名）；回滚快照则直接复用原有本机路径。
        val mealPhotosById: Map<String, List<String>> = if (trustLocalPaths) {
            file.meals.associate { it.id to (it.localPhotoPaths ?: emptyList()) }
        } else {
            file.meals.associate { it.id to unpackEntries(it.photoEntries, archiveImages) }
        }
        val orderPhotosById: Map<String, List<String>> = if (trustLocalPaths) {
            file.groupBuyOrders.associate { it.id to (it.localOrderImagePaths ?: emptyList()) }
        } else {
            file.groupBuyOrders.associate { it.id to unpackEntries(it.orderImageEntries, archiveImages) }
        }

        // 回滚快照已在 [importFull] 阶段写盘并读回校验通过；此处才清库并按依赖顺序写回备份。
        // 画像与用餐记录在同一事务内覆写，恢复后立即可读且一致。
        database.withTransaction {
            database.clearAllTables()
            insertAll(file, mealPhotosById, orderPhotosById)
            persistProfile(file.tasteProfile)
            restoreCatalogImports(file)
        }
        restoreFollowedLists(file)
        file.personalLists?.let { listStores?.write(it, true) }
        persistPreferences(file)
        preferences?.writeFoodArtChoices(
            file.foodArtChoices.validChoices(file.merchants.map { it.id }.toSet(), file.pantryItems),
        )

        return ImportSummary(
            merchantsAdded = file.merchants.size,
            channelsAdded = file.channels.size,
            groupsAdded = file.groups.size,
            mealsAdded = file.meals.size,
            plansAdded = file.priceCheckPlans.size,
            activitiesAdded = file.groupBuyActivities.size,
            ordersAdded = file.groupBuyOrders.size,
        )
    }

    private suspend fun unpackEntries(
        entries: List<String>,
        archiveImages: Map<String, ByteArray>,
    ): List<String> {
        val port = photoPort ?: return emptyList()
        if (entries.isEmpty()) return emptyList()
        val restored = mutableListOf<String>()
        for (entryName in entries) {
            val bytes = archiveImages[entryName] ?: continue
            val path = port.writeRestoredImage(entryName, bytes) ?: continue
            restored += path
        }
        return restored
    }

    // ---------------------------------------------------------------------
    // 内部合并步骤
    // ---------------------------------------------------------------------

    private suspend fun mergeGroups(
        dtos: List<GroupDto>,
        summary: ImportSummary,
        stableIds: Boolean,
    ): Map<String, String> {
        val existing = groupDao.getAllGroups().toMutableList()
        val map = mutableMapOf<String, String>()
        for (dto in dtos) {
            val match = existing.firstOrNull { it.id == dto.id }
                ?: if (stableIds) null else existing.firstOrNull { normalizeName(it.name) == normalizeName(dto.name) }
            if (match != null) {
                map[dto.id] = match.id
                summary.skipped++
                continue
            }
            // 分组名有唯一索引。同名不同 ID 必须保留各自的查价范围。
            val baseName = dto.name.trim()
            val availableName = generateSequence(1) { it + 1 }
                .map { if (it == 1) baseName else "$baseName（$it）" }
                .first { name -> existing.none { it.name == name } }
            val entity = CustomGroupEntity(
                id = dto.id,
                name = availableName,
                sortOrder = dto.sortOrder,
                createdAtEpochMillis = clock.nowEpochMillis(),
            )
            groupDao.insertGroup(entity)
            existing.add(entity)
            map[dto.id] = dto.id
            summary.groupsAdded++
        }
        return map
    }

    /** 增量合并场所：已存在的保留本地编辑，补缺缺失；先非档口后档口以满足自引用外键。 */
    private suspend fun mergePlaces(dtos: List<PlaceDto>, knownPlaceIds: MutableSet<String>) {
        suspend fun insertOne(dto: PlaceDto) {
            val entity = dto.toEntity()
            if (placeDao.exists(entity.id)) {
                knownPlaceIds += entity.id
                return
            }
            placeDao.insert(entity)
            knownPlaceIds += entity.id
        }
        dtos.filter { it.kind != "STALL" }.forEach { insertOne(it) }
        dtos.filter { it.kind == "STALL" }.forEach { insertOne(it) }
    }

    private suspend fun insertMissingChannels(
        merchantDto: MerchantDto,
        targetMerchantId: String,
        file: BackupFile,
        existingChannels: MutableList<ChannelEntryEntity>,
        summary: ImportSummary,
    ) {
        val dtos = file.channels.filter { it.merchantId == merchantDto.id }
        for (dto in dtos) {
            val platform = parsePlatform(dto.platform)
            if (platform !in TEMPLATE_CHANNEL_PLATFORMS) continue
            val existing = existingChannels.firstOrNull { it.id == dto.id }
                ?: existingChannels.firstOrNull {
                    it.merchantId == targetMerchantId &&
                        it.platform == platform &&
                        normalizeName(it.label) == normalizeName(dto.label)
                }
            if (existing != null) {
                summary.skipped++
                continue
            }
            val entity = ChannelEntryEntity(
                id = dto.id,
                merchantId = targetMerchantId,
                platform = platform,
                label = channelLabel(dto.platform, dto.label),
                rawTarget = templateChannelTarget(platform, dto.rawTarget),
                // Preferred channel is a personal choice kept on the importing device.
                isPreferred = false,
                createdAtEpochMillis = clock.nowEpochMillis(),
            )
            channelDao.insertChannels(listOf(entity))
            existingChannels.add(entity)
            summary.channelsAdded++
        }
    }

    private suspend fun attachGroups(
        merchantDto: MerchantDto,
        targetMerchantId: String,
        groupIdMap: Map<String, String>,
    ) {
        val targetGroupIds = merchantDto.groupIds.mapNotNull { groupIdMap[it] }.distinct()
        if (targetGroupIds.isEmpty()) return
        val existingRefs = merchantDao.getAllCrossRefs()
            .filter { it.merchantId == targetMerchantId }
            .map { it.groupId }
            .toSet()
        val missing = targetGroupIds.filter { it !in existingRefs }
        if (missing.isNotEmpty()) {
            merchantDao.insertGroupCrossRefs(missing.map { MerchantGroupCrossRef(targetMerchantId, it) })
        }
    }

    private suspend fun mergeMeals(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
        archiveImages: Map<String, ByteArray>,
        summary: ImportSummary,
        knownPlaceIds: Set<String>,
        addedBatches: Set<String>,
    ) {
        val existing = mealDao.getAllRecords().map { it.id }.toSet()
        for (dto in file.meals) {
            val sourceMerchantId = dto.merchantId?.takeIf { it.isNotEmpty() }
            val targetMerchantId = sourceMerchantId?.let { merchantIdMap[it] }
            // 未归属餐（sourceMerchantId == null）原样恢复；已归属但商家映射缺失才计冲突。
            if (sourceMerchantId != null && targetMerchantId == null) {
                summary.conflicts++
                continue
            }
            if (dto.id in existing) {
                summary.skipped++
                continue
            }
            val photoPaths = unpackEntries(dto.photoEntries, archiveImages)
            val entity = MealRecordEntity(
                id = dto.id,
                merchantId = targetMerchantId,
                channelEntryId = dto.channelEntryId?.takeIf { targetMerchantId != null },
                eatenAtEpochMillis = dto.eatenAtEpochMillis,
                mealSlot = MealSlot.fromRaw(dto.mealSlot),
                itemNames = dto.itemNames,
                paidPriceCents = dto.paidPriceCents,
                couponNote = dto.couponNote,
                sentiment = dto.sentiment?.let { runCatching { MealSentiment.valueOf(it) }.getOrNull() },
                reviewNote = dto.reviewNote,
                photoPaths = photoPaths,
                excludeFromTasteProfile = dto.excludeFromTasteProfile,
                merchantNameSnapshot = dto.merchantNameSnapshot,
                placeId = dto.placeId?.takeIf { it in knownPlaceIds },
                stall = dto.stall,
                items = dto.items.map { line ->
                    val shop = line.merchantId?.let { merchantIdMap[it] }
                    line.copy(
                        merchantId = shop,
                        menuItemId = line.menuItemId?.takeIf { menuItemDao.getById(it)?.merchantId == shop && shop != null },
                        placeId = line.placeId?.takeIf { it in knownPlaceIds },
                        // 合并时原有批次没有扣减，删除导入记录也不能给它增加库存。
                        pantryBatchId = line.pantryBatchId?.takeIf { it in addedBatches },
                    )
                },
                gifted = dto.gifted,
                createdAtEpochMillis = dto.eatenAtEpochMillis ?: clock.nowEpochMillis(),
                updatedAtEpochMillis = dto.eatenAtEpochMillis ?: clock.nowEpochMillis(),
            )
            mealDao.upsert(entity)
            summary.mealsAdded++
        }
    }

    private suspend fun mergePlans(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
        groupIdMap: Map<String, String>,
        summary: ImportSummary,
    ) {
        val existing = planDao.getAllPlans().map { it.id }.toSet()
        for (dto in file.priceCheckPlans) {
            if (dto.id in existing) {
                summary.skipped++
                continue
            }
            val entity = PriceCheckPlanEntity(
                id = dto.id,
                name = dto.name.trim(),
                triggerMinuteOfDay = dto.triggerMinuteOfDay,
                repeatDayMask = daysToDayMask(parseDays(dto.repeatDays)),
                groupId = dto.groupId?.let { groupIdMap[it] ?: it },
                merchantIds = dto.merchantIds.mapNotNull { merchantIdMap[it] ?: it }.distinct(),
                silentWhenLogged = dto.silentWhenLogged,
                enabled = dto.enabled,
                couponUrl = dto.couponUrl,
                createdAtEpochMillis = clock.nowEpochMillis(),
                updatedAtEpochMillis = clock.nowEpochMillis(),
                // 计划 DTO 未导出时间戳，合并时以当前时间落库。
            )
            planDao.upsert(entity)
            summary.plansAdded++
        }
    }

    private suspend fun mergeActivities(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
        summary: ImportSummary,
    ): Map<String, String> {
        val existing = activityDao.getAllActivities().map { it.id }.toSet()
        val existingPointIds = pickupPointDao.getAll().map { it.id }.toSet()
        val activityIdMap = mutableMapOf<String, String>()
        val linkRows = mutableListOf<ActivityPickupPointEntity>()
        val changeRows = mutableListOf<ActivityChangeEventEntity>()
        val deliveryRows = mutableListOf<DeliveryEventEntity>()
        for (dto in file.groupBuyActivities) {
            val targetMerchantId = merchantIdMap[dto.merchantId]
            if (targetMerchantId == null) {
                summary.conflicts++
                continue
            }
            activityIdMap[dto.id] = dto.id
            if (dto.id in existing) {
                summary.skipped++
                continue
            }
            val entity = GroupBuyActivityEntity(
                id = dto.id,
                merchantId = targetMerchantId,
                activityMode = parseActivityMode(dto.activityMode),
                channelEntryId = encodedActivityChannel(dto),
                openAtEpochMillis = dto.openAtEpochMillis,
                cutoffAtEpochMillis = dto.cutoffAtEpochMillis,
                cutoffIsEstimated = dto.cutoffIsEstimated,
                pickupAtEpochMillis = dto.pickupAtEpochMillis,
                deliveryStartEpochMillis = dto.deliveryStartEpochMillis,
                deliveryEndEpochMillis = dto.deliveryEndEpochMillis,
                summary = dto.summary.trim(),
                isClosed = dto.isClosed,
                disposition = parseDisposition(dto.disposition),
                manuallyEdited = true,
                openLeadMinutesOverride = dto.openLeadMinutesOverride,
                cutoffLeadMinutesOverride = dto.cutoffLeadMinutesOverride,
                calendarEventId = null,
                tags = ActivityTags.normalize(dto.tags),
                pickupPointId = dto.pickupPointId?.takeIf { it in existingPointIds },
                pickupPointRaw = normalizePickupRaw(dto.pickupPointRaw),
                timeSource = TimeSource.fromName(dto.timeSource),
                mealDateEpochDay = dto.mealDateEpochDay,
                mealSlot = CampusMealSlot.fromName(dto.mealSlot),
                bookingKey = dto.bookingKey,
                bookingState = BookingState.fromName(dto.bookingState),
                followed = dto.followed,
                reminderAtEpochMillis = dto.reminderAtEpochMillis,
                createdAtEpochMillis = dto.createdAtEpochMillis,
                updatedAtEpochMillis = dto.updatedAtEpochMillis,
                actualPickupPointId = dto.actualPickupPointId?.takeIf { it in existingPointIds },
                pickupNote = normalizePickupRaw(dto.pickupNote),
            )
            activityDao.insertActivity(entity)
            val providedIds = (dto.providedPickupPointIds + listOfNotNull(dto.pickupPointId))
                .distinct()
                .filter { it in existingPointIds }
            linkRows += providedIds.map { ActivityPickupPointEntity(entity.id, it) }
            changeRows += dto.changes.map { it.toEntity(entity.id) }
            deliveryRows += dto.deliveryEvents.map { it.toEntity(entity.id) }
            summary.activitiesAdded++
        }
        if (linkRows.isNotEmpty()) activityLinkDao.insertAll(linkRows)
        changeRows.forEach { changeEventDao.insertIgnore(it) }
        deliveryRows.forEach { deliveryEventDao.insertIgnore(it) }
        return activityIdMap
    }

    private suspend fun mergeOrders(
        file: BackupFile,
        activityIdMap: Map<String, String>,
        archiveImages: Map<String, ByteArray>,
        summary: ImportSummary,
    ) {
        val existing = orderDao.getAllOrders().map { it.id }.toSet()
        val existingPointIds = pickupPointDao.getAll().map { it.id }.toSet()
        for (dto in file.groupBuyOrders) {
            val targetActivityId = activityIdMap[dto.activityId]
            if (targetActivityId == null) {
                summary.conflicts++
                continue
            }
            if (dto.id in existing) {
                summary.skipped++
                continue
            }
            val orderImages = unpackEntries(dto.orderImageEntries, archiveImages)
            orderDao.upsert(
                GroupBuyOrderEntity(
                    received = dto.received,
                    id = dto.id,
                    activityId = targetActivityId,
                    items = dto.items.map { GroupBuyOrderItem(it.name, it.quantity, it.unitPriceCents, it.receivedQuantity) },
                    totalPaidCents = dto.totalPaidCents,
                    totalManuallyOverridden = dto.totalManuallyOverridden,
                    shipDateEpochDay = dto.shipDateEpochDay,
                    etaStartEpochDay = dto.etaStartEpochDay,
                    etaEndEpochDay = dto.etaEndEpochDay,
                    etaManuallyOverridden = dto.etaManuallyOverridden,
                    courier = dto.courier?.let { runCatching { CourierType.valueOf(it) }.getOrNull() },
                    origin = dto.origin,
                    notes = dto.notes,
                    orderImagePaths = orderImages,
                    pickupPointId = dto.pickupPointId?.takeIf { it in existingPointIds },
                    pickupPointRaw = normalizePickupRaw(dto.pickupPointRaw),
                    createdAtEpochMillis = dto.createdAtEpochMillis,
                    updatedAtEpochMillis = dto.updatedAtEpochMillis,
                )
            )
            summary.ordersAdded++
        }
        val existingTakeoutIds = takeoutOrderDao.getAll().map { it.id }.toSet()
        for (dto in file.takeoutOrders) {
            if (dto.id in existingTakeoutIds) {
                summary.skipped++
                continue
            }
            takeoutOrderDao.upsert(dto.toEntity())
            summary.ordersAdded++
        }
    }

    private suspend fun mergePantry(file: BackupFile, merchantIdMap: Map<String, String>): Set<String> {
        val localPurchases = database.purchaseDao().all().map { it.id }.toSet()
        file.purchases.filterNot { it.id in localPurchases }.forEach { database.purchaseDao().insert(it.row()) }
        val existingIds = pantryDao.getAll().map { it.id }.toSet()
        val importedIds = mutableSetOf<String>()
        for (dto in file.pantryItems) {
            if (dto.id in existingIds || dto.sourceOrderId in localPurchases) continue
            val localId = if (dto.merchantId == null) null else merchantIdMap[dto.merchantId] ?: continue
            pantryDao.insert(dto.copy(merchantId = localId).toEntity())
            importedIds += dto.id
        }
        // 仅恢复本次新入库批次的待撤销快照；既有批次与旧快照不覆盖、不复活。
        file.pendingPantryConsumes.forEach { dto ->
            if (dto.itemId in importedIds) snapshotDao.insert(dto.toEntity())
        }
        return importedIds
    }

    private suspend fun mergeTracked(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
        summary: ImportSummary,
    ) {
        val existing = trackedDao.getAll()
        val existingIds = existing.map { it.id }.toSet()
        val existingKeys = existing.map { it.merchantId to it.itemName.trim() }.toSet()
        for (dto in file.trackedItems) {
            val targetMerchantId = merchantIdMap[dto.merchantId]
            if (targetMerchantId == null) {
                summary.conflicts++
                continue
            }
            val key = targetMerchantId to dto.itemName.trim()
            if (dto.id in existingIds || key in existingKeys) {
                summary.skipped++
                continue
            }
            trackedDao.insert(dto.toEntity(targetMerchantId))
        }
    }

    /**
     * 增量合并多来源采纳出处（B12）：按作品 + 条目去重，商家经 [merchantIdMap] 重映射；
     * 商家在本机缺失时记为冲突并放弃，避免外键悬空。重复合并不产生重复出处行。
     */
    private suspend fun mergeCatalogImports(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
        summary: ImportSummary,
    ) {
        if (file.catalogImports.isEmpty()) return
        val existing = catalogImportDao.all().map { it.workId to it.entryId }.toSet()
        val rows = mutableListOf<CatalogImport>()
        for (dto in file.catalogImports) {
            val targetMerchantId = merchantIdMap[dto.merchantId]
            if (targetMerchantId == null) {
                summary.conflicts++
                continue
            }
            if ((dto.workId to dto.entryId) in existing) {
                summary.skipped++
                continue
            }
            rows += dto.toEntity(targetMerchantId)
        }
        if (rows.isNotEmpty()) catalogImportDao.save(rows)
    }

    /** 增量合并个人追更清单（B13）：按作品 ID 覆盖本机记录；端口缺失时跳过。 */
    private suspend fun mergeFollowedLists(file: BackupFile) {
        val store = followStore ?: return
        file.followedLists.forEach { store.save(it) }
    }

    /** 清空恢复时整体替换多来源采纳出处；商家 ID 在恢复路径保持不变，直接落地。 */
    private suspend fun restoreCatalogImports(file: BackupFile) {
        if (file.catalogImports.isEmpty()) return
        catalogImportDao.clearAll()
        catalogImportDao.save(file.catalogImports.map { it.toEntity(it.merchantId) })
    }

    /** 清空恢复时整体替换个人追更清单；端口缺失时跳过。 */
    private suspend fun restoreFollowedLists(file: BackupFile) {
        followStore?.replaceAll(file.followedLists)
    }

    private suspend fun mergePickupPoints(file: BackupFile, summary: ImportSummary) {
        val existing = pickupPointDao.getAll()
        val existingIds = existing.map { it.id }.toSet()
        val existingKeys = existing.map { normalizeName(it.name) }.toSet()
        for (dto in file.pickupPoints) {
            if (dto.id in existingIds || (file.personalLists == null && normalizeName(dto.name) in existingKeys)) {
                summary.skipped++
                continue
            }
            pickupPointDao.insert(dto.toEntity())
        }
    }

    /**
     * 仅为本次增量合并新增的商家补写默认常用取餐点；既有商家的本地配置保持不动，
     * 且过滤掉本机不存在的取餐点引用避免外键悬空。
     */
    private suspend fun mergeMerchantDefaultPickupPoints(newlyAddedMerchants: List<MerchantDto>) {
        if (newlyAddedMerchants.isEmpty()) return
        val existingPointIds = pickupPointDao.getAll().map { it.id }.toSet()
        for (dto in newlyAddedMerchants) {
            val validIds = dto.defaultPickupPointIds.distinct().filter { it in existingPointIds }
            if (validIds.isNotEmpty()) {
                merchantPickupPointDao.insertAll(
                    validIds.mapIndexed { index, pointId ->
                        MerchantPickupPointEntity(
                            merchantId = dto.id,
                            pickupPointId = pointId,
                            sortOrder = index,
                        )
                    },
                )
            }
        }
    }

    /**
     * 增量合并商家 AI 推测规律（含 `IGNORED` 屏蔽墓碑）：
     * 按 `merchantIdMap` 重映射所属商家，跳过同 id 或同 `(merchantId, category, normalizedText)` 的已有规律，
     * 确保本机已划掉屏蔽的规律不被外部备份复活。
     */
    private suspend fun mergeSuspectedRules(
        file: BackupFile,
        merchantIdMap: Map<String, String>,
    ) {
        if (file.merchantSuspectedRules.isEmpty()) return
        val seenIdsByMerchant = mutableMapOf<String, MutableSet<String>>()
        val seenKeysByMerchant = mutableMapOf<String, MutableSet<Pair<String, String>>>()

        for (dto in file.merchantSuspectedRules) {
            val targetMerchantId = merchantIdMap[dto.merchantId] ?: continue
            val ids = seenIdsByMerchant.getOrPut(targetMerchantId) {
                merchantSuspectedRuleDao.listForMerchant(targetMerchantId).map { it.id }.toMutableSet()
            }
            val keys = seenKeysByMerchant.getOrPut(targetMerchantId) {
                merchantSuspectedRuleDao.listForMerchant(targetMerchantId)
                    .map { suspectedRuleKey(it.category, it.text) }
                    .toMutableSet()
            }
            val key = suspectedRuleKey(dto.category, dto.text)
            if (dto.id in ids || key in keys) continue
            merchantSuspectedRuleDao.upsert(dto.toEntity(targetMerchantId))
            ids += dto.id
            keys += key
        }
    }

    private fun suspectedRuleKey(category: String, text: String): Pair<String, String> =
        category.trim().lowercase() to text.trim().lowercase()

    /**
     * 增量合并发团来源：已存在的来源保留本机启停 / 屏蔽词 / 取餐点关联，只补缺；
     * 来源所依赖的商家在本机缺失时记为冲突并放弃，避免外键悬空。
     */
    private suspend fun mergeWatchSources(file: BackupFile, summary: ImportSummary) {
        if (file.watchSources.isEmpty()) return
        val existingMerchantIds = merchantDao.getAllMerchants().map { it.id }.toSet()
        val existingPointIds = pickupPointDao.getAll().map { it.id }.toSet()
        val existingSourceIds = watchSourceDao.getAll().map { it.id }.toSet()
        for (dto in file.watchSources) {
            if (dto.id in existingSourceIds) {
                summary.skipped++
                continue
            }
            if (dto.merchantId !in existingMerchantIds) {
                summary.conflicts++
                continue
            }
            val entity = dto.toEntity().copy(
                lastPickupPointId = dto.lastPickupPointId?.takeIf { it in existingPointIds },
            )
            watchSourceDao.upsert(entity)
            val links = dto.supportedPickupPointIds.distinct().filter { it in existingPointIds }
            if (links.isNotEmpty()) {
                sourceLinkDao.insertAll(links.map { SourcePickupPointEntity(dto.id, it) })
            }
        }
    }

    private suspend fun insertAll(
        file: BackupFile,
        mealPhotosById: Map<String, List<String>>,
        orderPhotosById: Map<String, List<String>>,
    ) {
        val restoredPointIds = file.pickupPoints.map { it.id }.toSet()
        val restoredMerchantIds = file.merchants.map { it.id }.toSet()
        val restoredPlaceIds = file.places.map { it.id }.toSet()
        file.groups.forEach { dto ->
            groupDao.insertGroup(
                CustomGroupEntity(
                    id = dto.id,
                    name = dto.name.trim(),
                    sortOrder = dto.sortOrder,
                    createdAtEpochMillis = clock.nowEpochMillis(),
                )
            )
        }
        file.merchants.forEach { dto ->
            merchants.upsertMerchantEntity(
                MerchantEntity(
                    id = dto.id,
                    name = dto.name.trim(),
                    aliases = dto.aliases,
                    supplyMode = parseSupplyMode(dto.supplyMode),
                    venueKind = parseOnSiteKind(dto.venueKind),
                    stance = parseStance(dto.stance),
                    noteUrl = dto.noteUrl?.trim()?.takeIf { it.isNotEmpty() },
                    notes = dto.notes?.trim()?.takeIf { it.isNotEmpty() },
                    personalReview = dto.personalReview?.trim()?.takeIf { it.isNotEmpty() },
                    publicIntro = dto.publicIntro?.trim()?.takeIf { it.isNotEmpty() },
                    menuText = dto.menuText?.trim()?.takeIf { it.isNotEmpty() },
                    ruleNote = dto.ruleNote?.trim()?.takeIf { it.isNotEmpty() },
                    school = dto.school?.trim()?.takeIf { it.isNotEmpty() },
                    campus = dto.campus?.trim()?.takeIf { it.isNotEmpty() },
                    placeId = dto.placeId?.takeIf { it in restoredPlaceIds },
                    canteen = dto.canteen?.trim()?.takeIf { it.isNotEmpty() },
                    floor = dto.floor?.trim()?.takeIf { it.isNotEmpty() },
                    stall = dto.stall?.trim()?.takeIf { it.isNotEmpty() },
                    lunchBookingWindow = BookingWindowRulesEnvelope(decodeRules(dto)),
                    dinnerBookingWindow = null,
                    onlineSchedule = dto.onlineSchedule,
                    schedule = parseSchedule(dto.schedule),
                    openOnEpochDay = dto.openOnEpochDay,
                    isArchived = dto.isArchived ?: false,
                    deletedAtEpochMillis = null,
                    createdAtEpochMillis = clock.nowEpochMillis(),
                    updatedAtEpochMillis = clock.nowEpochMillis(),
                )
            )
        }
        // 场所：先非档口后档口，满足档口自引用父食堂；挂靠商家为普通索引引用，不建跨表外键。
        file.places.filter { it.kind != "STALL" }.forEach { dto -> placeDao.insert(dto.toEntity()) }
        file.places.filter { it.kind == "STALL" }.forEach { dto -> placeDao.insert(dto.toEntity()) }
        // 单品档案：父商家已在上方写入；商家缺失时跳过，避免外键悬空。
        insertMenuItems(file.menuItems) { id -> id.takeIf { it in restoredMerchantIds } }
        file.channels.forEach { dto ->
            channelDao.insertChannels(
                listOf(
                    ChannelEntryEntity(
                        id = dto.id,
                        merchantId = dto.merchantId,
                        platform = parsePlatform(dto.platform),
                        label = channelLabel(dto.platform, dto.label),
                        rawTarget = dto.rawTarget.trim(),
                        isPreferred = dto.isPreferred,
                        createdAtEpochMillis = clock.nowEpochMillis(),
                    )
                )
            )
        }
        file.merchants.forEach { dto ->
            if (dto.groupIds.isNotEmpty()) {
                merchantDao.insertGroupCrossRefs(
                    dto.groupIds.distinct().map { MerchantGroupCrossRef(dto.id, it) }
                )
            }
        }
        // 父表先于子表：先写取餐点，再写商家默认取餐点、推测规律与发团来源，最后写活动 / 订单。
        file.pickupPoints.forEach { dto -> pickupPointDao.insert(dto.toEntity()) }
        file.merchants.forEach { dto ->
            val defaultPointIds = dto.defaultPickupPointIds.distinct().filter { it in restoredPointIds }
            if (defaultPointIds.isNotEmpty()) {
                merchantPickupPointDao.insertAll(
                    defaultPointIds.mapIndexed { index, pointId ->
                        MerchantPickupPointEntity(
                            merchantId = dto.id,
                            pickupPointId = pointId,
                            sortOrder = index,
                        )
                    },
                )
            }
        }
        file.merchantContacts.forEach { dto ->
            if (dto.merchantId in restoredMerchantIds) contacts.save(dto.toContact(dto.merchantId))
        }
        file.merchantSuspectedRules.forEach { dto ->
            if (dto.merchantId in restoredMerchantIds) {
                merchantSuspectedRuleDao.upsert(dto.toEntity(dto.merchantId))
            }
        }
        file.watchSources.forEach { dto ->
            watchSourceDao.upsert(
                dto.toEntity().copy(
                    lastPickupPointId = dto.lastPickupPointId?.takeIf { it in restoredPointIds },
                ),
            )
        }
        file.watchSources.forEach { dto ->
            val links = dto.supportedPickupPointIds.distinct().filter { it in restoredPointIds }
            if (links.isNotEmpty()) {
                sourceLinkDao.insertAll(links.map { SourcePickupPointEntity(dto.id, it) })
            }
        }
        file.meals.forEach { dto ->
            mealDao.upsert(
                MealRecordEntity(
                    id = dto.id,
                    merchantId = dto.merchantId,
                    channelEntryId = dto.channelEntryId?.takeIf { dto.merchantId != null },
                    eatenAtEpochMillis = dto.eatenAtEpochMillis,
                    mealSlot = MealSlot.fromRaw(dto.mealSlot),
                    itemNames = dto.itemNames,
                    paidPriceCents = dto.paidPriceCents,
                    couponNote = dto.couponNote,
                    sentiment = dto.sentiment?.let { runCatching { MealSentiment.valueOf(it) }.getOrNull() },
                    reviewNote = dto.reviewNote,
                    photoPaths = mealPhotosById[dto.id].orEmpty(),
                    excludeFromTasteProfile = dto.excludeFromTasteProfile,
                    merchantNameSnapshot = dto.merchantNameSnapshot,
                    placeId = dto.placeId?.takeIf { it in restoredPlaceIds },
                    stall = dto.stall,
                    items = dto.items,
                    gifted = dto.gifted,
                    createdAtEpochMillis = dto.eatenAtEpochMillis ?: clock.nowEpochMillis(),
                    updatedAtEpochMillis = dto.eatenAtEpochMillis ?: clock.nowEpochMillis(),
                )
            )
        }
        file.priceCheckPlans.forEach { dto ->
            planDao.upsert(
                PriceCheckPlanEntity(
                    id = dto.id,
                    name = dto.name.trim(),
                    triggerMinuteOfDay = dto.triggerMinuteOfDay,
                    repeatDayMask = daysToDayMask(parseDays(dto.repeatDays)),
                    groupId = dto.groupId,
                    merchantIds = dto.merchantIds.distinct(),
                    silentWhenLogged = dto.silentWhenLogged,
                    enabled = dto.enabled,
                    couponUrl = dto.couponUrl,
                    createdAtEpochMillis = clock.nowEpochMillis(),
                    updatedAtEpochMillis = clock.nowEpochMillis(),
                )
            )
        }
        val restoredActivityLinks = mutableListOf<ActivityPickupPointEntity>()
        val restoredActivityChanges = mutableListOf<ActivityChangeEventEntity>()
        val restoredDeliveryEvents = mutableListOf<DeliveryEventEntity>()
        file.groupBuyActivities.forEach { dto ->
            activityDao.insertActivity(
                GroupBuyActivityEntity(
                    id = dto.id,
                    merchantId = dto.merchantId,
                    activityMode = parseActivityMode(dto.activityMode),
                    channelEntryId = encodedActivityChannel(dto),
                    openAtEpochMillis = dto.openAtEpochMillis,
                    cutoffAtEpochMillis = dto.cutoffAtEpochMillis,
                    cutoffIsEstimated = dto.cutoffIsEstimated,
                    pickupAtEpochMillis = dto.pickupAtEpochMillis,
                    deliveryStartEpochMillis = dto.deliveryStartEpochMillis,
                    deliveryEndEpochMillis = dto.deliveryEndEpochMillis,
                    summary = dto.summary.trim(),
                    isClosed = dto.isClosed,
                    disposition = parseDisposition(dto.disposition),
                    manuallyEdited = true,
                    openLeadMinutesOverride = dto.openLeadMinutesOverride,
                    cutoffLeadMinutesOverride = dto.cutoffLeadMinutesOverride,
                    calendarEventId = null,
                    tags = ActivityTags.normalize(dto.tags),
                    pickupPointId = dto.pickupPointId?.takeIf { it in restoredPointIds },
                    pickupPointRaw = normalizePickupRaw(dto.pickupPointRaw),
                    timeSource = TimeSource.fromName(dto.timeSource),
                    mealDateEpochDay = dto.mealDateEpochDay,
                    mealSlot = CampusMealSlot.fromName(dto.mealSlot),
                    bookingKey = dto.bookingKey,
                    bookingState = BookingState.fromName(dto.bookingState),
                    followed = dto.followed,
                    reminderAtEpochMillis = dto.reminderAtEpochMillis,
                    createdAtEpochMillis = dto.createdAtEpochMillis,
                    updatedAtEpochMillis = dto.updatedAtEpochMillis,
                    actualPickupPointId = dto.actualPickupPointId?.takeIf { it in restoredPointIds },
                    pickupNote = normalizePickupRaw(dto.pickupNote),
                )
            )
            val providedIds = (dto.providedPickupPointIds + listOfNotNull(dto.pickupPointId))
                .distinct()
                .filter { it in restoredPointIds }
            restoredActivityLinks += providedIds.map { ActivityPickupPointEntity(dto.id, it) }
            restoredActivityChanges += dto.changes.map { it.toEntity(dto.id) }
            restoredDeliveryEvents += dto.deliveryEvents.map { it.toEntity(dto.id) }
        }
        if (restoredActivityLinks.isNotEmpty()) activityLinkDao.insertAll(restoredActivityLinks)
        restoredActivityChanges.forEach { changeEventDao.insertIgnore(it) }
        restoredDeliveryEvents.forEach { deliveryEventDao.insertIgnore(it) }
        file.groupBuyOrders.forEach { dto ->
            orderDao.upsert(
                GroupBuyOrderEntity(
                    received = dto.received,
                    id = dto.id,
                    activityId = dto.activityId,
                    items = dto.items.map { GroupBuyOrderItem(it.name, it.quantity, it.unitPriceCents, it.receivedQuantity) },
                    totalPaidCents = dto.totalPaidCents,
                    totalManuallyOverridden = dto.totalManuallyOverridden,
                    shipDateEpochDay = dto.shipDateEpochDay,
                    etaStartEpochDay = dto.etaStartEpochDay,
                    etaEndEpochDay = dto.etaEndEpochDay,
                    etaManuallyOverridden = dto.etaManuallyOverridden,
                    courier = dto.courier?.let { runCatching { CourierType.valueOf(it) }.getOrNull() },
                    origin = dto.origin,
                    notes = dto.notes,
                    orderImagePaths = orderPhotosById[dto.id].orEmpty(),
                    pickupPointId = dto.pickupPointId?.takeIf { it in restoredPointIds },
                    pickupPointRaw = normalizePickupRaw(dto.pickupPointRaw),
                    createdAtEpochMillis = dto.createdAtEpochMillis,
                    updatedAtEpochMillis = dto.updatedAtEpochMillis,
                )
            )
        }
        file.takeoutOrders.forEach { dto -> takeoutOrderDao.upsert(dto.toEntity()) }
        file.purchases.forEach { database.purchaseDao().insert(it.row()) }
        file.pantryItems.forEach { dto -> pantryDao.insert(dto.toEntity()) }
        val restoredPantryIds = file.pantryItems.map { it.id }.toSet()
        file.pendingPantryConsumes.forEach { dto ->
            if (dto.itemId in restoredPantryIds) snapshotDao.insert(dto.toEntity())
        }
        file.trackedItems.forEach { dto -> trackedDao.insert(dto.toEntity(dto.merchantId)) }
    }

    // ---------------------------------------------------------------------
    // 映射小工具
    // ---------------------------------------------------------------------

    /**
     * 分校区不串店：两边学校 / 校区都明确填写且不一致时，判定为不同商家；
     * 任一侧为空视为位置未知，不据位置拆并。
     */
    private fun sameCampus(candidate: MerchantEntity, dto: MerchantDto): Boolean {
        fun matches(left: String?, right: String?): Boolean {
            val l = left?.trim().orEmpty()
            val r = right?.trim().orEmpty()
            if (l.isEmpty() || r.isEmpty()) return true
            return l == r
        }
        return matches(candidate.school, dto.school) && matches(candidate.campus, dto.campus)
    }

    private fun sharesPlatform(
        merchantId: String,
        dto: MerchantDto,
        file: BackupFile,
        existingChannels: List<ChannelEntryEntity>,
    ): Boolean {
        val dtoPlatforms = file.channels
            .filter { it.merchantId == dto.id }
            .map { parsePlatform(it.platform) }
            .filter { it in TEMPLATE_CHANNEL_PLATFORMS }
            .toSet()
        if (dtoPlatforms.isEmpty()) return true
        return existingChannels
            .filter { it.merchantId == merchantId }
            .any { it.platform in dtoPlatforms }
    }

    private fun parseSupplyMode(raw: String): SupplyMode = SupplyMode.fromCode(raw)

    /** 到店子类型：旧备份缺字段回落 GENERIC；未知非空编码抛错，不静默归到默认场所类型。 */
    private fun parseOnSiteKind(raw: String?): OnSiteKind = OnSiteKind.fromCode(raw)

    private fun parseSchedule(raw: String?): MerchantSchedule =
        raw?.let { runCatching { MerchantSchedule.fromCode(it) }.getOrDefault(MerchantSchedule.PERMANENT) }
            ?: MerchantSchedule.PERMANENT

    private fun parseStance(raw: String?): MerchantStance =
        raw?.let { runCatching { MerchantStance.valueOf(it) }.getOrNull() } ?: MerchantStance.TO_EXPLORE

    private fun parsePlatform(raw: String): ChannelPlatform =
        runCatching { ChannelPlatform.fromRaw(raw) }.getOrDefault(ChannelPlatform.CUSTOM_LINK)

    /** 空别名回填：遗留小程序平台先保留旧展示名，其余回落到收拢后平台的默认名。 */
    private fun channelLabel(rawPlatform: String, label: String): String =
        label.trim().ifEmpty {
            ChannelPlatform.legacyDisplayName(rawPlatform) ?: parsePlatform(rawPlatform).displayName
        }

    private fun parseActivityMode(raw: String): GroupBuyActivityMode =
        runCatching { GroupBuyActivityMode.valueOf(raw) }.getOrDefault(GroupBuyActivityMode.CAMPUS_GROUP_MEAL)

    private fun parseDisposition(raw: String): GroupBuyDisposition =
        runCatching { GroupBuyDisposition.valueOf(raw) }.getOrDefault(GroupBuyDisposition.PENDING)

    private fun parseDays(raw: List<String>): Set<DayOfWeek> =
        raw.mapNotNull { runCatching { DayOfWeek.valueOf(it) }.getOrNull() }.toSet()

    private fun MerchantContactDto.toContact(target: String) =
        MerchantContact(
            target, id, wechatId, phone, "", joinInstructions,
            sourceLabel = sourceLabel,
        )

    private fun ChannelEntryEntity.toDto(): ChannelDto = ChannelDto(
        id = id,
        merchantId = merchantId,
        platform = platform.name,
        label = label,
        rawTarget = rawTarget,
        isPreferred = isPreferred,
    )

    private fun MealRecordEntity.toDto(): MealDto = MealDto(
        id = id,
        merchantId = merchantId,
        channelEntryId = channelEntryId,
        eatenAtEpochMillis = eatenAtEpochMillis,
        mealSlot = mealSlot?.name,
        itemNames = itemNames,
        paidPriceCents = paidPriceCents,
        couponNote = couponNote,
        sentiment = sentiment?.name,
        reviewNote = reviewNote,
        excludeFromTasteProfile = excludeFromTasteProfile,
        merchantNameSnapshot = merchantNameSnapshot,
        placeId = placeId,
        stall = stall,
        items = items,
        gifted = gifted,
    )

    private fun PlaceDto.toEntity(): PlaceEntity = PlaceEntity(
        id = id,
        name = name.trim(),
        kind = PlaceKind.fromCode(kind),
        school = school?.trim()?.takeIf { it.isNotEmpty() },
        campus = campus?.trim()?.takeIf { it.isNotEmpty() },
        floor = floor?.trim()?.takeIf { it.isNotEmpty() },
        parentCanteenId = parentCanteenId,
        merchantId = merchantId,
        stallNumber = stallNumber?.trim()?.takeIf { it.isNotEmpty() },
        locationNote = locationNote?.trim()?.takeIf { it.isNotEmpty() },
        aliases = aliases,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun PlaceEntity.toDto(): PlaceDto = PlaceDto(
        id = id,
        name = name,
        kind = kind.code,
        school = school,
        campus = campus,
        floor = floor,
        parentCanteenId = parentCanteenId,
        merchantId = merchantId,
        stallNumber = stallNumber,
        locationNote = locationNote,
        aliases = aliases,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private suspend fun exportMenuItems(merchantIds: Set<String>): List<MenuItemDto> {
        val items = menuItemDao.getAll().filter { it.merchantId in merchantIds }
        if (items.isEmpty()) return emptyList()
        val variantsByItem = menuItemVariantDao.getAll().groupBy { it.itemId }
        val historyByItem = menuItemPriceHistoryDao.getAll().groupBy { it.itemId }
        return items.map { item ->
            MenuItemDto(
                id = item.id,
                merchantId = item.merchantId,
                placeId = item.placeId,
                name = item.name,
                aliases = item.aliases,
                referencePriceCents = item.referencePriceCents,
                variants = variantsByItem[item.id].orEmpty().map { v ->
                    MenuItemVariantDto(
                        id = v.id,
                        name = v.name,
                        referencePriceCents = v.referencePriceCents,
                        sortOrder = v.sortOrder,
                    )
                },
                priceHistory = historyByItem[item.id].orEmpty().map { h ->
                    MenuItemPriceHistoryDto(
                        id = h.id,
                        variantId = h.variantId,
                        priceCents = h.priceCents,
                        recordedAtEpochMillis = h.recordedAtEpochMillis,
                    )
                },
                createdAtEpochMillis = item.createdAtEpochMillis,
                updatedAtEpochMillis = item.updatedAtEpochMillis,
            )
        }
    }

    private suspend fun insertMenuItems(dtos: List<MenuItemDto>, merchantIdResolver: (String) -> String?) {
        for (dto in dtos) {
            val targetMerchantId = merchantIdResolver(dto.merchantId) ?: continue
            if (menuItemDao.getById(dto.id) != null) continue
            menuItemDao.insert(
                MenuItemEntity(
                    id = dto.id,
                    merchantId = targetMerchantId,
                    placeId = dto.placeId,
                    name = dto.name.trim(),
                    aliases = dto.aliases,
                    referencePriceCents = dto.referencePriceCents,
                    createdAtEpochMillis = dto.createdAtEpochMillis,
                    updatedAtEpochMillis = dto.updatedAtEpochMillis,
                ),
            )
            dto.variants.forEach { v ->
                menuItemVariantDao.insert(
                    MenuItemVariantEntity(
                        id = v.id,
                        itemId = dto.id,
                        name = v.name.trim(),
                        referencePriceCents = v.referencePriceCents,
                        sortOrder = v.sortOrder,
                    ),
                )
            }
            dto.priceHistory.forEach { h ->
                menuItemPriceHistoryDao.insert(
                    MenuItemPriceHistoryEntity(
                        id = h.id,
                        itemId = dto.id,
                        variantId = h.variantId,
                        priceCents = h.priceCents,
                        recordedAtEpochMillis = h.recordedAtEpochMillis,
                    ),
                )
            }
        }
    }

    private fun PriceCheckPlanEntity.toDto(): PriceCheckPlanDto = PriceCheckPlanDto(
        id = id,
        name = name,
        triggerMinuteOfDay = triggerMinuteOfDay,
        repeatDays = dayMaskToDays(repeatDayMask).map { it.name },
        groupId = groupId,
        merchantIds = merchantIds,
        silentWhenLogged = silentWhenLogged,
        enabled = enabled,
        couponUrl = couponUrl,
    )

    private fun GroupBuyActivityEntity.toDto(
        providedPointIds: List<String> = emptyList(),
        changes: List<ActivityChangeEventDto> = emptyList(),
        deliveryEvents: List<DeliveryEventDto> = emptyList(),
    ): GroupBuyActivityDto {
        val choice = ActivityChannelChoiceCodec.decode(channelEntryId)
        val custom = (choice as? ActivityChannelChoice.Custom)?.entry
        return GroupBuyActivityDto(
        id = id,
        merchantId = merchantId,
        activityMode = activityMode.name,
        channelEntryId = (choice as? ActivityChannelChoice.Referenced)?.entryId,
        customEntry = custom?.let { ActivityCustomEntryDto(it.platform.name, it.label, it.rawTarget) },
        openAtEpochMillis = openAtEpochMillis,
        cutoffAtEpochMillis = cutoffAtEpochMillis,
        cutoffIsEstimated = cutoffIsEstimated,
        pickupAtEpochMillis = pickupAtEpochMillis,
        deliveryStartEpochMillis = deliveryStartEpochMillis,
        deliveryEndEpochMillis = deliveryEndEpochMillis,
        summary = summary,
        isClosed = isClosed,
        disposition = disposition.name,
        openLeadMinutesOverride = openLeadMinutesOverride,
        cutoffLeadMinutesOverride = cutoffLeadMinutesOverride,
        // 日历事件 id 属于本机系统资源，换机恢复后不复用，交给提醒调度按需重建。
        calendarEventId = null,
        tags = tags,
        pickupPointId = pickupPointId,
        pickupPointRaw = normalizePickupRaw(pickupPointRaw),
        providedPickupPointIds = providedPointIds,
        timeSource = timeSource.name,
        mealDateEpochDay = mealDateEpochDay,
        mealSlot = mealSlot?.name,
        bookingKey = bookingKey,
        bookingState = bookingState.name,
        followed = followed,
        reminderAtEpochMillis = reminderAtEpochMillis,
        actualPickupPointId = actualPickupPointId,
        pickupNote = normalizePickupRaw(pickupNote),
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
        changes = changes,
        deliveryEvents = deliveryEvents,
    )
    }

    /** 备份 DTO 还原为活动变动记录；枚举名非法时按安全回退，不丢记录。 */
    private fun ActivityChangeEventDto.toEntity(activityId: String): ActivityChangeEventEntity =
        ActivityChangeEventEntity(
            id = id,
            activityId = activityId,
            kind = ActivityChangeKind.fromName(kind),
            recordedAtEpochMillis = recordedAtEpochMillis,
            evidenceSource = ChangeEvidenceSource.fromName(evidenceSource),
            detail = detail,
            pointId = pointId,
        )

    /** 活动变动记录实体转备份 DTO。 */
    private fun ActivityChangeEventEntity.toDto(): ActivityChangeEventDto = ActivityChangeEventDto(
        id = id,
        kind = kind.name,
        recordedAtEpochMillis = recordedAtEpochMillis,
        evidenceSource = evidenceSource.name,
        detail = detail,
        pointId = pointId,
    )

    /** 配送记录实体转备份 DTO。 */
    private fun DeliveryEventEntity.toDto(): DeliveryEventDto = DeliveryEventDto(
        id = id,
        stage = stage.name,
        evidenceKind = evidenceKind.name,
        recordedAtEpochMillis = recordedAtEpochMillis,
        pointId = pointId,
        matchedAlias = matchedAlias,
        senderName = senderName,
        detail = detail,
        sourceKey = sourceKey,
    )

    /** 备份 DTO 还原为配送记录；枚举名非法时按安全回退，不丢记录。 */
    private fun DeliveryEventDto.toEntity(activityId: String): DeliveryEventEntity =
        DeliveryEventEntity(
            id = id,
            activityId = activityId,
            stage = com.campuseats.delivery.DeliveryStage.fromRaw(stage),
            evidenceKind = com.campuseats.delivery.DeliveryEvidenceKind.fromRaw(evidenceKind),
            recordedAtEpochMillis = recordedAtEpochMillis,
            pointId = pointId,
            matchedAlias = matchedAlias,
            senderName = senderName,
            detail = detail,
            sourceKey = sourceKey,
        )

    /** 备份 DTO 还原为活动三态编码串：专用态优先，其次引用态；旧备份缺字段按 null。 */
    private fun encodedActivityChannel(dto: GroupBuyActivityDto): String? {
        dto.customEntry?.let { entry ->
            val platform = runCatching { ChannelPlatform.fromRaw(entry.platform) }
                .getOrDefault(ChannelPlatform.CUSTOM_LINK)
            return ActivityChannelChoiceCodec.encode(
                ActivityChannelChoice.Custom(ActivityCustomEntry(platform, entry.label, entry.rawTarget)),
            )
        }
        return dto.channelEntryId?.takeIf { it.isNotBlank() }
    }

    private fun GroupBuyOrderEntity.toDto(): GroupBuyOrderDto = GroupBuyOrderDto(
        received = received,
        id = id,
        activityId = activityId,
        items = items.map { GroupBuyOrderItemDto(it.name, it.quantity, it.unitPriceCents, it.receivedQuantity) },
        totalPaidCents = totalPaidCents,
        totalManuallyOverridden = totalManuallyOverridden,
        shipDateEpochDay = shipDateEpochDay,
        etaStartEpochDay = etaStartEpochDay,
        etaEndEpochDay = etaEndEpochDay,
        etaManuallyOverridden = etaManuallyOverridden,
        courier = courier?.name,
        origin = origin,
        notes = notes,
        pickupPointId = pickupPointId,
        pickupPointRaw = normalizePickupRaw(pickupPointRaw),
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun TakeoutOrderEntity.toDto(): TakeoutOrderDto = TakeoutOrderDto(
        id = id,
        platform = platform,
        platformOrderId = platformOrderId,
        merchantName = merchantName,
        items = items,
        status = status,
        pickupPointRaw = pickupPointRaw,
        acceptedAtEpochMillis = acceptedAtEpochMillis,
        droppedAtEpochMillis = droppedAtEpochMillis,
        pickedUpAtEpochMillis = pickedUpAtEpochMillis,
        cancelledAtEpochMillis = cancelledAtEpochMillis,
        aiAssisted = aiAssisted,
        manual = manual,
        mealDateEpochDay = mealDateEpochDay,
        mealSlot = mealSlot,
        mealConfirmed = mealConfirmed,
        role = role,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun TakeoutOrderDto.toDomain(): TakeoutOrder = TakeoutOrder(
        id = id,
        platform = ChannelPlatform.fromRaw(platform),
        platformOrderId = platformOrderId,
        merchantName = merchantName,
        items = items,
        status = runCatching { TakeoutOrderStatus.valueOf(status) }
            .getOrDefault(TakeoutOrderStatus.PENDING_DELIVERY),
        pickupPointRaw = pickupPointRaw,
        acceptedAtEpochMillis = acceptedAtEpochMillis,
        droppedAtEpochMillis = droppedAtEpochMillis,
        pickedUpAtEpochMillis = pickedUpAtEpochMillis,
        cancelledAtEpochMillis = cancelledAtEpochMillis,
        aiAssisted = aiAssisted,
        manual = manual,
        mealDateEpochDay = mealDateEpochDay,
        mealSlot = MealSlot.fromRaw(mealSlot),
        mealConfirmed = mealConfirmed,
        role = TakeoutOrderRole.fromRaw(role),
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun TakeoutOrderDto.toEntity(): TakeoutOrderEntity = toDomain().toEntity()

    private suspend fun persistProfile(dto: TasteProfileDto?) {
        val repository = profiles ?: return
        dto ?: return
        repository.persistRestored(dto.toDomain())
    }

    private fun PantryItemEntity.toDto(): PantryItemDto = PantryItemDto(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        quantity = quantity,
        unit = unit,
        storageType = storageType.name,
        producedOnEpochDay = producedOnEpochDay,
        expiresOnEpochDay = expiresOnEpochDay,
        reminderDaysBefore = reminderDaysBefore,
        referencePriceCents = referencePriceCents,
        purchasedQuantity = purchasedQuantity,
        initialStockQuantity = initialStockQuantity,
        consumedQuantity = consumedQuantity,
        allocatedPaidCents = allocatedPaidCents,
        sourceOrderId = sourceOrderId,
        recognizedSpec = recognizedSpec,
        sourceScreenshotHash = sourceScreenshotHash,
        note = note,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = depletedAtEpochMillis,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
        lastAdjustReason = lastAdjustReason,
    )

    private fun TrackedItemEntity.toDto(): TrackedItemDto = TrackedItemDto(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        tag = tag.name,
        targetPriceNote = targetPriceNote,
        linkedOrderId = linkedOrderId,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun PantryItemDto.toEntity(): PantryItemEntity = PantryItemEntity(
        id = id,
        merchantId = merchantId,
        itemName = itemName,
        quantity = quantity,
        unit = unit,
        storageType = PantryStorageType.fromRaw(storageType),
        producedOnEpochDay = producedOnEpochDay,
        expiresOnEpochDay = expiresOnEpochDay,
        reminderDaysBefore = reminderDaysBefore,
        referencePriceCents = referencePriceCents,
        purchasedQuantity = purchasedQuantity,
        initialStockQuantity = initialStockQuantity,
        consumedQuantity = consumedQuantity ?: initialStockQuantity
            ?.takeIf { quantity >= 0 && it > quantity }?.let { it.toLong() - quantity } ?: 0L,
        allocatedPaidCents = allocatedPaidCents,
        sourceOrderId = sourceOrderId,
        recognizedSpec = recognizedSpec,
        sourceScreenshotHash = sourceScreenshotHash,
        note = note,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = depletedAtEpochMillis,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
        lastAdjustReason = lastAdjustReason,
    )

    private fun PantryConsumeSnapshotEntity.toDto(): PantryConsumeSnapshotDto = PantryConsumeSnapshotDto(
        groupId = groupId,
        pantryGroupKey = pantryGroupKey,
        itemId = itemId,
        previousQuantity = previousQuantity,
        previousDepletedAtEpochMillis = previousDepletedAtEpochMillis,
        previousConsumedQuantity = previousConsumedQuantity,
        reason = reason,
        createdAtEpochMillis = createdAtEpochMillis,
    )

    private fun PantryConsumeSnapshotDto.toEntity(): PantryConsumeSnapshotEntity = PantryConsumeSnapshotEntity(
        groupId = groupId,
        pantryGroupKey = pantryGroupKey,
        itemId = itemId,
        previousQuantity = previousQuantity,
        previousDepletedAtEpochMillis = previousDepletedAtEpochMillis,
        previousConsumedQuantity = previousConsumedQuantity,
        reason = reason,
        createdAtEpochMillis = createdAtEpochMillis,
    )

    private fun PickupPointEntity.toDto(): PickupPointDto = PickupPointDto(
        id = id,
        name = name,
        aliases = aliases,
        sortOrder = sortOrder,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun PickupPointDto.toEntity(): PickupPointEntity = PickupPointEntity(
        id = id,
        name = name.trim(),
        aliases = aliases,
        sortOrder = sortOrder,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun WatchSourceEntity.toDto(pointIds: List<String>): WatchSourceDto = WatchSourceDto(
        id = id,
        merchantId = merchantId,
        sourceName = sourceName,
        sourceType = sourceType.name,
        enabled = enabled,
        keywordList = keywordList,
        ignoredKeywords = ignoredKeywords,
        signalCreatesActivity = signalCreatesActivity,
        triggerMode = triggerMode.name,
        triggerAtAll = triggerAtAll,
        triggerSenders = triggerSenders,
        triggerAttachments = triggerAttachments,
        triggerKeywords = triggerKeywords,
        parseMode = parseMode.persistedName(),
        supportedPickupPointIds = pointIds,
        lastPickupPointId = lastPickupPointId,
        deliveryMessageMode = deliveryMessageMode.name,
        deliveryCourier = deliveryCourier,
        createdAtEpochMillis = createdAtEpochMillis,
    )

    private fun WatchSourceDto.toEntity(): WatchSourceEntity {
        val parsedTriggerMode = runCatching { TriggerMode.valueOf(triggerMode) }.getOrDefault(TriggerMode.CONDITIONAL)
        // #236：旧备份开启了「信号即开团」开关时，平滑迁移为「收到即触发」且不回退自动成场行为。
        val effectiveTriggerMode = if (signalCreatesActivity) TriggerMode.ANY_NOTIFICATION else parsedTriggerMode
        val normalizedKeywords = keywordList.normalized()
        val cleanedTriggerKw = triggerKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val unifiedOpen = if (normalizedKeywords.followsGlobal == null) {
            normalizedKeywords.open.ifEmpty { cleanedTriggerKw }
        } else normalizedKeywords.open
        return WatchSourceEntity(
            id = id,
            merchantId = merchantId,
            sourceName = sourceName.trim(),
            sourceType = runCatching { WatchSourceType.valueOf(sourceType) }.getOrDefault(WatchSourceType.GROUP_CHAT),
            enabled = enabled,
            ignoredKeywords = ignoredKeywords,
            keywordList = normalizedKeywords.copy(open = unifiedOpen),
            signalCreatesActivity = false,
            triggerMode = effectiveTriggerMode,
            triggerAtAll = triggerAtAll,
            triggerSenders = triggerSenders.map { it.trim() }.filter { it.isNotEmpty() },
            triggerAttachments = triggerAttachments.mapNotNull { kindName ->
                runCatching { TriggerAttachmentKind.valueOf(kindName) }.getOrNull()
            }.map { it.name }.distinct(),
            triggerKeywords = unifiedOpen,
            parseMode = ParseMode.fromPersisted(parseMode),
            lastPickupPointId = lastPickupPointId,
            deliveryMessageMode = com.campuseats.delivery.DeliveryMessageMode.fromRaw(deliveryMessageMode),
            deliveryCourier = deliveryCourier?.trim()?.takeIf { it.isNotBlank() },
            createdAtEpochMillis = createdAtEpochMillis,
        )
    }

    private fun TrackedItemDto.toEntity(targetMerchantId: String): TrackedItemEntity = TrackedItemEntity(
        id = id,
        merchantId = targetMerchantId,
        itemName = itemName,
        tag = TrackedItemTag.fromRaw(tag),
        targetPriceNote = targetPriceNote,
        linkedOrderId = linkedOrderId,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun TasteProfile.toBackupDto(): TasteProfileDto = TasteProfileDto(
        userLocked = userLocked,
        aiInferred = aiInferred,
        suppressedTags = suppressedTags,
    )

    private fun TasteProfileDto.toDomain(): TasteProfile = TasteProfile(
        userLocked = userLocked,
        aiInferred = aiInferred,
        suppressedTags = suppressedTags,
    )

    private fun CatalogImport.toDto(): CatalogImportDto = CatalogImportDto(
        workId = workId,
        entryId = entryId,
        merchantId = merchantId,
        contentVersion = contentVersion,
        school = school,
        campus = campus,
        name = name,
        author = author,
        snapshot = snapshot,
    )

    private fun CatalogImportDto.toEntity(targetMerchantId: String): CatalogImport = CatalogImport(
        workId = workId,
        entryId = entryId,
        merchantId = targetMerchantId,
        contentVersion = contentVersion,
        school = school,
        campus = campus,
        name = name,
        author = author,
        snapshot = snapshot,
    )

    private fun MerchantSuspectedRuleEntity.toDto(): MerchantSuspectedRuleDto =
        MerchantSuspectedRuleDto(
            id = id,
            merchantId = merchantId,
            category = category,
            text = text,
            status = status,
            watermarkEpochMillis = watermarkEpochMillis,
            createdAtEpochMillis = createdAtEpochMillis,
            updatedAtEpochMillis = updatedAtEpochMillis,
        )

    private fun MerchantSuspectedRuleDto.toEntity(targetMerchantId: String): MerchantSuspectedRuleEntity =
        MerchantSuspectedRuleEntity(
            id = id,
            merchantId = targetMerchantId,
            category = category,
            text = text,
            status = status,
            watermarkEpochMillis = watermarkEpochMillis,
            createdAtEpochMillis = createdAtEpochMillis,
            updatedAtEpochMillis = updatedAtEpochMillis,
        )
}

/** 备份 DTO 商品行 → 领域商品行；旧版备份缺实收量时按 0 恢复。 */
internal fun decodeOrderDtoItems(dto: GroupBuyOrderDto): List<GroupBuyOrderItem> =
    dto.items.map { GroupBuyOrderItem(it.name, it.quantity, it.unitPriceCents, it.receivedQuantity) }
