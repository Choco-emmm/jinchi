package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.R
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.ImportSummary
import com.campuseats.storage.backup.MatchDecision
import com.campuseats.storage.backup.TemplateDiffStatus
import com.campuseats.storage.backup.TemplateImportPreview
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.JinchiBowl
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.ToastOrange
import kotlinx.serialization.Serializable

/**
 * 单次食单导入结果中的商家快照，仅包含本次实际新增或补充的条目（跳过项不进入此列表）。
 * 序列化后通过 `rememberSaveable` 保存，确保查看商家详情返回时保留本次食单上下文。
 */
@Serializable
internal data class ImportedMerchantItem(
    val localId: String,
    val name: String,
    val supplyModeCode: String,
    val locationSummary: String,
    val isNew: Boolean,
    val hasContact: Boolean,
) {
    val supplyMode: SupplyMode get() = SupplyMode.fromCode(supplyModeCode)
    val supportsGroupBuyActivity: Boolean get() = supplyMode.supportsGroupBuyActivity
}

/**
 * 单次食单导入成功引导状态：严格区分新收录与补充已有项，不混入跳过或失败项。
 */
@Serializable
internal data class CatalogImportSuccessState(
    val listName: String,
    val subtitle: String,
    val newlyAddedCount: Int,
    val updatedExistingCount: Int,
    val skippedCount: Int,
    val items: List<ImportedMerchantItem>,
) {
    val groupBuyItems: List<ImportedMerchantItem>
        get() = items.filter { it.supportsGroupBuyActivity }

    val hasGroupBuyMerchants: Boolean
        get() = groupBuyItems.isNotEmpty()
}

internal enum class ImportGuideGoal {
    GROUP_BUY,
    FLIP,
    BROWSE,
}

/**
 * 按当前目标与本次导入内容决定主操作：没有团餐/线上团购商家时绝不引导关联微信群。
 */
internal fun resolveImportGuideGoal(
    enabledScenes: Set<MealPlanningScene>,
    draftScenes: Set<MealPlanningScene>,
    hasGroupBuyMerchants: Boolean,
): ImportGuideGoal {
    val activeScenes = draftScenes.ifEmpty { enabledScenes }
    return when {
        hasGroupBuyMerchants && MealPlanningScene.GROUP_BUYS in activeScenes -> ImportGuideGoal.GROUP_BUY
        MealPlanningScene.DELIVERY in activeScenes -> ImportGuideGoal.FLIP
        else -> ImportGuideGoal.BROWSE
    }
}

/**
 * 从预览差异与事务落库结果构建导入成功状态，只统计实际写入的商家。
 */
internal fun buildCatalogImportSuccessState(
    listName: String,
    subtitle: String,
    preview: TemplateImportPreview,
    summary: ImportSummary,
    selectedIds: Set<String> = preview.reviewedIds ?: preview.merchants.map { it.sourceId }.toSet(),
): CatalogImportSuccessState {
    val items = preview.merchants.mapNotNull { diff ->
        if (diff.sourceId !in selectedIds) return@mapNotNull null
        if (diff.incoming.isPlaceEntry) return@mapNotNull null
        if (preview.decisions[diff.sourceId] == MatchDecision.Skip) return@mapNotNull null
        if (!diff.selectable) return@mapNotNull null
        val localId = summary.localMerchantIds[diff.sourceId] ?: return@mapNotNull null
        val location = listOfNotNull(
            diff.incoming.canteen?.trim()?.takeIf { it.isNotEmpty() },
            diff.incoming.floor?.trim()?.takeIf { it.isNotEmpty() },
            diff.incoming.stall?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" · ").ifEmpty {
            diff.pickupPoints.firstOrNull().orEmpty().ifEmpty {
                SupplyMode.fromCode(diff.incoming.supplyMode).displayName
            }
        }
        val hasContact = diff.incoming.contacts.any { c ->
            c.wechatId.isNotBlank() || c.phone.isNotBlank() || c.joinInstructions.isNotBlank()
        }
        ImportedMerchantItem(
            localId = localId,
            name = diff.incoming.name,
            supplyModeCode = diff.incoming.supplyMode,
            locationSummary = location,
            isNew = diff.status == TemplateDiffStatus.ADD,
            hasContact = hasContact,
        )
    }.distinctBy { it.localId }

    return CatalogImportSuccessState(
        listName = listName.ifBlank { "本次食单" },
        subtitle = subtitle,
        newlyAddedCount = summary.merchantsAdded,
        updatedExistingCount = summary.merchantsFilled ?: 0,
        skippedCount = summary.skipped,
        items = items,
    )
}

/**
 * 零新增结果文案：明确区分补充已有商家与已有未重复导入，不虚报新增成功。
 */
internal fun zeroNewImportMessage(state: CatalogImportSuccessState): String = when {
    state.updatedExistingCount > 0 -> buildString {
        append("未新增商家，已补充 ${state.updatedExistingCount} 家已有商家")
        if (state.skippedCount > 0) append("，跳过 ${state.skippedCount} 家")
    }
    state.skippedCount > 0 -> "未新增商家，已有 ${state.skippedCount} 家未重复导入"
    else -> "已跳过全部商家"
}

