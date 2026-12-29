package com.campuseats.storage.backup

import androidx.room.withTransaction
import com.campuseats.campus.CampusDeliveryKey
import com.campuseats.campus.CampusDeliveryRule
import com.campuseats.campus.ruleForCampus
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.BookingWindowRulesEnvelope
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.ChannelEntryEntity
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.MerchantPickupPointEntity
import com.campuseats.storage.db.MerchantWithRelations
import com.campuseats.storage.db.PickupPointEntity
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.update.AppVersion
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

enum class TemplateDiffStatus { ADD, FILL, SKIP, AMBIGUOUS }

data class TemplateMerchantDiff internal constructor(
    val sourceId: String,
    val incoming: RulePackMerchant,
    val status: TemplateDiffStatus,
    val channels: List<RulePackChannel>,
    val pickupPoints: List<String>,
    val missingGroupTemplates: List<GroupRuleTemplate>,
    internal val target: MerchantWithRelations?,
    internal val defaults: List<String>,
    val candidates: List<MatchCandidate> = emptyList(),
    val missingContacts: List<RulePackContact> = emptyList(),
) {
    private val configuredSlots = target?.merchant?.toDomain()?.bookingWindowRules.orEmpty()
        .filter { it.isConfigured }.map { it.slot }.toSet()
    val missingWindows = incoming.bookingWindowRules.filter { it.isConfigured && it.slot !in configuredSlots }
    val missingRuleNote = incoming.ruleNote?.trim()?.takeIf { it.isNotEmpty() && target?.merchant?.ruleNote.isNullOrBlank() }
    val selectable get() = status == TemplateDiffStatus.ADD || status == TemplateDiffStatus.FILL
}

data class MatchCampus(
    val schoolId: String,
    val campusId: String? = null,
    val label: String? = null,
) {
    fun displayLabel(): String = label?.trim()?.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(schoolId.trim().takeIf { it.isNotEmpty() }, campusId?.trim()?.takeIf { it.isNotEmpty() })
            .joinToString(" · ")
}

data class MatchCandidate(
    val id: String,
    val name: String,
    val campuses: Set<MatchCampus>,
    val sharesContact: Boolean,
    val pickupPoints: List<String>,
)

sealed interface MatchDecision {
    data class Merge(val localId: String) : MatchDecision
    data object Separate : MatchDecision
    data object Skip : MatchDecision
}

internal data class MatchContext(
    val campus: MatchCampus? = null,
    val locals: Map<String, Set<MatchCampus>> = emptyMap(),
    val selected: Set<String>? = null,
    val decisions: Map<String, MatchDecision> = emptyMap(),
)

/**
 * 首次清单导入结果汇总：实际新增商家数、识别到的规则数，
 * 以及确认后才可见联系方式、可直接联系老板进群的商家名单。
 */
data class CatalogImportOutcome(
    val merchantCount: Int,
    val ruleCount: Int,
    val contactableMerchants: List<String>,
)

/**
 * 从确认后的预览与导入汇总构建结果：商家数取实际落库计数；
 * 规则数按预览中补缺的餐次窗口、开团模板和规则说明统计；
 * 联系方式只在确认后的交付包内读取，预览阶段不展示。
 */
fun buildCatalogImportOutcome(
    preview: TemplateImportPreview,
    summary: ImportSummary,
): CatalogImportOutcome {
    val selectable = preview.merchants.filter { it.selectable }
    val ruleCount = selectable.sumOf { diff ->
        diff.missingWindows.size + diff.missingGroupTemplates.size +
            if (diff.missingRuleNote != null) 1 else 0
    }
    val contactable = selectable.mapNotNull { diff ->
        val usable = diff.incoming.contacts.any { contact ->
            contact.phone.isNotBlank() || contact.wechatId.isNotBlank() ||
                contact.joinInstructions.isNotBlank()
        }
        if (usable) diff.incoming.name else null
    }
    return CatalogImportOutcome(
        merchantCount = summary.merchantsAdded,
        ruleCount = ruleCount,
        contactableMerchants = contactable,
    )
}

class TemplateImportPreview internal constructor(
    val pack: RulePack,
    val merchants: List<TemplateMerchantDiff>,
    internal val context: MatchContext = MatchContext(),
) {
    val decisions get() = context.decisions
    val reviewedIds get() = context.selected
    val needsDecision get() = merchants.any { it.sourceId in reviewedIds.orEmpty() && it.status == TemplateDiffStatus.AMBIGUOUS }
    val selectableIds get() = merchants.filter { it.selectable }.map { it.sourceId }.toSet()
}

