package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.GroupListSourceDraft
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.storage.previewPublicTemplate
import com.campuseats.ui.merchant.PublicTemplatePicker
import com.campuseats.ui.merchant.defaultGroupTemplateId
import kotlinx.coroutines.CancellationException

/** A null result keeps the confirm button disabled until the local rules are available. */
@Composable
internal fun rememberGroupLinkTemplates(
    repository: WatchSourceRepository,
    merchantIds: List<String>,
    onError: (String) -> Unit,
): Map<String, List<PublicGroupTemplateEntity>>? {
    var loaded by remember(repository, merchantIds) {
        mutableStateOf<Map<String, List<PublicGroupTemplateEntity>>?>(null)
    }
    LaunchedEffect(repository, merchantIds) {
        loaded = try {
            merchantIds.distinct().associateWith { repository.publicGroupTemplates(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            onError("暂时无法读取食单规则，可重新打开或先关联群")
            emptyMap()
        }
    }
    return loaded
}

internal data class GroupRuleChoice(
    val templateId: String?,
    val confirmedForGroup: String? = null,
)

internal data class GroupRuleBinding(
    val draft: GroupListSourceDraft,
    val templates: List<PublicGroupTemplateEntity>,
    val needsChoice: Boolean,
    val needsExpansionConsent: Boolean,
)

/** A deliberate opt-out is a choice too. Never infer a target chat from a template's label. */
internal fun GroupListSourceDraft.withGroupRule(
    templates: List<PublicGroupTemplateEntity>,
    choice: GroupRuleChoice?,
    globalKeywords: StoredKeywordList,
    defaultTriggerAtAll: Boolean,
): GroupRuleBinding {
    val applicable = templates.filter { it.merchantId == merchantId }
        .map { previewPublicTemplate(null, it, globalKeywords, defaultTriggerAtAll) }
        .filter { it.hasChanges }
    val options = applicable.map { it.template }
    val selectedId = if (choice == null) defaultGroupTemplateId(merchantId, options) else choice.templateId
    val selected = applicable.firstOrNull { it.template.id == selectedId }
    val consent = choice?.confirmedForGroup == sourceName
    return GroupRuleBinding(
        draft = if (selected == null) this else copy(
            publicTemplateId = selected.template.id,
            confirmTriggerExpansion = consent,
        ),
        templates = options,
        needsChoice = options.size > 1 && choice == null,
        needsExpansionConsent = selected?.expandsTriggerScope == true && !consent,
    )
}

@Composable
internal fun GroupLinkRulePicker(
    binding: GroupRuleBinding,
    merchantName: String,
    globalKeywords: StoredKeywordList,
    defaultTriggerAtAll: Boolean,
    onChange: (GroupRuleChoice) -> Unit,
) {
    val draft = binding.draft
    Column {
        Text("$merchantName → ${draft.sourceName}", style = MaterialTheme.typography.titleSmall)
        if (binding.needsChoice) Text(
            "有多份食单规则，请选一份或选择不套用",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
        )
        if (!binding.needsChoice && draft.publicTemplateId == null) {
            Text("只关联群，不套用规则", style = MaterialTheme.typography.bodySmall)
        }
        PublicTemplatePicker(
            templates = binding.templates,
            selectedId = draft.publicTemplateId,
            onSelect = { onChange(GroupRuleChoice(it)) },
            tagPrefix = "group_rule_${draft.merchantId}",
            globalKeywords = globalKeywords,
            defaultTriggerAtAll = defaultTriggerAtAll,
            confirmTriggerExpansion = draft.publicTemplateId != null && draft.confirmTriggerExpansion,
            onConfirmTriggerExpansionChange = { checked ->
                onChange(GroupRuleChoice(draft.publicTemplateId, draft.sourceName.takeIf { checked }))
            },
        )
    }
}
