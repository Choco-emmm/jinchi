package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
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
import com.campuseats.campus.CampusListService
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.ContactReportStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private enum class ReportKind(val label: String) {
    STOP_SHARING("商家要求停止分享联系方式"),
    CORRECTION("普通资料纠错或补充"),
}

private data class CatalogMerchant(val id: String, val name: String, val hasContacts: Boolean)
private data class CatalogWork(
    val id: String,
    val name: String,
    val school: String,
    val campus: String,
    val author: String,
    val merchants: List<CatalogMerchant>,
)

private data class ReportSummary(
    val id: String,
    val receiptToken: String = "",
    val status: ContactReportStatus,
    val actionError: String = "",
    val workName: String = "",
    val school: String = "",
    val campus: String = "",
    val merchantName: String = "",
    val claim: String = "",
    val targetField: String = "",
    val reason: String = "",
    val nextStep: String = "",
    val supplementCount: Int = 0,
    val supplementError: String = "",
)

private fun JsonObject.str(key: String, default: String = ""): String =
    this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() } ?: default

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactReportScreen(
    service: CampusListService,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("商家停止分享请求") },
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
            ContactReportSection(service = service)
        }
    }
}

/**
 * 商家按作品与条目提交停止分享请求，并凭受理编号与回执码查询进度或补充材料。
 * 仅用于联系方式停止分享；普通资料纠错引导回商家详情向作者反馈。访客即可使用，无需作者登录。
 */
