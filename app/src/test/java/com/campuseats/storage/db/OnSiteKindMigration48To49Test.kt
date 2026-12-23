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
 * Spec2-9 48 → 49 迁移：商家表补 ON_SITE 场所子类型 `venueKind`。
 * 存量商家一律缺省 `GENERIC`，不读取 / 猜测 `canteen` 字段；原有食堂 / 楼层 / 档口位置归属保留。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnSiteKindMigration48To49Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migrate48To49_addsVenueKindColumnAndDefaultsLegacyRowsToGeneric() {
        helper.createDatabase(DB_NAME, 48).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, stance, noteUrl, notes, " +
                    "personalReview, publicIntro, menuText, ruleNote, school, campus, canteen, floor, stall, " +
                    "lunchBookingWindow, dinnerBookingWindow, schedule, openOnEpochDay, isArchived, " +
                    "deletedAtEpochMillis, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '三饭泰岛蛋', '[]', 'ON_SITE', 'TO_EXPLORE', NULL, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, '三饭', '二楼', '泰岛蛋', " +
                    "NULL, NULL, 'PERMANENT', NULL, 0, NULL, 1, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 49, true, CampusEatsDatabase.MIGRATION_48_49)

        db.query(
            "SELECT venueKind, canteen, floor, stall FROM merchants WHERE id = 'm-1'"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            // 旧数据不凭 canteen 猜子类型：迁移后缺省 GENERIC。
            assertThat(cursor.getString(0)).isEqualTo("GENERIC")
            // 位置归属字段原样保留，可在编辑时手动校正子类型。
            assertThat(cursor.getString(1)).isEqualTo("三饭")
            assertThat(cursor.getString(2)).isEqualTo("二楼")
            assertThat(cursor.getString(3)).isEqualTo("泰岛蛋")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "onsite-kind-48-49-migration-test"
    }
}
