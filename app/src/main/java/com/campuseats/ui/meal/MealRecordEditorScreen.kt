package com.campuseats.ui.meal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MealCaptureService
import com.campuseats.capture.MealPhotoPort
import com.campuseats.capture.ParsedBillOrder
import com.campuseats.core.Money
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.parser.L2Draft
import com.campuseats.storage.MealInsights
import com.campuseats.storage.MealLine
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.capture.MealCaptureScreen
import com.campuseats.ui.capture.MealCaptureUiState
import com.campuseats.ui.capture.MealL2AssistUi
import com.campuseats.ui.components.MerchantSelectorField
import com.campuseats.ui.components.MealPhotoPreviewDialog
import com.campuseats.ui.components.MealPhotoThumbnail
import com.campuseats.ui.components.StatusPill
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val MEAL_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MealRecordEditorScreen(
    merchant: MerchantProfile? = null,
    existing: MealRecord?,
    onUndoConsumption: ((Set<String>) -> Unit)? = null,
    nowEpochMillis: Long,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onSave: (MealRecordDraft) -> Unit,
    onDelete: ((String) -> Unit)? = null,
    photoPort: MealPhotoPort? = null,
    prefill: MealRecordDraft? = null,
    suggestions: List<String> = emptyList(),
    availableMerchants: List<MerchantProfile> = emptyList(),
    menuItems: List<MenuItem> = emptyList(),
    merchantNames: Map<String, String> = emptyMap(),
    // 识图入口：与首页快捷区共用同一套 MealCaptureService 与 MealCaptureScreen，不复制解析逻辑。
    mealCaptureService: MealCaptureService? = null,
    visionDecision: VisionDecision? = null,
    initialCaptureUri: String? = null,
    onOpenByokSettings: () -> Unit = {},
    onDismissVisionEntry: (() -> Unit)? = null,
    mealL2State: MealL2AssistUi = MealL2AssistUi.Idle,
    onRequestMealL2: (String) -> Unit = {},
    onApplyMealL2Draft: (L2Draft) -> Unit = {},
    onDismissMealL2: () -> Unit = {},
    onCreateMealMerchant: (suspend (ParsedBillOrder, String) -> String?)? = null,
    onQuickCreateMealMerchant: (suspend (String, SupplyMode) -> String?)? = null,
) {
    val baseKey = existing?.id ?: prefill?.id ?: "new"
    // 已绑定商家 id；null 表示未归属餐，商家线索只保留文本快照（#208）。
    var boundMerchantId by remember(baseKey) {
        mutableStateOf<String?>(existing?.merchantId ?: prefill?.merchantId ?: merchant?.merchant?.id)
    }
    var snapshotText by remember(baseKey) {
        mutableStateOf(existing?.merchantNameSnapshot ?: prefill?.merchantNameSnapshot.orEmpty())
    }
    val selectedProfile = availableMerchants.firstOrNull { it.merchant.id == boundMerchantId }
        ?: merchant?.takeIf { it.merchant.id == boundMerchantId }
    val baseEatenAt = existing?.eatenAtEpochMillis ?: prefill?.eatenAtEpochMillis
    val baseSlot = existing?.mealSlot ?: prefill?.mealSlot
    val baseItems = existing?.itemNames ?: prefill?.itemNames
    val baseLines = existing?.let { record ->
        if (record.items.isNotEmpty()) record.items
        else MealItemChips.parseLegacy(record.itemNames).map(MealLine::fromLegacyName)
    } ?: prefill?.let { draft ->
        if (draft.items.isNotEmpty()) draft.items
        else MealItemChips.parseLegacy(draft.itemNames).map(MealLine::fromLegacyName)
    }.orEmpty()
    val basePrice = existing?.paidPriceCents ?: prefill?.paidPriceCents
    val baseCoupon = existing?.couponNote ?: prefill?.couponNote
    val baseReview = existing?.reviewNote ?: prefill?.reviewNote
    val baseSentiment = existing?.sentiment ?: prefill?.sentiment
    val baseChannelId = existing?.channelEntryId ?: prefill?.channelEntryId
    val baseStall = existing?.stall ?: prefill?.stall
    val basePlaceId = existing?.placeId ?: prefill?.placeId
    // 档口仅隶属于食堂：已绑定商家必须是食堂（到店形态 + 食堂子类型或旧版食堂字段），
    // 未绑定商家时仅在已挂靠场所的情况下展示。隐藏时仍保留 stallText 状态，保存不丢历史值。
    val boundMerchant = selectedProfile?.merchant
    val showStallField = if (boundMerchantId == null) {
        basePlaceId != null
    } else {
        boundMerchant != null &&
            boundMerchant.supplyMode == SupplyMode.ON_SITE &&
            (boundMerchant.venueKind == OnSiteKind.CANTEEN || !boundMerchant.canteen.isNullOrBlank())
    }
    val basePhotos = existing?.photoPaths ?: prefill?.photoPaths.orEmpty()
    val baseExclude = existing?.excludeFromTasteProfile ?: prefill?.excludeFromTasteProfile ?: false
    // 从截屏带入的源截图：仅在编辑器内暂存 URI，保存时按需压缩，取消则不产生本地文件。
    val sourcePhotoUri = existing?.let { null } ?: prefill?.sourcePhotoUri
    // 编辑器内识图入口选中的截图：回填当前草稿，保存时按需压缩为回看图。
    var capturedSourceUri by remember(baseKey) { mutableStateOf<String?>(null) }
    var keepSourcePhoto by remember(baseKey) { mutableStateOf(sourcePhotoUri != null) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var pendingDeleteIndex by remember { mutableStateOf<Int?>(null) }

    val prefillHour = Instant.ofEpochMilli(baseEatenAt ?: nowEpochMillis).atZone(zoneId).hour
    var eatenAt: Long? by remember(baseKey) { mutableStateOf(baseEatenAt ?: nowEpochMillis) }
    var mealSlot by remember(baseKey) {
        mutableStateOf(baseSlot ?: MealSlot.slotForHour(prefillHour))
    }
    // 餐段一旦手动选择就不再随时间自动覆盖；已有记录自带餐段时视为已手动选定。
    var slotManual by remember(baseKey) { mutableStateOf(baseSlot != null) }
    var showDateTimePicker by remember { mutableStateOf(false) }
    var gifted by remember(baseKey) { mutableStateOf(existing?.gifted ?: prefill?.gifted ?: false) }
    var priceText by remember(baseKey) { mutableStateOf(basePrice?.let { Money.formatYuanPlain(it) } ?: "") }
    val lines = remember(baseKey) {
        mutableStateListOf<MealLine>().apply {
            addAll(
                if (baseLines.isNotEmpty()) baseLines
                else MealItemChips.parseLegacy(baseItems.orEmpty()).map(MealLine::fromLegacyName),
            )
        }
    }
    var draftText by remember(baseKey) { mutableStateOf("") }
    var editingLineIndex by remember(baseKey) { mutableStateOf<Int?>(null) }

    fun addLine(name: String) {
        if (lines.none { it.name == name }) {
            lines.add(MealLine(name = name))
        }
    }

    fun commitDraft() {
        MealItemChips.parseEntry(draftText).forEach { name -> addLine(name) }
        draftText = ""
    }
    var stallText by remember(baseKey) { mutableStateOf(baseStall.orEmpty()) }
    var couponText by remember(baseKey) { mutableStateOf(baseCoupon.orEmpty()) }
    var reviewText by remember(baseKey) { mutableStateOf(baseReview.orEmpty()) }
    var sentiment by remember(baseKey) { mutableStateOf(baseSentiment) }
    var channelId by remember(baseKey) { mutableStateOf<String?>(baseChannelId) }
    val photoPaths = remember(baseKey) { mutableStateListOf<String>().apply { addAll(basePhotos) } }
    var photoHint by remember { mutableStateOf<String?>(null) }
    var priceError by remember { mutableStateOf<String?>(null) }
    var moreExpanded by remember { mutableStateOf(false) }
    var showVisionGuide by remember { mutableStateOf(false) }
    var excludeFromTasteProfile by remember(baseKey) { mutableStateOf(baseExclude) }

    fun applyTimed(millis: Long) {
        eatenAt = millis
        if (!slotManual) {
            val hour = Instant.ofEpochMilli(millis).atZone(zoneId).hour
            mealSlot = MealSlot.slotForHour(hour)
        }
    }

    fun pickSlot(slot: MealSlot?) {
        slotManual = true
        mealSlot = slot
    }

    val scope = rememberCoroutineScope()
    val pendingImages = remember(baseKey) { mutableStateListOf<String>() }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && photoPort != null) {
            if (existing == null) {
                if (pendingImages.size + photoPaths.size < MealInsights.MAX_PHOTOS) {
                    pendingImages.add(uri.toString())
                }
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val saved = photoPort.importCompressed(uri.toString())
                if (saved == null) {
                    photoHint = "这张图读取失败，换一张试试"
                } else if (photoPaths.size >= MealInsights.MAX_PHOTOS) {
                    photoHint = "最多保留 ${MealInsights.MAX_PHOTOS} 张回看图"
                } else {
                    photoPaths.add(saved)
                    photoHint = null
                }
            }
        }
    }

    // 识图覆盖层：选中截图后复用既有 MealCaptureScreen 流程；识别结果回填当前草稿，取消不改动草稿。
    var captureUri by remember(baseKey) { mutableStateOf(initialCaptureUri) }
    var captureRetryToken by remember(baseKey) { mutableStateOf(0) }
    val captureState by produceState<MealCaptureUiState>(
        initialValue = MealCaptureUiState.Loading,
        captureUri,
        captureRetryToken,
    ) {
        val service = mealCaptureService ?: return@produceState
        val uri = captureUri
        if (uri.isNullOrBlank()) {
            value = MealCaptureUiState.Loading
            return@produceState
        }
        value = MealCaptureUiState.Loading
        value = runCatching { service.analyze(uri) }.fold(
            onSuccess = { result ->
                result.fold(
                    onSuccess = { MealCaptureUiState.Ready(it) },
                    onFailure = { it.toCaptureUiState() },
                )
            },
            onFailure = { it.toCaptureUiState() },
        )
    }

    val capturePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) captureUri = uri.toString()
    }

    // 识别结果并入当前草稿：人工已填的价格 / 用券备注 / 短评保留，识别品名并入已有标签，不覆盖人工输入。
    fun applyCapturedOrder(order: ParsedBillOrder, merchantId: String, sourcePhotoUri: String?) {
        boundMerchantId = merchantId
        if (order.merchantName.isNotBlank()) snapshotText = order.merchantName
        if (priceText.isBlank() && order.paidPriceCents != null) {
            priceText = Money.formatYuanPlain(order.paidPriceCents)
        }
        if (couponText.isBlank()) {
            order.couponNote?.let { couponText = it }
        }
        order.itemNames.forEach { name -> addLine(name) }
        if (!sourcePhotoUri.isNullOrBlank()) {
            capturedSourceUri = sourcePhotoUri
            keepSourcePhoto = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (showVisionGuide) {
        val reason = (visionDecision as? VisionDecision.EntryDisabled)?.reason
            ?: com.campuseats.core.VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenByokSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }

    var ratingExpanded by remember(baseKey) {
        mutableStateOf(existing != null || baseSentiment != null || !baseReview.isNullOrBlank())
    }
    var importing by remember(baseKey) { mutableStateOf(false) }
    fun saveMeal() {
        if (importing) return
        commitDraft()
        val cents = if (priceText.isBlank()) null else Money.parseYuanToCents(priceText)
        if (priceText.isNotBlank() && cents == null) {
            priceError = "请填写数字金额，如 12.5"
            return
        }
        val basePhotos = photoPaths.toList()
        val effectiveSource = capturedSourceUri ?: sourcePhotoUri
        val pendingSource = if (keepSourcePhoto && effectiveSource != null) effectiveSource else null
        fun submit(photos: List<String>) {
            onSave(
                MealRecordDraft(
                    id = existing?.id,
                    merchantId = boundMerchantId,
                    merchantNameSnapshot = snapshotText.trim().takeIf { it.isNotEmpty() },
                    placeId = basePlaceId,
                    stall = stallText.trim().takeIf { it.isNotEmpty() },
                    channelEntryId = channelId,
                    eatenAtEpochMillis = eatenAt,
                    mealSlot = mealSlot,
                    itemNames = lines.map { it.name }.distinct(),
                    items = lines.toList(),
                    gifted = gifted,
                    paidPriceCents = cents,
                    couponNote = couponText,
                    sentiment = sentiment,
                    reviewNote = reviewText,
                    photoPaths = photos,
                    excludeFromTasteProfile = excludeFromTasteProfile,
                )
            )
        }
        val selected = pendingImages.toList()
        if (photoPort != null && (pendingSource != null || selected.isNotEmpty())) {
            importing = true
            scope.launch {
                try {
                    val photos = basePhotos.toMutableList()
                    for (uri in selected) {
                        val path = photoPort.importCompressed(uri)
                        if (path == null) {
                            photoHint = "照片读取失败，请移除后重试"
                            return@launch
                        }
                        photos.add(path)
                        photoPaths.add(path)
                        pendingImages.remove(uri)
                    }
                    if (pendingSource != null && photos.size < MealInsights.MAX_PHOTOS) {
                        photoPort.importCompressed(pendingSource)?.let { photos.add(0, it) }
                    }
                    submit(photos)
                } finally {
                    importing = false
                }
            }
        } else {
            submit(basePhotos)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    if (existing == null) {
                        TextButton(
                            onClick = ::saveMeal,
                            enabled = !importing,
                            modifier = Modifier.testTag("meal_quick_save"),
                        ) { Text("保存") }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("meal_record_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = if (existing != null) "编辑用餐记录" else "记一餐",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = draftText,
                onValueChange = { newValue ->
                    if (newValue.any { it == ',' || it == '，' || it == '、' || it == '\n' }) {
                        MealItemChips.parseEntry(newValue).forEach { name -> addLine(name) }
                        draftText = ""
                    } else {
                        draftText = newValue
                    }
                },
                label = { Text("吃了什么") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commitDraft() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meal_items_input"),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lines.forEachIndexed { index, line ->
                    AssistChip(
                        onClick = {
                            val removed = lines.removeAt(index)
                            draftText = removed.name
                        },
                        label = { Text(line.name) },
                        trailingIcon = {
                            IconButton(
                                onClick = { lines.removeAt(index) },
                                modifier = Modifier.testTag("meal_item_chip_delete_$index"),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "删除品名",
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        },
                        modifier = Modifier.testTag("meal_item_chip_$index"),
                    )
                }
            }

            Text(
                text = "用餐时间",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = eatenAt?.let {
                    Instant.ofEpochMilli(it).atZone(zoneId).format(MEAL_TIME_FORMATTER)
                } ?: "未记时间",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { applyTimed(nowEpochMillis) },
                    modifier = Modifier.testTag("meal_time_now"),
                ) { Text("刚刚") }
                TextButton(
                    onClick = { showDateTimePicker = true },
                    modifier = Modifier.testTag("meal_time_pick"),
                ) { Text("选择日期时间") }
                FilterChip(
                    selected = eatenAt == null,
                    onClick = { eatenAt = null },
                    label = { Text("不记时间") },
                    modifier = Modifier.testTag("meal_time_none"),
                )
            }

            if (mealCaptureService != null && visionDecision !is VisionDecision.EntryHidden) {
                val entryDisabled = visionDecision is VisionDecision.EntryDisabled
                Column(Modifier.testTag("meal_capture_card")) {
                    OutlinedButton(
                        onClick = {
                            if (entryDisabled || visionDecision == null) showVisionGuide = true
                            else capturePicker.launch("image/*")
                        },
                        enabled = true,
                        modifier = Modifier.fillMaxWidth().testTag("meal_capture_entry"),
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (entryDisabled) "识图暂不可用" else "选截屏 / 拍小票识别")
                    }
                    when (visionDecision) {
                        is VisionDecision.EntryDisabled -> {
                            Text(
                                text = visionDecision.reason.disabledMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = { showVisionGuide = true },
                                modifier = Modifier.testTag("meal_capture_open_settings"),
                            ) { Text("去 AI 设置配置") }
                        }
                        null, VisionDecision.EntryHidden, is VisionDecision.DirectUpload -> Unit
                    }
                }
            }
            val frequent = if (suggestions.isEmpty() && merchant == null && existing == null) {
                frequentMealNames(boundMerchantId, nowEpochMillis)
            } else suggestions
            val availableSuggestions = MealItemChips.suggestions(frequent, lines.map { it.name })
            if (availableSuggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableSuggestions.forEachIndexed { index, name ->
                        TextButton(
                            onClick = { addLine(name) },
                            modifier = Modifier.testTag("meal_item_suggestion_$index"),
                        ) { Text(name) }
                    }
                }
            }
            Text(
                text = "餐段（可留空）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mealSlot == null,
                    onClick = { pickSlot(null) },
                    label = { Text("留空") },
                    modifier = Modifier.testTag("meal_slot_NONE"),
                )
                MealSlot.entries.forEach { slot ->
                    FilterChip(
                        selected = mealSlot == slot,
                        onClick = { pickSlot(slot) },
                        label = { Text(slot.displayName) },
                        modifier = Modifier.testTag("meal_slot_${slot.name}"),
                    )
                }
            }
            if (existing == null && lines.any { it.consumeId != null }) {
                Text("已扣减库存。移除不计入这餐的项目，保存时不会再次扣减。")
            }
            val linked = existing?.items.orEmpty().mapNotNull { it.consumeId }.toSet()
            if (linked.isNotEmpty() && onUndoConsumption != null) {
                TextButton(onClick = { onUndoConsumption(linked) }) { Text("撤销库存扣减，保留用餐记录") }
            }
            if (lines.isNotEmpty()) {
                Text(
                    text = "单品明细",
                    style = MaterialTheme.typography.labelMedium,
                )
                lines.forEachIndexed { index, line ->
                    Box(Modifier.fillMaxWidth().testTag("meal_line_card_$index")) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(line.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = mealLineSummary(line),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = { editingLineIndex = index },
                                modifier = Modifier.testTag("meal_line_edit_$index"),
                            ) {
                                Text("明细")
                            }
                        }
                    }
                }
            }

            var merchantExpanded by remember(baseKey) { mutableStateOf(existing != null) }
            val merchantLabel = selectedProfile?.merchant?.name ?: snapshotText
            TextButton(
                onClick = { merchantExpanded = !merchantExpanded },
                modifier = Modifier.testTag("meal_merchant_toggle"),
            ) {
                Text(listOf("商家", merchantLabel, if (merchantExpanded) "收起" else "展开")
                    .filter { it.isNotBlank() }.joinToString(" · "))
            }
            if (merchantExpanded) {
                MerchantSelectorField(
                    merchants = availableMerchants,
                    selectedMerchantId = boundMerchantId,
                    label = "商家（可暂不绑定）",
                    onSelect = { boundMerchantId = it; channelId = null },
                    tagPrefix = "meal_merchant",
                )
                if (boundMerchantId == null) {
                    OutlinedTextField(
                        value = snapshotText,
                        onValueChange = { snapshotText = it },
                        label = { Text("商家名（可选，先随手记一下，之后可补绑）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("meal_merchant_snapshot"),
                    )
                    Text(
                        "暂不绑定商家时只记名称快照：不创建商家、不参与商家匹配。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedButton(
                        onClick = { boundMerchantId = null; channelId = null },
                        modifier = Modifier.testTag("meal_merchant_unbind"),
                    ) { Text("暂不绑定商家") }
                }
                if (showStallField) {
                    OutlinedTextField(
                        value = stallText,
                        onValueChange = { stallText = it },
                        label = { Text("档口（选填，如 泰岛蛋）") },
                        placeholder = { Text("只记食堂时可留空") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("meal_stall_input"),
                    )
                }
                val boundChannels = selectedProfile?.channels.orEmpty()
                if (boundChannels.isNotEmpty()) {
                    Text("渠道入口（可选）", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = channelId == null,
                            onClick = { channelId = null },
                            label = { Text("不指定") },
                        )
                        boundChannels.forEachIndexed { index, entry ->
                            FilterChip(
                                selected = channelId == entry.id,
                                onClick = { channelId = if (channelId == entry.id) null else entry.id },
                                label = { Text("${entry.platform.displayName}·${entry.label}") },
                                modifier = Modifier.testTag("meal_channel_$index"),
                            )
                        }
                    }
                }
            }
            androidx.compose.material3.FilterChip(
                selected = gifted,
                onClick = { gifted = !gifted },
                label = { Text("送给别人") },
            )
            OutlinedTextField(
                value = priceText,
                onValueChange = {
                    priceText = it
                    priceError = null
                },
                label = { Text("参考实付价（元，可留空）") },
                singleLine = true,
                isError = priceError != null,
                supportingText = { priceError?.let { Text(it) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meal_price_input"),
            )

            OutlinedTextField(
                value = couponText,
                onValueChange = { couponText = it },
                label = { Text("用券备注（如 神券¥5 / 满减¥3）") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meal_coupon_input"),
            )

            TextButton(
                onClick = { ratingExpanded = !ratingExpanded },
                modifier = Modifier.testTag("meal_rating_toggle"),
            ) { Text(if (ratingExpanded) "评价 · 收起" else "评价 · 展开") }
            if (ratingExpanded) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sentiment == null,
                        onClick = { sentiment = null },
                        label = { Text("未评") },
                        modifier = Modifier.testTag("meal_sentiment_NONE"),
                    )
                    MealSentiment.entries.forEach { item ->
                        FilterChip(
                            selected = sentiment == item,
                            onClick = { sentiment = if (sentiment == item) null else item },
                            label = { Text(item.displayName) },
                            modifier = Modifier.testTag("meal_sentiment_${item.name}"),
                        )
                    }
                }

                OutlinedTextField(
                    value = reviewText,
                    onValueChange = { reviewText = it },
                    label = { Text("整餐短评（只属于这一餐，不计入任何单品评价；可留空）") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meal_review_input"),
                )
            }
            if (existing != null && photoPaths.isEmpty()) {
                MealArtwork(boundMerchantId, lines.map { it.name })
            }
            if (photoPort != null || photoPaths.isNotEmpty() || sourcePhotoUri != null || capturedSourceUri != null) {
                Text(
                    text = "回看图（${photoPaths.size + pendingImages.size}/${MealInsights.MAX_PHOTOS}，仅存本机）",
                    style = MaterialTheme.typography.labelMedium,
                )
                if (sourcePhotoUri != null || capturedSourceUri != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = keepSourcePhoto,
                            onCheckedChange = { keepSourcePhoto = it },
                            modifier = Modifier.testTag("meal_keep_source_photo"),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "把这张截图保留为回看图",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    photoPaths.forEachIndexed { index, path ->
                        Box {
                            MealPhotoThumbnail(
                                path = path,
                                index = index,
                                tagPrefix = "meal_photo",
                                onClick = { previewIndex = index },
                                fallback = { MealArtwork(boundMerchantId, lines.map { it.name }) },
                            )
                            IconButton(
                                onClick = { pendingDeleteIndex = index },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(20.dp)
                                    .testTag("meal_photo_delete_$index"),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "移除第 ${index + 1} 张图",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                    if (photoPort != null && photoPaths.size + pendingImages.size < MealInsights.MAX_PHOTOS) {
                        OutlinedButton(
                            onClick = { pickImage.launch("image/*") },
                            modifier = Modifier.testTag("meal_add_photo_button"),
                        ) {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加照片")
                        }
                    }
                }
                pendingImages.forEachIndexed { index, _ ->
                    TextButton(onClick = { pendingImages.removeAt(index) }) {
                        Text("移除待保存照片 ${index + 1}")
                    }
                }
                photoHint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            Spacer(Modifier.height(4.dp))

            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { moreExpanded = !moreExpanded }
                            .testTag("meal_more_options_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "更多选项",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (moreExpanded) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                            contentDescription = if (moreExpanded) "收起更多选项" else "展开更多选项",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (moreExpanded) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "不计入饮食偏好",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "勾选后这条记录不会用于提炼长期饮食偏好。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = excludeFromTasteProfile,
                                onCheckedChange = { excludeFromTasteProfile = it },
                                modifier = Modifier.testTag("meal_exclude_taste_switch"),
                            )
                        }
                    }
                }
            }

            Button(
                onClick = ::saveMeal,
                enabled = !importing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_meal_button"),
            ) {
                Text(if (existing == null) "保存用餐记录" else "保存修改")
            }

            if (existing != null && onDelete != null) {
                OutlinedButton(
                    onClick = { onDelete(existing.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("delete_meal_button"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("删除这条记录")
                }
            }

            Spacer(Modifier.height(48.dp))
        }
    }

    editingLineIndex?.let { index ->
        val line = lines.getOrNull(index)
        if (line != null) {
            val choices = if (boundMerchantId == null) {
                menuItems
            } else {
                menuItems.filter { it.merchantId == boundMerchantId }
            }
            MealLineEditDialog(
                initial = line,
                choices = choices,
                merchantNames = merchantNames,
                onDismiss = { editingLineIndex = null },
                onSave = { updated ->
                    if (index in lines.indices) lines[index] = updated
                    if (updated.sentiment != null || !updated.reviewNote.isNullOrBlank()) ratingExpanded = true
                    editingLineIndex = null
                },
            )
        }
    }

    if (captureUri != null) {
        MealCaptureScreen(
            state = captureState,
            merchants = availableMerchants,
            l2State = mealL2State,
            onBack = { captureUri = null },
            onRetry = { captureRetryToken += 1 },
            onRequestL2 = {
                onRequestMealL2((captureState as? MealCaptureUiState.Ready)?.result?.rawText.orEmpty())
            },
            onApplyL2Draft = onApplyMealL2Draft,
            onOpenByokSettings = onOpenByokSettings,
            onDismissL2 = onDismissMealL2,
            onUseOrder = { order, merchantId, _ ->
                applyCapturedOrder(order, merchantId, sourcePhotoUri = captureUri)
                captureUri = null
            },
            onCreateMerchant = { order, name, _ ->
                scope.launch {
                    val newId = onCreateMealMerchant?.invoke(order, name) ?: return@launch
                    applyCapturedOrder(order, newId, sourcePhotoUri = captureUri)
                    captureUri = null
                }
            },
            onQuickCreateMerchant = onQuickCreateMealMerchant,
        )
    }

    if (showDateTimePicker) {
        val initial = eatenAt ?: nowEpochMillis
        val initialZoned = Instant.ofEpochMilli(initial).atZone(zoneId)
        val initialDateMillis = initialZoned.toLocalDate()
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
        val timeState = rememberTimePickerState(
            initialHour = initialZoned.hour,
            initialMinute = initialZoned.minute,
            is24Hour = true,
        )
        var step by remember { mutableStateOf(MealPickerStep.DATE) }
        AlertDialog(
            onDismissRequest = { showDateTimePicker = false },
            title = {
                Text(if (step == MealPickerStep.DATE) "选择用餐日期" else "选择用餐时间")
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (step == MealPickerStep.DATE) {
                        DatePicker(
                            state = dateState,
                            modifier = Modifier.testTag("meal_date_picker"),
                        )
                    } else {
                        TimePicker(
                            state = timeState,
                            modifier = Modifier.testTag("meal_time_picker"),
                        )
                    }
                }
            },
            confirmButton = {
                when (step) {
                    MealPickerStep.DATE -> TextButton(
                        onClick = { step = MealPickerStep.TIME },
                        modifier = Modifier.testTag("meal_date_next"),
                    ) { Text("下一步") }
                    MealPickerStep.TIME -> TextButton(
                        onClick = {
                            val dateMillis = dateState.selectedDateMillis ?: initialDateMillis
                            val date = MealLocalDateTime.dateFromPicker(dateMillis)
                            applyTimed(
                                MealLocalDateTime.combine(date, timeState.hour, timeState.minute, zoneId),
                            )
                            showDateTimePicker = false
                        },
                        modifier = Modifier.testTag("meal_time_confirm"),
                    ) { Text("确定") }
                }
            },
            dismissButton = {
                when (step) {
                    MealPickerStep.DATE -> TextButton(onClick = { showDateTimePicker = false }) { Text("取消") }
                    MealPickerStep.TIME -> TextButton(
                        onClick = { step = MealPickerStep.DATE },
                        modifier = Modifier.testTag("meal_time_back"),
                    ) { Text("上一步") }
                }
            },
        )
    }

    previewIndex?.let { idx ->
        MealPhotoPreviewDialog(
            paths = photoPaths.toList(),
            initialIndex = idx,
            onDismiss = { previewIndex = null },
        )
    }
    }

    pendingDeleteIndex?.let { idx ->
        AlertDialog(
            onDismissRequest = { pendingDeleteIndex = null },
            title = { Text("删除这张回看图？") },
            text = { Text("删除后这张图不再随记录保留；其它记录引用的图片不会被移除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        photoPaths.removeAt(idx)
                        pendingDeleteIndex = null
                    },
                    modifier = Modifier.testTag("meal_photo_delete_confirm"),
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteIndex = null },
                    modifier = Modifier.testTag("meal_photo_delete_cancel"),
                ) { Text("取消") }
            },
            modifier = Modifier.testTag("meal_photo_delete_dialog"),
        )
    }
}

