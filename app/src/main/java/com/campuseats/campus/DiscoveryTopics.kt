package com.campuseats.campus

internal fun CatalogWork.discoveryTopics(): Set<String> {
    val topics = linkedSetOf<String>()
    val texts = buildList {
        add(name)
        add(note)
        items.forEach { add(it.name); add(it.canteen.orEmpty()); add(it.stall.orEmpty()) }
        recommendations.forEach { add(it.name); add(it.placeName) }
    }
    fun has(vararg keys: String) = texts.any { t -> keys.any { t.contains(it, ignoreCase = true) } }

    if (isGroupList() || has("团餐", "团单", "拼团")) topics += "团餐"
    if (items.any { !it.canteen.isNullOrBlank() || !it.stall.isNullOrBlank() } || has("食堂", "饭堂")) topics += "食堂"
    if (has("外卖", "送餐", "外送")) topics += "外卖"
    if (has("周边", "附近", "校外")) topics += "周边"
    if (items.any { it.supplyMode.equals("ON_SITE", true) } || has("到店", "堂食", "堂吃")) topics += "到店"
    if (has("烘焙", "面包", "蛋糕", "西点")) topics += "烘焙"
    if (topics.isEmpty()) topics += "更多"
    return topics
}
