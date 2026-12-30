package com.campuseats.ui.groupbuy

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.campuseats.CampusEatsApplication
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.Money
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEntryDisabledReason
import com.campuseats.delivery.DeliveryEtaEstimator
import com.campuseats.delivery.DistanceTier
import com.campuseats.order.OrderPrefill
import com.campuseats.order.OrderRecognition
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.MAX_ORDER_IMAGES
import com.campuseats.storage.OrderQuantityHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class OrderEditorItemRow(
    val name: String = "",
    val quantity: String = "1",
    val price: String = "",
    val quantityExplicit: Boolean = false,
) {
    val hasContent get() = name.isNotBlank() || price.isNotBlank()
    val key get() = name.trim().lowercase() to price

    fun toItem(): GroupBuyOrderItem = GroupBuyOrderItem(
        name = name.trim(),
        quantity = quantity.trim().toIntOrNull()?.coerceAtLeast(1) ?: 1,
        unitPriceCents = Money.parseYuanToCents(price) ?: 0L,
    )
}

internal class OrderEditorFields(existing: GroupBuyOrder?) {
    var rows by mutableStateOf(
        existing?.items?.map {
            OrderEditorItemRow(it.name, it.quantity.toString(), Money.formatYuanPlain(it.unitPriceCents), quantityExplicit = true)
        }.orEmpty().ifEmpty { listOf(OrderEditorItemRow()) }
    )
    var totalText by mutableStateOf(existing?.totalPaidCents?.let { Money.formatYuanPlain(it) }.orEmpty())
    var shipDateEpochDay by mutableStateOf(existing?.shipDateEpochDay)
    var courier by mutableStateOf(existing?.courier)
    var origin by mutableStateOf(existing?.origin.orEmpty())
    var rawOcrText by mutableStateOf<String?>(null)
    var showRawOcr by mutableStateOf(false)
    var scanStatusHint by mutableStateOf<String?>(null)
    var imageHint by mutableStateOf<String?>(null)

    fun applyPrefill(prefill: OrderPrefill, append: Boolean = false): Int {
        val existingRows = if (append) rows.filter { it.hasContent } else emptyList()
        val preserve = existingRows.isNotEmpty()
        val keys = existingRows.mapTo(mutableSetOf()) { it.key }
        val added = prefill.items.map {
            OrderEditorItemRow(it.name, it.quantity.toString(), Money.formatYuanPlain(it.unitPriceCents), quantityExplicit = true)
        }.filter { !append || keys.add(it.key) }
        if (prefill.items.isNotEmpty()) rows = existingRows + added

        if (!preserve || totalText.isBlank()) {
            prefill.totalPaidCents?.let { totalText = Money.formatYuanPlain(it) }
        }
        if (!preserve || shipDateEpochDay == null) prefill.shipDateEpochDay?.let { shipDateEpochDay = it }
        if (!preserve || courier == null) prefill.courier?.let { courier = it }
        if (!preserve || origin.isBlank()) prefill.origin?.let { origin = it }
        return added.size
    }

    fun applyRecognition(result: OrderRecognition) {
        rawOcrText = result.rawText
        showRawOcr = result.aiPrefill == null && result.rawText.isNotBlank()
        val prefill = result.aiPrefill ?: result.offline
        val hadRows = rows.any { it.hasContent }
        val fillsFields = (totalText.isBlank() && prefill.totalPaidCents != null) ||
            (shipDateEpochDay == null && prefill.shipDateEpochDay != null) ||
            (courier == null && prefill.courier != null) ||
            (origin.isBlank() && !prefill.origin.isNullOrBlank())
        val added = applyPrefill(prefill, append = true)
        if (prefill.items.isEmpty() && prefill.totalPaidCents == null && prefill.shipDateEpochDay == null &&
            prefill.courier == null && prefill.origin.isNullOrBlank()
        ) {
            imageHint = result.fallbackHint ?: "未识别到订单字段，请手动补充"
            return
        }
        scanStatusHint = when {
            !hadRows -> result.fallbackHint ?: "已识别并填充订单信息，请核对"
            added == 0 && !fillsFields -> "未发现新商品（已自动去重），请核对"
            else -> "已追加 $added 项商品，请核对"
        }
    }
}

