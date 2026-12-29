package com.campuseats.storage

import com.campuseats.campus.matchesGroup

import androidx.room.withTransaction
import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.ChannelEntryEntity
import com.campuseats.storage.db.CustomGroupEntity
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.MerchantGroupCrossRef
import com.campuseats.storage.db.MerchantPickupPointEntity
import com.campuseats.storage.db.PlaceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

/** 草稿规则优先；为空时退回旧午 / 晚窗口兼容转换。 */
private fun MerchantDraft.draftBookingRules(): List<BookingWindowRule> =
    bookingWindowRules.ifEmpty { legacyRules(lunchBookingWindow, dinnerBookingWindow) }

/** 批量分组操作：加入分组或移出分组。 */
enum class GroupAssignMode { ATTACH, DETACH }

class MerchantRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) {
    private val merchantDao = database.merchantDao()
    private val groupDao = database.customGroupDao()
    private val merchantPickupPointDao = database.merchantPickupPointDao()

    private fun MerchantProfile.withDefaultPickupPointIds(pointIds: List<String>): MerchantProfile =
        copy(merchant = merchant.copy(defaultPickupPointIds = pointIds))

    /**
     * 存在即更新、否则插入：商家是渠道入口 / 发团来源 / 开团活动 / 跟团订单等子表的
     * 级联父表，不能用 REPLACE 先删父行，否则会级联清空这些子表。
     */
    suspend fun upsertMerchantEntity(entity: MerchantEntity) {
        if (merchantDao.merchantExists(entity.id)) {
            merchantDao.updateMerchant(entity)
        } else {
            merchantDao.insertMerchant(entity)
        }
    }

    /** 与商家在同一事务内写入。只复用指定 ID，不按店名抢占另一家店的位置。 */
    private suspend fun bindStorefront(shop: MerchantEntity, previous: MerchantEntity?): MerchantEntity {
        require(shop.supplyMode == SupplyMode.ON_SITE)
        val kind = when (shop.venueKind) {
            OnSiteKind.RESTAURANT -> PlaceKind.RESTAURANT
            OnSiteKind.DRINK_SHOP -> PlaceKind.DRINK_SHOP
            else -> error("请选择餐厅或饮品店")
        }
        val dao = database.placeDao()
        val now = clock.nowEpochMillis()
        require(previous?.placeId == null || shop.placeId == previous.placeId) { "请先解除原地点关联" }
        val place = shop.placeId?.let { id ->
            val old = requireNotNull(dao.getById(id)) { "该地点已删除" }
            require(old.kind == kind && (old.merchantId == null || old.merchantId == shop.id)) {
                "该地点已变更，请重新选择"
            }
            old.copy(
                name = if (previous?.placeId == id && previous.name == old.name) shop.name else old.name,
                merchantId = shop.id, updatedAtEpochMillis = now,
            ).also { dao.update(it) }
        } ?: PlaceEntity(
            id = UUID.randomUUID().toString(), name = shop.name, kind = kind,
            school = shop.school, campus = shop.campus, floor = shop.floor,
            parentCanteenId = null, merchantId = shop.id,
            createdAtEpochMillis = now, updatedAtEpochMillis = now,
        ).also { dao.insert(it) }
        return shop.copy(placeId = place.id)
    }

