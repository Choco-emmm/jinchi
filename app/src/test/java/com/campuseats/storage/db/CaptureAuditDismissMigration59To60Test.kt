package com.campuseats.storage.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaptureAuditDismissMigration59To60Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun legacyRequestsArePreservedWithoutClaimingConfirmation() {
        val name = "capture-audit-59-60"
        helper.createDatabase(name, 59).use {
            it.execSQL(
                "INSERT INTO capture_audit_logs (id, outcome, cleaned, createdAtEpochMillis) " +
                    "VALUES ('old', 'AutoPromoted', 1, 100)"
            )
        }
        helper.runMigrationsAndValidate(name, 60, true, CampusEatsDatabase.MIGRATION_59_60).use { db ->
            db.query("SELECT cleaned, dismissStatus, notificationInstanceId FROM capture_audit_logs WHERE id = 'old'").use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getInt(0)).isEqualTo(0)
                assertThat(it.isNull(1)).isTrue()
                assertThat(it.isNull(2)).isTrue()
            }
        }
    }
}
