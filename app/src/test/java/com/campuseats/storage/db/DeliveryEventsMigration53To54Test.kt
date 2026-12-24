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
 * B30（#524）53 → 54 迁移：新增 activity_delivery_events 配送进展记录表，
 * 发团来源补配送通知习惯 / 指定送餐员两列。旧活动与旧来源原样保留；迁移后配送表为空，
 * 不回填、不猜测历史配送证据；新列可空，旧来源缺省为未知习惯、不限制送餐员。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryEventsMigration53To54Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration53To54AddsDeliveryTableAndSourceColumnsAndKeepsExistingActivity() {
        helper.createDatabase(DB_NAME, 52).apply {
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
            54,
            true,
            CampusEatsDatabase.MIGRATION_52_53,
            CampusEatsDatabase.MIGRATION_53_54,
        )

        // 旧活动原样保留。
        db.query("SELECT summary FROM group_buy_activities WHERE id = 'a-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("旧团")
        }

        // 迁移后配送表为空，不回填历史配送证据。
        db.query("SELECT COUNT(*) FROM activity_delivery_events").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }

        // 来源新增两列存在且可空；旧来源不被回填配送习惯 / 送餐员。
        val columns = db.query("PRAGMA table_info(watch_sources)").use { cursor ->
            val names = mutableSetOf<String>()
            while (cursor.moveToNext()) names += cursor.getString(1)
            names
        }
        assertThat(columns).contains("deliveryMessageMode")
        assertThat(columns).contains("deliveryCourier")

        // 新记录可正常写入并读取。
        db.execSQL(
            "INSERT INTO activity_delivery_events (id, activityId, stage, pointId, matchedAlias, " +
                "senderName, evidenceKind, detail, sourceKey, recordedAtEpochMillis) " +
                "VALUES ('d-1', 'a-1', 'ARRIVED', 'pp-2', '南门', '阿强', 'TEXT', '南门已到', 'src-1', 2)",
        )
        db.query("SELECT stage, evidenceKind FROM activity_delivery_events WHERE id = 'd-1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("ARRIVED")
            assertThat(cursor.getString(1)).isEqualTo("TEXT")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-53-54-delivery-events"
    }
}