internal const val PERSONAL_BACKUP_MESSAGE = "这是个人备份，请从导入全量备份打开"
internal const val BAD_FILE = "规则包内容损坏，请重新获取完整的 JSON 文件"
internal const val BAD_VERSION = "暂不支持此规则包格式，请更新今吃后重试"

internal open class RulePackFileError(message: String) : IllegalArgumentException(message)

internal class RulePackUpgradeRequired(
    val sender: AppVersion,
    val receiver: AppVersion,
) : RulePackFileError("分享者使用今吃 v${sender.name}，本机为 v${receiver.name}。请先升级今吃再导入。")

internal fun RulePack.checkCompatibility(receiver: AppVersion) {
    if (schemaVersion == LEGACY_RULE_PACK_VERSION) {
        if (senderAppVersion != null || contentVersion != null) throw RulePackFileError(BAD_FILE)
        return
    }
    if (schemaVersion != RULE_PACK_VERSION) throw RulePackFileError(BAD_VERSION)
    val sender = senderAppVersion ?: throw RulePackFileError(BAD_FILE)
    if (sender.code <= 0 || sender.name.isBlank() || sender.name.any(Char::isISOControl) ||
        contentVersion == null || contentVersion <= 0
    ) throw RulePackFileError(BAD_FILE)
    if (sender.code > receiver.code) throw RulePackUpgradeRequired(sender, receiver)
}

internal fun decodePublicFile(bytes: ByteArray): RulePack {
    if (BackupArchiveCodec.isZip(bytes)) throw RulePackFileError(PERSONAL_BACKUP_MESSAGE)
    try {
        val root = backupJson.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
        if (listOf("mode", "type").any { root[it]?.jsonPrimitive?.content == PERSONAL_FOOD_LIST_BACKUP } ||
            "personalLists" in root && root["mode"]?.jsonPrimitive?.content != "FULL"
        ) throw RulePackFileError(PERSONAL_LIST_ERROR)
        if (root["mode"]?.jsonPrimitive?.content == "FULL") throw RulePackFileError(PERSONAL_BACKUP_MESSAGE)
        val version = root.getValue("schemaVersion").jsonPrimitive.takeUnless { it.isString }?.intOrNull
            ?: throw RulePackFileError(BAD_FILE)
        return if ("type" in root) {
            if ("exportedAtEpochMillis" in root) throw RulePackFileError(PERSONAL_BACKUP_MESSAGE)
            require(root["type"]?.jsonPrimitive?.content == RULE_PACK_TYPE && "mode" !in root)
            if (version != RULE_PACK_VERSION && version != LEGACY_RULE_PACK_VERSION) throw RulePackFileError(BAD_VERSION)
            backupJson.decodeFromJsonElement<RulePack>(root)
        } else {
            require(root["mode"]?.jsonPrimitive?.content == "TEMPLATE")
            require("senderAppVersion" !in root && "contentVersion" !in root && "updatedAtEpochMillis" !in root)
            if (version !in BACKUP_SCHEMA_MIN_SUPPORTED..BACKUP_SCHEMA_VERSION) {
                throw RulePackFileError(BAD_VERSION)
            }
            backupJson.decodeFromJsonElement<BackupFile>(root).publicPack()
        }.validated()
    } catch (error: RulePackFileError) {
        throw error
    } catch (_: Exception) {
        // Parser exceptions can include untrusted file content.
        throw RulePackFileError(BAD_FILE)
    }
}

/** Resolve legacy identifiers only within this file. Drop every field outside the old public contract. */
internal fun BackupFile.publicPack(): RulePack {
    require(mode != BackupMode.PERSONAL_FOOD_LIST_BACKUP && personalLists == null) { PERSONAL_LIST_ERROR }
    require(mode == BackupMode.TEMPLATE) { PERSONAL_BACKUP_MESSAGE }
    require(schemaVersion in BACKUP_SCHEMA_MIN_SUPPORTED..BACKUP_SCHEMA_VERSION) { BAD_VERSION }
    require(merchants.distinctBy { it.id }.size == merchants.size && merchants.none { it.id.isBlank() })
    val entries = channels.groupBy { it.merchantId }
    return RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, exportedAtEpochMillis, merchants.map { dto ->
        RulePackMerchant(
            name = dto.name, aliases = dto.aliases, supplyMode = dto.supplyMode,
            venueKind = dto.venueKind,
            channels = entries[dto.id].orEmpty().mapNotNull { channel ->
                val platform = runCatching { ChannelPlatform.fromRaw(channel.platform) }.getOrNull()
                    ?: return@mapNotNull null
                val label = channel.label.ifBlank { ChannelPlatform.legacyDisplayName(channel.platform).orEmpty() }
                RulePackChannel(platform, label, channel.rawTarget)
            },
        )
    })
}

