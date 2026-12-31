package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.campuseats.campus.SavedHomeLocation
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.campus.browseChoices
import com.campuseats.campus.discoveryTopics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import com.campuseats.R
import com.campuseats.campus.AggregatedDish
import com.campuseats.campus.AggregatedPlace
import com.campuseats.campus.CatalogAggregation
import com.campuseats.campus.CatalogRecommendation
import com.campuseats.campus.CatalogWork
import com.campuseats.foodart.FoodArtInput
import com.campuseats.campus.CatalogEntry
import com.campuseats.campus.readingRules
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation as BackupRecommendation
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.lists.FoodListAutoMetadata
import com.campuseats.ui.lists.FoodListCoverCard
import com.campuseats.ui.lists.FoodListCoverTheme
import com.campuseats.ui.lists.rememberCoverDrawables
import com.campuseats.ui.lists.resolveCoverThemeCode

internal val HomeCream: Color get() = PosterPalette.cream
internal val HomePaper: Color get() = PosterPalette.paper
internal val HomeYellow: Color get() = PosterPalette.coverYellow
internal val HomeInk: Color get() = PosterPalette.ink
internal val HomeMuted: Color get() = PosterPalette.muted
internal val HomeLine: Color get() = PosterPalette.line
internal val HomeTan: Color get() = PosterPalette.coverTan
internal val HomeGreenBg: Color get() = PosterPalette.coverForest

