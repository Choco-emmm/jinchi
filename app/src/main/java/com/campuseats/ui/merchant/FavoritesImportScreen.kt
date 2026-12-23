package com.campuseats.ui.merchant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.capture.FavoritesImportDecision
import com.campuseats.capture.FavoritesImportPreviewItem
import com.campuseats.capture.FavoritesPlatform
import com.campuseats.storage.MerchantStance
import com.campuseats.ui.components.InfoHintIcon
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill

sealed interface FavoritesImportUiState {
    data object Loading : FavoritesImportUiState
    data class Failed(val message: String) : FavoritesImportUiState
    data class Disabled(val message: String) : FavoritesImportUiState
    data class Ready(
        val items: List<FavoritesImportPreviewItem>,
        val warnings: List<String> = emptyList(),
        val rawText: String = "",
        val fallbackHint: String? = null,
    ) : FavoritesImportUiState
}

sealed interface FavoritesAiUi {
    data object Idle : FavoritesAiUi
    data object Running : FavoritesAiUi
    data class Failed(val message: String) : FavoritesAiUi
    data class Loaded(val count: Int) : FavoritesAiUi
}

/**
 * 收藏截图批量导入预览页（ADR-0007）：勾选 / 改名 / 删除 / 同名合并，再批量落库。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesImportScreen(
    state: FavoritesImportUiState,
    aiState: FavoritesAiUi = FavoritesAiUi.Idle,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAssistAi: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onSave: (List<FavoritesImportDecision>) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = "导入收藏商家",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    InfoHintIcon(
                        title = "导入说明",
                        text = "点击单行可展开改名或调整印象；勾选不需要的噪声行后点“删除已选”可快速清理。\n\n导入后可在商家详情补全分享链接或淘口令。",
                        tag = "favorites_import_info",
                    )
                },
            )
        },
    ) { innerPadding ->
        if (state is FavoritesImportUiState.Ready) {
            FavoritesPreviewContent(
                state = state,
                aiState = aiState,
                onAssistAi = onAssistAi,
                onOpenAiSettings = onOpenAiSettings,
                onSave = onSave,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                FavoritesImportUiState.Loading -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        text = "正在用 AI 识别收藏页截图…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("favorites_loading"),
                    )
                }

                is FavoritesImportUiState.Failed -> Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("识别失败", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("favorites_error"),
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag("favorites_retry"),
                    ) { Text("重新识别") }
                }

                is FavoritesImportUiState.Disabled -> Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("AI 识图当前不可用", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("favorites_disabled_hint"),
                    )
                    OutlinedButton(
                        onClick = onOpenAiSettings,
                        modifier = Modifier.testTag("favorites_open_ai_settings"),
                    ) { Text("去 AI 设置配置") }
                }

                is FavoritesImportUiState.Ready -> Unit
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavoritesPreviewContent(
    state: FavoritesImportUiState.Ready,
    aiState: FavoritesAiUi,
    onAssistAi: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onSave: (List<FavoritesImportDecision>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val decisions = remember(state.items) {
        mutableStateListOf<FavoritesImportDecision>().apply {
            addAll(
                state.items.map { item ->
                    FavoritesImportDecision(
                        item = item,
                        selected = item.defaultSelected,
                        name = item.name,
                        mergeIntoMerchantId = item.existingMerchantId,
                        stance = MerchantStance.TO_EXPLORE,
                        platform = item.platform,
                    )
                }
            )
        }
    }
    var expandedKeys by remember(state.items) { mutableStateOf<Set<String>>(emptySet()) }
    val selectedCount = decisions.count { it.selected }
    val allSelected = decisions.isNotEmpty() && selectedCount == decisions.size
    val validSelectedCount = decisions.count { it.selected && it.name.isNotBlank() && it.platform != null }
    val selectedMissingPlatform = decisions.count { it.selected && it.name.isNotBlank() && it.platform == null }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "共 ${decisions.size} 家候选，已选 $selectedCount 家（点击行展开编辑）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("favorites_summary"),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val next = !allSelected
                        decisions.forEachIndexed { index, d -> decisions[index] = d.copy(selected = next) }
                    },
                    enabled = decisions.isNotEmpty(),
                    modifier = Modifier.testTag("favorites_select_all"),
                ) { Text(if (allSelected) "全不选" else "全选") }
                OutlinedButton(
                    onClick = {
                        decisions.forEachIndexed { index, d -> decisions[index] = d.copy(selected = !d.selected) }
                    },
                    enabled = decisions.isNotEmpty(),
                    modifier = Modifier.testTag("favorites_invert_selection"),
                ) { Text("反选") }
                OutlinedButton(
                    onClick = {
                        val toRemove = decisions.filter { it.selected }.mapTo(mutableSetOf()) { it.item.key }
                        decisions.removeAll { it.selected }
                        expandedKeys = expandedKeys - toRemove
                    },
                    enabled = selectedCount > 0,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("favorites_batch_delete"),
                ) { Text("删除已选 ($selectedCount)") }
                OutlinedButton(
                    onClick = {
                        decisions.forEachIndexed { index, decision ->
                            if (decision.mergeIntoMerchantId == null) {
                                decisions[index] = decision.copy(stance = MerchantStance.TO_EXPLORE)
                            }
                        }
                    },
                    modifier = Modifier.testTag("favorites_batch_to_explore"),
                ) { Text("全部待探") }
                OutlinedButton(
                    onClick = {
                        decisions.forEachIndexed { index, decision ->
                            if (decision.mergeIntoMerchantId == null) {
                                decisions[index] = decision.copy(stance = MerchantStance.FAVORITE)
                            }
                        }
                    },
                    modifier = Modifier.testTag("favorites_batch_favorite"),
                ) { Text("全部收藏") }
                OutlinedButton(
                    onClick = onAssistAi,
                    enabled = aiState !is FavoritesAiUi.Running,
                    modifier = Modifier.testTag("favorites_ai_assist"),
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (aiState is FavoritesAiUi.Running) "AI 解析中…" else "AI 辅助补充")
                }
            }

            state.warnings.forEach { warning ->
                Text(
                    text = "· $warning",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.fallbackHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("favorites_fallback_hint"),
                )
            }

            when (val ai = aiState) {
                is FavoritesAiUi.Failed -> Text(
                    text = ai.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("favorites_ai_error"),
                )
                is FavoritesAiUi.Loaded -> Text(
                    text = "AI 补充解析完成，新增 ${ai.count} 个候选",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("favorites_ai_result"),
                )
                FavoritesAiUi.Idle, FavoritesAiUi.Running -> Unit
            }

            decisions.forEachIndexed { index, decision ->
                val itemKey = decision.item.key
                val expanded = itemKey in expandedKeys
                fun toggleExpand() {
                    expandedKeys = if (expanded) expandedKeys - itemKey else expandedKeys + itemKey
                }
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("favorites_item_$index"),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Checkbox(
                                checked = decision.selected,
                                onCheckedChange = { checked ->
                                    decisions[index] = decision.copy(selected = checked)
                                },
                                modifier = Modifier.testTag("favorites_check_$index"),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = ::toggleExpand)
                                    .testTag("favorites_title_$index"),
                            ) {
                                Text(
                                    text = decision.name.ifBlank { "未命名商家" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = if (decision.mergeIntoMerchantId != null) {
                                    "${decision.platform?.displayName ?: "平台待确认"} · 合并已有"
                                } else {
                                    "${decision.platform?.displayName ?: "平台待确认"} · ${decision.stance.displayName}"
                                }
                                val qualityLabel = buildString {
                                    if (decision.item.lowConfidence) append(" · 低可信")
                                    if (decision.item.evidence.isNotBlank()) append(" · 有依据")
                                }
                                Text(
                                    text = meta + qualityLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (decision.item.lowConfidence || decision.platform == null) {
                                    Text(
                                        text = "默认不勾选，请展开核对",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        maxLines = 1,
                                        modifier = Modifier.testTag("favorites_hint_$index"),
                                    )
                                }
                            }
                            IconButton(
                                onClick = ::toggleExpand,
                                modifier = Modifier.size(36.dp).testTag("favorites_expand_$index"),
                            ) {
                                Icon(
                                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (expanded) "收起编辑" else "展开编辑",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    expandedKeys = expandedKeys - itemKey
                                    decisions.removeAt(index)
                                },
                                modifier = Modifier.size(36.dp).testTag("favorites_delete_$index"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "删除这一项",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (expanded) {
                            Column(
                                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = decision.name,
                                    onValueChange = { name ->
                                        decisions[index] = decision.copy(name = name)
                                    },
                                    label = { Text("商家名称") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("favorites_name_$index"),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        "平台",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FavoritesPlatform.entries.forEach { platform ->
                                        FilterChip(
                                            selected = decision.platform == platform,
                                            onClick = {
                                                decisions[index] = decision.copy(platform = platform)
                                            },
                                            label = { Text(platform.displayName) },
                                            modifier = Modifier.testTag(
                                                "favorites_platform_${platform.name.lowercase()}_$index"
                                            ),
                                        )
                                    }
                                }
                                if (decision.item.evidence.isNotBlank()) {
                                    Text(
                                        text = "识别依据：${decision.item.evidence}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("favorites_evidence_$index"),
                                    )
                                }
                                if (decision.item.lowConfidence) {
                                    Text(
                                        text = "该候选置信度较低，已默认取消勾选；请核对后手动勾选。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.testTag("favorites_low_confidence_$index"),
                                    )
                                }
                                if (decision.mergeIntoMerchantId != null) {
                                    val preserved = decision.item.existingStance ?: MerchantStance.TO_EXPLORE
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        StancePill(
                                            stance = preserved,
                                            modifier = Modifier.testTag("favorites_stance_preserved_$index"),
                                        )
                                        Text(
                                            text = "合并入库，保留库内原印象",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    StanceSwitcherRow(
                                        stance = decision.stance,
                                        index = index,
                                        onStanceChange = { next ->
                                            decisions[index] = decision.copy(stance = next)
                                        },
                                    )
                                }
                                decision.item.existingMerchantName?.let { existingName ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = if (decision.mergeIntoMerchantId != null) {
                                                "补充 $existingName 的${decision.platform?.displayName ?: "待确认平台"}入口"
                                            } else {
                                                "库内已有 $existingName，改为新建"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Switch(
                                            checked = decision.mergeIntoMerchantId != null,
                                            onCheckedChange = { merge ->
                                                decisions[index] = decision.copy(
                                                    mergeIntoMerchantId = if (merge) decision.item.existingMerchantId else null,
                                                )
                                            },
                                            modifier = Modifier.testTag("favorites_merge_$index"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column {
                HorizontalDivider()
                if (selectedMissingPlatform > 0) {
                    Text(
                        text = "有 $selectedMissingPlatform 条已勾选候选尚未确认平台，展开选择后才会导入。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("favorites_missing_platform_hint"),
                    )
                }
                Button(
                    onClick = { onSave(decisions.toList()) },
                    enabled = validSelectedCount > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("favorites_save"),
                ) {
                    Text("导入 $validSelectedCount 家商家")
                }
            }
        }
    }
}

/**
 * 单卡印象切换：Chip 直切「待探 / 收藏」，`⋯` 菜单补「一般 / 避雷」两档。
 */
