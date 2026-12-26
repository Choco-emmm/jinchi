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
 * B34（#528）49 → 50 迁移：外卖单补人工标记、归属餐日 / 餐次、确认标记与归属角色。
 * 旧单一律回退默认值（manual=0、未归属、未确认、UNCONFIRMED），既有外卖行原样保留。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TakeoutOrderMealMigration49To50Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration49To50AddsMealColumnsAndKeepsExistingOrder() {
        helper.createDatabase(DB_NAME, 49).apply {
            execSQL(
                "INSERT INTO takeout_orders (id, platform, platformOrderId, merchantName, items, status, " +
                    "pickupPointRaw, acceptedAtEpochMillis, droppedAtEpochMillis, pickedUpAtEpochMillis, " +
                    "cancelledAtEpochMillis, aiAssisted, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('t-1', 'MEITUAN', '12345678', '旧外卖店', '[]', 'PENDING_DELIVERY', " +
                    "NULL, 1, NULL, NULL, NULL, 0, 1, 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            50,
            true,
            CampusEatsDatabase.MIGRATION_49_50,
        )

        db.query(
            "SELECT merchantName, manual, mealDateEpochDay, mealSlot, mealConfirmed, role " +
                "FROM takeout_orders WHERE id = 't-1'",
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("旧外卖店")
            assertThat(cursor.getInt(1)).isEqualTo(0)
            assertThat(cursor.isNull(2)).isTrue()
            assertThat(cursor.isNull(3)).isTrue()
            assertThat(cursor.getInt(4)).isEqualTo(0)
            assertThat(cursor.getString(5)).isEqualTo("UNCONFIRMED")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-49-50-takeout-meal"
    }
}
