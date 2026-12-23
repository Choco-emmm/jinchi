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
 * B29（#523）51 → 52 迁移：新增 activity_change_events 本场变动记录表。
 * 旧活动原样保留；迁移后变动表为空（不回填、不猜测历史变动），可正常写入新记录。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityChangeEventsMigration51To52Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration51To52AddsChangeEventTableAndKeepsExistingActivity() {
        helper.createDatabase(DB_NAME, 51).apply {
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
                "INSERT INTO group_buy_activities (id, merchantId, activityMode, summary, disposition, " +
                    "cutoffIsEstimated, isClosed, manuallyEdited, tags, timeSource, bookingState, followed, " +
                    "createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('a-1', 'm-1', 'CAMPUS_GROUP_MEAL', '旧团', 'PENDING', 0, 0, 0, '[]', " +
                    "'MANUAL', 'ACCEPTING', 0, 1, 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            52,
            true,
            CampusEatsDatabase.MIGRATION_51_52,
        )

        // 旧活动原样保留。
        db.query("SELECT summary FROM group_buy_activities WHERE id = 'a-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("旧团")
        }
        // 迁移后变动表为空，不回填历史变动。
        db.query("SELECT COUNT(*) FROM activity_change_events").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        // 新记录可正常写入并读取。
        db.execSQL(
            "INSERT INTO activity_change_events (id, activityId, kind, recordedAtEpochMillis, " +
                "evidenceSource, detail, pointId) " +
                "VALUES ('e-1', 'a-1', 'JOINED', 2, 'MANUAL', NULL, NULL)",
        )
        db.query("SELECT kind, evidenceSource FROM activity_change_events WHERE id = 'e-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("JOINED")
            assertThat(cursor.getString(1)).isEqualTo("MANUAL")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-51-52-activity-changes"
    }
}
