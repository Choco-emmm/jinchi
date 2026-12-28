package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.campus.SavedPublicWork

@Composable
internal fun SavedWorksSection(
    works: List<SavedPublicWork>,
    busy: Boolean,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (works.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, Modifier.testTag("saved_works")) {
        Text("收藏的食单（${works.size}）" + if (expanded) " 收起" else " 展开")
    }
    if (!expanded) return
    works.forEach { work ->
        val active = work.statusCode == SavedPublicWork.ACTIVE
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onOpen(work.workId) },
                enabled = active && !busy,
                modifier = Modifier.weight(1f).testTag("saved_open_${work.workId}"),
            ) {
                val version = if (active) "第${work.contentVersion}版" else "已下架"
                Text("${work.name} · ${work.author} · $version")
            }
            TextButton(
                onClick = { onRemove(work.workId) },
                enabled = !busy,
                modifier = Modifier.testTag("saved_remove_${work.workId}"),
            ) { Text("移出") }
        }
    }
}
