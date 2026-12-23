package com.campuseats.storage.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * C01（#559）49 → 50 迁移：新增独立场所表 `places`，商家与用餐记录各补可选 `placeId` 引用列。
 * 旧商家的 canteen / floor / stall 文本保留为展示字段，不回填到 places，也不凭名称猜测归属。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration49To50Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migrate49To50_addsPlacesTableAndOptionalPlaceRefs_keepsLegacyText() {
        helper.createDatabase(DB_NAME, 49).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, noteUrl, notes, " +
                    "personalReview, publicIntro, menuText, ruleNote, school, campus, canteen, floor, stall, " +
                    "lunchBookingWindow, dinnerBookingWindow, schedule, openOnEpochDay, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '三饭泰岛蛋', '[]', 'ON_SITE', 'GENERIC', 'TO_EXPLORE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, '三饭', '二楼', '泰岛蛋', " +
                    "NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)"
            )
            execSQL(
                "INSERT INTO meal_records (id, merchantId, channelEntryId, eatenAtEpochMillis, mealSlot, " +
                    "itemNames, paidPriceCents, couponNote, sentiment, reviewNote, photoPaths, " +
                    "excludeFromTasteProfile, merchantNameSnapshot, stall, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('meal-1', NULL, NULL, 1, 'LUNCH', '[\"套餐\"]', 1200, NULL, NULL, NULL, '[]', " +
                    "0, '三饭', NULL, 1, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 50, true, CampusEatsDatabase.MIGRATION_49_50)

        // 场所表已建，但旧数据不会被回填成场所。
        db.query("SELECT COUNT(*) FROM places").use { count ->
            assertThat(count.moveToFirst()).isTrue()
            assertThat(count.getInt(0)).isEqualTo(0)
        }
        // 商家与用餐记录新增可选 placeId，旧行为 null。
        db.query("SELECT placeId, canteen, floor, stall FROM merchants WHERE id = 'm-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isNull()
            assertThat(cursor.getString(1)).isEqualTo("三饭")
            assertThat(cursor.getString(2)).isEqualTo("二楼")
            assertThat(cursor.getString(3)).isEqualTo("泰岛蛋")
        }
        db.query("SELECT placeId, merchantNameSnapshot FROM meal_records WHERE id = 'meal-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isNull()
            assertThat(cursor.getString(1)).isEqualTo("三饭")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "place-49-50-migration-test"
    }
}
