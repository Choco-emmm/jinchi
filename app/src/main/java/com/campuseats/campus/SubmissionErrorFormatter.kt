package com.campuseats.campus

import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant

private val MERCHANT_FIELD_PATTERN = Regex("""^merchants\[(\d+)](?:\.(.*))?$""")
private val RECOMMENDATION_FIELD_PATTERN = Regex("""^recommendations\[(\d+)](?:\.(.*))?$""")
private val GROUP_TEMPLATE_LIST_PATTERN =
    Regex("""^groupTemplates\[(\d+)]\.(block|open|stop|triggerKeywords)\[(\d+)]$""")
private val GROUP_TEMPLATE_FIELD_PATTERN = Regex("""^groupTemplates\[(\d+)]\.referenceName$""")
private val ALIASES_PATTERN = Regex("""^aliases\[(\d+)]$""")
private val PICKUP_POINTS_PATTERN = Regex("""^pickupPoints\[(\d+)]$""")
private val GROUPS_PATTERN = Regex("""^groups\[(\d+)]$""")

private const val MAX_SNIPPET_LENGTH = 24

/**
 * 将服务端返回的字段路径与错误码翻译为可读的中文提示，
 * 优先定位到具体商家/推荐、字段名与触发文本。
 */
fun formatCampusValidationError(
    error: CampusServiceError?,
    merchants: List<RulePackMerchant> = emptyList(),
    recommendations: List<ListRecommendation> = emptyList(),
    suffix: String = "",
): String {
    val reason = describeValidationDetail(error?.detail.orEmpty())
    val field = error?.field?.trim().orEmpty()
    if (field.isEmpty()) {
        return "内容校验未通过（$reason），请检查联系方式或文案$suffix"
    }

    val parsed = describeValidationField(field, merchants, recommendations)
    if (parsed == null) {
        return "内容校验未通过（$field：$reason），请检查联系方式或文案$suffix"
    }

    val valuePart = parsed.value
        ?.takeIf { it.isNotBlank() }
        ?.let { "「${truncateSnippet(it)}」" }
        .orEmpty()
    val ownerPart = if (parsed.owner.isNullOrBlank()) "" else "${parsed.owner}的"
    return "$ownerPart${parsed.label}$valuePart$reason，请修改后再提交$suffix"
}

private data class ParsedValidationField(
    val owner: String?,
    val label: String,
    val value: String? = null,
)

private fun describeValidationField(
    field: String,
    merchants: List<RulePackMerchant>,
    recommendations: List<ListRecommendation>,
): ParsedValidationField? {
    MERCHANT_FIELD_PATTERN.matchEntire(field)?.let { match ->
        val index = match.groupValues[1].toIntOrNull() ?: return null
        val subPath = match.groupValues[2]
        val merchant = merchants.getOrNull(index)
        val owner = merchant?.name?.takeIf { it.isNotBlank() }?.let { "「$it」" }
            ?: "第 ${index + 1} 家商家"
        return describeMerchantSubField(owner, subPath, merchant)
    }

    RECOMMENDATION_FIELD_PATTERN.matchEntire(field)?.let { match ->
        val index = match.groupValues[1].toIntOrNull() ?: return null
        val subPath = match.groupValues[2]
        val rec = recommendations.getOrNull(index)
        val owner = rec?.name?.takeIf { it.isNotBlank() }?.let { "推荐「$it」" }
            ?: "第 ${index + 1} 条推荐"
        return describeRecommendationSubField(owner, subPath, rec)
    }

    return when {
        field == "name" -> ParsedValidationField(null, "食单名称")
        field == "note" -> ParsedValidationField(null, "食单简介")
        field == "author" -> ParsedValidationField(null, "作者名")
        field == "scopeKind" || field == "scopeTargets" || field == "region" ||
            field == "school" || field == "campus" || field.startsWith("scopeTargets[") ->
            ParsedValidationField(null, "食单适用范围")
        field == "sections" || field.startsWith("sections[") ->
            ParsedValidationField(null, "食单章节")
        else -> null
    }
}

