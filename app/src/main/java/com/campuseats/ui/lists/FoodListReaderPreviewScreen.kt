package com.campuseats.ui.lists

import com.campuseats.storage.PlaceKind
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.campus.SavedEntryFavorite
import com.campuseats.campus.SavedEntryFavoriteStore
import com.campuseats.campus.SavedEntryKey
import com.campuseats.campus.SavedEntryKind
import com.campuseats.ui.merchant.SavedEntryActions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import com.campuseats.campus.CampusListService
import com.campuseats.campus.submitFeedback
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.campus.publicSectionNames
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.kindDisplayLabel

/**
 * 读者预览专用脱敏商家条目。
 * 严格剔除：私密备注（ruleNote）、联系方式（contacts）、群绑定（channels/groupTemplates）、
 * 预订窗口（bookingWindowRules）、消息获取建议（messageAccess）与本机/场所内部 ID。
 */
data class ReaderPreviewMerchant(
    val key: String,
    val name: String,
    val supplyModeLabel: String,
    val locationSummary: String,
    val publicIntro: String,
    val recommendedDishName: String?,
    val recommendedDishPrice: String?,
    val savedKind: SavedEntryKind = SavedEntryKind.MERCHANT,
)

/**
 * 读者预览专用脱敏独立推荐条目。
 * 严格剔除：本机菜单/场所回链 ID（sourceMenuItemId / sourcePlaceId）。
 */
data class ReaderPreviewRecommendation(
    val id: String,
    val kindLabel: String,
    val name: String,
    val subtitle: String,
    val priceText: String,
    val reason: String,
    val groupBuyInfo: String = "",
    val savedKind: SavedEntryKind = SavedEntryKind.ITEM,
)

sealed interface ReaderPreviewEntry {
    val itemKey: String

    data class Merchant(val value: ReaderPreviewMerchant) : ReaderPreviewEntry {
        override val itemKey: String get() = "preview_m:${value.key}"
    }

    data class Recommendation(val value: ReaderPreviewRecommendation) : ReaderPreviewEntry {
        override val itemKey: String get() = "preview_r:${value.id}"
    }
}

data class ReaderPreviewSection(
    val title: String?,
    val items: List<ReaderPreviewEntry>,
)

data class ReaderPreviewModel(
    val title: String,
    val authorLabel: String,
    val scopeSummary: String,
    val intro: String,
    val categories: List<String>,
    val coverTheme: String,
    val merchants: List<ReaderPreviewMerchant>,
    val recommendations: List<ReaderPreviewRecommendation>,
    val sections: List<String> = emptyList(),
    val groupedSections: List<ReaderPreviewSection> = emptyList(),
    val orderedEntries: List<ReaderPreviewEntry> = emptyList(),
) {
    val totalCount: Int get() = merchants.size + recommendations.size
}

/**
 * 将作者草稿投影为严格脱敏的读者视角模型：
 * 1. 若传入 [selectedMerchantKeys] / [selectedRecommendationIds]，未选中的条目会被剔除；
 * 2. 永远不带出 `ruleNote`、`contacts`、`channels`、`groupTemplates`、`bookingWindowRules`、
 *    `messageAccess`、`placeId`、`parentCanteenId`、`sourceMenuItemId`、`sourcePlaceId`；
 * 3. 完整保留章节名称、归属与推荐顺序（未建章节时保持扁平列表）。
 */
