@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.campuseats.ui.place

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.normalizeMenuItemName
import com.campuseats.storage.orderedTimedThenUntimed
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val RECORD_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-M-d HH:mm")

/**
 * 场所详情（ADR-0029 / #559）：食堂 / 档口 / 普通餐厅 / 饮品店 / 通用场所的独立详情页，
 * 不再伪装成商家详情。食堂下辖档口、菜品与记录；档口展示自身信息、菜品与记录。
 */
@Composable
fun PlaceDetailScreen(
    place: Place,
    stalls: List<Place>,
    records: List<MealRecord>,
    parentName: String?,
    zoneId: ZoneId,
    onOpenPlace: (String) -> Unit,
    onAddStall: () -> Unit,
    onPickStall: () -> Unit,
    onEdit: () -> Unit,
    onAddRecord: () -> Unit,
    linkedMerchantNames: Map<String, String> = emptyMap(),
    onOpenMerchant: (String) -> Unit = {},
    menuItems: List<MenuItem> = emptyList(),
    onOpenMenuItem: (String) -> Unit = {},
    favoriteEntry: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaceHeader(place = place, parentName = parentName, onEdit = onEdit, onOpenMerchant = onOpenMerchant)

        favoriteEntry()
        if (place.isCanteen) {
            CanteenStallsSection(
                stalls = stalls,
                onOpenPlace = onOpenPlace,
                onAddStall = onAddStall,
                onPickStall = onPickStall,
                linkedMerchantNames = linkedMerchantNames,
            )
        }

        PlaceDishesSection(
            place = place,
            stalls = stalls,
            records = records,
            menuItems = menuItems,
            onOpenMenuItem = onOpenMenuItem,
        )

        PlaceRecordsSection(
            records = records,
            zoneId = zoneId,
            onAddRecord = onAddRecord,
        )
    }
}

