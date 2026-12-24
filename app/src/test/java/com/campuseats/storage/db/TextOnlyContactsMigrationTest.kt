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
 * ADR-0032 55 → 56 迁移：清空历史联系人二维码内容，保留微信号、电话与文字说明。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextOnlyContactsMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration55To56ClearsLegacyContactQrAndKeepsTextFields() {
        helper.createDatabase(DB_NAME, 55).apply {
            execSQL(
                "INSERT INTO merchants (id, name, aliases, supplyMode, venueKind, stance, notes, " +
                    "schedule, isArchived, createdAtEpochMillis, updatedAtEpochMillis) " +
                    "VALUES ('m-1', '旧甜品店', '[]', 'CAMPUS_GROUP_MEAL', 'GENERIC', 'TO_EXPLORE', " +
                    "'', 'PERMANENT', 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO merchant_contacts (merchantId, id, wechatId, phone, qrBase64, " +
                    "joinInstructions, sourceLabel) " +
                    "VALUES ('m-1', 'c-1', 'wx_keep', '13800000000', 'bGVnYWN5LXFy', '备注校区', NULL)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            56,
            true,
            CampusEatsDatabase.MIGRATION_55_56,
        )
        db.query(
            "SELECT wechatId, phone, qrBase64, joinInstructions FROM merchant_contacts WHERE id = 'c-1'",
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("wx_keep")
            assertThat(cursor.getString(1)).isEqualTo("13800000000")
            assertThat(cursor.getString(2)).isEmpty()
            assertThat(cursor.getString(3)).isEqualTo("备注校区")
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-55-56-text-contacts"
    }
}