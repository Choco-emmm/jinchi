package com.campuseats.ui.lists

import com.campuseats.campus.takedownLabel

import com.campuseats.campus.AuthorWork
import com.campuseats.campus.ContactRestriction
import com.campuseats.campus.FeedbackItem
import com.campuseats.campus.ListScope
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_MULTI_CAMPUS
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.SCOPE_SINGLE_CAMPUS
import com.campuseats.campus.Submission
import com.campuseats.campus.computePartialRevisionDiff
import com.campuseats.campus.forReview
import com.campuseats.campus.scope
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.displayTitle

/**
 * 首次公开投稿需要审核的原因说明（C05 · #647）。
 */
const val FIRST_SUBMISSION_REVIEW_EXPLANATION =
    "首次公开投稿需要人工审核：审核会核对适用范围、商家信息与公开联系方式是否符合规范，确认不含私人群聊或未授权信息后再向其他同学公开。审核期间本机草稿会完整保留，你可以随时回来查看进度。"

/** 稳定检查项分类代码；禁止使用 `::class.simpleName` 持久化或序列化。 */
enum class PublishCheckKind(val code: String) {
    DUPLICATE_RECOMMENDATION("DUPLICATE_RECOMMENDATION"),
    MISSING_PICKUP_POINTS("MISSING_PICKUP_POINTS"),
    MISSING_CONTACTS("MISSING_CONTACTS"),
    PENDING_FEEDBACK("PENDING_FEEDBACK"),
    LOCAL_DIFFS("LOCAL_DIFFS"),
    DISABLED_CONTACT("DISABLED_CONTACT"),
    MISSING_REQUIRED_FIELDS("MISSING_REQUIRED_FIELDS"),
}

/** 检查项严重级别：常规缺失仅提醒不阻断，停用联系方式或必要公开字段缺失不可绕过。 */
enum class PublishCheckSeverity(val code: String) {
    REMINDER("REMINDER"),
    BLOCKER("BLOCKER"),
}

/** 投稿前检查清单单项；不含任何数字评分。 */
data class PublishCheckItem(
    val id: String,
    val kind: PublishCheckKind,
    val severity: PublishCheckSeverity,
    val title: String,
    val detail: String,
    val jumpTargetId: String,
    val actionLabel: String,
)

/** 投稿前检查结果汇总；刻意不提供数值分数。 */
data class PublishChecklistReport(
    val items: List<PublishCheckItem>,
) {
    val blockers: List<PublishCheckItem>
        get() = items.filter { it.severity == PublishCheckSeverity.BLOCKER }

    val reminders: List<PublishCheckItem>
        get() = items.filter { it.severity == PublishCheckSeverity.REMINDER }

    val hasDisabledContactConflict: Boolean
        get() = items.any { it.kind == PublishCheckKind.DISABLED_CONTACT }

    val canSubmit: Boolean
        get() = blockers.isEmpty()
}

/** 作品审核/发布阶段稳定代码。 */
enum class PublishWorkStage(val code: String, val label: String) {
    DRAFT("DRAFT", "未投稿"),
    PENDING("PENDING", "审核中"),
    PUBLISHED("PUBLISHED", "已发布"),
    RETURNED("RETURNED", "已退回"),
    REMOVED("REMOVED", "已下架"),
}

/** 面向作者的审核进度与后续操作摘要。 */
data class PublishStatusSummary(
    val stage: PublishWorkStage,
    val workId: String?,
    val contentVersion: Int,
    val title: String,
    val headline: String,
    val explanation: String,
    val returnReason: String? = null,
    val canOpenPublished: Boolean = false,
    val canResumeReturnEdit: Boolean = false,
)

/** 公开投稿脱敏投影与摘要预览。 */
data class PublicSubmissionPreview(
    val submission: Submission,
    val scopeSummary: String,
    val sourceOriginText: String?,
    val merchantCount: Int,
    val recommendationCount: Int,
    val selectedContactCount: Int,
    val strippedChannelCount: Int,
    val strippedQrCount: Int,
    val strippedPrivateLinkCount: Int,
)

