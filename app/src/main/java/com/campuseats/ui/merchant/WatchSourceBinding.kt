package com.campuseats.ui.merchant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.WatchSourceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 发团来源绑定编排：新增来源，以及商家保存时把勾选「同时绑定为发团来源」的
 * 纯群名微信群入口一并绑定；失败分支显式汇总到提示条，不在编排层静默吞掉。
 */
class WatchSourceBindingCoordinator internal constructor(
    private val repository: WatchSourceRepository,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit,
    private val onShareableSaved: ((String?) -> Unit)? = null,
) {
    private fun notifySaved(message: String?) {
        val handler = onShareableSaved
        if (handler != null) {
            handler(message)
        } else if (!message.isNullOrBlank()) {
            onMessage(message)
        }
    }

    fun addSource(
        merchantId: String,
        name: String,
        type: WatchSourceType,
        keywordList: StoredKeywordList,
        pickupPointIds: List<String> = emptyList(),
        triggerMode: TriggerMode = TriggerMode.CONDITIONAL,
        parseMode: ParseMode = ParseMode.LOCAL_ONLY,
        triggerAtAll: Boolean? = null,
        triggerSenders: List<String> = emptyList(),
        triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
        triggerKeywords: List<String> = emptyList(),
        publicTemplateId: String? = null,
        confirmTriggerExpansion: Boolean = false,
    ) {
        scope.launch {
            runCatching {
                repository.save(
                    merchantId = merchantId,
                    sourceName = name,
                    sourceType = type,
                    keywordList = keywordList,
                    pickupPointIds = pickupPointIds,
                    triggerMode = triggerMode,
                    parseMode = parseMode,
                    triggerAtAll = triggerAtAll,
                    triggerSenders = triggerSenders,
                    triggerAttachments = triggerAttachments,
                    triggerKeywords = triggerKeywords,
                    publicTemplateId = publicTemplateId,
                    confirmTriggerExpansion = confirmTriggerExpansion,
                )
            }.onSuccess { notifySaved("已绑定发团来源：$name") }
                .onFailure { onMessage(it.message ?: "绑定发团来源失败") }
        }
    }

    fun applyPublicTemplate(
        sourceId: String,
        templateId: String,
        globalKeywords: StoredKeywordList,
        confirmTriggerExpansion: Boolean,
    ) {
        scope.launch {
            runCatching {
                repository.applyPublicTemplate(
                    sourceId = sourceId,
                    templateId = templateId,
                    globalKeywords = globalKeywords,
                    confirmTriggerExpansion = confirmTriggerExpansion,
                )
            }.onSuccess { source -> onMessage("已将参考规则套用到 ${source.sourceName}") }
                .onFailure { onMessage(it.message ?: "套用参考规则失败") }
        }
    }

    fun bindFlagged(merchantId: String, draft: MerchantDraft) {
        draft.channels
            .filter { it.bindAsWatchSource }
            .forEach { channel ->
                val target = channel.rawTarget.trim()
                if (target.isEmpty()) return@forEach
                scope.launch {
                    runCatching {
                        repository.save(
                            merchantId = merchantId,
                            sourceName = target,
                            sourceType = WatchSourceType.GROUP_CHAT,
                        )
                    }.onSuccess { notifySaved(null) }
                        .onFailure { onMessage(it.message ?: "绑定发团来源失败") }
                }
            }
    }
    fun updateSupportedPoints(sourceId: String, pointIds: List<String>) {
        scope.launch {
            runCatching {
                repository.replaceSupportedPointIds(sourceId, pointIds)
            }.onSuccess {
                notifySaved(
                    if (pointIds.isEmpty()) "已恢复继承商家默认取餐点" else "已更新来源取餐点",
                )
            }.onFailure { onMessage(it.message ?: "更新来源取餐点失败") }
        }
    }

    fun restoreMerchantDefaultPoints(sourceId: String) {
        scope.launch {
            runCatching {
                repository.replaceSupportedPointIds(sourceId, emptyList())
            }.onSuccess { notifySaved("已恢复继承商家默认取餐点") }
                .onFailure { onMessage(it.message ?: "恢复继承商家默认失败") }
        }
    }
}

@Composable
fun rememberWatchSourceBindingCoordinator(
    repository: WatchSourceRepository,
    scope: CoroutineScope,
    onMessage: (String) -> Unit,
    onShareableSaved: ((String?) -> Unit)? = null,
): WatchSourceBindingCoordinator {
    val latestMessage = rememberUpdatedState(onMessage)
    val latestSaved = rememberUpdatedState(onShareableSaved)
    return remember(repository, scope) {
        WatchSourceBindingCoordinator(
            repository = repository,
            scope = scope,
            onMessage = { latestMessage.value(it) },
            onShareableSaved = { msg ->
                val handler = latestSaved.value
                if (handler != null) handler(msg) else if (!msg.isNullOrBlank()) latestMessage.value(msg)
            },
        )
    }
}
