package com.campuseats.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*

@Composable
internal fun SectionHeading(key: String, sections: Map<String, String>, chapter: String?, back: () -> Unit) {
    val name = sections[key] ?: return
    if (sections.entries.first { it.value == name }.key == key) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (chapter == name) TextButton(onClick = back, modifier = Modifier.testTag("reader_chapter_return")) { Text("返回目录") }
        }
    }
}

@Composable
internal fun ReadingShelf(works: List<CatalogWork>, onRead: (CatalogWork) -> Unit) {
    works.groupBy { it.effectiveScopeKind() }.forEach { (kind, group) ->
        val title = when (kind) {
            SCOPE_REGION -> "附近地区"
            SCOPE_MULTI_CAMPUS -> "跨校区精选"
            SCOPE_ANYWHERE -> "不限地点食单"
            else -> "本校推荐"
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
        val lead = group.first()
        Card(modifier = Modifier.fillMaxWidth().testTag("campus_guide_card_${lead.id}").clickable { onRead(lead) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(lead.name, style = MaterialTheme.typography.headlineSmall)
                    Text(lead.author + " · " + (lead.merchants.size + lead.recommendations.size) + " 条推荐")
                    if (lead.note.isNotBlank()) Text(lead.note, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                GuideCover(lead)
            }
        }
        group.getOrNull(1)?.let { work ->
            GuideCard(work, work.merchants.firstOrNull()?.name) { onRead(work) }
        }
        group.drop(2).chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { work ->
                    Card(Modifier.weight(1f).testTag("campus_guide_card_${work.id}").clickable { onRead(work) }) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GuideCover(work)
                            Text(work.name, style = MaterialTheme.typography.titleMedium)
                            Text(work.author, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