/**
 * 生成严格脱敏后的公开投稿投影：
 * - 严格剥离私人群聊/渠道（`channels = emptyList()`）
 * - 严格剥离联系人二维码（`qrBase64 = ""`）
 * - 仅保留本次勾选的公开文字联系方式
 * - 剥离推荐项中的本机私有菜单/场所关联 ID
 * - 保留适用范围（4 种范围）与派生出处
 */
fun buildPublicSubmissionPreview(
    draft: CampusListDraft,
    authorNickname: String = "",
    selectedContactsByMerchantKey: Map<String, Set<RulePackContact>> = defaultSelectedContacts(draft),
): PublicSubmissionPreview {
    val selectedByIndex = draft.merchants.keys.mapIndexed { index, key ->
        index to selectedContactsByMerchantKey[key].orEmpty().filter { it.hasPublicTextField() }.toSet()
    }.toMap()

    val rawSubmission = draft.forReview(
        nickname = authorNickname,
        selectedContacts = selectedByIndex,
    )
    // forReview 已按投稿协议移除本机渠道、二维码与私有回链。切换范围后不能发送旧校区。
    val sanitizedSubmission = rawSubmission.copy(
        school = rawSubmission.school.trim().takeIf { draft.scopeKind == SCOPE_SINGLE_CAMPUS }.orEmpty(),
        campus = rawSubmission.campus.trim().takeIf { draft.scopeKind == SCOPE_SINGLE_CAMPUS }.orEmpty(),
        name = rawSubmission.name.trim(),
        author = rawSubmission.author.trim(),
        note = rawSubmission.note.trim(),
    )

    val strippedChannelCount = draft.merchants.values.sumOf { it.channels.size }
    val strippedQrCount = draft.merchants.values.sumOf { merchant ->
        merchant.contacts.count { it.qrBase64.isNotBlank() }
    }
    val strippedPrivateLinkCount = draft.recommendations.count {
        !it.sourceMenuItemId.isNullOrBlank() || !it.sourcePlaceId.isNullOrBlank()
    }
    val selectedContactCount = sanitizedSubmission.merchants.sumOf { it.contacts.size }
    val sourceOriginText = sanitizedSubmission.derivedFrom?.let { origin ->
        val authorPart = origin.author.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val versionPart = if (origin.version > 0) " · 第${origin.version}版" else ""
        "派生自《${origin.name.ifBlank { origin.workId }}》$authorPart$versionPart"
    }

    return PublicSubmissionPreview(
        submission = sanitizedSubmission,
        scopeSummary = formatPublishScopeSummary(draft.scope()),
        sourceOriginText = sourceOriginText,
        merchantCount = sanitizedSubmission.merchants.size,
        recommendationCount = sanitizedSubmission.recommendations.size,
        selectedContactCount = selectedContactCount,
        strippedChannelCount = strippedChannelCount,
        strippedQrCount = strippedQrCount,
        strippedPrivateLinkCount = strippedPrivateLinkCount,
    )
}

/** 首投不预选本机资料。修订仅沿用本作品同一条目已经明确投稿的文字联系方式。 */
fun defaultSelectedContacts(
    draft: CampusListDraft,
    work: AuthorWork? = null,
): Map<String, Set<RulePackContact>> {
    if (work == null || work.id != draft.workId) return emptyMap()
    val submitted = work.entryIds.zip(work.content.merchants).toMap()
    return draft.merchants.mapValues { (key, merchant) ->
        val previous = submitted[draft.entryIds[key]]?.contacts.orEmpty()
        merchant.contacts.filter { it.hasPublicTextField() && it.copy(qrBase64 = "") in previous }.toSet()
    }
}

/**
 * 纯函数投稿前检查清单：
 * 1. 重复推荐（提醒，不阻断）
 * 2. 缺少取餐点（提醒，不阻断）
 * 3. 缺少公开联系方式（提醒，不阻断）
 * 4. 未处理的读者反馈（提醒，不阻断）
 * 5. 本机未同步差异（提醒，不阻断）
 * 6. 已停用的联系方式（阻断，绝不允许绕过）
 * 7. 公开投稿必要基础字段（标题、署名、有效适用范围、至少一条内容；阻断）
 */