private fun cleanNames(values: List<String>) =
    values.map(String::trim).filter(String::isNotBlank).distinctBy(::normalizeName)

private fun BookingWindowRule.checkedWindow(): BookingWindowRule {
    require(listOfNotNull(openMinuteOfDay, cutoffMinuteOfDay, pickupMinuteOfDay).all { it in 0..1439 })
    require(openDayOffset in 0..14 && cutoffDayOffset in 0..14)
    require(weekDays.all { it in 1..7 } && monthDays.all { it in 1..31 })
    require(repeat != BookingRepeat.WEEKLY || weekDays.isNotEmpty())
    require(repeat != BookingRepeat.MONTHLY || monthDays.isNotEmpty())
    // Legacy windows implicitly opened yesterday if their opening time was later than today's cutoff.
    val window = if (openDayOffset == 0 && cutoffDayOffset == 0 && openMinuteOfDay != null &&
        cutoffMinuteOfDay != null && openMinuteOfDay > cutoffMinuteOfDay
    ) copy(openDayOffset = 1) else this
    require(window.validatePickupAfterCutoff() == null)
    return window
}

internal fun RulePack.validated(): RulePack {
    require(merchants.isNotEmpty() || recommendations.isNotEmpty()) { BAD_FILE }
    val normalizedCover = cover?.let { cover ->
        require(cover.kind in ListCover.KINDS) { BAD_FILE }
        cover.copy(
            illustration = cover.illustration?.trim().takeIf { !it.isNullOrEmpty() },
            image = cover.image?.trim().takeIf { !it.isNullOrEmpty() },
        )
    }
    return copy(
        themes = normalizeThemes(themes),
        cover = normalizedCover,
        recommendations = normalizeListRecommendations(recommendations).map { it.publicCopy() },
        merchants = merchants.map { row ->
            require(row.name.isNotBlank())
            if (row.isPlaceEntry) {
                require(row.placeId?.isNotBlank() == true) { BAD_FILE }
                require(row.placeKind != null) { BAD_FILE }
                PlaceKind.fromCode(row.placeKind)
                if (row.placeKind == PlaceKind.STALL.code) {
                    require(row.parentCanteenId?.isNotBlank() == true) { BAD_FILE }
                }
            } else {
                SupplyMode.fromCode(row.supplyMode)
                // 旧清单缺字段回落 GENERIC；未知非空编码在此显式失败，不静默归到默认场所类型。
                OnSiteKind.fromCode(row.venueKind)
            }
            val validatedCampusRules = row.campusDeliveryRules.also { rules ->
                require(rules.size <= CampusDeliveryRule.MAX_RULES_PER_MERCHANT) { BAD_FILE }
            }.map { rule ->
                val school = rule.school.trim()
                val campus = rule.campus.trim()
                val cutoffText = rule.cutoffText.trim()
                val ruleNote = rule.ruleNote.trim()
                require(school.length <= CampusDeliveryRule.MAX_SCHOOL_LEN) { BAD_FILE }
                require(campus.isNotEmpty() && campus.length <= CampusDeliveryRule.MAX_CAMPUS_LEN) { BAD_FILE }
                require(cutoffText.length <= CampusDeliveryRule.MAX_CUTOFF_TEXT_LEN) { BAD_FILE }
                require(ruleNote.length <= CampusDeliveryRule.MAX_RULE_NOTE_LEN) { BAD_FILE }
                rule.copy(
                    school = school,
                    campus = campus,
                    cutoffText = cutoffText,
                    bookingWindowRules = rule.bookingWindowRules.filter { it.isConfigured }
                        .map { it.checkedWindow() }.distinctBy { it.copy(id = "") },
                    pickupPoints = cleanNames(rule.pickupPoints),
                    ruleNote = ruleNote,
                )
            }
            require(validatedCampusRules.map { it.key }.distinct().size == validatedCampusRules.size) { BAD_FILE }
            row.copy(
                name = row.name.trim(),
                aliases = cleanNames(row.aliases),
                floor = row.floor?.trim()?.takeIf { it.isNotEmpty() },
                location = row.location?.trim()?.takeIf { it.isNotEmpty() },
                bookingWindowRules = row.bookingWindowRules.filter { it.isConfigured }
                    .map { it.checkedWindow() }.distinctBy { it.copy(id = "") },
                pickupPoints = cleanNames(row.pickupPoints),
                campusDeliveryRules = validatedCampusRules,
                contacts = if (schemaVersion == LEGACY_RULE_PACK_VERSION) emptyList() else row.contacts.map {
                    // ADR-0032：旧清单即便携带二维码也不导入、不校验图片，只保留文字联系方式。
                    it.copy(qrBase64 = "")
                }.distinct().onEach {
                    MerchantContactRepository.checkContactSize(it.wechatId, it.phone, it.joinInstructions)
                    require(it.wechatId.isNotBlank() || it.phone.isNotBlank() || it.joinInstructions.isNotBlank())
                },
                groupTemplates = row.groupTemplates.map { template ->
                    require(template.referenceName.isNotBlank())
                    template.copy(
                        referenceName = template.referenceName.trim(),
                        triggerKeywords = cleanNames(template.triggerKeywords),
                        open = cleanNames(template.open),
                        stop = cleanNames(template.stop),
                        block = cleanNames(template.block),
                        triggerAttachments = template.triggerAttachments.distinct(),
                    )
                }.distinctBy { normalizeName(it.referenceName) },
                channels = row.channels.filter { it.platform in TEMPLATE_CHANNEL_PLATFORMS }.map {
                    it.copy(
                        label = it.label.trim().ifEmpty { it.platform.displayName },
                        rawTarget = templateChannelTarget(it.platform, it.rawTarget),
                    )
                }.distinctBy { it.platform to normalizeName(it.label) },
                messageAccess = row.messageAccess?.normalized(),
                recommendedDish = row.recommendedDish?.normalized(),
            )
        })
}

