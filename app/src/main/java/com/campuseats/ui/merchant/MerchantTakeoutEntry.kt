package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.campuseats.core.ChannelLaunchOutcome
import com.campuseats.core.ChannelLaunchStatus
import com.campuseats.core.ChannelLauncher
import com.campuseats.core.PlatformSchemes
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantProfile
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

private val Context.takeoutPreferences by preferencesDataStore(name = "takeout_search")
internal val LocalTakeoutPreferences = staticCompositionLocalOf<DataStore<Preferences>?> { null }
private val savedPlatformKey = stringPreferencesKey("platform")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MerchantTakeoutEntry(
    profile: MerchantProfile,
    launcher: ChannelLauncher,
    skipGuide: Boolean,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    present: (ChannelLaunchOutcome) -> Unit,
) {
    val store = LocalTakeoutPreferences.current ?: LocalContext.current.takeoutPreferences
    val settings by remember(store) {
        store.data.catch { error ->
            if (error !is IOException) throw error
            emit(emptyPreferences())
        }
    }.collectAsState(initial = null)
    val prefs = settings ?: return
    val platforms = ChannelLauncher.takeoutPlatforms
    val saved = platforms.firstOrNull { it.name == prefs[savedPlatformKey] }
    val entries = profile.channels.filter { it.platform in platforms && it.rawTarget.isNotBlank() }
        .sortedByDescending { it.isPreferred }
    var temporary by remember(profile.merchant.id) { mutableStateOf<ChannelPlatform?>(null) }
    val selected = temporary ?: entries.firstOrNull()?.platform ?: saved ?: platforms.first()
    val configured = entries.firstOrNull { it.platform == selected }
    var searchByName by remember(profile.merchant.id, configured) { mutableStateOf(false) }
    val entry = if (searchByName) null else configured
    val name = profile.merchant.name
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        platforms.forEach { platform ->
            FilterChip(
                selected = platform == selected,
                onClick = { temporary = platform },
                label = { Text(platform.displayName) },
            )
        }
        TextButton(
            onClick = {
                scope.launch {
                    try {
                        store.edit {
                            if (selected == saved) {
                                it.remove(savedPlatformKey)
                            } else {
                                it[savedPlatformKey] = selected.name
                            }
                        }
                    } catch (_: IOException) {
                        showMessage("常用平台未保存，仍可继续搜索")
                    }
                }
            },
        ) {
            Text(if (selected == saved) "取消常用平台" else "设为常用平台")
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = {
            val outcome = if (entry != null) {
                launcher.launch(entry, name, skipGuide)
            } else {
                launcher.searchTakeout(name, selected, skipGuide)
            }
            val unavailable = outcome.status == ChannelLaunchStatus.COPIED_ONLY ||
                outcome.status == ChannelLaunchStatus.COPIED_APP_NOT_INSTALLED
            if (entry != null && unavailable) {
                searchByName = true
            }
            present(outcome)
        }) {
            val target = entry?.rawTarget.orEmpty().trim()
            val action = when {
                entry == null -> "复制店名并打开${selected.displayName}"
                selected == ChannelPlatform.MEITUAN && PlatformSchemes.isMeituanDirectUri(target) -> "打开美团店铺"
                selected == ChannelPlatform.MEITUAN -> "复制店名并打开美团"
                PlatformSchemes.isTaobaoDirectUri(target) -> "打开淘宝闪购店铺"
                target == name -> "复制店名并打开淘宝闪购"
                else -> "复制分享内容并打开淘宝闪购"
            }
            Text(action)
        }
        TextButton(onClick = { present(launcher.copyMerchantName(name)) }) {
            Text("复制店名")
        }
    }
}