@Composable
private fun PlaceHeader(
    place: Place,
    parentName: String?,
    onEdit: () -> Unit,
    onOpenMerchant: (String) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("place_header"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = place.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = place.kind.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                TextButton(onClick = onEdit, modifier = Modifier.testTag("place_edit_button")) {
                    Text("编辑")
                }
            }
            val location = listOfNotNull(place.school, place.campus, place.floor)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (location.isNotBlank()) {
                Text(
                    text = location,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            if (place.isStall && !parentName.isNullOrBlank()) {
                Text(
                    text = "所属食堂：$parentName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            if (place.isStall && !place.merchantId.isNullOrBlank()) {
                TextButton(
                    onClick = { onOpenMerchant(place.merchantId) },
                    modifier = Modifier.testTag("place_open_merchant"),
                ) {
                    Text("查看商家与菜单")
                }
            }
        }
    }
}

@Composable
private fun CanteenStallsSection(
    stalls: List<Place>,
    onOpenPlace: (String) -> Unit,
    onAddStall: () -> Unit,
    onPickStall: () -> Unit,
    linkedMerchantNames: Map<String, String>,
) {
    var selectedFloor by remember { mutableStateOf<String?>(null) }
    var stallNumberQuery by remember { mutableStateOf("") }
    var showMoreFilters by remember { mutableStateOf(false) }

    val knownFloors = stalls.mapNotNull { it.floor?.takeIf { floor -> floor.isNotBlank() } }.distinct()
    val filtered = stalls.filter { stall ->
        val floorMatch = selectedFloor == null || stall.floor == selectedFloor
        val query = stallNumberQuery.trim()
        val numberMatch = query.isEmpty() || (stall.stallNumber?.contains(query, ignoreCase = true) == true)
        floorMatch && numberMatch
    }

    Text(
        text = "档口（${stalls.size}）",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag("place_stalls_section"),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = onAddStall,
            modifier = Modifier.testTag("place_add_stall"),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Text("新增档口")
        }
        TextButton(
            onClick = onPickStall,
            modifier = Modifier.testTag("place_pick_stall"),
        ) {
            Text("按档口选菜")
        }
    }
    if (knownFloors.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedFloor == null,
                onClick = { selectedFloor = null },
                label = { Text("全部楼层") },
                modifier = Modifier.testTag("place_floor_all"),
            )
            knownFloors.forEach { floor ->
                FilterChip(
                    selected = selectedFloor == floor,
                    onClick = { selectedFloor = floor },
                    label = { Text(floor) },
                    modifier = Modifier.testTag("place_floor_$floor"),
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = showMoreFilters || stallNumberQuery.isNotBlank(),
            onClick = { showMoreFilters = !showMoreFilters },
            label = {
                Text(
                    if (stallNumberQuery.isNotBlank()) "档口号：${stallNumberQuery.trim()}"
                    else "更多筛选",
                )
            },
            modifier = Modifier.testTag("place_more_filters"),
        )
        if (stallNumberQuery.isNotBlank()) {
            TextButton(
                onClick = { stallNumberQuery = "" },
                modifier = Modifier.testTag("place_stall_number_clear"),
            ) {
                Text("清除")
            }
        }
    }
    if (showMoreFilters) {
        OutlinedTextField(
            value = stallNumberQuery,
            onValueChange = { stallNumberQuery = it },
            label = { Text("按档口号搜索，如 12、A03") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("place_stall_number_query"),
        )
    }
    if (filtered.isEmpty()) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "先选档口，再看菜品。还没有登记档口，可从上方新增。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp),
            )
        }
    } else {
        filtered.forEachIndexed { index, stall ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenPlace(stall.id) }
                    .testTag("place_stall_entry_$index"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stall.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val meta = listOfNotNull(
                            stall.floor,
                            stall.stallNumber,
                            stall.locationNote,
                        ).filter { it.isNotBlank() }
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        linkedMerchantNames[stall.merchantId]?.takeIf { it.isNotBlank() }?.let { merchantName ->
                            Text(
                                text = "关联商家：$merchantName",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "进入档口",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private data class DishSummary(
    val name: String,
    val timesEaten: Int,
    val referencePriceCents: Long? = null,
    val menuItemId: String? = null,
    val merchantId: String? = null,
    val sourceLabel: String? = null,
)

@Composable
private fun PlaceDishesSection(
    place: Place,
    stalls: List<Place>,
    records: List<MealRecord>,
    menuItems: List<MenuItem>,
    onOpenMenuItem: (String) -> Unit,
) {
    val dishes = rememberDishes(place, stalls, records, menuItems)
    Text(
        text = "菜品（${dishes.size}）",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag("place_dishes_section"),
    )
    if (dishes.isEmpty()) {
        Text(
            text = "还没有菜品记录或菜单单品，记一餐或在商家菜单里添加后会出现在这里。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        dishes.forEachIndexed { index, dish ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = dish.menuItemId != null) {
                        dish.menuItemId?.let(onOpenMenuItem)
                    }
                    .testTag("place_dish_$index"),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = dish.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val meta = listOfNotNull(
                            dish.sourceLabel?.takeIf { place.isCanteen },
                            dish.referencePriceCents?.let { Money.formatYuan(it) },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = if (dish.timesEaten > 0) "吃过 ${dish.timesEaten} 次" else "想试未吃",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun rememberDishes(
    place: Place,
    stalls: List<Place>,
    records: List<MealRecord>,
    menuItems: List<MenuItem>,
): List<DishSummary> {
    val stallByMerchantId = stalls.mapNotNull { stall ->
        stall.merchantId?.takeIf { it.isNotBlank() }?.let { it to stall }
    }.toMap()
    val stallById = stalls.associateBy { it.id }
    val data = LinkedHashMap<String, DishSummary>()

    // 商家菜单先入表：每个商家内名称独立，带稳定单品 ID 与参考价。
    menuItems.forEach { item ->
        val boundStall = stallByMerchantId[item.merchantId]
            ?: if (place.merchantId == item.merchantId) place else null
        val key = itemKey(item.merchantId, item.name)
        data[key] = DishSummary(
            name = item.name,
            timesEaten = 0,
            referencePriceCents = item.referencePriceCents,
            menuItemId = item.id,
            merchantId = item.merchantId,
            sourceLabel = boundStall?.name?.takeIf { it != place.name },
        )
    }

    // 用餐记录只补次数，不覆盖菜单单品的稳定身份与参考价。
    records.forEach { record ->
        val boundStall = record.merchantId?.let(stallByMerchantId::get)
            ?: record.placeId?.let(stallById::get)
            ?: if (record.placeId == place.id || record.merchantId == place.merchantId) place else null
        val effectiveMerchantId = record.merchantId ?: boundStall?.merchantId
        record.itemNames.forEach { raw ->
            val name = raw.trim()
            if (name.isEmpty()) return@forEach
            val key = itemKey(effectiveMerchantId, name)
            val existing = data[key]
            data[key] = if (existing != null) {
                existing.copy(timesEaten = existing.timesEaten + 1)
            } else {
                DishSummary(
                    name = name,
                    timesEaten = 1,
                    merchantId = effectiveMerchantId,
                    sourceLabel = boundStall?.name?.takeIf { it != place.name },
                )
            }
        }
    }
    return data.values.sortedWith(
        compareByDescending<DishSummary> { it.timesEaten }.thenBy { it.name },
    )
}

private fun itemKey(merchantId: String?, name: String): String =
    "${merchantId.orEmpty()}|${normalizeMenuItemName(name)}"

@Composable
private fun PlaceRecordsSection(
    records: List<MealRecord>,
    zoneId: ZoneId,
    onAddRecord: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "用餐记录（${records.size}）",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        FilledTonalButton(onClick = onAddRecord, modifier = Modifier.testTag("place_add_record")) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Text("记一餐")
        }
    }
    val ordered = records.orderedTimedThenUntimed()
    if (ordered.isEmpty()) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "还没有用餐记录。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp),
            )
        }
    } else {
        ordered.forEachIndexed { index, record ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("place_record_$index"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = record.eatenAtEpochMillis?.let {
                                Instant.ofEpochMilli(it).atZone(zoneId).format(RECORD_TIME_FORMATTER)
                            } ?: "未记时间",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        record.paidPriceCents?.let { price ->
                            Text(
                                text = Money.formatYuan(price),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (record.itemNames.isNotEmpty()) {
                        Text(
                            text = record.itemNames.joinToString("、"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    if (!record.stall.isNullOrBlank()) {
                        Text(
                            text = "档口：${record.stall}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
