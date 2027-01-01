package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.ui.components.JinchiBowl
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.theme.PosterPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PostcardPaper(content: @Composable ColumnScope.() -> Unit) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("share_postcard"),
        shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, line),
    ) {
        Column {
            Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                val step = 22.dp.toPx()
                for (i in 0..(size.width / step).toInt()) {
                    drawRect(if (i % 2 == 0) PosterPalette.posterGreen else PosterPalette.posterOrange,
                        Offset(i * step, 0f), Size(step * .6f, size.height))
                }
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    JinchiBowl(Modifier.size(24.dp))
                    Text("今吃 Jinchi", Modifier.weight(1f).padding(start = 6.dp), fontWeight = FontWeight.Bold)
                }
                content()
            }
        }
    }
}

@Composable
internal fun SharePostcardPreviewCard(
    target: String, scope: String?, count: Int = 0, days: Int? = null,
    publicValidity: String = "食单下架或撤销后失效",
    artwork: String = target, picture: String? = null, credit: String? = null,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("share_postcard"),
        shape = MaterialTheme.shapes.large,
        color = if (dark) PosterPalette.miniDarkPaper else PosterPalette.framePaper,
        contentColor = if (dark) PosterPalette.framePaper else PosterPalette.ink,
        border = BorderStroke(1.dp, if (dark) PosterPalette.posterDarkRim else PosterPalette.posterRim),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        JinchiBowl(Modifier.size(18.dp))
                        Text("今吃 Jinchi", style = MaterialTheme.typography.labelMedium)
                    }
                    Text(target, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                }
                FoodArtImage(FoodArtInput(item = artwork, itemChoice = picture), Modifier.size(60.dp))
            }
            if (!credit.isNullOrBlank()) Text(credit, style = MaterialTheme.typography.bodyMedium)
            val summary = listOfNotNull(scope?.takeIf { it.isNotBlank() }, "$count 家".takeIf { count > 0 })
            if (summary.isNotEmpty()) Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (days == null) Text(publicValidity, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun durationLabel(days: Int) = if (days == 1) "24 小时" else "$days 天"

@Composable
internal fun ShareDuration(days: Int, enabled: Boolean, select: (Int) -> Unit) {
    Text("有效期", style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth()) {
        listOf(1, 7, 30).forEach { value ->
            TextButton(
                onClick = { select(value) }, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = days == value },
                contentPadding = PaddingValues(2.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = if (days == value) MaterialTheme.colorScheme.primaryContainer
                        else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (days == value) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.primary,
                ),
            ) { Text(durationLabel(value)) }
        }
    }
}

@Composable
internal fun ShareCheck(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox, onValueChange = change).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
internal fun SharePostcardDialog(
    selection: Any, busy: Boolean, setBusy: (Boolean) -> Unit, close: () -> Unit,
    generate: suspend () -> String, copy: (String) -> Unit,
    title: (@Composable () -> Unit)? = null, ready: Boolean = true, label: String = "生成并复制", tag: String = "share_confirm",
    publicLayout: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var generated by remember(selection) { mutableStateOf<String?>(null) }
    var failure by remember(selection) { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val enabled = !busy && !submitting
    val confirm: @Composable () -> Unit = {
        Button(enabled = enabled && ready, modifier = Modifier.testTag(tag), onClick = {
            if (submitting) return@Button
            failure = null
            submitting = true
            setBusy(true)
            scope.launch {
                try {
                    val text = generated ?: generate().also { generated = it }
                    copy(text)
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = if (generated != null) "复制失败，请重试。" else shareFailure(e)
                } finally {
                    submitting = false
                    setBusy(false)
                }
            }
        }) { Text(if (submitting) "处理中…" else if (failure != null) "重试" else label) }
    }
    val cancel: @Composable () -> Unit = {
        TextButton(enabled = enabled, onClick = close) { Text("取消") }
    }
    if (publicLayout) {
        Dialog(onDismissRequest = { if (enabled) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                Modifier.widthIn(max = 540.dp).fillMaxWidth().fillMaxHeight(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                    Text("分享食单", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
                    failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        cancel()
                        confirm()
                    }
                }
            }
        }
    } else AlertDialog(
        onDismissRequest = { if (enabled) close() },
        title = title,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content)
        },
        confirmButton = {
            Column {
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                confirm()
            }
        },
        dismissButton = cancel,
    )
}
