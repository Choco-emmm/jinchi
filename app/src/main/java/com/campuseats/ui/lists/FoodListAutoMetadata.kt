package com.campuseats.ui.lists

import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_MULTI_CAMPUS
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.deriveListCategories
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation

/**
 * 纯本地确定性食单元数据生成结果。
 * 不调用网络或大模型，不修改任何手动锁定的字段。
 */
data class AutoListMetadata(
    val suggestedTitle: String,
    val categories: List<String>,
    val defaultCoverTheme: String,
)

object FoodListAutoMetadata {
    /**
     * 基于当前食单实际收录的商家与独立推荐条目，生成建议标题、分类标签与默认插画封面主题。
     * 同样的输入永远产生同样的输出。
     */
    fun generate(draft: CampusListDraft): AutoListMetadata {
        val categories = buildCategories(draft)
        val defaultTheme = suggestCoverTheme(categories)
        val suggestedTitle = suggestTitle(draft, categories)
        return AutoListMetadata(
            suggestedTitle = suggestedTitle,
            categories = categories,
            defaultCoverTheme = defaultTheme,
        )
    }

    /**
     * 按实际内容推导分类标签：复用 [deriveListCategories] 并补充独立推荐类型。
     */
    fun buildCategories(draft: CampusListDraft): List<String> {
        val derived = deriveListCategories(draft.merchants.values.toList())
        val extras = buildList {
            if (draft.recommendations.any { it.kind == ListRecommendation.KIND_ITEM }) {
                add("单品")
            }
            if (draft.recommendations.any { it.kind == ListRecommendation.KIND_PLACE }) {
                add("场所")
            }
        }
        return (derived + extras).distinct()
    }

    /**
     * 根据分类标签确定性映射默认插画封面主题（显式稳定编码）。
     */
    fun suggestCoverTheme(categories: List<String>): String = when {
        categories.any { it == "食堂" || it == "档口" } -> FoodListCoverTheme.MENU_CHALKBOARD
        categories.any { it == "校园团餐" || it == "线上团购" } -> FoodListCoverTheme.STICKER_COLLAGE
        categories.any { it == "常驻外卖" } -> FoodListCoverTheme.RETRO_POSTER
        categories.any { it == "到店" || it == "饮品店" || it == "餐厅" || it == "场所" } -> FoodListCoverTheme.WRAPPING_PAPER
        else -> FoodListCoverTheme.JUBAO_THEME
    }

    /**
     * 根据实际条目与适用范围生成建议标题。
     */
    fun suggestTitle(draft: CampusListDraft, categories: List<String> = buildCategories(draft)): String {
        val merchantNames = draft.merchants.values.mapNotNull { it.name.trim().ifEmpty { null } }
        val recNames = draft.recommendations.mapNotNull { it.name.trim().ifEmpty { null } }
        val allNames = merchantNames + recNames
        val scopeLabel = conciseScopeLabel(draft)

        if (allNames.isEmpty()) {
            return if (scopeLabel.isNotEmpty()) "${scopeLabel}食单" else "未命名食单"
        }

        if (allNames.size == 1) {
            return allNames.first()
        }

        val primaryCategory = categories.firstOrNull()
        return when {
            scopeLabel.isNotEmpty() && primaryCategory != null -> "${scopeLabel}${primaryCategory}精选"
            primaryCategory != null && allNames.size >= 3 -> "${primaryCategory}推荐单"
            else -> "${allNames.first()}等 ${allNames.size} 项"
        }
    }

    /**
     * 将自动生成的标题与封面应用到未手工锁定的草稿字段。
     * 严禁覆盖 `titleCustomized == true` 或 `coverCustomized == true` 的作者手动修改。
     */
    fun applyIfUnset(draft: CampusListDraft): CampusListDraft {
        val auto = generate(draft)
        val nextName = if (draft.titleCustomized) {
            draft.name
        } else {
            auto.suggestedTitle
        }
        val nextCover = if (draft.coverCustomized) {
            draft.cover
        } else {
            ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = auto.defaultCoverTheme,
            )
        }
        return draft.copy(
            name = nextName,
            cover = nextCover,
        )
    }

    /**
     * 作者主动选择封面主题时调用，记录显式稳定编码并锁定 `coverCustomized = true`。
     */
    fun applyManualCoverTheme(draft: CampusListDraft, themeCode: String): CampusListDraft {
        val validTheme = if (themeCode in FoodListCoverTheme.all) {
            themeCode
        } else {
            FoodListCoverTheme.STICKER_COLLAGE
        }
        return draft.copy(
            cover = ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = validTheme,
            ),
            coverCustomized = true,
        )
    }

    /**
     * 读取食单当前应展示的标题：优先保留作者已填标题，否则回落到自动建议标题。
     */
    fun effectiveTitle(draft: CampusListDraft): String {
        val trimmed = draft.name.trim()
        if (trimmed.isNotEmpty()) return trimmed
        return generate(draft).suggestedTitle
    }

    private fun conciseScopeLabel(draft: CampusListDraft): String = when (draft.scopeKind) {
        SCOPE_ANYWHERE -> ""
        SCOPE_REGION -> when (draft.region.trim()) {
            REGION_GZ_UNIVERSITY_TOWN -> "广州大学城"
            else -> draft.region.trim()
        }
        SCOPE_MULTI_CAMPUS -> {
            val count = draft.scopeTargets.distinct().size
            if (count > 0) "${count}校区" else ""
        }
        else -> draft.campus.trim().ifEmpty { draft.school.trim() }
    }
}
