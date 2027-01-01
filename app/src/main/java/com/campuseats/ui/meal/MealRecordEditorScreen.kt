package com.campuseats.ui.meal

import com.campuseats.ui.merchant.Paper
import com.campuseats.ui.merchant.PaperAction
import com.campuseats.ui.merchant.PaperCard
import com.campuseats.ui.merchant.PaperDash
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.ModalBottomSheet
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.campuseats.ui.theme.WarmPaperPalette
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SentimentDissatisfied
import androidx.compose.material.icons.filled.SentimentNeutral
import androidx.compose.material.icons.filled.SentimentSatisfiedAlt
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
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
    onCreateMenuItem: (suspend (merchantId: String, name: String) -> MenuItem?)? = null,
    history: List<MealRecord> = emptyList(),
    loadSources: @Composable () -> MealSources = { MealSources() },
) {
    val baseKey = existing?.id ?: prefill?.id ?: "new"
    val submissionId = androidx.compose.runtime.saveable.rememberSaveable(baseKey) { java.util.UUID.randomUUID().toString() }
    var openSources by remember(baseKey) { mutableStateOf<Boolean?>(null) }
    // 已绑定商家 id；null 表示未归属餐，商家线索只保留文本快照（#208）。
    var boundMerchantId by remember(baseKey) {
        mutableStateOf<String?>(if (existing != null) existing.merchantId else prefill?.merchantId ?: merchant?.merchant?.id)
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
    val boundMerchant = selectedProfile?.merchant
    val showStallField = if (boundMerchantId == null) {
        basePlaceId != null && existing?.merchantId == null && prefill?.merchantId == null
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
    var linkingLineIndex by remember(baseKey) { mutableStateOf<Int?>(null) }

    fun matchMenuItem(name: String, merchantId: String?): MenuItem? {
        val normalized = name.trim()
        if (normalized.isEmpty()) return null
        return menuItems.firstOrNull { item ->
            (merchantId == null || item.merchantId == merchantId) &&
                (item.name.trim().equals(normalized, ignoreCase = true) ||
                    item.aliases.any { it.trim().equals(normalized, ignoreCase = true) })
        }
    }

    fun addLine(name: String) {
        if (lines.none { it.name == name }) {
            val linked = matchMenuItem(name, boundMerchantId)
            lines.add(
                MealLine(
                    name = name,
                    menuItemId = linked?.id,
                    merchantId = linked?.merchantId,
                    merchantNameSnapshot = linked?.let { merchantNames[it.merchantId] ?: boundMerchant?.name },
                ),
            )
        }
    }

    fun relinkUnlinkedLines(merchantId: String?) {
        if (merchantId == null) return
        for (i in lines.indices) {
            val current = lines[i]
            if (current.menuItemId != null || current.consumeId != null || current.pantryBatchId != null ||
                current.merchantId != null || current.merchantNameSnapshot != null) continue
            val linked = matchMenuItem(current.name, merchantId) ?: continue
            lines[i] = current.copy(
                menuItemId = linked.id,
                merchantId = linked.merchantId,
                merchantNameSnapshot = merchantNames[linked.merchantId] ?: boundMerchant?.name,
            )
        }
    }

    fun commitDraft() {
        MealItemChips.parseEntry(draftText).forEach { name -> addLine(name) }
        draftText = ""
    }
    val initialMerchantId = remember(baseKey) { existing?.merchantId ?: prefill?.merchantId }
    var stallText by remember(baseKey) { mutableStateOf(baseStall.orEmpty()) }
    androidx.compose.runtime.LaunchedEffect(boundMerchantId, showStallField) {
        if (!showStallField && boundMerchantId != initialMerchantId) stallText = ""
    }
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
        channelId = null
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

        var deleteMenu by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        var future by remember { mutableStateOf(false) }
        if (confirmDelete && existing != null && onDelete != null) {
            AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("删除这条记录？") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(existing.id) }) { Text("删除") } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
        }
    var importing by remember(baseKey) { mutableStateOf(false) }
    fun saveMeal() {
        if (importing) return
        if ((eatenAt ?: nowEpochMillis) > nowEpochMillis) {
            future = true
            showDateTimePicker = true
            return
        }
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
                    submissionId = submissionId,
                    merchantId = boundMerchantId,
                    merchantNameSnapshot = snapshotText.trim().takeIf { it.isNotEmpty() },
                        placeId = if (boundMerchantId == (existing?.merchantId ?: prefill?.merchantId)) basePlaceId else boundMerchant?.placeId,
                        stall = stallText.trim().takeIf {
                            (showStallField || boundMerchantId == initialMerchantId) && it.isNotEmpty()
                        },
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
        containerColor = Paper.page,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Paper.page,
                ),
                actions = {
                    if (existing != null && onDelete != null) Box {
                        TextButton(onClick = { deleteMenu = true }) { Text("···") }
                        androidx.compose.material3.DropdownMenu(deleteMenu, { deleteMenu = false }) {
                            TextButton(onClick = { deleteMenu = false; confirmDelete = true }, modifier = Modifier.testTag("delete_meal_button")) {
                                Text("删除这条记录", color = Paper.hot)
                            }
                        }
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
            bottomBar = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Paper.page)
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    HorizontalDivider(color = Paper.edge)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        PaperAction("保存", ::saveMeal, Modifier.testTag("save_meal_button"), !importing)
                    }
                }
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
            if (mealCaptureService != null && visionDecision !is VisionDecision.EntryHidden) {
                val entryDisabled = visionDecision is VisionDecision.EntryDisabled
                Surface(
                    color = Paper.mint,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("meal_capture_card"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entryDisabled || visionDecision == null) showVisionGuide = true
                                else capturePicker.launch("image/*")
                            }
                            .testTag("meal_capture_entry")
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (entryDisabled) Icons.Default.AutoAwesome else Icons.Default.CropFree,
                            contentDescription = null,
                            tint = Paper.green,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(
                                text = if (entryDisabled) "识图暂不可用" else "选截屏 / 拍小票识别",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Paper.green,
                            )
                            if (visionDecision is VisionDecision.EntryDisabled) {
                                Text(
                                    text = visionDecision.reason.disabledMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Paper.muted,
                                )
                            }
                        }
                        if (visionDecision is VisionDecision.EntryDisabled) {
                            Text(
                                text = "去配置",
                                color = Paper.hot,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { showVisionGuide = true }
                                    .testTag("meal_capture_open_settings")
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                            )
                        }
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = Paper.green,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            PaperCard {
                val markerColor = Paper.yellow
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "吃了什么",
                        modifier = Modifier.drawBehind {
                            val barH = 9.dp.toPx()
                            drawRect(
                                color = markerColor,
                                topLeft = androidx.compose.ui.geometry.Offset(-2.dp.toPx(), size.height - barH - 1.dp.toPx()),
                                size = androidx.compose.ui.geometry.Size(size.width + 4.dp.toPx(), barH),
                            )
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Paper.ink,
                    )
                    Row {
                        TextButton(onClick = { openSources = false }, modifier = Modifier.testTag("meal_add_products")) {
                            Text("选商品")
                        }
                        TextButton(onClick = { openSources = true }, modifier = Modifier.testTag("meal_add_stock")) {
                            Text("从囤货选")
                        }
                    }
                }
            openSources?.let { stock ->
                MealSourcePicker(menuItems, loadSources(), merchantNames, boundMerchantId, stock, history, lines.toList(),
                    dismiss = { openSources = null },
                    add = { additions -> lines.addAll(additions); openSources = null })
            }
            val frequent = if (suggestions.isEmpty() && merchant == null && existing == null) {
                frequentMealNames(boundMerchantId, nowEpochMillis)
            } else suggestions
            val availableSuggestions = MealItemChips.suggestions(frequent, lines.map { it.name })
            if (availableSuggestions.isNotEmpty()) {
                var more by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("最近常吃", Modifier.weight(1f), color = Paper.muted)
                    TextButton(onClick = { more = true }) { Text("更多 ›") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableSuggestions.take(3).forEachIndexed { index, name ->
                        Column(Modifier.weight(1f).background(Paper.yellow, RoundedCornerShape(12.dp))
                            .clickable { addLine(name) }.testTag("meal_item_suggestion_$index").padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(45.dp)) { MealArtwork(boundMerchantId, listOf(name)) }
                            Text(name, maxLines = 1)
                        }
                    }
                }
                if (more) ModalBottomSheet(onDismissRequest = { more = false }, containerColor = Paper.card) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        availableSuggestions.forEach { name ->
                            TextButton(onClick = { addLine(name); more = false }) { Text(name) }
                        }
                    }
                }
            }
            lines.forEachIndexed { index, line ->
                Box(Modifier.fillMaxWidth().testTag("meal_line_card_$index")) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(line.name, Modifier.testTag("meal_item_chip_$index"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            val linkedItem = line.menuItemId?.let { id -> menuItems.firstOrNull { it.id == id } }
                            val summary = listOfNotNull(
                                line.merchantNameSnapshot ?: merchantNames[line.merchantId],
                                line.placeNameSnapshot ?: line.stall, mealLineSummary(line, linkedItem?.referencePriceCents).ifBlank { null },
                            ).joinToString(" · ")
                            if (summary.isNotBlank()) Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val linkedName = linkedItem?.name
                            Text(
                                text = if (linkedName != null) "已关联 · $linkedName" else "关联商品 ›",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (linkedName != null) Paper.green else Paper.hot,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { linkingLineIndex = index }
                                    .testTag("meal_line_link_$index")
                                    .padding(vertical = 3.dp),
                            )
                        }
                        TextButton(
                            onClick = { editingLineIndex = index },
                            modifier = Modifier.testTag("meal_line_edit_$index"),
                        ) {
                        Text("详情")
                    }
                    IconButton(onClick = { lines.removeAt(index) }, modifier = Modifier.testTag("meal_item_chip_delete_$index")) {
                        Text("×")
                    }
                    }
                }
            }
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
                placeholder = { Text("输入菜名，顿号分隔", color = Paper.muted) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Paper.page,
                    unfocusedContainerColor = Paper.page,
                    focusedBorderColor = Paper.green,
                    unfocusedBorderColor = Paper.edge,
                    focusedTextColor = Paper.ink,
                    unfocusedTextColor = Paper.ink,
                ),
                trailingIcon = {
                    IconButton(
                        onClick = ::commitDraft,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(32.dp)
                            .background(WarmPaperPalette.ActionOrange, CircleShape),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "添加菜品",
                            tint = WarmPaperPalette.InkLight,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commitDraft() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meal_items_input"),
            )
            val stockLines = lines.filter { it.consumeId != null || it.pantryBatchId != null }
            if (stockLines.isNotEmpty()) {
                val known = stockLines.mapNotNull { it.consumeValueCents }
                val value = when {
                    known.isEmpty() -> "囤货"
                    known.size < stockLines.size -> "囤货已知小计 ${Money.formatYuan(known.sum())}"
                    else -> "囤货 ${Money.formatYuan(known.sum())}"
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(value, style = MaterialTheme.typography.labelLarge, color = Paper.green, modifier = Modifier.weight(1f))
                    Text(if (stockLines.any { it.pantryBatchId != null }) "保存时结算库存" else "已扣库存", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                }
            }
            val pricedLines = lines.filter { it.paidPriceCents != null || (it.pantryBatchId == null && it.consumeId == null) }
            val amounts = pricedLines.mapNotNull { it.paidPriceCents }
            if (amounts.isNotEmpty()) {
                val subtotal = amounts.sum()
                val complete = amounts.size == pricedLines.size
                val label = if (complete) "单品小计" else "已知小计"
                val diff = Money.parseYuanToCents(priceText)?.minus(subtotal)
                val tail = when {
                    !complete || diff == null || diff == 0L -> ""
                    diff < 0 -> " · 整餐优惠 ${Money.formatYuan(-diff)}"
                    else -> " · 另付差额 ${Money.formatYuan(diff)}"
                }
                Text("$label ${Money.formatYuan(subtotal)}$tail", style = MaterialTheme.typography.labelLarge)
                if (complete && priceText.isBlank()) {
                    TextButton(onClick = { priceText = Money.formatYuanPlain(subtotal); priceError = null }) {
                        Text("使用小计")
                    }
                }
            }
            val linked = existing?.items.orEmpty().filter { it.pantryBatchId == null }.mapNotNull { it.consumeId }.toSet()
            if (linked.isNotEmpty() && onUndoConsumption != null) {
                TextButton(onClick = { onUndoConsumption(linked) }) { Text("撤销库存扣减，保留用餐记录") }
            }
            PaperDash()
            var merchantExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (stockLines.isEmpty()) "实付价 (元)" else "本次另付 (元)", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("¥", color = Paper.hot, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        BasicTextField(
                            value = priceText,
                            onValueChange = {
                                priceText = it
                                priceError = null
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                color = Paper.ink,
                                fontWeight = FontWeight.Bold,
                            ),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("meal_price_input"),
                            decorationBox = { inner ->
                                Box {
                                    if (priceText.isEmpty()) {
                                        Text("选填", color = Paper.muted, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    inner()
                                }
                            },
                        )
                    }
                    priceError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    val last = if (stockLines.isNotEmpty() || lines.any { it.merchantId != null && it.merchantId != boundMerchantId }) null else history.filter { it.id != existing?.id && it.paidPriceCents != null &&
                        it.merchantId == boundMerchantId && (boundMerchantId != null || lines.any { line -> line.name in it.itemNames })
                    }.maxByOrNull { it.eatenAtEpochMillis ?: Long.MIN_VALUE }
                    last?.paidPriceCents?.let { cents ->
                        val price = Money.formatYuanPlain(cents)
                        Text(
                            "用上次 ¥$price",
                            style = MaterialTheme.typography.labelSmall,
                            color = Paper.green,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clickable { priceText = price; priceError = null },
                        )
                    }
                }
                Box(Modifier.width(1.dp).height(40.dp).background(Paper.edge))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { merchantExpanded = true }
                        .testTag("meal_merchant_toggle")
                        .padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("商家", style = MaterialTheme.typography.labelMedium, color = Paper.muted)
                        Text(
                            selectedProfile?.merchant?.name ?: snapshotText.ifBlank {
                                val ids = lines.mapNotNull { it.merchantId }.distinct()
                                when (ids.size) {
                                    0 -> "暂不绑定"
                                    1 -> merchantNames[ids.first()] ?: "随单品"
                                    else -> "${ids.size} 家商家"
                                }
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Paper.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Paper.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (merchantExpanded) ModalBottomSheet(onDismissRequest = { merchantExpanded = false }, containerColor = Paper.card) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                MerchantSelectorField(
                    merchants = availableMerchants,
                    selectedMerchantId = boundMerchantId,
                    label = "商家（可暂不绑定）",
                    onSelect = { boundMerchantId = it; channelId = null; snapshotText = ""; merchantExpanded = false; relinkUnlinkedLines(it) },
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
                        onClick = { boundMerchantId = null; channelId = null; stallText = "" },
                        modifier = Modifier.testTag("meal_merchant_unbind"),
                    ) { Text("暂不绑定商家") }
                }
                    TextButton(onClick = { merchantExpanded = false }) { Text("完成") }
                }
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
            PaperDash()
            val time = eatenAt?.let { Instant.ofEpochMilli(it).atZone(zoneId) }
            val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
            val stamp = time?.format(java.time.format.DateTimeFormatter.ofPattern(if (time.toLocalDate() == today) "今天 HH:mm" else "yyyy-MM-dd HH:mm"))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDateTimePicker = true }
                    .testTag("meal_time_pick")
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Schedule,
                    contentDescription = null,
                    tint = Paper.ink,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    listOfNotNull(stamp ?: "未记时间", mealSlot?.displayName).joinToString(" · "),
                    Modifier.weight(1f),
                    color = Paper.ink,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "改",
                    color = Paper.hot,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            }
            PaperCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MealSentiment.entries.forEach { item ->
                        val isSelected = sentiment == item
                        val bg = when {
                            !isSelected -> Paper.card
                            item == MealSentiment.GOOD -> Paper.mint
                            item == MealSentiment.NEUTRAL -> Paper.yellow
                            else -> Paper.blush
                        }
                        val borderCol = when {
                            !isSelected -> Paper.edge
                            item == MealSentiment.GOOD -> Paper.green
                            item == MealSentiment.NEUTRAL -> Paper.ink
                            else -> Paper.hot
                        }
                        val iconVec = when (item) {
                            MealSentiment.GOOD -> Icons.Default.SentimentSatisfiedAlt
                            MealSentiment.NEUTRAL -> Icons.Default.SentimentNeutral
                            MealSentiment.BAD -> Icons.Default.SentimentDissatisfied
                        }
                        val iconTint = when (item) {
                            MealSentiment.GOOD -> Paper.green
                            MealSentiment.NEUTRAL -> Paper.muted
                            MealSentiment.BAD -> Paper.hot
                        }
                        Surface(
                            color = bg,
                            border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderCol),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .selectable(selected = isSelected) {
                                    sentiment = if (isSelected) null else item
                                }
                                .testTag("meal_sentiment_${item.name}"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(iconVec, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    item.displayName,
                                    color = if (isSelected) Paper.ink else Paper.muted,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = reviewText,
                    onValueChange = { reviewText = it },
                    placeholder = { Text("整餐短评，味道怎么样？", color = Paper.muted) },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Paper.page,
                        unfocusedContainerColor = Paper.page,
                        focusedBorderColor = Paper.green,
                        unfocusedBorderColor = Paper.edge,
                        focusedTextColor = Paper.ink,
                        unfocusedTextColor = Paper.ink,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meal_review_input"),
                )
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
                                    .size(24.dp).background(Paper.card, CircleShape)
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
                    pendingImages.forEachIndexed { index, uri ->
                        Box(Modifier.size(72.dp)) {
                            val context = androidx.compose.ui.platform.LocalContext.current
                            val bitmap by produceState<android.graphics.Bitmap?>(null, uri) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use {
                                            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })
                                        }
                                    }.getOrNull()
                                }
                            }
                            bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "待保存照片", Modifier.fillMaxSize()) }
                            IconButton(onClick = { pendingImages.removeAt(index) }, modifier = Modifier.align(Alignment.TopEnd).size(24.dp).background(Paper.card, CircleShape)) {
                                Text("×")
                            }
                        }
                    }
                    if (photoPort != null && photoPaths.size + pendingImages.size < MealInsights.MAX_PHOTOS) {
                        val edge = Paper.edge
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .height(54.dp)
                                .drawBehind {
                                    drawRoundRect(
                                        edge,
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                            1.dp.toPx(),
                                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
                                        ),
                                    )
                                }
                                .clickable { pickImage.launch("image/*") }
                                .padding(horizontal = 14.dp)
                                .testTag("meal_add_photo_button"),
                        ) {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, tint = Paper.muted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("加回看图", color = Paper.muted, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                photoHint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            Spacer(Modifier.height(4.dp))
            }
            PaperCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { moreExpanded = !moreExpanded }
                            .padding(vertical = 2.dp)
                            .testTag("meal_more_options_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val summary = listOfNotNull(
                            couponText.takeIf { it.isNotBlank() },
                            selectedProfile?.channels?.find { it.id == channelId }?.label,
                            "送给别人".takeIf { gifted },
                            "不计入饮食偏好".takeIf { excludeFromTasteProfile },
                        ).joinToString(" · ").ifEmpty { "用券、渠道、偏好" }
                        Text(
                            "补充信息",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Paper.ink,
                        )
                        if (!moreExpanded) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        Icon(
                            imageVector = if (moreExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (moreExpanded) "收起更多选项" else "展开更多选项",
                            tint = Paper.ink,
                        )
                    }
                    if (moreExpanded) {
            OutlinedTextField(
                value = couponText,
                onValueChange = { couponText = it },
                label = { Text("用券备注（如 神券¥5 / 满减¥3）") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meal_coupon_input"),
            )
                val boundChannels = selectedProfile?.channels.orEmpty()
                if (boundChannels.isNotEmpty()) {
                    Text("下单渠道", style = MaterialTheme.typography.labelMedium)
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
            androidx.compose.material3.FilterChip(
                selected = gifted,
                onClick = { gifted = !gifted },
                label = { Text("送给别人") },
            )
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
            Spacer(Modifier.height(48.dp))
        }
    }

    editingLineIndex?.let { index ->
        val line = lines.getOrNull(index)
        if (line != null) {
            val choices = if (line.consumeId != null || line.pantryBatchId != null) {
                menuItems.filter { it.merchantId == line.merchantId }
            } else menuItems.sortedByDescending { it.merchantId == boundMerchantId }
            MealLineEditDialog(
                initial = line,
                choices = choices,
                merchantNames = merchantNames,
                onDismiss = { editingLineIndex = null },
                onSave = { updated ->
                    if (index in lines.indices) lines[index] = updated
                    editingLineIndex = null
                },
            )
        }
    }

    linkingLineIndex?.let { index ->
        val line = lines.getOrNull(index)
        if (line != null) {
            val choices = if (line.consumeId != null || line.pantryBatchId != null) {
                menuItems.filter { it.merchantId == line.merchantId }
            } else menuItems.sortedByDescending { it.merchantId == boundMerchantId }
            MealLineLinkDialog(
                initial = line,
                choices = choices,
                merchantNames = merchantNames,
                canCreate = onCreateMenuItem != null && line.pantryBatchId == null && line.consumeId == null,
                defaultShop = line.merchantId ?: boundMerchantId,
                creationShops = availableMerchants.map { it.merchant.id }.toSet() + listOfNotNull(boundMerchantId),
                onCreate = { merchantId, name ->
                    if (merchantId != null && onCreateMenuItem != null) {
                        runCatching { onCreateMenuItem(merchantId, name) }.getOrNull()
                    } else null
                },
                onDismiss = { linkingLineIndex = null },
                onSave = { updated ->
                    if (index in lines.indices) lines[index] = updated
                    linkingLineIndex = null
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
        var chosenSlot by remember { mutableStateOf(mealSlot) }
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
                        if (future) Text("用餐时间不能晚于现在", color = Paper.hot)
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = chosenSlot == null,
                    onClick = { chosenSlot = null },
                    label = { Text("留空") },
                    modifier = Modifier.testTag("meal_slot_NONE"),
                )
                MealSlot.entries.forEach { slot ->
                    FilterChip(
                        selected = chosenSlot == slot,
                        onClick = { chosenSlot = slot },
                        label = { Text(slot.displayName) },
                        modifier = Modifier.testTag("meal_slot_${slot.name}"),
                    )
                }
            }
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
                            val chosen = MealLocalDateTime.combine(date, timeState.hour, timeState.minute, zoneId)
                            future = chosen > nowEpochMillis
                            if (!future) {
                                applyTimed(chosen)
                                pickSlot(chosenSlot)
                                showDateTimePicker = false
                            }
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

internal fun mealLineSummary(line: MealLine, menuPriceCents: Long? = null): String {
    val extras = buildList {
        if (!line.variantName.isNullOrBlank()) add(line.variantName)
        if (line.quantity > 1) add("×${line.quantity}")
        if (line.pantryBatchId != null && line.consumeId == null) add("来自囤货")
        if (line.consumeId != null) {
            when {
                line.consumeValueCents != null -> add("库存价 ${Money.formatYuan(line.consumeValueCents)}")
                menuPriceCents != null && line.variantName.isNullOrBlank() -> add("商品参考价 ${Money.formatYuan(menuPriceCents)}")
                else -> add("库存价未知")
            }
        }
        if (line.paidPriceCents != null) add(line.paidPriceText)
        line.sentiment?.let { add(it.displayName) }
        if (!line.reviewNote.isNullOrBlank()) add("已写单品短评")
    }
    return extras.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealLineLinkDialog(
    initial: MealLine,
    choices: List<MenuItem>,
    merchantNames: Map<String, String>,
    canCreate: Boolean,
    defaultShop: String?,
    creationShops: Set<String>,
    onCreate: suspend (String?, String) -> MenuItem?,
    onDismiss: () -> Unit,
    onSave: (MealLine) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val available = remember(initial, choices) {
        mutableStateListOf<MenuItem>().apply { addAll(choices) }
    }
    fun matching(item: MenuItem): Boolean {
        val target = initial.name.trim()
        if (target.isEmpty()) return false
        return item.name.trim().equals(target, ignoreCase = true) ||
            item.aliases.any { it.trim().equals(target, ignoreCase = true) }
    }
    var selectedItem by remember(initial, choices) {
        mutableStateOf(
            initial.menuItemId?.let { id -> choices.firstOrNull { it.id == id } }
                ?: choices.singleOrNull(::matching),
        )
    }
    var query by remember(initial) { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val term = query.trim()
    val filtered = if (term.isEmpty()) available.toList() else available.filter { item ->
        item.name.contains(term, ignoreCase = true) ||
            item.aliases.any { it.contains(term, ignoreCase = true) }
    }
    var targetShop by remember(initial) { mutableStateOf(defaultShop?.takeIf { it in creationShops }) }
    val exactExisting = term.takeIf { it.isNotEmpty() }?.let { typed ->
        available.filter { it.merchantId == targetShop }.any { item ->
            item.name.trim().equals(typed, ignoreCase = true) ||
                item.aliases.any { it.trim().equals(typed, ignoreCase = true) }
        }
    } ?: false
    val showMerchant = available.any { it.merchantId != available.firstOrNull()?.merchantId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关联商品") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canCreate && creationShops.isNotEmpty()) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { expanded = true }, enabled = !creating) {
                            Text(targetShop?.let { merchantNames[it] }?.let { "新建到 · $it" } ?: "选择新建商品的商家")
                        }
                        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                            creationShops.forEach { id ->
                                DropdownMenuItem(text = { Text(merchantNames[id] ?: "当前商家") }, onClick = {
                                    targetShop = id
                                    expanded = false
                                })
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; errorText = null },
                    label = { Text("搜索已有商品，或输入新商品名") },
                    singleLine = true,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_link_search"),
                )
                if (canCreate && targetShop != null && term.isNotEmpty() && !exactExisting) {
                    TextButton(
                        onClick = {
                            if (creating) return@TextButton
                            creating = true
                            scope.launch {
                                val created = onCreate(targetShop, term)
                                creating = false
                                if (created != null) {
                                    available.add(created)
                                    selectedItem = created
                                    query = ""
                                    errorText = null
                                } else {
                                    errorText = "未能新建商品，请稍后重试"
                                }
                            }
                        },
                        enabled = !creating,
                        modifier = Modifier.testTag("meal_line_create_menu_item"),
                    ) { Text(if (creating) "正在创建…" else "新建商品“$term”") }
                }
                if (available.isEmpty()) {
                    Text("还没有商品档案，在上方输入名称即可直接创建。", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("选择要关联的商品", style = MaterialTheme.typography.bodySmall)
                    filtered.forEachIndexed { index, item ->
                        val selected = selectedItem?.id == item.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedItem = item }
                                .testTag("meal_line_link_option_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = { selectedItem = item })
                            Text(
                                listOfNotNull(
                                    item.name,
                                    merchantNames[item.merchantId]?.takeIf { showMerchant && it.isNotBlank() },
                                ).joinToString(" · "),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text("没有匹配的已有商品，可直接在上方新建。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (selectedItem != null) {
                    TextButton(
                        onClick = { selectedItem = null },
                        modifier = Modifier.testTag("meal_line_link_clear"),
                    ) { Text("取消关联") }
                }
                errorText?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val item = selectedItem
                    onSave(
                        initial.copy(
                            name = initial.name.trim().ifEmpty { item?.name.orEmpty() },
                            menuItemId = item?.id,
                            merchantId = item?.merchantId ?: initial.merchantId,
                            placeNameSnapshot = initial.placeNameSnapshot.takeIf { item == null || item.id == initial.menuItemId },
                            stall = initial.stall.takeIf { item == null || item.id == initial.menuItemId },
                            placeId = if (item == null || item.id == initial.menuItemId) initial.placeId else item.placeId,
                            merchantNameSnapshot = item?.let {
                                merchantNames[it.merchantId]?.takeIf { name -> name.isNotBlank() }
                                    ?: initial.merchantNameSnapshot
                            },
                        ),
                    )
                },
                modifier = Modifier.testTag("meal_line_link_save"),
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("meal_line_link_cancel"),
            ) { Text("取消") }
        },
    )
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
    var menuQuery by remember(initial) { mutableStateOf<String?>(null) }
    var errorText by remember(initial) { mutableStateOf<String?>(null) }

    val linkedItemName = choices.firstOrNull { it.id == linkedMenuItemId }?.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("单品详情") },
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
                OutlinedTextField(
                    value = variantName,
                    onValueChange = { variantName = it },
                    label = { Text("规格（选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_variant_input"),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        enabled = initial.consumeId == null,
                        value = quantityText,
                        onValueChange = { quantityText = it },
                        label = { Text("数量") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).testTag("meal_line_quantity_input"),
                    )
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = {
                            priceText = it
                            errorText = null
                        },
                        label = { Text(if (initial.consumeId == null && initial.pantryBatchId == null) "单品实付（元）" else "本次另付（元）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1.8f).testTag("meal_line_price_input"),
                    )
                }
                initial.consumeValueCents?.let {
                    Text("库存价 ${Money.formatYuan(it)}", style = MaterialTheme.typography.bodySmall, color = Paper.green)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    label = { Text("单品短评（选填）") },
                    modifier = Modifier.fillMaxWidth().testTag("meal_line_review_input"),
                )
                if (linkedMenuItemId != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = listOfNotNull(linkedItemName ?: name, linkedMerchantName).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                linkedMenuItemId = null
                                if (initial.consumeId == null && initial.pantryBatchId == null) {
                                    linkedMerchantId = null
                                    linkedMerchantName = null
                                }
                            },
                            modifier = Modifier.testTag("meal_line_unlink_menu_item"),
                        ) { Text("解除关联") }
                    }
                }
                if (choices.isNotEmpty()) {
                    TextButton(
                        onClick = { menuQuery = if (menuQuery == null) name.trim() else null },
                        modifier = Modifier.testTag("meal_line_menu_toggle"),
                    ) {
                        Text(when {
                            menuQuery != null -> "收起搜索"
                            linkedMenuItemId != null -> "更换单品"
                            else -> "关联已有单品"
                        })
                    }
                    menuQuery?.let { query ->
                        MealLineMenuSearch(query, choices, merchantNames, linkedMenuItemId, { menuQuery = it }) { item ->
                            name = item.name
                            linkedMenuItemId = item.id
                            linkedMerchantId = item.merchantId
                            linkedMerchantName = merchantNames[item.merchantId]
                            menuQuery = null
                        }
                    }
                }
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
                            placeNameSnapshot = initial.placeNameSnapshot.takeIf { linkedMenuItemId == initial.menuItemId },
                            stall = initial.stall.takeIf { linkedMenuItemId == initial.menuItemId },
                            placeId = if (linkedMenuItemId == initial.menuItemId) initial.placeId
                                else choices.firstOrNull { it.id == linkedMenuItemId }?.placeId,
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
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("meal_line_dialog_cancel"),
            ) { Text("取消") }
        },
    )
}

@Composable
private fun MealLineMenuSearch(
    query: String,
    choices: List<MenuItem>,
    merchantNames: Map<String, String>,
    linkedMenuItemId: String?,
    onQueryChange: (String) -> Unit,
    onSelect: (MenuItem) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text("搜索单品名称或别名") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("meal_line_menu_search"),
    )
    val term = query.trim()
    if (term.isEmpty()) return
    val matches = choices.filter { item ->
        item.name.contains(term, ignoreCase = true) ||
            item.aliases.any { it.contains(term, ignoreCase = true) }
    }
    if (matches.isEmpty()) {
        Text("没找到匹配的单品", style = MaterialTheme.typography.bodySmall)
    }
    val showMerchant = choices.any { it.merchantId != choices.first().merchantId }
    matches.forEachIndexed { index, item ->
        val merchant = merchantNames[item.merchantId]?.takeIf { showMerchant && it.isNotBlank() }
        FilterChip(
            selected = linkedMenuItemId == item.id,
            onClick = { onSelect(item) },
            label = { Text(listOfNotNull(item.name, merchant).joinToString(" · ")) },
            modifier = Modifier.testTag("meal_line_menu_item_$index"),
        )
    }
}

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
