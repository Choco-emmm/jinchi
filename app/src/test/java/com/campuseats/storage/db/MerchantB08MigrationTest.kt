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
 * B08（#502）46 → 47 迁移：商家表补本人评价 / 可分享介绍，联系人表补出处说明。
 * 旧库三列均为空，读取按 null 处理；不回填历史备注或评价。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantB08MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migrate46To47_addsProfileColumnsAndKeepsOldRowsNull() {
        helper.createDatabase(DB_NAME, 46).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, stance, noteUrl, notes, " +
                    "menuText, ruleNote, lunchBookingWindow, dinnerBookingWindow, schedule, " +
                    "openOnEpochDay, isArchived, deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '旧甜品店', '[]', 'ONLINE_BAKERY', 'FAVORITE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)"
            )
            execSQL(
                "INSERT INTO merchant_contacts (merchantId, id, wechatId, phone, qrBase64, joinInstructions) " +
                    "VALUES ('m-1', 'c-1', 'sweet01', '', '', '自取')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 47, true, CampusEatsDatabase.MIGRATION_46_47)

        db.query("SELECT personalReview, publicIntro FROM merchants WHERE id = 'm-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.isNull(0)).isTrue()
            assertThat(cursor.isNull(1)).isTrue()
        }
        db.query("SELECT sourceLabel FROM merchant_contacts WHERE id = 'c-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.isNull(0)).isTrue()
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "merchant-b08-migration-test"
    }
}
