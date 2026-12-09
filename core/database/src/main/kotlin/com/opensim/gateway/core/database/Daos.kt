package com.opensim.gateway.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY isPinned DESC, lastMessageAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE address = :address LIMIT 1")
    suspend fun findByAddress(address: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET unreadCount = 0 WHERE id = :id")
    suspend fun markRead(id: String)

    @Query("UPDATE conversations SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE conversations SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean)

    @Query("UPDATE conversations SET isMuted = :muted WHERE id = :id")
    suspend fun setMuted(id: String, muted: Boolean)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun count(): Int
}

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE status = :status ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun byStatus(status: String, limit: Int, offset: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE status = 'SENDING' AND createdAt < :cutoff LIMIT :limit")
    suspend fun staleSending(cutoff: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE providerRowId = :providerRowId LIMIT 1")
    suspend fun findByProviderRow(providerRowId: Long): MessageEntity?

    @Query(
        """
        SELECT * FROM messages
        WHERE body LIKE '%' || :query || '%' OR address LIKE '%' || :query || '%'
        ORDER BY createdAt DESC LIMIT :limit
        """,
    )
    suspend fun search(query: String, limit: Int): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Update
    suspend fun update(message: MessageEntity)

    // sentAt/deliveredAt use COALESCE so a later transition (SENT -> DELIVERED)
    // never erases a timestamp that was already recorded. errorCode/errorMessage
    // stay assignable because a retry or a new state must clear an old error.
    @Query("UPDATE messages SET status = :status, sentAt = COALESCE(:sentAt, sentAt), deliveredAt = COALESCE(:deliveredAt, deliveredAt), errorCode = :errorCode, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateStatus(
        id: String,
        status: String,
        sentAt: Long? = null,
        deliveredAt: Long? = null,
        errorCode: String? = null,
        errorMessage: String? = null,
    )

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("SELECT COUNT(*) FROM messages WHERE direction = :direction AND createdAt >= :since")
    suspend fun countSince(direction: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM messages WHERE status = :status AND createdAt >= :since")
    suspend fun countStatusSince(status: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM messages WHERE status = :status")
    suspend fun countByStatus(status: String): Int
}

@Dao
interface OutgoingJobDao {

    @Query("SELECT * FROM outgoing_jobs WHERE status = :status AND nextAttemptAt <= :now ORDER BY createdAt ASC LIMIT :limit")
    suspend fun dueJobs(status: String, now: Long, limit: Int): List<OutgoingJobEntity>

    @Query("SELECT * FROM outgoing_jobs ORDER BY createdAt ASC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<OutgoingJobEntity>

    @Query("SELECT * FROM outgoing_jobs WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): OutgoingJobEntity?

    @Query("SELECT * FROM outgoing_jobs WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): OutgoingJobEntity?

    @Query("SELECT * FROM outgoing_jobs WHERE messageId = :messageId LIMIT 1")
    suspend fun findByMessageId(messageId: String): OutgoingJobEntity?

    @Query("SELECT * FROM outgoing_jobs WHERE status = 'FAILED' ORDER BY updatedAt ASC LIMIT :limit")
    suspend fun failed(limit: Int): List<OutgoingJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: OutgoingJobEntity)

    @Query("UPDATE outgoing_jobs SET status = :status, attempts = :attempts, nextAttemptAt = :nextAttemptAt, updatedAt = :updatedAt, lastError = :lastError, outcomeAmbiguous = :ambiguous WHERE id = :id")
    suspend fun updateState(
        id: String,
        status: String,
        attempts: Int,
        nextAttemptAt: Long,
        updatedAt: Long,
        lastError: String?,
        ambiguous: Boolean,
    )

    @Query("SELECT COUNT(*) FROM outgoing_jobs WHERE status IN ('QUEUED','SENDING')")
    suspend fun queueDepth(): Int

    @Query("SELECT COUNT(*) FROM outgoing_jobs WHERE status = 'QUEUED'")
    fun observeQueueDepth(): Flow<Int>

    @Query("DELETE FROM outgoing_jobs WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ScheduledMessageDao {

    @Query("SELECT * FROM scheduled_messages WHERE status = 'SCHEDULED' AND scheduledAt <= :now ORDER BY scheduledAt ASC")
    suspend fun due(now: Long): List<ScheduledMessageEntity>

    @Query("SELECT * FROM scheduled_messages ORDER BY scheduledAt ASC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<ScheduledMessageEntity>

    @Query("SELECT * FROM scheduled_messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ScheduledMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: ScheduledMessageEntity)

    @Query("UPDATE scheduled_messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)
}

@Dao
interface SecurityDao {

    @Query("SELECT * FROM admin_account WHERE id = 'owner' LIMIT 1")
    suspend fun admin(): AdminAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAdmin(account: AdminAccountEntity)

    @Query("UPDATE admin_account SET failedAttempts = :attempts, lockedUntil = :lockedUntil WHERE id = 'owner'")
    suspend fun updateLockout(attempts: Int, lockedUntil: Long?)

    @Query("SELECT * FROM api_clients ORDER BY createdAt DESC")
    suspend fun clients(): List<ApiClientEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClient(client: ApiClientEntity)

    @Query("SELECT * FROM api_keys WHERE revokedAt IS NULL")
    suspend fun activeKeys(): List<ApiKeyEntity>

    @Query("SELECT * FROM api_keys WHERE prefix = :prefix AND revokedAt IS NULL LIMIT 1")
    suspend fun findByPrefix(prefix: String): ApiKeyEntity?

    @Query("SELECT * FROM api_keys ORDER BY createdAt DESC")
    suspend fun allKeys(): List<ApiKeyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertKey(key: ApiKeyEntity)

    @Query("UPDATE api_keys SET revokedAt = :at WHERE id = :id")
    suspend fun revokeKey(id: String, at: Long)

    @Query("UPDATE api_keys SET lastUsedAt = :at WHERE id = :id")
    suspend fun touchKey(id: String, at: Long)

    @Insert
    suspend fun audit(entry: AuditEntity)

    @Query("SELECT * FROM audit_log ORDER BY at DESC LIMIT :limit")
    suspend fun recentAudit(limit: Int): List<AuditEntity>
}

@Dao
interface GatewayDao {

    @Query("SELECT * FROM webhooks ORDER BY createdAt DESC")
    suspend fun webhooks(): List<WebhookEntity>

    @Query("SELECT * FROM webhooks WHERE isEnabled = 1")
    suspend fun enabledWebhooks(): List<WebhookEntity>

    @Query("SELECT * FROM webhooks WHERE id = :id LIMIT 1")
    suspend fun webhook(id: String): WebhookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWebhook(webhook: WebhookEntity)

    @Query("DELETE FROM webhooks WHERE id = :id")
    suspend fun deleteWebhook(id: String)

    @Insert
    suspend fun recordAttempt(attempt: WebhookAttemptEntity)

    @Query("SELECT * FROM webhook_attempts ORDER BY attemptedAt DESC LIMIT :limit")
    suspend fun recentAttempts(limit: Int): List<WebhookAttemptEntity>

    @Insert
    suspend fun insertEvent(event: EventEntity): Long

    @Query("SELECT * FROM events ORDER BY seq DESC LIMIT :limit")
    suspend fun recentEvents(limit: Int): List<EventEntity>

    @Query("UPDATE events SET publishedAt = :at WHERE seq = :seq")
    suspend fun markEventPublished(seq: Long, at: Long)

    @Query("DELETE FROM events WHERE createdAt < :cutoff AND publishedAt IS NOT NULL")
    suspend fun pruneEvents(cutoff: Long)

    @Query("SELECT * FROM automation_rules ORDER BY priority ASC")
    suspend fun rules(): List<AutomationRuleEntity>

    @Query("SELECT * FROM automation_rules WHERE isEnabled = 1 ORDER BY priority ASC")
    suspend fun enabledRules(): List<AutomationRuleEntity>

    @Query("SELECT * FROM automation_rules WHERE id = :id LIMIT 1")
    suspend fun rule(id: String): AutomationRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: AutomationRuleEntity)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteRule(id: String)

    @Insert
    suspend fun recordRun(run: AutomationRunEntity)

    @Query("SELECT * FROM automation_runs WHERE ruleId = :ruleId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun runs(ruleId: String, limit: Int): List<AutomationRunEntity>
}

@Dao
interface TemplateDao {

    @Query("SELECT * FROM message_templates ORDER BY name ASC")
    suspend fun all(): List<MessageTemplateEntity>

    @Query("SELECT * FROM message_templates WHERE id = :id LIMIT 1")
    suspend fun find(id: String): MessageTemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: MessageTemplateEntity)

    @Query("UPDATE message_templates SET usageCount = usageCount + 1, updatedAt = :at WHERE id = :id")
    suspend fun incrementUsage(id: String, at: Long)

    @Query("DELETE FROM message_templates WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM message_templates")
    suspend fun count(): Int
}

@Dao
interface SettingsDao {

    @Query("SELECT value FROM settings WHERE key = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(setting: SettingEntity)

    @Query("SELECT * FROM settings")
    suspend fun all(): List<SettingEntity>

    @Query("DELETE FROM settings WHERE key = :key")
    suspend fun remove(key: String)

    @Query("SELECT * FROM sip_accounts ORDER BY createdAt ASC")
    suspend fun sipAccounts(): List<SipAccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSipAccount(account: SipAccountEntity)

    @Query("DELETE FROM sip_accounts WHERE id = :id")
    suspend fun deleteSipAccount(id: String)

    @Query("SELECT * FROM sim_preferences ORDER BY slotIndex ASC")
    suspend fun simPreferences(): List<SimPreferenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSimPreference(preference: SimPreferenceEntity)
}

@Dao
interface TelephonyDao {

    @Query("SELECT * FROM calls ORDER BY startedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun calls(limit: Int, offset: Int): List<CallEntity>

    @Query("SELECT * FROM calls WHERE outcome = :outcome ORDER BY startedAt DESC LIMIT :limit")
    suspend fun callsByOutcome(outcome: String, limit: Int): List<CallEntity>

    @Query("SELECT * FROM calls WHERE id = :id LIMIT 1")
    suspend fun call(id: String): CallEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCall(call: CallEntity)

    @Query("UPDATE calls SET notes = :notes WHERE id = :id")
    suspend fun setCallNotes(id: String, notes: String?)

    @Query("UPDATE calls SET endedAt = :endedAt, durationSeconds = :duration, outcome = :outcome, state = :state WHERE id = :id")
    suspend fun finishCall(id: String, endedAt: Long, duration: Long, outcome: String, state: String)

    @Query("SELECT * FROM recordings ORDER BY startedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun recordings(limit: Int, offset: Int): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE id = :id LIMIT 1")
    suspend fun recording(id: String): RecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecording(recording: RecordingEntity)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteRecording(id: String)

    @Query("SELECT SUM(sizeBytes) FROM recordings WHERE state = 'AVAILABLE'")
    suspend fun recordingBytes(): Long?
}