private val groupNumber = Regex("""(?:第)?[0-9一二三四五六七八九十]+(?:号?群)?|群[0-9一二三四五六七八九十]+""")

private fun matchKeys(name: String, aliases: List<String>): Set<String> =
    (aliases + name).map(::normalizeName).filter { it.isNotEmpty() && !groupNumber.matches(it) }.toSet()

internal fun RulePackContact.keys() = listOfNotNull(
    normalizeName(wechatId).takeIf { it.isNotEmpty() }?.let { "wx:$it" },
    phone.filter(Char::isDigit).takeIf { it.isNotEmpty() }?.let { "tel:$it" },
)

private fun RulePackContact.isCoveredBy(existing: RulePackContact): Boolean =
    (normalizeName(wechatId).isEmpty() || normalizeName(wechatId) == normalizeName(existing.wechatId)) &&
        (phone.filter(Char::isDigit).isEmpty() || phone.filter(Char::isDigit) == existing.phone.filter(Char::isDigit)) &&
        (joinInstructions.isBlank() || joinInstructions.trim() == existing.joinInstructions.trim())

internal fun RulePack.withDeliveredContacts(
    selectedIds: Set<String>,
    deliveredContacts: Map<String, List<RulePackContact>>,
): RulePack {
    require(selectedIds.containsAll(deliveredContacts.keys))
    return copy(
        merchants = merchants.mapIndexed { index, row ->
            val delivered = deliveredContacts[index.toString()] ?: return@mapIndexed row
            row.copy(contacts = delivered)
        },
    ).validated()
}