private fun describeMerchantSubField(
    owner: String,
    subPath: String,
    merchant: RulePackMerchant?,
): ParsedValidationField {
    if (subPath.isBlank()) return ParsedValidationField(owner, "商家信息")

    GROUP_TEMPLATE_LIST_PATTERN.matchEntire(subPath)?.let { match ->
        val tIndex = match.groupValues[1].toIntOrNull() ?: 0
        val key = match.groupValues[2]
        val vIndex = match.groupValues[3].toIntOrNull() ?: 0
        val template = merchant?.groupTemplates?.getOrNull(tIndex)
        val (label, value) = when (key) {
            "block" -> "群消息屏蔽词" to template?.block?.getOrNull(vIndex)
            "open" -> "开团词" to template?.open?.getOrNull(vIndex)
            "stop" -> "截单词" to template?.stop?.getOrNull(vIndex)
            "triggerKeywords" -> "触发词" to template?.triggerKeywords?.getOrNull(vIndex)
            else -> key to null
        }
        return ParsedValidationField(owner, label, value)
    }

    GROUP_TEMPLATE_FIELD_PATTERN.matchEntire(subPath)?.let { match ->
        val tIndex = match.groupValues[1].toIntOrNull() ?: 0
        val value = merchant?.groupTemplates?.getOrNull(tIndex)?.referenceName
        return ParsedValidationField(owner, "群规则参考名", value)
    }

    ALIASES_PATTERN.matchEntire(subPath)?.let { match ->
        val vIndex = match.groupValues[1].toIntOrNull() ?: 0
        return ParsedValidationField(owner, "商家别名", merchant?.aliases?.getOrNull(vIndex))
    }

    PICKUP_POINTS_PATTERN.matchEntire(subPath)?.let { match ->
        val vIndex = match.groupValues[1].toIntOrNull() ?: 0
        return ParsedValidationField(owner, "取餐点", merchant?.pickupPoints?.getOrNull(vIndex))
    }

    GROUPS_PATTERN.matchEntire(subPath)?.let { match ->
        val vIndex = match.groupValues[1].toIntOrNull() ?: 0
        return ParsedValidationField(owner, "群组信息", merchant?.groups?.getOrNull(vIndex))
    }

    return when {
        subPath == "publicIntro" -> ParsedValidationField(owner, "公开简介", merchant?.publicIntro)
        subPath == "ruleNote" -> ParsedValidationField(owner, "发团规律说明", merchant?.ruleNote)
        subPath == "name" -> ParsedValidationField(owner, "商家名称", merchant?.name)
        subPath.startsWith("campusDeliveryRules") || subPath.startsWith("deliveryRules") ->
            ParsedValidationField(owner, "分校区配送规则")
        else -> ParsedValidationField(owner, "字段（$subPath）")
    }
}

private fun describeRecommendationSubField(
    owner: String,
    subPath: String,
    rec: ListRecommendation?,
): ParsedValidationField = when (subPath) {
    "name" -> ParsedValidationField(owner, "名称", rec?.name)
    "merchantName" -> ParsedValidationField(owner, "来源商家", rec?.merchantName)
    "placeName" -> ParsedValidationField(owner, "来源场所", rec?.placeName)
    "reason" -> ParsedValidationField(owner, "推荐理由", rec?.reason)
    "priceText" -> ParsedValidationField(owner, "参考价", rec?.priceText)
    "" -> ParsedValidationField(owner, "推荐内容")
    else -> ParsedValidationField(owner, "字段（$subPath）")
}

private fun describeValidationDetail(detail: String): String = when (detail.trim()) {
    "contact_or_link" -> "包含疑似联系方式、群号或外链字样"
    "invalid_text" -> "文字格式或长度不符合要求"
    "" -> "内容不符合公开规范"
    else -> "内容不符合公开规范（${detail.trim()}）"
}

private fun truncateSnippet(value: String): String {
    val clean = value.trim().replace(Regex("""\s+"""), " ")
    return if (clean.length > MAX_SNIPPET_LENGTH) {
        clean.take(MAX_SNIPPET_LENGTH) + "…"
    } else {
        clean
    }
}