fun evaluatePublishChecklist(
    draft: CampusListDraft,
    selectedContactsByMerchantKey: Map<String, Set<RulePackContact>> = defaultSelectedContacts(draft),
    existingWork: AuthorWork? = null,
    pendingFeedback: List<FeedbackItem> = emptyList(),
    contactRestrictions: List<ContactRestriction> = emptyList(),
    localPendingSyncCount: Int = 0,
    authorNickname: String = "",
): PublishChecklistReport {
    val items = mutableListOf<PublishCheckItem>()

    // 1. 必要公开字段检查（确保服务端校验与范围合法）
    if (draft.name.trim().isEmpty()) {
        items += PublishCheckItem(
            id = "req_title",
            kind = PublishCheckKind.MISSING_REQUIRED_FIELDS,
            severity = PublishCheckSeverity.BLOCKER,
            title = "需要填写公开食单名称",
            detail = "公开投稿需要一个明确的食单标题，方便其他同学辨认。",
            jumpTargetId = "meta",
            actionLabel = "去填写",
        )
    }
    if (draft.author.ifBlank { authorNickname }.trim().isEmpty()) {
        items += PublishCheckItem(
            id = "req_author",
            kind = PublishCheckKind.MISSING_REQUIRED_FIELDS,
            severity = PublishCheckSeverity.BLOCKER,
            title = "需要填写公开署名",
            detail = "公开投稿将展示你的作者署名，可先填写署名或登录后使用昵称。",
            jumpTargetId = "meta",
            actionLabel = "去填写",
        )
    }
    if (draft.merchants.isEmpty() && draft.recommendations.isEmpty()) {
        items += PublishCheckItem(
            id = "req_entries",
            kind = PublishCheckKind.MISSING_REQUIRED_FIELDS,
            severity = PublishCheckSeverity.BLOCKER,
            title = "食单里还没有推荐条目",
            detail = "请至少添加一家商家或一条单品/场所推荐后再公开投稿。",
            jumpTargetId = "editor",
            actionLabel = "去添加",
        )
    }
    val currentScope = draft.scope()
    if (!currentScope.isValid()) {
        items += PublishCheckItem(
            id = "req_scope",
            kind = PublishCheckKind.MISSING_REQUIRED_FIELDS,
            severity = PublishCheckSeverity.BLOCKER,
            title = "请完善适用范围",
            detail = when (currentScope.kind) {
                SCOPE_SINGLE_CAMPUS -> "单校区投稿需填写学校全称和校区。"
                SCOPE_MULTI_CAMPUS -> "多校区投稿至少需要选择 2 个有效校区。"
                SCOPE_REGION -> "地域投稿需选择所属地域。"
                else -> "请选择有效的适用范围。"
            },
            jumpTargetId = "scope",
            actionLabel = "去选择",
        )
    }

    // 2. 已停用的联系方式（绝对不可绕过的阻断项）
    val activeRestrictions = contactRestrictions.filter { it.appeal?.status != "approved" }
    if (activeRestrictions.isNotEmpty()) {
        draft.merchants.forEach { (localKey, merchant) ->
            val entryId = draft.entryIds[localKey]
            val selectedContacts = selectedContactsByMerchantKey[localKey].orEmpty()
            val matchedRestrictions = activeRestrictions.filter { restriction ->
                (restriction.workId == draft.workId && restriction.entryId == entryId) ||
                    (restriction.workId == draft.sourceWorkId && restriction.entryId == draft.sourceEntryIds[localKey]) ||
                    (restriction.merchantName.isNotBlank() &&
                        restriction.merchantName.trim().equals(merchant.name.trim(), ignoreCase = true))
            }
            matchedRestrictions.forEach { restriction ->
                val stillPresent = selectedContacts.any { contact ->
                    matchesDisabledContact(contact, restriction)
                }
                if (stillPresent) {
                    val fieldLabel = publishContactFieldLabel(restriction.field)
                    val valueHint = restriction.maskedValue.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                    items += PublishCheckItem(
                        id = "disabled_${localKey}_${restriction.field}_${restriction.ref}",
                        kind = PublishCheckKind.DISABLED_CONTACT,
                        severity = PublishCheckSeverity.BLOCKER,
                        title = "${merchant.name} 含有已停用的$fieldLabel$valueHint",
                        detail = buildString {
                            append("该联系方式已停用，不可绕过限制直接提交。")
                            if (restriction.reason.isNotBlank()) append("原因：${restriction.reason}。")
                            if (restriction.nextStep.isNotBlank()) append("建议：${restriction.nextStep}")
                        },
                        jumpTargetId = "contact:$localKey:${restriction.field}",
                        actionLabel = "取消勾选或替换",
                    )
                }
            }
        }
    }

    // 3. 重复推荐检查（提醒，不阻断）
    val seenMerchantNames = mutableMapOf<String, String>()
    draft.merchants.forEach { (localKey, merchant) ->
        val normalized = merchant.name.trim().lowercase()
        if (normalized.isNotEmpty()) {
            val firstKey = seenMerchantNames[normalized]
            if (firstKey != null) {
                items += PublishCheckItem(
                    id = "dup_merchant_$localKey",
                    kind = PublishCheckKind.DUPLICATE_RECOMMENDATION,
                    severity = PublishCheckSeverity.REMINDER,
                    title = "发现重复商家「${merchant.name.trim()}」",
                    detail = "同一份食单里出现了同名商家，建议合并或去重；不处理也可继续投稿。",
                    jumpTargetId = "merchant:$localKey",
                    actionLabel = "去核对",
                )
            } else {
                seenMerchantNames[normalized] = localKey
            }
        }
    }

    val seenRecKeys = mutableMapOf<String, String>()
    draft.recommendations.forEach { rec ->
        val normalizedName = rec.name.trim().lowercase()
        if (normalizedName.isEmpty()) return@forEach
        val dedupeKey = listOf(
            rec.kind,
            normalizedName,
            rec.merchantName.trim().lowercase(),
            rec.placeName.trim().lowercase(),
        ).joinToString("|")
        val duplicateOfMerchant = rec.kind == ListRecommendation.KIND_PLACE && normalizedName in seenMerchantNames
        if (dedupeKey in seenRecKeys || duplicateOfMerchant) {
            items += PublishCheckItem(
                id = "dup_rec_${rec.id}",
                kind = PublishCheckKind.DUPLICATE_RECOMMENDATION,
                severity = PublishCheckSeverity.REMINDER,
                title = "发现重复推荐「${rec.name.trim()}」",
                detail = "食单中存在相同推荐条目，可按需去重；不会阻止提交。",
                jumpTargetId = "recommendation:${rec.id}",
                actionLabel = "去核对",
            )
        } else {
            seenRecKeys[dedupeKey] = rec.id
        }
    }

    // 4. 缺少取餐点与缺少联系方式检查（提醒，不阻断）
    draft.merchants.forEach { (localKey, merchant) ->
        if (merchant.isPlaceEntry) return@forEach
        if (merchant.pickupPoints.isEmpty()) {
            items += PublishCheckItem(
                id = "missing_pickup_$localKey",
                kind = PublishCheckKind.MISSING_PICKUP_POINTS,
                severity = PublishCheckSeverity.REMINDER,
                title = "「${merchant.name}」未填写取餐点",
                detail = "补充常见取餐点能帮同学更快拿餐；暂不填写也可以直接投稿。",
                jumpTargetId = "merchant:$localKey",
                actionLabel = "去补充",
            )
        }
        val selectedContacts = (selectedContactsByMerchantKey[localKey].orEmpty())
            .filter { it.hasPublicTextField() }
        if (selectedContacts.isEmpty()) {
            items += PublishCheckItem(
                id = "missing_contact_$localKey",
                kind = PublishCheckKind.MISSING_CONTACTS,
                severity = PublishCheckSeverity.REMINDER,
                title = "「${merchant.name}」未勾选公开联系方式",
                detail = "不附带联系方式也可以投稿；如需方便同学联系可勾选微信号、电话或入群文字说明。",
                jumpTargetId = "contact:$localKey:all",
                actionLabel = "去查看",
            )
        }
    }

    // 5. 待处理的读者反馈（提醒，不阻断）
    val openFeedback = pendingFeedback.filter { item ->
        item.status == "open" && item.workId == draft.workId
    }
    if (openFeedback.isNotEmpty()) {
        val first = openFeedback.first()
        items += PublishCheckItem(
            id = "pending_feedback_${first.id}",
            kind = PublishCheckKind.PENDING_FEEDBACK,
            severity = PublishCheckSeverity.REMINDER,
            title = "还有 ${openFeedback.size} 条待处理的读者反馈",
            detail = "例如「${first.merchantName.ifBlank { first.workName }}」：${first.message.take(40)}。可先采纳后再提交，也可直接投稿。",
            jumpTargetId = "feedback:${first.id}",
            actionLabel = "去查看",
        )
    }

    // 6. 本机未同步差异（提醒，不阻断）
    if (existingWork != null && draft.workId == existingWork.id) {
        val diff = computePartialRevisionDiff(
            baseWork = existingWork,
            draft = draft,
            nickname = authorNickname.ifBlank { draft.author },
        )
        if (!diff.isEmpty) {
            items += PublishCheckItem(
                id = "local_diff_${existingWork.id}",
                kind = PublishCheckKind.LOCAL_DIFFS,
                severity = PublishCheckSeverity.REMINDER,
                title = "本机草稿较线上第 ${existingWork.contentVersion} 版有 ${diff.totalChangeCount} 处本地改动",
                detail = buildString {
                    val parts = buildList {
                        if (diff.addedCount > 0) add("新增 ${diff.addedCount} 项")
                        if (diff.modifiedCount > 0) add("修改 ${diff.modifiedCount} 项")
                        if (diff.removedCount > 0) add("移除 ${diff.removedCount} 项")
                        if (diff.metadataChangeCount > 0) add("基本信息 ${diff.metadataChangeCount} 处")
                    }
                    append(parts.joinToString("、"))
                    append("。本次提交会按当前草稿内容送审。")
                },
                jumpTargetId = "diff:${existingWork.id}",
                actionLabel = "去核对",
            )
        }
    }
    if (localPendingSyncCount > 0) {
        items += PublishCheckItem(
            id = "local_sync_pending",
            kind = PublishCheckKind.LOCAL_DIFFS,
            severity = PublishCheckSeverity.REMINDER,
            title = "本机商家库有 $localPendingSyncCount 处未同步到食单的规则改动",
            detail = "你可以先回编辑器核对是否同步，也可以按当前草稿直接提交。",
            jumpTargetId = "diff:local_sync",
            actionLabel = "去核对",
        )
    }

    return PublishChecklistReport(items = items)
}