private data class HomeCategory(val label: String, val art: Int?, val tint: Color)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FoodListPrototypeHome(
    container: com.campuseats.core.AppContainer,
    works: List<CatalogWork>,
    campusWorks: List<CatalogWork>,
    matches: List<CatalogWork>,
    school: String?,
    campus: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    mode: DiscoveryMode,
    onModeChange: (DiscoveryMode) -> Unit,
    schoolOptions: List<String>,
    onPickLocation: (String?, String?) -> Unit,
    currentLocation: SavedHomeLocation,
    regions: List<SavedHomeLocation.Region>,
    onBrowse: (SavedHomeLocation) -> Unit,
    openSource: (CatalogRecommendation) -> Unit,
    searchResults: @Composable () -> Unit,
    selectedCategory: String?,
    onCategoryChange: (String?) -> Unit,
    follows: List<com.campuseats.campus.FollowedList>,
    prefs: com.campuseats.storage.UserPreferences,
    catalogStatus: CatalogStatus,
    busy: Boolean,
    error: String?,
    bulkMode: Boolean,
    bulkWorks: Set<String>,
    onBulkModeChange: (Boolean) -> Unit,
    onBulkWorksChange: (Set<String>) -> Unit,
    aggregation: CatalogAggregation,
    onOpenWork: (CatalogWork) -> Unit,
    onOpenMyLists: () -> Unit,
    onOpenDraft: () -> Unit,
    onRetry: () -> Unit,
    onOpenBulkPreview: (List<CatalogWork>) -> Unit,
    onMessage: (String) -> Unit,
    onFollowDish: (CatalogRecommendation) -> Unit,
    shareCodeEntry: @Composable () -> Unit,
    onOpenEntry: (CatalogWork, String) -> Unit = { work, _ -> onOpenWork(work) },
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val cream = if (dark) PosterPalette.darkCream else HomeCream
    val paper = if (dark) PosterPalette.darkPaper else HomePaper
    val ink = if (dark) PosterPalette.cream else HomeInk
    val muted = if (dark) PosterPalette.darkMuted else HomeMuted
    val line = if (dark) PosterPalette.darkLine else HomeLine
    var showLocation by remember { mutableStateOf(false) }
    val isCampus = !school.isNullOrBlank()
    fun regionLabel(region: SavedHomeLocation.Region) =
        if (region.region == REGION_GZ_UNIVERSITY_TOWN) "广州大学城" else region.region
    val locationLabel = when {
        currentLocation is SavedHomeLocation.Region -> regionLabel(currentLocation)
        school.isNullOrBlank() -> "不限地点"
        campus.isNullOrBlank() -> school
        else -> "$school · $campus"
    }

    if (showLocation) {
        ModalBottomSheet(
            onDismissRequest = { showLocation = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = cream,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                var pickingSchool by remember { mutableStateOf(school) }
                val options = pickingSchool?.let { campusOptionsFor(it, works) }.orEmpty()
                FoodListLocationPicker(
                    school = pickingSchool,
                    anywhereSelected = pickingSchool == null && currentLocation !is SavedHomeLocation.Region,
                    campus = if (pickingSchool == school) campus else null,
                    schoolOptions = schoolOptions,
                    campusOptions = options,
                    ink = ink, muted = muted, line = line,
                    onPick = { nextSchool, nextCampus ->
                        if (nextSchool != null && nextCampus == null && campusOptionsFor(nextSchool, works).isNotEmpty()) {
                            pickingSchool = nextSchool
                        } else {
                            onPickLocation(nextSchool, nextCampus)
                            showLocation = false
                        }
                    },
                )
                regions.forEach { region ->
                    TextButton({ onBrowse(region); showLocation = false }, Modifier.padding(horizontal = 12.dp)) {
                        Text(regionLabel(region))
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cream)
            .padding(start = 16.dp, end = 16.dp, top = 3.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        // 顶行：左侧轻量地点下拉，右侧我的食单与批量入口。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showLocation = true }
                    .testTag("food_home_location")
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = PosterPalette.listAction, modifier = Modifier.size(18.dp))
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    val style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.ExtraBold,
                    )
                    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                    val label = if (school.isNullOrBlank() || campus.isNullOrBlank() ||
                        currentLocation is SavedHomeLocation.Region
                    ) locationLabel else {
                        // Keep school and campus names intact when the full label cannot fit.
                        val compact = "$school·$campus"
                        fun fits(text: String) = measurer.measure(text, style, softWrap = false).size.width <= constraints.maxWidth
                        when {
                            fits(locationLabel) -> locationLabel
                            fits(compact) -> compact
                            else -> "$school\n$campus"
                        }
                    }
                    Text(label, style = style, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "切换地点", tint = PosterPalette.listAction, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { onBulkModeChange(!bulkMode); onBulkWorksChange(emptySet()) },
                modifier = Modifier.size(40.dp).testTag("multi_source_bulk_toggle"),
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = "批量导入", tint = muted, modifier = Modifier.size(18.dp))
            }
            Text(
                text = "我的食单 ›",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = ink.copy(alpha = 0.72f),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenMyLists)
                    .testTag("home_my_lists")
                    .padding(horizontal = 2.dp, vertical = 10.dp),
            )
        }

        // 搜索框：右侧带分享码入口。
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cream,
            border = BorderStroke(1.dp, ink.copy(alpha = 0.72f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 1.dp, bottom = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "搜食单、店名、菜品或地点",
                            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            onQueryChange(it)
                            if (mode != DiscoveryMode.LISTS) onModeChange(DiscoveryMode.LISTS)
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = ink, fontSize = 16.sp),
                        cursorBrush = SolidColor(ink),
                        modifier = Modifier.fillMaxWidth().testTag("campus_discovery_search"),
                    )
                }
                shareCodeEntry()
            }
        }

        if (query.isNotBlank() || mode != DiscoveryMode.LISTS) {
            FoodListResultHeader(
                mode = mode,
                onModeChange = onModeChange,
                query = query,
                onBackHome = {
                    if (query.isNotBlank()) onQueryChange("")
                    onModeChange(DiscoveryMode.LISTS)
                },
                ink = ink,
                muted = muted,
                paper = paper,
                line = line,
            )
        } else {
            FoodListCategories(
                isCampus = isCampus,
                hasGroup = campusWorks.any { "团餐" in it.discoveryTopics() },
                selectedCategory = selectedCategory,
                onCategoryChange = onCategoryChange,
                ink = ink,
                muted = muted,
            )
            if (selectedCategory != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = paper,
                    border = BorderStroke(1.dp, line),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onCategoryChange(null) }
                        .testTag("home_category_clear"),
                ) {
                    Text(
                        "已选：$selectedCategory · 点此清除",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = muted,
                    )
                }
            }
        }

        when (catalogStatus) {
            CatalogStatus.Loading -> {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("catalog_loading"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("正在打开食单…", color = muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
            CatalogStatus.Failed -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    OutlinedButton(onClick = onRetry, modifier = Modifier.testTag("catalog_retry")) { Text("重新加载") }
                }
            }
            CatalogStatus.Loaded -> {
                if (query.isNotBlank()) searchResults()
                if (campusWorks.isEmpty()) {
                    if (works.isEmpty()) {
                        EmptyHomeState(ink = ink, muted = muted, onOpenDraft = onOpenDraft, onOpenMyLists = onOpenMyLists)
                    } else {
                        Text("这个地点暂时没有食单。", color = muted)
                    }
                    TextButton(onClick = { showLocation = true }) { Text("看看其他地点") }
                } else if (query.isNotBlank() && mode != DiscoveryMode.LISTS) {
                    // 上方已经按实际命中对象展示结果。
                } else if (mode == DiscoveryMode.MERCHANTS || mode == DiscoveryMode.PLACES) {
                    val entries = aggregation.merchants.filter {
                        (it.entryKind == ENTRY_KIND_PLACE) == (mode == DiscoveryMode.PLACES)
                    }
                    if (entries.isEmpty()) {
                        Text("该校区暂无同学推荐的商家，可切换地点或调整关键词后再试。", color = muted)
                    } else {
                        entries.forEach { AggregatedPlaceCard(it, container, openSource) }
                    }
                } else if (mode == DiscoveryMode.DISHES) {
                    if (aggregation.dishes.isEmpty()) {
                        Text("该校区暂无同学推荐的美食，可切换地点或调整关键词后再试。", color = muted)
                    } else {
                        aggregation.dishes.forEach { dish ->
                            AggregatedDishCard(dish, container, openSource, onFollowDish)
                        }
                    }
                } else {
                    FoodListFeed(
                        works = works,
                        campusWorks = campusWorks,
                        matches = matches,
                        school = school,
                        location = currentLocation,
                        query = query,
                        selectedCategory = selectedCategory,
                        follows = follows,
                        prefs = prefs,
                        bulkMode = bulkMode,
                        bulkWorks = bulkWorks,
                        onBulkWorksChange = onBulkWorksChange,
                        onOpenBulkPreview = onOpenBulkPreview,
                        onOpenWork = onOpenWork,
                        onOpenEntry = onOpenEntry,
                        onBrowseNearby = { showLocation = true },
                        onOpenMyLists = onOpenMyLists,
                        onModeChange = onModeChange,
                        onMessage = onMessage,
                        ink = ink,
                        muted = muted,
                        line = line,
                        paper = paper,
                        dark = dark,
                    )
                }
            }
        }
    }
}

