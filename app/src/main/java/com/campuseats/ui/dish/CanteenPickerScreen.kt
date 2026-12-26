package com.campuseats.ui.dish

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.CanteenSelection
import com.campuseats.storage.CanteenStallOption

/**
 * 无法解析到食堂 / 档口时的兜底页：避免从旧入口进入后整页空白且无法返回。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanteenPickerUnavailableScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("按档口选菜", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("canteen_picker_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(20.dp)
                .testTag("canteen_picker_unavailable"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "还没有找到对应的食堂档口。",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "如果这是还没挂靠食堂的商家，先在商家编辑页选择所属食堂和档口类型，保存后再回来按档口选菜。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onBack, modifier = Modifier.testTag("canteen_picker_unavailable_back")) {
                Text("返回")
            }
        }
    }
}

/**
 * 「先选档口，再看菜品」（#559）：归属与选餐全部走 Place 稳定 ID，
 * 点菜品进入单品详情决定加入备选或记一餐。仅浏览，不写任何业务数据。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CanteenPickerScreen(
    selection: CanteenSelection,
    onBack: () -> Unit,
    onOpenDish: (dishName: String, merchantId: String?) -> Unit,
    onOpenPlace: (String) -> Unit,
    onOpenMenuItem: (String) -> Unit = {},
    shareStall: @Composable (CanteenStallOption) -> Unit = {},
) {
    var selectedStallPlaceId by remember(selection.canteenId) { mutableStateOf<String?>(null) }
    val visibleDishes = selection.dishesForStall(selectedStallPlaceId)
    val selectedStall = selection.stalls.firstOrNull { it.placeId == selectedStallPlaceId }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "在${selection.canteenLabel}内选",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("canteen_picker_title"),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("canteen_picker_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("canteen_picker_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "先选档口，再看菜品；点菜品可查看来源、参考价、评价与历史。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selection.stalls.isNotEmpty()) {
                Text(
                    text = "档口（${selection.stalls.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("canteen_stalls_section"),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedStallPlaceId == null,
                        onClick = { selectedStallPlaceId = null },
                        label = { Text("全部档口") },
                        modifier = Modifier.testTag("canteen_stall_ALL"),
                    )
                    selection.stalls.forEach { stall ->
                        FilterChip(
                            selected = selectedStallPlaceId == stall.placeId,
                            onClick = {
                                selectedStallPlaceId = if (selectedStallPlaceId == stall.placeId) null else stall.placeId
                            },
                            label = { Text(stall.name) },
                            modifier = Modifier.testTag("canteen_stall_${stall.placeId}"),
                        )
                    }
                }
                selectedStall?.let { stall ->
                    StallDetailCard(
                        shareStall = shareStall,
                        stall = stall,
                        stallDishes = selection.dishesForStall(stall.placeId),
                        onOpenPlace = onOpenPlace,
                        onOpenDish = onOpenDish,
                        onOpenMenuItem = onOpenMenuItem,
                    )
                }
            }

            Text(
                text = "菜品（${visibleDishes.size}）" + (selectedStall?.let { " · ${it.name}" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("canteen_dishes_section"),
            )
            if (visibleDishes.isEmpty()) {
                Text(
                    text = "这个食堂还没有菜品记录或菜单单品，记一餐或在商家菜单里添加后会出现在这里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("canteen_picker_empty"),
                )
            } else {
                visibleDishes.forEachIndexed { index, dish ->
                    Card(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                dish.menuItemId?.let(onOpenMenuItem)
                                    ?: onOpenDish(dish.name, dish.merchantId)
                            }
                            .testTag("canteen_dish_$index"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = dish.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val meta = listOfNotNull(
                                dish.stall,
                                dish.referencePriceCents?.let { Money.formatYuan(it) },
                                if (dish.timesEaten > 0) "吃过 ${dish.timesEaten} 次" else "想试未吃",
                            ).joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StallDetailCard(
    shareStall: @Composable (CanteenStallOption) -> Unit,
    stall: CanteenStallOption,
    stallDishes: List<com.campuseats.storage.CanteenDishOption>,
    onOpenPlace: (String) -> Unit,
    onOpenDish: (String, String?) -> Unit,
    onOpenMenuItem: (String) -> Unit,
) {
    Card(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("canteen_stall_card_${stall.placeId}"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stall.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    stall.floor?.takeIf { it.isNotBlank() }?.let { floor ->
                        Text(
                            text = floor,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                shareStall(stall)
                TextButton(
                    onClick = { onOpenPlace(stall.placeId) },
                    modifier = Modifier.testTag("canteen_stall_open_${stall.placeId}"),
                ) { Text("档口详情") }
            }
            if (stallDishes.isEmpty()) {
                Text(
                    text = "这个档口还没有菜品记录或菜单单品",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stallDishes.forEach { dish ->
                        TextButton(
                            onClick = {
                                dish.menuItemId?.let(onOpenMenuItem)
                                    ?: onOpenDish(dish.name, dish.merchantId)
                            },
                            modifier = Modifier.testTag("canteen_stall_dish_${stall.placeId}_${dish.name}"),
                        ) { Text(dish.name) }
                    }
                }
            }
        }
    }
}
