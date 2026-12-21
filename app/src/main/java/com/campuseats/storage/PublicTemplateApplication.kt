package com.campuseats.storage

import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.storage.db.PublicGroupTemplateEntity

/**
 * 同学分享的参考规则在套用到目标群（新建或已绑定）前的确定性差异预览。
 * 界面预览与仓储落库共用同一计算结果，确保排除词、发送人限制与识别模式不被静默改写。
 */
data class PublicTemplateMergePreview(
    val template: PublicGroupTemplateEntity,
    val templateOpenWords: List<String>,
    val templateStopWords: List<String>,
    val templateBlockWords: List<String>,
    val templateTriggerAtAll: Boolean,
    val templateTriggerAttachments: List<TriggerAttachmentKind>,
    val openAdditions: List<String>,
    val stopAdditions: List<String>,
    val blockAdditions: List<String>,
    val enablesTriggerAtAll: Boolean,
    val attachmentAdditions: List<TriggerAttachmentKind>,
    val preservedExcludedWords: List<String>,
    val preservedTriggerSenders: List<String>,
    val resultingParseMode: ParseMode,
    val resultingTriggerMode: TriggerMode,
    val expandsTriggerScope: Boolean,
) {
    val hasChanges: Boolean
        get() = openAdditions.isNotEmpty() ||
            stopAdditions.isNotEmpty() ||
            blockAdditions.isNotEmpty() ||
            enablesTriggerAtAll ||
            attachmentAdditions.isNotEmpty()
}

fun PublicGroupTemplateEntity.parsedTriggerAttachments(): List<TriggerAttachmentKind> =
    TriggerAttachmentKind.entries.filter { it.name in triggerAttachments }

fun PublicGroupTemplateEntity.effectiveOpenWords(): List<String> =
    keywordList.open.ifEmpty { triggerKeywords }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

fun previewPublicTemplate(
    existing: WatchSource?,
    template: PublicGroupTemplateEntity,
    global: StoredKeywordList,
    defaultTriggerAtAll: Boolean = false,
): PublicTemplateMergePreview {
    val baseKeywords = existing?.effectiveKeywordList()
        ?: global.normalized().copy(followsGlobal = LocalKeywordCategory.entries.toSet())
    val templateOpen = template.effectiveOpenWords()
    val templateStop = template.keywordList.stop.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val templateBlock = template.keywordList.block.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val templateAttachments = template.parsedTriggerAttachments()

    val openExcluded = baseKeywords.globalExclusions.open.toSet()
    val stopExcluded = baseKeywords.globalExclusions.stop.toSet()
    val blockExcluded = baseKeywords.globalExclusions.block.toSet()

    val openAdditions = templateOpen.filterNot { it in baseKeywords.open || it in openExcluded }
    val stopAdditions = templateStop.filterNot { it in baseKeywords.stop || it in stopExcluded }
    val blockAdditions = templateBlock.filterNot { it in baseKeywords.block || it in blockExcluded }

    val currentAtAll = existing?.triggerAtAll ?: defaultTriggerAtAll
    val currentAttachments = existing?.triggerAttachments.orEmpty()
    val enablesAtAll = template.triggerAtAll && !currentAtAll
    val attachmentAdditions = templateAttachments.filterNot { it in currentAttachments }

    val preservedExcluded = (
        templateOpen.filter { it in openExcluded } +
            templateStop.filter { it in stopExcluded } +
            templateBlock.filter { it in blockExcluded }
        ).distinct()

    val resultingParseMode = existing?.parseMode ?: ParseMode.LOCAL_ONLY
    val resultingTriggerMode = existing?.triggerMode ?: TriggerMode.CONDITIONAL
    val conditionalGate = resultingTriggerMode == TriggerMode.CONDITIONAL &&
        resultingParseMode != ParseMode.AI_HOSTED
    val expandsTriggerScope = conditionalGate && (
        openAdditions.isNotEmpty() || enablesAtAll || attachmentAdditions.isNotEmpty()
        )

    return PublicTemplateMergePreview(
        template = template,
        templateOpenWords = templateOpen,
        templateStopWords = templateStop,
        templateBlockWords = templateBlock,
        templateTriggerAtAll = template.triggerAtAll,
        templateTriggerAttachments = templateAttachments,
        openAdditions = openAdditions,
        stopAdditions = stopAdditions,
        blockAdditions = blockAdditions,
        enablesTriggerAtAll = enablesAtAll,
        attachmentAdditions = attachmentAdditions,
        preservedExcludedWords = preservedExcluded,
        preservedTriggerSenders = existing?.triggerSenders.orEmpty(),
        resultingParseMode = resultingParseMode,
        resultingTriggerMode = resultingTriggerMode,
        expandsTriggerScope = expandsTriggerScope,
    )
}

internal fun mergePublicTemplateKeywords(
    base: StoredKeywordList,
    preview: PublicTemplateMergePreview,
): StoredKeywordList {
    var merged = base
    if (preview.openAdditions.isNotEmpty()) {
        merged = merged.copy(open = (merged.open + preview.openAdditions).distinct())
    }
    if (preview.stopAdditions.isNotEmpty()) {
        merged = merged.copy(stop = (merged.stop + preview.stopAdditions).distinct())
    }
    if (preview.blockAdditions.isNotEmpty()) {
        merged = merged.copy(block = (merged.block + preview.blockAdditions).distinct())
    }
    return merged.normalized()
}
