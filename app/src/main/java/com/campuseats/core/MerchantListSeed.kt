package com.campuseats.core

/**
 * 商家批量操作 → 同校清单编辑器的一次性传递状态。
 *
 * 仅驻留内存，不落 DataStore / Room：从商家库多选带入清单创作时，把所选商家 id 带给创作中心，
 * 由编辑器读取一次后清空。取消导入或直接退出不写入任何持久化数据。
 */
class MerchantListSeedHolder {
    @Volatile
    private var pending: Set<String> = emptySet()

    fun set(ids: Collection<String>) {
        pending = ids.toSet()
    }

    /** 读取并清空待带入的商家 id；未设置时返回空集合。 */
    fun consume(): Set<String> {
        val current = pending
        pending = emptySet()
        return current
    }
}