@Composable
private fun FoodListResultHeader(
    mode: DiscoveryMode,
    onModeChange: (DiscoveryMode) -> Unit,
    query: String,
    onBackHome: () -> Unit,
    ink: Color,
    muted: Color,
    paper: Color,
    line: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = paper,
            border = BorderStroke(1.dp, line),
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBackHome).testTag("home_back_to_feed"),
        ) {
            Text(
                "‹ 推荐",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = muted,
            )
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val options = if (query.isBlank()) DiscoveryMode.entries.drop(1) else DiscoveryMode.entries
            options.forEach { option ->
                val selected = mode == option
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) HomeYellow else paper,
                    border = BorderStroke(1.dp, if (selected) HomeYellow else line),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onModeChange(option) }
                        .testTag("discovery_mode_${option.name}"),
                ) {
                    Text(
                        text = if (option == DiscoveryMode.LISTS) "全部" else option.label,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (selected) HomeInk else muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyHomeState(ink: Color, muted: Color, onOpenDraft: () -> Unit, onOpenMyLists: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("还没有已发布的食单。", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ink)
        Text(
            "发布后的食单会显示在这里；你也可以先写一份自己的食单。",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onOpenDraft,
                colors = ButtonDefaults.buttonColors(containerColor = HomeYellow, contentColor = HomeInk),
                modifier = Modifier.testTag("home_start_first_list"),
            ) { Text("开始写第一份食单", fontWeight = FontWeight.Bold) }
            TextButton(onClick = onOpenMyLists) { Text("我的食单") }
        }
    }
}