@Composable
internal fun OrderEditorItems(fields: OrderEditorFields, resolvedRows: List<OrderEditorItemRow> = fields.rows) {
    var rows by fields::rows
    var showRawOcr by fields::showRawOcr
    fields.rawOcrText?.takeIf { it.isNotBlank() }?.let { raw ->
        TextButton(
            onClick = { showRawOcr = !showRawOcr },
            modifier = Modifier.testTag("order_toggle_raw_ocr"),
        ) {
            Text(if (showRawOcr) "收起识别原文" else "展开 OCR 原文")
        }
        if (showRawOcr) {
            Text(
                raw,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("order_raw_ocr"),
            )
        }
    }

    Text("商品明细", style = MaterialTheme.typography.labelMedium)
    resolvedRows.forEachIndexed { index, row ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = row.name,
                onValueChange = { value ->
                    rows = rows.toMutableList().also { it[index] = it[index].copy(name = value) }
                },
                label = { Text("品名", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("order_item_name_$index"),
            )
            OutlinedTextField(
                value = row.quantity,
                onValueChange = { value ->
                    rows = rows.toMutableList().also { it[index] = it[index].copy(quantity = value, quantityExplicit = true) }
                },
                label = { Text("数量", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("order_item_qty_$index"),
            )
            OutlinedTextField(
                value = row.price,
                onValueChange = { value ->
                    rows = rows.toMutableList().also { it[index] = it[index].copy(price = value) }
                },
                label = { Text("单价", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("order_item_price_$index"),
            )
            if (rows.size > 1) {
                IconButton(
                    onClick = { rows = rows.toMutableList().also { it.removeAt(index) } },
                    modifier = Modifier.testTag("order_remove_item_$index"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "删除商品", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    TextButton(
        onClick = { rows = rows + OrderEditorItemRow() },
        modifier = Modifier.testTag("order_add_item"),
    ) {
        Text("＋ 添加商品")
    }
}

/**
 * 新建 / 编辑一笔「跟团订单」：商品明细、实付总价、发货日期、快递类型与发货地。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GroupBuyOrderEditorDialog(
    activityId: String,
    existing: GroupBuyOrder?,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    defaultDestinationProvince: String? = null,
    photoPort: MealPhotoPort? = null,
    recognition: OrderRecognitionService? = null,
    /** 智能捕获路由已识别出的订单预填；为空时保持既有手动截图识别流程。 */
    initialPrefill: OrderPrefill? = null,
    aiConfigured: Boolean = false,
    visionDecision: VisionDecision? = null,
    onOpenAiSettings: () -> Unit = {},
    onDismissVisionEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (GroupBuyOrderDraft) -> Unit,
    onDelete: ((GroupBuyOrder) -> Unit)? = null,
    quantityHistory: OrderQuantityHistory? = null,
    merchantId: String? = null,
) {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()

    val app = LocalContext.current.applicationContext as? CampusEatsApplication
    val history = if (existing != null || (activityId.isBlank() && merchantId.isNullOrBlank())) {
        null
    } else quantityHistory ?: app?.let { application ->
        remember(application) {
            val container = application.container
            combine(
                container.groupBuyOrderRepository.observeOrders(),
                container.groupBuyRepository.observeActivities(),
            ) { orders, activities ->
                OrderQuantityHistory(orders, activities.associate { activity -> activity.id to activity.merchantId })
            }.catch {
                emit(OrderQuantityHistory(emptyList(), emptyMap()))
            }
        }.collectAsState(initial = null).value
    }

    val fields = remember(activityId, existing?.id) { OrderEditorFields(existing) }
    val rows = fields.rows
    var totalText by fields::totalText
    var shipDateEpochDay by fields::shipDateEpochDay
    var courier by fields::courier
    var origin by fields::origin
    var scanStatusHint by fields::scanStatusHint
    var imageHint by fields::imageHint
    var destinationProvince by remember(existing?.id) {
        mutableStateOf(existing?.destinationProvince ?: defaultDestinationProvince.orEmpty())
    }
    var distanceTierOverride by remember(existing?.id) { mutableStateOf(existing?.distanceTierOverride) }
    var etaStartEpochDay by remember(existing?.id) { mutableStateOf(existing?.etaStartEpochDay) }
    var etaEndEpochDay by remember(existing?.id) { mutableStateOf(existing?.etaEndEpochDay) }
    var etaManual by remember(existing?.id) { mutableStateOf(existing?.etaManuallyOverridden ?: false) }
    val requestCalendar = LocalCalendarPermission.current.rememberRequest()
    var calendarSyncEnabled by remember(existing?.id) { mutableStateOf(existing?.calendarSyncEnabled ?: true) }
    var showEtaPicker by remember { mutableStateOf(false) }
    var notes by remember(existing?.id) { mutableStateOf(existing?.notes.orEmpty()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val imagePaths = remember(existing?.id) {
        mutableStateListOf<String>().apply { addAll(existing?.orderImagePaths.orEmpty()) }
    }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var pendingRecognition by remember { mutableStateOf<OrderRecognition?>(null) }
    var confirmText by remember { mutableStateOf("") }
    var showVisionGuide by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialPrefill) {
        initialPrefill?.let { fields.applyPrefill(it, append = false) }
    }

    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || photoPort == null || recognition == null) return@rememberLauncherForActivityResult
        scope.launch {
            scanBusy = true
            imageHint = null
            scanStatusHint = null
            try {
                val saved = photoPort.importCompressed(uri.toString())
                if (saved == null) {
                    imageHint = "这张截图读取失败，换一张试试"
                    return@launch
                }
                if (imagePaths.size < MAX_ORDER_IMAGES) imagePaths.add(saved)
                val result = recognition.recognize(saved)
                    .getOrElse {
                        if (it is CancellationException) throw it
                        imageHint = when (it) {
                            is VisionEntryDisabledException ->
                                "AI 识图当前不可用，请去 AI 设置配置或手动填写"
                            else -> it.message ?: "识别失败"
                        }
                        return@launch
                    }
                fields.applyRecognition(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                scanBusy = false
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || photoPort == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = photoPort.importCompressed(uri.toString())
            when {
                saved == null -> imageHint = "这张图读取失败，换一张试试"
                imagePaths.size >= MAX_ORDER_IMAGES -> imageHint = "最多 $MAX_ORDER_IMAGES 张订单截图"
                else -> {
                    imagePaths.add(saved)
                    imageHint = null
                }
            }
        }
    }

    val autoTier = remember(origin, destinationProvince, distanceTierOverride) {
        distanceTierOverride ?: DeliveryEtaEstimator.tierOf(origin, destinationProvince)
    }
    val autoEta = remember(shipDateEpochDay, courier, autoTier) {
        val ship = shipDateEpochDay
        val type = courier
        if (ship != null && type != null && autoTier != null) {
            DeliveryEtaEstimator.estimate(ship, type, autoTier)
        } else {
            null
        }
    }
    val effectiveEtaStart = if (etaManual) etaStartEpochDay else autoEta?.startEpochDay
    val effectiveEtaEnd = if (etaManual) etaEndEpochDay else autoEta?.endEpochDay

    // 手填和截图识别的数量保存在原行，历史建议只用于展示和确认。
    val resolvedRows = remember(rows, history, activityId, merchantId) {
        rows.map { row ->
            if (row.quantityExplicit) row else row.copy(
                quantity = history?.quantity(activityId, row.name, merchantId)?.toString() ?: "1",
            )
        }
    }
    val autoTotalCents = resolvedRows.sumOf { it.toItem().subtotalCents }

    if (showVisionGuide) {
        val reason = (visionDecision as? VisionDecision.EntryDisabled)?.reason
            ?: VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (existing == null) "记录跟团订单" else "编辑跟团订单", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (recognition != null && photoPort != null && visionDecision !is VisionDecision.EntryHidden) {
                    val entryDisabled = visionDecision is VisionDecision.EntryDisabled
                    OutlinedButton(
                        onClick = {
                            if (entryDisabled || visionDecision == null) showVisionGuide = true
                            else pickScreenshot.launch("image/*")
                        },
                        enabled = !scanBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("order_scan_screenshot"),
                    ) {
                        if (scanBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            when {
                                scanBusy -> "识别中…"
                                entryDisabled -> "识图暂不可用，点击查看配置"
                                else -> "从截图识别订单"
                            }
                        )
                    }
                    if (scanBusy) {
                        Text(
                            "正在识别订单截图，请稍候…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("order_scan_busy_hint"),
                        )
                    }
                    scanStatusHint?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("order_scan_status"),
                        )
                    }
                    imageHint?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("order_scan_error"),
                        )
                    }
                    when (visionDecision) {
                        is VisionDecision.EntryDisabled -> {
                            Text(
                                visionDecision.reason.disabledMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = { showVisionGuide = true },
                                modifier = Modifier.testTag("order_open_ai_settings"),
                            ) { Text("去 AI 设置配置") }
                        }
                        null, VisionDecision.EntryHidden, is VisionDecision.DirectUpload -> Unit
                    }
                }

                if (photoPort != null) {
                    Text(
                        "订单截图（${imagePaths.size}/$MAX_ORDER_IMAGES，仅存本机）",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        imagePaths.forEachIndexed { index, path ->
                            AssistChip(
                                onClick = { previewPath = path },
                                label = { Text("图 ${index + 1}") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "移除第 ${index + 1} 张图",
                                        modifier = Modifier
                                            .size(14.dp)
                                            .testTag("order_image_delete_$index")
                                            .clickable { imagePaths.removeAt(index) },
                                    )
                                },
                                modifier = Modifier.testTag("order_image_$index"),
                            )
                        }
                        if (imagePaths.size < MAX_ORDER_IMAGES) {
                            OutlinedButton(
                                onClick = { pickPhoto.launch("image/*") },
                                modifier = Modifier.testTag("order_add_photo"),
                            ) {
                                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("添加")
                            }
                        }
                    }
                    if (recognition == null || photoPort == null || visionDecision is VisionDecision.EntryHidden) {
                        imageHint?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                OrderEditorItems(fields, resolvedRows)

                OutlinedTextField(
                    value = totalText,
                    onValueChange = { totalText = it },
                    label = { Text("实付总价（元）") },
                    placeholder = { Text("自动汇总 ${Money.formatYuanPlain(autoTotalCents)}") },
                    supportingText = { Text("商品清单自动汇总 ${Money.formatYuan(autoTotalCents)}，手改后以手改价为准") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("order_total_input"),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier.testTag("order_ship_date"),
                    ) {
                        Text(
                            shipDateEpochDay?.let {
                                "发货日 " + LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("M/d"))
                            } ?: "选择发货日期（可选）"
                        )
                    }
                    if (shipDateEpochDay != null) {
                        TextButton(
                            onClick = { shipDateEpochDay = null },
                            modifier = Modifier.testTag("order_ship_date_clear"),
                        ) { Text("×") }
                    }
                }

                Text("快递类型", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CourierType.entries.forEach { type ->
                        FilterChip(
                            selected = courier == type,
                            onClick = { courier = if (courier == type) null else type },
                            label = { Text(type.displayName) },
                            modifier = Modifier.testTag("order_courier_${type.name}"),
                        )
                    }
                }

                OutlinedTextField(
                    value = origin,
                    onValueChange = { origin = it },
                    label = { Text("发货地（城市或省份）") },
                    placeholder = { Text("如：杭州 / 广州天河 / 浙江") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("order_origin"),
                )

                OutlinedTextField(
                    value = destinationProvince,
                    onValueChange = { destinationProvince = it },
                    label = { Text("收货省份（默认来自我的设置）") },
                    placeholder = { Text("如：广东") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("order_dest_province"),
                )

                Text("距离档位", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = distanceTierOverride == null,
                        onClick = { distanceTierOverride = null },
                        label = { Text("自动判断") },
                        modifier = Modifier.testTag("order_distance_auto"),
                    )
                    DistanceTier.entries.forEach { tier ->
                        FilterChip(
                            selected = distanceTierOverride == tier,
                            onClick = { distanceTierOverride = tier },
                            label = { Text(tier.displayName) },
                            modifier = Modifier.testTag("order_distance_${tier.name}"),
                        )
                    }
                }

                Text(
                    text = when {
                        effectiveEtaStart == null ->
                            "预计收货：补全发货日、快递类型与距离后可自动推演"
                        etaManual ->
                            "预计收货（手动）：${etaLabel(effectiveEtaStart, effectiveEtaEnd)}"
                        else ->
                            "预计收货（${autoTier?.displayName ?: "自动"}）：${etaLabel(effectiveEtaStart, effectiveEtaEnd)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("order_eta_text"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { showEtaPicker = true },
                        modifier = Modifier.testTag("order_eta_pick"),
                    ) { Text("手动设置预计收货日") }
                    if (etaManual) {
                        TextButton(
                            onClick = {
                                etaManual = false
                                etaStartEpochDay = null
                                etaEndEpochDay = null
                            },
                            modifier = Modifier.testTag("order_eta_reset"),
                        ) { Text("恢复自动推演") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("同步预计收货到系统日历", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = calendarSyncEnabled,
                        onCheckedChange = { enabled ->
                            if (!enabled) calendarSyncEnabled = false
                            else requestCalendar { granted ->
                                calendarSyncEnabled = granted
                                error = if (granted) null else CALENDAR_FAILURE
                            }
                        },
                        modifier = Modifier.testTag("order_calendar_sync"),
                    )
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("订单备注（可选）") },
                    placeholder = { Text("如：吐司切 6 片 / 放自提柜") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("order_notes"),
                )

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val items = resolvedRows.map { it.toItem() }.filter { it.name.isNotEmpty() }
                    if (items.isEmpty()) {
                        error = "请至少填写一个商品品名"
                        return@TextButton
                    }
                    val typedTotal = Money.parseYuanToCents(totalText)
                    val auto = items.sumOf { it.subtotalCents }
                    onSave(
                        GroupBuyOrderDraft(
                            id = existing?.id,
                            activityId = activityId,
                            items = items,
                            totalPaidCents = typedTotal?.takeIf { it != auto },
                            shipDateEpochDay = shipDateEpochDay,
                            courier = courier,
                            origin = origin,
                            destinationProvince = destinationProvince,
                            distanceTierOverride = distanceTierOverride,
                            etaStartEpochDay = effectiveEtaStart,
                            etaEndEpochDay = effectiveEtaEnd,
                            etaManuallyOverridden = etaManual,
                            calendarSyncEnabled = calendarSyncEnabled,
                            notes = notes,
                            orderImagePaths = imagePaths.toList(),
                            pickupPointId = existing?.pickupPointId,
                            pickupPointRaw = existing?.pickupPointRaw,
                        )
                    )
                },
                modifier = Modifier.testTag("order_save"),
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (existing != null && onDelete != null) {
                    TextButton(
                        onClick = { onDelete(existing) },
                        modifier = Modifier.testTag("order_delete"),
                    ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )

    if (showEtaPicker) {
        val initialMillis = (effectiveEtaStart?.let { LocalDate.ofEpochDay(it) } ?: today)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val etaState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showEtaPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        etaState.selectedDateMillis?.let { millis ->
                            val day = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                            etaStartEpochDay = day
                            etaEndEpochDay = day
                            etaManual = true
                        }
                        showEtaPicker = false
                    },
                    modifier = Modifier.testTag("order_eta_confirm"),
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showEtaPicker = false }) { Text("取消") } },
        ) {
            DatePicker(state = etaState)
        }
    }

    if (showDatePicker) {
        val initialMillis = (shipDateEpochDay?.let { LocalDate.ofEpochDay(it) } ?: today)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        dateState.selectedDateMillis?.let { millis ->
                            shipDateEpochDay = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("order_ship_date_confirm"),
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } },
        ) {
            DatePicker(state = dateState)
        }
    }

    previewPath?.let { path ->
        AlertDialog(
            onDismissRequest = { previewPath = null },
            title = { Text("订单截图预览") },
            text = {
                val bitmap = remember(path) {
                    runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "订单截图",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .testTag("order_image_preview"),
                    )
                } else {
                    Text("图片已不可读（可能被系统清理）")
                }
            },
            confirmButton = { TextButton(onClick = { previewPath = null }) { Text("关闭") } },
        )
    }

    pendingRecognition?.let { result ->
        AlertDialog(
            onDismissRequest = {
                pendingRecognition = null
                confirmText = ""
            },
            title = { Text("发送前脱敏确认") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "已在本机隐藏 ${result.redactedFieldCount} 处手机号 / 订单号 / 住址。请核对下面的文本，确认后才会发送给 AI 模型；取消不会发起任何外网请求。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        minLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .testTag("order_redacted_text"),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val text = confirmText.trim()
                        val target = result
                        pendingRecognition = null
                        confirmText = ""
                        if (text.isEmpty()) {
                            imageHint = "脱敏文案不能为空"
                        } else {
                            scope.launch {
                                scanBusy = true
                                recognition?.parseRedactedText(text)
                                    ?.onSuccess { fields.applyPrefill(it) }
                                    ?.onFailure { imageHint = it.message ?: "AI 解析失败，可先用手填" }
                                scanBusy = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("order_redacted_send"),
                ) { Text("发送给 AI") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingRecognition = null
                        confirmText = ""
                    },
                    modifier = Modifier.testTag("order_redacted_cancel"),
                ) { Text("取消") }
            },
        )
    }
}

private fun etaLabel(start: Long?, end: Long?): String {
    val formatter = DateTimeFormatter.ofPattern("M/d")
    val first = start?.let { LocalDate.ofEpochDay(it).format(formatter) } ?: return "待定"
    val last = end?.let { LocalDate.ofEpochDay(it).format(formatter) } ?: first
    return if (first == last) first else "$first–$last"
}
