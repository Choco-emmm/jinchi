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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackCatalog
import kotlinx.coroutines.launch

private enum class Section(val label: String) { DISCOVER("发现"), IMPORTED("已导入"), CREATOR("创作中心") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusListsHost(
    container: AppContainer,
    startInCreator: Boolean,
    onMerchant: (String) -> Unit,
    onUpdate: () -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val store = container.campusListDraftStore
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(if (startInCreator) Section.CREATOR else Section.DISCOVER) }
    var drafts by remember { mutableStateOf(emptyList<CampusListDraft>()) }
    var draftRefresh by remember { mutableIntStateOf(0) }
    var syncRefresh by remember { mutableIntStateOf(0) }
    var publicationRefresh by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<RulePackCatalog?>(null) }
    var editing by remember { mutableStateOf<CampusListDraft?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun edit(draft: CampusListDraft?) {
        busy = true
        scope.launch {
            runCatching { container.backupService.rulePackCatalog() }
                .onSuccess {
                    editing = draft
                    catalog = draft?.resume(it) ?: it
                }
                .onFailure { onMessage("无法读取商家，请重试") }
            busy = false
        }
    }

    catalog?.let {
        RulePackExportHost(
            it, container, onCancel = { catalog = null }, onMessage = onMessage,
            draft = editing, savingDraft = busy,
            onSaveDraft = { draft ->
                busy = true
                scope.launch {
                    runCatching { store.save(draft) }
                        .onSuccess {
                            catalog = null
                            draftRefresh++
                            syncRefresh++
                        }
                        .onFailure { onMessage("无法保存草稿，请检查存储空间后重试") }
                    busy = false
                }
            },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("同校清单") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("campus_lists_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = section.ordinal) {
                Section.entries.forEach { item ->
                    Tab(selected = section == item, onClick = { section = item }, text = { Text(item.label) })
                }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (section) {
                    Section.DISCOVER -> DiscoverLists(
                        container, onUpdate, onMessage,
                        onOpenDraft = { draft ->
                            section = Section.CREATOR
                            edit(draft)
                        },
                    ) { section = Section.IMPORTED }
                    Section.IMPORTED -> ImportedLists(container, onMerchant, onMessage)
                    Section.CREATOR -> {
                        var login by remember { mutableStateOf(false) }
                        val author by container.authorAccount.author.collectAsState()
                        val mine = drafts.filter { it.owner == null || it.owner == author?.id }
                        AuthorAccountSection(container, login) { login = false }
                        LaunchedEffect(store, draftRefresh) {
                            runCatching { store.list() }
                                .onSuccess { drafts = it }
                                .onFailure { onMessage("无法读取本机草稿，请重试") }
                        }
                        PendingRuleSyncSection(
                            account = container.authorAccount,
                            syncService = container.campusRuleSyncService,
                            refreshSignal = syncRefresh,
                            onDraftsChanged = { draftRefresh++ },
                            onWorksChanged = { publicationRefresh++ },
                            onMessage = onMessage,
                        )
                        Button(onClick = { edit(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("制作清单")
                        }
                        Text("本机草稿", style = MaterialTheme.typography.titleMedium)
                        Text("草稿只保存在这台设备上。无需登录，保存不会投稿。")
                        mine.forEach { draft ->
                            OutlinedButton(onClick = { edit(draft) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                Text(draft.name.ifBlank { draft.merchants.values.first().name + "等 ${draft.merchants.size} 家" })
                            }
                        }
                        PublicationSection(
                            account = container.authorAccount,
                            drafts = mine,
                            onEdit = { edit(it) },
                            onLogin = { login = true },
                            refreshSignal = publicationRefresh,
                            onWorksLoaded = { owner, loaded ->
                                runCatching { container.campusRuleSyncService.syncWorks(owner, loaded) }
                                syncRefresh++
                            },
                            onWorkSubmitted = { owner, draft, submitted ->
                                runCatching { container.campusRuleSyncService.recordSubmittedWork(owner, draft, submitted) }
                                syncRefresh++
                            },
                        )
                    }
                }
            }
        }
    }
}