    /**
     * 一次调用完成「建 / 挂档口场所 + 商家 placeId 指向该档口 + 档口 merchantId 指向商家」。
     * 复用已有档口时旧挂靠商家解绑；搬迁时旧档口保留但 merchantId 置空，旧用餐记录快照不变。
     * 不只凭「食堂 + 楼层」自动认定同一铺位：同层多档口由用户显式选择已有档口或新建。
     * 返回挂靠后的场所 ID。
     */
    private suspend fun bindMerchantToPlace(
        merchantId: String,
        proposal: MerchantPlaceProposal,
        merchantName: String,
        previousPlaceId: String?,
    ): String {
        val placeDao = database.placeDao()
        val now = clock.nowEpochMillis()
        val canteenId = proposal.canteenPlaceId.trim()
        val requestedStallName = proposal.stallName?.trim()?.takeIf { it.isNotEmpty() }
        val explicitExisting = proposal.existingPlaceId?.trim()?.takeIf { it.isNotBlank() }
            ?.let { placeDao.getById(it) }
        // 用户已在食堂页先建了同名空闲档口时，商家挂靠直接复用，避免“添加一次”生成重复档口。
        val matchedExisting = if (explicitExisting == null && requestedStallName != null) {
            placeDao.getAll().firstOrNull { place ->
                place.parentCanteenId == canteenId &&
                    place.kind == PlaceKind.STALL &&
                    place.name.trim() == requestedStallName &&
                    (place.merchantId == null || place.merchantId == merchantId)
            }
        } else {
            null
        }
        val existing = explicitExisting ?: matchedExisting

        val target = if (existing != null) {
            existing.merchantId?.let { oldMerchantId ->
                if (oldMerchantId != merchantId) {
                    merchantDao.getMerchantWithRelations(oldMerchantId)?.let { old ->
                        merchantDao.updateMerchant(old.merchant.copy(placeId = null, updatedAtEpochMillis = now))
                    }
                }
            }
            val updated = existing.copy(
                name = proposal.stallName?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name,
                floor = proposal.floor?.trim()?.takeIf { it.isNotEmpty() } ?: existing.floor,
                stallNumber = proposal.stallNumber?.trim()?.takeIf { it.isNotEmpty() } ?: existing.stallNumber,
                locationNote = proposal.locationNote?.trim()?.takeIf { it.isNotEmpty() } ?: existing.locationNote,
                aliases = proposal.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    .ifEmpty { existing.aliases },
                merchantId = merchantId,
                updatedAtEpochMillis = now,
            )
            placeDao.update(updated)
            updated
        } else {
            val canteen = requireNotNull(placeDao.getById(canteenId)) { "所属食堂不存在" }
            require(canteen.kind == PlaceKind.CANTEEN) { "档口只能隶属于食堂" }
            val entity = PlaceEntity(
                id = UUID.randomUUID().toString(),
                name = requestedStallName ?: merchantName.trim(),
                kind = PlaceKind.STALL,
                school = canteen.school,
                campus = canteen.campus,
                floor = proposal.floor?.trim()?.takeIf { it.isNotEmpty() },
                parentCanteenId = canteen.id,
                merchantId = merchantId,
                stallNumber = proposal.stallNumber?.trim()?.takeIf { it.isNotEmpty() },
                locationNote = proposal.locationNote?.trim()?.takeIf { it.isNotEmpty() },
                aliases = proposal.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            )
            placeDao.insert(entity)
            entity
        }

        // 搬迁：旧档口保留，仅解绑 merchantId；旧用餐记录的 placeId / stall 快照不动。
        if (previousPlaceId != null && previousPlaceId != target.id) {
            placeDao.getById(previousPlaceId)?.let { old ->
                if (old.merchantId == merchantId) {
                    placeDao.update(old.copy(merchantId = null, updatedAtEpochMillis = now))
                }
            }
        }
        return target.id
    }

    fun observeMerchant(merchantId: String): Flow<MerchantProfile?> {
        return combine(
            merchantDao.observeMerchantById(merchantId),
            merchantPickupPointDao.observeAll(),
        ) { profile, allDefaults ->
            profile?.let {
                val defaultIds = allDefaults
                    .filter { row -> row.merchantId == merchantId }
                    .map { row -> row.pickupPointId }
                it.toDomain().withDefaultPickupPointIds(defaultIds)
            }
        }
    }

    /** 快照直读：需要当前一份商家资料时用，不订阅后续变更；返回 null 表示未收录。 */
    suspend fun getMerchant(merchantId: String): MerchantProfile? =
        merchantDao.getMerchantWithRelations(merchantId)?.let { profile ->
            val defaultIds = merchantPickupPointDao.listPointIdsForMerchant(merchantId)
            profile.toDomain().withDefaultPickupPointIds(defaultIds)
        }

    fun observeMerchants(filter: MerchantFilter = MerchantFilter()): Flow<List<MerchantProfile>> {
        return observeAllMerchants().map { profiles ->
            profiles.filter { profile -> matchesFilter(profile, filter) }
        }
    }