/** 将云端作品状态映射为作者可读的审核进度与动作指引。 */
fun mapWorkToPublishStatus(
    draft: CampusListDraft,
    work: AuthorWork?,
): PublishStatusSummary {
    val title = draft.displayTitle()
    if (work == null) {
        return PublishStatusSummary(
            stage = PublishWorkStage.DRAFT,
            workId = draft.workId,
            contentVersion = draft.baseVersion,
            title = title,
            headline = "尚未公开投稿",
            explanation = FIRST_SUBMISSION_REVIEW_EXPLANATION,
        )
    }
    return when (work.status) {
        "pending" -> PublishStatusSummary(
            stage = PublishWorkStage.PENDING,
            workId = work.id,
            contentVersion = work.contentVersion,
            title = work.content.name.ifBlank { title },
            headline = if (work.contentVersion == 0) "首次投稿审核中" else "修订稿审核中",
            explanation = if (work.removedBy != null) {
                "作品仍处于下架状态，审核通过后才会重新公开。"
            } else if (work.contentVersion == 0) {
                FIRST_SUBMISSION_REVIEW_EXPLANATION
            } else {
                "审核通过后将更新公开版本；审核期间原有第 ${work.contentVersion} 版仍保持公开，本机草稿也已完整保留。"
            },
        )
        "published" -> PublishStatusSummary(
            stage = PublishWorkStage.PUBLISHED,
            workId = work.id,
            contentVersion = work.contentVersion,
            title = work.content.name.ifBlank { title },
            headline = "已发布 · 第 ${work.contentVersion} 版",
            explanation = "这份食单已审核通过并向对应范围的同学公开。你可以直接打开查看已发布内容，或继续在本机编辑后提交修订。",
            canOpenPublished = true,
        )
        "returned" -> PublishStatusSummary(
            stage = PublishWorkStage.RETURNED,
            workId = work.id,
            contentVersion = work.contentVersion,
            title = work.content.name.ifBlank { title },
            headline = "审核已退回，请修改后重新提交",
            explanation = "返回原草稿修改后重新提交会更新同一份投稿，不会重复生成新作品。",
            returnReason = work.reason.trim().ifEmpty { "审核未通过，请按提示调整内容后重新提交。" },
            canResumeReturnEdit = true,
        )
        "removed" -> PublishStatusSummary(
            stage = PublishWorkStage.REMOVED,
            workId = work.id,
            contentVersion = work.contentVersion,
            title = work.content.name.ifBlank { title },
            headline = if (work.removedBy == null) "作品已下架" else work.takedownLabel.orEmpty(),
            explanation = work.nextStep.ifBlank { work.reason.trim().ifEmpty { "该作品已从公共食单下架。" } },
            returnReason = work.reason.trim().ifEmpty { null },
        )
        else -> PublishStatusSummary(
            stage = PublishWorkStage.DRAFT,
            workId = work.id,
            contentVersion = work.contentVersion,
            title = work.content.name.ifBlank { title },
            headline = "状态未知，请刷新审核进度",
            explanation = "未能识别当前状态，请点击刷新获取最新审核进度。",
        )
    }
}

