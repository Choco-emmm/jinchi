package com.campuseats.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.capture.ContactExtractionCandidate
import com.campuseats.capture.ContactExtractionService
import com.campuseats.capture.ContactExtractionSaver
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantContact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactExtractionScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("从图文补充联系人") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ContactExtractionSection(container = container)
        }
    }
}

/**
 * 从老板发来的文字或截图提取联系方式候选，选择目标商家并核对后新增或明确更正已有联系人。
 * 取消不写入；不创建开团活动、群绑定或私聊监听。
 */
@Composable
fun ContactExtractionSection(
    container: AppContainer,
    initialText: String = "",
) {
    val scope = rememberCoroutineScope()
    val service = remember(container.l2Client) {
            ContactExtractionService(
                l2Client = container.l2Client,
                resolveVision = { container.visionEnvironmentResolver.current() },
                imageDataUrlProvider = { container.imageDataUrlProvider(it) },
            )
        }
    var inputText by remember { mutableStateOf(initialText) }
    var rawSource by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<ContactExtractionCandidate>>(emptyList()) }
    var included by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    var qrHint by remember { mutableStateOf(false) }
    var merchants by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var selectedMerchantId by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf<List<MerchantContact>>(emptyList()) }
    var selectedExistingId by remember { mutableStateOf<String?>(null) }

    fun applyResult(result: Result<com.campuseats.capture.ContactExtractionResult>) {
        result.onSuccess {
            candidates = it.candidates
            included = it.candidates.map { true }
            qrHint = it.hasQrHint
            rawSource = it.sourceText
            error = if (it.candidates.isEmpty()) "没有识别到有效联系方式，可手工补充候选，不会凭空填写。" else ""
            message = ""
        }.onFailure {
            error = it.message ?: "识别失败，请手工填写"
        }
    }

    LaunchedEffect(container) {
        runCatching { container.merchantRepository.observeMerchants().first() }
            .onSuccess { list ->
                merchants = list.map { it.merchant.id to it.merchant.name }
            }
    }

    LaunchedEffect(container, selectedMerchantId) {
        val id = selectedMerchantId
        existing = if (id == null) emptyList() else runCatching {
            container.merchantContactRepository.listForMerchant(id)
        }.getOrDefault(emptyList())
        selectedExistingId = null
    }

    val pickImage = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            busy = true
            error = ""
            scope.launch {
                try {
                    applyResult(service.analyzeImage(uri.toString()))
                } finally {
                    busy = false
                }
            }
        }
    }

    Text(
        "把老板发来的文字粘贴到下方，或选择一张截图识别。只需核对后选择目标商家与要保存的联系人；已有联系人不会被静默覆盖。粘贴的文字在本机提取，截图会发给你在 AI 设置中配置的视觉模型；不会创建开团活动、绑定发团来源或监听私聊。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    OutlinedTextField(
        value = inputText,
        onValueChange = { inputText = it },
        label = { Text("粘贴微信/电话/入群说明") },
        minLines = 3,
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("contact_extract_input"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                error = ""
                busy = true
                try {
                    applyResult(service.analyzeText(inputText))
                } finally {
                    busy = false
                }
            },
            enabled = !busy,
            modifier = Modifier.testTag("contact_extract_text_submit"),
        ) { Text("提取文字候选") }
        OutlinedButton(
            onClick = {
                pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            },
            enabled = !busy,
            modifier = Modifier.testTag("contact_extract_pick_image"),
        ) { Text("选择截图") }
        OutlinedButton(
            onClick = { pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            enabled = !busy,
            modifier = Modifier.testTag("contact_extract_pick_camera"),
        ) { Text("拍照") }
    }

    error.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    message.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    if (rawSource.isNotBlank() && candidates.isNotEmpty()) {
        Text("识别来源已保存在本页，可对照核对后手工修正。", style = MaterialTheme.typography.bodySmall)
    }
    if (qrHint) {
        Text(
            "材料提到二维码或扫码：文字候选如下；二维码图片请保存裁剪后的图片到商家联系人的二维码中，本页不会截取整张截图。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (candidates.isNotEmpty()) {
        Text("第一步：核对要保存的联系人", style = MaterialTheme.typography.titleMedium)
        candidates.forEachIndexed { index, candidate ->
            val checked = included.getOrElse(index) { true }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contact_extract_candidate_$index"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { value ->
                            included = included.mapIndexed { i, old -> if (i == index) value else old }
                        },
                        enabled = !busy,
                        modifier = Modifier.testTag("contact_extract_include_$index"),
                    )
                    Text(
                        "联系人候选 ${index + 1}" + if (checked) "（保存）" else "（不保存）",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                OutlinedTextField(
                    value = candidate.wechatId,
                    onValueChange = { value ->
                        candidates = candidates.mapIndexed { i, c ->
                            if (i == index) c.copy(wechatId = value) else c
                        }
                    },
                    label = { Text("微信号") },
                    singleLine = true,
                    enabled = !busy && checked,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("contact_extract_wechat_$index"),
                )
                OutlinedTextField(
                    value = candidate.phone,
                    onValueChange = { value ->
                        candidates = candidates.mapIndexed { i, c ->
                            if (i == index) c.copy(phone = value) else c
                        }
                    },
                    label = { Text("电话") },
                    singleLine = true,
                    enabled = !busy && checked,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("contact_extract_phone_$index"),
                )
                OutlinedTextField(
                    value = candidate.joinInstructions,
                    onValueChange = { value ->
                        candidates = candidates.mapIndexed { i, c ->
                            if (i == index) c.copy(joinInstructions = value) else c
                        }
                    },
                    label = { Text("入群说明") },
                    enabled = !busy && checked,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("contact_extract_instructions_$index"),
                )
                Text(
                    "手动修正后的内容仅保存在本页，点击下方保存才会写入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    candidates = candidates + ContactExtractionCandidate()
                    included = included + true
                },
                enabled = !busy,
                modifier = Modifier.testTag("contact_extract_add_candidate"),
            ) { Text("手工添加联系人") }
            OutlinedButton(
                onClick = {
                    candidates = emptyList()
                    included = emptyList()
                    inputText = ""
                    rawSource = ""
                    qrHint = false
                    selectedExistingId = null
                    error = ""
                    message = "已取消，未写入任何联系人。"
                },
                enabled = !busy,
                modifier = Modifier.testTag("contact_extract_cancel"),
            ) { Text("取消") }
        }

        Text("第二步：选择目标商家", style = MaterialTheme.typography.titleMedium)
        if (merchants.isEmpty()) {
            Text("本机暂无商家，请先添加商家后再保存。", style = MaterialTheme.typography.bodySmall)
        }
        merchants.forEach { (id, name) ->
            OutlinedButton(
                onClick = { selectedMerchantId = id },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contact_extract_merchant_$id"),
            ) {
                Text(if (selectedMerchantId == id) "已选目标商家：$name" else "目标商家：$name")
            }
        }

        val targetId = selectedMerchantId
        if (targetId != null) {
            if (existing.isNotEmpty()) {
                Text("该商家已有联系人（选择其一可明确更正，不选择则新增）", style = MaterialTheme.typography.titleSmall)
                existing.forEachIndexed { idx, contact ->
                    val label = buildString {
                        append("已有联系人 ${idx + 1}")
                        if (contact.wechatId.isNotBlank()) append(" · 微信 ${contact.wechatId}")
                        if (contact.phone.isNotBlank()) append(" · 电话 ${contact.phone}")
                    }
                    OutlinedButton(
                        onClick = {
                            selectedExistingId = if (selectedExistingId == contact.id) null else contact.id
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contact_extract_existing_${contact.id}"),
                    ) {
                        Text(if (selectedExistingId == contact.id) "将更正：$label" else label)
                    }
                }
            }
            candidates.forEachIndexed { index, candidate ->
                if (included.getOrElse(index) { true } && !candidate.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        val saved = ContactExtractionSaver.saveNew(
                                            container.merchantContactRepository,
                                            targetId,
                                            candidate,
                                            existing,
                                        )
                                        message = if (saved) "已补充联系人到目标商家。" else "已有相同联系人，未重复保存。"
                                        existing = container.merchantContactRepository.listForMerchant(targetId)
                                        if (saved) candidates = candidates.filterIndexed { i, _ -> i != index }
                                        included = included.filterIndexed { i, _ -> i != index }
                                        selectedExistingId = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        error = failure.message ?: "保存失败，请稍后重试"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.testTag("contact_extract_save_new_$index"),
                        ) { Text("新增为联系人 ${index + 1}") }
                        val chosen = existing.firstOrNull { it.id == selectedExistingId }
                        if (chosen != null) {
                            OutlinedButton(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            val saved = ContactExtractionSaver.correctExisting(
                                                container.merchantContactRepository,
                                                chosen,
                                                candidate,
                                            )
                                            message = if (saved) "已更正所选已有联系人，其他联系人保持不变。" else "候选为空，未保存。"
                                            existing = container.merchantContactRepository.listForMerchant(targetId)
                                            if (saved) candidates = candidates.filterIndexed { i, _ -> i != index }
                                            included = included.filterIndexed { i, _ -> i != index }
                                            selectedExistingId = null
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Exception) {
                                            error = failure.message ?: "保存失败，请稍后重试"
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.testTag("contact_extract_correct_existing_$index"),
                            ) { Text("更正所选已有联系人") }
                        }
                    }
                }
            }
            if (candidates.isEmpty()) {
                Text("候选已处理完毕。保存后可到商家详情查看。", style = MaterialTheme.typography.bodySmall)
            }
        }
    } else if (rawSource.isBlank()) {
        Text(
            "还没有提取结果。提取后只会展示候选，不会自动保存。",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}