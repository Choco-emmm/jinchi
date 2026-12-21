package com.campuseats.storage.backup

import androidx.room.withTransaction
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.BookingWindowRulesEnvelope
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.ContactQrImage
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.ChannelEntryEntity
import com.campuseats.storage.db.CustomGroupEntity
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.MerchantGroupCrossRef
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
    val groups: List<String>,
    val pickupPoints: List<String>,
    val missingGroupTemplates: List<GroupRuleTemplate>,
    internal val target: MerchantWithRelations?,
    private val defaults: List<String>,
    val missingContacts: List<RulePackContact> = emptyList(),
) {
    private val configuredSlots = target?.merchant?.toDomain()?.bookingWindowRules.orEmpty()
        .filter { it.isConfigured }.map { it.slot }.toSet()
    val missingWindows = incoming.bookingWindowRules.filter { it.isConfigured && it.slot !in configuredSlots }
    val missingRuleNote = incoming.ruleNote?.trim()?.takeIf { it.isNotEmpty() && target?.merchant?.ruleNote.isNullOrBlank() }
    val selectable get() = status == TemplateDiffStatus.ADD || status == TemplateDiffStatus.FILL
}

class TemplateImportPreview internal constructor(
    val pack: RulePack,
    val merchants: List<TemplateMerchantDiff>,
) {
    val selectableIds get() = merchants.filter { it.selectable }.map { it.sourceId }.toSet()
}

