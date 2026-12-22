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
class TakeoutOrderMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        CampusEatsDatabase::class.java,
    )

    @Test
    fun migration45To46CreatesTakeoutOrdersTableAndKeepsExistingData() {
        helper.createDatabase(DB_NAME, 45).apply {
            execSQL(
                """INSERT INTO merchants (id,name,aliases,supplyMode,stance,notes,ruleNote,schedule,
                    isArchived,createdAtEpochMillis,updatedAtEpochMillis)
                    VALUES ('m-1','旧甜品店','[]','ONLINE_BAKERY','FAVORITE','少辣','午餐截单','PERMANENT',0,1,1)""",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME,
            46,
            true,
            CampusEatsDatabase.MIGRATION_45_46,
        )

        // 新表迁移后为空；旧商家数据不被清掉。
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
        const val DB_NAME = "migration-45-46-takeout"
    }
}
