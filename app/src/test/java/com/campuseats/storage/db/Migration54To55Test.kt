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
 * B21（#515）54 → 55 迁移：商家表补线上团购长期发团规律 JSON 列。
 * 53 → 54 已由 B30（#524）占用（配送事件表 + 来源两列）；本迁移在其后追加。
 * 旧商家该列缺失即按 null 处理（不定期 / 未配置），既有名称、供给形态、窗口等字段原样保留。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration54To55Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migrate54To55_addsOnlineScheduleColumn_keepsLegacyMerchant() {
        helper.createDatabase(DB_NAME, 54).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, noteUrl, notes, " +
                    "personalReview, publicIntro, menuText, ruleNote, school, campus, canteen, floor, stall, " +
                    "lunchBookingWindow, dinnerBookingWindow, schedule, openOnEpochDay, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '线上贝果', '[]', 'ONLINE_BAKERY', 'GENERIC', 'TO_EXPLORE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, " +
                    "NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 55, true, CampusEatsDatabase.MIGRATION_54_55)

        db.query("SELECT name, supplyMode, onlineSchedule FROM merchants WHERE id = 'm-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("线上贝果")
            assertThat(cursor.getString(1)).isEqualTo("ONLINE_BAKERY")
            // 旧库该列缺失即 null，读取按不定期处理，不回填猜测。
            assertThat(cursor.getString(2)).isNull()
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "online-schedule-54-55-migration-test"
    }
}
