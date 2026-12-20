package com.campuseats.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FavoritesImportParserTest {

    @Test
    fun meituanFavorites_dropsRatingsSalesAndDistance_noise() {
        val text = """
            收藏
            甜品商家A
            4.8分 月售1200
            1.2km
            半糖烘焙
            月售 88
            2.3km
        """.trimIndent()

        val analysis = FavoritesImportParser.parse(listOf("美团 我的收藏\n$text"))

        assertThat(analysis.candidates.map { it.name }).containsExactly("甜品商家A", "半糖烘焙").inOrder()
        assertThat(analysis.candidates.map { it.platform }.toSet()).containsExactly(FavoritesPlatform.MEITUAN)
    }

    @Test
    fun taobaoFavorites_ignoresPlatformHeadersAndFollowButtons() {
        val text = """
            淘宝宝贝收藏
            山野面包房
            已关注
            城市咖啡
        """.trimIndent()

        val analysis = FavoritesImportParser.parse(listOf(text))

        assertThat(analysis.candidates.map { it.name }).containsExactly("山野面包房", "城市咖啡").inOrder()
        assertThat(analysis.candidates.map { it.platform }.toSet())
            .containsExactly(FavoritesPlatform.TAOBAO_SHANGOU)
    }

    @Test
    fun sameStoreAcrossImages_isDeduplicatedByNormalizedName() {
        val first = "美团收藏\n甜品商家A\n半糖烘焙"
        val second = "美团收藏\n甜品商家 A！\n肉桂卷小铺"

        val analysis = FavoritesImportParser.parse(listOf(first, second))

        assertThat(analysis.candidates.map { it.name })
            .containsExactly("甜品商家A", "半糖烘焙", "肉桂卷小铺")
    }

    @Test
    fun unknownPlatform_fallsBackToMeituanWithWarning() {
        val analysis = FavoritesImportParser.parse(listOf("我的收藏\n街角饭团"))

        assertThat(analysis.candidates.single().platform).isEqualTo(FavoritesPlatform.MEITUAN)
        assertThat(analysis.warnings).isNotEmpty()
    }

    @Test
    fun normalizeName_stripsPunctuationAndSpaces() {
        assertThat(FavoritesImportParser.normalizeName(" 甜品商家 A！")).isEqualTo("甜品商家a")
        assertThat(FavoritesImportParser.normalizeName("甜品商家A")).isEqualTo("甜品商家a")
    }

    @Test
    fun meituanFavorites_dropsPromoDeliveryTimeAndBadgeNoise() {
        val text = """
            美团 我的收藏
            Tai'MG 曼谷街角·东南亚风味
            满30减5 满50减10
            起送¥20 免配送费 32分钟
            4.9 1.5km 月售600+
            神券商家 品牌好店
            营业中 10:00-22:00
            小七餐吧(牛肉卷&意面&沙拉)
            领5元神券 进店逛逛
            人均¥28
            已打烊
        """.trimIndent()

        val analysis = FavoritesImportParser.parse(listOf(text))

        assertThat(analysis.candidates.map { it.name })
            .containsExactly("Tai'MG 曼谷街角·东南亚风味", "小七餐吧(牛肉卷&意面&沙拉)")
            .inOrder()
    }
}
