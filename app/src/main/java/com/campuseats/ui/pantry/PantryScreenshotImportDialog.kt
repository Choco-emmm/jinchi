package com.campuseats.ui.pantry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MealPhotoPort
import com.campuseats.capture.screenshotFingerprint
import com.campuseats.core.Money
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.foodart.FoodArtInput
import com.campuseats.order.OrderPrefill
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryImportRow
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.buildPantryImportDrafts
import com.campuseats.storage.pantryImportRowsFromPrefill
import com.campuseats.storage.withQuantityText
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.MerchantSelectorField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 日期选择目标：[rowIndex] 为空表示批量作用于勾选行，否则定位到单行。 */
private data class RowDateTarget(val rowIndex: Int?, val target: PantryDateTarget)

@Composable
internal fun PantryVisionGuidance(
    decision: VisionDecision.EntryDisabled,
    onOpenAiSettings: () -> Unit,
    onDismissVisionEntry: (() -> Unit)? = null,
) {
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) {
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = decision.reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = decision.reason.disabledMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { showGuide = true },
            modifier = Modifier.testTag("pantry_import_open_ai_settings"),
        ) { Text("去设置") }
    }
}

/**
 * 囤货页「跟团订单截图识别」批量入库：复用订单识图与全局识图设置，选图后按商品逐行预填，
 * 可修正、可取消勾选；选择 / 快建商家后保留商品草稿，温区、生产日期与到期日支持批量与逐件修改。
 * 确认后一次性写入商家名下囤货条目；不关联、不新建开团活动与跟团订单。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PantryScreenshotImportDialog(
    merchants: List<MerchantProfile>,
    todayEpochDay: Int,
    recognition: OrderRecognitionService?,
    photoPort: MealPhotoPort?,
    visionDecision: VisionDecision?,
    onOpenAiSettings: () -> Unit,
    onDismissVisionEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: suspend (List<PantryItemDraft>) -> Unit,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    /** 外部直接带入的识别结果；测试或已完成识图的入口使用。 */
    initialPrefill: OrderPrefill? = null,
    /** 囤货页选图或系统分享带入的图片 URI；进入清单后直接识别。 */
    initialImageUri: String? = null,
    manual: Boolean = false,
    orderMerchantId: String? = null,
    title: String = "囤货入库清单",
    initialRows: List<PantryImportRow> = emptyList(),
    unallocatedPaidCents: Long? = null,
) {
    var rows by remember {
        mutableStateOf<List<PantryImportRow>>(
            initialPrefill?.let { pantryImportRowsFromPrefill(it) } ?: initialRows,
        )
    }
    val initiallyRecognizedMerchant = initialPrefill?.merchantName?.trim()?.takeIf { it.isNotEmpty() }
    val initiallyMatchedMerchantId = initiallyRecognizedMerchant?.let { name ->
        merchants.filter { profile ->
            profile.merchant.name.equals(name, ignoreCase = true) ||
                profile.merchant.aliases.any { it.equals(name, ignoreCase = true) }
        }.singleOrNull()?.merchant?.id
    }
    var merchantId by remember { mutableStateOf(orderMerchantId ?: initiallyMatchedMerchantId) }
    var suggestedMerchantName by remember { mutableStateOf(initiallyRecognizedMerchant.orEmpty()) }
    var matchedSuggestedMerchantId by remember { mutableStateOf(initiallyMatchedMerchantId) }
    var openMerchantPickerRequest by remember { mutableStateOf(0) }
    var sourceLabel by remember { mutableStateOf("") }
    var privateSourceChosen by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }
    var showVisionGuide by remember { mutableStateOf(false) }
    var imageHint by remember { mutableStateOf<String?>(null) }
    var datePicker by remember { mutableStateOf<RowDateTarget?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanNotice by remember { mutableStateOf<String?>(null) }
    var expandedRows by remember { mutableStateOf(emptySet<Int>()) }
    val scope = rememberCoroutineScope()

    fun applyPrefill(prefill: OrderPrefill, screenshotHash: String? = null) {
        val recognizedMerchant = prefill.merchantName?.trim()?.takeIf { it.isNotEmpty() }
        if (recognizedMerchant != null) {
            suggestedMerchantName = recognizedMerchant
            val matches = merchants.filter { profile ->
                profile.merchant.name.equals(recognizedMerchant, ignoreCase = true) ||
                    profile.merchant.aliases.any { it.equals(recognizedMerchant, ignoreCase = true) }
            }
            matchedSuggestedMerchantId = matches.singleOrNull()?.merchant?.id
            if (merchantId == null && !privateSourceChosen && sourceLabel.isBlank()) {
                merchantId = matchedSuggestedMerchantId
            }
        }
        val seeded = pantryImportRowsFromPrefill(prefill).map { it.copy(sourceScreenshotHash = screenshotHash) }
        if (seeded.isEmpty()) {
            imageHint = "未识别到商品，可追加截图或手填"
        } else {
            rows = rows + seeded
        }
        error = null
    }

    suspend fun recognizeUri(uri: String) {
        if (photoPort == null || recognition == null) return
        suggestedMerchantName = ""
        matchedSuggestedMerchantId = null
        scanBusy = true
        error = null
        scanNotice = null
        imageHint = null
        val saved = runCatching { photoPort.importCompressed(uri) }.getOrNull()
        if (saved == null) {
            scanBusy = false
            imageHint = "这张截图读取失败，换一张试试"
            return
        }
        val fingerprint = screenshotFingerprint(saved)
        if (fingerprint != null && rows.any { it.sourceScreenshotHash == fingerprint }) {
            scanBusy = false
            scanNotice = "这张截图已经识别过，下方清单就是上次识别结果，没有重复添加商品"
            return
        }
        val result = try { recognition.recognize(saved) } finally { scanBusy = false }
        val recognized = result.getOrElse {
            imageHint = when (it) {
                is VisionEntryDisabledException ->
                    "AI 识图当前不可用，请去 AI 设置配置或手动填写"
                else -> it.message ?: "识别失败"
            }
            return
        }
        recognized.fallbackHint?.let { imageHint = it }
        applyPrefill(recognized.aiPrefill ?: recognized.offline, fingerprint)
    }

    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || photoPort == null || recognition == null) return@rememberLauncherForActivityResult
        scope.launch { recognizeUri(uri.toString()) }
    }

    LaunchedEffect(initialImageUri) {
        val uri = initialImageUri ?: return@LaunchedEffect
        if (uri.isBlank()) return@LaunchedEffect
        recognizeUri(uri)
    }

    fun updateRow(index: Int, row: PantryImportRow) {
        rows = rows.toMutableList().also { it[index] = row }
    }

    fun batchRows(): List<PantryImportRow> = rows.filter { it.selected }

    fun applyBatchStorage(storage: PantryStorageType) {
        rows = rows.map { if (it.selected) it.copy(storageType = storage) else it }
    }

    fun submit() {
        if (submitted || scanBusy) return
        scanNotice = null
        val (drafts, errors) = buildPantryImportDrafts(merchantId, rows)
        when {
            errors.isNotEmpty() -> error = errors.first()
            drafts.isEmpty() -> error = "请至少勾选一个入库商品"
            else -> {
                submitted = true
                error = null
                val label = sourceLabel.trim().takeIf { merchantId == null && it.isNotEmpty() }
                scope.launch {
                    try {
                        onConfirm(drafts.map { it.copy(sourceLabel = label) })
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        submitted = false
                        error = if (failure is com.campuseats.storage.ScreenshotAlreadyImported) {
                            "这张截图里的商品还有在库记录，没有重复添加；可编辑现有条目，或在现货列表把这张截图对应的全部批次删除后再重新识别"
                        } else {
                            "入库失败，未保存任何商品，请重试"
                        }
                        return@launch
                    }
                    onDismiss()
                }
            }
        }
    }

    datePicker?.let { target ->
        val current = when {
            target.rowIndex != null -> when (target.target) {
                PantryDateTarget.PRODUCED -> rows.getOrNull(target.rowIndex)?.producedOn
                PantryDateTarget.EXPIRES -> rows.getOrNull(target.rowIndex)?.expiresOn
            }
            else -> when (target.target) {
                PantryDateTarget.PRODUCED -> batchRows().map { it.producedOn }.distinct().singleOrNull()
                PantryDateTarget.EXPIRES -> batchRows().map { it.expiresOn }.distinct().singleOrNull()
            }
        }
        PantryDatePickerDialog(
            target = target.target,
            current = current,
            todayEpochDay = todayEpochDay,
            confirmTag = "pantry_import_date_confirm",
            onSelect = { selectedTarget, day ->
                rows = rows.map { row ->
                    val applies = target.rowIndex == null && row.selected ||
                        target.rowIndex != null && rows[target.rowIndex] === row
                    if (!applies) return@map row
                    when (selectedTarget) {
                        PantryDateTarget.PRODUCED -> row.copy(producedOn = day)
                        PantryDateTarget.EXPIRES -> row.copy(expiresOn = day, life = "")
                    }
                }
            },
            onDismiss = { datePicker = null },
        )
    }

    val entryDisabled = visionDecision is VisionDecision.EntryDisabled
    if (showVisionGuide) {
        val reason = (visionDecision as? VisionDecision.EntryDisabled)?.reason
            ?: com.campuseats.core.VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = { if (!submitted) onDismiss() },
        title = {
            Column {
                Text(title)
                error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("pantry_import_error"),
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (recognition != null && photoPort != null && visionDecision !is VisionDecision.EntryHidden) {
                    OutlinedButton(
                        onClick = {
                            if (entryDisabled || visionDecision == null) showVisionGuide = true
                            else pickScreenshot.launch("image/*")
                        },
                        enabled = !submitted && !scanBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pantry_import_scan"),
                    ) {
                        Text(
                            when {
                                scanBusy -> "识别中…"
                                entryDisabled -> "识图暂不可用，点击查看配置"
                                else -> "从截图识别订单"
                            }
                        )
                    }
                    if (visionDecision is VisionDecision.EntryDisabled) {
                        PantryVisionGuidance(visionDecision, onOpenAiSettings, onDismissVisionEntry)
                    }
                    scanNotice?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("pantry_import_notice"),
                        )
                    }
                    imageHint?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }

                if (orderMerchantId == null && (rows.isNotEmpty() || imageHint == null || suggestedMerchantName.isNotBlank())) {
                    MerchantSelectorField(
                        merchants = merchants,
                        selectedMerchantId = merchantId,
                        label = "归属商家",
                        onSelect = { merchantId = it },
                        quickCreate = onQuickCreateMerchant,
                        tagPrefix = if (manual) "pantry_merchant" else "pantry_import_merchant",
                        suggestedName = suggestedMerchantName,
                        openRequest = openMerchantPickerRequest,
                        quickCreateDefaultSupplyMode = SupplyMode.RETAIL_BRAND,
                    )
                    if (suggestedMerchantName.isNotBlank()) {
                        val matchedMerchant = merchants.firstOrNull { it.merchant.id == matchedSuggestedMerchantId }
                        val message = when {
                            matchedMerchant == null -> "截图识别到商家“$suggestedMerchantName”，还没有匹配到现有商家。"
                            merchantId == matchedMerchant.merchant.id -> "截图识别到“$suggestedMerchantName”，已匹配到现有商家“${matchedMerchant.merchant.name}”。"
                            else -> "截图识别到“$suggestedMerchantName”，当前选择的是“${merchants.firstOrNull { it.merchant.id == merchantId }?.merchant?.name ?: "未选择商家"}”。"
                        }
                        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (matchedMerchant == null || merchantId != matchedMerchant.merchant.id) {
                            TextButton(
                                onClick = { openMerchantPickerRequest++ },
                                modifier = Modifier.testTag("pantry_import_match_or_create_merchant"),
                            ) { Text("选择已有商家或顺手新建") }
                        }
                    }

                    PantryPrivateSourceSection(
                        merchantId, sourceLabel,
                        onMerchantClear = {
                            privateSourceChosen = true
                            merchantId = null
                        },
                        onSourceLabelChange = { sourceLabel = it },
                    )
                }
                if (unallocatedPaidCents != null && initialRows.isNotEmpty() && rows.any { it.orderRowIndex != null && it.priceText.isBlank() }) {
                    Text("部分商品缺价，可手动填写或按原始购入件数均摊整单实付。")
                    TextButton(onClick = {
                        val counts = initialRows.map { it.quantityText.toInt() }
                        val split = com.campuseats.storage.allocatePurchase(
                            counts.map { com.campuseats.storage.PurchaseLine(it, null) }, unallocatedPaidCents, true,
                        )
                        if (split != null) rows = rows.map { row ->
                            val share = row.orderRowIndex?.let { split.getOrNull(it) }
                            if (share == null) row else row.copy(
                                priceText = com.campuseats.core.Money.formatYuanPlain(share.unitCents),
                                allocatedPaidCents = share.paidCents,
                                priceIsTotal = false,
                            )
                        }
                    }) { Text("确认按件均摊") }
                }
                val selected = batchRows()
                if (rows.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("商品清单", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "已选 ${selected.size} / ${rows.size} 件",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { rows = rows.map { it.copy(selected = selected.size != rows.size) } },
                            modifier = Modifier.testTag("pantry_import_select_all"),
                        ) { Text(if (selected.size == rows.size) "取消全选" else "全选") }
                    }
                }
                if (rows.isEmpty()) {
                    Text(
                        "选图后商品会显示在这里；也可以手动添加商品。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                rows.forEachIndexed { index, row ->
                    val expanded = index in expandedRows
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("pantry_import_row_$index"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = row.selected,
                                    onCheckedChange = { updateRow(index, row.copy(selected = it)) },
                                    modifier = Modifier.testTag("pantry_import_check_$index"),
                                )
                                FoodArtImage(
                                    FoodArtInput(
                                        item = row.name,
                                        merchantId = merchantId?.takeIf { it.isNotBlank() },
                                        recognizedSpec = row.recognizedSpec,
                                    ),
                                    Modifier.padding(end = 8.dp).size(40.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        row.name.ifBlank { "未命名商品" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (row.name.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    )
                                    val stockedLabel = row.alreadyStockedQuantity
                                        ?.takeIf { it > 0 }
                                        ?.let { " · 已入库 $it ${row.unit.ifBlank { "份" }}" } ?: ""
                                    val qtyInt = row.quantityText.trim().toIntOrNull() ?: 0
                                    val purchasedInt = row.purchasedText.ifBlank { row.quantityText }.trim().toIntOrNull() ?: qtyInt
                                    val parsedCents = Money.parseYuanToCents(row.priceText)
                                    val priceLabel = when {
                                        row.priceText.isBlank() -> "未填写价格"
                                        row.priceIsTotal -> "总价 ¥${row.priceText}"
                                        parsedCents != null && purchasedInt > 1 && parsedCents <= Long.MAX_VALUE / purchasedInt ->
                                            "单价 ¥${row.priceText} · 计入支出 ${Money.formatYuan(parsedCents * purchasedInt)}"
                                        else -> "¥${row.priceText}"
                                    }
                                    Text(
                                        "${row.quantityText.ifBlank { "0" }} ${row.unit.ifBlank { "件" }} · $priceLabel$stockedLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        rows = rows.filterIndexed { i, _ -> i != index }
                                        expandedRows = emptySet()
                                    },
                                    modifier = Modifier.testTag("pantry_import_remove_$index"),
                                ) { Text("删除") }
                            }

                            @Composable
                            fun field(label: String, tag: String, text: String, change: (String) -> PantryImportRow) {
                                OutlinedTextField(
                                    value = text,
                                    onValueChange = { updateRow(index, change(it)); error = null },
                                    label = { Text(label) }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = when (tag) {
                                        "qty", "reminder", "life", "purchased" -> KeyboardType.Number
                                        "price" -> KeyboardType.Decimal
                                        else -> KeyboardType.Text
                                    }),
                                    modifier = Modifier.fillMaxWidth().testTag(if (manual && tag == "name" && index == 0) "pantry_name_input" else "pantry_import_${tag}_$index"),
                                )
                            }

                            field("商品名称", "name", row.name) { row.copy(name = it, recognizedSpec = null) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = row.quantityText,
                                    onValueChange = { updateRow(index, row.withQuantityText(it)); error = null },
                                    label = { Text("入库数量") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f).testTag("pantry_import_qty_$index"),
                                )
                                OutlinedTextField(
                                    value = row.unit,
                                    onValueChange = { updateRow(index, row.copy(unit = it)); error = null },
                                    label = { Text("单位") }, singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("pantry_import_unit_$index"),
                                )
                            }
                            field(if (row.priceIsTotal) "商品总价（元）" else "单价（元）", "price", row.priceText) {
                                row.copy(priceText = it, allocatedPaidCents = null)
                            }
                            // 购买总份数直接决定总价如何折算单价，或订单锁定口径；放在主表单而不是收进存放设置。
                            if (orderMerchantId != null && row.purchasedText.isNotEmpty()) {
                                Text(
                                    "订单购入数量：${row.purchasedText} ${row.unit}（整单份数，用于折算单价，不可在这里改）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (row.priceIsTotal || row.purchasedText.isNotEmpty()) {
                                field("购买总份数", "purchased", row.purchasedText) { row.copy(purchasedText = it, allocatedPaidCents = null) }
                                Text(
                                    "整单买了多少份；全入库时与入库数量相同，只入库一部分时按整单份数算单价",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = {
                                val count = row.purchasedText.ifBlank { row.quantityText }.toIntOrNull()
                                val price = com.campuseats.core.Money.parseYuanToCents(row.priceText)
                                if (count == null || count <= 0 || (price == null && row.priceText.isNotBlank()) ||
                                    (price != null && (price < 0 || (!row.priceIsTotal && price > Long.MAX_VALUE / count)))
                                ) {
                                    error = "请先核对购入数量和价格"
                                } else {
                                    val converted = price?.let {
                                        if (row.priceIsTotal) it / count + if ((it % count) * 2 >= count) 1 else 0
                                        else it * count
                                    }
                                    updateRow(index, row.copy(
                                        priceIsTotal = !row.priceIsTotal, purchasedText = count.toString(),
                                        priceText = com.campuseats.core.Money.formatYuanPlain(converted),
                                    ))
                                }
                            }) { Text(if (row.priceIsTotal) "按单价填写" else "按商品总价填写") }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    enabled = (row.quantityText.toIntOrNull() ?: 0) > 1,
                                    onClick = {
                                        updateRow(index, row.withQuantityText(((row.quantityText.toIntOrNull() ?: 1) - 1).toString()))
                                        error = null
                                    },
                                    modifier = Modifier.testTag("pantry_import_minus_$index"),
                                ) { Text("− 减少") }
                                TextButton(
                                    enabled = (row.quantityText.toIntOrNull() ?: 0) < Int.MAX_VALUE,
                                    onClick = {
                                        updateRow(index, row.withQuantityText(((row.quantityText.toIntOrNull() ?: 0) + 1).toString()))
                                        error = null
                                    },
                                    modifier = Modifier.testTag("pantry_import_plus_$index"),
                                ) { Text("＋ 增加") }
                            }
                            TextButton(
                                onClick = {
                                    expandedRows = if (expanded) expandedRows - index else expandedRows + index
                                },
                                modifier = Modifier.testTag("pantry_import_details_$index"),
                            ) { Text(if (expanded) "收起存放和提醒设置" else "存放、日期和提醒设置") }

                            if (expanded) {
                                field("保质期（从生产日算）", "life", row.life) { row.copy(life = it, expiresOn = null) }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(false, true).forEach { months ->
                                        FilterChip(
                                            selected = row.months == months,
                                            onClick = { updateRow(index, row.copy(months = months)) },
                                            label = { Text(if (months) "月" else "天") },
                                        )
                                    }
                                }
                                field("提前提醒天数", "reminder", row.reminder) { row.copy(reminder = it) }
                                field("备注", "note", row.note) { row.copy(note = it) }
                                Text("存放位置", style = MaterialTheme.typography.labelMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PantryStorageType.entries.forEach { option ->
                                        FilterChip(
                                            selected = row.storageType == option,
                                            onClick = { updateRow(index, row.copy(storageType = option)) },
                                            label = { Text(option.displayName) },
                                            modifier = Modifier.testTag("pantry_import_storage_${index}_${option.name}"),
                                        )
                                    }
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PantryDateButton(
                                        label = "生产日期",
                                        epochDay = row.producedOn,
                                        onClick = { datePicker = RowDateTarget(index, PantryDateTarget.PRODUCED) },
                                        onClear = { updateRow(index, row.copy(producedOn = null)) },
                                        tag = "pantry_import_produced_$index",
                                        clearTag = "pantry_import_produced_clear_$index",
                                    )
                                    PantryDateButton(
                                        label = "到期日",
                                        epochDay = row.expiresOn,
                                        onClick = { datePicker = RowDateTarget(index, PantryDateTarget.EXPIRES) },
                                        onClear = { updateRow(index, row.copy(expiresOn = null)) },
                                        tag = "pantry_import_expires_$index",
                                        clearTag = "pantry_import_expires_clear_$index",
                                    )
                                }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = {
                        rows = rows + PantryImportRow(
                            name = "",
                            quantityText = "1",
                            unit = "份",
                            priceText = "",
                            storageType = PantryStorageType.FRIDGE,
                        )
                    },
                    modifier = Modifier.testTag("pantry_import_add_row"),
                ) { Text("＋ 添加商品") }

                if (selected.isNotEmpty()) {
                    Text("批量设置（作用于勾选商品）", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PantryStorageType.entries.forEach { option ->
                            FilterChip(
                                selected = batchRows().all { it.storageType == option },
                                onClick = { applyBatchStorage(option) },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("pantry_import_batch_storage_${option.name}"),
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PantryDateButton(
                            label = "生产日期",
                            epochDay = batchRows().map { it.producedOn }.distinct().singleOrNull(),
                            onClick = { datePicker = RowDateTarget(null, PantryDateTarget.PRODUCED) },
                            onClear = { rows = rows.map { if (it.selected) it.copy(producedOn = null) else it } },
                            tag = "pantry_import_batch_produced",
                            clearTag = "pantry_import_batch_produced_clear",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PantryDateButton(
                            label = "到期日",
                            epochDay = batchRows().map { it.expiresOn }.distinct().singleOrNull(),
                            onClick = { datePicker = RowDateTarget(null, PantryDateTarget.EXPIRES) },
                            onClear = { rows = rows.map { if (it.selected) it.copy(expiresOn = null) else it } },
                            tag = "pantry_import_batch_expires",
                            clearTag = "pantry_import_batch_expires_clear",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !submitted && !scanBusy && rows.any { it.selected },
                onClick = ::submit,
                modifier = Modifier.testTag(when {
                    manual -> "pantry_save_button"
                    orderMerchantId != null -> "import_order_confirm"
                    else -> "pantry_import_confirm"
                }),
            ) { Text(if (submitted) "入库中…" else "确认入库") }
        },
        dismissButton = {
            TextButton(enabled = !submitted, onClick = onDismiss, modifier = Modifier.testTag("pantry_import_cancel")) {
                Text("取消")
            }
        },
    )
}