@Composable
private fun FoodListLocationPicker(
    anywhereSelected: Boolean,
    school: String?,
    campus: String?,
    schoolOptions: List<String>,
    campusOptions: List<String>,
    ink: Color,
    muted: Color,
    line: Color,
    onPick: (String?, String?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("切换地点", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = ink)
        Text("选择后会记为广场默认地点，新建食单时自动填入。", style = MaterialTheme.typography.bodySmall, color = muted)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (anywhereSelected) HomeYellow else ink.copy(alpha = 0f),
            border = BorderStroke(1.dp, line),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onPick(null, null) }
                .testTag("location_anywhere"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("不限地点", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = HomeInk)
                Text("只看不限地点的食单", style = MaterialTheme.typography.labelMedium, color = HomeMuted)
            }
        }
        if (schoolOptions.isNotEmpty()) {
            Text("学校", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = muted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                schoolOptions.forEach { name ->
                    val selected = school == name
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) HomeYellow else ink.copy(alpha = 0f),
                        border = BorderStroke(1.dp, if (selected) HomeYellow else line),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onPick(name, null) }
                            .testTag("campus_school_$name"),
                    ) {
                        Text(
                            name,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            fontWeight = FontWeight.Bold,
                            color = HomeInk,
                        )
                    }
                }
            }
        }
        if (!school.isNullOrBlank() && campusOptions.isNotEmpty()) {
            Text("$school 的校区", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = muted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                campusOptions.forEach { name ->
                    val selected = campus == name
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) HomeYellow else ink.copy(alpha = 0f),
                        border = BorderStroke(1.dp, if (selected) HomeYellow else line),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onPick(school, name) }
                            .testTag("campus_campus_$name"),
                    ) {
                        Text(
                            name,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            fontWeight = FontWeight.Bold,
                            color = HomeInk,
                        )
                    }
                }
            }
        }
    }
}

private fun campusOptionsFor(school: String, works: List<CatalogWork>): List<String> =
    browseChoices(works).filterIsInstance<SavedHomeLocation.Campus>()
        .filter { it.selection.school == school }.mapNotNull { it.selection.campus }.distinct()

