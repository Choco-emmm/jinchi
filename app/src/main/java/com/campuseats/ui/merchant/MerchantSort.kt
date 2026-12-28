package com.campuseats.ui.merchant

/** 商家列表排序方式：默认收藏置顶，可按常吃、最近使用、开团优先或名称排序。 */
enum class MerchantSort(val label: String) {
    FAVORITE_FIRST("收藏置顶"),
    FREQUENT("常吃优先"),
    RECENT("最近使用"),
    RECENTLY_ADDED("最近添加"),
    ACTIVE_FIRST("正在开团优先"),
    NAME_ASC("按名称排序"),
}