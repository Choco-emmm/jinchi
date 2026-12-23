package com.campuseats.ui.groupbuy

import androidx.compose.runtime.*
import com.campuseats.capture.IrregularSourceUpgradeEvaluator
import com.campuseats.capture.IrregularSourceUpgradeHint
import com.campuseats.core.AppContainer
import com.campuseats.parser.ParseMode
import com.campuseats.ui.settings.SourceConsentDialog
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.WatchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class SourceUpgrades(
    val hints: Map<String, IrregularSourceUpgradeHint>,
    val upgrade: (WatchSource) -> Unit,
    val dismiss: (String) -> Unit,
)

@Composable
internal fun rememberSourceUpgrades(
    app: AppContainer,
    sources: List<WatchSource>,
    activities: List<GroupBuyActivity>,
    configured: Boolean,
    message: (String) -> Unit,
): SourceUpgrades {
    val scope = rememberCoroutineScope()
    var locallyDismissed by remember(app) { mutableStateOf(emptySet<String>()) }
    val snoozed by remember(app) {
        app.preferencesRepository.observeSnoozedSourceUpgradeHints()
    }.collectAsState(initial = emptySet())
    val dismissed = snoozed + locallyDismissed
    val counts by remember(app) {
        app.preferencesRepository.observeFalsePositiveDeleteCounts()
    }.collectAsState(initial = emptyMap())
    val hints = remember(counts, sources, activities, configured, dismissed) {
        IrregularSourceUpgradeEvaluator.evaluate(
            sources, activities, app.clock.nowEpochMillis(), configured, dismissed, counts,
        )
    }
    var pending by remember(app) { mutableStateOf<WatchSource?>(null) }
    pending?.let { source ->
        val preferences by remember(app) {
            app.preferencesRepository.observePreferences()
        }.collectAsState(initial = null)
        val prefs = preferences ?: return@let
        if (prefs.l2BaseUrl.isNotBlank()) {
            com.campuseats.ui.settings.SourceConsentDialog(
                source.sourceName, ParseMode.AI_ENHANCED, prefs, { pending = null },
            ) {
                pending = null
                scope.launch {
                    try {
                        app.watchSourceRepository.setParseMode(source.id, ParseMode.AI_ENHANCED)
                        message("已为“${source.sourceName}”开启智能增强")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        message(e.message ?: "切换智能增强失败")
                    }
                }
            }
        }
    }
    return SourceUpgrades(
        hints,
        upgrade = { pending = it },
        dismiss = { sourceId ->
            locallyDismissed = locallyDismissed + sourceId
            scope.launch { app.preferencesRepository.snoozeSourceUpgradeHint(sourceId) }
        },
    )
}
