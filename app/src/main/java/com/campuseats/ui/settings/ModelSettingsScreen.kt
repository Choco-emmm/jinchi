package com.campuseats.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.campuseats.core.ConnectionTestResult
import com.campuseats.core.BalanceRefreshState
import com.campuseats.core.ModelServicePresets
import com.campuseats.core.UsagePricing
import com.campuseats.core.UsagePricingCalculator
import com.campuseats.core.UsageThresholdConfig
import com.campuseats.core.UsageThresholdType
import com.campuseats.core.VisionProbeOutcome
import com.campuseats.core.VisionSupport
import com.campuseats.parser.AiModule
import com.campuseats.parser.TokenUsage
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.AiEgressAuditLog
import com.campuseats.storage.db.AiEgressOutcome
import com.campuseats.ui.components.InfoHintIcon
import com.campuseats.ui.components.JinchiCard
import java.time.Instant
import java.time.ZoneId

/**
 * AI 设置页：按六个分组统一查看模型连接、识图、群消息识别、每日推荐、偏好分析与采购建议，
 * 并可在保存前用当前表单字段测试连接与识图能力。
 *
 * 接口地址与模型名存非敏感偏好；API Key 只经 Keystore 端口加密落本机，
 * 本页不回显已保存明文 Key，测试结果与日志也不包含 Key。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelSettingsScreen(
    initialBaseUrl: String,
    initialModelName: String,
    initialKeyConfigured: Boolean,
    initialVisionSupport: VisionSupport? = null,
    initialVisionOverride: VisionSupport? = null,
    visionPrivacyAcknowledged: Boolean = false,
    initialAiVisionEnabled: Boolean = false,
    initialAiTextParseEnabled: Boolean = false,
    initialAiGroupMessageEnabled: Boolean = true,
    initialAiHostingEnabled: Boolean = true,
    initialAiVisionEntryDismissed: Boolean = false,
    onSetAiVisionEnabled: (Boolean) -> Unit = {},
    onSetAiTextParseEnabled: (Boolean) -> Unit = {},
    onSetAiGroupMessageEnabled: (Boolean) -> Unit = {},
    onSetAiHostingEnabled: (Boolean) -> Unit = {},
    onSetAiVisionEntryDismissed: (Boolean) -> Unit = {},
    onAcknowledgePrivacy: () -> Unit = {},
    onBack: () -> Unit,
    onSave: (baseUrl: String, modelName: String, apiKey: String, onResult: (Boolean) -> Unit) -> Unit,
    onClearKey: () -> Unit,
    onTestConnection: (
        baseUrl: String,
        modelName: String,
        apiKey: String?,
        onResult: (ConnectionTestResult) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onTestVision: (
        baseUrl: String,
        modelName: String,
        apiKey: String?,
        onResult: (VisionProbeOutcome) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onSetVisionOverride: (
        baseUrl: String,
        modelName: String,
        apiKey: String?,
        support: VisionSupport?,
    ) -> Unit = { _, _, _, _ -> },
    initialAiRedactBeforeSend: Boolean = true,
    onSetAiRedactBeforeSend: (Boolean) -> Unit = {},
    initialAiIncludeMerchantNotes: Boolean = true,
    onSetAiIncludeMerchantNotes: (Boolean) -> Unit = {},
    aiAuditLogs: List<AiEgressAuditLog> = emptyList(),
    onClearAiAudit: () -> Unit = {},
    todayUsage: Map<AiModule, TokenUsage> = emptyMap(),
    monthUsage: Map<AiModule, TokenUsage> = emptyMap(),
    pricing: UsagePricing = UsagePricing("", ""),
    threshold: UsageThresholdConfig = UsageThresholdConfig(UsageThresholdType.NONE, ""),
    balanceState: BalanceRefreshState = BalanceRefreshState.Idle,
    thresholdExceeded: Boolean = false,
    onSavePricing: (inputPrice: String, outputPrice: String) -> Unit = { _, _ -> },
    onSaveThreshold: (type: UsageThresholdType, value: String) -> Unit = { _, _ -> },
    onRefreshBalance: () -> Unit = {},
    autoDailyRecommendation: Boolean = false,
    onSetAutoDailyRecommendation: (Boolean) -> Unit = {},
    preferences: UserPreferences = UserPreferences(),
    watchSources: List<WatchSource> = emptyList(),
    onUpdateWatchTriggerConfig: WatchSourceTriggerConfigCallback = { _, _, _, _, _, _, _ -> },
    adviceAutoGenerateEnabled: Boolean = false,
    onOpenTasteProfile: () -> Unit = {},
    onOpenScheduleSettings: () -> Unit = {},
    onOpenNotifySettings: () -> Unit = {},
) {
    var baseUrl by remember { mutableStateOf(initialBaseUrl) }
    var modelName by remember { mutableStateOf(initialModelName) }
    var apiKey by remember { mutableStateOf("") }
    var keyConfigured by remember { mutableStateOf(initialKeyConfigured) }
    var savedUrl by remember { mutableStateOf<String?>(initialBaseUrl) }
    var savedModel by remember { mutableStateOf(initialModelName) }
    var saving by remember { mutableStateOf(false) }
    val isSaved = keyConfigured && apiKey.isBlank() && baseUrl.isNotBlank() && modelName.isNotBlank() &&
        baseUrl.trim() == savedUrl && modelName.trim() == savedModel
    val canReuseKey = keyConfigured && baseUrl.trim().trimEnd('/') == savedUrl?.trimEnd('/')
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var connectionResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var connectionRequest by remember { mutableStateOf(0) }

    fun resetConnection() {
        connectionRequest++
        connectionResult = null
        errorMessage = null
    }

    var visionOutcome by remember { mutableStateOf<VisionProbeOutcome?>(null) }
    var visionOverride by remember(baseUrl, modelName, apiKey, initialVisionOverride, isSaved) {
        mutableStateOf(initialVisionOverride.takeIf { isSaved })
    }
    var visionAcknowledged by remember { mutableStateOf(visionPrivacyAcknowledged) }
    var aiVisionEnabled by remember { mutableStateOf(initialAiVisionEnabled) }
    var aiTextParseEnabled by remember { mutableStateOf(initialAiTextParseEnabled) }
    var aiGroupMessageEnabled by remember { mutableStateOf(initialAiGroupMessageEnabled) }
    var aiHostingEnabled by remember { mutableStateOf(initialAiHostingEnabled) }
    var aiVisionEntryDismissed by remember { mutableStateOf(initialAiVisionEntryDismissed) }
    var showVisionPrivacy by remember { mutableStateOf(false) }
    var aiRedactBeforeSend by remember { mutableStateOf(initialAiRedactBeforeSend) }
    var aiIncludeMerchantNotes by remember { mutableStateOf(initialAiIncludeMerchantNotes) }
    var inputPrice by remember { mutableStateOf(pricing.inputPricePerMillionTokens) }
    var outputPrice by remember { mutableStateOf(pricing.outputPricePerMillionTokens) }
    var thresholdType by remember { mutableStateOf(threshold.type) }
    var thresholdValue by remember { mutableStateOf(threshold.value) }

    var selectedPresetId by remember {
        mutableStateOf(ModelServicePresets.ALL.firstOrNull {
            it.baseUrl == initialBaseUrl && it.defaultModel == initialModelName
        }?.id ?: ModelServicePresets.CUSTOM_ID)
    }
    var advanced by remember { mutableStateOf(false) }
    var customUrl by remember { mutableStateOf(initialBaseUrl) }
    var customModel by remember { mutableStateOf(initialModelName) }

    fun validForm(): Boolean {
        errorMessage = when {
            baseUrl.isBlank() || modelName.isBlank() -> "请选择平台，或展开高级设置填写接口地址与模型名"
            !canReuseKey && apiKey.isBlank() -> "请粘贴当前平台的 API Key"
            else -> null
        }
        return errorMessage == null
    }

    val summaries = AiSettingsOverview.summarize(
        preferences = preferences,
        modelConfigured = isSaved,
        sources = watchSources,
        adviceAutoGenerateEnabled = adviceAutoGenerateEnabled,
    )
    fun sectionSummary(section: AiSettingsSection) = summaries.first { it.section == section }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("AI 模型设置", style = MaterialTheme.typography.titleMedium) },
                actions = {
                    if (!keyConfigured) TextButton(onClick = onBack) { Text("跳过") }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── 模型连接 ──────────────────────────────────────────────
            AiSectionHeader(AiSettingsSection.MODEL_CONNECTION, sectionSummary(AiSettingsSection.MODEL_CONNECTION))

            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "选择模型平台",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        InfoHintIcon(
                            title = "平台与隐私说明",
                            text = "选择预设会自动填好地址和模型，其他兼容服务选自定义。\n\n未配置模型时不外发餐食或群消息；API Key 仅存本机 Keystore，不进备份；后台托管需按来源单独开启。",
                            tag = "model_platform_info",
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModelServicePresets.ALL.forEach { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = {
                                    val custom = preset.id == ModelServicePresets.CUSTOM_ID
                                    if (selectedPresetId == ModelServicePresets.CUSTOM_ID) {
                                        customUrl = baseUrl
                                        customModel = modelName
                                    }
                                    val nextUrl = if (custom) customUrl else preset.baseUrl
                                    if (baseUrl != nextUrl) apiKey = ""
                                    selectedPresetId = preset.id
                                    baseUrl = nextUrl
                                    modelName = if (custom) customModel else preset.defaultModel
                                    advanced = custom
                                    resetConnection()
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("model_preset_${preset.id}"),
                            )
                        }
                    }
                    Text(
                        keyGuide(selectedPresetId),
                        modifier = Modifier.testTag("model_key_guide"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "粘贴密钥后保存（测试与使用可能收费；后台托管需单独开启）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    resetConnection()
                },
                label = { Text(if (canReuseKey) "API Key（已保存，留空则不覆盖）" else "API Key") },
                placeholder = { Text("sk-…，仅本次填写，不预填真实 Key") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("model_key"),
            )

            TextButton(
                onClick = { advanced = !advanced },
                modifier = Modifier.testTag("model_advanced"),
            ) {
                Text(if (advanced) "收起高级设置" else "高级设置 · 地址、模型与识图标记")
            }
            if (advanced) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        if (canReuseKey && it != baseUrl) apiKey = ""
                        baseUrl = it
                        resetConnection()
                        selectedPresetId = ModelServicePresets.CUSTOM_ID
                    },
                    label = { Text("接口地址 URL") },
                    placeholder = { Text("https://api.example.com/v1") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_url"),
                )

                OutlinedTextField(
                    value = modelName,
                    onValueChange = {
                        modelName = it
                        resetConnection()
                        selectedPresetId = ModelServicePresets.CUSTOM_ID
                    },
                    label = { Text("模型名") },
                    placeholder = { Text("例如 demo-model") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_model"),
                )

                JinchiCard(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "识图能力手改标记",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "手动标记优先于自动探测，清除后按实测判定。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = visionOverride == VisionSupport.SUPPORTED,
                                onClick = {
                                    visionOverride = VisionSupport.SUPPORTED
                                    onSetVisionOverride(
                                        baseUrl.trim(),
                                        modelName.trim(),
                                        apiKey.trim().ifBlank { null },
                                        VisionSupport.SUPPORTED,
                                    )
                                },
                                label = { Text("支持识图") },
                                modifier = Modifier.testTag("model_vision_override_supported"),
                            )
                            FilterChip(
                                selected = visionOverride == VisionSupport.NOT_SUPPORTED,
                                onClick = {
                                    visionOverride = VisionSupport.NOT_SUPPORTED
                                    onSetVisionOverride(
                                        baseUrl.trim(),
                                        modelName.trim(),
                                        apiKey.trim().ifBlank { null },
                                        VisionSupport.NOT_SUPPORTED,
                                    )
                                },
                                label = { Text("不支持识图") },
                                modifier = Modifier.testTag("model_vision_override_not_supported"),
                            )
                            FilterChip(
                                selected = visionOverride == null,
                                onClick = {
                                    visionOverride = null
                                    onSetVisionOverride(
                                        baseUrl.trim(),
                                        modelName.trim(),
                                        apiKey.trim().ifBlank { null },
                                        null,
                                    )
                                },
                                label = { Text("清除标记") },
                                modifier = Modifier.testTag("model_vision_override_clear"),
                            )
                        }
                    }
                }
            }

            if (isSaved && !saving) {
                Text("配置已保存", color = MaterialTheme.colorScheme.primary)
            }
            errorMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("model_error"),
                )
            }

            Button(
                onClick = {
                    if (!validForm()) return@Button
                    saving = true
                    val url = baseUrl.trim()
                    val model = modelName.trim()
                    val key = apiKey.trim()
                    onSave(url, model, key) { success ->
                        saving = false
                        if (success) {
                            savedUrl = url
                            savedModel = model
                            keyConfigured = true
                            if (apiKey.trim() == key) apiKey = ""
                        } else {
                            // Preferences may already have changed before the key write failed.
                            savedUrl = null
                            errorMessage = "配置保存失败，请重试"
                        }
                    }
                },
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("model_save"),
            ) {
                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.height(18.dp))
                Spacer(Modifier.height(0.dp))
                Text(if (saving) "保存中…" else "保存配置")
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "连通性测试",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                InfoHintIcon(
                    title = "测试说明",
                    text = "测试连接仅发一条极短文本，测试识图仅发内置测试图，不会读取你的截图或群消息。",
                    tag = "model_test_info",
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (!validForm()) return@OutlinedButton
                        resetConnection()
                        val request = connectionRequest
                        onTestConnection(
                            baseUrl.trim(),
                            modelName.trim(),
                            apiKey.trim().ifBlank { null },
                        ) { result ->
                            if (request == connectionRequest) connectionResult = result
                        }
                    },
                    enabled = !saving,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("model_test_connection"),
                ) { Text("测试连接") }

                OutlinedButton(
                    onClick = {
                        if (!validForm()) return@OutlinedButton
                        errorMessage = null
                        visionOutcome = null
                        onTestVision(
                            baseUrl.trim(),
                            modelName.trim(),
                            apiKey.trim().ifBlank { null },
                        ) { outcome -> visionOutcome = outcome }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("model_test_vision"),
                ) { Text("测试识图") }
            }

            connectionResult?.let { result ->
                val message = when (result) {
                    is ConnectionTestResult.Success -> "连接成功（${result.elapsedMillis} ms）"
                    is ConnectionTestResult.Failure -> "${result.message}（${result.elapsedMillis} ms）"
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result is ConnectionTestResult.Success) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("model_connection_result"),
                )
                if (result is ConnectionTestResult.Success && !isSaved && !saving) {
                    Text("连接成功，请点击保存配置", color = MaterialTheme.colorScheme.primary)
                }
            }

            visionOutcome?.let { outcome ->
                Text(
                    text = visionLabel(outcome.support),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("model_vision_result"),
                )
            } ?: initialVisionSupport?.takeIf { isSaved }?.let { support ->
                Text(
                    text = visionLabel(support),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("model_vision_result"),
                )
            }

            if (keyConfigured) {
                OutlinedButton(
                    onClick = {
                        onClearKey()
                        resetConnection()
                        keyConfigured = false
                        apiKey = ""
                    },
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_clear_key"),
                ) {
                    Text("清除本机 API Key")
                }
            }

            // ── 识图 ──────────────────────────────────────────────────
            AiSectionHeader(AiSettingsSection.VISION, sectionSummary(AiSettingsSection.VISION))

            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "AI 能力开关",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        InfoHintIcon(
                            title = "AI 能力开关说明",
                            text = "各项独立生效，可只开识图同时用本地通知规则；关闭项不发起对应 AI 请求，手动填写、粘贴文字本地规则、通知捕获与历史数据始终可用。",
                            tag = "ai_capability_info",
                        )
                    }
                    AiCapabilitySwitch(
                        title = "AI 图片识别",
                        subtitle = if (aiVisionEnabled) "已开启：图片发给当前配置的视觉模型" else "已关闭：不发送图片，识图入口会引导配置或手动填写",
                        checked = aiVisionEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && !visionAcknowledged) {
                                showVisionPrivacy = true
                            } else {
                                aiVisionEnabled = enabled
                                onSetAiVisionEnabled(enabled)
                            }
                        },
                        tag = "ai_switch_vision",
                    )
                    if (aiVisionEntryDismissed) {
                        Text(
                            "识图入口已隐藏（此前选择了不再显示）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                aiVisionEntryDismissed = false
                                onSetAiVisionEntryDismissed(false)
                            },
                            modifier = Modifier.testTag("ai_vision_restore_entry"),
                        ) { Text("恢复显示识图入口") }
                    }
                    AiCapabilitySwitch(
                        title = "AI 文字解析",
                        subtitle = "主动粘贴的文本可交给模型解析；关闭时按本地规则或手填",
                        checked = aiTextParseEnabled,
                        onCheckedChange = {
                            aiTextParseEnabled = it
                            onSetAiTextParseEnabled(it)
                        },
                        tag = "ai_switch_text",
                    )
                    AiCapabilitySwitch(
                        title = "群消息识别",
                        subtitle = "与逐来源授权叠加；关闭后群消息只走本地规则",
                        checked = aiGroupMessageEnabled,
                        onCheckedChange = {
                            aiGroupMessageEnabled = it
                            onSetAiGroupMessageEnabled(it)
                        },
                        tag = "ai_switch_group",
                    )
                    AiCapabilitySwitch(
                        title = "AI 托管",
                        subtitle = "与逐来源托管授权叠加；关闭后不执行群消息多动作托管",
                        checked = aiHostingEnabled,
                        onCheckedChange = {
                            aiHostingEnabled = it
                            onSetAiHostingEnabled(it)
                        },
                        tag = "ai_switch_hosting",
                    )
                    Text(
                        "本地通知规则、手动录入与历史截图不受以上开关影响；图片识别失败不会自动改写为其他模型或本地 OCR。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (showVisionPrivacy) {
                AlertDialog(
                    onDismissRequest = { showVisionPrivacy = false },
                    title = { Text("允许 AI 图片识别发送图片？") },
                    text = {
                        Text(
                            "开启后，你主动选择的截图 / 照片会发给当前配置的视觉模型（可能含订单与联系人隐私）。不上传仅作为附件保存的图片；可随时关闭开关。",
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showVisionPrivacy = false
                                visionAcknowledged = true
                                onAcknowledgePrivacy()
                                aiVisionEnabled = true
                                aiVisionEntryDismissed = false
                                onSetAiVisionEntryDismissed(false)
                                onSetAiVisionEnabled(true)
                            },
                            modifier = Modifier.testTag("vision_privacy_confirm"),
                        ) { Text("确认开启") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showVisionPrivacy = false }) { Text("取消") }
                    },
                )
            }

            // ── 群消息识别（逐来源授权）─────────────────────────────────
            AiSectionHeader(
                AiSettingsSection.GROUP_MESSAGE,
                sectionSummary(AiSettingsSection.GROUP_MESSAGE),
                scopeTag = "ai_group_scope",
            )

            JinchiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_group_auth_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val rows = AiSettingsOverview.sourceRows(watchSources)
                    if (rows.isEmpty()) {
                        Text(
                            "还没有绑定群聊或商家私聊。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("ai_group_empty"),
                        )
                    } else {
                        SourceRules(rows, preferences, onUpdateWatchTriggerConfig)
                    }
                    TextButton(
                        onClick = onOpenNotifySettings,
                        modifier = Modifier.testTag("settings_open_notify"),
                    ) {
                        Text("前往群消息管理")
                    }
                }
            }

            // ── 每日推荐 ──────────────────────────────────────────────
            AiSectionHeader(AiSettingsSection.RECOMMENDATION, sectionSummary(AiSettingsSection.RECOMMENDATION))

            JinchiCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("按餐段自动生成每日推荐", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "查看今日餐段时自动请求模型（按量计费），关闭后可手动触发。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoDailyRecommendation,
                        onCheckedChange = onSetAutoDailyRecommendation,
                        modifier = Modifier.testTag("auto_daily_recommendation_switch"),
                    )
                }
            }

            // ── 偏好分析 ──────────────────────────────────────────────
            AiSectionHeader(AiSettingsSection.TASTE_ANALYSIS, sectionSummary(AiSettingsSection.TASTE_ANALYSIS))

            val tasteSummary = sectionSummary(AiSettingsSection.TASTE_ANALYSIS)
            JinchiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_taste_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("偏好分析", style = MaterialTheme.typography.titleSmall)
                            Text(
                                tasteSummary.localFallback,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = onOpenTasteProfile,
                            modifier = Modifier.testTag("ai_taste_entry"),
                        ) { Text("查看与编辑偏好") }
                    }
                    Text(
                        tasteSummary.statusLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("ai_taste_status"),
                    )
                }
            }

            // ── 采购建议 ──────────────────────────────────────────────
            AiSectionHeader(AiSettingsSection.PURCHASE_ADVICE, sectionSummary(AiSettingsSection.PURCHASE_ADVICE))

            val adviceSummary = sectionSummary(AiSettingsSection.PURCHASE_ADVICE)
            JinchiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_advice_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("采购建议", style = MaterialTheme.typography.titleSmall)
                            Text(
                                adviceSummary.localFallback,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = onOpenScheduleSettings,
                            modifier = Modifier.testTag("ai_advice_entry"),
                        ) { Text("定时与提醒") }
                    }
                    Text(
                        adviceSummary.statusLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("ai_advice_status"),
                    )
                }
            }

            // ── 隐私与数据边界 ─────────────────────────────────────────
            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "隐私与本地说明",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "未配置模型或未开启对应能力时不外发；图片只在手动触发识图时发送，通知监听与后台托管只发文本；密钥仅存本机 Keystore，不进备份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "发往 AI 前本地脱敏",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = aiRedactBeforeSend,
                            onCheckedChange = {
                                aiRedactBeforeSend = it
                                onSetAiRedactBeforeSend(it)
                            },
                            modifier = Modifier.testTag("ai_redact_switch"),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (aiRedactBeforeSend) {
                                "已开启：隐藏手机号、长单号与门牌（保留楼栋取餐点）。"
                            } else {
                                "已关闭：直发原文。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            JinchiCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "允许将商家备注用于 AI 推荐与采购",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = aiIncludeMerchantNotes,
                            onCheckedChange = {
                                aiIncludeMerchantNotes = it
                                onSetAiIncludeMerchantNotes(it)
                            },
                            modifier = Modifier.testTag("ai_include_merchant_notes_switch"),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (aiIncludeMerchantNotes) {
                                "已开启：仅用于推荐、采购与偏好（不进后台托管）。"
                            } else {
                                "已关闭：商家备注仅留本机。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ── 用量与调用记录 ─────────────────────────────────────────
            UsageBalanceCard(
                todayUsage = todayUsage,
                monthUsage = monthUsage,
                inputPrice = inputPrice,
                outputPrice = outputPrice,
                thresholdType = thresholdType,
                thresholdValue = thresholdValue,
                thresholdExceeded = thresholdExceeded,
                balanceState = balanceState,
                onInputPriceChange = {
                    inputPrice = it
                    onSavePricing(it, outputPrice)
                },
                onOutputPriceChange = {
                    outputPrice = it
                    onSavePricing(inputPrice, it)
                },
                onThresholdTypeChange = {
                    thresholdType = it
                    onSaveThreshold(it, if (it == UsageThresholdType.NONE) "" else thresholdValue)
                },
                onThresholdValueChange = {
                    thresholdValue = it
                    onSaveThreshold(thresholdType, it)
                },
                onRefreshBalance = onRefreshBalance,
            )

            JinchiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_audit_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "AI 外发审计（近 7 天）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (aiAuditLogs.isEmpty()) {
                        Text(
                            "暂无外发记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        aiAuditLogs.take(20).forEach { log ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${log.module.label} · ${if (log.redacted) "已脱敏" else "直发原文"} · ${outcomeLabel(log.outcome)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    log.summary ?: "（无摘要）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("ai_audit_summary"),
                                )
                                Text(
                                    "Token ${log.usage.totalTokens} · ${formatAuditTime(log.createdAtEpochMillis)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onClearAiAudit,
                        modifier = Modifier.testTag("ai_audit_clear"),
                    ) { Text("一键清空审计记录") }
                }
            }
        }
    }
}

@Composable
private fun AiSectionHeader(
    section: AiSettingsSection,
    summary: AiSectionSummary?,
    scopeTag: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            section.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            section.scopeNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = scopeTag?.let { Modifier.testTag(it) } ?: Modifier,
        )
        if (summary != null) {
            Text(
                summary.statusLabel,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SourceRules(
    rows: List<AiSourceAuthRow>,
    preferences: UserPreferences,
    onUpdate: WatchSourceTriggerConfigCallback,
) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.testTag("ai_source_rules"),
    ) {
        Text(if (expanded) "收起识别规则" else "识别模式与触发方式（${rows.size}）")
    }
    if (!expanded) return

    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    if (rows.size > 1) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("搜索群名、私聊或识别模式") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("ai_source_search"),
        )
    }
    val shown = rows.filter { row ->
        val term = query.trim()
        row.source.sourceName.contains(term, ignoreCase = true) ||
            row.modeLabel.contains(term, ignoreCase = true) || row.typeLabel.contains(term) ||
            row.source.triggerParseSummary().contains(term, ignoreCase = true)
    }
    if (shown.isEmpty()) Text("没有匹配的来源")
    shown.forEach { row ->
        val source = row.source
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().testTag("ai_source_${source.id.hashCode()}")
                .clickable { editing = source.id }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(source.sourceName, style = MaterialTheme.typography.titleSmall)
                Text(
                    (if (source.enabled) "" else "已停用 · ") + source.triggerParseSummary(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (source.enabled && row.authorized) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "修改识别规则")
        }
    }
    rows.firstOrNull { it.source.id == editing }?.let { row ->
        SourceTriggerEditor(row.source, preferences, onUpdate, onDismiss = { editing = null })
    }
}

private fun keyGuide(id: String): String {
    val console = when (id) {
        "deepseek" -> "DeepSeek 开放平台"
        "zhipu" -> "智谱开放平台"
        "qwen" -> "阿里云百炼控制台"
        "kimi" -> "Kimi（Moonshot AI）开放平台"
        "openai" -> "OpenAI 开发者平台"
        else -> "你的服务商控制台"
    }
    return "登录$console，在密钥管理中创建 API Key。" +
        if (id == ModelServicePresets.CUSTOM_ID) "在高级设置填写兼容接口地址和模型名。" else ""
}

@Composable
private fun AiCapabilitySwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
        )
    }
}

private fun visionLabel(support: VisionSupport): String = when (support) {
    VisionSupport.SUPPORTED -> "支持识图"
    VisionSupport.NOT_SUPPORTED -> "不支持识图"
    VisionSupport.UNKNOWN -> "识图能力未知"
}

private fun outcomeLabel(outcome: AiEgressOutcome): String = when (outcome) {
    AiEgressOutcome.SUCCESS -> "成功"
    AiEgressOutcome.FAILURE -> "失败"
}

private fun formatAuditTime(epochMillis: Long): String {
    val dt = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val minute = String.format("%02d", dt.minute)
    return "${dt.monthValue}-${dt.dayOfMonth} ${dt.hour}:$minute"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsageBalanceCard(
    todayUsage: Map<AiModule, TokenUsage>,
    monthUsage: Map<AiModule, TokenUsage>,
    inputPrice: String,
    outputPrice: String,
    thresholdType: UsageThresholdType,
    thresholdValue: String,
    thresholdExceeded: Boolean,
    balanceState: BalanceRefreshState,
    onInputPriceChange: (String) -> Unit,
    onOutputPriceChange: (String) -> Unit,
    onThresholdTypeChange: (UsageThresholdType) -> Unit,
    onThresholdValueChange: (String) -> Unit,
    onRefreshBalance: () -> Unit,
) {
    val monthAggregated = aggregateUsage(monthUsage)
    val pricing = UsagePricing(inputPrice, outputPrice)
    val monthCost = UsagePricingCalculator.estimateCostYuan(monthAggregated, pricing)

    JinchiCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "AI 用量与余额",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "今日合计 ${todayUsage.values.sumOf { it.totalTokens }} · 本月合计 ${monthUsage.values.sumOf { it.totalTokens }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AiModule.entries.forEach { module ->
                val today = todayUsage[module]
                val month = monthUsage[module]
                if (today != null || month != null) {
                    Text(
                        "${module.label}：今日 ${today?.totalTokens ?: 0} · 本月 ${month?.totalTokens ?: 0}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputPrice,
                    onValueChange = onInputPriceChange,
                    label = { Text("输入单价（元/百万 Token）") },
                    placeholder = { Text("如 2.00") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("usage_input_price"),
                )
                OutlinedTextField(
                    value = outputPrice,
                    onValueChange = onOutputPriceChange,
                    label = { Text("输出单价（元/百万 Token）") },
                    placeholder = { Text("如 8.00") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("usage_output_price"),
                )
            }
            Text(
                if (monthCost != null) "本月预估花销：¥${monthCost.toPlainString()}" else "填写输入 / 输出单价后估算本月花销",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("usage_month_cost"),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UsageThresholdType.entries.forEach { type ->
                    FilterChip(
                        selected = thresholdType == type,
                        onClick = { onThresholdTypeChange(type) },
                        label = { Text(thresholdTypeLabel(type)) },
                        modifier = Modifier.testTag("usage_threshold_${type.name}"),
                    )
                }
            }
            if (thresholdType != UsageThresholdType.NONE) {
                OutlinedTextField(
                    value = thresholdValue,
                    onValueChange = onThresholdValueChange,
                    label = {
                        Text(
                            if (thresholdType == UsageThresholdType.MONTHLY_TOKENS) {
                                "月度 Token 阈值"
                            } else {
                                "月度金额阈值（元）"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("usage_threshold_value"),
                )
            }
            if (thresholdExceeded) {
                Text(
                    "本月用量 / 花销已超过所设阈值，请注意控制；不影响继续操作。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("usage_threshold_warning"),
                )
            }

            when (balanceState) {
                BalanceRefreshState.Unsupported -> Unit
                BalanceRefreshState.Idle -> Text(
                    "已配置推理 Key 后可查询官方账户余额",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("balance_hint"),
                )
                BalanceRefreshState.Loading -> Text(
                    "余额查询中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("balance_loading"),
                )
                is BalanceRefreshState.Success -> Text(
                    "账户余额：¥${balanceState.balance.totalBalance}（${balanceState.balance.currency}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("balance_value"),
                )
                is BalanceRefreshState.Failure -> Text(
                    balanceState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("balance_failure"),
                )
                BalanceRefreshState.Cooldown -> Text(
                    "60 秒内已刷新过，请稍后再试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("balance_cooldown"),
                )
            }
            if (balanceState != BalanceRefreshState.Unsupported) {
                OutlinedButton(
                    onClick = onRefreshBalance,
                    modifier = Modifier.testTag("balance_refresh"),
                ) { Text("刷新余额") }
            }
        }
    }
}

private fun aggregateUsage(usage: Map<AiModule, TokenUsage>): TokenUsage {
    val prompt = usage.values.sumOf { it.promptTokens }
    val completion = usage.values.sumOf { it.completionTokens }
    return TokenUsage(
        promptTokens = prompt,
        completionTokens = completion,
        totalTokens = prompt + completion,
    )
}

private fun thresholdTypeLabel(type: UsageThresholdType): String = when (type) {
    UsageThresholdType.NONE -> "不提醒"
    UsageThresholdType.MONTHLY_TOKENS -> "月度 Token"
    UsageThresholdType.MONTHLY_AMOUNT -> "月度金额"
}
