package com.opensim.gateway.gateway

import com.opensim.gateway.core.database.AdminAccountEntity
import com.opensim.gateway.core.database.ApiClientEntity
import com.opensim.gateway.core.database.ApiKeyEntity
import com.opensim.gateway.core.database.AuditEntity
import com.opensim.gateway.core.database.AutomationRuleEntity
import com.opensim.gateway.core.database.AutomationRunEntity
import com.opensim.gateway.core.database.CallEntity
import com.opensim.gateway.core.database.ConversationDao
import com.opensim.gateway.core.database.ConversationEntity
import com.opensim.gateway.core.database.EventEntity
import com.opensim.gateway.core.database.GatewayDao
import com.opensim.gateway.core.database.MessageDao
import com.opensim.gateway.core.database.MessageEntity
import com.opensim.gateway.core.database.MessageTemplateEntity
import com.opensim.gateway.core.database.OutgoingJobDao
import com.opensim.gateway.core.database.OutgoingJobEntity
import com.opensim.gateway.core.database.RecordingEntity
import com.opensim.gateway.core.database.ScheduledMessageDao
import com.opensim.gateway.core.database.ScheduledMessageEntity
import com.opensim.gateway.core.database.SecurityDao
import com.opensim.gateway.core.database.SettingEntity
import com.opensim.gateway.core.database.SettingsDao
import com.opensim.gateway.core.database.SimPreferenceEntity
import com.opensim.gateway.core.database.SipAccountEntity
import com.opensim.gateway.core.database.TelephonyDao
import com.opensim.gateway.core.database.TemplateDao
import com.opensim.gateway.core.database.WebhookAttemptEntity
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.GatewayEventType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory DAO implementations used by the JVM test suite.
 *
 * They implement the real Room DAO interfaces, so a test exercises the same
 * query semantics the production classes call. This is what makes queue and
 * backup behaviour testable without an emulator; it is not shipped code.
 */
class FakeClock(var current: Long = 1_700_000_000_000L) : GatewayClock {
    override fun now(): Long = current
}

class InMemorySecurityDao : SecurityDao {
    var admin: AdminAccountEntity? = null
    val clients = mutableListOf<ApiClientEntity>()
    val keys = CopyOnWriteArrayList<ApiKeyEntity>()
    val audit = CopyOnWriteArrayList<AuditEntity>()

    override suspend fun admin(): AdminAccountEntity? = admin
    override suspend fun upsertAdmin(account: AdminAccountEntity) {
        admin = account
    }

    override suspend fun updateLockout(attempts: Int, lockedUntil: Long?) {
        admin = admin?.copy(failedAttempts = attempts, lockedUntil = lockedUntil)
    }

    override suspend fun clients(): List<ApiClientEntity> = clients.toList()
    override suspend fun upsertClient(client: ApiClientEntity) {
        clients.removeAll { it.id == client.id }
        clients += client
    }

    override suspend fun activeKeys(): List<ApiKeyEntity> = keys.filter { it.revokedAt == null }
    override suspend fun findByPrefix(prefix: String): ApiKeyEntity? =
        keys.firstOrNull { it.prefix == prefix && it.revokedAt == null }

    override suspend fun allKeys(): List<ApiKeyEntity> = keys.toList()

    override suspend fun upsertKey(key: ApiKeyEntity) {
        keys.removeAll { it.id == key.id }
        keys += key
    }

    override suspend fun revokeKey(id: String, at: Long) {
        val index = keys.indexOfFirst { it.id == id }
        if (index >= 0) keys[index] = keys[index].copy(revokedAt = at)
    }

    override suspend fun touchKey(id: String, at: Long) {
        val index = keys.indexOfFirst { it.id == id }
        if (index >= 0) keys[index] = keys[index].copy(lastUsedAt = at)
    }

    override suspend fun audit(entry: AuditEntity) {
        audit += entry
    }

    override suspend fun recentAudit(limit: Int): List<AuditEntity> = audit.reversed().take(limit)
}

class InMemoryGatewayDao : GatewayDao {
    val hooks = CopyOnWriteArrayList<WebhookEntity>()
    val attempts = CopyOnWriteArrayList<WebhookAttemptEntity>()
    val events = CopyOnWriteArrayList<EventEntity>()
    val ruleList = CopyOnWriteArrayList<AutomationRuleEntity>()
    val runs = CopyOnWriteArrayList<AutomationRunEntity>()
    private val seq = AtomicLong(1)

