package com.opensim.gateway.app

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opensim.gateway.core.database.OpenSimDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real migration test for `MIGRATION_1_2`.
 *
 * This is an instrumentation test: it needs an Android device or emulator. It
 * has **not** been executed in this workspace (no device is attached), so
 * `TEST_REPORT.md` records it as `DEVICE_TEST_REQUIRED`, not as passing.
 *
 * What it proves when run:
 * - the v1 database opens and its rows survive the migration;
 * - `message_templates` and both indexes exist afterwards;
 * - Room's exported schema 2 validates (`validateDroppedTables = true`);
 * - queued message/job rows are preserved, so no queued SMS is lost.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private companion object {
        const val TEST_DB = "migration-test.db"
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        OpenSimDatabase::class.java.canonicalName,
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate1To2PreservesDataAndCreatesTemplateTable() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO conversations (id, address, displayName, lastMessagePreview, lastMessageAt, " +
                    "unreadCount, isPinned, isArchived, isMuted, preferredSubscriptionId, label) " +
                    "VALUES ('conv_1', '+15550001111', NULL, 'hello', 1000, 0, 0, 0, 0, NULL, NULL)",
            )
            execSQL(
                "INSERT INTO messages (id, conversationId, address, direction, body, status, subscriptionId, " +
                    "reference, segments, createdAt, sentAt, deliveredAt, errorCode, errorMessage, " +
                    "providerRowId, isRead, isDraft, attachmentCount) " +
                    "VALUES ('sms_1', 'conv_1', '+15550001111', 'OUTGOING', 'hello', 'QUEUED', NULL, " +
                    "NULL, 1, 1000, NULL, NULL, NULL, NULL, NULL, 1, 0, 0)",
            )
            execSQL(
                "INSERT INTO outgoing_jobs (id, messageId, address, body, subscriptionId, status, attempts, " +
                    "nextAttemptAt, idempotencyKey, reference, createdAt, updatedAt, lastError, outcomeAmbiguous) " +
                    "VALUES ('job_1', 'sms_1', '+15550001111', 'hello', NULL, 'QUEUED', 0, 1000, " +
                    "'key-1', NULL, 1000, 1000, NULL, 0)",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            2,
            true,
            OpenSimDatabase.MIGRATION_1_2,
        )

        migrated.query("SELECT body FROM messages WHERE id = 'sms_1'").use { cursor ->
            assertTrue("the queued message must survive the migration", cursor.moveToFirst())
            assertEquals("hello", cursor.getString(0))
        }
        migrated.query("SELECT status FROM outgoing_jobs WHERE id = 'job_1'").use { cursor ->
            assertTrue("the queued job must survive the migration", cursor.moveToFirst())
            assertEquals("QUEUED", cursor.getString(0))
        }
        migrated.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'message_templates'",
        ).use { cursor ->
            assertTrue("message_templates must exist after migration", cursor.moveToFirst())
        }
        migrated.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_message_templates_name'",
        ).use { cursor ->
            assertTrue("the template name index must exist", cursor.moveToFirst())
        }
        migrated.close()
    }

    @Test
    fun openingTheSameDatabaseTwiceIsIdempotent() {
        helper.createDatabase(TEST_DB, 1).close()
        helper.runMigrationsAndValidate(TEST_DB, 2, true, OpenSimDatabase.MIGRATION_1_2).close()
        // A second open must not throw: the migration is guarded by IF NOT EXISTS
        // and schema validation still completes.
        helper.runMigrationsAndValidate(TEST_DB, 2, true, OpenSimDatabase.MIGRATION_1_2).close()
    }
}