    /**
     * 未做筛选的全部在册商家（**含已归档，排除已删除**）。
     *
     * 给「筛选控件与列表由同一份 filter 快照推导」的 UI 用：先取全量，再在 UI 侧用
     * [filterMerchants] 同步套用当前筛选。
     */
    fun observeAllMerchants(): Flow<List<MerchantProfile>> {
        return combine(
            merchantDao.observeAllActiveMerchants(),
            merchantPickupPointDao.observeAll(),
        ) { rows, allDefaults ->
            val defaultsByMerchant = allDefaults.groupBy { it.merchantId }
            rows.map { row ->
                val defaultIds = defaultsByMerchant[row.merchant.id].orEmpty().map { it.pickupPointId }
                row.toDomain().withDefaultPickupPointIds(defaultIds)
            }
        }
    }

    /**
     * 把当前筛选同步应用到已加载的列表。
     *
     * 与 [observeMerchants] 共用同一套 [matchesFilter] 判定，供 UI 在同一帧内由
     * 「已加载商家 + 当前筛选」推导可见列表：筛选控件与列表内容永远来自同一个 filter 快照，
     * 不会再出现 Chip 已选中、列表仍是上一次筛选结果的竞态（#165 / #178）。
     */
    fun filterMerchants(
        profiles: List<MerchantProfile>,
        filter: MerchantFilter,
    ): List<MerchantProfile> = profiles.filter { matchesFilter(it, filter) }

    /**
     * 商家检索：在 [filterMerchants] 的非查询筛选之上，按名称 / 别名 / 分组 / 主营 / 历史商品 /
     * 绑定群名 / 备注匹配检索词，并为每条结果给出命中原因（[MerchantSearchHit.reasons]）。
     * 备注与历史商品为本机私有数据，仅用于本地查找，不导出、不外发。
     */
    fun searchMerchants(
        profiles: List<MerchantProfile>,
        filter: MerchantFilter,
        context: MerchantSearchContext = MerchantSearchContext(),
    ): List<MerchantSearchHit> = MerchantMatcher.search(profiles, filter, context)

    /**
     * 历史回看用的商家名称索引：包含已归档商家（历史开团活动 / 跟团订单 / 用餐记录 /
     * 囤货条目仍需按原商家展示），但排除已删除商家。业务候选池请继续用 [observeMerchants]
     * 的默认筛选，不要把这个索引当成可选商家来源。
     */
    fun observeMerchantNameIndex(): Flow<Map<String, String>> {
        return merchantDao.observeAllActiveMerchants().map { rows ->
            rows.associate { it.merchant.id to it.merchant.name }
        }
    }

    fun observeGroups(): Flow<List<CustomGroup>> {
        return groupDao.observeAllGroups().map { list -> list.map { it.toDomain() } }
    }

    suspend fun createGroup(name: String): CustomGroup {
        val cleaned = name.trim()
        require(cleaned.isNotEmpty()) { "分组名称不能为空" }
        require(groupDao.getByName(cleaned) == null) { "已存在同名分组：$cleaned" }

        val entity = CustomGroupEntity(
            id = UUID.randomUUID().toString(),
            name = cleaned,
            sortOrder = groupDao.maxSortOrder() + 1,
            createdAtEpochMillis = clock.nowEpochMillis(),
        )
        groupDao.insertGroup(entity)
        return entity.toDomain()
    }

    suspend fun renameGroup(groupId: String, newName: String): CustomGroup {
        val cleaned = newName.trim()
        require(cleaned.isNotEmpty()) { "分组名称不能为空" }
        val existing = requireNotNull(groupDao.getById(groupId)) { "分组不存在" }
        val conflict = groupDao.getByName(cleaned)
        require(conflict == null || conflict.id == groupId) { "已存在同名分组：$cleaned" }

        val updated = existing.copy(name = cleaned)
        groupDao.updateGroup(updated)
        return updated.toDomain()
    }

    suspend fun deleteGroup(groupId: String) {
        groupDao.deleteGroup(groupId)
    }

    suspend fun updateMerchant(draft: MerchantDraft): MerchantProfile {
        val merchantId = requireNotNull(draft.id?.takeIf { it.isNotBlank() }) { "更新商家需要提供 ID" }
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }

        val cleanedName = draft.name.trim()
        require(cleanedName.isNotEmpty()) { "商家名称不能为空" }

        val validChannels = normalizeChannels(draft.channels)