    override suspend fun webhooks(): List<WebhookEntity> = hooks.toList()
    override suspend fun enabledWebhooks(): List<WebhookEntity> = hooks.filter { it.isEnabled }
    override suspend fun webhook(id: String): WebhookEntity? = hooks.firstOrNull { it.id == id }

    override suspend fun upsertWebhook(webhook: WebhookEntity) {
        hooks.removeAll { it.id == webhook.id }
        hooks += webhook
    }

    override suspend fun deleteWebhook(id: String) {
        hooks.removeAll { it.id == id }
    }

    override suspend fun recordAttempt(attempt: WebhookAttemptEntity) {
        attempts += attempt
    }

    override suspend fun recentAttempts(limit: Int): List<WebhookAttemptEntity> =
        attempts.sortedByDescending { it.attemptedAt }.take(limit)

    override suspend fun insertEvent(event: EventEntity): Long {
        val id = seq.getAndIncrement()
        events += event.copy(seq = id)
        return id
    }

    override suspend fun recentEvents(limit: Int): List<EventEntity> =
        events.sortedByDescending { it.seq }.take(limit)

    override suspend fun markEventPublished(seq: Long, at: Long) {
        val index = events.indexOfFirst { it.seq == seq }
        if (index >= 0) events[index] = events[index].copy(publishedAt = at)
    }

    override suspend fun pruneEvents(cutoff: Long) {
        events.removeAll { it.createdAt < cutoff && it.publishedAt != null }
    }

    override suspend fun rules(): List<AutomationRuleEntity> = ruleList.sortedBy { it.priority }
    override suspend fun enabledRules(): List<AutomationRuleEntity> =
        ruleList.filter { it.isEnabled }.sortedBy { it.priority }

    override suspend fun rule(id: String): AutomationRuleEntity? = ruleList.firstOrNull { it.id == id }

    override suspend fun upsertRule(rule: AutomationRuleEntity) {
        ruleList.removeAll { it.id == rule.id }
        ruleList += rule
    }

    override suspend fun deleteRule(id: String) {
        ruleList.removeAll { it.id == id }
    }

    override suspend fun recordRun(run: AutomationRunEntity) {
        runs += run
    }

    override suspend fun runs(ruleId: String, limit: Int): List<AutomationRunEntity> =
        runs.filter { it.ruleId == ruleId }.sortedByDescending { it.createdAt }.take(limit)
}

class InMemoryTemplateDao : TemplateDao {
    private val items = CopyOnWriteArrayList<MessageTemplateEntity>()

    override suspend fun all(): List<MessageTemplateEntity> = items.sortedBy { it.name }
    override suspend fun find(id: String): MessageTemplateEntity? = items.firstOrNull { it.id == id }
    override suspend fun upsert(template: MessageTemplateEntity) {
        items.removeAll { it.id == template.id }
        items += template
    }

    override suspend fun incrementUsage(id: String, at: Long) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(usageCount = items[index].usageCount + 1, updatedAt = at)
        }
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    override suspend fun count(): Int = items.size
}

class InMemorySettingsDao : SettingsDao {
    private val map = ConcurrentHashMap<String, SettingEntity>()
    private val sip = CopyOnWriteArrayList<SipAccountEntity>()
    private val sims = CopyOnWriteArrayList<SimPreferenceEntity>()

    override suspend fun get(key: String): String? = map[key]?.value
    override suspend fun put(setting: SettingEntity) {
        map[setting.key] = setting
    }

    override suspend fun all(): List<SettingEntity> = map.values.toList()
    override suspend fun remove(key: String) {
        map.remove(key)
    }

    override suspend fun sipAccounts(): List<SipAccountEntity> = sip.toList()
    override suspend fun upsertSipAccount(account: SipAccountEntity) {
        sip.removeAll { it.id == account.id }
        sip += account
    }

    override suspend fun deleteSipAccount(id: String) {
        sip.removeAll { it.id == id }
    }

    override suspend fun simPreferences(): List<SimPreferenceEntity> = sims.sortedBy { it.slotIndex }
    override suspend fun upsertSimPreference(preference: SimPreferenceEntity) {
        sims.removeAll { it.subscriptionId == preference.subscriptionId }
        sims += preference
    }
}

class InMemoryMessageDao : MessageDao {
    private val items = CopyOnWriteArrayList<MessageEntity>()

    override fun observeConversation(conversationId: String): Flow<List<MessageEntity>> =
        flowOf(items.filter { it.conversationId == conversationId }.sortedBy { it.createdAt })

