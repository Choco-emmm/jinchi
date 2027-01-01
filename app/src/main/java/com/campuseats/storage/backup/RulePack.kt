package com.campuseats.storage.backup

import androidx.room.withTransaction
import com.campuseats.campus.CampusDeliveryRule
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.WatchSourceEntity
import com.campuseats.update.AppVersion
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

const val RULE_PACK_TYPE = "CAMPUS_RULE_PACK"
internal const val LEGACY_RULE_PACK_VERSION = 1
const val RULE_PACK_VERSION = 2

/** 清单条目标识：供给主体（商家）还是物理场所（食堂 / 档口 / 餐厅 / 饮品店）。 */
const val ENTRY_KIND_MERCHANT = "MERCHANT"
const val ENTRY_KIND_PLACE = "PLACE"
/** 场所条目在公共条目里占的供给形态占位；身份以 [RulePackMerchant.placeId] 为准，不回退名称文本。 */
const val PLACE_ENTRY_SUPPLY_MODE = "PLACE"

/** 清单主题标签（spec 93）：作者可选预设或自定义，每份最多五个；与校区正交。 */
const val MAX_LIST_THEMES = 5

/** 清单作者为某家商家或场所整理的推荐菜（spec 88）。缺图时客户端配代表性插画，参考信息不表示当天一定有售。 */
@Serializable
data class RecommendedDish(
    val name: String,
    val price: String = "",
    val location: String = "",
    val mealPeriods: List<String> = emptyList(),
    val reason: String = "",
    val image: String? = null,
) {
    companion object {
        const val MAX_NAME = 120
        const val MAX_PRICE = 32
        const val MAX_LOCATION = 120
        const val MAX_REASON = 500
        const val MAX_IMAGE_BYTES = 256 * 1024
        val PERIODS = setOf("BREAKFAST", "LUNCH", "DINNER")
    }
}

