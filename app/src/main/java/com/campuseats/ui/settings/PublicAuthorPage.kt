package com.campuseats.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.CampusListService
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.PublicAuthor
import com.campuseats.campus.publicAuthor
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun PublicAuthorPage(
    service: CampusListService,
    source: CatalogWork,
    onOpenWork: (CatalogWork) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var retry by remember(source.id) { mutableIntStateOf(0) }
    var author by remember(source.id, retry) { mutableStateOf<PublicAuthor?>(null) }
    var error by remember(source.id, retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(service, source.id, retry) {
        try {
            author = service.publicAuthor(source)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            error = when ((e as? CampusServiceError)?.reason) {
                "author_unavailable" -> "原食单已不可见，暂时无法查看作者。"
                "not_found" -> "食单服务暂未开放作者主页。"
                else -> "暂时无法连接食单服务，联网后再试。"
            }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("public_author_page"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("public_author_back")) { Text("返回食单") }
        val page = author
        if (page == null) {
            Text(error ?: "正在查看公开食单…")
            if (error != null) TextButton(onClick = { retry++ }) { Text("重试") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    val icons = listOf("草莓", "寿司", "馒头", "饭团", "牛角包", "煎蛋")
                    val avatar = icons[page.nickname.hashCode().mod(icons.size)]
                    FoodArtImage(FoodArtInput(item = avatar), Modifier.size(64.dp).padding(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(page.nickname, style = MaterialTheme.typography.titleLarge)
                    val location = listOf(page.profile.school, page.profile.campus).filter { it.isNotBlank() }
                    if (location.isNotEmpty()) Text(location.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (page.profile.bio.isNotBlank()) Text(page.profile.bio)
            Text("公开食单 · ${page.works.size}", style = MaterialTheme.typography.titleMedium)
            page.works.forEach { work ->
                Card(onClick = { onOpenWork(work) }, modifier = Modifier.fillMaxWidth().testTag("public_author_work_${work.id}")) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(work.name, style = MaterialTheme.typography.titleMedium)
                        val date = Instant.ofEpochSecond(work.updated).atZone(ZoneId.systemDefault()).toLocalDate()
                        Text("${date} 更新 · ${work.importCount} 台设备已导入",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
