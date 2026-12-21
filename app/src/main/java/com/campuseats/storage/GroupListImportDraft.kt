package com.campuseats.storage

/**
 * 群列表截图批量导入时，一条已确认归属、需要建为发团来源的会话草稿。
 * 新来源继承全局词表，后续按本群增删条目。
 */
data class GroupListSourceDraft(
    val merchantId: String,
    val sourceName: String,
    /** Explicit opt-in to reuse one imported public template. */
    val publicTemplateId: String? = null,
    /** Confirmation when applying a template expands trigger scope. */
    val confirmTriggerExpansion: Boolean = true,
)