/** 食单中推荐的独立单品或场所（#565）。推荐单品时所属商家/档口只说明来源，不代表推荐整店。 */
@Serializable
data class ListRecommendation(
    val id: String = java.util.UUID.randomUUID().toString(),
    /** [KIND_ITEM] 具体单品；[KIND_PLACE] 场所（食堂/档口）。 */
    val kind: String = KIND_ITEM,
    val name: String,
    val merchantName: String = "",
    val placeName: String = "",
    val priceText: String = "",
    val reason: String = "",
    /** 内置食品插画编码；不使用用户上传图片。 */
    val coverIllustration: String? = null,
    /** 仅本机草稿用于回链菜单单品/场所，公开分享时清空，不携带个人数据。 */
    val sourceMenuItemId: String? = null,
    val sourcePlaceId: String? = null,
    /** 仅本机草稿回链本地商家；用于展示供给形态与回填旧条目。 */
    val sourceMerchantId: String? = null,
    /** 本地商家条目从商家档案带来的供给形态编码（与 kind 正交）；旧数据为空按场所展示。 */
    val supplyMode: String? = null,
    /** 随单品/商家一起带出的公开团购摘要（开团/截单/取餐时间与取餐点），不含群名或联系方式。 */
    val groupBuyInfo: String = "",
    /** 所属章节名（可选）；与供给形态正交，旧内容缺省为 null。 */
    val section: String? = null,
) {
    fun normalized(): ListRecommendation? {
        val cleanedName = name.trim()
        if (cleanedName.isEmpty()) return null
        return copy(
            kind = if (kind == KIND_PLACE) KIND_PLACE else KIND_ITEM,
            name = cleanedName,
            merchantName = merchantName.trim(),
            placeName = placeName.trim(),
            priceText = priceText.trim(),
            reason = reason.trim().take(RecommendedDish.MAX_REASON),
            coverIllustration = coverIllustration?.trim()?.takeIf { it.isNotEmpty() },
            sourceMerchantId = sourceMerchantId?.trim()?.takeIf { it.isNotEmpty() },
            supplyMode = supplyMode?.trim()?.takeIf { it.isNotEmpty() },
            groupBuyInfo = groupBuyInfo.trim().take(MAX_GROUP_BUY_INFO),
            section = section?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** 公开投影：去掉仅供本机回链的来源 ID，避免把本机内部 ID 带出。 */
    fun publicCopy(): ListRecommendation = copy(
        sourceMenuItemId = null,
        sourcePlaceId = null,
        sourceMerchantId = null,
    )

    companion object {
        const val KIND_ITEM = "ITEM"
        const val KIND_PLACE = "PLACE"
        const val MAX_NAME = 120
        const val MAX_SOURCE = 120
        const val MAX_PRICE = 32
        const val MAX_REASON = 500
        const val MAX_GROUP_BUY_INFO = 240
        const val MAX_COVER = 64
        val KINDS = setOf(KIND_ITEM, KIND_PLACE)
    }
}

fun normalizeListRecommendations(raw: List<ListRecommendation>): List<ListRecommendation> =
    raw.mapNotNull { it.normalized() }.distinctBy { it.id }

/**
 * 食单推荐条目的界面类型标签：单品固定为「单品」；本地商家条目按供给形态展示，
 * 让线上团购不再被统一标成「场所」。缺少供给形态的旧条目仍回落「场所」。
 */
fun ListRecommendation.kindDisplayLabel(): String {
    if (kind == ListRecommendation.KIND_ITEM) return "单品"
    return when (runCatching { com.campuseats.storage.SupplyMode.fromCode(supplyMode.orEmpty()) }.getOrNull()) {
        com.campuseats.storage.SupplyMode.ONLINE_BAKERY -> "线上团购"
        com.campuseats.storage.SupplyMode.CAMPUS_GROUP_MEAL -> "校园团餐"
        com.campuseats.storage.SupplyMode.DELIVERY -> "常驻外卖"
        com.campuseats.storage.SupplyMode.RETAIL_BRAND -> "零售品牌"
        com.campuseats.storage.SupplyMode.ON_SITE -> "场所"
        null -> "场所"
    }
}

/** 清单封面（spec 95）：默认拼图；可选代表食品插画或作者上传照片。 */
@Serializable
data class ListCover(
    val kind: String = KIND_COLLAGE,
    val illustration: String? = null,
    val image: String? = null,
) {
    companion object {
        const val KIND_COLLAGE = "COLLAGE"
        const val KIND_ILLUSTRATION = "ILLUSTRATION"
        const val KIND_PHOTO = "PHOTO"
        val KINDS = setOf(KIND_COLLAGE, KIND_ILLUSTRATION, KIND_PHOTO)
        const val MAX_ILLUSTRATION = 64
        const val MAX_IMAGE_BYTES = 256 * 1024
    }
}

/** 规整主题标签：去空白、去重、去空、最多保留五个。 */
fun normalizeThemes(raw: List<String>): List<String> =
    raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_LIST_THEMES)

/** 规整推荐菜：丢弃全空条目，餐段只保留已知编码，空值回落默认值。 */
fun RecommendedDish.normalized(): RecommendedDish? {
    val trimmedName = name.trim()
    if (trimmedName.isEmpty()) return null
    val periods = mealPeriods.filter { it in RecommendedDish.PERIODS }.distinct()
    return copy(
        name = trimmedName,
        price = price.trim(),
        location = location.trim(),
        mealPeriods = periods,
        reason = reason.trim(),
        image = image?.trim().takeIf { !it.isNullOrEmpty() },
    )
}

/** 公共文件单独建模，不能表达个人备份的 mode、身份、偏好和绑定。 */
@Serializable
data class RulePack(
    val type: String,
    val schemaVersion: Int,
    val updatedAtEpochMillis: Long,
    val merchants: List<RulePackMerchant>,
    val name: String? = null,
    val author: String? = null,
    val note: String? = null,
    /** 仅兼容旧规则包、旧模板时可缺省。转发时保留制作时的版本。 */
    val senderAppVersion: AppVersion? = null,
    val contentVersion: Int? = null,
    /** 清单主题标签（最多五个）；与学校、校区、内容分类分开筛选。 */
    val themes: List<String> = emptyList(),
    /** 清单封面；缺省由客户端用代表性食品插画生成拼图。 */
    val cover: ListCover? = null,
    /** 食单推荐的具体单品或场所（#565）；旧清单缺省为空列表，仅使用商家/场所条目推荐。 */
    val recommendations: List<ListRecommendation> = emptyList(),
    /** 食单章节名称列表（C07）；与供给形态正交，旧清单缺省为空列表。 */
    val sections: List<String> = emptyList(),
    val entryOrder: List<String> = emptyList(),
) {
    fun encode(): String = backupJson.encodeToString(this)
}

/** 作者摸索出的“如何让群消息送达今吃”的建议，仅作参考，不包含实际群设置或来源绑定。 */
@Serializable
data class MessageAccessAdvice(
    val options: List<String> = emptyList(),
    val note: String = "",
) {
    val isPresent get() = options.isNotEmpty() || note.isNotBlank()

    fun normalized(): MessageAccessAdvice? {
        val chosen = MessageAccessAdviceOptions.all.map { it.code }.filter { it in options }
        val cleaned = note.trim().take(MessageAccessAdviceOptions.MAX_NOTE_LENGTH)
        return if (chosen.isEmpty() && cleaned.isEmpty()) null else MessageAccessAdvice(chosen, cleaned)
    }
}

object MessageAccessAdviceOptions {
    data class Option(val code: String, val label: String)
    const val MAX_NOTE_LENGTH = 500

    const val NO_MUTE_ALL = "NO_MUTE_ALL"
    const val MUTE_ALLOW_ALL = "MUTE_ALLOW_ALL"
    const val MUTE_ALLOW_ME = "MUTE_ALLOW_ME"
    const val GROUP_ANNOUNCEMENT = "GROUP_ANNOUNCEMENT"
    const val FOLLOW_MEMBERS = "FOLLOW_MEMBERS"

    /**
     * 一键组合预设：保持免打扰，仅接收 @我、@所有人、群公告（推荐默认组合，前三者通常一起开）。
     * 顺序即建议优先级：@我 → @所有人 → 群公告。
     */
    val comboCodes = listOf(MUTE_ALLOW_ME, MUTE_ALLOW_ALL, GROUP_ANNOUNCEMENT)

    /** 组合预设之外的独立项：关闭免打扰全部接收、关注特定成员。 */
    const val NO_MUTE_CODE = NO_MUTE_ALL
    const val FOLLOW_MEMBERS_CODE = FOLLOW_MEMBERS

    val all = listOf(
        Option(NO_MUTE_ALL, "关闭群免打扰，全部接收"),
        Option(MUTE_ALLOW_ME, "允许 @我 通知"),
        Option(MUTE_ALLOW_ALL, "允许 @所有人 通知"),
        Option(GROUP_ANNOUNCEMENT, "允许群公告通知"),
        Option(FOLLOW_MEMBERS, "关注特定成员（如团长/老板）"),
    )

    fun label(code: String): String = all.firstOrNull { it.code == code }?.label ?: code

    fun isComboCode(code: String): Boolean = code in comboCodes

    /** 组合勾选状态：三者全勾 / 仅勾部分 / 均未勾。 */
    enum class ComboState { ALL, PARTIAL, NONE }

    fun comboState(options: List<String>): ComboState = when {
        comboCodes.all { it in options } -> ComboState.ALL
        comboCodes.any { it in options } -> ComboState.PARTIAL
        else -> ComboState.NONE
    }

    /** 新建议的默认勾选：推荐组合三者一起开。 */
    fun defaultOptions(): List<String> = comboCodes

    /** 组合预设在详情/预览中的整行文案。 */
    const val COMBO_PRESET_LABEL = "保持免打扰，仅接收 @我 / @所有人 / 群公告"

    data class DisplayRow(val code: String, val label: String, val isComboPreset: Boolean)

    /**
     * 详情/预览展示行：关闭免打扰独立行；组合三者全勾时合并为一行预设，部分勾选时逐项列出；
     * 关注特定成员独立行。
     */
    fun displayRows(options: List<String>): List<DisplayRow> {
        val rows = mutableListOf<DisplayRow>()
        if (NO_MUTE_CODE in options) rows += DisplayRow(NO_MUTE_CODE, label(NO_MUTE_CODE), false)
        when (comboState(options)) {
            ComboState.ALL -> rows += DisplayRow(COMBO_PRESET, COMBO_PRESET_LABEL, true)
            ComboState.PARTIAL -> comboCodes.filter { it in options }.forEach {
                rows += DisplayRow(it, label(it), true)
            }
            ComboState.NONE -> Unit
        }
        if (FOLLOW_MEMBERS_CODE in options) rows += DisplayRow(FOLLOW_MEMBERS_CODE, label(FOLLOW_MEMBERS_CODE), false)
        return rows
    }

    const val COMBO_PRESET = "COMBO_PRESET"
}

@Serializable
data class RulePackMerchant(
    val name: String,
    val supplyMode: String,
    /** ON_SITE 场所子类型编码；旧清单缺字段回落 GENERIC，不凭 canteen 字段猜测。 */
    val venueKind: String? = null,
    val aliases: List<String> = emptyList(),
    val channels: List<RulePackChannel> = emptyList(),
    /** 食堂/园所（如 三饭）；可选，旧清单缺字段为 null。 */
    val canteen: String? = null,
    /** 楼层（如 二楼）；可选，旧清单缺字段为 null。 */
    val floor: String? = null,
    /** 具名档口（如 泰岛蛋）；可选，旧清单缺字段为 null。 */
    val stall: String? = null,
    /** 场所/档口位置说明（如 扶梯上来左手边）；无需档口编号。旧清单缺字段为 null。 */
    val location: String? = null,
    val ruleNote: String? = null,
    val bookingWindowRules: List<BookingWindowRule> = emptyList(),
    val groupTemplates: List<GroupRuleTemplate> = emptyList(),
    val pickupPoints: List<String> = emptyList(),
    /** 显式配置的分校区配送规则（F18）；绝不从 REGION 或食单展示范围反推。旧清单缺字段为空列表。 */
    val campusDeliveryRules: List<CampusDeliveryRule> = emptyList(),
    val contacts: List<RulePackContact> = emptyList(),
    /** 可选；旧清单缺少该字段时为 null，正常导入且不展示。 */
    val messageAccess: MessageAccessAdvice? = null,
    /** 可分享的商家介绍；私人备注 / 本人评价不进入本结构。旧清单缺字段为 null。 */
    val publicIntro: String? = null,
    /** 条目类型：[ENTRY_KIND_MERCHANT] 供给主体；[ENTRY_KIND_PLACE] 物理场所。 */
    val entryKind: String = ENTRY_KIND_MERCHANT,
    /** 挂靠场所稳定 ID（ADR-0029）；PLACE 条目必填，MERCHANT 条目可选。身份不靠 canteen/stall 文本匹配。 */
    val placeId: String? = null,
    /** 场所类型编码（PlaceKind）；PLACE 条目必填。 */
    val placeKind: String? = null,
    /** 档口所属食堂场所 ID；仅档口条目。 */
    val parentCanteenId: String? = null,
    /** 本条清单下的推荐菜（公开单品推荐）；旧清单缺字段为 null。 */
    val recommendedDish: RecommendedDish? = null,
    /** 所属章节名（可选）；与供给形态正交，旧清单缺字段为 null。 */
    val section: String? = null,
) {
    val isPlaceEntry: Boolean get() = entryKind == ENTRY_KIND_PLACE
}

/**
 * 对外商家联系方式（ADR-0032）：仅微信号、电话与文字说明。
 * [qrBase64] 仅为读取旧清单兼容保留，新导出固定为空，导入时忽略。
 */
@Serializable
data class RulePackContact(
    val wechatId: String = "",
    val phone: String = "",
    val qrBase64: String = "",
    val joinInstructions: String = "",
)

internal fun MerchantContact.forSharing() = RulePackContact(wechatId, phone, "", joinInstructions)

@Serializable
data class RulePackChannel(val platform: ChannelPlatform, val label: String, val rawTarget: String)

@Serializable
data class GroupRuleTemplate(
    val referenceName: String,
    val triggerAtAll: Boolean = false,
    val triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
    val triggerKeywords: List<String> = emptyList(),
    val open: List<String> = emptyList(),
    val stop: List<String> = emptyList(),
    val block: List<String> = emptyList(),
)

// Keep legacy server snapshots and new Android exports in the same public namespace.
private val publicPlacePattern = Regex("jp1_[0-9a-f]{64}")

private fun publicPlaceId(id: String): String {
    if (id.isBlank() || publicPlacePattern.matches(id)) return id
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest("jinchi-place:$id".encodeToByteArray())
    return "jp1_" + digest.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal fun RulePackMerchant.withPublicPlaceIds() = copy(
    placeId = placeId?.let(::publicPlaceId),
    parentCanteenId = parentCanteenId?.let(::publicPlaceId),
)

/** 本地 id、候选地点与筛选元数据只用于勾选，不进入序列化路径。 */
data class RulePackChoice(
    val id: String,
    val merchant: RulePackMerchant,
    val availablePoints: List<String>,
    val stance: MerchantStance = MerchantStance.TO_EXPLORE,
    val isArchived: Boolean = false,
    val availableContacts: List<RulePackContact> = emptyList(),
    val groups: List<String> = emptyList(),
    /** 公开食单只跟随本机维护的文字联系方式，不转发导入的联系人。 */
    val locallyManagedContacts: List<RulePackContact> = emptyList(),
)

/** 与商家库同口径的筛选条件：搜索商家名 / 别名、供给形态、商家印象、分组与是否含已归档。 */
data class RulePackFilter(
    val query: String = "",
    val supplyMode: SupplyMode? = null,
    val stance: MerchantStance? = null,
    val group: String? = null,
    val includeArchived: Boolean = false,
    /** 到店场所子类型过滤；null 表示不按子类型区分。 */
    val venueKind: OnSiteKind? = null,
)

data class RulePackCatalog(
    val choices: List<RulePackChoice>,
    private val updatedAtEpochMillis: Long,
    private val currentVersion: AppVersion = AppVersion.current,
) {
    fun filterChoices(filter: RulePackFilter): List<RulePackChoice> {
        val query = filter.query.trim()
        return choices.filter { choice ->
            val merchant = choice.merchant
            if (!filter.includeArchived && choice.isArchived) return@filter false
            if (filter.supplyMode != null &&
                runCatching { SupplyMode.fromCode(merchant.supplyMode) }.getOrNull() != filter.supplyMode
            ) return@filter false
            if (filter.venueKind != null &&
                OnSiteKind.fromCode(merchant.venueKind) != filter.venueKind
            ) return@filter false
            if (filter.stance != null && choice.stance != filter.stance) return@filter false
            if (filter.group != null && filter.group !in choice.groups) return@filter false
            if (query.isNotEmpty() &&
                !merchant.name.contains(query, ignoreCase = true) &&
                merchant.aliases.none { it.contains(query, ignoreCase = true) }
            ) return@filter false
            true
        }
    }

    internal fun selectedMerchants(
        merchantIds: Set<String>,
        pickupPoints: Map<String, Set<String>>,
        edits: Map<String, RulePackMerchant>,
        contacts: Map<String, Set<RulePackContact>> = emptyMap(),
        extraContacts: Map<String, Set<RulePackContact>> = emptyMap(),
    ) = choices.filter { it.id in merchantIds }.associate { choice ->
        val selected = pickupPoints[choice.id].orEmpty()
        val merchant = (edits[choice.id] ?: choice.merchant).withPublicPlaceIds()
        val selectedContacts = choice.availableContacts.filter { it in contacts[choice.id].orEmpty() }
        val extras = extraContacts[choice.id].orEmpty().filterNot { it in selectedContacts }
        choice.id to merchant.copy(
            pickupPoints = choice.availablePoints.filter { it in selected },
            contacts = (selectedContacts + extras).distinct(),
            messageAccess = merchant.messageAccess?.normalized(),
        )
    }

    fun preview(
        merchantIds: Set<String>,
        pickupPoints: Map<String, Set<String>> = emptyMap(),
        name: String = "",
        author: String = "",
        note: String = "",
        edits: Map<String, RulePackMerchant> = emptyMap(),
        contacts: Map<String, Set<RulePackContact>> = emptyMap(),
        extraContacts: Map<String, Set<RulePackContact>> = emptyMap(),
        themes: List<String> = emptyList(),
        cover: ListCover? = null,
        recommendations: List<ListRecommendation> = emptyList(),
        sections: List<String> = emptyList(),
    ): RulePack {
        val merchants = selectedMerchants(merchantIds, pickupPoints, edits, contacts, extraContacts).values.toList()
        val normalizedRecommendations = normalizeListRecommendations(recommendations)
        val used = (merchants.mapNotNull { it.section } + normalizedRecommendations.mapNotNull { it.section }).toSet()
        val normalizedSections = sections.map { it.trim() }.filter { it.isNotEmpty() && it in used }.distinct()
        require(merchants.isNotEmpty() || normalizedRecommendations.isNotEmpty()) { "请先选择商家或推荐单品/场所" }
        return RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = updatedAtEpochMillis,
            merchants = merchants.map { m -> m.copy(section = m.section?.takeIf { it in normalizedSections }) },
            name = name.trim().ifBlank { null },
            author = author.trim().ifBlank { null },
            note = note.trim().ifBlank { null },
            senderAppVersion = currentVersion,
            contentVersion = 1,
            themes = normalizeThemes(themes),
            cover = cover,
            recommendations = normalizedRecommendations.map { rec ->
                rec.publicCopy().copy(section = rec.section?.takeIf { it in normalizedSections })
            },
            sections = normalizedSections,
        )
    }
}

internal suspend fun CampusEatsDatabase.readRulePackCatalog(now: Long, currentVersion: AppVersion): RulePackCatalog = withTransaction {
    val channels = merchantDao().getAllChannels()
        .filter { it.platform in TEMPLATE_CHANNEL_PLATFORMS }
        .groupBy { it.merchantId }
    val groups = customGroupDao().getAllGroups().associate { it.id to it.name }
    val memberships = merchantDao().getAllCrossRefs().groupBy { it.merchantId }
    val sources = watchSourceDao().getAll().filter { it.sourceType == WatchSourceType.GROUP_CHAT }
        .groupBy { it.merchantId }
    val points = pickupPointDao().getAll().associate { it.id to it.name }
    val defaults = merchantPickupPointDao().listAll().groupBy { it.merchantId }
    val contacts = merchantContactDao().listAll().groupBy { it.merchantId }
    val publicTemplates = merchantDao().getAllMerchants().associate { merchant ->
        merchant.id to publicGroupTemplateDao().listForMerchant(merchant.id)
    }
    val placeChoices = placeDao().getAll().map { place ->
        val domain = place.toDomain()
        RulePackChoice(
            id = "place:${domain.id}",
            availablePoints = emptyList(),
            availableContacts = emptyList(),
            merchant = RulePackMerchant(
                name = domain.name,
                supplyMode = PLACE_ENTRY_SUPPLY_MODE,
                entryKind = ENTRY_KIND_PLACE,
                placeId = publicPlaceId(domain.id),
                placeKind = domain.kind.code,
                parentCanteenId = domain.parentCanteenId?.let(::publicPlaceId),
                floor = domain.floor,
                location = domain.locationNote,
            ),
        )
    }
    val choices = merchantDao().getAllMerchants().filter { it.deletedAtEpochMillis == null }.map {
        val merchant = it.toDomain()
        val id = merchant.id
        val chats = sources[id].orEmpty()
        val pointIds = defaults[id].orEmpty().map { link -> link.pickupPointId } +
            chats.flatMap { chat -> sourcePickupPointDao().listPointIdsForSource(chat.id) }
        RulePackChoice(
            id = id,
            groups = memberships[id].orEmpty().mapNotNull { link -> groups[link.groupId] },
            availablePoints = pointIds.mapNotNull(points::get).distinct(),
            availableContacts = contacts[id].orEmpty().map { it.forSharing() }.distinct(),
            locallyManagedContacts = contacts[id].orEmpty().filter { it.sourceLabel.isNullOrBlank() }
                .map { it.forSharing() }.distinct(),
            stance = merchant.stance,
            isArchived = merchant.isArchived,
            merchant = RulePackMerchant(
                name = merchant.name, supplyMode = merchant.supplyMode.code,
                venueKind = merchant.venueKind.code, aliases = merchant.aliases,
                canteen = merchant.canteen,
                floor = merchant.floor,
                stall = merchant.stall,
                channels = channels[id].orEmpty().map { channel ->
                    RulePackChannel(
                        channel.platform, channel.label, templateChannelTarget(channel.platform, channel.rawTarget),
                    )
                },
                ruleNote = merchant.ruleNote,
                publicIntro = merchant.publicIntro,
                bookingWindowRules = merchant.bookingWindowRules.mapIndexed { index, rule ->
                    rule.copy(id = "window-$index")
                },
                groupTemplates = (chats.map { chat -> chat.publicTemplate() } + publicTemplates[id].orEmpty().map { template ->
                    GroupRuleTemplate(
                        referenceName = template.referenceName,
                        triggerAtAll = template.triggerAtAll,
                        triggerAttachments = template.triggerAttachments.mapNotNull { raw ->
                            runCatching { TriggerAttachmentKind.valueOf(raw) }.getOrNull()
                        },
                        triggerKeywords = template.triggerKeywords,
                        open = template.keywordList.open,
                        stop = template.keywordList.stop,
                        block = template.keywordList.block,
                    )
                }).distinctBy { normalizeTemplateName(it.referenceName) },
            ),
        )
    }
    RulePackCatalog(choices + placeChoices, now, currentVersion)
}

private fun normalizeTemplateName(value: String) = value.trim().lowercase().filter(Char::isLetterOrDigit)

private fun WatchSourceEntity.publicTemplate(): GroupRuleTemplate {
    // Old rows have no provenance marker, so their words may be copied global preferences.
    // For inherited categories share only explicitly added words, never the global snapshot.
    fun localWords(category: LocalKeywordCategory): List<String> {
        val inherited = keywordList.followsGlobal ?: return emptyList()
        return if (category in inherited) keywordList.globalAdditions.words(category)
            else keywordList.words(category)
    }
    val open = localWords(LocalKeywordCategory.OPEN)
    return GroupRuleTemplate(
        referenceName = sourceName,
        triggerAtAll = triggerAtAll,
        triggerAttachments = TriggerAttachmentKind.entries.filter { it.name in triggerAttachments },
        // Kept as a legacy alias of the explicit local open words for older rule-pack readers.
        triggerKeywords = open,
        open = open,
        stop = localWords(LocalKeywordCategory.STOP),
        block = localWords(LocalKeywordCategory.BLOCK) - ignoredKeywords.map { it.trim() }.toSet(),
    )
}
