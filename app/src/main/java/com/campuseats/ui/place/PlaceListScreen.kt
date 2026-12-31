package com.campuseats.ui.place

import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.foundation.border
import com.campuseats.ui.merchant.Paper
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.ui.components.JinchiBowl
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import kotlinx.coroutines.launch

@Composable
internal fun DirectoryTab(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val mode = tag.startsWith("merchant_mode_")
    val ink = Paper.ink
    val marker = if (mode) WarmPaperPalette.ActionOrange else Paper.yellow
    Box(
        Modifier.testTag(tag).selectable(selected, role = Role.Tab, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .drawBehind {
            val y = size.height - (if (mode) 2.dp else 15.dp).toPx()
            if (selected) drawLine(marker, Offset(5.dp.toPx(), y), Offset(size.width - 5.dp.toPx(), y),
                (if (mode) 3.dp else 9.dp).toPx())
            }.padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, maxLines = 1, fontSize = if (mode || tag.startsWith("place_filter_")) LocalTextStyle.current.fontSize else 18.sp, color = if (selected) ink else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

internal val LocalDirectoryAction = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

@Composable
internal fun DirectoryHeader(
    places: Boolean,
    onSwitch: (() -> Unit)?,
    onBack: (() -> Unit)?,
    actions: List<Pair<String, () -> Unit>>,
    onOpenLists: (() -> Unit)? = null,
    onOpenCanteens: (() -> Unit)? = null,
    onWriteList: (() -> Unit)? = null,
) {
    val inSquare = onOpenCanteens != null
    var expanded by remember { mutableStateOf(false) }
    val quickAdd = LocalDirectoryAction.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (quickAdd != null && onBack == null) JinchiBowl(Modifier.size(28.dp))
        if (onBack != null) {
            IconButton(onBack, Modifier.testTag(if (places) "place_list_back" else "merchant_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup()) {
            if (!places || onSwitch != null) {
                DirectoryTab("商家", !places && !inSquare, "merchant_primary") { if (places || inSquare) onSwitch?.invoke() }
            }
            DirectoryTab("场所", places, if (places) "place_list_title" else "merchant_open_places") {
                if (inSquare) onOpenCanteens?.invoke() else if (!places) onSwitch?.invoke()
            }
            if (onOpenLists != null) {
                DirectoryTab("食单", inSquare, "directory_food_lists") {
                    if (!inSquare) onOpenLists()
                }
            }
        }
        if (inSquare && onWriteList != null) {
            TextButton(
                onClick = onWriteList,
                modifier = Modifier.testTag("directory_write_list"),
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Icon(Icons.Default.Edit, null, Modifier.size(17.dp))
                Spacer(Modifier.width(3.dp))
                Text("写食单", fontWeight = FontWeight.Bold)
            }
        } else if (!inSquare) Box {
            IconButton(
                onClick = { expanded = true },
                modifier = Modifier.size(36.dp).testTag(if (places) "place_list_add" else "merchant_add"),
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = if (places) "添加场所" else "添加商家",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded, { expanded = false }) {
                actions.forEachIndexed { index, (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        expanded = false
                        action()
                    }, modifier = Modifier.testTag("directory_action_$index"))
                }
            }
        }
        if (!inSquare) quickAdd?.invoke()
    }
}

@Composable
internal fun DirectorySearch(prefix: String, hint: String, query: String, change: (String) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        OutlinedTextField(
            value = query, onValueChange = { change(it.replace(Regex("[\\r\\n]+"), " ")) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("${prefix}_search_input"),
            singleLine = true,
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton({ change("") }, Modifier.testTag("${prefix}_search_clear")) {
                    Icon(Icons.Default.Close, "清空搜索")
                } }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaceListScreen(
    places: List<Place>,
    onOpenPlace: (String) -> Unit,
    onAddPlace: () -> Unit,
    onBack: (() -> Unit)? = null,
    onSwitchToMerchants: (() -> Unit)? = null,
    onOpenLists: (() -> Unit)? = null,
    onManagePlaces: (() -> Unit)? = null,
) {
    val canteensOnly = onSwitchToMerchants != null
    var query by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    // 路由重新订阅数据时先发空列表，避免空布局把保存的索引截到顶部。
    val restoredState = rememberLazyListState()
    val state = if (places.isEmpty()) rememberLazyListState() else restoredState
    val scope = rememberCoroutineScope()
    val rows = remember(places, canteensOnly) {
        val byId = places.associateBy { it.id }
        places.filter { !canteensOnly || it.isCanteen || it.isStall }.map { place ->
            val parent = place.parentCanteenId?.let(byId::get)
            val meta = listOfNotNull(place.kind.displayName, place.school ?: parent?.school,
                place.campus ?: parent?.campus, parent?.name, place.floor ?: parent?.floor,
                place.stallNumber, place.locationNote).filter(String::isNotBlank).joinToString(" · ")
            place to meta
        }
    }
    val filtered = remember(rows, query, code) {
        val term = query.trim()
        rows.filter { (place, meta) ->
            (code == null || place.kind.code == code) &&
                (place.name.contains(term, true) || meta.contains(term, true) ||
                    place.aliases.any { it.contains(term, true) })
        }
    }
    // 商家页内的场所列表与商家列表共用宿主边距，独立页面才需要系统安全区。
    val insets = if (onSwitchToMerchants == null) Modifier.safeDrawingPadding() else Modifier
    LazyColumn(
        modifier = insets.fillMaxSize().testTag("place_list"),
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        item("primary") {
            val actions = buildList {
                add((if (canteensOnly) "新增食堂" else "新增场所") to onAddPlace)
                if (onManagePlaces != null) add("管理地点" to onManagePlaces)
            }
            DirectoryHeader(true, onSwitchToMerchants ?: onBack, onBack, actions, onOpenLists)
        }
        stickyHeader {
            DirectorySearch("place", if (canteensOnly) "搜索食堂、档口、校区或楼层" else "搜索场所、校区或楼层", query) {
                query = it
                scope.launch { state.scrollToItem(0) }
            }
        }
        item("kinds") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
                val kinds = if (canteensOnly) listOf(PlaceKind.CANTEEN, PlaceKind.STALL) else PlaceKind.entries
                (listOf<PlaceKind?>(null) + kinds).forEach { kind ->
                    val label = if (kind == PlaceKind.RESTAURANT) "餐厅" else kind?.displayName ?: "全部"
                    DirectoryTab(label, code == kind?.code, "place_filter_${kind?.code ?: "ALL"}") {
                        code = kind?.code
                        scope.launch { state.scrollToItem(0) }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item {
            if (canteensOnly && rows.isEmpty()) {
                Column(Modifier.padding(14.dp)) {
                    Text("还没有食堂", style = MaterialTheme.typography.titleMedium)
                    Text("先添加常去的食堂，就能按楼层挑档口、选菜。")
                    TextButton(onClick = onAddPlace) { Text("添加食堂") }
                }
            } else {
                Text(if (canteensOnly) "没有匹配的食堂或档口" else "还没有匹配的场所。", Modifier.padding(14.dp))
            }
        }
        itemsIndexed(filtered, key = { _, row -> "place:${row.first.id}" }) { index, (place, meta) ->
            Column(Modifier.fillMaxWidth().clickable { onOpenPlace(place.id) }
                .testTag("place_list_entry_$index").padding(10.dp)) {
                Text(place.name, fontWeight = FontWeight.SemiBold)
                Text(meta, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