    override suspend fun page(limit: Int, offset: Int): List<MessageEntity> =
        items.sortedByDescending { it.createdAt }.drop(offset).take(limit)

    override suspend fun byStatus(status: String, limit: Int, offset: Int): List<MessageEntity> =
        items.filter { it.status == status }.sortedByDescending { it.createdAt }.drop(offset).take(limit)

    override suspend fun staleSending(cutoff: Long, limit: Int): List<MessageEntity> =
        items.filter { it.status == "SENDING" && it.createdAt < cutoff }.take(limit)

    override suspend fun findById(id: String): MessageEntity? = items.firstOrNull { it.id == id }

    override suspend fun findByProviderRow(providerRowId: Long): MessageEntity? =
        items.firstOrNull { it.providerRowId == providerRowId }

    override suspend fun search(query: String, limit: Int): List<MessageEntity> =
        items.filter { it.body.contains(query, true) || it.address.contains(query, true) }.take(limit)

    override suspend fun upsert(message: MessageEntity) {
        items.removeAll { it.id == message.id }
        items += message
    }

    override suspend fun update(message: MessageEntity) = upsert(message)

    override suspend fun updateStatus(
        id: String,
        status: String,
        sentAt: Long?,
        deliveredAt: Long?,
        errorCode: String?,
        errorMessage: String?,
    ) {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return
        val current = items[index]
        items[index] = current.copy(
            status = status,
            sentAt = sentAt ?: current.sentAt,
            deliveredAt = deliveredAt ?: current.deliveredAt,
            errorCode = errorCode ?: current.errorCode,
            errorMessage = errorMessage ?: current.errorMessage,
        )
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    override suspend fun deleteConversation(conversationId: String) {
        items.removeAll { it.conversationId == conversationId }
    }

    override suspend fun countSince(direction: String, since: Long): Int =
        items.count { it.direction == direction && it.createdAt >= since }

    override suspend fun countStatusSince(status: String, since: Long): Int =
        items.count { it.status == status && it.createdAt >= since }

    override suspend fun countAll(): Int = items.size
    override suspend fun countByStatus(status: String): Int = items.count { it.status == status }
}

class InMemoryConversationDao : ConversationDao {
    private val items = CopyOnWriteArrayList<ConversationEntity>()

    override fun observeAll(): Flow<List<ConversationEntity>> =
        flowOf(items.sortedByDescending { it.lastMessageAt })

    override suspend fun findByAddress(address: String): ConversationEntity? =
        items.firstOrNull { it.address == address }

    override suspend fun findById(id: String): ConversationEntity? = items.firstOrNull { it.id == id }

    override suspend fun upsert(conversation: ConversationEntity) {
        items.removeAll { it.id == conversation.id }
        items += conversation
    }

    override suspend fun markRead(id: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(unreadCount = 0)
    }

    override suspend fun setPinned(id: String, pinned: Boolean) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(isPinned = pinned)
    }

    override suspend fun setArchived(id: String, archived: Boolean) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(isArchived = archived)
    }

    override suspend fun setMuted(id: String, muted: Boolean) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(isMuted = muted)
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    override suspend fun count(): Int = items.size
}

class InMemoryOutgoingJobDao : OutgoingJobDao {
    private val items = CopyOnWriteArrayList<OutgoingJobEntity>()

    override suspend fun dueJobs(status: String, now: Long, limit: Int): List<OutgoingJobEntity> =
        items.filter { it.status == status && it.nextAttemptAt <= now }.sortedBy { it.createdAt }.take(limit)

    override suspend fun page(limit: Int, offset: Int): List<OutgoingJobEntity> =
        items.sortedBy { it.createdAt }.drop(offset).take(limit)

    override suspend fun findById(id: String): OutgoingJobEntity? = items.firstOrNull { it.id == id }

    override suspend fun findByIdempotencyKey(key: String): OutgoingJobEntity? =
        items.firstOrNull { it.idempotencyKey == key }

    override suspend fun findByMessageId(messageId: String): OutgoingJobEntity? =
        items.firstOrNull { it.messageId == messageId }

    override suspend fun failed(limit: Int): List<OutgoingJobEntity> =
        items.filter { it.status == "FAILED" }.take(limit)

    override suspend fun upsert(job: OutgoingJobEntity) {
        items.removeAll { it.id == job.id }
        items += job
    }