fun buildReaderPreviewModel(
    draft: CampusListDraft,
    selectedMerchantKeys: Set<String>? = null,
    selectedRecommendationIds: Set<String>? = null,
): ReaderPreviewModel {
    val filteredMerchants = LinkedHashMap<String, RulePackMerchant>()
    draft.merchants.forEach { (key, merchant) ->
        if (selectedMerchantKeys == null || key in selectedMerchantKeys) {
            filteredMerchants[key] = merchant
        }
    }
    val filteredRecs = draft.recommendations.filter { rec ->
        selectedRecommendationIds == null || rec.id in selectedRecommendationIds
    }
    val filteredDraft = draft.copy(
        merchants = filteredMerchants,
        recommendations = filteredRecs,
    )

    val orderedDomainEntries = FoodListSections.orderedEntries(filteredDraft)
    val previewMerchants = mutableListOf<ReaderPreviewMerchant>()
    val previewRecs = mutableListOf<ReaderPreviewRecommendation>()
    val orderedPreviewEntries = orderedDomainEntries.map { entry ->
        when (entry) {
            is FoodListEntry.MerchantEntry -> {
                val projected = entry.merchant.toReaderPreview(entry.localId)
                previewMerchants += projected
                ReaderPreviewEntry.Merchant(projected)
            }
            is FoodListEntry.RecommendationEntry -> {
                val projected = entry.recommendation.toReaderPreview()
                previewRecs += projected
                ReaderPreviewEntry.Recommendation(projected)
            }
        }
    }

    val normalizedSections = filteredDraft.publicSectionNames(filteredMerchants.keys, filteredRecs)
    val groupedPreviewSections = if (normalizedSections.isEmpty()) {
        emptyList()
    } else {
        FoodListSections.groupedEntries(filteredDraft, includeEmptySections = false).map { group ->
            ReaderPreviewSection(
                title = group.sectionName,
                items = group.entries.map { entry ->
                    when (entry) {
                        is FoodListEntry.MerchantEntry ->
                            ReaderPreviewEntry.Merchant(entry.merchant.toReaderPreview(entry.localId))
                        is FoodListEntry.RecommendationEntry ->
                            ReaderPreviewEntry.Recommendation(entry.recommendation.toReaderPreview())
                    }
                },
            )
        }
    }

    val auto = FoodListAutoMetadata.generate(filteredDraft)
    val themeCode = resolveCoverThemeCode(draft)

    return ReaderPreviewModel(
        title = FoodListAutoMetadata.effectiveTitle(draft),
        authorLabel = draft.author.trim().ifEmpty { "我" },
        scopeSummary = formatScopeSummary(draft),
        intro = draft.note.trim(),
        categories = auto.categories,
        coverTheme = themeCode,
        merchants = previewMerchants,
        recommendations = previewRecs,
        sections = normalizedSections,
        groupedSections = groupedPreviewSections,
        orderedEntries = orderedPreviewEntries,
    )
}

private fun RulePackMerchant.toReaderPreview(key: String): ReaderPreviewMerchant {
    val locationParts = listOfNotNull(
        canteen?.trim()?.ifEmpty { null },
        floor?.trim()?.ifEmpty { null },
        stall?.trim()?.ifEmpty { null },
    )
    val modeLabel = when (supplyMode) {
        "DELIVERY" -> "常驻外卖"
        "CAMPUS_GROUP_MEAL" -> "校园团餐"
        "ONLINE_GROUP_BUY" -> "线上团购"
        "RETAIL_BRAND" -> "零售品牌"
        "ON_SITE" -> "实体店（到店）"
        else -> "推荐商家"
    }
    return ReaderPreviewMerchant(
        key = key,
        savedKind = when {
            entryKind != ENTRY_KIND_PLACE -> SavedEntryKind.MERCHANT
            placeKind == PlaceKind.STALL.code -> SavedEntryKind.STALL
            else -> SavedEntryKind.PLACE
        },
        name = name.trim(),
        supplyModeLabel = modeLabel,
        locationSummary = locationParts.joinToString(" · "),
        // 仅使用公开介绍 publicIntro，绝不回落到私密/内部 ruleNote。
        publicIntro = publicIntro?.trim().orEmpty(),
        recommendedDishName = recommendedDish?.name?.trim()?.ifEmpty { null },
        recommendedDishPrice = recommendedDish?.price?.trim()?.ifEmpty { null },
    )
}

