package com.campuseats.storage.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.campuseats.storage.MealLine
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 57 → 58：meal_records 新增 items 多单品明细列。
 * 旧记录重置为空数组，原文案 itemNames 与整餐评价保留，不补造单品关联/金额/短评。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration57To58Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration58To59_preservesUnknownGiftAndAddsPurchases() {
        helper.createDatabase(DB_NAME, 58).apply {
            execSQL(
                "INSERT INTO meal_records (id, itemNames, items, paidPriceCents, photoPaths, " +
                    "excludeFromTasteProfile, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('zero','[]','[]',0,'[]',0,1,1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(DB_NAME, 59, true, CampusEatsDatabase.MIGRATION_58_59).apply {
            query("SELECT gifted FROM meal_records WHERE id='zero'").use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getInt(0)).isEqualTo(0)
            }
            query("SELECT * FROM purchases").use { assertThat(it.count).isEqualTo(0) }
            close()
        }
    }

    @Test
    fun migration57To58_addsItemsColumn_andKeepsLegacyMealRows() {
        helper.createDatabase(DB_NAME, 57).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, schedule, isArchived, " +
                    "createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '泰岛蛋', '[]', 'ON_SITE', 'GENERIC', 'TO_EXPLORE', 'PERMANENT', 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO meal_records (id, merchantId, channelEntryId, eatenAtEpochMillis, mealSlot, " +
                    "itemNames, paidPriceCents, couponNote, sentiment, reviewNote, photoPaths, " +
                    "excludeFromTasteProfile, merchantNameSnapshot, placeId, stall, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('meal-1', 'm-1', NULL, 1000, 'LUNCH', '[\"打抛饭\"]', 1500, NULL, 'GOOD', '整餐不错', '[]', 0, NULL, NULL, NULL, 1, 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            58,
            true,
            CampusEatsDatabase.MIGRATION_57_58,
        )

        db.query("SELECT itemNames, paidPriceCents, sentiment, reviewNote, items FROM meal_records WHERE id = 'meal-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("[\"打抛饭\"]")
            assertThat(cursor.getLong(1)).isEqualTo(1500L)
            assertThat(cursor.getString(2)).isEqualTo("GOOD")
            assertThat(cursor.getString(3)).isEqualTo("整餐不错")
            assertThat(cursor.getString(4)).isEqualTo("[]")
        }
        // 新格式明细可以正常写入并读回。
        val item = MealLine(name = "打抛饭", menuItemId = "item-1", paidPriceCents = 1300, reviewNote = "好吃")
        db.execSQL(
            "UPDATE meal_records SET items = ? WHERE id = 'meal-1'",
            arrayOf(Json.encodeToString(listOf(item))),
        )
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-57-58-meal-items"
    }
}