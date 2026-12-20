package com.campuseats.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * 轻量说明入口（ⓘ）：把非核心解释性长文案收纳到点击弹窗里，保持主界面简洁清爽。
 */
@Composable
fun InfoHintIcon(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    val buttonModifier = if (tag != null) modifier.size(32.dp).testTag(tag) else modifier.size(32.dp)
    IconButton(
        onClick = { open = true },
        modifier = buttonModifier,
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = "${title}说明",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text("知道了")
                }
            },
        )
    }
}
