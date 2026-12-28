package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.Place
import com.campuseats.storage.SupplyMode

@Composable
internal fun PosterFilters(
    deck: MealDeck,
    filters: RecommendationFilters,
    groups: List<CustomGroup>,
    places: List<Place>,
    onRules: (() -> Unit)?,
    onSave: ((Set<String>) -> Unit)?,
    onPlace: (String) -> Unit,
    onManageGroups: () -> Unit,
    change: (RecommendationFilters) -> Unit,
) {
    var showSheet by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf(false) }
    fun applyScope(next: RecommendationFilters = filters) {
        showSheet = false
        if (next != filters) change(next)
        deck.reset()
    }
    Box {
        TextButton({ showSheet = true }, Modifier.testTag("meal_conditions_toggle")) { Text("调整条件") }
    }
    if (showSheet) {
        FlipFilterSheet(
            deck = deck,
            filters = filters,
            groups = groups,
            places = places,
            onRules = onRules,
            onSave = onSave,
            onPlace = onPlace,
            onManageGroups = onManageGroups,
            onDismiss = { showSheet = false },
            onScopeChange = ::applyScope,
            onOpenDeckRules = {
                showSheet = false
                rules = true
            },
        )
    }
    if (rules) DeckRulesSheet(onDismiss = { rules = false })
}