@Composable
private fun FoodListCategories(
    isCampus: Boolean,
    hasGroup: Boolean,
    selectedCategory: String?,
    onCategoryChange: (String?) -> Unit,
    ink: Color,
    muted: Color,
) {
    val categories = if (isCampus) listOf(
        HomeCategory("团餐", R.drawable.food_r03_thai_basil_rice, PosterPalette.categoryGroup),
        HomeCategory("外卖", R.drawable.food_w02_sandwich, PosterPalette.categoryTakeout),
        HomeCategory("食堂", R.drawable.food_g02_bowl, PosterPalette.categoryCanteen),
        HomeCategory("周边", R.drawable.food_d01_boba, PosterPalette.categoryNearby),
    ) else listOf(
        HomeCategory("到店", R.drawable.food_c04_dumpling_boiled, PosterPalette.categoryGroup),
        HomeCategory("外卖", R.drawable.food_w02_sandwich, PosterPalette.categoryTakeout),
        if (hasGroup) HomeCategory("团餐", R.drawable.food_r03_thai_basil_rice, PosterPalette.categoryCanteen)
        else HomeCategory("烘焙", R.drawable.food_b10_croissant, PosterPalette.categoryCanteen),
        HomeCategory("更多", null, PosterPalette.categoryNearby),
    )
    val largeText = LocalDensity.current.fontScale > 1.1f
    Row(
        modifier = Modifier.fillMaxWidth().then(
            if (largeText) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEach { category ->
            val selected = selectedCategory == category.label
            Row(
                modifier = Modifier
                    .then(if (largeText) Modifier.padding(horizontal = 6.dp) else Modifier.weight(1f))
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) category.tint else Color.Transparent)
                    .clickable { onCategoryChange(if (selected) null else category.label) }
                    .testTag("home_category_${category.label}"),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (category.art != null) {
                    Image(painterResource(category.art), null, Modifier.size(34.dp), contentScale = ContentScale.Fit)
                } else {
                    Icon(Icons.Default.MoreVert, contentDescription = null, tint = muted, modifier = Modifier.size(22.dp))
                }
                Text(
                    category.label, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = if (selected) HomeInk else ink, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FoodListFeed(
    works: List<CatalogWork>,
    campusWorks: List<CatalogWork>,
    matches: List<CatalogWork>,
    school: String?,
    location: SavedHomeLocation,
    query: String,
    selectedCategory: String?,
    follows: List<com.campuseats.campus.FollowedList>,
    prefs: com.campuseats.storage.UserPreferences,
    bulkMode: Boolean,
    bulkWorks: Set<String>,
    onBulkWorksChange: (Set<String>) -> Unit,
    onOpenBulkPreview: (List<CatalogWork>) -> Unit,
    onOpenEntry: (CatalogWork, String) -> Unit,
    onBrowseNearby: () -> Unit,
    onOpenWork: (CatalogWork) -> Unit,
    onOpenMyLists: () -> Unit,
    onModeChange: (DiscoveryMode) -> Unit,
    onMessage: (String) -> Unit,
    ink: Color,
    muted: Color,
    line: Color,
    paper: Color,
    dark: Boolean,
) {
    val visible = if (selectedCategory == null) matches else matches.filter { work ->
        if (selectedCategory == "更多") {
            val primary = if (campusWorks.any { "团餐" in it.discoveryTopics() }) "团餐" else "烘焙"
            return@filter work.discoveryTopics().any { it !in setOf("到店", "外卖", primary) }
        }
        selectedCategory in work.discoveryTopics() || workHomeCategories(work).any { category ->
            when (selectedCategory) {
                "团餐" -> category == "校园团餐" || category == "线上团购" || category == "团餐"
                "食堂" -> category == "食堂"
                "外卖" -> category == "常驻外卖" || category == "外卖"
                "周边" -> category == "到店" || category == "零售品牌" || category == "周边"
                else -> category == selectedCategory
            }
        }
    }

    if (bulkMode) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(
                enabled = visible.isNotEmpty(),
                onClick = { onBulkWorksChange(visible.map { it.id }.toSet()) },
                modifier = Modifier.testTag("multi_source_bulk_select_all"),
            ) { Text("全选食单") }
            OutlinedButton(
                enabled = bulkWorks.isNotEmpty(),
                onClick = { onBulkWorksChange(emptySet()) },
                modifier = Modifier.testTag("multi_source_bulk_clear"),
            ) { Text("清空") }
            Button(
                enabled = bulkWorks.isNotEmpty(),
                onClick = { onOpenBulkPreview(visible.filter { it.id in bulkWorks }) },
                modifier = Modifier.testTag("multi_source_open"),
            ) { Text("多来源预览（${bulkWorks.size} 份）") }
        }
    }

    if (query.isNotBlank() || bulkMode) {
        if (visible.isEmpty()) {
            Text(
                "没有找到匹配的食单，换个词试试，或看看其他地区。",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
            return
        }
        SectionTitle(if (bulkMode) "选择食单" else "搜索结果", ink = ink, muted = muted, action = "我的食单 >", onAction = onOpenMyLists)
        WorkGrid(
            works = visible,
            follows = follows,
            prefs = prefs,
            bulkMode = bulkMode,
            bulkWorks = bulkWorks,
            onBulkWorksChange = onBulkWorksChange,
            onOpenWork = onOpenWork,
            ink = ink,
            muted = muted,
            paper = paper,
            line = line,
            dark = dark,
        )
        return
    }

    val hero = visible.firstOrNull()
    val rest = if (hero != null) visible.drop(1) else emptyList()

    if (hero != null) {
        val followed = follows.firstOrNull { it.workId == hero.id }
        val showUpdateMarker = prefs.catalogInAppMarkersEnabled &&
            followed != null && hero.contentVersion > followed.adoptedVersion
        if (followed != null) {
            Text(if (showUpdateMarker) "有更新" else "已关注", style = MaterialTheme.typography.labelMedium, color = muted)
        }
        FoodListFeatureCover(
            work = hero,
            modifier = Modifier.testTag("campus_guide_card_${hero.id}"),
            onClick = { onOpenWork(hero) },
        )
    }

    val merchantPreviews = rememberHomeMerchantPreviews(visible, location, limit = 3)
    if (merchantPreviews.isNotEmpty()) {
        SectionTitle(
            title = if (!school.isNullOrBlank()) "同学们推荐的店" else "大家推荐的店",
            ink = ink,
            muted = muted,
            action = "查看全部 ›",
            onAction = { onModeChange(DiscoveryMode.MERCHANTS) },
            actionTag = "discovery_mode_MERCHANTS",
        )
        Column {
            merchantPreviews.forEachIndexed { index, preview ->
                if (index > 0) HorizontalDivider(color = line)
                HomeMerchantRow(preview, ink, muted) { onOpenEntry(preview.work, "shop:${preview.entryId}") }
            }
        }
    }

    if (rest.isNotEmpty()) {
        SectionTitle("更多食单", ink = ink, muted = muted)
        WorkGrid(
            works = rest,
            follows = follows,
            prefs = prefs,
            bulkMode = bulkMode,
            bulkWorks = bulkWorks,
            onBulkWorksChange = onBulkWorksChange,
            onOpenWork = onOpenWork,
            ink = ink,
            muted = muted,
            paper = paper,
            line = line,
            dark = dark,
        )
    }

    if (visible.isEmpty()) {
        Text("这里暂时没有匹配结果，换个地点或关键词试试。", style = MaterialTheme.typography.bodyMedium, color = muted)
        TextButton(onBrowseNearby) { Text("看看其他地点") }
    } else if (school == null && works.isNotEmpty()) {
        // 通用版底部留一个逛逛入口，不影响上方主推荐。
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = paper,
            border = BorderStroke(1.dp, line),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onBrowseNearby),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("逛逛附近地区", fontWeight = FontWeight.Bold, color = ink)
                    Text("看看大家最近在吃什么", style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = muted)
            }
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    ink: Color,
    muted: Color,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    actionTag: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp), fontWeight = FontWeight.ExtraBold, color = ink, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onAction)
                    .then(if (actionTag != null) Modifier.testTag(actionTag) else Modifier)
                    .padding(vertical = 10.dp, horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun HomeMerchantRow(
    preview: DerivedMerchantPreview,
    ink: Color,
    muted: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        FoodArtImage(preview.art, Modifier.size(54.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(preview.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (preview.subtitle.isNotBlank()) Text(
                preview.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (preview.price.isNotBlank()) {
            Text(
                preview.price,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                color = PosterPalette.listAction,
            )
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp), tint = muted)
    }
}

@Composable
private fun WorkGrid(
    works: List<CatalogWork>,
    follows: List<com.campuseats.campus.FollowedList>,
    prefs: com.campuseats.storage.UserPreferences,
    bulkMode: Boolean,
    bulkWorks: Set<String>,
    onBulkWorksChange: (Set<String>) -> Unit,
    onOpenWork: (CatalogWork) -> Unit,
    ink: Color,
    muted: Color,
    paper: Color,
    line: Color,
    dark: Boolean,
) {
    var index = 0
    while (index < works.size) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (column in 0..1) {
                val i = index + column
                if (i < works.size) {
                    val work = works[i]
                    val followed = follows.firstOrNull { it.workId == work.id }
                    val showUpdate = prefs.catalogInAppMarkersEnabled && followed != null && work.contentVersion > followed.adoptedVersion
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box {
                            FoodListWorkCoverCard(
                                work = work,
                                compact = true,
                                modifier = Modifier.testTag("campus_guide_card_${work.id}"),
                                onClick = {
                                    if (bulkMode) {
                                        onBulkWorksChange(if (work.id in bulkWorks) bulkWorks - work.id else bulkWorks + work.id)
                                    } else {
                                        onOpenWork(work)
                                    }
                                },
                                dark = dark,
                            )
                            if (bulkMode) {
                                Checkbox(
                                    checked = work.id in bulkWorks,
                                    onCheckedChange = null,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${work.items.size.coerceAtLeast(work.merchants.size)} 个推荐",
                                style = MaterialTheme.typography.labelSmall,
                                color = muted,
                                modifier = Modifier.weight(1f),
                            )
                            if (showUpdate || followed != null) {
                                Text(if (showUpdate) "有更新" else "已关注", style = MaterialTheme.typography.labelSmall, color = muted, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        index += 2
    }
}

/** 发现页与阅读页共用的横幅。右侧插画随可用宽度缩放，长标题可以撑高封面。 */
@Composable
internal fun FoodListFeatureCover(
    work: CatalogWork,
    modifier: Modifier = Modifier,
    scopeLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val draft = remember(work) { work.toCoverDraft() }
    val art = rememberCoverDrawables(draft, FoodListCoverTheme.STICKER_COLLAGE)
    val stores = work.items.size.coerceAtLeast(work.merchants.size)
    val summary = when {
        work.recommendations.isNotEmpty() -> "${stores + work.recommendations.size} 条推荐"
        work.items.any { it.entryKind == ENTRY_KIND_PLACE } -> "$stores 条推荐"
        else -> "$stores 家商家"
    }
    val shape = RoundedCornerShape(13.dp)
    Surface(
        modifier = modifier.fillMaxWidth().clip(shape)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .testTag("food_list_cover_card"),
        color = HomeYellow,
        contentColor = HomeInk,
        border = BorderStroke(1.dp, HomeInk.copy(alpha = 0.10f)),
        shape = shape,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = if (onClick == null) 144.dp else 174.dp)) {
            val width = maxWidth
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(14.dp)) {
                val side = size.height / 2
                for (x in 0..(size.width / side).toInt()) {
                    drawRect(HomeInk.copy(alpha = .065f), Offset(x * side, (x % 2) * side), Size(side, side))
                }
            }
            Image(
                painterResource(art.first()), null,
                Modifier.align(Alignment.CenterEnd).offset(x = (-5).dp).size(width * .39f),
                contentScale = ContentScale.Fit,
            )
            Image(
                painterResource(art[1]), null,
                Modifier.align(Alignment.BottomEnd).offset(x = width * -.21f, y = (-12).dp).size(width * .21f),
                contentScale = ContentScale.Fit,
            )
            Image(
                painterResource(art[2]), null,
                Modifier.align(Alignment.BottomEnd).offset(x = 10.dp, y = 6.dp).size(width * .23f),
                contentScale = ContentScale.Fit,
            )
            Text(
                "✦", color = HomeCream, fontSize = 22.sp,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = width * -.31f, y = 5.dp),
            )
            Column(
                Modifier.align(Alignment.CenterStart).fillMaxWidth(.60f)
                    .padding(start = 14.dp, top = 13.dp, bottom = 21.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "— Jinchi Special", fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif,
                    fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, color = HomeInk,
                )
                Text(
                    work.name.ifBlank { "未命名食单" }, fontWeight = FontWeight.Black, color = HomeInk,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        lineBreak = androidx.compose.ui.text.style.LineBreak.Heading,
                    ),
                    fontSize = (width.value * .088f).coerceIn(24f, 34f).sp,
                    lineHeight = (width.value * .112f).coerceIn(31f, 42f).sp,
                    maxLines = if (onClick == null) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    scopeLabel?.takeIf { it.isNotBlank() } ?: "${work.author.ifBlank { "同学" }}   ·   $summary",
                    fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = HomeInk,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineBreak = androidx.compose.ui.text.style.LineBreak.Heading,
                    ),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (onClick != null) {
                    Text(
                        "查看食单 →", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = HomeInk,
                        modifier = Modifier.padding(top = 3.dp)
                            .background(HomePaper, RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FoodListWorkCoverCard(
    work: CatalogWork,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showTicket: Boolean = false,
    onClick: (() -> Unit)? = null,
    dark: Boolean = false,
) {
    val draft = remember(work) { work.toCoverDraft() }
    val categories = remember(draft) { FoodListAutoMetadata.buildCategories(draft) }
    val themeCode = remember(draft, compact, showTicket) {
        if (showTicket && !compact) {
            FoodListCoverTheme.STICKER_COLLAGE
        } else {
            val resolved = resolveCoverThemeCode(draft)
            if (compact && resolved == FoodListCoverTheme.JUBAO_THEME) FoodListCoverTheme.WRAPPING_PAPER else resolved
        }
    }
    val drawables = rememberCoverDrawables(draft, themeCode)
    val countLabel = "${work.items.size.coerceAtLeast(work.merchants.size)} 家店"
    FoodListCoverCard(
        title = work.name.ifBlank { "未命名食单" },
        authorLabel = work.author.ifBlank { "同学" },
        itemCountLabel = countLabel,
        themeCode = themeCode,
        drawables = drawables,
        categories = if (compact) emptyList() else categories,
        modifier = modifier,
        onClick = onClick,
        compact = compact,
        showTicket = showTicket,
        showTagline = !compact,
    )
}

internal data class DerivedMerchantPreview(
    val work: CatalogWork,
    val entryId: String,
    val name: String,
    val subtitle: String,
    val price: String,
    val art: FoodArtInput,
)

// Catalog IDs are scoped to a public work and must never pick a private merchant's image.
internal fun CatalogEntry.previewArt(): FoodArtInput {
    val dish = recommendedDish?.name.orEmpty().trim()
    return FoodArtInput(item = dish, dish = dish, merchant = name, aliases = aliases, merchantView = dish.isBlank())
}

internal fun CatalogEntry.previewFields(rules: List<String>, includePrice: Boolean): List<String> {
    val dish = recommendedDish
    val places = listOfNotNull(canteen, floor, stall, dish?.location)
        .map(String::trim).filter(String::isNotBlank).distinct()
    val cutoff = rules.firstOrNull { "截单" in it }?.substringBefore("截单")?.let { rule ->
        if ("→" in rule) rule.substringBefore(' ') + " " + rule.substringAfterLast("→").trim()
        else rule.trim()
    }
    return (listOfNotNull(dish?.name, dish?.price?.takeIf { includePrice }, cutoff?.let { "$it 截单" }) +
        places.filterNot { part -> places.any { it != part && it.contains(part) } } +
        rules.filter { it.startsWith("取餐 · ") }.map { it.removePrefix("取餐 · ") })
        .map(String::trim).filter(String::isNotBlank).distinct()
}

internal fun CatalogEntry.previewSubtitle(rules: List<String>): String =
    previewFields(rules, includePrice = false).joinToString(" · ").ifBlank {
        listOfNotNull(recommendedDish?.reason, publicIntro, ruleNote)
            .firstOrNull { it.isNotBlank() }.orEmpty().trim()
    }

@Composable
private fun rememberHomeMerchantPreviews(
    works: List<CatalogWork>,
    location: SavedHomeLocation,
    limit: Int,
): List<DerivedMerchantPreview> = remember(works, location, limit) {
    val seen = mutableSetOf<String>()
    buildList {
        for (work in works) {
            for (entry in work.items) {
                if (size >= limit) return@buildList
                val name = entry.name.trim()
                if (name.isEmpty() || !seen.add(name)) continue
                add(DerivedMerchantPreview(
                    work = work,
                    entryId = entry.id,
                    name = name,
                    subtitle = entry.previewSubtitle(entry.readingRules(location)),
                    price = entry.recommendedDish?.price?.trim().orEmpty(),
                    art = entry.previewArt(),
                ))
            }
        }
    }
}

private fun workHomeCategories(work: CatalogWork): List<String> {
    return FoodListAutoMetadata.buildCategories(work.toCoverDraft())
}

internal fun CatalogWork.toCoverDraft(): CampusListDraft {
    val merchantEntries = items.filter { it.entryKind != com.campuseats.storage.backup.ENTRY_KIND_PLACE }
    val merchants = merchantEntries.associate { entry ->
        entry.id to RulePackMerchant(
            name = entry.name,
            supplyMode = entry.supplyMode.orEmpty(),
            aliases = entry.aliases,
            canteen = entry.canteen,
            floor = entry.floor,
            stall = entry.stall,
            location = entry.ruleNote,
            ruleNote = entry.ruleNote,
            publicIntro = entry.publicIntro,
            entryKind = entry.entryKind,
            placeId = entry.placeId,
            placeKind = entry.placeKind,
            recommendedDish = entry.recommendedDish?.let { dish ->
                RecommendedDish(
                    name = dish.name,
                    price = dish.price,
                    location = dish.location,
                    reason = dish.reason,
                    image = dish.image,
                )
            },
        )
    }
    return CampusListDraft(
        id = id,
        name = name,
        author = author,
        note = note,
        merchants = merchants,
        recommendations = recommendations.map { rec ->
            BackupRecommendation(
                id = rec.id,
                kind = rec.kind,
                name = rec.name,
                merchantName = rec.merchantName,
                placeName = rec.placeName,
                priceText = rec.priceText,
                reason = rec.reason,
                coverIllustration = rec.coverIllustration,
            )
        },
        cover = ListCover(
            kind = ListCover.KIND_ILLUSTRATION,
            illustration = FoodListCoverTheme.STICKER_COLLAGE,
        ),
    )
}