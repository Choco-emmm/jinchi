package com.campuseats.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.*
import com.campuseats.storage.UserPreferencesRepository
import java.io.IOException
import kotlinx.coroutines.launch

internal val LocalFoodArt = compositionLocalOf { FoodArtChoices(emptyList()) }
private val LocalRepository = staticCompositionLocalOf<UserPreferencesRepository?> { null }

@Composable
internal fun ProvideFoodArt(repository: UserPreferencesRepository, content: @Composable () -> Unit) {
    val values by remember(repository) { repository.observeFoodArtChoices() }.collectAsState(emptyList())
    CompositionLocalProvider(
        LocalRepository provides repository,
        LocalFoodArt provides remember(values) { FoodArtChoices(values) },
        content = content,
    )
}

@Composable
internal fun FoodArtPicker(input: FoodArtInput) {
    val repository = LocalRepository.current ?: return
    val target = input.artTarget() ?: return
    val choices = LocalFoodArt.current
    val selected = choices.selection(input)
    val title = if (input.merchantView) "商家选图" else "商品选图"
    var open by remember(target) { mutableStateOf(false) }
    TextButton(
        onClick = { open = true },
        modifier = Modifier.testTag(FoodArtTags.chosen(selected)),
    ) {
        if (!input.merchantView) {
            val picture = foodPictures.getValue(choices.resolve(input).id)
            Image(painterResource(picture.drawable), null, Modifier.size(40.dp))
        }
        Text(title)
        Text(if (selected == null) " · 自动" else " · 已手选")
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var draft by remember(target) { mutableStateOf(selected) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val preview = foodPictures.getValue(draft ?: resolveFoodArt(input).id)
    AlertDialog(
        onDismissRequest = { if (!saving) open = false },
        title = { Text(if (input.merchantView) "选择商家代表图" else "选择商品插画") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(when {
                    input.merchantView -> "仅更改商家代表图"
                    target.merchantId == null -> "仅更改这批囤货"
                    else -> "用于这家商家的同款商品"
                })
                Image(
                    painterResource(preview.drawable), preview.name,
                    Modifier.size(88.dp).testTag(FoodArtTags.preview(preview.key)),
                )
                Text(if (draft == null) "自动 · ${preview.name}" else preview.name)
                TextButton(onClick = { draft = null }, enabled = !saving) { Text("恢复自动") }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(68.dp),
                    modifier = Modifier.fillMaxWidth().height(224.dp),
                ) {
                    items(foodPictures.values.toList(), key = { it.key }) { picture ->
                        Surface(
                            onClick = { draft = picture.key },
                            enabled = !saving,
                            shape = MaterialTheme.shapes.medium,
                            color = if (draft == picture.key) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.testTag(FoodArtTags.pick(picture.key)),
                        ) {
                            Image(painterResource(picture.drawable), picture.name, Modifier.size(68.dp).padding(4.dp))
                        }
                    }
                }
                if (failed) Text("选图保存失败，请重试", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(
                onClick = { open = false }, enabled = !saving,
                modifier = Modifier.testTag(FoodArtTags.CANCEL),
            ) { Text("取消") }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            repository.setFoodArtChoice(target, draft)
                            open = false
                        } catch (_: IOException) {
                            failed = true
                            saving = false
                        }
                    }
                },
            ) { Text("确认选图") }
        },
    )
}