@Composable
private fun StanceSwitcherRow(
    stance: MerchantStance,
    index: Int,
    onStanceChange: (MerchantStance) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = stance == MerchantStance.TO_EXPLORE,
            onClick = { onStanceChange(MerchantStance.TO_EXPLORE) },
            label = { Text(MerchantStance.TO_EXPLORE.displayName) },
            modifier = Modifier.testTag("favorites_chip_to_explore_$index"),
        )
        FilterChip(
            selected = stance == MerchantStance.FAVORITE,
            onClick = { onStanceChange(MerchantStance.FAVORITE) },
            label = { Text(MerchantStance.FAVORITE.displayName) },
            modifier = Modifier.testTag("favorites_chip_favorite_$index"),
        )
        IconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier.testTag("favorites_stance_menu_$index"),
        ) {
            Icon(Icons.Default.MoreVert, contentDescription = "更多印象选项")
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(MerchantStance.NEUTRAL.displayName) },
                onClick = {
                    onStanceChange(MerchantStance.NEUTRAL)
                    menuExpanded = false
                },
                modifier = Modifier.testTag("favorites_menu_neutral_$index"),
            )
            DropdownMenuItem(
                text = { Text(MerchantStance.AVOID.displayName) },
                onClick = {
                    onStanceChange(MerchantStance.AVOID)
                    menuExpanded = false
                },
                modifier = Modifier.testTag("favorites_menu_avoid_$index"),
            )
        }
    }
}