internal suspend fun CampusEatsDatabase.previewPublicPack(
    pack: RulePack,
    context: MatchContext = MatchContext(),
): TemplateImportPreview {
    val index = mutableMapOf<String, MutableSet<String>>()
    val locals = merchantDao().getAllMerchants().filter { it.deletedAtEpochMillis == null }.associateBy { it.id }
    for (merchant in locals.values) {
        for (key in matchKeys(merchant.name, merchant.aliases)) index.getOrPut(key) { mutableSetOf() }.add(merchant.id)
    }
    val channels = merchantDao().getAllChannels().groupBy { it.merchantId }
    val refs = merchantDao().getAllCrossRefs().groupBy { it.merchantId }
    val groups = customGroupDao().getAllGroups().associateBy { it.id }
    val defaults = merchantPickupPointDao().listAll().groupBy { it.merchantId }
    val keys = pack.merchants.map { matchKeys(it.name, it.aliases) }
    val candidates = keys.map { names -> names.flatMap { index[it].orEmpty() }.toSet() }
    val pointNames = pickupPointDao().getAll().associate { it.id to it.name }
    val selectedKeys = pack.merchants.mapIndexed { i, row ->
        if (i.toString() in context.selected.orEmpty()) row.contacts.flatMap { it.keys() }.toSet() else emptySet()
    }
    val contactIndex = mutableMapOf<String, MutableSet<String>>()
    if (selectedKeys.any { it.isNotEmpty() }) {
        merchantContactDao().listAll().filter { it.merchantId in locals }.forEach { contact ->
            contact.forSharing().keys().forEach { key -> contactIndex.getOrPut(key) { mutableSetOf() }.add(contact.merchantId) }
        }
    }
    val contactUses = selectedKeys.flatten().groupingBy { it }.eachCount()
    val nameUses = keys.flatten().groupingBy { it }.eachCount()
    val targetUses = candidates.flatten().groupingBy { it }.eachCount()

    val rows = pack.merchants.mapIndexed { i, row ->
        val sourceId = i.toString()
        val decision = context.decisions[sourceId]
        val contacts = selectedKeys[i].flatMap { contactIndex[it].orEmpty() }.toSet()
        val matches = candidates[i] + contacts
        val options = matches.sorted().map { id ->
            MatchCandidate(
                id, locals.getValue(id).name, context.locals[id].orEmpty(), id in contacts,
                defaults[id].orEmpty().mapNotNull { pointNames[it.pickupPointId] },
            )
        }
        val campusConflict = context.campus?.let { incoming ->
            options.any { candidate -> candidate.campuses.isNotEmpty() && candidate.campuses.none {
                it.schoolId == incoming.schoolId &&
                    (it.campusId == null || incoming.campusId == null || it.campusId == incoming.campusId)
            } }
        } == true
        val ambiguous = campusConflict || keys[i].isEmpty() || keys[i].any { nameUses.getValue(it) > 1 } ||
            matches.size > 1 || candidates[i].any { targetUses.getValue(it) > 1 } ||
            (contacts - candidates[i]).isNotEmpty() || selectedKeys[i].any { contactUses.getValue(it) > 1 }
        val targetId = when (decision) {
            is MatchDecision.Merge -> decision.localId.also { require(it in matches) { "本机商家已变化，请重新核对" } }
            MatchDecision.Separate, MatchDecision.Skip -> null
            null -> matches.singleOrNull().takeUnless { ambiguous }
        }
        val target = targetId?.let { id ->
            MerchantWithRelations(
                locals.getValue(id), channels[id].orEmpty(), refs[id].orEmpty().mapNotNull { groups[it.groupId] },
            )
        }
        val knownChannels = target?.channels.orEmpty().map { it.platform to normalizeName(it.label) }.toSet()
        val missingChannels = row.channels.filterNot { (it.platform to normalizeName(it.label)) in knownChannels }
        val matchedCampusRule = if (row.campusDeliveryRules.isNotEmpty() && context.campus != null) {
            row.ruleForCampus(context.campus.schoolId, context.campus.campusId.orEmpty())
        } else null
        val incomingPickupPoints = when {
            row.campusDeliveryRules.isNotEmpty() && context.campus != null -> matchedCampusRule?.pickupPoints.orEmpty()
            else -> row.pickupPoints
        }
        val localPoints = defaults[target?.merchant?.id].orEmpty().map { it.pickupPointId }
        val knownPoints = localPoints.mapNotNull { pointNames[it] }.map(::normalizeName)
        val points = if (localPoints.isEmpty() || decision is MatchDecision.Merge) {
            incomingPickupPoints.filterNot { normalizeName(it) in knownPoints }
        } else emptyList()
        val knownTemplates = targetId?.let { publicGroupTemplateDao().listForMerchant(it) }.orEmpty()
        val qualifier = context.campus?.displayLabel()?.takeIf {
            target != null && normalizeName(row.name) == normalizeName(target.merchant.name)
        }
        val missingTemplates = row.missingTemplates(knownTemplates, decision is MatchDecision.Merge, qualifier)
        val knownContacts = if (sourceId !in context.selected.orEmpty() || target == null || row.contacts.isEmpty()) emptyList() else {
            merchantContactDao().listForMerchant(target.merchant.id).map { it.forSharing() }
        }
        val diff = TemplateMerchantDiff(
            i.toString(), row, TemplateDiffStatus.SKIP, missingChannels, points, missingTemplates, target, localPoints,
            candidates = options,
            missingContacts = row.contacts.filterNot { incoming -> knownContacts.any { incoming.isCoveredBy(it) } },
        )
        val status = when {
            decision == MatchDecision.Skip -> TemplateDiffStatus.SKIP
            row.isPlaceEntry -> TemplateDiffStatus.SKIP
            ambiguous && decision == null -> TemplateDiffStatus.AMBIGUOUS
            target == null -> TemplateDiffStatus.ADD
            missingChannels.isNotEmpty() || points.isNotEmpty() ||
                diff.missingWindows.isNotEmpty() || diff.missingRuleNote != null -> TemplateDiffStatus.FILL
            missingTemplates.isNotEmpty() || diff.missingContacts.isNotEmpty() -> TemplateDiffStatus.FILL
            else -> TemplateDiffStatus.SKIP
        }
        diff.copy(status = status)
    }
    return TemplateImportPreview(pack, rows, context)
}