        val now = clock.nowEpochMillis()
        val cleanedAliases = normalizeAliases(draft.aliases)
        val cleanedNoteUrl = draft.noteUrl?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedNotes = draft.notes?.trim()?.takeIf { it.isNotEmpty() }
        // 菜单：草稿为 null 时沿用既有值（捕获链路只改其他字段时不清空）；空串清空。
        val cleanedMenuText = if (draft.menuText == null) {
            existing.merchant.menuText
        } else {
            draft.menuText.trim().takeIf { it.isNotEmpty() }
        }
        // 本人评价 / 可分享介绍：草稿为 null 时沿用既有值（捕获链路只改其他字段时不清空）；空串清空。
        val cleanedPersonalReview = if (draft.personalReview == null) {
            existing.merchant.personalReview
        } else {
            draft.personalReview.trim().takeIf { it.isNotEmpty() }
        }
        val cleanedPublicIntro = if (draft.publicIntro == null) {
            existing.merchant.publicIntro
        } else {
            draft.publicIntro.trim().takeIf { it.isNotEmpty() }
        }
        // 发团规律说明：草稿为 null 时沿用既有值（捕获链路只改其他字段时不清空）；空串清空。
        val cleanedRuleNote = draft.ruleNote?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing.merchant.ruleNote
        // 位置字段：草稿为 null 沿用既有值；空串 / 纯空白清空。
        val cleanedSchool = if (draft.school == null) existing.merchant.school
            else draft.school.trim().takeIf { it.isNotEmpty() }
        val cleanedCampus = if (draft.campus == null) existing.merchant.campus
            else draft.campus.trim().takeIf { it.isNotEmpty() }
        val cleanedPlaceId = if (draft.placeId == null) existing.merchant.placeId
            else draft.placeId.trim().takeIf { it.isNotEmpty() }
        val cleanedCanteen = if (draft.canteen == null) existing.merchant.canteen
            else draft.canteen.trim().takeIf { it.isNotEmpty() }
        val cleanedFloor = if (draft.floor == null) existing.merchant.floor
            else draft.floor.trim().takeIf { it.isNotEmpty() }
        val cleanedStall = if (draft.stall == null) existing.merchant.stall
            else draft.stall.trim().takeIf { it.isNotEmpty() }

        val incomingRules = draft.draftBookingRules()
        val existingRules = existing.toDomain().merchant.bookingWindowRules
        // 草稿按餐段替换：未覆盖餐段的既有规则保留；草稿整体为空时原样保留。
        val mergedRules = if (incomingRules.isEmpty()) {
            existingRules
        } else {
            val incomingSlots = incomingRules.map { it.slot }.toSet()
            existingRules.filterNot { it.slot in incomingSlots } + incomingRules
        }
        // 线上规律：草稿为 null 时沿用既有值（捕获链路只改其他字段时不清空）；空规则即清空。
        val onlineRule = draft.onlineScheduleRule ?: existing.merchant.onlineSchedule
        val updatedEntity = existing.merchant.copy(
            onlineSchedule = onlineRule,
            name = cleanedName,
            aliases = cleanedAliases,
            supplyMode = draft.supplyMode,
            venueKind = draft.venueKind ?: existing.merchant.venueKind,
            stance = draft.stance,
            schedule = draft.schedule ?: existing.merchant.schedule,
            noteUrl = cleanedNoteUrl,
            notes = cleanedNotes,
            personalReview = cleanedPersonalReview,
            publicIntro = cleanedPublicIntro,
            menuText = cleanedMenuText,
            ruleNote = cleanedRuleNote,
            school = cleanedSchool,
            campus = cleanedCampus,
            placeId = cleanedPlaceId,
            canteen = cleanedCanteen,
            floor = cleanedFloor,
            stall = cleanedStall,
            lunchBookingWindow = BookingWindowRulesEnvelope(mergedRules),
            dinnerBookingWindow = null,
            updatedAtEpochMillis = now,
        )

        val channelEntities = validChannels.mapIndexed { index, ch ->
            ChannelEntryEntity(
                id = ch.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                merchantId = merchantId,
                platform = ch.platform,
                label = ch.label.trim().ifEmpty { ch.platform.displayName },
                rawTarget = ch.rawTarget.trim(),
                isPreferred = ch.isPreferred,
                createdAtEpochMillis = now + index,
            )
        }

