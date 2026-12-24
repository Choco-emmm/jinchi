package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B26（#520）存放空间：温区枚举语义与旧数据回退。
 * [PantryStorageType.UNSET] 仅表示未选择存放方式，不进入三温区空间配置与件数汇总。
 */
class PantryStorageTypeTest {

    @Test
    fun physicalZones_containOnlyThreePhysicalStorageZones() {
        assertThat(PantryStorageType.physicalZones)
            .containsExactly(
                PantryStorageType.ROOM_TEMP,
                PantryStorageType.FRIDGE,
                PantryStorageType.FREEZER,
            )
    }

    @Test
    fun fromRaw_knownValueParsedAndUnknownOrBlankFallsBackToRoomTemp() {
        assertThat(PantryStorageType.fromRaw("ROOM_TEMP")).isEqualTo(PantryStorageType.ROOM_TEMP)
        assertThat(PantryStorageType.fromRaw("FRIDGE")).isEqualTo(PantryStorageType.FRIDGE)
        assertThat(PantryStorageType.fromRaw("FREEZER")).isEqualTo(PantryStorageType.FREEZER)
        assertThat(PantryStorageType.fromRaw("UNSET")).isEqualTo(PantryStorageType.UNSET)

        // 旧版 / 损坏备份里出现未知枚举值时回退常温，不抛异常。
        assertThat(PantryStorageType.fromRaw(null)).isEqualTo(PantryStorageType.ROOM_TEMP)
        assertThat(PantryStorageType.fromRaw("")).isEqualTo(PantryStorageType.ROOM_TEMP)
        assertThat(PantryStorageType.fromRaw("REFRIGERATOR")).isEqualTo(PantryStorageType.ROOM_TEMP)
    }
}
