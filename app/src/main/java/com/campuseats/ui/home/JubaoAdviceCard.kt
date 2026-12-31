package com.campuseats.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.JubaoAdvice

@Composable
internal fun JubaoAdviceCard(advice: JubaoAdvice, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("jubao_advice"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            advice.message,
            Modifier.weight(1f).padding(vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onDismiss, modifier = Modifier.testTag("jubao_dismiss")) {
            Text("关闭")
        }
    }
}
