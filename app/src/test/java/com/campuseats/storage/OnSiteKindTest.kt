package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * 到店子类型（Spec2-9）：稳定编码、缺省回落 GENERIC、未知非空编码明确失败。
 */
class OnSiteKindTest {

    @Test
    fun entries_keepStableCodesAndDisplayNames() {
        assertThat(OnSiteKind.entries.map { it.code })
            .containsExactly("GENERIC", "CANTEEN", "RESTAURANT", "DRINK_SHOP")
            .inOrder()
        assertThat(OnSiteKind.entries.map { it.displayName })
            .containsExactly("通用实体店", "食堂", "普通餐厅", "饮品店")
            .inOrder()
    }

    @Test
    fun persistedCodes_roundTripThroughFromCode() {
        OnSiteKind.entries.forEach { kind ->
            assertThat(OnSiteKind.fromCode(kind.code)).isEqualTo(kind)
        }
    }

    @Test
    fun fromCode_nullOrBlank_fallsBackToGeneric() {
        assertThat(OnSiteKind.fromCode(null)).isEqualTo(OnSiteKind.GENERIC)
        assertThat(OnSiteKind.fromCode("")).isEqualTo(OnSiteKind.GENERIC)
        assertThat(OnSiteKind.fromCode("   ")).isEqualTo(OnSiteKind.GENERIC)
    }

    @Test
    fun fromCode_unknownNonBlank_failsWithoutFallback() {
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            OnSiteKind.fromCode("NOT_A_REAL_VENUE_KIND")
        }
        assertThat(thrown.message).contains("NOT_A_REAL_VENUE_KIND")
    }
}