/**
 * 「调整条件」分组底部面板：把原本平铺 15 项的菜单收拢为翻牌风格 / 来源范围 / 快速筛选三组，
 * 底部保留管理候选池规则、管理分组与翻牌规则入口。面板内选择沿用旧菜单的语义：
 * 修改任何本餐条件都会重置牌堆并按新条件刷新宿主过滤器，同时收起面板。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FlipFilterSheet(
    deck: MealDeck,
    filters: RecommendationFilters,
    groups: List<CustomGroup>,
    places: List<Place>,
    onRules: (() -> Unit)?,
    onSave: ((Set<String>) -> Unit)?,
    onPlace: (String) -> Unit,
    onManageGroups: () -> Unit,
    onDismiss: () -> Unit,
    onScopeChange: (RecommendationFilters) -> Unit,
    onOpenDeckRules: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("flip_filter_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("meal_conditions_panel"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "调整本餐条件",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "仅影响本餐翻牌，不改长期偏好。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("meal_conditions_help"),
            )

            Text(
                text = "翻牌风格",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("flip_filter_style_header"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("熟悉", "均衡", "尝新").forEach { label ->
                    FilterChip(
                        selected = deck.preference == label,
                        onClick = {
                            deck.preference = label
                            onScopeChange(filters)
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("meal_preference_$label"),
                    )
                }
            }
            Text(
                text = "只调整翻牌顺序，不排除商家",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "来源范围",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("flip_filter_source_header"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !deck.pantryOnly && deck.source == null,
                    onClick = {
                        deck.pantryOnly = false
                        deck.source = null
                        onScopeChange(filters)
                    },
                    label = { Text("全部来源") },
                    modifier = Modifier.testTag("meal_source_ALL"),
                )
                listOf(SupplyMode.DELIVERY, SupplyMode.CAMPUS_GROUP_MEAL).forEach { mode ->
                    FilterChip(
                        selected = !deck.pantryOnly && deck.source == mode,
                        onClick = {
                            deck.pantryOnly = false
                            deck.source = mode
                            onScopeChange(filters)
                        },
                        label = { Text(mode.displayName) },
                        modifier = Modifier.testTag("meal_source_${mode.code}"),
                    )
                }
                FilterChip(
                    selected = deck.pantryOnly,
                    onClick = {
                        deck.pantryOnly = true
                        deck.source = null
                        onScopeChange(filters)
                    },
                    label = { Text("只看囤货") },
                    modifier = Modifier.testTag("meal_source_PANTRY"),
                )
            }

            Text(
                text = "快速筛选",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("flip_filter_quick_header"),
            )
            Text(
                text = "到店类型",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filters.venueKind == null,
                    onClick = { onScopeChange(filters.copy(venueKind = null)) },
                    label = { Text("全部类型") },
                    modifier = Modifier.testTag("eat_filter_venue_ALL"),
                )
                OnSiteKind.entries.forEach { kind ->
                    FilterChip(
                        selected = filters.venueKind == kind,
                        onClick = { onScopeChange(filters.copy(venueKind = kind)) },
                        label = { Text(kind.displayName) },
                        modifier = Modifier.testTag("eat_filter_venue_${kind.code}"),
                    )
                }
            }
            if (filters.canteenPlaceIds.isNotEmpty() || places.isNotEmpty()) {
                Text(
                    text = "食堂范围",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (filters.canteenPlaceIds.isNotEmpty()) {
                    FilterChip(
                        selected = false,
                        onClick = { onScopeChange(filters.copy(canteenPlaceIds = emptySet())) },
                        label = { Text("全部食堂") },
                        modifier = Modifier.testTag("eat_filter_canteen_ALL"),
                    )
                }
                places.forEach { place ->
                    val ids = filters.canteenPlaceIds
                    val selected = place.id in ids
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onScopeChange(
                                    filters.copy(canteenPlaceIds = if (selected) ids - place.id else ids + place.id),
                                )
                            },
                            label = { Text(place.name) },
                            modifier = Modifier.testTag("eat_filter_canteen_${place.id}"),
                        )
                        TextButton(
                            onClick = {
                                onDismiss()
                                onPlace(place.id)
                            },
                            modifier = Modifier.testTag("eat_open_canteen_place_${place.id}"),
                        ) { Text("查看${place.name}") }
                    }
                }
                if (onSave != null && places.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onSave(filters.canteenPlaceIds)
                        },
                        modifier = Modifier.testTag("eat_save_canteen_default"),
                    ) { Text("设为本餐次默认食堂") }
                }
            }
            if (groups.isNotEmpty()) {
                Text(
                    text = "分组",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filters.groupId == null,
                        onClick = { onScopeChange(filters.copy(groupId = null)) },
                        label = { Text("全部分组") },
                        modifier = Modifier.testTag("eat_filter_group_ALL"),
                    )
                    groups.forEach { group ->
                        FilterChip(
                            selected = filters.groupId == group.id,
                            onClick = { onScopeChange(filters.copy(groupId = group.id)) },
                            label = { Text("#${group.name}") },
                            modifier = Modifier.testTag("eat_filter_group_${group.id}"),
                        )
                    }
                }
            }
            Text(
                text = "店铺印象",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filters.stance == null,
                    onClick = { onScopeChange(filters.copy(stance = null)) },
                    label = { Text("全部印象") },
                    modifier = Modifier.testTag("eat_filter_stance_ALL"),
                )
                MerchantStance.entries.filterNot { it == MerchantStance.AVOID }.forEach { stance ->
                    FilterChip(
                        selected = filters.stance == stance,
                        onClick = { onScopeChange(filters.copy(stance = stance)) },
                        label = { Text(stance.displayName) },
                        modifier = Modifier.testTag("eat_filter_stance_${stance.name}"),
                    )
                }
            }

            HorizontalDivider()
            if (onRules != null) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onRules()
                    },
                    modifier = Modifier.testTag("meal_open_pool_rules"),
                ) { Text("管理候选池规则") }
            }
            TextButton(
                onClick = {
                    onDismiss()
                    onManageGroups()
                },
                modifier = Modifier.testTag("flip_filter_manage_groups"),
            ) { Text("管理分组") }
            TextButton(
                onClick = {
                    onDismiss()
                    onOpenDeckRules()
                },
                modifier = Modifier.testTag("flip_filter_deck_rules"),
            ) { Text("翻牌规则") }
        }
    }
}
