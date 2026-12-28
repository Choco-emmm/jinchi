package com.campuseats.ui.merchant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MenuRecognition
import com.campuseats.core.PlatformSchemes
import com.campuseats.parser.DuplicateCandidate
import com.campuseats.parser.DuplicateReason
import com.campuseats.parser.MerchantDuplicateDetector
import com.campuseats.parser.MerchantIdentityDraft
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantPlaceProposal
import com.campuseats.storage.MerchantPrefill
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.NoteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.NoteVisibilityTag

private data class EditableChannelRow(
    val id: String? = null,
    val platform: ChannelPlatform = ChannelPlatform.MEITUAN,
    val label: String = "",
    val rawTarget: String = "",
    val isPreferred: Boolean = false,
    val bindAsSource: Boolean = false,
)

/** 纯群名微信群入口默认勾选绑定发团来源；小程序口令 / 网址口令不自动勾选。 */
private fun defaultBindAsSource(platform: ChannelPlatform, target: String): Boolean =
    platform == ChannelPlatform.WECHAT_GROUP && PlatformSchemes.isPlainWechatGroupTarget(target)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MerchantEditorScreen(
    existingProfile: MerchantProfile?,
    initialSupplyMode: SupplyMode,
    groups: List<CustomGroup>,
    onBack: () -> Unit,
    onCreateGroupInline: (String, onCreated: (CustomGroup) -> Unit) -> Unit,
    onSave: (MerchantDraft) -> Unit,
    /** 菜单截图识别入口：传图片 URI 与结果回调；为空时只保留手动粘贴 / 编辑。 */
    onRecognizeMenuImage: ((String, (Result<MenuRecognition>) -> Unit) -> Unit)? = null,
    visionDecision: com.campuseats.core.VisionDecision? = null,
    onOpenAiSettings: () -> Unit = {},
    onDismissVisionEntry: (() -> Unit)? = null,
    /** 从捕获流程带进入的上下文预填；仅初始化表单，取消 / 返回不回写宿主。 */
    prefill: MerchantPrefill = MerchantPrefill(),
    /** 当前已有商家，用于新建 / 编辑时提示疑似重复；只读，不自动合并。 */
    existingMerchants: List<MerchantProfile> = emptyList(),
    /** 「查看已有」跳转到已有商家详情；为空时不展示该入口。 */
    onViewExistingMerchant: ((String) -> Unit)? = null,
    /** #560 可挂靠的食堂清单（稳定 ID）；到店形态用于选择所属食堂。 */
    canteens: List<Place> = emptyList(),
    storefronts: List<Place> = emptyList(),
    /** #560 当前商家已挂靠的档口场所；编辑时回显，复用已有档口时复用其 ID。 */
    linkedPlace: Place? = null,
) {
    // 统一提升已有商家与 ID，避免在超大表单函数里反复产生可空安全调用与智能转换变量。
    val existingMerchant = existingProfile?.merchant
    val existingMerchantId = existingMerchant?.id
    var name by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.name ?: prefill.name)
    }
    var supplyMode by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.supplyMode ?: initialSupplyMode)
    }
    var venueKind by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.venueKind ?: OnSiteKind.GENERIC)
    }
    var schedule by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.schedule ?: MerchantSchedule.PERMANENT)
    }
    var stance by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.stance ?: MerchantStance.TO_EXPLORE)
    }
    var noteUrl by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.noteUrl ?: "")
    }
    var notes by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.notes ?: "")
    }
    var menuText by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.menuText ?: prefill.menuText ?: "")
    }
    var menuNotice by remember(existingMerchantId) { mutableStateOf<String?>(null) }
    var menuRecognizing by remember(existingMerchantId) { mutableStateOf(false) }
    var showVisionGuide by remember { mutableStateOf(false) }
    val menuEntryDisabled = visionDecision is com.campuseats.core.VisionDecision.EntryDisabled
    if (showVisionGuide) {
        val reason = (visionDecision as? com.campuseats.core.VisionDecision.EntryDisabled)?.reason
            ?: com.campuseats.core.VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }
    val pickMenuScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val recognize = onRecognizeMenuImage
        if (uri == null || recognize == null) return@rememberLauncherForActivityResult
        menuRecognizing = true
        menuNotice = null
        recognize(uri.toString()) { result ->
            menuRecognizing = false
            result.onSuccess { recognition ->
                menuText = recognition.text
                menuNotice = recognition.notice
            }.onFailure { error ->
                menuNotice = error.message ?: "菜单识别失败，可手动粘贴"
            }
        }
    }
    var ruleNote by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.ruleNote ?: "")
    }
    var personalReview by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.personalReview ?: "")
    }
    var publicIntro by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.publicIntro ?: "")
    }
    var school by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.school ?: "")
    }
    var campus by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.campus ?: "")
    }
    var canteen by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.canteen ?: "")
    }
    var floor by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.floor ?: "")
    }
    var stall by remember(existingMerchantId) {
        mutableStateOf(existingMerchant?.stall ?: "")
    }
    // #560 挂靠档口：所属食堂（稳定 ID）、档口号、档口名、楼层、位置说明。
    var storefrontId by remember(existingMerchantId) { mutableStateOf<String?>(null) }
    var choseStorefront by remember(existingMerchantId) { mutableStateOf(false) }
    var linkedCanteenId by remember(existingMerchantId, linkedPlace?.id) {
        mutableStateOf(linkedPlace?.parentCanteenId)
    }
    var linkedStallName by remember(existingMerchantId, linkedPlace?.id) {
        mutableStateOf(linkedPlace?.name ?: existingMerchant?.stall ?: "")
    }
    var linkedFloor by remember(existingMerchantId, linkedPlace?.id) {
        mutableStateOf(linkedPlace?.floor ?: existingMerchant?.floor ?: "")
    }
    var linkedStallNumber by remember(existingMerchantId, linkedPlace?.id) {
        mutableStateOf(linkedPlace?.stallNumber ?: "")
    }
    var linkedLocationNote by remember(existingMerchantId, linkedPlace?.id) {
        mutableStateOf(linkedPlace?.locationNote ?: "")
    }
    var aliasInput by remember { mutableStateOf("") }
    val aliases = remember(existingMerchantId) {
        mutableStateListOf<String>().apply {
            existingMerchant?.aliases?.let { addAll(it) } ?: addAll(prefill.aliases)
        }
    }
    var selectedGroupIds by remember(existingMerchantId) {
        mutableStateOf(existingProfile?.groups?.map { it.id }?.toSet() ?: emptySet())
    }
    val channelRows = remember(existingMerchantId) {
        mutableStateListOf<EditableChannelRow>().apply {
            if (existingProfile != null && existingProfile.channels.isNotEmpty()) {
                addAll(
                    existingProfile.channels.map { ch ->
                        EditableChannelRow(
                            id = ch.id,
                            platform = ch.platform,
                            label = ch.label,
                            rawTarget = ch.rawTarget,
                            isPreferred = ch.isPreferred,
                        )
                    }
                )
            } else {
                val defaultPlatform = when (initialSupplyMode) {
                    SupplyMode.DELIVERY -> ChannelPlatform.MEITUAN
                    SupplyMode.CAMPUS_GROUP_MEAL -> ChannelPlatform.WECHAT_GROUP
                    SupplyMode.ONLINE_BAKERY -> ChannelPlatform.WEIDIAN
                    SupplyMode.RETAIL_BRAND -> ChannelPlatform.TAOBAO_TMALL
                    SupplyMode.ON_SITE -> ChannelPlatform.OFFLINE_MARKET
                }
                add(
                    EditableChannelRow(
                        platform = defaultPlatform,
                        rawTarget = prefill.channelTarget ?: "",
                        isPreferred = true,
                        bindAsSource = defaultBindAsSource(defaultPlatform, prefill.channelTarget ?: ""),
                    )
                )
            }
        }
    }

    var validationError by remember { mutableStateOf<String?>(null) }
    var showNewGroupDialog by remember { mutableStateOf(false) }
    val duplicateDetector = remember { MerchantDuplicateDetector() }
    var duplicateAcknowledgedSignature by remember(existingMerchantId) { mutableStateOf<String?>(null) }
    var showDuplicateSaveDialog by remember(existingMerchantId) { mutableStateOf(false) }
    val duplicateIdentity = MerchantIdentityDraft(
        name = name.trim(),
        aliases = aliases.toList(),
        channelTargets = channelRows.map { it.rawTarget },
        school = school.trim().takeIf { it.isNotEmpty() },
        campus = campus.trim().takeIf { it.isNotEmpty() },
    )
    val duplicateSignature = listOf(
        duplicateIdentity.name,
        duplicateIdentity.aliases.joinToString("\u0001"),
        duplicateIdentity.channelTargets.joinToString("\u0001"),
        duplicateIdentity.school.orEmpty(),
        duplicateIdentity.campus.orEmpty(),
    ).joinToString("\u0002")
    val duplicateCandidates = remember(duplicateIdentity, existingMerchants, existingMerchantId) {
        duplicateDetector.findCandidates(
            draft = duplicateIdentity,
            merchants = existingMerchants,
            selfId = existingMerchantId,
        )
    }
    val showDuplicateWarning = duplicateCandidates.isNotEmpty() && duplicateAcknowledgedSignature != duplicateSignature

    val submitDraft: () -> Unit = {
        val trimmedName = name.trim()
        val validChannels = channelRows.filter { it.rawTarget.isNotBlank() }
        validationError = null
        val effectiveVenueKind = when {
            supplyMode != SupplyMode.ON_SITE -> null
            !linkedCanteenId.isNullOrBlank() -> OnSiteKind.CANTEEN
            else -> venueKind
        }
        onSave(
            MerchantDraft(
                id = existingMerchantId,
                name = trimmedName,
                aliases = aliases.toList(),
                supplyMode = supplyMode,
                venueKind = effectiveVenueKind,
                schedule = schedule,
                stance = stance,
                noteUrl = noteUrl.trim().takeIf { it.isNotEmpty() },
                notes = notes.trim().takeIf { it.isNotEmpty() },
                personalReview = personalReview.trim().takeIf { it.isNotEmpty() },
                publicIntro = publicIntro.trim().takeIf { it.isNotEmpty() },
                menuText = menuText.trim(),
                ruleNote = ruleNote.trim().takeIf { it.isNotEmpty() },
                school = school.trim().takeIf { it.isNotEmpty() },
                campus = campus.trim().takeIf { it.isNotEmpty() },
                canteen = canteen.trim().takeIf { it.isNotEmpty() },
                floor = floor.trim().takeIf { it.isNotEmpty() },
                stall = stall.trim().takeIf { it.isNotEmpty() },
                placeId = storefrontId.takeIf { supplyMode == SupplyMode.ON_SITE && choseStorefront },
                linkStorefront = supplyMode == SupplyMode.ON_SITE &&
                    (effectiveVenueKind == OnSiteKind.RESTAURANT || effectiveVenueKind == OnSiteKind.DRINK_SHOP) &&
                    (choseStorefront || (existingMerchantId != null && linkedPlace?.merchantId == existingMerchantId &&
                        linkedPlace.kind == effectiveVenueKind.storefrontKind())),
                placeProposal = if (supplyMode == SupplyMode.ON_SITE) {
                    linkedCanteenId?.takeIf { it.isNotBlank() }?.let { canteenId ->
                        MerchantPlaceProposal(
                            canteenPlaceId = canteenId,
                            existingPlaceId = linkedPlace?.takeIf { it.isStall }?.id,
                            stallName = linkedStallName.trim().takeIf { it.isNotEmpty() },
                            floor = linkedFloor.trim().takeIf { it.isNotEmpty() },
                            stallNumber = linkedStallNumber.trim().takeIf { it.isNotEmpty() },
                            locationNote = linkedLocationNote.trim().takeIf { it.isNotEmpty() },
                            aliases = emptyList(),
                        )
                    }
                } else null,
                groupIds = selectedGroupIds,
                channels = validChannels.map { row ->
                    ChannelEntryDraft(
                        id = row.id,
                        platform = row.platform,
                        label = row.label,
                        rawTarget = row.rawTarget,
                        isPreferred = row.isPreferred,
                        bindAsWatchSource = row.bindAsSource,
                    )
                },
            ),
        )
    }
    val onSaveClicked: () -> Unit = {
        when {
            name.trim().isEmpty() -> {
                showDuplicateSaveDialog = false
                validationError = "请输入商家主名"
            }
            showDuplicateWarning -> {
                validationError = null
                showDuplicateSaveDialog = true
            }
            else -> submitDraft()
        }
    }

    if (showDuplicateSaveDialog && duplicateCandidates.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showDuplicateSaveDialog = false },
            title = { Text("疑似重复商家") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "已有商家与本条记录相似，不会自动合并。你可以查看已有商家，或确认后仍然保存。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    duplicateCandidates.forEach { candidate ->
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.testTag("merchant_duplicate_candidate_${candidate.profile.merchant.id}"),
                        ) {
                            Text(
                                text = candidate.profile.merchant.name,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = duplicateCandidateDetail(candidate),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            onViewExistingMerchant?.let { viewExisting ->
                                TextButton(
                                    onClick = {
                                        showDuplicateSaveDialog = false
                                        viewExisting(candidate.profile.merchant.id)
                                    },
                                    modifier = Modifier.testTag("merchant_duplicate_view_existing_${candidate.profile.merchant.id}"),
                                ) { Text("查看已有") }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicateAcknowledgedSignature = duplicateSignature
                        showDuplicateSaveDialog = false
                        submitDraft()
                    },
                    modifier = Modifier.testTag("merchant_duplicate_save_anyway"),
                ) { Text(if (existingProfile == null) "仍要另建并保存" else "仍然保存") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDuplicateSaveDialog = false },
                    modifier = Modifier.testTag("merchant_duplicate_back"),
                ) { Text("返回修改") }
            },
        )
    }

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
                title = {
                    Text(
                        text = if (existingProfile == null) "新建商家" else "编辑商家",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 1.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    validationError?.let { error ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = error,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    Button(
                        onClick = onSaveClicked,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_merchant_button"),
                    ) {
                        Text("保存", fontWeight = FontWeight.Bold)
                    }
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EditorFormCard("商家资料（对外展示）") {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("商家主名 *") },
                    placeholder = { Text("例如：甜品商家A") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_name_input"),
                )
                prefill.sourceKind?.takeIf { it.isNotBlank() }?.let { source ->
                    Text(
                        text = source,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("merchant_source_hint"),
                    )
                }
                if (showDuplicateWarning) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("merchant_duplicate_warning"),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            Text(
                                text = "疑似已存在相似商家，不会自动合并：",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            duplicateCandidates.forEach { candidate ->
                                Text(
                                    text = "· ${candidate.profile.merchant.name}（${duplicateCandidateDetail(candidate)}）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                onViewExistingMerchant?.let { viewExisting ->
                                    TextButton(
                                        onClick = { viewExisting(duplicateCandidates.first().profile.merchant.id) },
                                        modifier = Modifier.testTag("merchant_duplicate_view_existing"),
                                    ) { Text("查看已有") }
                                }
                                TextButton(
                                    onClick = { duplicateAcknowledgedSignature = duplicateSignature },
                                    modifier = Modifier.testTag("merchant_duplicate_create_anyway"),
                                ) { Text(if (existingProfile == null) "仍要另建" else "仍然保存") }
                            }
                        }
                    }
                }

            // 供给形态
            SectionHeader("供给形态")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SupplyMode.all.forEach { mode ->
                    FilterChip(
                        selected = supplyMode == mode,
                        onClick = { supplyMode = mode },
                        label = { Text(mode.displayName) },
                        modifier = Modifier.testTag("supply_mode_${mode.code}"),
                    )
                }
            }

            // 到店场所类型由挂靠的档口 / 食堂场所表达，商家表单不再单独选旧「到店子类型」。
            // 出摊节奏
            SectionHeader("出摊节奏")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MerchantSchedule.entries.forEach { option ->
                    FilterChip(
                        selected = schedule == option,
                        onClick = { schedule = option },
                        label = { Text(option.displayName) },
                        modifier = Modifier.testTag("schedule_${option.code}"),
                    )
                }
            }

            // 商家印象
            SectionHeader("商家印象")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MerchantStance.entries.forEach { item ->
                    FilterChip(
                        selected = stance == item,
                        onClick = { stance = item },
                        label = { Text(item.displayName) },
                        modifier = Modifier.testTag("stance_${item.name}"),
                    )
                }
            }

            // 别名列表
            SectionHeader("别名（用于跨平台或群名匹配）")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    placeholder = { Text("输入别名后点击添加") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        val cleaned = aliasInput.trim()
                        if (cleaned.isNotEmpty() && cleaned !in aliases) {
                            aliases.add(cleaned)
                        }
                        aliasInput = ""
                    },
                ) {
                    Text("添加")
                }
            }
            if (aliases.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    aliases.forEach { alias ->
                        InputChip(
                            selected = false,
                            onClick = { aliases.remove(alias) },
                            label = { Text(alias) },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = "移除别名", modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                }
            }

            // 自定义分组（可多选）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader("自定义分组（可多选）")
                TextButton(onClick = { showNewGroupDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建分组")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (groups.isEmpty()) {
                    Text(
                        text = "暂无分组，可点击右上角新建",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    groups.forEach { group ->
                        val selected = group.id in selectedGroupIds
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedGroupIds = if (selected) {
                                    selectedGroupIds - group.id
                                } else {
                                    selectedGroupIds + group.id
                                }
                            },
                            label = { Text(group.name) },
                        )
                    }
                }
            }

            }

            EditorFormCard("私人备注（仅自己可见）") {
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("商家备注（选填）")
                            NoteVisibilityTag(NoteKind.MERCHANT_PRIVATE)
                        }
                    },
                    placeholder = { Text("如：微辣就很辣 / 顺丰冷链满 88 包邮 / 周五不上新") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_notes"),
                )

                OutlinedTextField(
                    value = personalReview,
                    onValueChange = { personalReview = it },
                    label = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("本人评价（选填）")
                            NoteVisibilityTag(NoteKind.MERCHANT_PRIVATE)
                        }
                    },
                    placeholder = { Text("只记在本机：口味、份量、值不值；不进食单与分享") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_personal_review"),
                )

                // 发团规律说明（锁定规则：用于 AI 托管、AI 识图与智能配置，不被提炼结果改写）
                OutlinedTextField(
                    value = ruleNote,
                    onValueChange = { ruleNote = it },
                    label = { Text("发团规律说明（用于 AI 托管、AI 识图与智能配置，选填）") },
                    placeholder = { Text("如：每天中午 12 点开团、周三不出摊、口令含“今天的团”") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_rule_note"),
                )
            }

            if (supplyMode == SupplyMode.ON_SITE) {
                if (existingMerchant?.placeId == null) {
                    EditorFormCard("门店类型") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                OnSiteKind.GENERIC to "未分类",
                                OnSiteKind.RESTAURANT to "餐厅",
                                OnSiteKind.DRINK_SHOP to "饮品店",
                                OnSiteKind.CANTEEN to "食堂档口",
                            ).forEach { (kind, title) ->
                                FilterChip(
                                    selected = venueKind == kind,
                                    onClick = {
                                        if (venueKind != kind) storefrontId = null
                                        venueKind = kind
                                        if (kind != OnSiteKind.CANTEEN) linkedCanteenId = null
                                        choseStorefront = kind.storefrontKind() != null
                                    },
                                    label = { Text(title) },
                                )
                            }
                        }
                        val matches = storefronts.filter { it.kind == venueKind.storefrontKind() }
                        if (matches.isNotEmpty()) {
                            Text("关联已有地点（选填）", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                matches.forEach { place ->
                                    FilterChip(
                                        selected = storefrontId == place.id,
                                        onClick = {
                                            storefrontId = place.id.takeUnless { it == storefrontId }
                                            choseStorefront = true
                                        },
                                        label = { Text(listOfNotNull(place.name, place.campus, place.floor).joinToString(" · ")) },
                                    )
                                }
                            }
                        }
                    }
                } else if (linkedPlace != null && !linkedPlace.isStall) {
                    Text("已关联 · " + linkedPlace.name)
                }
                if (venueKind == OnSiteKind.CANTEEN && existingMerchant?.placeId == null || linkedPlace?.isStall == true) {
                    EditorFormCard("档口位置（选填）") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("所属食堂", style = MaterialTheme.typography.labelMedium)
                            if (canteens.isEmpty()) {
                                Text(
                                    "还没有可归属的食堂，可先新增一个食堂。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    canteens.forEach { canteen ->
                                        FilterChip(
                                            selected = linkedCanteenId == canteen.id,
                                            onClick = { linkedCanteenId = canteen.id },
                                            label = { Text(canteen.name) },
                                            modifier = Modifier.testTag("merchant_linked_canteen_${canteen.id}"),
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = linkedStallName,
                            onValueChange = { linkedStallName = it },
                            label = { Text("档口名（选填）") },
                            placeholder = { Text("例如 泰岛蛋；只填档口号时自动生成展示名") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("merchant_linked_stall_name"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = linkedFloor,
                                onValueChange = { linkedFloor = it },
                                label = { Text("楼层（选填）") },
                                placeholder = { Text("如：二楼") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("merchant_linked_floor"),
                            )
                            OutlinedTextField(
                                value = linkedStallNumber,
                                onValueChange = { linkedStallNumber = it },
                                label = { Text("档口号（选填）") },
                                placeholder = { Text("例如 12、A03") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("merchant_linked_stall_number"),
                            )
                        }
                        OutlinedTextField(
                            value = linkedLocationNote,
                            onValueChange = { linkedLocationNote = it },
                            label = { Text("位置说明（选填）") },
                            placeholder = { Text("上扶梯左手边") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("merchant_linked_location_note"),
                        )
                    }
                }
            }

            if (supplyMode != SupplyMode.ON_SITE) {
            EditorFormCard("位置（选填）") {
                OutlinedTextField(
                    value = school,
                    onValueChange = { school = it },
                    label = { Text("学校") },
                    placeholder = { Text("如：广东工业大学") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_school"),
                )
                OutlinedTextField(
                    value = campus,
                    onValueChange = { campus = it },
                    label = { Text("校区") },
                    placeholder = { Text("如：大学城校区") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_campus"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = canteen,
                        onValueChange = { canteen = it },
                        label = { Text("食堂 / 园所") },
                        placeholder = { Text("如：三饭") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("merchant_canteen"),
                    )
                    OutlinedTextField(
                        value = floor,
                        onValueChange = { floor = it },
                        label = { Text("楼层") },
                        placeholder = { Text("如：二楼") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("merchant_floor"),
                    )
                }
                OutlinedTextField(
                    value = stall,
                    onValueChange = { stall = it },
                    label = { Text("具名档口（不要求编号）") },
                    placeholder = { Text("如：泰岛蛋") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_stall"),
                )
            }
            }

            EditorFormCard("菜单与渠道（对外展示）") {
                // 轻量本期菜单：手动粘贴 / 截图 AI 提取菜名与参考价；本地只兜底文字识别。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "本期菜单（选填）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (onRecognizeMenuImage != null && visionDecision !is com.campuseats.core.VisionDecision.EntryHidden) OutlinedButton(
                        onClick = {
                            if (menuEntryDisabled || visionDecision == null) showVisionGuide = true
                            else pickMenuScreenshot.launch("image/*")
                        },
                        enabled = !menuRecognizing,
                        modifier = Modifier.testTag("merchant_menu_recognize"),
                    ) {
                        Text(
                            when {
                                menuRecognizing -> "识别中…"
                                menuEntryDisabled -> "识图暂不可用"
                                else -> "截图识别菜单"
                            }
                        )
                    }
                }
                OutlinedTextField(
                    value = menuText,
                    onValueChange = {
                        menuText = it
                        menuNotice = null
                    },
                    label = { Text("菜名与参考价，每行一道") },
                    placeholder = { Text("如：香辣鸡腿堡 ¥18\n杨枝甘露 中杯 ¥12") },
                    supportingText = { menuNotice?.let { Text(it) } },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_menu"),
                )

                OutlinedTextField(
                    value = publicIntro,
                    onValueChange = { publicIntro = it },
                    label = { Text("可分享的商家介绍（选填）") },
                    placeholder = { Text("对外展示：主打口味、适合人群；私人备注与本人评价不进分享") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_public_intro"),
                )

                // 攻略 / 菜单链接
                OutlinedTextField(
                    value = noteUrl,
                    onValueChange = { noteUrl = it },
                    label = { Text("攻略 / 菜单链接（选填）") },
                    placeholder = { Text("菜单、攻略或评价链接") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

            // 0..N 个渠道入口
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader("渠道入口（可选，指定首选）")
                TextButton(
                    onClick = {
                        channelRows.add(
                            EditableChannelRow(
                                platform = ChannelPlatform.MEITUAN,
                                isPreferred = false,
                            )
                        )
                    },
                    modifier = Modifier.testTag("add_channel_button"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("添加入口")
                }
            }

            channelRows.forEachIndexed { index, row ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = row.isPreferred,
                                    onClick = {
                                        for (i in channelRows.indices) {
                                            channelRows[i] = channelRows[i].copy(isPreferred = i == index)
                                        }
                                    },
                                    modifier = Modifier.testTag("channel_${index}_preferred_radio"),
                                )
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = if (row.isPreferred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (row.isPreferred) "首选渠道入口" else "设为首选",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (row.isPreferred) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val wasPreferred = row.isPreferred
                                    channelRows.removeAt(index)
                                    if (wasPreferred && channelRows.isNotEmpty()) {
                                        channelRows[0] = channelRows[0].copy(isPreferred = true)
                                    }
                                },
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除渠道入口")
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ChannelPlatform.entries.forEach { platform ->
                                FilterChip(
                                    selected = row.platform == platform,
                                    onClick = {
                                        channelRows[index] = row.copy(
                                            platform = platform,
                                            bindAsSource = defaultBindAsSource(platform, row.rawTarget),
                                        )
                                    },
                                    label = { Text(platform.displayName) },
                                    modifier = Modifier.testTag("channel_${index}_platform_${platform.name}"),
                                )
                            }
                        }

                        OutlinedTextField(
                            value = row.rawTarget,
                            onValueChange = {
                                channelRows[index] = row.copy(
                                    rawTarget = it,
                                    bindAsSource = defaultBindAsSource(row.platform, it),
                                )
                            },
                            label = { Text("链接 / 口令 / 群名 *") },
                            placeholder = { Text(channelHint(row.platform)) },
                            minLines = 2,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("channel_${index}_target_input"),
                        )

                        if (row.platform == ChannelPlatform.MINI_PROGRAM) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("群接龙", "快团团").forEach { preset ->
                                    FilterChip(
                                        selected = row.label == preset,
                                        onClick = { channelRows[index] = row.copy(label = preset) },
                                        label = { Text(preset) },
                                        modifier = Modifier.testTag("channel_${index}_preset_$preset"),
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = row.label,
                            onValueChange = { channelRows[index] = row.copy(label = it) },
                            label = { Text("入口别名（选填）") },
                            placeholder = { Text("默认使用平台名：${row.platform.displayName}") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (row.platform == ChannelPlatform.WECHAT_GROUP) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = row.bindAsSource,
                                    onCheckedChange = { channelRows[index] = row.copy(bindAsSource = it) },
                                    modifier = Modifier.testTag("channel_${index}_bind_source"),
                                )
                                Text(
                                    "同时绑定为发团来源",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showNewGroupDialog) {
        var groupName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewGroupDialog = false },
            title = { Text("新建自定义分组") },
            text = {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it },
                    placeholder = { Text("输入分组名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (groupName.isNotBlank()) {
                            onCreateGroupInline(groupName) { created ->
                                selectedGroupIds = selectedGroupIds + created.id
                            }
                            showNewGroupDialog = false
                        }
                    },
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewGroupDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun EditorFormCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            content()
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

private fun duplicateCandidateDetail(candidate: DuplicateCandidate): String {
    val reason = candidate.reasons.joinToString("、") { item ->
        when (item) {
            DuplicateReason.NAME -> "名称"
            DuplicateReason.ALIAS -> "别名"
            DuplicateReason.CHANNEL -> "渠道"
        }
    }
    return if (DuplicateReason.CHANNEL in candidate.reasons && candidate.matchedOn.isNotBlank()) {
        "按${reason}匹配：${candidate.matchedOn}"
    } else {
        "按${reason}匹配"
    }
}

private fun channelHint(platform: ChannelPlatform): String = when (platform) {
    ChannelPlatform.MEITUAN -> "https://dpurl.cn/... 或美团口令"
    ChannelPlatform.TAOBAO_SHANGOU -> "整段淘宝闪购分享文本 / 口令 / 链接，原样粘贴保留"
    ChannelPlatform.TAOBAO_TMALL -> "整段淘宝/天猫分享文本、链接、口令或品牌店名"
    ChannelPlatform.JD -> "京东商品链接或品牌店名"
    ChannelPlatform.PDD -> "拼多多商品链接或品牌店名"
    ChannelPlatform.OFFLINE_MARKET -> "商超名称、门店位置等备注（不跳转外部 App）"
    ChannelPlatform.WECHAT_GROUP -> "微信群名称（跳转时自动复制）"
    ChannelPlatform.MINI_PROGRAM ->
        "${PlatformSchemes.WECHAT_SCHEME_PREFIX}... / ${PlatformSchemes.HTTPS}" +
            "${PlatformSchemes.WECHAT_BRIDGE_HOST}/... / " +
            "${PlatformSchemes.WECHAT_MINI_PROGRAM_TOKEN_PREFIX}... 或小程序名"
    ChannelPlatform.WEIDIAN -> "https://weidian.com/?userid=..."
    ChannelPlatform.CUSTOM_LINK -> "任意外链或备注文字"
}

private fun OnSiteKind.storefrontKind(): PlaceKind? = when (this) {
    OnSiteKind.RESTAURANT -> PlaceKind.RESTAURANT
    OnSiteKind.DRINK_SHOP -> PlaceKind.DRINK_SHOP
    else -> null
}