private fun ListRecommendation.toReaderPreview(): ReaderPreviewRecommendation {
    val kindLabel = kindDisplayLabel()
    val subtitle = if (kind == ListRecommendation.KIND_PLACE) {
        placeName.trim()
    } else {
        merchantName.trim()
    }
    return ReaderPreviewRecommendation(
        id = id,
        kindLabel = kindLabel,
        savedKind = if (kind == ListRecommendation.KIND_PLACE) SavedEntryKind.PLACE else SavedEntryKind.ITEM,
        name = name.trim(),
        subtitle = subtitle,
        priceText = priceText.trim(),
        reason = reason.trim(),
        groupBuyInfo = groupBuyInfo.trim(),
    )
}

/**
 * 读者视角全屏预览（C04 · #646）。
 * 作为编辑器上层覆盖渲染，退出后编辑器保持原滚动位置与全部未保存/已保存编辑。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodListReaderPreviewScreen(
    draft: CampusListDraft,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    selectedMerchantKeys: Set<String>? = null,
    selectedRecommendationIds: Set<String>? = null,
    savedEntryFavoriteStore: SavedEntryFavoriteStore? = null,
    savedSourceId: String? = draft.id,
    feedbackService: CampusListService? = null,
    onFeedbackMessage: (String) -> Unit = {},
) {
    BackHandler(onBack = onExit)

    val model = remember(draft, selectedMerchantKeys, selectedRecommendationIds) {
        buildReaderPreviewModel(draft, selectedMerchantKeys, selectedRecommendationIds)
    }
    val drawables = rememberCoverDrawables(draft, model.coverTheme)

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("food_list_editor_preview_dialog"),
        topBar = {
            TopAppBar(
                title = { Text("读者视角预览") },
                navigationIcon = {
                    IconButton(
                        onClick = onExit,
                        modifier = Modifier.testTag("food_list_reader_preview_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回编辑")
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Button(
                    onClick = onExit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("food_list_editor_preview_close"),
                ) {
                    Text("继续编辑")
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("food_list_reader_preview_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "privacy_notice") {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_reader_preview_notice"),
                ) {
                    Text(
                        text = "以下为读者看到的公开预览；私密备注、联系方式、群绑定与未选记录已隐藏。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            item(key = "cover") {
                FoodListCoverCard(
                    title = model.title,
                    authorLabel = model.authorLabel,
                    itemCountLabel = "${model.totalCount} 条推荐",
                    themeCode = model.coverTheme,
                    drawables = drawables,
                    categories = model.categories,
                )
            }

            if (model.scopeSummary.isNotBlank() || model.intro.isNotBlank()) {
                item(key = "meta_intro") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = model.scopeSummary,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (model.intro.isNotBlank()) {
                            Text(
                                text = model.intro,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            if (model.categories.isNotEmpty()) {
                item(key = "categories") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        model.categories.forEach { cat ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = cat,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "section_header") {
                Text(
                    text = "全部推荐 · ${model.totalCount}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (model.totalCount == 0) {
                item(key = "empty_preview") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_reader_preview_empty"),
                    ) {
                        Text(
                            text = "这份食单还没有可公开预览的推荐内容。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp),
                        )
                    }
                }
            }

            if (model.groupedSections.isNotEmpty()) {
                model.groupedSections.forEach { group ->
                    item(key = group.title?.let { "preview_section:$it" } ?: "preview_unsectioned") {
                        FoodListSectionHeaderRow(
                            sectionName = group.title,
                            itemCount = group.items.size,
                            testTag = "food_list_reader_preview_section_${group.title ?: "unsectioned"}",
                        )
                    }
                    items(group.items, key = { it.itemKey }) { entry ->
                        PreviewEntryCard(entry, savedEntryFavoriteStore, savedSourceId, model.title, draft, feedbackService, onFeedbackMessage)
                    }
                }
            } else {
                items(model.orderedEntries, key = { it.itemKey }) { entry ->
                    PreviewEntryCard(entry, savedEntryFavoriteStore, savedSourceId, model.title, draft, feedbackService, onFeedbackMessage)
                }
            }
        }
    }
}

@Composable
private fun ReaderPreviewMerchantCard(merchant: ReaderPreviewMerchant) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("food_list_reader_preview_merchant_${merchant.key}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = merchant.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = merchant.supplyModeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (merchant.locationSummary.isNotBlank()) {
                Text(
                    text = merchant.locationSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (merchant.recommendedDishName != null) {
                val dishLine = if (merchant.recommendedDishPrice != null) {
                    "推荐：${merchant.recommendedDishName} · ${merchant.recommendedDishPrice}"
                } else {
                    "推荐：${merchant.recommendedDishName}"
                }
                Text(
                    text = dishLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (merchant.publicIntro.isNotBlank()) {
                Text(
                    text = merchant.publicIntro,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ReaderPreviewRecommendationCard(rec: ReaderPreviewRecommendation) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("food_list_reader_preview_rec_${rec.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rec.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (rec.priceText.isNotBlank()) {
                    Text(
                        text = rec.priceText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val metaParts = listOf(rec.kindLabel, rec.subtitle).filter { it.isNotBlank() }
            Text(
                text = metaParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (rec.groupBuyInfo.isNotBlank()) {
                Text(
                    text = rec.groupBuyInfo,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("food_list_reader_preview_rec_group_${rec.id}"),
                )
            }
            if (rec.reason.isNotBlank()) {
                Text(
                    text = rec.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun PreviewEntryCard(
    entry: ReaderPreviewEntry,
    store: SavedEntryFavoriteStore?,
    sourceId: String?,
    title: String,
    draft: CampusListDraft,
    feedbackService: CampusListService?,
    onFeedbackMessage: (String) -> Unit,
) {
    val (kind, id, name) = when (entry) {
        is ReaderPreviewEntry.Merchant -> {
            ReaderPreviewMerchantCard(entry.value)
            val workId = draft.workId
            val entryId = draft.entryIds[entry.value.key]
            if (feedbackService != null && !workId.isNullOrBlank() && !entryId.isNullOrBlank()) {
                ReaderFeedbackMenu(feedbackService, workId, title, entryId, entry.value.name, onFeedbackMessage)
            }
            Triple(entry.value.savedKind, entry.value.key, entry.value.name)
        }
        is ReaderPreviewEntry.Recommendation -> {
            ReaderPreviewRecommendationCard(entry.value)
            Triple(entry.value.savedKind, entry.value.id, entry.value.name)
        }
    }
    if (store != null && !sourceId.isNullOrBlank() && id.isNotBlank() && name.isNotBlank()) {
        val key = SavedEntryKey(kind, "food-list:$sourceId", id)
        SavedEntryActions(store, SavedEntryFavorite(key, name, title.ifBlank { "未命名食单" }))
    }
}

@Composable
internal fun ReaderFeedbackMenu(
    service: CampusListService,
    workId: String,
    title: String,
    entryId: String,
    merchantName: String,
    onMessage: (String) -> Unit,
): Unit = key(workId, entryId) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("reader_more_$entryId")) {
            Text("更多")
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("反馈给作者") }, onClick = {
                expanded = false
                open = true
            })
        }
    }
    fun close() {
        open = false
        message = ""
        failed = false
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!sending) close() },
        title = { Text("反馈给作者") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("《$title》 · $merchantName")
                Text("仅发给这份食单的作者，不公开你的身份。联系方式问题请单独举报给管理员。")
                OutlinedTextField(
                    value = message, onValueChange = { message = it },
                    enabled = !sending, minLines = 3, maxLines = 6,
                    label = { Text("纠错或补充") },
                    modifier = Modifier.testTag("reader_feedback_message"),
                )
                if (failed) Text("发送失败，请重试", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !sending && message.isNotBlank(), onClick = {
                sending = true
                failed = false
                scope.launch {
                    try {
                        service.submitFeedback(workId, entryId, message)
                        close()
                        onMessage("反馈已私下发送给作者")
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        sending = false
                    }
                }
            }) { Text(if (sending) "发送中…" else if (failed) "重试" else "发送") }
        },
        dismissButton = { TextButton(enabled = !sending, onClick = { close() }) { Text("取消") } },
    )
}
