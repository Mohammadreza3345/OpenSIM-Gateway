package com.opensim.gateway.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Entities.
 *
 * Android's own providers (SMS inbox, call log, contacts) stay the source of
 * truth for platform data. These tables hold gateway state and the extra
 * metadata the platform does not store. Platform rows are linked through
 * `providerRowId` / `address` and never duplicated wholesale.
 */

@Entity(tableName = "conversations", indices = [Index("address", unique = true), Index("lastMessageAt")])
data class ConversationEntity(
    @PrimaryKey val id: String,
    val address: String,
    val displayName: String?,
    val lastMessagePreview: String?,
    val lastMessageAt: Long,
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val preferredSubscriptionId: Int? = null,
    val label: String? = null,
)

@Entity(
    tableName = "messages",
    indices = [
        Index("conversationId"),
        Index("address"),
        Index("status"),
        Index("createdAt"),
        Index(value = ["providerRowId"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val address: String,
    /** MessageDirection.name */
    val direction: String,
    val body: String,
    /** MessageStatus.name */
    val status: String,
    val subscriptionId: Int? = null,
    val reference: String? = null,
    val segments: Int = 1,
    val createdAt: Long,
    val sentAt: Long? = null,
    val deliveredAt: Long? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val providerRowId: Long? = null,
    val isRead: Boolean = true,
    val isDraft: Boolean = false,
    val attachmentCount: Int = 0,
)

@Entity(tableName = "outgoing_jobs", indices = [Index("status"), Index("nextAttemptAt"), Index(value = ["idempotencyKey"], unique = true)])
data class OutgoingJobEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val address: String,
    val body: String,
    val subscriptionId: Int? = null,
    /** MessageStatus.name */
    val status: String,
    val attempts: Int = 0,
    val nextAttemptAt: Long,
    val idempotencyKey: String? = null,
    val reference: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val lastError: String? = null,
    /** true when the radio may or may not have transmitted the message. */
    val outcomeAmbiguous: Boolean = false,
)

@Entity(tableName = "scheduled_messages", indices = [Index("scheduledAt"), Index("status")])
data class ScheduledMessageEntity(
    @PrimaryKey val id: String,
    /** The message row created when the schedule was accepted. */
    val messageId: String? = null,
    val address: String,
    val body: String,
    val subscriptionId: Int? = null,
    val scheduledAt: Long,
    val status: String,
    val reference: String? = null,
    val createdAt: Long,
)

@Entity(tableName = "api_clients", indices = [Index("createdAt")])
data class ApiClientEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
    val revokedAt: Long? = null,
)

@Entity(tableName = "api_keys", indices = [Index("clientId"), Index(value = ["prefix"], unique = true)])
data class ApiKeyEntity(
    @PrimaryKey val id: String,
    val clientId: String,
    val prefix: String,
    val secretHash: String,
    /** Comma separated Scope.wireName values. */
    val scopes: String,
    val createdAt: Long,
    val expiresAt: Long? = null,
    val lastUsedAt: Long? = null,
    val revokedAt: Long? = null,
)

@Entity(tableName = "webhooks", indices = [Index("createdAt")])
data class WebhookEntity(
    @PrimaryKey val id: String,
    val url: String,
    /** Secret used for the HMAC-SHA256 signature; stored encrypted. */
    val secretRef: String,
    val events: String,
    val isEnabled: Boolean = true,
    val createdAt: Long,
    val lastAttemptAt: Long? = null,
    val consecutiveFailures: Int = 0,
)

@Entity(tableName = "webhook_attempts", indices = [Index("webhookId"), Index("eventId"), Index("attemptedAt")])
data class WebhookAttemptEntity(
    @PrimaryKey val id: String,
    val webhookId: String,
    val eventId: String,
    val eventType: String,
    val responseCode: Int? = null,
    val success: Boolean,
    val error: String? = null,
    val attemptedAt: Long,
    val attemptNumber: Int = 1,
    val nextRetryAt: Long? = null,
)

@Entity(tableName = "events", indices = [Index(value = ["eventId"], unique = true), Index("createdAt")])
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val eventId: String,
    val type: String,
    val payloadJson: String,
    val createdAt: Long,
    val publishedAt: Long? = null,
)