        database.withTransaction {
            val linked = if (draft.linkStorefront) {
                require(draft.placeProposal == null)
                bindStorefront(updatedEntity, existing.merchant)
            } else updatedEntity
            merchantDao.updateMerchant(linked)
            merchantDao.deleteChannelsForMerchant(merchantId)
            merchantDao.insertChannels(channelEntities)
            merchantDao.deleteGroupCrossRefsForMerchant(merchantId)
            if (draft.groupIds.isNotEmpty()) {
                merchantDao.insertGroupCrossRefs(
                    draft.groupIds.map { groupId -> MerchantGroupCrossRef(merchantId, groupId) }
                )
            }
            draft.placeProposal?.let { proposal ->
                val targetPlaceId = bindMerchantToPlace(merchantId, proposal, cleanedName, existing.merchant.placeId)
                merchantDao.updateMerchant(updatedEntity.copy(placeId = targetPlaceId, updatedAtEpochMillis = now))
            }
        }

        return requireNotNull(getMerchant(merchantId))
    }

    /** 独立更新商家「发团规律说明」（锁定规则，供 AI 托管、AI 识图与智能配置参考）；传空白清空。 */
    suspend fun updateRuleNote(merchantId: String, ruleNote: String?): MerchantProfile? {
        val existing = merchantDao.getMerchantWithRelations(merchantId)?.merchant ?: return null
        val cleaned = ruleNote?.trim()?.takeIf { it.isNotEmpty() }
        merchantDao.updateMerchant(
            existing.copy(
                ruleNote = cleaned,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
        return getMerchant(merchantId)
    }

    /**
     * 整体替换商家默认常用取餐点（去重并保留顺序）；
     * 删除旧关联与写入新关联在同一事务内完成，不影响商家其他锁定规则或子表。
     */
    suspend fun replaceDefaultPickupPointIds(merchantId: String, pointIds: List<String>) {
        require(merchantDao.merchantExists(merchantId)) { "商家不存在" }
        val cleaned = pointIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        database.withTransaction {
            merchantPickupPointDao.deleteForMerchant(merchantId)
            if (cleaned.isNotEmpty()) {
                merchantPickupPointDao.insertAll(
                    cleaned.mapIndexed { index, pointId ->
                        MerchantPickupPointEntity(
                            merchantId = merchantId,
                            pickupPointId = pointId,
                            sortOrder = index,
                        )
                    },
                )
            }
        }
    }

    suspend fun updateStance(merchantId: String, stance: MerchantStance) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        merchantDao.updateMerchant(
            existing.merchant.copy(
                stance = stance,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
        )
    }

    /**
     * 「今天出摊了」：把临时出摊商家的在场标记写入今天的 epochDay；纯函数按天比较，
     * 次日标记日早于今天即自动失效，无需清理任务。常驻商家调用本方法不改变在场结果。
     */
    suspend fun markOpenToday(merchantId: String) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        val todayEpochDay = clock.today().toEpochDay().toInt()
        merchantDao.updateMerchant(
            existing.merchant.copy(
                openOnEpochDay = todayEpochDay,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
        )
    }

    suspend fun setArchived(merchantId: String, archived: Boolean) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        merchantDao.updateMerchant(
            existing.merchant.copy(
                isArchived = archived,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
        )
    }

    /**
     * 批量修改印象。整批在同一 Room 事务内提交；不存在的 id 被跳过。返回实际受影响的商家 id。
     * 调用方在取消时不应触发本方法，保证未确认的选择不写入。
     */
    suspend fun batchSetStance(ids: Collection<String>, stance: MerchantStance): List<String> =
        database.withTransaction {
            val now = clock.nowEpochMillis()
            val existing = merchantDao.getAllMerchants().associateBy { it.id }
            ids.distinct().filter { it in existing }.map { id ->
                val row = existing.getValue(id)
                merchantDao.updateMerchant(
                    row.copy(stance = stance, updatedAtEpochMillis = now)
                )
                id
            }
        }

    /**
     * 批量归档 / 恢复归档。整批事务提交；不存在的 id 被跳过。返回实际受影响的商家 id。
     */
    suspend fun batchSetArchived(ids: Collection<String>, archived: Boolean): List<String> =
        database.withTransaction {
            val now = clock.nowEpochMillis()
            val existing = merchantDao.getAllMerchants().associateBy { it.id }
            ids.distinct().filter { it in existing }.map { id ->
                val row = existing.getValue(id)
                merchantDao.updateMerchant(
                    row.copy(isArchived = archived, updatedAtEpochMillis = now)
                )
                id
            }
        }

    /**
     * 批量加入或移出某自定义分组。整批事务提交；不存在的商家 id 或分组被跳过。
     * 返回实际受影响的商家 id。
     */
    suspend fun batchAssignGroup(
        ids: Collection<String>,
        groupId: String,
        mode: GroupAssignMode,
    ): List<String> = database.withTransaction {
        require(groupDao.getById(groupId) != null) { "分组不存在" }
        val existing = merchantDao.getAllMerchants().associateBy { it.id }
        val affected = ids.distinct().filter { it in existing }
        when (mode) {
            GroupAssignMode.ATTACH -> merchantDao.insertGroupCrossRefs(
                affected.map { MerchantGroupCrossRef(merchantId = it, groupId = groupId) }
            )
            GroupAssignMode.DETACH -> affected.forEach { merchantId ->
                merchantDao.deleteGroupCrossRef(merchantId, groupId)
            }
        }
        affected
    }

    /**
     * 单独配置或清空某一餐段的常用预订窗口。[window] 未配置（空窗口）即清空该餐段规则；
     * 不动其他餐段规则与商家名称、别名、渠道等字段。
     */
    suspend fun updateCutoffRule(
        activity: GroupBuyActivity,
        minute: Int,
        groups: GroupBuyRepository,
    ) = database.withTransaction {
        require(minute in 0..1439)
        val day = java.time.LocalDate.ofEpochDay(requireNotNull(activity.mealDateEpochDay))
        val slot = requireNotNull(activity.mealSlot)
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(activity.merchantId))
        val rules = existing.toDomain().merchant.bookingWindowRules
        val original = rules.firstOrNull { it.slot == slot && it.appliesOn(day) }
        val rule = (original ?: BookingWindowRule(java.util.UUID.randomUUID().toString(), slot))
            .copy(cutoffMinuteOfDay = minute)
        rule.validatePickupAfterCutoff()?.let { error(it) }
        val updated = if (original == null) rules + rule else rules.map { if (it.id == rule.id) rule else it }
        updateBookingWindowRules(activity.merchantId, updated)
        groups.recalculateInferredCutoffs(activity.merchantId, rule, updated)
    }

    suspend fun updateBookingWindow(
        merchantId: String,
        slot: CampusMealSlot,
        window: MealBookingWindow,
    ) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        val existingRules = existing.toDomain().merchant.bookingWindowRules
        val nextRules = if (window.isConfigured) {
            existingRules.filterNot { it.slot == slot } +
                window.toRule(slot, UUID.randomUUID().toString())
        } else {
            existingRules.filterNot { it.slot == slot }
        }
        val updated = existing.merchant.copy(
            lunchBookingWindow = BookingWindowRulesEnvelope(nextRules),
            dinnerBookingWindow = null,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        merchantDao.updateMerchant(updated)
    }

    /** 整组替换常用预订窗口规则；规则由编辑表单增 / 改 / 删后整体回写。 */
    suspend fun updateBookingWindowRules(merchantId: String, rules: List<BookingWindowRule>) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        val updated = existing.merchant.copy(
            lunchBookingWindow = BookingWindowRulesEnvelope(rules),
            dinnerBookingWindow = null,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        merchantDao.updateMerchant(updated)
    }

    /**
     * 单独配置或清空线上团购长期发团规律。[rule] 为不定期 / 未配置即清空预计场次来源；
     * 不动校园预订窗口、渠道、印象等其他字段。本场临时改期 / 取消只落在活动记录上，不回写规律。
     */
    suspend fun updateOnlineScheduleRule(merchantId: String, rule: OnlineScheduleRule) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        val updated = existing.merchant.copy(
            onlineSchedule = rule,
            updatedAtEpochMillis = clock.nowEpochMillis(),
        )
        merchantDao.updateMerchant(updated)
    }

    suspend fun softDeleteMerchant(merchantId: String) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        val now = clock.nowEpochMillis()
        merchantDao.updateMerchant(
            existing.merchant.copy(
                deletedAtEpochMillis = now,
                updatedAtEpochMillis = now,
            )
        )
    }

    /**
     * 批量软删除商家（常用于清理本地 OCR 误导入的脏数据）。
     * 在单事务内逐一标记 `deletedAtEpochMillis`，返回实际被删除的商家 ID 列表供撤销恢复。
     */
    suspend fun softDeleteMerchants(merchantIds: Collection<String>): List<String> {
        val distinctIds = merchantIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isEmpty()) return emptyList()
        val now = clock.nowEpochMillis()
        val deleted = mutableListOf<String>()
        database.withTransaction {
            distinctIds.forEach { merchantId ->
                val existing = merchantDao.getMerchantWithRelations(merchantId)?.merchant ?: return@forEach
                if (existing.deletedAtEpochMillis == null) {
                    merchantDao.updateMerchant(
                        existing.copy(
                            deletedAtEpochMillis = now,
                            updatedAtEpochMillis = now,
                        )
                    )
                    deleted += merchantId
                }
            }
        }
        return deleted
    }

    suspend fun restoreMerchant(merchantId: String) {
        val existing = requireNotNull(merchantDao.getMerchantWithRelations(merchantId)) { "商家不存在" }
        merchantDao.updateMerchant(
            existing.merchant.copy(
                deletedAtEpochMillis = null,
                updatedAtEpochMillis = clock.nowEpochMillis(),
            )
        )
    }

    /** 批量恢复软删除商家，用于批量删除后的「撤销」操作。 */
    suspend fun restoreMerchants(merchantIds: Collection<String>) {
        val distinctIds = merchantIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isEmpty()) return
        val now = clock.nowEpochMillis()
        database.withTransaction {
            distinctIds.forEach { merchantId ->
                val existing = merchantDao.getMerchantWithRelations(merchantId)?.merchant ?: return@forEach
                if (existing.deletedAtEpochMillis != null) {
                    merchantDao.updateMerchant(
                        existing.copy(
                            deletedAtEpochMillis = null,
                            updatedAtEpochMillis = now,
                        )
                    )
                }
            }
        }
    }

    suspend fun permanentlyDeleteMerchant(merchantId: String) {
        merchantDao.hardDeleteMerchant(merchantId)
    }

    suspend fun createMerchant(draft: MerchantDraft): MerchantProfile {
        val cleanedName = draft.name.trim()
        require(cleanedName.isNotEmpty()) { "商家名称不能为空" }

        val validChannels = normalizeChannels(draft.channels)

        val now = clock.nowEpochMillis()
        val merchantId = draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val cleanedAliases = normalizeAliases(draft.aliases)
        val cleanedNoteUrl = draft.noteUrl?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedNotes = draft.notes?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedMenuText = draft.menuText?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedRuleNote = draft.ruleNote?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedPersonalReview = draft.personalReview?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedPublicIntro = draft.publicIntro?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedSchool = draft.school?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedCampus = draft.campus?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedPlaceId = draft.placeId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedCanteen = draft.canteen?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedFloor = draft.floor?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedStall = draft.stall?.trim()?.takeIf { it.isNotEmpty() }

        val merchantEntity = MerchantEntity(
            id = merchantId,
            name = cleanedName,
            aliases = cleanedAliases,
            supplyMode = draft.supplyMode,
            venueKind = draft.venueKind ?: OnSiteKind.GENERIC,
            stance = draft.stance,
            noteUrl = cleanedNoteUrl,
            notes = cleanedNotes,
            personalReview = cleanedPersonalReview,
            publicIntro = cleanedPublicIntro,
            menuText = cleanedMenuText,
            ruleNote = cleanedRuleNote,
            school = cleanedSchool,
            campus = cleanedCampus,
            placeId = cleanedPlaceId,
            canteen = cleanedCanteen,
            floor = cleanedFloor,
            stall = cleanedStall,
            lunchBookingWindow = BookingWindowRulesEnvelope(draft.draftBookingRules()),
            dinnerBookingWindow = null,
            onlineSchedule = draft.onlineScheduleRule,
            schedule = draft.schedule ?: MerchantSchedule.PERMANENT,
            openOnEpochDay = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )

        val channelEntities = validChannels.mapIndexed { index, ch ->
            ChannelEntryEntity(
                id = ch.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                merchantId = merchantId,
                platform = ch.platform,
                label = ch.label.trim().ifEmpty { ch.platform.displayName },
                rawTarget = ch.rawTarget.trim(),
                isPreferred = ch.isPreferred,
                createdAtEpochMillis = now + index,
            )
        }

        database.withTransaction {
            val linked = if (draft.linkStorefront) {
                require(draft.placeProposal == null)
                bindStorefront(merchantEntity, merchantDao.getMerchantWithRelations(merchantId)?.merchant)
            } else merchantEntity
            upsertMerchantEntity(linked)
            merchantDao.deleteChannelsForMerchant(merchantId)
            merchantDao.insertChannels(channelEntities)
            merchantDao.deleteGroupCrossRefsForMerchant(merchantId)
            if (draft.groupIds.isNotEmpty()) {
                merchantDao.insertGroupCrossRefs(
                    draft.groupIds.map { groupId -> MerchantGroupCrossRef(merchantId, groupId) }
                )
            }
            draft.placeProposal?.let { proposal ->
                val targetPlaceId = bindMerchantToPlace(merchantId, proposal, cleanedName, null)
                merchantDao.updateMerchant(merchantEntity.copy(placeId = targetPlaceId, updatedAtEpochMillis = now))
            }
        }

        return requireNotNull(getMerchant(merchantId))
    }

    /**
     * 极简快建：只收名称 + 供给形态，先建档再在详情里补渠道入口。
     * 供「选择器面板内 3 秒新建商家」与收藏截图批量导入复用。
     */
    suspend fun createQuickMerchant(
        name: String,
        supplyMode: SupplyMode,
        stance: MerchantStance = MerchantStance.TO_EXPLORE,
    ): MerchantProfile {
        val cleanedName = name.trim()
        require(cleanedName.isNotEmpty()) { "商家名称不能为空" }
        val now = clock.nowEpochMillis()
        val merchantId = UUID.randomUUID().toString()
        val entity = MerchantEntity(
            id = merchantId,
            name = cleanedName,
            aliases = emptyList(),
            supplyMode = supplyMode,
            stance = stance,
            noteUrl = null,
            notes = null,
            menuText = null,
            ruleNote = null,
            lunchBookingWindow = null,
            dinnerBookingWindow = null,
            schedule = MerchantSchedule.PERMANENT,
            openOnEpochDay = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        database.withTransaction {
            upsertMerchantEntity(entity)
        }
        return requireNotNull(getMerchant(merchantId))
    }

    private fun normalizeAliases(aliases: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (raw in aliases) {
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                seen.add(trimmed)
            }
        }
        return seen.toList()
    }

    private fun normalizeChannels(channels: List<ChannelEntryDraft>): List<ChannelEntryDraft> {
        val nonBlank = channels.filter { it.rawTarget.isNotBlank() }
        if (nonBlank.isEmpty()) return emptyList()
        val firstPreferredIndex = nonBlank.indexOfFirst { it.isPreferred }.let { if (it >= 0) it else 0 }
        return nonBlank.mapIndexed { index, item ->
            item.copy(isPreferred = index == firstPreferredIndex)
        }
    }

    private fun matchesFilter(profile: MerchantProfile, filter: MerchantFilter): Boolean {
        if (!filter.includeArchived && profile.merchant.isArchived) return false
        if (filter.supplyMode != null && profile.merchant.supplyMode != filter.supplyMode) return false
        if (filter.venueKind != null && profile.merchant.venueKind != filter.venueKind) return false
        if (filter.stance != null && profile.merchant.stance != filter.stance) return false
        if (!profile.matchesGroup(filter.groupId)) return false
        val q = filter.query.trim()
        if (q.isNotEmpty()) {
            val hitName = profile.merchant.name.contains(q, ignoreCase = true)
            val hitAlias = profile.merchant.aliases.any { it.contains(q, ignoreCase = true) }
            if (!hitName && !hitAlias) return false
        }
        return true
    }
}