/**
 * 退回后恢复编辑原草稿：始终沿用原草稿 ID 与 `workId`，确保重新提交更新同一份投稿而不产生重复投稿。
 */
fun attachReturnedWorkToDraft(
    draft: CampusListDraft,
    work: AuthorWork,
    ownerId: String?,
): CampusListDraft = draft.copy(
    workId = work.id,
    owner = ownerId ?: draft.owner,
    baseVersion = if (work.contentVersion > 0) work.contentVersion else draft.baseVersion,
    entryIds = if (draft.entryIds.isEmpty()) draft.merchants.keys.zip(work.entryIds).toMap() else draft.entryIds,
)

fun formatPublishScopeSummary(scope: ListScope): String = when (scope.kind) {
    SCOPE_ANYWHERE -> "不限地点（任意校区/城市均可发现）"
    SCOPE_REGION -> when (scope.region) {
        REGION_GZ_UNIVERSITY_TOWN -> "地域 · 广州大学城（仅用于发现，不承诺跨校区送达）"
        "" -> "地域（未选择）"
        else -> "地域 · ${scope.region}（仅用于发现，不承诺跨校区送达）"
    }
    SCOPE_MULTI_CAMPUS -> {
        val distinct = scope.targets.distinct()
        if (distinct.isEmpty()) {
            "多校区（未选择）"
        } else {
            val names = distinct.take(3).joinToString("、") { "${it.school}${it.campus}" }
            val suffix = if (distinct.size > 3) " 等 ${distinct.size} 个校区" else "（共 ${distinct.size} 个校区）"
            "多校区 · $names$suffix"
        }
    }
    else -> {
        val label = listOf(scope.school.trim(), scope.campus.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
        if (label.isNotEmpty()) "单校区 · $label" else "单校区（未填写学校与校区）"
    }
}

internal fun RulePackContact.hasPublicTextField(): Boolean =
    wechatId.isNotBlank() || phone.isNotBlank() || joinInstructions.isNotBlank()

internal fun matchesDisabledContact(
    contact: RulePackContact,
    restriction: ContactRestriction,
): Boolean {
    val raw = when (restriction.field) {
        "wechatId" -> contact.wechatId.trim()
        "phone" -> contact.phone.filter(Char::isDigit)
        "joinInstructions" -> contact.joinInstructions.trim()
        "qrBase64" -> return false
        else -> ""
    }
    if (raw.isEmpty()) return false
    val masked = restriction.maskedValue.trim()
    if (masked.isEmpty()) return true
    if (masked.contains("***")) {
        val parts = masked.split(Regex("[*]{3,}"), limit = 2)
        val prefix = parts.getOrElse(0) { "" }
        val suffix = parts.getOrElse(1) { "" }
        val matchesPrefix = prefix.isEmpty() || raw.startsWith(prefix, ignoreCase = true)
        val matchesSuffix = suffix.isEmpty() || raw.endsWith(suffix, ignoreCase = true)
        return matchesPrefix && matchesSuffix
    }
    return raw.equals(masked, ignoreCase = true)
}

internal fun publishContactFieldLabel(field: String): String = when (field) {
    "wechatId" -> "微信号"
    "phone" -> "电话"
    "joinInstructions" -> "入群文字说明"
    "qrBase64" -> "二维码"
    else -> field
}