private enum class MealPickerStep { DATE, TIME }

internal fun mealLineSummary(line: MealLine): String {
    val extras = buildList {
        if (!line.variantName.isNullOrBlank()) add(line.variantName)
        if (line.quantity > 1) add("×${line.quantity}")
        if (line.paidPriceCents != null) add(line.paidPriceText) else add("实付未知")
        line.sentiment?.let { add(it.displayName) }
        if (!line.reviewNote.isNullOrBlank()) add("已写单品短评")
    }
    return if (extras.isEmpty()) "点「明细」可关联单品、补价格或写单品短评"
    else extras.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealLineEditDialog(
    initial: MealLine,
    choices: List<MenuItem>,
    merchantNames: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (MealLine) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var linkedMenuItemId by remember(initial) { mutableStateOf(initial.menuItemId) }
    var linkedMerchantId by remember(initial) { mutableStateOf(initial.merchantId) }
    var linkedMerchantName by remember(initial) { mutableStateOf(initial.merchantNameSnapshot) }
    var variantName by remember(initial) { mutableStateOf(initial.variantName.orEmpty()) }
    var quantityText by remember(initial) { mutableStateOf(initial.quantity.toString()) }
    var priceText by remember(initial) { mutableStateOf(initial.paidPriceCents?.let { Money.formatYuanPlain(it) }.orEmpty()) }
    var lineSentiment by remember(initial) { mutableStateOf(initial.sentiment) }
    var lineReview by remember(initial) { mutableStateOf(initial.reviewNote.orEmpty()) }
    var menuQuery by remember(initial) { mutableStateOf("") }
    var errorText by remember(initial) { mutableStateOf<String?>(null) }

    val filteredChoices = choices.filter { item ->
        val query = menuQuery.trim()
        query.isEmpty() || item.name.contains(query, ignoreCase = true) ||
            item.aliases.any { it.contains(query, ignoreCase = true) }
    }
    val linkedItemName = choices.firstOrNull { it.id == linkedMenuItemId }?.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("单品明细") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("菜名 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_name_input"),
                )
                if (choices.isNotEmpty()) {
                    Text("关联已有单品（选填）", style = MaterialTheme.typography.labelMedium)
                    if (linkedMenuItemId != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "已关联：${linkedItemName ?: name}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    linkedMenuItemId = null
                                    linkedMerchantId = null
                                    linkedMerchantName = null
                                },
                                modifier = Modifier.testTag("meal_line_unlink_menu_item"),
                            ) { Text("解除关联") }
                        }
                    }
                    OutlinedTextField(
                        value = menuQuery,
                        onValueChange = { menuQuery = it },
                        label = { Text("搜索单品名称或别名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("meal_line_menu_search"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        filteredChoices.forEachIndexed { index, item ->
                            val merchantName = merchantNames[item.merchantId]
                            val label = if (boundMerchantScoped(choices, item.merchantId)) {
                                item.name
                            } else if (!merchantName.isNullOrBlank()) {
                                "${item.name}·$merchantName"
                            } else {
                                item.name
                            }
                            FilterChip(
                                selected = linkedMenuItemId == item.id,
                                onClick = {
                                    name = item.name
                                    linkedMenuItemId = item.id
                                    linkedMerchantId = item.merchantId
                                    linkedMerchantName = merchantName
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("meal_line_menu_item_$index"),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = variantName,
                    onValueChange = { variantName = it },
                    label = { Text("规格（选填，如大份/加辣）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_variant_input"),
                )
                OutlinedTextField(
                    enabled = initial.consumeId == null,
                    value = quantityText,
                    onValueChange = { quantityText = it },
                    label = { Text("数量") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_quantity_input"),
                )
                OutlinedTextField(
                    value = priceText,
                    onValueChange = {
                        priceText = it
                        errorText = null
                    },
                    label = { Text("这条单品实付（元，可留空=未知；不分摊整餐实付）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_price_input"),
                )
                Text("这条单品的评价（只属于这道菜，可跳过）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = lineSentiment == null,
                        onClick = { lineSentiment = null },
                        label = { Text("跳过") },
                        modifier = Modifier.testTag("meal_line_sentiment_NONE"),
                    )
                    MealSentiment.entries.forEach { item ->
                        FilterChip(
                            selected = lineSentiment == item,
                            onClick = { lineSentiment = if (lineSentiment == item) null else item },
                            label = { Text(item.displayName) },
                            modifier = Modifier.testTag("meal_line_sentiment_${item.name}"),
                        )
                    }
                }
                OutlinedTextField(
                    value = lineReview,
                    onValueChange = { lineReview = it },
                    label = { Text("单品短评（仅选填，可只选表情或只写文字）") },
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_review_input"),
                )
                errorText?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isEmpty()) {
                        errorText = "菜名不能为空"
                        return@TextButton
                    }
                    val qty = quantityText.trim().toIntOrNull()
                    if (qty == null || qty < 1) {
                        errorText = "数量请填 1 或以上整数"
                        return@TextButton
                    }
                    val rawPrice = priceText.trim()
                    val cents = if (rawPrice.isEmpty()) null else Money.parseYuanToCents(rawPrice)
                    if (rawPrice.isNotEmpty() && cents == null) {
                        errorText = "实付请填数字金额，如 12.5"
                        return@TextButton
                    }
                    onSave(
                        initial.copy(
                            name = trimmedName,
                            menuItemId = linkedMenuItemId,
                            merchantId = linkedMerchantId,
                            merchantNameSnapshot = linkedMerchantName?.trim()?.takeIf { it.isNotEmpty() },
                            variantName = variantName.trim().takeIf { it.isNotEmpty() },
                            quantity = qty,
                            paidPriceCents = cents,
                            sentiment = lineSentiment,
                            reviewNote = lineReview.trim().takeIf { it.isNotEmpty() },
                        )
                    )
                },
                modifier = Modifier.testTag("meal_line_dialog_save"),
            ) { Text("保存明细") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("meal_line_dialog_cancel"),
            ) { Text("取消") }
        },
    )
}

/** 选择列表是否只包含同一商家：只在单商家记餐时省略商家后缀，跨商家补记时保留来源。 */
private fun boundMerchantScoped(choices: List<MenuItem>, merchantId: String): Boolean =
    choices.map { it.merchantId }.distinct().let { it.size <= 1 && (it.isEmpty() || it.first() == merchantId) }

private fun Throwable.toCaptureUiState(): MealCaptureUiState = when (this) {
    is VisionEntryDisabledException -> MealCaptureUiState.Disabled(reason.disabledMessage)
    else -> MealCaptureUiState.Failed(message ?: "识别失败")
}

@Composable
internal fun SentimentPill(sentiment: MealSentiment?, modifier: Modifier = Modifier) {
    if (sentiment == null) {
        StatusPill(
            text = "未评",
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    val (bg, fg) = when (sentiment) {
        MealSentiment.GOOD -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        MealSentiment.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        MealSentiment.BAD -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    StatusPill(text = sentiment.displayName, containerColor = bg, contentColor = fg, modifier = modifier)
}