    override suspend fun updateState(
        id: String,
        status: String,
        attempts: Int,
        nextAttemptAt: Long,
        updatedAt: Long,
        lastError: String?,
        ambiguous: Boolean,
    ) {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return
        items[index] = items[index].copy(
            status = status,
            attempts = attempts,
            nextAttemptAt = nextAttemptAt,
            updatedAt = updatedAt,
            lastError = lastError,
            outcomeAmbiguous = ambiguous,
        )
    }

    override suspend fun queueDepth(): Int = items.count { it.status == "QUEUED" || it.status == "SENDING" }

    override fun observeQueueDepth(): Flow<Int> = flowOf(items.count { it.status == "QUEUED" })

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }
}

class InMemoryScheduledDao : ScheduledMessageDao {
    private val items = CopyOnWriteArrayList<ScheduledMessageEntity>()

    override suspend fun due(now: Long): List<ScheduledMessageEntity> =
        items.filter { it.status == "SCHEDULED" && it.scheduledAt <= now }.sortedBy { it.scheduledAt }

    override suspend fun page(limit: Int, offset: Int): List<ScheduledMessageEntity> =
        items.sortedBy { it.scheduledAt }.drop(offset).take(limit)

    override suspend fun findById(id: String): ScheduledMessageEntity? = items.firstOrNull { it.id == id }

    override suspend fun upsert(message: ScheduledMessageEntity) {
        items.removeAll { it.id == message.id }
        items += message
    }

    override suspend fun updateStatus(id: String, status: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(status = status)
    }
}

class InMemoryTelephonyDao : TelephonyDao {
    private val calls = CopyOnWriteArrayList<CallEntity>()
    private val recs = CopyOnWriteArrayList<RecordingEntity>()

    override suspend fun calls(limit: Int, offset: Int): List<CallEntity> =
        calls.sortedByDescending { it.startedAt }.drop(offset).take(limit)

    override suspend fun callsByOutcome(outcome: String, limit: Int): List<CallEntity> =
        calls.filter { it.outcome == outcome }.take(limit)

    override suspend fun call(id: String): CallEntity? = calls.firstOrNull { it.id == id }

    override suspend fun upsertCall(call: CallEntity) {
        calls.removeAll { it.id == call.id }
        calls += call
    }

    override suspend fun setCallNotes(id: String, notes: String?) {
        val index = calls.indexOfFirst { it.id == id }
        if (index >= 0) calls[index] = calls[index].copy(notes = notes)
    }

    override suspend fun finishCall(id: String, endedAt: Long, duration: Long, outcome: String, state: String) {
        val index = calls.indexOfFirst { it.id == id }
        if (index >= 0) {
            calls[index] = calls[index].copy(
                endedAt = endedAt,
                durationSeconds = duration,
                outcome = outcome,
                state = state,
            )
        }
    }

    override suspend fun recordings(limit: Int, offset: Int): List<RecordingEntity> =
        recs.sortedByDescending { it.startedAt }.drop(offset).take(limit)

    override suspend fun recording(id: String): RecordingEntity? = recs.firstOrNull { it.id == id }

    override suspend fun upsertRecording(recording: RecordingEntity) {
        recs.removeAll { it.id == recording.id }
        recs += recording
    }

    override suspend fun deleteRecording(id: String) {
        recs.removeAll { it.id == id }
    }

    override suspend fun recordingBytes(): Long? = recs.sumOf { it.sizeBytes }
}

/** Records published events for assertions. */
class RecordingEventPublisher : EventPublisher {
    val published = CopyOnWriteArrayList<Pair<GatewayEventType, Map<String, String>>>()

    override fun publish(type: GatewayEventType, payload: Map<String, String>) {
        published += type to payload
    }

    fun types(): List<GatewayEventType> = published.map { it.first }
}

/** SMS transport fake with programmable outcomes. */
class FakeSmsTransport(
    var accepted: Boolean = true,
    var failureCode: String? = null,
) : SmsTransport {
    val dispatched = CopyOnWriteArrayList<Triple<String, String, Int?>>()

    override fun canSend(): Boolean = true
    override fun canRead(): Boolean = true
    override fun estimateSegments(body: String): Int = (body.length / 160) + 1

    override fun dispatch(
        to: String,
        body: String,
        subscriptionId: Int?,
        messageId: String,
    ): com.opensim.gateway.core.models.SmsDispatchResult {
        dispatched += Triple(to, body, subscriptionId)
        return com.opensim.gateway.core.models.SmsDispatchResult(
            accepted = accepted,
            parts = estimateSegments(body),
            subscriptionId = subscriptionId ?: -1,
            platformMessageId = null,
            failureCode = failureCode,
        )
    }
}
