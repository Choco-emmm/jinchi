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
 * 56 → 57 迁移：单品档案三表 + places 档口号 / 位置说明 / 别名列。
 * 旧场所新列回落 null / 空别名，旧商家与场所原样保留，不凭文本回填归属。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration56To57Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration56To57_addsMenuItemTables_andPlaceColumns_keepsLegacyRows() {
        helper.createDatabase(DB_NAME, 56).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, noteUrl, schedule, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '泰岛蛋', '[]', 'ON_SITE', 'GENERIC', 'TO_EXPLORE', NULL, '{}', 0, NULL, 1, 1)",
            )
            execSQL(
                "INSERT INTO places (id, name, kind, school, campus, floor, parentCanteenId, merchantId, " +
                    "createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('p-1', '三饭', 'CANTEEN', '广东工业大学', '大学城校区', NULL, NULL, NULL, 1, 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            57,
            true,
            CampusEatsDatabase.MIGRATION_56_57,
        )

        db.query("SELECT name, stallNumber, locationNote, aliases FROM places WHERE id = 'p-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("三饭")
            assertThat(cursor.isNull(1)).isTrue()
            assertThat(cursor.isNull(2)).isTrue()
            assertThat(cursor.getString(3)).isEqualTo("[]")
        }
        db.query("SELECT COUNT(*) FROM menu_items").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        db.query("SELECT COUNT(*) FROM menu_item_variants").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        db.query("SELECT COUNT(*) FROM menu_item_price_history").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-56-57-menu-items"
    }
}