private fun RulePackMerchant.missingTemplates(
    known: List<PublicGroupTemplateEntity>,
    explicitMerge: Boolean,
    qualifier: String? = null,
): List<GroupRuleTemplate> {
    val used = known.map { it.referenceKey }.toMutableSet()
    return groupTemplates.mapNotNull { template ->
        if (used.add(normalizeName(template.referenceName))) return@mapNotNull template
        if (!explicitMerge) return@mapNotNull null
        val base = "${template.referenceName} · ${qualifier?.takeIf { it.isNotBlank() } ?: name}"
        var label = template.referenceName
        var suffix = 1
        while (!used.add(normalizeName(label))) {
            val saved = known.find { it.referenceKey == normalizeName(label) }
            if (saved != null && saved.triggerAtAll == template.triggerAtAll &&
                saved.triggerAttachments == template.triggerAttachments.map { it.name } &&
                saved.keywordList.open.ifEmpty { saved.triggerKeywords } == template.open.ifEmpty { template.triggerKeywords } &&
                saved.keywordList.stop == template.stop && saved.keywordList.block == template.block
            ) return@mapNotNull null
            label = if (suffix == 1) base else "$base $suffix"
            suffix++
        }
        template.copy(referenceName = label)
    }
}

internal suspend fun CampusEatsDatabase.commitPublicPack(
    preview: TemplateImportPreview,
    selectedIds: Set<String>,
    now: Long,
): ImportSummary = withTransaction {
    val selected = preview.merchants.filter { it.sourceId in selectedIds }
    require(selected.size == selectedIds.size && selected.none { it.status == TemplateDiffStatus.AMBIGUOUS }) {
        "请先核对疑似重复商家"
    }
    require(preview.reviewedIds == selectedIds ||
        (preview.reviewedIds == null && selected.none { it.incoming.contacts.isNotEmpty() })) { "请先核对选中范围" }
    val fresh = previewPublicPack(preview.pack, preview.context).merchants.filter { it.sourceId in selectedIds }
    require(fresh == selected) { "商家资料在预览后有变化，请重新预览并确认" }

    val summary = ImportSummary(
        skipped = preview.merchants.size - selected.size,
        merchantsFilled = 0,
    )
    val points = pickupPointDao().getAll().associateBy { normalizeName(it.name) }.toMutableMap()
    val written = mutableSetOf<String>()
    for (original in fresh) {
        // Several confirmed rows may add data to the same shop. Recompute gaps after prior writes.
        val diff = if (original.target?.merchant?.id in written) {
            previewPublicPack(preview.pack, preview.context).merchants.single { it.sourceId == original.sourceId }
        } else original
        val row = diff.incoming
        val local = diff.target?.merchant
        val id = local?.id ?: UUID.randomUUID().toString()
        if (preview.decisions[diff.sourceId] == MatchDecision.Skip || row.isPlaceEntry) {
            summary.skipped++
            continue
        }
        summary.localMerchantIds[diff.sourceId] = id
        if (!diff.selectable) {
            summary.skipped++
            continue
        }
        if (local != null) summary.merchantsFilled = (summary.merchantsFilled ?: 0) + 1
        written.add(id)
        // Never persist external ids. A missing slot may have several distinct repeat schedules.
        val additions = diff.missingWindows.map { it.copy(id = UUID.randomUUID().toString()) }
        val windows = if (additions.isEmpty()) local?.lunchBookingWindow else {
            BookingWindowRulesEnvelope(local?.lunchBookingWindow?.rules.orEmpty() + additions)
        }
        val packSourceLabel = preview.pack.name?.takeIf { it.isNotBlank() }
            ?: preview.pack.author?.takeIf { it.isNotBlank() }
        val incomingPublicIntro = row.publicIntro?.trim()?.takeIf { it.isNotEmpty() }
        if (local == null) {
            merchantDao().insertMerchant(MerchantEntity(
                id = id, name = row.name, aliases = row.aliases, supplyMode = SupplyMode.fromCode(row.supplyMode),
                venueKind = OnSiteKind.fromCode(row.venueKind),
                stance = MerchantStance.TO_EXPLORE, noteUrl = null, notes = null, personalReview = null,
                publicIntro = incomingPublicIntro, menuText = null, ruleNote = diff.missingRuleNote,
                canteen = row.canteen?.trim()?.takeIf { it.isNotEmpty() },
                floor = row.floor?.trim()?.takeIf { it.isNotEmpty() },
                stall = row.stall?.trim()?.takeIf { it.isNotEmpty() },
                lunchBookingWindow = windows, dinnerBookingWindow = null, schedule = MerchantSchedule.PERMANENT,
                openOnEpochDay = null, isArchived = false, deletedAtEpochMillis = null,
                createdAtEpochMillis = now, updatedAtEpochMillis = now,
            ))
            summary.merchantsAdded++
        } else if (additions.isNotEmpty() || diff.missingRuleNote != null ||
            (local.publicIntro == null && incomingPublicIntro != null) ||
            local.canteen == null && row.canteen?.trim().orEmpty().isNotEmpty() ||
            local.floor == null && row.floor?.trim().orEmpty().isNotEmpty() ||
            local.stall == null && row.stall?.trim().orEmpty().isNotEmpty()
        ) {
            merchantDao().updateMerchant(local.copy(
                ruleNote = diff.missingRuleNote ?: local.ruleNote,
                publicIntro = incomingPublicIntro ?: local.publicIntro,
                canteen = local.canteen ?: row.canteen?.trim()?.takeIf { it.isNotEmpty() },
                floor = local.floor ?: row.floor?.trim()?.takeIf { it.isNotEmpty() },
                stall = local.stall ?: row.stall?.trim()?.takeIf { it.isNotEmpty() },
                lunchBookingWindow = windows, updatedAtEpochMillis = now,
            ))
        }
        diff.missingContacts.forEach { contact ->
            merchantContactDao().insert(MerchantContact(
                merchantId = id, wechatId = contact.wechatId, phone = contact.phone,
                qrBase64 = "", joinInstructions = contact.joinInstructions,
                sourceLabel = packSourceLabel,
            ))
        }
        merchantDao().insertChannels(diff.channels.map {
            ChannelEntryEntity(UUID.randomUUID().toString(), id, it.platform, it.label, it.rawTarget, false, now)
        })
        summary.channelsAdded += diff.channels.size
        merchantPickupPointDao().insertAll(diff.pickupPoints.mapIndexed { index, name ->
            val point = points.getOrPut(normalizeName(name)) {
                val created = PickupPointEntity(UUID.randomUUID().toString(), name, emptyList(), points.size, now, now)
                pickupPointDao().insert(created)
                created
            }
            MerchantPickupPointEntity(id, point.id, diff.defaults.size + index)
        })
        publicGroupTemplateDao().upsertAll(diff.missingGroupTemplates.map { template ->
            val key = normalizeName(template.referenceName)
            PublicGroupTemplateEntity(
                id = UUID.nameUUIDFromBytes("$id|$key".toByteArray()).toString(),
                merchantId = id,
                referenceName = template.referenceName,
                referenceKey = key,
                triggerAtAll = template.triggerAtAll,
                triggerAttachments = template.triggerAttachments.map { it.name },
                triggerKeywords = template.triggerKeywords,
                keywordList = com.campuseats.parser.StoredKeywordList(
                    open = template.open.ifEmpty { template.triggerKeywords },
                    stop = template.stop,
                    block = template.block,
                    followsGlobal = emptySet(),
                ),
            )
        })
    }
    summary
}