@Composable
fun ContactReportSection(service: CampusListService) {
    val scope = rememberCoroutineScope()
    var works by remember { mutableStateOf<List<CatalogWork>>(emptyList()) }
    var catalogLoading by remember { mutableStateOf(true) }
    var catalogError by remember { mutableStateOf("") }
    var selectedWorkId by remember { mutableStateOf<String?>(null) }
    var selectedMerchantId by remember { mutableStateOf<String?>(null) }

    var kind by remember { mutableStateOf(ReportKind.STOP_SHARING) }
    var reporterName by remember { mutableStateOf("") }
    var reporterContact by remember { mutableStateOf("") }
    var claim by remember { mutableStateOf("") }
    var evidence by remember { mutableStateOf("") }
    var submitError by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf<ReportSummary?>(null) }

    var lookupId by remember { mutableStateOf("") }
    var lookupToken by remember { mutableStateOf("") }
    var lookupError by remember { mutableStateOf("") }
    var lookupBusy by remember { mutableStateOf(false) }
    var lookupResult by remember { mutableStateOf<ReportSummary?>(null) }
    var supplementNote by remember { mutableStateOf("") }
    var supplementBusy by remember { mutableStateOf(false) }
    var supplementError by remember { mutableStateOf("") }

    LaunchedEffect(service) {
        catalogLoading = true
        catalogError = ""
        runCatching { service.post("catalog", JsonObject(emptyMap()), null) }
            .onSuccess { response ->
                val parsed = runCatching {
                    response["works"]?.jsonArray?.mapNotNull { element ->
                        val obj = element.jsonObject
                        val id = obj.str("id")
                        val name = obj.str("name")
                        if (id.isBlank() || name.isBlank()) return@mapNotNull null
                        val merchants = obj["merchants"]?.takeIf { it is JsonArray }?.jsonArray
                            ?.mapNotNull { merchantElement ->
                                val merchant = merchantElement.jsonObject
                                val merchantId = merchant.str("id")
                                val merchantName = merchant.str("name")
                                if (merchantId.isBlank() || merchantName.isBlank()) return@mapNotNull null
                                CatalogMerchant(
                                    id = merchantId,
                                    name = merchantName,
                                    hasContacts = merchant["hasContacts"]?.let {
                                        runCatching { it.jsonPrimitive.contentOrNull == "true" }.getOrNull()
                                    } ?: false,
                                )
                            }.orEmpty()
                        CatalogWork(
                            id = id,
                            name = name,
                            school = obj.str("school"),
                            campus = obj.str("campus"),
                            author = obj.str("author"),
                            merchants = merchants,
                        )
                    }.orEmpty()
                }.getOrElse {
                    catalogError = "无法读取在线清单，请稍后重试"
                    emptyList()
                }
                works = parsed
            }
            .onFailure {
                catalogError = "无法读取在线清单，请稍后重试"
            }
        catalogLoading = false
    }

    fun parseReport(response: JsonObject, receiptToken: String? = null): ReportSummary = ReportSummary(
        id = response.str("id"),
        receiptToken = receiptToken ?: response.str("receiptToken"),
        status = ContactReportStatus.fromWire(response.str("status", "submitted")),
        actionError = response.str("error"),
        workName = response.str("workName"),
        school = response.str("school"),
        campus = response.str("campus"),
        merchantName = response.str("merchantName"),
        claim = response.str("claim"),
        targetField = response.str("targetField"),
        reason = response.str("reason"),
        nextStep = response.str("nextStep"),
        supplementCount = response["supplementCount"]?.let {
            runCatching { it.jsonPrimitive.contentOrNull?.toIntOrNull() }.getOrNull()
        } ?: 0,
    )

    Text(
        "若您是商家经营者，可在这里选择在线清单与对应商家，要求停止公开分享您的联系方式。提交后由管理员核实；核实确认后会立即停止所选单项联系方式的在线分发，但不会自动下架整份作品。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // 第一步：选清单
    Text("第一步：选择清单", style = MaterialTheme.typography.titleMedium)
    if (catalogLoading) {
        Text("正在读取在线清单…", style = MaterialTheme.typography.bodySmall)
    }
    catalogError.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    if (!catalogLoading && catalogError.isBlank() && works.isEmpty()) {
        Text("暂无在线清单。", style = MaterialTheme.typography.bodySmall)
    }
    works.forEach { work ->
        val selected = selectedWorkId == work.id
        OutlinedButton(
            onClick = {
                selectedWorkId = work.id
                selectedMerchantId = null
                submitError = ""
            },
            enabled = selectedMerchantId == null && !submitting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("report_work_${work.id}"),
        ) {
            val details = listOf(work.school, work.campus).filter { it.isNotBlank() }.joinToString(" ")
            Text(
                buildString {
                    append(work.name)
                    if (details.isNotBlank()) append(" · $details")
                    if (work.author.isNotBlank()) append(" · ${work.author}")
                },
            )
        }
        if (selected && selectedMerchantId == null) {
            val workMerchants = work.merchants
            if (workMerchants.isEmpty()) {
                Text("这份清单暂无商家条目。", style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    "第二步：选择要求停止分享的商家",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                workMerchants.forEach { merchant ->
                    OutlinedButton(
                        onClick = { selectedMerchantId = merchant.id },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("report_merchant_${merchant.id}"),
                    ) {
                        Text(merchant.name + if (merchant.hasContacts) " · 含联系方式" else " · 暂无联系方式")
                    }
                }
            }
        }
    }

    val work = works.firstOrNull { it.id == selectedWorkId }
    val merchant = work?.merchants?.firstOrNull { it.id == selectedMerchantId }
    if (work != null && merchant != null) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "第三步：填写停止分享请求",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "清单：${work.name} · 商家：${merchant.name}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text("请选择事项类型", style = MaterialTheme.typography.titleSmall)
            ReportKind.entries.forEach { option ->
                OutlinedButton(
                    onClick = {
                        kind = option
                        submitError = ""
                    },
                    enabled = !submitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_kind_${option.name.lowercase()}"),
                ) {
                    Text(option.label)
                }
            }

            if (kind == ReportKind.CORRECTION) {
                Text(
                    "普通资料纠错不进入举报流程。请在今吃打开对应商家详情，向清单作者发送纠错或补充建议。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "提交后会生成受理编号和仅本次显示的查询回执码，请妥善保存。管理员不会向清单作者透露您的身份、联系方式或举证材料。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = reporterName,
                    onValueChange = { reporterName = it },
                    label = { Text("您的称呼") },
                    singleLine = true,
                    enabled = !submitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_name"),
                )
                OutlinedTextField(
                    value = reporterContact,
                    onValueChange = { reporterContact = it },
                    label = { Text("您的联系方式（仅供管理员核实）") },
                    singleLine = true,
                    enabled = !submitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_contact"),
                )
                OutlinedTextField(
                    value = claim,
                    onValueChange = { claim = it },
                    label = { Text("停止分享说明（与商家的关系及请求原因）") },
                    enabled = !submitting,
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_claim"),
                )
                OutlinedTextField(
                    value = evidence,
                    onValueChange = { evidence = it },
                    label = { Text("证明材料说明（如营业执照、微信归属证明等）") },
                    enabled = !submitting,
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_evidence"),
                )
                submitError.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        if (submitting) return@Button
                        submitting = true
                        submitError = ""
                        scope.launch {
                            try {
                                val response = service.post(
                                    "reports/submit",
                                    buildJsonObject {
                                        put("workId", work.id)
                                        put("entryId", merchant.id)
                                        put("kind", "stop_sharing")
                                        put("source", "app")
                                        put("reporterName", reporterName.trim())
                                        put("reporterContact", reporterContact.trim())
                                        put("claim", claim.trim())
                                        put("evidence", evidence.trim())
                                    },
                                    null,
                                )
                                val saved = parseReport(response)
                                submitted = saved
                                lookupId = saved.id
                                lookupToken = saved.receiptToken
                                lookupError = ""
                                lookupResult = saved
                                supplementError = ""
                                supplementNote = ""
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: CampusServiceError) {
                                submitError = when (failure.status) {
                                    400 -> "请完整填写称呼、联系方式、说明与至少一项证明材料"
                                    404 -> "清单或商家已下架，请刷新后重试"
                                    else -> "暂时无法连接同校清单服务，请稍后重试"
                                }
                            } catch (_: Exception) {
                                submitError = "暂时无法连接同校清单服务，请稍后重试"
                            } finally {
                                submitting = false
                            }
                        }
                    },
                    enabled = !submitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_submit"),
                ) {
                    Text(if (submitting) "提交中…" else "提交停止分享请求")
                }
            }
        }
    }

    if (merchant != null && kind == ReportKind.STOP_SHARING && submitted != null) {
        Text(
            "${submitted!!.status.label}：受理编号 ${submitted!!.id}。查询回执码仅显示在本页输入框，请保存后再离开。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }

    Text("查询举报进度 / 补充材料", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = lookupId,
        onValueChange = { lookupId = it },
        label = { Text("受理编号") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("report_lookup_id"),
    )
    OutlinedTextField(
        value = lookupToken,
        onValueChange = { lookupToken = it },
        label = { Text("查询回执码") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("report_lookup_token"),
    )
    lookupError.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Button(
        onClick = {
            if (lookupBusy) return@Button
            lookupBusy = true
            lookupError = ""
            scope.launch {
                try {
                    val response = service.post(
                        "reports/status",
                        buildJsonObject { put("id", lookupId.trim()) },
                        lookupToken.trim(),
                    )
                    lookupResult = parseReport(response)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: CampusServiceError) {
                    lookupResult = null
                    lookupError = if (failure.status == 401 || failure.status == 403) {
                        "受理编号或查询回执码无效，请核对本人提交时保存的信息"
                    } else if (failure.status == 404) {
                        "未找到该受理编号，请核对后重试"
                    } else {
                        "暂时无法查询进度，请稍后重试"
                    }
                } catch (_: Exception) {
                    lookupResult = null
                    lookupError = "暂时无法查询进度，请稍后重试"
                } finally {
                    lookupBusy = false
                }
            }
        },
        enabled = !lookupBusy,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("report_lookup_submit"),
    ) {
        Text(if (lookupBusy) "查询中…" else "查询进度")
    }

    val result = lookupResult
    if (result != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("report_lookup_result"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(result.status.label, style = MaterialTheme.typography.titleSmall)
            val summary = buildString {
                if (result.workName.isNotBlank()) append(result.workName)
                if (result.merchantName.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(result.merchantName)
                }
            }
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodySmall)
            }
            if (result.reason.isNotBlank()) {
                Text("理由：${result.reason}", style = MaterialTheme.typography.bodySmall)
            }
            if (result.nextStep.isNotBlank()) {
                Text("后续建议：${result.nextStep}", style = MaterialTheme.typography.bodySmall)
            }
            if (result.supplementCount > 0) {
                Text("已补充材料 ${result.supplementCount} 次", style = MaterialTheme.typography.bodySmall)
            }
            if (result.status == ContactReportStatus.NEEDS_SUPPLEMENT ||
                result.status == ContactReportStatus.SUBMITTED
            ) {
                OutlinedTextField(
                    value = supplementNote,
                    onValueChange = { supplementNote = it },
                    label = { Text("补充材料说明") },
                    enabled = !supplementBusy,
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_supplement_note"),
                )
                supplementError.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        if (supplementBusy) return@Button
                        supplementBusy = true
                        supplementError = ""
                        scope.launch {
                            try {
                                val response = service.post(
                                    "reports/supplement",
                                    buildJsonObject {
                                        put("id", result.id)
                                        put("note", supplementNote.trim())
                                    },
                                    lookupToken.trim(),
                                )
                                lookupResult = parseReport(response)
                                supplementNote = ""
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: CampusServiceError) {
                                supplementError = when (failure.status) {
                                    401, 403 -> "查询回执码无效，无法补充材料"
                                    409 -> "当前状态已变化，请刷新进度后再试"
                                    else -> "补充材料失败，请稍后重试"
                                }
                            } catch (_: Exception) {
                                supplementError = "补充材料失败，请稍后重试"
                            } finally {
                                supplementBusy = false
                            }
                        }
                    },
                    enabled = !supplementBusy && supplementNote.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_supplement_submit"),
                ) {
                    Text(if (supplementBusy) "提交中…" else "补充材料")
                }
            }
        }
    }
}