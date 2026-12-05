package com.opensim.gateway.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        OutgoingJobEntity::class,
        ScheduledMessageEntity::class,
        ApiClientEntity::class,
        ApiKeyEntity::class,
        WebhookEntity::class,
        WebhookAttemptEntity::class,
        EventEntity::class,
        AutomationRuleEntity::class,
        AutomationRunEntity::class,
        SettingEntity::class,
        SipAccountEntity::class,
        AuditEntity::class,
        CallEntity::class,
        SimPreferenceEntity::class,
        RecordingEntity::class,
        RemoteDeviceEntity::class,
        CommandEntity::class,
        AdminAccountEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class OpenSimDatabase : RoomDatabase() {

    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun outgoingJobs(): OutgoingJobDao
    abstract fun scheduledMessages(): ScheduledMessageDao
    abstract fun security(): SecurityDao
    abstract fun gateway(): GatewayDao
    abstract fun settings(): SettingsDao
    abstract fun telephony(): TelephonyDao

    companion object {
        const val FILE_NAME = "opensim_gateway.db"

        /**
         * Migrations are declared explicitly. Destructive fallback is never
         * enabled: losing queued SMS jobs or audit records silently would be
         * worse than refusing to start.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun build(context: Context): OpenSimDatabase =
            Room.databaseBuilder(context.applicationContext, OpenSimDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()

        /** Backup path used by the encrypted export feature. */
        fun databaseFile(context: Context): File =
            context.applicationContext.getDatabasePath(FILE_NAME)
    }
}