private fun Modifier.ticketDots(color: Color) = drawBehind {
    val gap = 10.dp.toPx()
    var y = gap / 2
    while (y < size.height) {
        var x = gap / 2
        while (x < size.width) {
            drawCircle(color, 0.9.dp.toPx(), Offset(x, y))
            x += gap
        }
        y += gap
    }
}

/**
 * 食单导入成功引导页（U02 · Q25–Q26 / Q50–Q51 / Q57）。
 *
 * 沿用 first.html 的层级：顶部品牌与稍后再说、导入小票横幅、按目标组织的下一步动作，
 * 仅在存在团餐/线上团购商家时展示关联微信群入口；无最低配置数量与完善度催促。
 */
@Composable
internal fun CatalogImportSuccessGuide(
    state: CatalogImportSuccessState,
    goal: ImportGuideGoal,
    boundMerchantIds: Set<String>,
    onLinkMerchant: (String) -> Unit,
    onBatchLink: () -> Unit,
    onOpenMerchant: (String) -> Unit,
    onStartFlipping: () -> Unit,
    onBrowseList: () -> Unit,
    onSkipLater: () -> Unit,
    groupRecommendations: List<MerchantGroupLinkRecommendation> = emptyList(),
    hasNotificationAccess: Boolean = true,
    onOpenRecommendations: () -> Unit = onBatchLink,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bannerBg = if (isDark) MaterialTheme.colorScheme.secondaryContainer else ToastGold
    val bannerInk = if (isDark) MaterialTheme.colorScheme.onSecondaryContainer else ToastCocoa
    val bannerBorder = if (isDark) MaterialTheme.colorScheme.outline else ToastCocoa
    val groupBuyItems = state.groupBuyItems
    val showGroupSection = groupBuyItems.isNotEmpty()
    val previewLimit = 5
    val displayedGroupItems = groupBuyItems.take(previewLimit)

    val countSummary = buildList {
        add("新收录 ${state.newlyAddedCount} 家")
        if (state.updatedExistingCount > 0) add("补充已有 ${state.updatedExistingCount} 家")
        if (state.skippedCount > 0) add("跳过 ${state.skippedCount} 家")
    }.joinToString(" · ")

    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("catalog_import_success_guide"),
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JinchiBowl(modifier = Modifier.size(28.dp))
                    Text(
                        "今吃",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                    )
                }
                TextButton(
                    onClick = onSkipLater,
                    modifier = Modifier.testTag("catalog_import_skip_later"),
                ) {
                    Text("稍后再说")
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val unlinkedGroupBuyItems = groupBuyItems.filter { it.localId !in boundMerchantIds }
                val (primaryLabel, primaryAction) = when (goal) {
                    ImportGuideGoal.GROUP_BUY -> when (unlinkedGroupBuyItems.size) {
                        0 -> "完成，去看看" to onSkipLater
                        1 -> "关联 ${unlinkedGroupBuyItems.first().name}" to { onLinkMerchant(unlinkedGroupBuyItems.first().localId) }
                        else -> "批量关联 ${unlinkedGroupBuyItems.size} 家团餐店" to onBatchLink
                    }
                    ImportGuideGoal.FLIP -> "开始翻牌选餐" to onStartFlipping
                    ImportGuideGoal.BROWSE -> "逛逛食单里的店" to onBrowseList
                }
                Box(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                    if (!isDark) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .offset(0.dp, 3.dp)
                                .background(ToastCocoa, RoundedCornerShape(8.dp)),
                        )
                    }
                    Button(
                        onClick = primaryAction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("catalog_import_primary_action"),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ToastOrange,
                            contentColor = ToastCocoa,
                        ),
                        border = BorderStroke(1.5.dp, bannerBorder),
                    ) {
                        Text(primaryLabel, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                val (secondaryLabel, secondaryAction) = when (goal) {
                    ImportGuideGoal.GROUP_BUY -> "先逛逛食单里的店" to onBrowseList
                    ImportGuideGoal.FLIP -> "先逛逛食单里的店" to onBrowseList
                    ImportGuideGoal.BROWSE -> "开始翻牌选餐" to onStartFlipping
                }
                TextButton(
                    onClick = secondaryAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .testTag("catalog_import_secondary_action"),
                ) {
                    Text(secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 导入完成小票横幅
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("catalog_import_success_banner"),
                shape = RoundedCornerShape(8.dp),
                color = bannerBg,
                border = BorderStroke(1.5.dp, bannerBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .ticketDots(bannerInk.copy(alpha = 0.08f))
                        .padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "${state.listName} · 导入完成",
                                style = MaterialTheme.typography.labelMedium,
                                color = bannerInk.copy(alpha = 0.85f),
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "收好 ${state.newlyAddedCount} 家新店啦",
                                style = MaterialTheme.typography.headlineSmall,
                                color = bannerInk,
                                fontWeight = FontWeight.Black,
                            )
                            Text(
                                countSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = bannerInk.copy(alpha = 0.9f),
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (state.subtitle.isNotBlank()) {
                                Text(
                                    state.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = bannerInk.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Image(
                            painter = painterResource(R.drawable.jubao_loaf),
                            contentDescription = null,
                            modifier = Modifier.size(92.dp),
                        )
                    }
                }
            }

            // 按目标展示主标题与轻指引
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    when (goal) {
                        ImportGuideGoal.GROUP_BUY -> "想先看哪家的开团？"
                        ImportGuideGoal.FLIP -> "现在就能开始挑饭啦"
                        ImportGuideGoal.BROWSE -> "已经为你收进商家列表"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    when (goal) {
                        ImportGuideGoal.GROUP_BUY -> "选你自己的群就能用食单规则。还没进群也可以先看商家和取餐时间。"
                        ImportGuideGoal.FLIP -> "可以直接翻牌选餐，或者打开新收录的商家看看。"
                        ImportGuideGoal.BROWSE -> "点开任意一家即可查看位置与资料，随时都能开始选餐。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 仅当本次导入包含团餐/线上团购商家时展示关联微信群区块
            if (showGroupSection) {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("catalog_import_group_section"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "可跟团商家 · ${groupBuyItems.size} 家",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (groupBuyItems.size > 1 && groupBuyItems.any { it.localId !in boundMerchantIds }) {
                            TextButton(
                                onClick = onBatchLink,
                                modifier = Modifier.testTag("catalog_import_batch_link"),
                            ) {
                                Text("批量关联")
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    val unlinkedRecs = groupRecommendations.filter { it.merchant.localId !in boundMerchantIds }
                    val recByMerchantId = unlinkedRecs.associateBy { it.merchant.localId }
                    val highRecCount = unlinkedRecs.count { it.confidence == GroupMatchConfidence.HIGH }
                    val hasUnlinkedGroupBuy = groupBuyItems.any { it.localId !in boundMerchantIds }
                    if (!hasNotificationAccess && hasUnlinkedGroupBuy) {
                        Text(
                            "开启通知权限后可自动推荐已收到的微信群，目前仍可手动填写。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(vertical = 6.dp)
                                .testTag("catalog_import_no_permission_hint"),
                        )
                    } else if (unlinkedRecs.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                                .testTag("catalog_import_recommendation_banner"),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (highRecCount > 0) {
                                        "找到 ${unlinkedRecs.size} 个可能匹配的群（$highRecCount 个高匹配）"
                                    } else {
                                        "找到 ${unlinkedRecs.size} 个需要核对的群"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = onOpenRecommendations,
                                    modifier = Modifier.testTag("catalog_import_open_recommendations"),
                                ) {
                                    Text(if (highRecCount > 0) "去确认" else "去选择", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    displayedGroupItems.forEach { item ->
                        val isBound = item.localId in boundMerchantIds
                        val recommendedLabel = if (!isBound) {
                            recByMerchantId[item.localId]
                                ?.takeIf { it.confidence == GroupMatchConfidence.HIGH }
                                ?.candidates?.firstOrNull()?.groupName
                                ?.let { "推荐：$it" }
                        } else null
                        ImportedMerchantRow(
                            item = item,
                            subtitleOverride = recommendedLabel,
                            trailing = {
                                if (isBound) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(end = 4.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            "已关联",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                } else {
                                    TextButton(
                                        onClick = { onLinkMerchant(item.localId) },
                                        modifier = Modifier.testTag("catalog_import_link_${item.localId}"),
                                    ) {
                                        Text("关联群", fontWeight = FontWeight.Bold)
                                        Icon(
                                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                            onClick = { onOpenMerchant(item.localId) },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    }
                    if (groupBuyItems.size > previewLimit) {
                        Text(
                            "还有 ${groupBuyItems.size - previewLimit} 家可在批量关联或已导入食单中查看。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (groupBuyItems.any { it.hasContact }) {
                        Text(
                            "还没进群？点店名查看入群方式。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            } else {
                // 无团餐商家时，简明展示本次新收录/补充的店铺列表，可点开逛店
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("catalog_import_browse_section"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "本次收录 · ${state.items.size} 家",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    state.items.take(previewLimit).forEach { item ->
                        ImportedMerchantRow(
                            item = item,
                            trailing = {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            onClick = { onOpenMerchant(item.localId) },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ImportedMerchantRow(
    item: ImportedMerchantItem,
    subtitleOverride: String? = null,
    trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag("catalog_import_merchant_row_${item.localId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FoodArtImage(
            input = FoodArtInput(merchant = item.name, merchantId = item.localId, merchantView = true),
            modifier = Modifier.size(44.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!item.isNew) {
                    Text(
                        "已有",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val rowSubtitle = subtitleOverride ?: item.locationSummary
            if (rowSubtitle.isNotBlank()) {
                Text(
                    rowSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (subtitleOverride != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (subtitleOverride != null) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        trailing()
    }
}
