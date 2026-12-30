package com.campuseats.storage

import androidx.room.withTransaction
import com.campuseats.delivery.DeliveryConvention
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.parser.GroupBuyKeywords
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.OrderStatusKeywords
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.SourcePickupPointEntity
import com.campuseats.storage.db.WatchSourceEntity
import com.campuseats.storage.db.PublicGroupTemplateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 旧版内置屏蔽词里的配送 / 履约 / 物流词；升级后不再作为用户屏蔽词保留。 */
private val LEGACY_DELIVERY_EVENT_WORDS: Set<String> =
    (OrderStatusKeywords.FULFILLMENT + OrderStatusKeywords.LOGISTICS).map { it.trim() }.toSet()

/** 旧版完整默认屏蔽词快照（含配送 / 履约 / 物流词），用于识别曾复制默认词表的旧群配置。 */
private val LEGACY_SEED_BLOCK_WORDS: Set<String> =
    (GroupBuyKeywords.builtInNoiseActions.toList() + LEGACY_DELIVERY_EVENT_WORDS).map { it.trim() }.toSet()

/**
 * 发团来源：把某个微信群 / 商家私聊名称绑定到商家，命中后放宽动作信号要求。
 * [keywordList] 是按类别解析后的有效词表。单独编辑的类别保留群设置。
 * [ignoredKeywords] 为 25→26 之前的历史屏蔽词列，保留数据不丢词，见 [effectiveKeywordList]。
 * [pickupPointIds] 为该来源支持的常用取餐点集合；空集合表示来源未指定取餐点。
 * [signalCreatesActivity] 为来源级「信号即开团」开关：默认关，打开后该来源任何通知都自动成场。
 */
data class WatchSource(
    val id: String,
    val merchantId: String,
    val sourceName: String,
    val sourceType: WatchSourceType,
    val enabled: Boolean,
    /** 25→26 之前的历史屏蔽词列；保留只为不丢词，解析时并入群词表屏蔽词。 */
    val ignoredKeywords: List<String> = emptyList(),
    val keywordList: StoredKeywordList = StoredKeywordList(),
    /** 信号即开团：打开后该来源任何通知都自动成场；默认关，仅影响本来源的自动路径。 */
    val signalCreatesActivity: Boolean = false,
    /** 触发闸门：收到即触发 / 按条件触发；迁移旧来源默认按条件触发。 */
    val triggerMode: TriggerMode = TriggerMode.CONDITIONAL,
    /** 按条件触发时是否勾选「@所有人」。 */
    val triggerAtAll: Boolean = false,
    /** 按条件触发时放行的发送人昵称列表。 */
    val triggerSenders: List<String> = emptyList(),
    /** 按条件触发时放行的附件载体类型。 */
    val triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
    /** 按条件触发时放行的自定义触发词列表。 */
    val triggerKeywords: List<String> = emptyList(),
    /** 解析方式：纯本地识别 / AI 托管；迁移旧来源默认纯本地，零外发。 */
    val parseMode: ParseMode = ParseMode.LOCAL_ONLY,
    val pickupPointIds: List<String> = emptyList(),
    /** 该来源上次选择的取餐点 id；预选时需仍在支持集合内才采用。 */
    val lastPickupPointId: String? = null,
    /** 本群平时的到餐通知形态；未约定为 [DeliveryMessageMode.UNKNOWN]，不采信裸地点文字。 */
    val deliveryMessageMode: DeliveryMessageMode = DeliveryMessageMode.UNKNOWN,
    /** 指定送餐员昵称；为空表示不限制发送人。 */
    val deliveryCourier: String? = null,
    val createdAtEpochMillis: Long,
) {
    /** 统一后的开团/触发词：优先来源开团词，兼容旧库仅有 triggerKeywords 的记录。 */
    val unifiedTriggerKeywords: List<String>
        get() = keywordList.open.ifEmpty { triggerKeywords }

    /** CONDITIONAL 且未勾选任何条件：该来源显式关闭，暂不解析（不解析、不建活动、不调 AI）。 */
    val hasEmptyCondition: Boolean
        get() = parseMode != ParseMode.AI_HOSTED && triggerMode == TriggerMode.CONDITIONAL &&
            !triggerAtAll && triggerSenders.isEmpty() && triggerAttachments.isEmpty() &&
            unifiedTriggerKeywords.isEmpty()

    /** 旧版收到即触发的 AI 来源在复核前只走本地。 */
    val needsAiReview: Boolean
        get() = parseMode == ParseMode.AI_ENHANCED && triggerMode == TriggerMode.ANY_NOTIFICATION

    /** 逐群配送约定（通知习惯 + 指定送餐员），供配送分类器使用。 */
    val deliveryConvention: DeliveryConvention
        get() = DeliveryConvention(mode = deliveryMessageMode, designatedCourier = deliveryCourier)
}

