package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.database.ConversationDao
import com.opensim.gateway.core.database.MessageDao
import com.opensim.gateway.core.database.MessageEntity
import com.opensim.gateway.core.database.OutgoingJobDao
import com.opensim.gateway.core.database.OutgoingJobEntity
import com.opensim.gateway.core.database.ScheduledMessageDao
import com.opensim.gateway.core.database.ScheduledMessageEntity
import com.opensim.gateway.core.database.SettingEntity
import com.opensim.gateway.core.database.SettingsDao
import com.opensim.gateway.core.models.MessageDirection
import com.opensim.gateway.core.models.MessageStatus
import com.opensim.gateway.core.models.SmsDispatchResult
import com.opensim.gateway.core.database.ConversationEntity

/**
 * The single place where outgoing SMS state changes happen.
 *
 * Rules enforced here:
 * - an idempotency key can never create a second message;
 * - a message is only marked SENT after the platform sent callback;
 * - an ambiguous dispatch outcome is never retried automatically;
 * - hourly and daily limits are per device and per SIM.
 */
class MessageQueueService(
    private val messages: MessageDao,
    private val conversations: ConversationDao,
    private val jobs: OutgoingJobDao,
    private val scheduled: ScheduledMessageDao,
    private val settings: SettingsDao,
    private val transport: SmsTransport,
    private val events: EventPublisher,
    private val clock: GatewayClock,
    /** Sandbox Mode: when true, nothing is ever handed to the radio. */
    private val sandboxEnabled: () -> Boolean = { false },
) {

    data class Accepted(
        val messageId: String,
        val status: MessageStatus,
        val segments: Int,
        val sandbox: Boolean = false,
    )

    suspend fun enqueue(
        to: String,
        body: String,
        subscriptionId: Int?,
        reference: String?,
        idempotencyKey: String?,
        scheduledAt: Long? = null,
    ): ApiResult<Accepted> {
        val normalized = normalizeNumber(to)
            ?: return ApiResult.Failure(ApiError.validation("Invalid destination number.", "to"))
        if (body.isBlank()) return ApiResult.Failure(ApiError.validation("Message body is empty.", "message"))
        if (body.length > MAX_BODY_CHARS) {
            return ApiResult.Failure(ApiError.validation("Message exceeds $MAX_BODY_CHARS characters.", "message"))
        }
        val sandbox = sandboxEnabled()
        // Sandbox Mode exists so a tablet without SMS permission or a SIM can
        // exercise the API. It still never reports a real send.
        if (!sandbox && !transport.canSend()) {
            return ApiResult.Failure(
                ApiError(code = "permission_denied", message = "SEND_SMS permission is not granted.", httpStatus = 403),
            )
        }
        if (isOptedOut(normalized)) {
            return ApiResult.Failure(
                ApiError(code = "recipient_opted_out", message = "Recipient is on the opt-out list.", httpStatus = 403),
            )
        }
        if (idempotencyKey != null) {
            val existing = jobs.findByIdempotencyKey(idempotencyKey)
            if (existing != null) {
                return ApiResult.Success(
                    Accepted(
                        messageId = existing.messageId,
                        status = MessageStatus.fromStorage(existing.status),
                        segments = transport.estimateSegments(existing.body),
                    ),
                )
            }
        }
        if (!sandbox && scheduledAt == null) {
            val limitError = checkSendingLimits()
            if (limitError != null) return ApiResult.Failure(limitError)
        }

        val now = clock.now()
        val messageId = Ids.newId("sms")
        val segments = transport.estimateSegments(body)
        val status = when {
            sandbox -> MessageStatus.SANDBOXED
            scheduledAt != null -> MessageStatus.SCHEDULED
            else -> MessageStatus.QUEUED
        }

        val conversation = upsertConversation(normalized, body, now)
        messages.upsert(
            MessageEntity(
                id = messageId,
                conversationId = conversation.id,
                address = normalized,
                direction = MessageDirection.OUTGOING.name,
                body = body,
                status = status.name,
                subscriptionId = subscriptionId,
                reference = reference,
                segments = segments,
                createdAt = now,
                isRead = true,
            ),
        )
        if (sandbox) {
            // No schedule row and no outgoing job: a sandbox message can never
            // be released into the real queue by the foreground service.
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_QUEUED,
                payload = mapOf(
                    "message_id" to messageId,
                    "status" to status.name,
                    "segments" to segments.toString(),
                    "sandbox" to "true",
                ),
            )
        } else if (scheduledAt != null) {
            scheduled.upsert(
                ScheduledMessageEntity(
                    id = Ids.newId("sch"),
                    messageId = messageId,
                    address = normalized,
                    body = body,
                    subscriptionId = subscriptionId,
                    scheduledAt = scheduledAt,
                    status = MessageStatus.SCHEDULED.name,
                    reference = reference,
                    createdAt = now,
                ),
            )
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_QUEUED,
                payload = mapOf(
                    "message_id" to messageId,
                    "status" to status.name,
                    "scheduled_at" to scheduledAt.toString(),
                    "segments" to segments.toString(),
                ),
            )
        } else {
            jobs.upsert(
                OutgoingJobEntity(
                    id = Ids.newId("job"),
                    messageId = messageId,
                    address = normalized,
                    body = body,
                    subscriptionId = subscriptionId,
                    status = MessageStatus.QUEUED.name,
                    nextAttemptAt = now,
                    idempotencyKey = idempotencyKey,
                    reference = reference,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_QUEUED,
                payload = mapOf(
                    "message_id" to messageId,
                    "status" to status.name,
                    "segments" to segments.toString(),
                ),
            )
        }
        settings.put(SettingEntity(KEY_LAST_SEND_AT, now.toString(), now))
        return ApiResult.Success(Accepted(messageId, status, segments, sandbox))
    }

    /**
     * Processes at most [limit] due jobs. Called by the foreground service and
     * by the queue API so behaviour is identical everywhere.
     */
    suspend fun processDue(limit: Int = 10): Int {
        if (isQueuePaused()) return 0
        val now = clock.now()
        val due = jobs.dueJobs(MessageStatus.QUEUED.name, now, limit)
        var processed = 0
        for (job in due) {
            processed += 1
            jobs.updateState(
                id = job.id,
                status = MessageStatus.SENDING.name,
                attempts = job.attempts + 1,
                nextAttemptAt = now,
                updatedAt = now,
                lastError = null,
                ambiguous = false,
            )
            messages.updateStatus(job.messageId, MessageStatus.SENDING.name)
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_SENDING,
                payload = mapOf("message_id" to job.messageId),
            )

            val result = transport.dispatch(job.address, job.body, job.subscriptionId, job.messageId)
            handleDispatchResult(job, result, now)
        }
        releaseDueScheduled()
        return processed
    }

    private suspend fun handleDispatchResult(job: OutgoingJobEntity, result: SmsDispatchResult, now: Long) {
        if (result.accepted) {
            // Wait for the sent callback; SENDING is the truthful state now.
            jobs.updateState(
                id = job.id,
                status = MessageStatus.SENDING.name,
                attempts = job.attempts + 1,
                nextAttemptAt = now,
                updatedAt = now,
                lastError = null,
                ambiguous = false,
            )
            return
        }
        val code = result.failureCode.orEmpty()
        val ambiguous = code.startsWith("ambiguous_dispatch")
        val definitive = !ambiguous
        val attempts = job.attempts + 1
        val canRetry = definitive && attempts < MAX_ATTEMPTS

        val nextStatus = when {
            ambiguous -> MessageStatus.SEND_OUTCOME_UNKNOWN
            canRetry -> MessageStatus.QUEUED
            else -> MessageStatus.FAILED
        }
        val backoff = backoffSeconds(attempts)
        jobs.updateState(
            id = job.id,
            status = nextStatus.name,
            attempts = attempts,
            nextAttemptAt = if (canRetry) now + backoff * 1000 else now,
            updatedAt = now,
            lastError = Redactor.text(code),
            ambiguous = ambiguous,
        )
        messages.updateStatus(
            id = job.messageId,
            status = nextStatus.name,
            errorCode = code.takeIf { it.isNotBlank() },
            errorMessage = if (ambiguous) {
                "The device could not confirm whether the message was transmitted. Automatic retry is disabled to avoid duplicates."
            } else {
                "The device rejected the send request."
            },
        )
        events.publish(
            type = com.opensim.gateway.core.models.GatewayEventType.SMS_FAILED,
            payload = mapOf(
                "message_id" to job.messageId,
                "code" to code,
                "status" to nextStatus.name,
                "retryable" to canRetry.toString(),
            ),
        )
    }

    /**
     * A send that never produced a callback leaves the row in SENDING. After a
     * generous window it becomes DELIVERY_UNKNOWN: accepted by the platform but
     * unconfirmed, never "delivered".
     */
    suspend fun sweepStaleSending(olderThanMillis: Long = 15 * 60_000): Int {
        val cutoff = clock.now() - olderThanMillis
        val stale = messages.staleSending(cutoff, 50)
        stale.forEach { message ->
            messages.updateStatus(
                message.id,
                MessageStatus.DELIVERY_UNKNOWN.name,
                errorMessage = "No sent or delivery report was received from the platform.",
            )
        }
        return stale.size
    }

    /** Called by the sent/delivered broadcast bridge. */
    suspend fun onPlatformSent(messageId: String, success: Boolean, reason: String?) {
        val now = clock.now()
        val message = messages.findById(messageId) ?: return
        val job = jobs.findByMessageId(messageId)
        if (success) {
            messages.updateStatus(messageId, MessageStatus.SENT.name, sentAt = now)
            job?.let {
                jobs.updateState(
                    id = it.id,
                    status = MessageStatus.SENT.name,
                    attempts = it.attempts,
                    nextAttemptAt = now,
                    updatedAt = now,
                    lastError = null,
                    ambiguous = false,
                )
            }
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_SENT,
                payload = mapOf("message_id" to messageId),
            )
        } else {
            val retryable = reason in RETRYABLE_REASONS
            val status = if (retryable) MessageStatus.FAILED else MessageStatus.SEND_OUTCOME_UNKNOWN
            messages.updateStatus(
                messageId,
                status.name,
                errorCode = reason,
                errorMessage = if (retryable) {
                    "The network reported a failure before transmission."
                } else {
                    "The platform reported an unknown outcome; automatic retry is disabled."
                },
            )
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_FAILED,
                payload = mapOf("message_id" to messageId, "code" to (reason ?: "unknown")),
            )
        }
    }

    suspend fun onPlatformDelivered(messageId: String) {
        val now = clock.now()
        messages.updateStatus(messageId, MessageStatus.DELIVERED.name, deliveredAt = now)
        jobs.findByMessageId(messageId)?.let {
            jobs.updateState(
                id = it.id,
                status = MessageStatus.DELIVERED.name,
                attempts = it.attempts,
                nextAttemptAt = now,
                updatedAt = now,
                lastError = null,
                ambiguous = false,
            )
        }
        events.publish(
            type = com.opensim.gateway.core.models.GatewayEventType.SMS_DELIVERED,
            payload = mapOf("message_id" to messageId),
        )
    }

    suspend fun cancel(messageId: String): ApiResult<Unit> {
        // The public identifier is the message id, not the job id; they are
        // distinct rows that happen to be linked by `messageId`.
        val job = jobs.findByMessageId(messageId)
            ?: jobs.findById(messageId)
            ?: return ApiResult.Failure(ApiError.notFound("Queued message"))
        if (job.status == MessageStatus.SENDING.name) {
            return ApiResult.Failure(
                ApiError.conflict("The message is already being transmitted and cannot be cancelled safely."),
            )
        }
        jobs.updateState(
            id = job.id,
            status = MessageStatus.CANCELLED.name,
            attempts = job.attempts,
            nextAttemptAt = clock.now(),
            updatedAt = clock.now(),
            lastError = null,
            ambiguous = false,
        )
        messages.updateStatus(messageId, MessageStatus.CANCELLED.name)
        events.publish(
            type = com.opensim.gateway.core.models.GatewayEventType.SMS_CANCELLED,
            payload = mapOf("message_id" to messageId),
        )
        return ApiResult.Success(Unit)
    }

    suspend fun retry(messageId: String): ApiResult<Unit> {
        val job = jobs.findByMessageId(messageId) ?: jobs.findById(messageId)
        if (job == null) {
            // Sandbox rows never create a job, so they are found by message id.
            if (messages.findById(messageId)?.status == MessageStatus.SANDBOXED.name) {
                return ApiResult.Failure(
                    ApiError.conflict("This message was recorded in Sandbox Mode; there is nothing to retry."),
                )
            }
            return ApiResult.Failure(ApiError.notFound("Message"))
        }
        if (job.status == MessageStatus.SANDBOXED.name) {
            return ApiResult.Failure(
                ApiError.conflict("This message was recorded in Sandbox Mode; there is nothing to retry."),
            )
        }
        if (job.status == MessageStatus.SEND_OUTCOME_UNKNOWN.name) {
            return ApiResult.Failure(
                ApiError.conflict(
                    "The previous send outcome is unknown. Resending could duplicate the SMS; confirm manually first.",
                ),
            )
        }
        if (job.status != MessageStatus.FAILED.name && job.status != MessageStatus.CANCELLED.name) {
            return ApiResult.Failure(ApiError.conflict("Only failed or cancelled messages can be retried."))
        }
        val now = clock.now()
        jobs.updateState(
            id = job.id,
            status = MessageStatus.QUEUED.name,
            attempts = 0,
            nextAttemptAt = now,
            updatedAt = now,
            lastError = null,
            ambiguous = false,
        )
        messages.updateStatus(messageId, MessageStatus.QUEUED.name)
        return ApiResult.Success(Unit)
    }

    suspend fun pauseQueue() {
        settings.put(SettingEntity(KEY_QUEUE_PAUSED, "true", clock.now()))
    }

    suspend fun resumeQueue() {
        settings.put(SettingEntity(KEY_QUEUE_PAUSED, "false", clock.now()))
    }

    suspend fun isQueuePaused(): Boolean = settings.get(KEY_QUEUE_PAUSED) == "true"

    suspend fun queueDepth(): Int = jobs.queueDepth()

    private suspend fun releaseDueScheduled() {
        val now = clock.now()
        for (item in scheduled.due(now)) {
            val messageId = item.messageId ?: messages.page(1, 0).firstOrNull()?.id ?: continue
            scheduled.updateStatus(item.id, "RELEASED")
            messages.updateStatus(messageId, MessageStatus.QUEUED.name)
            jobs.upsert(
                OutgoingJobEntity(
                    id = Ids.newId("job"),
                    messageId = messageId,
                    address = item.address,
                    body = item.body,
                    subscriptionId = item.subscriptionId,
                    status = MessageStatus.QUEUED.name,
                    nextAttemptAt = now,
                    reference = item.reference,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            events.publish(
                type = com.opensim.gateway.core.models.GatewayEventType.SMS_QUEUED,
                payload = mapOf("message_id" to messageId, "status" to MessageStatus.QUEUED.name),
            )
        }
    }

    private suspend fun checkSendingLimits(): ApiError? {
        val now = clock.now()
        val hourlyLimit = settings.get(KEY_HOURLY_LIMIT)?.toIntOrNull() ?: DEFAULT_HOURLY_LIMIT
        val dailyLimit = settings.get(KEY_DAILY_LIMIT)?.toIntOrNull() ?: DEFAULT_DAILY_LIMIT
        val lastHour = messages.countStatusSince(MessageStatus.SENT.name, now - 3_600_000)
        if (lastHour >= hourlyLimit) {
            return ApiError(
                code = "hourly_limit_reached",
                message = "The configured hourly sending limit ($hourlyLimit) has been reached.",
                httpStatus = 429,
            )
        }
        val lastDay = messages.countStatusSince(MessageStatus.SENT.name, now - 86_400_000)
        if (lastDay >= dailyLimit) {
            return ApiError(
                code = "daily_limit_reached",
                message = "The configured daily sending limit ($dailyLimit) has been reached.",
                httpStatus = 429,
            )
        }
        return null
    }

    private suspend fun isOptedOut(number: String): Boolean {
        val raw = settings.get(KEY_OPTOUT_LIST) ?: return false
        return raw.split('\n').map { it.trim() }.any { it.isNotEmpty() && it == number }
    }

    private suspend fun upsertConversation(address: String, body: String, now: Long): ConversationEntity {
        val existing = conversations.findByAddress(address)
        val conversation = existing?.copy(
            lastMessagePreview = body.take(120),
            lastMessageAt = now,
        ) ?: ConversationEntity(
            id = Ids.newId("conv"),
            address = address,
            displayName = null,
            lastMessagePreview = body.take(120),
            lastMessageAt = now,
        )
        conversations.upsert(conversation)
        return conversation
    }

    private fun backoffSeconds(attempt: Int): Long = when (attempt) {
        0, 1 -> 30
        2 -> 120
        3 -> 600
        else -> 1_800
    }

    companion object {
        const val MAX_BODY_CHARS = 2_000
        const val MAX_ATTEMPTS = 4
        const val DEFAULT_HOURLY_LIMIT = 60
        const val DEFAULT_DAILY_LIMIT = 500
        const val KEY_QUEUE_PAUSED = "queue.paused"
        const val KEY_HOURLY_LIMIT = "limits.hourly"
        const val KEY_DAILY_LIMIT = "limits.daily"
        const val KEY_OPTOUT_LIST = "sms.optout"
        const val KEY_LAST_SEND_AT = "sms.last_send_at"

        private val RETRYABLE_REASONS = setOf("no_service", "radio_off")

        /** E.164-ish validation; deliberately permissive about local formats. */
        fun normalizeNumber(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            if (!trimmed.matches(Regex("^[+*#0-9\\s\\-().]{3,20}$"))) return null
            val digits = trimmed.filter { it.isDigit() || it == '+' }
            val plusOnlyLeading = digits.startsWith("+") && digits.drop(1).all { it.isDigit() }
            if (digits.startsWith("+") && !plusOnlyLeading) return null
            return digits
        }
    }
}

/** Publishing port so the queue layer does not depend on the transport layer. */
interface EventPublisher {
    fun publish(type: com.opensim.gateway.core.models.GatewayEventType, payload: Map<String, String>)
}
