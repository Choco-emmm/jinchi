package com.campuseats.ui.merchant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import com.campuseats.ui.theme.WarmPaperPalette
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
    initialSection: String? = null,
    aiNotes: Boolean = true,
    onAiNotes: (Boolean) -> Unit = {},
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
        mutableStateOf(combinedNotes(existingMerchant?.notes, existingMerchant?.personalReview))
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

    val groupMode = supplyMode == SupplyMode.CAMPUS_GROUP_MEAL || supplyMode == SupplyMode.ONLINE_BAKERY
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
                personalReview = null,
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
                        bindAsWatchSource = groupMode && row.bindAsSource,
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
        containerColor = Paper.page,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Paper.page,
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Paper.page)
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                HorizontalDivider(color = Paper.edge)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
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
                    PaperAction("保存", onSaveClicked, Modifier.testTag("save_merchant_button"))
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
            EditorFormCard(
                title = "基本资料",
                icon = Icons.Default.Storefront,
                tint = Paper.mint,
                iconTint = Paper.green,
                initial = initialSection == null,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "商家主名 *",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Paper.ink,
                    )
                    BasicTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(
                            color = Paper.ink,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp)
                            .testTag("merchant_name_input"),
                        decorationBox = { inner ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                if (name.isEmpty()) {
                                    Text(
                                        "例如：米里食堂",
                                        color = Paper.muted,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                PaperDash()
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
                EditorPicker("商家类型", supplyMode.displayName, Icons.Default.Storefront) { close ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SupplyMode.all.forEach { mode ->
                    FilterChip(
                        selected = supplyMode == mode,
                        onClick = { supplyMode = mode; close() },
                        label = { Text(mode.displayName) },
                        modifier = Modifier.testTag("supply_mode_${mode.code}"),
                    )
                }
            }
                }
                PaperDash()
                EditorPicker("出摊节奏", schedule.displayName, Icons.Default.Schedule) { close ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MerchantSchedule.entries.forEach { option ->
                    FilterChip(
                        selected = schedule == option,
                        onClick = { schedule = option; close() },
                        label = { Text(option.displayName) },
                        modifier = Modifier.testTag("schedule_${option.code}"),
                    )
                }
            }
                }
                PaperDash()
            // 商家印象
            SectionHeader("商家印象")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MerchantStance.entries.forEach { item ->
                        val selected = stance == item
                        Surface(
                            color = if (selected) Paper.mint else Paper.page,
                            border = BorderStroke(
                                if (selected) 1.5.dp else 1.dp,
                                if (selected) Paper.green else Paper.edge,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .selectable(selected = selected) { stance = item }
                                .testTag("stance_${item.name}"),
                        ) {
                            Text(
                                item.displayName,
                                color = if (selected) Paper.green else Paper.ink,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
                            )
                        }
                    }
                }
                var extras by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { extras = !extras }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "别名与自定义分组",
                        Modifier.weight(1f),
                        color = Paper.green,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Icon(
                        if (extras) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Paper.green,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (extras) {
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
            }
            EditorFormCard(
                title = if (supplyMode == SupplyMode.ON_SITE) "渠道与位置" else "渠道入口",
                icon = Icons.Default.LocationOn,
                tint = Paper.yellow,
                iconTint = Paper.ink,
                initial = initialSection == "channels",
            ) {
                if (supplyMode == SupplyMode.ON_SITE) {
                    EditorPicker(
                        "位置 / 所属食堂",
                        linkedPlace?.name ?: canteens.find { it.id == linkedCanteenId }?.name
                            ?: storefronts.find { it.id == storefrontId }?.name ?: "选择",
                        Icons.Default.LocationOn,
                    ) { close ->
                if (existingMerchant?.placeId == null) {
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
                } else if (linkedPlace != null && !linkedPlace.isStall) {
                    Text("已关联 · " + linkedPlace.name)
                }
                if (venueKind == OnSiteKind.CANTEEN && existingMerchant?.placeId == null || linkedPlace?.isStall == true) {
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
                        TextButton(onClick = close) { Text("完成") }
                    }
                }
            // 0..N 个渠道入口
            val channelEdge = Paper.edge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawRoundRect(
                            channelEdge,
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                1.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
                            ),
                        )
                    }
                    .clickable {
                        channelRows.add(
                            EditableChannelRow(
                                platform = ChannelPlatform.MEITUAN,
                                isPreferred = false,
                            ),
                        )
                    }
                    .padding(vertical = 12.dp)
                    .testTag("add_channel_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = Paper.green, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("添加渠道入口", color = Paper.green, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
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

                        if (groupMode && row.platform == ChannelPlatform.MINI_PROGRAM) {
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

                        if (groupMode && row.platform == ChannelPlatform.WECHAT_GROUP) {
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
            EditorFormCard(
                title = "菜单与对外介绍",
                icon = Icons.Default.Menu,
                tint = Paper.peach,
                iconTint = Paper.hot,
                initial = initialSection == "menu",
            ) {
                // 轻量本期菜单：手动粘贴 / 截图 AI 提取菜名与参考价；本地只兜底文字识别。
                if (onRecognizeMenuImage != null && visionDecision !is com.campuseats.core.VisionDecision.EntryHidden) {
                    val menuEdge = Paper.edge
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawRoundRect(
                                    menuEdge,
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                                        1.dp.toPx(),
                                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
                                    ),
                                )
                            }
                            .clickable(enabled = !menuRecognizing) {
                                if (menuEntryDisabled || visionDecision == null) showVisionGuide = true
                                else pickMenuScreenshot.launch("image/*")
                            }
                            .padding(vertical = 12.dp)
                            .testTag("merchant_menu_recognize"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.CropFree, contentDescription = null, tint = Paper.green, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                menuRecognizing -> "识别中…"
                                menuEntryDisabled -> "识图暂不可用"
                                else -> "截图识别菜单"
                            },
                            color = Paper.green,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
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
                    placeholder = { Text("对外展示：主打口味、适合人群；私人备注不进分享") },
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
            }
            EditorFormCard(
                title = if (groupMode) "备注与团购规律" else "备注",
                icon = Icons.Default.EditNote,
                tint = Paper.lavender,
                iconTint = Paper.ink,
                initial = initialSection == "notes",
            ) {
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
                NotesPrivacy(aiNotes, onAiNotes)
                if (groupMode) {
                    Text("发团规律可同步到食单", color = Paper.green)
                OutlinedTextField(
                    value = ruleNote,
                    onValueChange = { ruleNote = it },
                    label = { Text("发团规律说明 / 截单规律") },
                    placeholder = { Text("如：每天中午 12 点开团、周三不出摊、口令含“今天的团”") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_rule_note"),
                )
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

internal object Paper {
    private val dark: Boolean @Composable get() = MaterialTheme.colorScheme.background.luminance() < .5f
    val page: Color @Composable get() = if (dark) WarmPaperPalette.PaperDark else WarmPaperPalette.PaperLight
    val card: Color @Composable get() = if (dark) WarmPaperPalette.CardDark else WarmPaperPalette.CardLight
    val edge: Color @Composable get() = if (dark) WarmPaperPalette.LineDark else WarmPaperPalette.LineLight
    val ink: Color @Composable get() = if (dark) WarmPaperPalette.InkDark else WarmPaperPalette.InkLight
    val muted: Color @Composable get() = if (dark) WarmPaperPalette.MutedDark else WarmPaperPalette.MutedLight
    val green: Color @Composable get() = if (dark) WarmPaperPalette.GreenDark else WarmPaperPalette.GreenLight
    val hot: Color @Composable get() = if (dark) WarmPaperPalette.HotDark else WarmPaperPalette.HotLight
    val yellow: Color @Composable get() = if (dark) WarmPaperPalette.PaleDark else WarmPaperPalette.PaleLight
    val mint: Color @Composable get() = if (dark) WarmPaperPalette.MintDark else WarmPaperPalette.MintLight
    val peach: Color @Composable get() = if (dark) WarmPaperPalette.PeachDark else WarmPaperPalette.PeachLight
    val lavender: Color @Composable get() = if (dark) WarmPaperPalette.LavenderDark else WarmPaperPalette.LavenderLight
    val blush: Color @Composable get() = if (dark) WarmPaperPalette.BlushDark else WarmPaperPalette.BlushLight
}

@Composable
internal fun PaperCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = Paper.card, contentColor = Paper.ink,
        border = BorderStroke(1.dp, Paper.edge), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun PaperDash() {
    val edge = Paper.edge
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(edge, androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(size.width, 0f),
            1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    }
}

@Composable
internal fun PaperAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shape = RoundedCornerShape(14.dp)
    val ink = WarmPaperPalette.InkLight
    Button(onClick, enabled = enabled, shape = shape, border = BorderStroke(1.5.dp, ink),
        modifier = modifier.fillMaxWidth().background(ink, shape).padding(bottom = 2.dp).height(48.dp),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = WarmPaperPalette.ActionOrange, contentColor = ink)) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun NotesPrivacy(enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("默认不分享", Modifier.weight(1f), color = Paper.muted)
        TextButton(onClick = { change(!enabled) }) {
            Text(if (enabled) "可用于 AI 推荐 ›" else "AI 不使用 ›", color = Paper.green)
        }
    }
}

internal fun combinedNotes(notes: String?, review: String?) =
    listOfNotNull(notes, review).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n\n")

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun EditorPicker(
    label: String,
    value: String,
    icon: ImageVector? = null,
    content: @Composable (() -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { open = true }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Paper.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, Modifier.weight(1f), color = Paper.ink, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Paper.green, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Paper.green, modifier = Modifier.size(18.dp))
    }
    if (open) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { open = false }, containerColor = Paper.card) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            SectionHeader(label)
            content { open = false }
        }
    }
}

@Composable
private fun EditorFormCard(
    title: String,
    icon: ImageVector,
    tint: Color,
    iconTint: Color,
    initial: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initial) }
    PaperCard {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).background(tint, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Text(title, Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.Bold, color = Paper.ink)
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = Paper.ink,
                modifier = Modifier.size(20.dp),
            )
        }
        if (expanded) content()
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