class WatchSourceRepository(
    private val database: CampusEatsDatabase,
    private val clock: com.campuseats.core.Clock,
    private val globalKeywords: Flow<StoredKeywordList?> = flowOf(null),
    private val newSourceAtAll: Flow<Boolean> = flowOf(false),
    private val preferences: UserPreferencesRepository? = null,
) {
    private val dao = database.watchSourceDao()
    private val linkDao = database.sourcePickupPointDao()
    private val pickupDao = database.pickupPointDao()
    private val merchantPickupPointDao = database.merchantPickupPointDao()

    /**
     * 先读整行再回写的写操作（改名 + 词表、启停、信号开关、触发配置）共用同一把锁：
     * 界面上「保存来源」与「保存触发条件」是两次独立调用，并发时后写的一方若带着旧快照回写，
     * 会把手改的字段冲掉（表现为改名没保存）。加锁后每次读-改-写串行，后执行的一方一定读到最新行。
     */
    private val writeLock = Mutex()

    /** 与手工编辑保持相同加锁顺序。商家锁定规则和来源配置一同提交或回滚。 */
    internal suspend fun applySmartConfig(
        sourceId: String,
        update: suspend (WatchSource) -> WatchSource,
    ) = writeLock.withLock {
        database.withTransaction {
            val row = checkNotNull(dao.get(sourceId)) { "发团来源已解绑" }
            val global = globalKeywords.first()
            val current = row.toDomain(linkDao.listPointIdsForSource(sourceId), global)
            val next = update(current)
            if (next != current) {
                dao.upsert(
                    row.copy(
                        triggerMode = next.triggerMode,
                        triggerAtAll = next.triggerAtAll,
                        parseMode = next.parseMode,
                        keywordList = next.keywordList.forStorage(global),
                        triggerKeywords = next.triggerKeywords,
                        triggerSenders = next.triggerSenders,
                        triggerAttachments = next.triggerAttachments.map { it.name }.distinct(),
                    ),
                )
            }
        }
    }

    fun observeAll(): Flow<List<WatchSource>> =
        combine(dao.observeAll(), globalKeywords.distinctUntilChanged()) { rows, global -> rows.resolve(global) }

    private suspend fun List<WatchSourceEntity>.resolve(global: StoredKeywordList?): List<WatchSource> =
        map { it.toDomain(linkDao.listPointIdsForSource(it.id), global) }

    suspend fun get(sourceId: String): WatchSource? =
        dao.get(sourceId)?.toDomain(linkDao.listPointIdsForSource(sourceId), globalKeywords.first())

    suspend fun listEnabled(): List<WatchSource> = dao.listEnabled().resolve(globalKeywords.first())

    suspend fun listForMerchant(merchantId: String): List<WatchSource> =
        dao.listForMerchant(merchantId).resolve(globalKeywords.first())

    private fun StoredKeywordList.forStorage(global: StoredKeywordList?): StoredKeywordList =
        normalized().withoutStopWordsInOpen().let { if (global == null) it else it.withGlobalOverrides(global) }

    /** 停接词不得混入开团词或触发词（防止旧脏配置导致截单消息被误判为开团）。 */
    private fun StoredKeywordList.withoutStopWordsInOpen(): StoredKeywordList {
        val stopSet = stop.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (stopSet.isEmpty()) return this
        val cleanedOpen = open.filterNot { it.trim() in stopSet }
        val cleanedAddOpen = globalAdditions.open.filterNot { it.trim() in stopSet }
        return if (cleanedOpen.size == open.size && cleanedAddOpen.size == globalAdditions.open.size) {
            this
        } else {
            copy(open = cleanedOpen, globalAdditions = globalAdditions.copy(open = cleanedAddOpen))
        }
    }

    /** 历史屏蔽词与生效词一同编辑。删除或恢复后不能再由旧列补回。 */
    private fun WatchSourceEntity.withEditedWords(words: StoredKeywordList): WatchSourceEntity {
        val sanitized = words.withoutStopWordsInOpen()
        return copy(
            keywordList = sanitized,
            triggerKeywords = sanitized.open,
            ignoredKeywords = ignoredKeywords.filter {
                it.trim() in sanitized.block && (LocalKeywordCategory.BLOCK !in sanitized.followsGlobal.orEmpty() ||
                    it.trim() in sanitized.globalAdditions.block)
            },
        )
    }

    private fun WatchSourceEntity.resolvedWords(global: StoredKeywordList?): StoredKeywordList {
        val legacy = keywordList.followsGlobal == null
        val local = if (legacy && keywordList.open.isEmpty()) {
            keywordList.copy(open = triggerKeywords)
        } else keywordList
        // 旧版历史屏蔽词列可能复制过旧内置配送 / 履约 / 物流词；这些词已改由系统事件路由处理。
        val legacyIgnored = ignoredKeywords.filterNot { it.trim() in LEGACY_DELIVERY_EVENT_WORDS }
        if (global == null) return local.copy(block = local.block + legacyIgnored).normalized().withoutStopWordsInOpen()
        // 旧版可能只存触发词。补齐缺失的截团和屏蔽词，保留清空的触发条件。
        val inherited = local.followsGlobal ?: LocalKeywordCategory.entries.filter {
            val words = local.words(it)
            if (words.isEmpty()) it != LocalKeywordCategory.OPEN
            else words == StoredKeywordList.seed().words(it) || words == global.words(it) ||
                (it == LocalKeywordCategory.BLOCK && words.map(String::trim).toSet() == LEGACY_SEED_BLOCK_WORDS)
        }
        fun resolveCategory(category: LocalKeywordCategory): List<String> {
            if (category !in inherited) return local.words(category)
            val currentGlobal = global.words(category)
            val excluded = local.globalExclusions.words(category).toSet()
            return (currentGlobal + local.globalAdditions.words(category)).distinct().filterNot { it in excluded }
        }
        return local.copy(
            open = resolveCategory(LocalKeywordCategory.OPEN),
            stop = resolveCategory(LocalKeywordCategory.STOP),
            block = resolveCategory(LocalKeywordCategory.BLOCK) + legacyIgnored,
            followsGlobal = inherited.toSet(),
            globalAdditions = if (LocalKeywordCategory.BLOCK in inherited) {
                local.globalAdditions.copy(block = local.globalAdditions.block + legacyIgnored)
            } else local.globalAdditions,
        ).normalized().withoutStopWordsInOpen()
    }

    /** 全局词表首次变更前，按旧值识别旧版复制的词表，之后只按标记继承。 */
    suspend fun prepareLegacyKeywordInheritance() = writeLock.withLock {
        val global = globalKeywords.first() ?: return@withLock
        database.withTransaction {
            dao.getAll().filter { it.keywordList.followsGlobal == null }.forEach { row ->
                val local = row.resolvedWords(global)
                dao.upsert(row.withEditedWords(local.forStorage(global)))
            }
        }
    }

    private suspend fun existingBinding(merchantId: String, name: String): WatchSourceEntity? {
        val key = BoundSourceMatcher.normalizeName(name)
        require(key.isNotEmpty()) { "请填写可以区分来源的会话名" }
        val matches = dao.getAll().filter { BoundSourceMatcher.normalizeName(it.sourceName) == key }
        require(matches.size <= 1 && matches.all { it.merchantId == merchantId }) {
            "“$name”已绑定其他商家，请先到发团来源核对并解绑"
        }
        return matches.singleOrNull()
    }

    suspend fun save(
        merchantId: String,
        sourceName: String,
        sourceType: WatchSourceType,
        keywordList: StoredKeywordList? = null,
        pickupPointIds: List<String> = emptyList(),
        signalCreatesActivity: Boolean = false,
        triggerMode: TriggerMode = TriggerMode.CONDITIONAL,
        triggerAtAll: Boolean? = null,
        triggerSenders: List<String> = emptyList(),
        triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
        triggerKeywords: List<String> = emptyList(),
        parseMode: ParseMode = ParseMode.LOCAL_ONLY,
        publicTemplateId: String? = null,
        confirmTriggerExpansion: Boolean = false,
    ): WatchSource = writeLock.withLock {
        database.withTransaction {
            val normalized = sourceName.trim()
            val existing = existingBinding(merchantId, normalized)
            val global = globalKeywords.first()
            val defaults = global ?: StoredKeywordList.seed()
            val template = publicTemplateId?.let { templateId ->
                checkNotNull(database.publicGroupTemplateDao().get(templateId)) { "共享群模板已不存在，请重新选择" }
                    .also { check(it.merchantId == merchantId) { "共享群模板不属于所选商家" } }
            }
            if (template != null) {
                val defaultAtAll = triggerAtAll ?: newSourceAtAll.first()
                val existingDomain = existing?.toDomain(linkDao.listPointIdsForSource(existing.id), global)
                val preview = previewPublicTemplate(existingDomain, template, defaults, defaultAtAll)
                if (preview.expandsTriggerScope) {
                    require(confirmTriggerExpansion) { "套用此参考规则会扩大本群触发范围，请先确认" }
                }
                val baseKeywords = existingDomain?.keywordList
                    ?: (keywordList?.normalized()?.let {
                        if (it.followsGlobal == null) it.withGlobalOverrides(defaults) else it
                    } ?: defaults.normalized().copy(followsGlobal = LocalKeywordCategory.entries.toSet()))
                val mergedKeywords = mergePublicTemplateKeywords(baseKeywords, preview).forStorage(global)
                val entity = WatchSourceEntity(
                    id = existing?.id ?: "ws-${java.util.UUID.randomUUID()}",
                    merchantId = merchantId,
                    sourceName = normalized,
                    sourceType = sourceType,
                    enabled = existing?.enabled ?: true,
                    ignoredKeywords = existing?.ignoredKeywords ?: emptyList(),
                    keywordList = mergedKeywords,
                    signalCreatesActivity = false,
                    triggerMode = existing?.triggerMode ?: TriggerMode.CONDITIONAL,
                    triggerAtAll = (existing?.triggerAtAll ?: defaultAtAll) || template.triggerAtAll,
                    triggerSenders = existing?.triggerSenders ?: triggerSenders.map { it.trim() }.filter { it.isNotEmpty() },
                    triggerAttachments = ((existing?.triggerAttachments ?: triggerAttachments.map { it.name }) +
                        template.triggerAttachments).distinct(),
                    triggerKeywords = mergedKeywords.open,
                    parseMode = existing?.parseMode ?: ParseMode.LOCAL_ONLY,
                    lastPickupPointId = existing?.lastPickupPointId,
                    deliveryMessageMode = existing?.deliveryMessageMode ?: DeliveryMessageMode.UNKNOWN,
                    deliveryCourier = existing?.deliveryCourier,
                    createdAtEpochMillis = existing?.createdAtEpochMillis ?: clock.nowEpochMillis(),
                )
                dao.upsert(entity)
                if (existing == null) replaceSupportedPointIds(entity.id, pickupPointIds)
                return@withTransaction entity.toDomain(linkDao.listPointIdsForSource(entity.id), global)
            }
            val cleanedTriggerKw = triggerKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val normalizedKeywords = keywordList?.normalized() ?: defaults.copy(
                open = cleanedTriggerKw.ifEmpty { defaults.open },
            )
            val unifiedOpen = if (normalizedKeywords.followsGlobal == null) {
                normalizedKeywords.open.ifEmpty { cleanedTriggerKw }
            } else normalizedKeywords.open
            val resolvedKeywordList = if (normalizedKeywords.open.isEmpty() && unifiedOpen.isNotEmpty()) {
                normalizedKeywords.copy(open = unifiedOpen)
            } else {
                normalizedKeywords
            }
            val sanitizedKeywordList = resolvedKeywordList.forStorage(global)
            val resolvedTriggerMode = if (signalCreatesActivity) TriggerMode.ANY_NOTIFICATION else triggerMode
            val entity = WatchSourceEntity(
                id = existing?.id ?: "ws-${java.util.UUID.randomUUID()}",
                merchantId = merchantId,
                sourceName = normalized,
                sourceType = sourceType,
                enabled = existing?.enabled ?: true,
                ignoredKeywords = existing?.ignoredKeywords ?: emptyList(),
                keywordList = existing?.keywordList ?: sanitizedKeywordList,
                signalCreatesActivity = false,
                triggerMode = existing?.triggerMode ?: resolvedTriggerMode,
                triggerAtAll = existing?.triggerAtAll ?: triggerAtAll ?: newSourceAtAll.first(),
                triggerSenders = existing?.triggerSenders ?: triggerSenders.map { it.trim() }.filter { it.isNotEmpty() },
                triggerAttachments = existing?.triggerAttachments
                    ?: triggerAttachments.map { it.name }.distinct(),
                triggerKeywords = existing?.triggerKeywords ?: sanitizedKeywordList.open,
                parseMode = existing?.parseMode ?: parseMode,
                lastPickupPointId = existing?.lastPickupPointId,
                deliveryMessageMode = existing?.deliveryMessageMode ?: DeliveryMessageMode.UNKNOWN,
                deliveryCourier = existing?.deliveryCourier,
                createdAtEpochMillis = existing?.createdAtEpochMillis ?: clock.nowEpochMillis(),
            )
            dao.upsert(entity)
            if (existing == null) replaceSupportedPointIds(entity.id, pickupPointIds)
            entity.toDomain(linkDao.listPointIdsForSource(entity.id), global)
        }
    }

    /**
     * 群列表截图批量绑定：整批在单个事务内写入；校验由调用方在事务外完成。
     * 同名同商家已存在时复用既有行，启停态、群词表、信号开关与取餐点记忆全部保留，
     * 重复导入同一会话归属不产生重复来源；本方法不改动商家资料与印象。
     */
    suspend fun bindGroupListSources(
        drafts: List<GroupListSourceDraft>,
        globalKeywords: StoredKeywordList,
    ): List<WatchSource> = writeLock.withLock {
        val atAll = newSourceAtAll.first()
        require(drafts.isNotEmpty()) { "请至少保留一个绑定的发团来源" }
        database.withTransaction {
            drafts.distinctBy { it.merchantId to BoundSourceMatcher.normalizeName(it.sourceName) }.map { draft ->
                val normalized = draft.sourceName.trim()
                require(normalized.isNotEmpty()) { "会话名不能为空" }
                val existing = existingBinding(draft.merchantId, normalized)
                val now = clock.nowEpochMillis()
                val template = draft.publicTemplateId?.let { templateId ->
                    checkNotNull(database.publicGroupTemplateDao().get(templateId)) { "共享群模板已不存在，请重新选择" }
                        .also { check(it.merchantId == draft.merchantId) { "共享群模板不属于所选商家" } }
                }
                val existingDomain = existing?.toDomain(linkDao.listPointIdsForSource(existing.id), globalKeywords)
                val baseKeywords = existingDomain?.keywordList
                    ?: globalKeywords.normalized().copy(followsGlobal = LocalKeywordCategory.entries.toSet())
                val mergedKeywords = if (template == null) {
                    existing?.keywordList ?: baseKeywords.forStorage(globalKeywords)
                } else {
                    val preview = previewPublicTemplate(existingDomain, template, globalKeywords, atAll)
                    if (preview.expandsTriggerScope) {
                        require(draft.confirmTriggerExpansion) { "套用此参考规则会扩大本群触发范围，请先确认" }
                    }
                    mergePublicTemplateKeywords(baseKeywords, preview).forStorage(globalKeywords)
                }
                val entity = WatchSourceEntity(
                    id = existing?.id ?: "ws-${java.util.UUID.randomUUID()}",
                    merchantId = draft.merchantId,
                    sourceName = normalized,
                    sourceType = WatchSourceType.GROUP_CHAT,
                    enabled = existing?.enabled ?: true,
                    ignoredKeywords = existing?.ignoredKeywords ?: emptyList(),
                    keywordList = mergedKeywords,
                    signalCreatesActivity = existing?.signalCreatesActivity ?: false,
                    triggerMode = existing?.triggerMode ?: TriggerMode.CONDITIONAL,
                    triggerAtAll = (existing?.triggerAtAll ?: atAll) || (template?.triggerAtAll == true),
                    triggerSenders = existing?.triggerSenders ?: emptyList(),
                    triggerAttachments = ((existing?.triggerAttachments ?: emptyList()) +
                        template?.triggerAttachments.orEmpty()).distinct(),
                    triggerKeywords = if (template == null) existing?.triggerKeywords ?: mergedKeywords.open else mergedKeywords.open,
                    parseMode = existing?.parseMode ?: ParseMode.LOCAL_ONLY,
                    lastPickupPointId = existing?.lastPickupPointId,
                    deliveryMessageMode = existing?.deliveryMessageMode ?: DeliveryMessageMode.UNKNOWN,
                    deliveryCourier = existing?.deliveryCourier,
                    createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
                )
                dao.upsert(entity)
                entity.toDomain(linkDao.listPointIdsForSource(entity.id), globalKeywords)
            }
        }
    }

    suspend fun publicGroupTemplates(merchantId: String): List<PublicGroupTemplateEntity> =
        database.publicGroupTemplateDao().listForMerchant(merchantId)

    fun observePublicGroupTemplates(merchantId: String): Flow<List<PublicGroupTemplateEntity>> =
        database.publicGroupTemplateDao().observeForMerchant(merchantId)

    suspend fun previewPublicTemplateForSource(
        sourceId: String,
        templateId: String,
        globalKeywords: StoredKeywordList? = null,
    ): PublicTemplateMergePreview {
        val existing = checkNotNull(dao.get(sourceId)) { "发团来源已不存在" }
        val template = checkNotNull(database.publicGroupTemplateDao().get(templateId)) { "参考规则已不存在，请重新选择" }
        check(template.merchantId == existing.merchantId) { "参考规则不属于当前商家" }
        val global = globalKeywords ?: this.globalKeywords.first() ?: StoredKeywordList.seed()
        val domain = existing.toDomain(linkDao.listPointIdsForSource(existing.id), global)
        return previewPublicTemplate(domain, template, global, domain.triggerAtAll)
    }

    suspend fun applyPublicTemplate(
        sourceId: String,
        templateId: String,
        globalKeywords: StoredKeywordList? = null,
        confirmTriggerExpansion: Boolean = false,
    ): WatchSource = writeLock.withLock {
        database.withTransaction {
            val existing = checkNotNull(dao.get(sourceId)) { "发团来源已不存在" }
            val template = checkNotNull(database.publicGroupTemplateDao().get(templateId)) { "参考规则已不存在，请重新选择" }
            check(template.merchantId == existing.merchantId) { "参考规则不属于当前商家" }
            val global = globalKeywords ?: this.globalKeywords.first() ?: StoredKeywordList.seed()
            val domain = existing.toDomain(linkDao.listPointIdsForSource(existing.id), global)
            val preview = previewPublicTemplate(domain, template, global, domain.triggerAtAll)
            if (preview.expandsTriggerScope) {
                require(confirmTriggerExpansion) { "套用此参考规则会扩大本群触发范围，请先确认" }
            }
            val mergedKeywords = mergePublicTemplateKeywords(domain.keywordList, preview).forStorage(global)
            val updated = existing.copy(
                keywordList = mergedKeywords,
                triggerAtAll = existing.triggerAtAll || template.triggerAtAll,
                triggerAttachments = (existing.triggerAttachments + template.triggerAttachments).distinct(),
                triggerKeywords = mergedKeywords.open,
            )
            dao.upsert(updated)
            updated.toDomain(linkDao.listPointIdsForSource(updated.id), global)
        }
    }

    suspend fun updateSource(
        id: String,
        sourceName: String,
        keywordList: StoredKeywordList,
        pickupPointIds: List<String> = emptyList(),
    ) = writeLock.withLock {
        val normalized = keywordList.normalized().forStorage(globalKeywords.first())
        database.withTransaction {
            val existing = dao.get(id) ?: return@withTransaction
            val name = sourceName.trim()
            if (name != existing.sourceName) {
                val match = existingBinding(existing.merchantId, name)
                require(match == null || match.id == id) { "“$name”已绑定，请选择其他群聊" }
            }
            dao.upsert(existing.withEditedWords(normalized).copy(sourceName = name))
            replaceSupportedPointIds(id, pickupPointIds)
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        dao.upsert(existing.copy(enabled = enabled))
    }

    /** #262：单来源按需切换解析方式（例如从纯本地识别升级为 AI 托管），不改动其余触发条件。 */
    suspend fun setParseMode(id: String, parseMode: ParseMode) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        val mode = if (parseMode == ParseMode.AI_ENHANCED) TriggerMode.CONDITIONAL else existing.triggerMode
        dao.upsert(existing.copy(parseMode = parseMode, triggerMode = mode))
    }

    /** 切换来源级「信号即开团」开关（兼容旧调用：语义已统一并入收到即触发）。 */
    suspend fun setSignalCreatesActivity(id: String, enabled: Boolean) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        dao.upsert(
            existing.copy(
                signalCreatesActivity = false,
                triggerMode = if (enabled) TriggerMode.ANY_NOTIFICATION else TriggerMode.CONDITIONAL,
            ),
        )
    }

    /** 整体更新来源级触发闸门与解析方式配置；触发词与来源开团词保持单一词表同步。 */
    suspend fun updateTriggerConfig(
        id: String,
        triggerMode: TriggerMode,
        parseMode: ParseMode,
        triggerAtAll: Boolean,
        triggerSenders: List<String>,
        triggerAttachments: List<TriggerAttachmentKind>,
        triggerKeywords: List<String>,
    ) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        val global = globalKeywords.first()
        val cleanedKeywords = triggerKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        dao.upsert(
            existing.copy(
                triggerMode = triggerMode,
                parseMode = parseMode,
                triggerAtAll = triggerAtAll,
                triggerSenders = triggerSenders.map { it.trim() }.filter { it.isNotEmpty() },
                triggerAttachments = triggerAttachments.map { it.name }.distinct(),
                triggerKeywords = cleanedKeywords,
                keywordList = existing.resolvedWords(global)
                    .setWords(LocalKeywordCategory.OPEN, cleanedKeywords).forStorage(global),
            ),
        )
    }

    /** 读取该来源上次选择的取餐点 id（未选择或已清除时为 null）。 */
    suspend fun getLastPickupPointId(sourceId: String): String? =
        dao.get(sourceId)?.lastPickupPointId

    /** 记录该来源上次选择的取餐点；传 null 清除记忆。 */
    suspend fun setLastPickupPointId(sourceId: String, pointId: String?) {
        val existing = dao.get(sourceId) ?: return
        dao.upsert(existing.copy(lastPickupPointId = pointId?.takeIf { it.isNotBlank() }))
    }

    /** 设置逐群配送约定（通知习惯 + 指定送餐员）；空送餐员清空限制。 */
    suspend fun setDeliveryConvention(
        sourceId: String,
        mode: DeliveryMessageMode,
        courier: String?,
    ) = writeLock.withLock {
        val existing = dao.get(sourceId) ?: return@withLock
        dao.upsert(
            existing.copy(
                deliveryMessageMode = mode,
                deliveryCourier = courier?.trim()?.takeIf { it.isNotBlank() },
            ),
        )
    }

    /** 整体替换该来源的群词表，并同步开团词至触发词保持单一词表。 */
    suspend fun updateKeywordList(id: String, keywordList: StoredKeywordList) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        val normalized = keywordList.normalized().forStorage(globalKeywords.first())
        dao.upsert(existing.withEditedWords(normalized))
    }

    /** 显式「恢复为当前全局词表」：所有类别重新跟随全局。 */
    suspend fun restoreGlobalKeywords(id: String, global: StoredKeywordList) {
        writeLock.withLock {
            val existing = dao.get(id) ?: return@withLock
            val normalized = global.withGlobalOverrides(global)
            dao.upsert(existing.withEditedWords(normalized).copy(ignoredKeywords = emptyList()))
        }
    }

    /** 只恢复某一类别跟随全局，另外两类的本群设置保持不变。 */
    suspend fun restoreGlobalKeywordCategory(id: String, category: LocalKeywordCategory) = writeLock.withLock {
        val existing = dao.get(id) ?: return@withLock
        val global = globalKeywords.first() ?: return@withLock
        val current = existing.resolvedWords(global)
        val reset = current.resetCategoryToGlobal(category, global)
        val normalized = reset.forStorage(global)
        val updated = existing.withEditedWords(normalized)
        dao.upsert(if (category == LocalKeywordCategory.BLOCK) updated.copy(ignoredKeywords = emptyList()) else updated)
    }


    suspend fun setGroupMuteOverrides(ids: Set<String>, mode: GroupNotificationMuteOverride) = writeLock.withLock {
        val groups = dao.getAll().filter { it.id in ids && it.sourceType == WatchSourceType.GROUP_CHAT }
        checkNotNull(preferences).setGroupMuteOverrides(groups.map { it.id }.toSet(), mode)
    }

    suspend fun delete(id: String) = writeLock.withLock {
        preferences?.setGroupMuteOverride(id, GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        dao.delete(id)
    }

    /** 仅读取本来源自身配置的取餐点 id（不含继承的商家默认），供界面判断是否使用群级覆盖。 */
    suspend fun listOwnPointIds(sourceId: String): List<String> =
        linkDao.listPointIdsForSource(sourceId)

    /** 该来源当前是否正在继承所属商家的默认取餐点（未配置群级覆盖）。 */
    suspend fun isUsingMerchantDefaultPoints(sourceId: String): Boolean =
        listOwnPointIds(sourceId).isEmpty()

    /** 该来源当前生效的取餐点 id 集合：优先群级覆盖，为空时继承所属商家默认常用取餐点。 */
    suspend fun listSupportedPointIds(sourceId: String): List<String> {
        val own = linkDao.listPointIdsForSource(sourceId)
        if (own.isNotEmpty()) return own
        val source = dao.get(sourceId) ?: return emptyList()
        return merchantPickupPointDao.listPointIdsForMerchant(source.merchantId)
    }

    /** 该来源当前支持的取餐点（领域对象，按常用点排序顺序返回；群未指定时继承商家默认）。 */
    suspend fun listSupportedPoints(sourceId: String): List<PickupPoint> {
        val ids = listSupportedPointIds(sourceId).toSet()
        if (ids.isEmpty()) return emptyList()
        return pickupDao.getAll().filter { it.id in ids }.map { it.toDomain() }
    }

    /**
     * 用 [pointIds] 整体替换来源支持的取餐点集合（集合语义、幂等）；
     * 删除旧关联与写入新关联在同一事务内完成，避免半更新。空集合即清空。
     */
    suspend fun replaceSupportedPointIds(sourceId: String, pointIds: List<String>) {
        val cleaned = pointIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        database.withTransaction {
            linkDao.deleteForSource(sourceId)
            if (cleaned.isNotEmpty()) {
                linkDao.insertAll(cleaned.map { SourcePickupPointEntity(sourceId, it) })
            }
        }
    }

    /**
     * 只读建议候选：群改名时给其它已绑来源名；精确相等与包含相似都返回，多命中全部保留。
     * 不进入自动成场路径——自动判定只走 [resolveBound] 的归一化精确相等。
     */
    suspend fun suggestSimilar(groupKey: String): List<WatchSource> {
        val normalizedKey = BoundSourceMatcher.normalizeName(groupKey)
        if (normalizedKey.isEmpty()) return emptyList()
        return listEnabled().filter { source ->
            val name = BoundSourceMatcher.normalizeName(source.sourceName)
            name == normalizedKey || normalizedKey.contains(name) || name.contains(normalizedKey)
        }
    }

    /**
     * 自动路径的绑定判定入口：只取启用中来源，归一化后精确相等；
     * 重复登记返回 [BoundSourceMatch.Ambiguous]，绝不静默取第一条。
     */
    suspend fun resolveBound(groupKey: String): BoundSourceMatch =
        BoundSourceMatcher.resolve(groupKey, listEnabled())

    private fun WatchSourceEntity.toDomain(
        pickupPointIds: List<String>,
        global: StoredKeywordList?,
        words: StoredKeywordList = resolvedWords(global),
    ): WatchSource = WatchSource(
        id = id,
        merchantId = merchantId,
        sourceName = sourceName,
        sourceType = sourceType,
        enabled = enabled,
        ignoredKeywords = ignoredKeywords,
        keywordList = words,
        signalCreatesActivity = signalCreatesActivity,
        triggerMode = triggerMode,
        triggerAtAll = triggerAtAll,
        triggerSenders = triggerSenders,
        triggerAttachments = triggerAttachments.mapNotNull { kindName ->
            runCatching { TriggerAttachmentKind.valueOf(kindName) }.getOrNull()
        },
        triggerKeywords = words.open,
        parseMode = parseMode,
        pickupPointIds = pickupPointIds,
        lastPickupPointId = lastPickupPointId,
        deliveryMessageMode = deliveryMessageMode,
        deliveryCourier = deliveryCourier,
        createdAtEpochMillis = createdAtEpochMillis,
    )
}

/**
 * 该来源实际生效的群词表：群词表 + 历史 `ignoredKeywords`（并入屏蔽词）。
 * 仅为兼容 25→26 之前的数据，后续回收该列后可退化为直接返回 [WatchSource.keywordList]。
 */
fun WatchSource.effectiveKeywordList(): StoredKeywordList =
    if (ignoredKeywords.isEmpty()) {
        keywordList
    } else {
        keywordList.copy(block = keywordList.block + ignoredKeywords).normalized()
    }
