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
 * B27（#521）52 → 53 迁移：关注单品补可选 `linkedOrderId` 列。
 * 旧记录的品名、档位、目标好价备注原样保留，新增列默认 null，渠道跳转不写订单。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration52To53Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migrate52To53_addsLinkedOrderIdColumn_keepsLegacyTrackedItem() {
        helper.createDatabase(DB_NAME, 52).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, noteUrl, notes, " +
                    "personalReview, publicIntro, menuText, ruleNote, school, campus, canteen, floor, stall, " +
                    "lunchBookingWindow, dinnerBookingWindow, schedule, openOnEpochDay, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '辛拉面品牌', '[]', 'RETAIL_BRAND', 'GENERIC', 'TO_EXPLORE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, " +
                    "NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)"
            )
            execSQL(
                "INSERT INTO tracked_items (id, merchantId, itemName, tag, targetPriceNote, " +
                    "createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('t-1', 'm-1', '辛拉面', 'WANT_TO_TRY', '5 元以内', 1, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 53, true, CampusEatsDatabase.MIGRATION_52_53)

        db.query("SELECT itemName, tag, targetPriceNote, linkedOrderId FROM tracked_items WHERE id = 't-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("辛拉面")
            assertThat(cursor.getString(1)).isEqualTo("WANT_TO_TRY")
            assertThat(cursor.getString(2)).isEqualTo("5 元以内")
            assertThat(cursor.getString(3)).isNull()
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "tracked-52-53-migration-test"
    }
}
