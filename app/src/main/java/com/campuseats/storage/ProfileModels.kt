package com.campuseats.storage

import kotlinx.serialization.Serializable

/**
 * 可选本地个人资料（B35 / 规格 116、128）。
 *
 * 全部字段都可留空：资料为空时概览回退到通用文案，不展示占位头像、不伪造学校/校区/昵称。
 * 资料只保存在本机 DataStore，并随个人全量备份往返；不上传、不参与同校清单对外内容。
 */
@Serializable
data class LocalProfile(
    /** 展示昵称；留空时不显示称呼。 */
    val nickname: String? = null,
    /** 学校（手填，不做实名核验）。 */
    val school: String? = null,
    /** 校区 / 楼栋。 */
    val campus: String? = null,
    /** 概览上展示的一句备注问候。 */
    val greetingNote: String? = null,
    /** 常用取餐点标签（仅作概览展示，与群来源绑定的取餐点是两套数据）。 */
    val pickupPointLabels: List<String> = emptyList(),
) {
    val displayName: String get() = nickname?.trim().orEmpty()

    val isEmpty: Boolean
        get() = displayName.isBlank() &&
            school.isNullOrBlank() &&
            campus.isNullOrBlank() &&
            greetingNote.isNullOrBlank() &&
            pickupPointLabels.none { it.isNotBlank() }

    /** 昵称 + 学校 + 校区的一行概览；空字段不拼出多余分隔符。 */
    fun subtitleLine(): String {
        val parts = listOf(school?.trim().orEmpty(), campus?.trim().orEmpty()).filter { it.isNotBlank() }
        return parts.joinToString(" · ")
    }
}