internal const val PERSONAL_BACKUP_MESSAGE = "这是个人备份，请从导入全量备份打开"
private const val BAD_FILE = "规则包内容损坏，请重新获取完整的 JSON 文件"
private const val BAD_VERSION = "暂不支持此规则包格式，请更新今吃后重试"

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
    require(mode == BackupMode.TEMPLATE) { PERSONAL_BACKUP_MESSAGE }
    require(schemaVersion in BACKUP_SCHEMA_MIN_SUPPORTED..BACKUP_SCHEMA_VERSION) { BAD_VERSION }
    val groupNames = groups.associate { it.id to it.name }
    require(groupNames.size == groups.size && groups.none { it.id.isBlank() })
    require(merchants.distinctBy { it.id }.size == merchants.size && merchants.none { it.id.isBlank() })
    val entries = channels.groupBy { it.merchantId }
    return RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, exportedAtEpochMillis, merchants.map { dto ->
        RulePackMerchant(
            name = dto.name, aliases = dto.aliases, supplyMode = dto.supplyMode,
            groups = dto.groupIds.mapNotNull(groupNames::get),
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
    require(merchants.isNotEmpty()) { BAD_FILE }
    return copy(merchants = merchants.map { row ->
        require(row.name.isNotBlank())
        SupplyMode.fromCode(row.supplyMode)
        row.copy(
            name = row.name.trim(),
            aliases = cleanNames(row.aliases),
            bookingWindowRules = row.bookingWindowRules.filter { it.isConfigured }
                .map { it.checkedWindow() }.distinctBy { it.copy(id = "") },
            groups = cleanNames(row.groups),
            pickupPoints = cleanNames(row.pickupPoints),
            contacts = if (schemaVersion == LEGACY_RULE_PACK_VERSION) emptyList() else row.contacts.distinct().onEach {
                MerchantContactRepository.checkContactSize(it.wechatId, it.phone, it.qrBase64, it.joinInstructions)
                require(it.qrBase64.isNotEmpty() || it.wechatId.isNotBlank() ||
                    it.phone.isNotBlank() || it.joinInstructions.isNotBlank())
                if (it.qrBase64.isNotEmpty()) requireNotNull(ContactQrImage.decode(it.qrBase64)).recycle()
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
        )
    })
}

private val groupNumber = Regex("""(?:第)?[0-9一二三四五六七八九十]+(?:号?群)?""")

private fun matchKeys(name: String, aliases: List<String>): Set<String> =
    (aliases + name).map(::normalizeName).filter { it.isNotEmpty() && !groupNumber.matches(it) }.toSet()

internal suspend fun CampusEatsDatabase.previewPublicPack(pack: RulePack): TemplateImportPreview {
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
    val publicTemplates = pack.merchants.indices.associate { index ->
        val targetId = candidates[index].singleOrNull()
        index to (targetId?.let { publicGroupTemplateDao().listForMerchant(it) } ?: emptyList())
    }
    val nameUses = keys.flatten().groupingBy { it }.eachCount()
    val targetUses = candidates.flatten().groupingBy { it }.eachCount()

    val rows = pack.merchants.mapIndexed { i, row ->
        val matches = candidates[i]
        val target = matches.singleOrNull()?.let { id ->
            MerchantWithRelations(
                locals.getValue(id), channels[id].orEmpty(), refs[id].orEmpty().mapNotNull { groups[it.groupId] },
            )
        }
        val knownChannels = target?.channels.orEmpty().map { it.platform to normalizeName(it.label) }.toSet()
        val missingChannels = row.channels.filterNot { (it.platform to normalizeName(it.label)) in knownChannels }
        val knownGroups = target?.groups.orEmpty().map { normalizeName(it.name) }.toSet()
        val missingGroups = row.groups.filterNot { normalizeName(it) in knownGroups }
        val localPoints = defaults[target?.merchant?.id].orEmpty().map { it.pickupPointId }
        val points = if (localPoints.isEmpty()) row.pickupPoints else emptyList()
        val knownTemplateNames = publicTemplates[i].orEmpty().map { it.referenceKey }.toSet()
        val missingTemplates = row.groupTemplates.filterNot { normalizeName(it.referenceName) in knownTemplateNames }
        val knownContacts = if (target == null || row.contacts.isEmpty()) emptySet() else {
            merchantContactDao().listForMerchant(target.merchant.id).map { it.forSharing() }.toSet()
        }
        val diff = TemplateMerchantDiff(
            i.toString(), row, TemplateDiffStatus.SKIP, missingChannels, missingGroups, points, missingTemplates, target, localPoints,
            missingContacts = row.contacts.filterNot { it in knownContacts },
        )
        val status = when {
            keys[i].isEmpty() || keys[i].any { nameUses.getValue(it) > 1 } ||
                matches.size > 1 || matches.any { targetUses.getValue(it) > 1 } -> TemplateDiffStatus.AMBIGUOUS
            target == null -> TemplateDiffStatus.ADD
            missingChannels.isNotEmpty() || missingGroups.isNotEmpty() || points.isNotEmpty() ||
                diff.missingWindows.isNotEmpty() || diff.missingRuleNote != null -> TemplateDiffStatus.FILL
            missingTemplates.isNotEmpty() || diff.missingContacts.isNotEmpty() -> TemplateDiffStatus.FILL
            else -> TemplateDiffStatus.SKIP
        }
        diff.copy(status = status)
    }
    return TemplateImportPreview(pack, rows)
}

internal suspend fun CampusEatsDatabase.commitPublicPack(
    preview: TemplateImportPreview,
    selectedIds: Set<String>,
    now: Long,
): ImportSummary = withTransaction {
    require(preview.selectableIds.containsAll(selectedIds)) { "只能选择新增或补缺的商家" }
    val selected = preview.merchants.filter { it.sourceId in selectedIds }
    val fresh = previewPublicPack(preview.pack).merchants.filter { it.sourceId in selectedIds }
    require(fresh == selected) { "商家资料在预览后有变化，请重新预览并确认" }

    val summary = ImportSummary(
        skipped = preview.merchants.size - selected.size,
        merchantsFilled = fresh.count { it.status == TemplateDiffStatus.FILL },
    )
    val groups = customGroupDao().getAllGroups().associateBy { normalizeName(it.name) }.toMutableMap()
    val points = pickupPointDao().getAll().associateBy { normalizeName(it.name) }.toMutableMap()
    var groupOrder = customGroupDao().maxSortOrder()
    for (diff in fresh) {
        val row = diff.incoming
        val local = diff.target?.merchant
        val id = local?.id ?: UUID.randomUUID().toString()
        // Never persist external ids. A missing slot may have several distinct repeat schedules.
        val additions = diff.missingWindows.map { it.copy(id = UUID.randomUUID().toString()) }
        val windows = if (additions.isEmpty()) local?.lunchBookingWindow else {
            BookingWindowRulesEnvelope(local?.lunchBookingWindow?.rules.orEmpty() + additions)
        }
        if (local == null) {
            merchantDao().insertMerchant(MerchantEntity(
                id = id, name = row.name, aliases = row.aliases, supplyMode = SupplyMode.fromCode(row.supplyMode),
                stance = MerchantStance.TO_EXPLORE, noteUrl = null, notes = null, menuText = null, ruleNote = diff.missingRuleNote,
                lunchBookingWindow = windows, dinnerBookingWindow = null, schedule = MerchantSchedule.PERMANENT,
                openOnEpochDay = null, isArchived = false, deletedAtEpochMillis = null,
                createdAtEpochMillis = now, updatedAtEpochMillis = now,
            ))
            summary.merchantsAdded++
        } else if (additions.isNotEmpty() || diff.missingRuleNote != null) {
            merchantDao().updateMerchant(local.copy(
                ruleNote = diff.missingRuleNote ?: local.ruleNote,
                lunchBookingWindow = windows, updatedAtEpochMillis = now,
            ))
        }
        diff.missingContacts.forEach { contact ->
            merchantContactDao().insert(MerchantContact(
                merchantId = id, wechatId = contact.wechatId, phone = contact.phone,
                qrBase64 = contact.qrBase64, joinInstructions = contact.joinInstructions,
            ))
        }
        merchantDao().insertChannels(diff.channels.map {
            ChannelEntryEntity(UUID.randomUUID().toString(), id, it.platform, it.label, it.rawTarget, false, now)
        })
        summary.channelsAdded += diff.channels.size
        merchantDao().insertGroupCrossRefs(diff.groups.map { name ->
            val group = groups.getOrPut(normalizeName(name)) {
                val created = CustomGroupEntity(UUID.randomUUID().toString(), name, ++groupOrder, now)
                customGroupDao().insertGroup(created)
                summary.groupsAdded++
                created
            }
            MerchantGroupCrossRef(id, group.id)
        })
        merchantPickupPointDao().insertAll(diff.pickupPoints.mapIndexed { index, name ->
            val point = points.getOrPut(normalizeName(name)) {
                val created = PickupPointEntity(UUID.randomUUID().toString(), name, emptyList(), points.size, now, now)
                pickupPointDao().insert(created)
                created
            }
            MerchantPickupPointEntity(id, point.id, index)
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
