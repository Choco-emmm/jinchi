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
 * B32（#526）47 → 48 迁移：新增外卖待办订单表 `takeout_orders`。
 * 旧数据无此表，迁移后为空表；既有商家、联系人及其余表数据原样保留。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TakeoutOrderMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration47To48CreatesTakeoutOrdersTableAndKeepsExistingData() {
        helper.createDatabase(DB_NAME, 47).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, stance, noteUrl, notes, " +
                    "personalReview, publicIntro, menuText, ruleNote, school, campus, canteen, floor, stall, " +
                    "lunchBookingWindow, dinnerBookingWindow, schedule, openOnEpochDay, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '旧甜品店', '[]', 'ONLINE_BAKERY', 'FAVORITE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, " +
                    "NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)",
            )
            execSQL(
                "INSERT INTO merchant_contacts (merchantId, id, wechatId, phone, qrBase64, " +
                    "joinInstructions, sourceLabel) " +
                    "VALUES ('m-1', 'c-1', 'sweet01', '', '', '自取', NULL)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            48,
            true,
            CampusEatsDatabase.MIGRATION_47_48,
        )

        // 新表迁移后为空；旧商家 / 联系人数据不被清掉。
        db.query("SELECT COUNT(*) FROM takeout_orders").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        db.query("SELECT name FROM merchants WHERE id = 'm-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("旧甜品店")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-47-48-takeout"
    }
}