@Entity(tableName = "automation_rules", indices = [Index("isEnabled"), Index("priority")])
data class AutomationRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val triggerType: String,
    val conditionJson: String,
    val actionJson: String,
    val isEnabled: Boolean = true,
    val priority: Int = 100,
    val rateLimitPerHour: Int = 30,
    val createdAt: Long,
    val lastRunAt: Long? = null,
)

@Entity(tableName = "automation_runs", indices = [Index("ruleId"), Index("createdAt")])
data class AutomationRunEntity(
    @PrimaryKey val id: String,
    val ruleId: String,
    val status: String,
    val detail: String?,
    val createdAt: Long,
)

/**
 * A reusable message body with `{{placeholders}}`.
 *
 * Templates are gateway metadata: they exist so the app, the web panel and API
 * clients send the same wording. They are never sent automatically.
 */
@Entity(tableName = "message_templates", indices = [Index("name"), Index("createdAt")])
data class MessageTemplateEntity(
    @PrimaryKey val id: String,
    val name: String,
    val body: String,
    val category: String? = null,
    val usageCount: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
    val updatedAt: Long,
)

@Entity(tableName = "sip_accounts", indices = [Index("isEnabled")])
data class SipAccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val username: String,
    val domain: String,
    val registrar: String?,
    val outboundProxy: String?,
    /** UDP, TCP or TLS. */
    val transport: String,
    val isEnabled: Boolean = false,
    /** Name of the entry inside KeystoreSecretStore; never the password itself. */
    val passwordSecretRef: String,
    val createdAt: Long,
)

@Entity(tableName = "audit_log", indices = [Index("at"), Index("action")])
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val at: Long,
    val actor: String,
    val action: String,
    val detail: String?,
    val remoteAddress: String?,
)

@Entity(tableName = "calls", indices = [Index("address"), Index("startedAt"), Index("outcome")])
data class CallEntity(
    @PrimaryKey val id: String,
    val address: String,
    val direction: String,
    val state: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val durationSeconds: Long = 0,
    val subscriptionId: Int? = null,
    val outcome: String,
    val notes: String? = null,
    val tags: String? = null,
    val transport: String = "CELLULAR",
    val providerRowId: Long? = null,
)

@Entity(tableName = "sim_preferences")
data class SimPreferenceEntity(
    @PrimaryKey val subscriptionId: Int,
    val slotIndex: Int,
    val label: String?,
    val defaultForSms: Boolean = false,
    val defaultForCall: Boolean = false,
    val lastSeenAt: Long,
)

@Entity(tableName = "recordings", indices = [Index("callId"), Index("startedAt")])
data class RecordingEntity(
    @PrimaryKey val id: String,
    val callId: String?,
    /** Relative path inside app-private storage. */
    val filePath: String,
    val startedAt: Long,
    val durationSeconds: Long,
    val sizeBytes: Long,
    /** AVAILABLE, PENDING, DELETED, UNSUPPORTED */
    val state: String,
    val createdAt: Long,
)

@Entity(tableName = "remote_devices")
data class RemoteDeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val pairedAt: Long,
    val lastSeenAt: Long?,
    val revokedAt: Long? = null,
)

@Entity(tableName = "command_queue", indices = [Index("status"), Index("expiresAt")])
data class CommandEntity(
    @PrimaryKey val id: String,
    val deviceId: String,
    val type: String,
    val payloadJson: String,
    val status: String,
    val createdAt: Long,
    val expiresAt: Long,
    val completedAt: Long? = null,
)

@Entity(tableName = "admin_account")
data class AdminAccountEntity(
    @PrimaryKey val id: String = SINGLE_ROW,
    val passwordHash: String,
    val createdAt: Long,
    val failedAttempts: Int = 0,
    val lockedUntil: Long? = null,
) {
    companion object {
        const val SINGLE_ROW = "owner"
    }
}
