package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.campuseats.core.AppContainer
import com.campuseats.notify.ActiveNotificationSourceItem
import com.campuseats.notify.ActiveNotificationSourceMerger
import com.campuseats.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest

private const val MAX_AGE = 48L * 60 * 60 * 1000

internal fun laterLinkKey(name: String): String =
    MessageDigest.getInstance("SHA-256").digest(BoundSourceMatcher.normalizeName(name).toByteArray())
        .joinToString("") { "%02x".format(it) }

internal fun laterGroupLinks(
    shops: List<ImportedMerchantItem>,
    candidates: List<RecommendedGroupCandidate>,
    bound: Set<String>,
    dismissed: Set<String>,
    now: Long,
    granted: Boolean,
): List<MerchantGroupLinkRecommendation> {
    if (!granted) return emptyList()
    val eligible = candidates.filter {
        it.lastActiveEpochMillis in (now - MAX_AGE)..now &&
            (dismissed.isEmpty() || laterLinkKey(it.groupName) !in dismissed)
    }
    return GroupLinkRecommendationMatcher.match(shops, bound, eligible, granted)
        .sortedByDescending { it.candidates.maxOfOrNull { group -> group.lastActiveEpochMillis } }
}

@Composable
internal fun LaterGroupLink(
    container: AppContainer,
    merchants: List<MerchantProfile>,
    sources: List<WatchSource>,
    logs: List<CaptureAuditLog>,
    prefs: UserPreferences,
    message: (String) -> Unit,
) {
    val imported by remember(container) {
        container.database.publicGroupTemplateDao().observeImportedMerchantIds()
    }.collectAsState(emptyList())
    val shops = remember(merchants, imported) {
        val ids = imported.toSet()
        merchants.map { it.merchant }.filter {
            it.id in ids && !it.isArchived && it.deletedAtEpochMillis == null && it.supplyMode.supportsGroupBuyActivity
        }.map { ImportedMerchantItem(it.id, it.name, it.supplyMode.code, "", false, false) }
    }
    if (shops.isEmpty()) return
    val bound = remember(sources) { sources.mapNotNull { it.merchantId }.toSet() }
    if (shops.all { it.localId in bound }) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var granted by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf(emptyList<ActiveNotificationSourceItem>()) }
    var now by remember { mutableStateOf(container.clock.nowEpochMillis()) }
    LaunchedEffect(lifecycle, container) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    granted = container.notificationGateway.isPermissionGranted()
                    sessions = if (granted) try {
                        container.activeNotificationSource.activeSessions()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) { emptyList() } else emptyList()
                    now = container.clock.nowEpochMillis()
                    delay(60_000)
                }
            } finally {
                granted = false
                sessions = emptyList()
            }
        }
    }
    if (!granted) return
    val context = LocalContext.current
    val local = remember(context) { context.getSharedPreferences("food_list_group_hints", 0) }
    var hidden by remember(local) { mutableStateOf(local.getStringSet("hidden", emptySet()).orEmpty().toSet()) }
    val matches = remember(shops, sessions, logs, sources, prefs.ignoredSources, hidden, now) {
        val recent = ActiveNotificationSourceMerger.merge(
            sessions, logs, sources.map { it.sourceName }.toSet(), prefs.ignoredSources.toSet(), container.clock,
        ).filter { ActiveNotificationSourceMerger.isGroupChatCandidate(it) }
            .map { RecommendedGroupCandidate(it.groupName, it.sourceApp, it.lastActiveEpochMillis) }
        laterGroupLinks(shops, recent, bound, hidden, maxOf(now, container.clock.nowEpochMillis()), granted)
    }
    var reviewing by remember { mutableStateOf<MerchantGroupLinkRecommendation?>(null) }
    val item = reviewing ?: matches.firstOrNull() ?: return
    val shop = item.merchant
    val options = item.candidates
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val templates = rememberGroupLinkTemplates(container.watchSourceRepository, listOf(shop.localId), message)
    val direct = remember(item, templates, prefs.globalKeywords, prefs.newSourceAtAll) {
        if (item.confidence != GroupMatchConfidence.HIGH || options.size != 1) null
        else GroupListSourceDraft(shop.localId, options.single().groupName)
            .withGroupRule(templates?.get(shop.localId).orEmpty(), null, prefs.globalKeywords, prefs.newSourceAtAll)
            .takeIf { !it.needsChoice && !it.needsExpansionConsent && it.draft.publicTemplateId != null }
    }
    fun submit(selected: List<GroupListSourceDraft>, manual: List<GroupListSourceDraft>) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val allowed = container.notificationGateway.isPermissionGranted()
                if (!allowed || selected.any { draft ->
                        matches.none { match -> match.merchant.localId == draft.merchantId &&
                            match.candidates.any { it.groupName == draft.sourceName } }
                    }) {
                    granted = allowed
                    reviewing = null
                    message("候选群已变化，请重新核对")
                    return@launch
                }
                val result = commitRecommendedGroupLinks(selected, manual, allowed,
                    container.watchSourceRepository, prefs.globalKeywords)
                reviewing = null
                message(when {
                    result.boundCount == 0 -> "该群或商家已关联，请在商家详情核对"
                    result.appliedRuleCount > 0 -> "已关联并套用规则"
                    else -> "已关联，等待第一条群通知"
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message("关联失败，请重新核对群和规则")
            } finally {
                busy = false
            }
        }
    }
    Surface(Modifier.fillMaxWidth().testTag("later_group_link"), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Column {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("是${shop.name}的群吗？", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (options.size > 1) "${options.size} 个可能的群" else options.first().groupName,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(enabled = !busy, onClick = {
                    hidden = (hidden + options.map { laterLinkKey(it.groupName) }).toList().takeLast(100).toSet()
                    local.edit().putStringSet("hidden", hidden).apply()
                }) { Text("忽略") }
                TextButton(enabled = !busy, onClick = { reviewing = item }) {
                    Text(if (direct == null) "核对关联" else "详情")
                }
            }
            if (direct != null) {
                TextButton(enabled = !busy, onClick = { submit(listOf(direct.draft), emptyList()) },
                    modifier = Modifier.align(Alignment.End).testTag("later_link_apply")) {
                    Text("关联并使用食单规则")
                }
            }
        }
    }
    if (reviewing == null) return
    GroupLinkRecommendationDialog(
        unlinkedMerchants = listOf(shop), recommendations = listOf(item),
        allAuthorizedCandidates = options, hasNotificationAccess = granted,
        zoneId = container.clock.zoneId(), scopedMerchantId = shop.localId,
        submitting = busy, publicTemplates = templates, globalKeywords = prefs.globalKeywords,
        defaultTriggerAtAll = prefs.newSourceAtAll,
        onConfirm = ::submit,
        onDismiss = { reviewing = null },
    )
}
