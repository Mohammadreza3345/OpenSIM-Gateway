package com.opensim.gateway.gateway

import com.opensim.gateway.core.database.AuditEntity
import com.opensim.gateway.core.database.AutomationRuleEntity
import com.opensim.gateway.core.database.CallEntity
import com.opensim.gateway.core.database.ConversationEntity
import com.opensim.gateway.core.database.MessageEntity
import com.opensim.gateway.core.database.ScheduledMessageEntity
import com.opensim.gateway.core.database.WebhookAttemptEntity
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.SimInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Address is partially masked in list responses unless the owner opts out. */
fun maskAddress(address: String): String {
    if (address.length <= 4) return "***"
    return address.take(3) + "***" + address.takeLast(2)
}

fun MessageEntity.toApiJson(includeBody: Boolean = true): JsonObject = buildJsonObject {
    put("id", id)
    put("conversation_id", conversationId)
    put("to", address)
    put("direction", direction)
    put("status", status)
    put("segments", segments)
    put("subscription_id", subscriptionId)
    put("reference", reference)
    put("created_at", createdAt)
    put("sent_at", sentAt)
    put("delivered_at", deliveredAt)
    put("error_code", errorCode)
    put("error_message", errorMessage)
    if (includeBody) put("message", body)
}

fun ConversationEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("address", address)
    put("display_name", displayName)
    put("last_message_at", lastMessageAt)
    put("last_message_preview", lastMessagePreview)
    put("unread_count", unreadCount)
    put("is_pinned", isPinned)
    put("is_archived", isArchived)
    put("is_muted", isMuted)
    put("preferred_subscription_id", preferredSubscriptionId)
    put("label", label)
}

fun ScheduledMessageEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("to", address)
    put("status", status)
    put("scheduled_at", scheduledAt)
    put("reference", reference)
    put("created_at", createdAt)
}

fun InboxMessage.toApiJson(): JsonObject = buildJsonObject {
    put("platform_row_id", platformRowId)
    put("address", address)
    put("direction", direction)
    put("status", status)
    put("message", body)
    put("created_at", timestamp)
    put("subscription_id", subscriptionId)
    put("is_read", isRead)
}

fun CallEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("address", address)
    put("direction", direction)
    put("state", state)
    put("started_at", startedAt)
    put("ended_at", endedAt)
    put("duration_seconds", durationSeconds)
    put("subscription_id", subscriptionId)
    put("outcome", outcome)
    put("notes", notes)
    put("tags", tags)
    put("transport", transport)
}

fun RecordingSummary.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("call_id", callId)
    put("started_at", startedAt)
    put("duration_seconds", durationSeconds)
    put("size_bytes", sizeBytes)
    put("state", state)
}

fun SimInfo.toApiJson(): JsonObject = buildJsonObject {
    put("subscription_id", subscriptionId)
    put("slot", slotIndex)
    put("label", safeLabel)
    put("carrier", carrierName)
    put("default_for_sms", isDefaultForSms)
    put("default_for_calls", isDefaultForCalls)
    put("is_active", isActive)
}

fun ContactRecord.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("display_name", displayName)
    putJsonArray("numbers") { numbers.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
    putJsonArray("emails") { emails.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
    put("starred", starred)
    putJsonArray("tags") { tags.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
}

fun AutomationRuleEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("trigger", triggerType)
    put("conditions", parseJsonObject(conditionJson) ?: buildJsonObject { })
    put("actions", parseJsonObject(actionJson) ?: buildJsonObject { })
    put("enabled", isEnabled)
    put("priority", priority)
    put("rate_limit_per_hour", rateLimitPerHour)
    put("created_at", createdAt)
    put("last_run_at", lastRunAt)
}

fun com.opensim.gateway.core.database.MessageTemplateEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("body", body)
    put("category", category)
    put("usage_count", usageCount)
    put("created_at", createdAt)
    put("updated_at", updatedAt)
    put("placeholders", buildJsonArray {
        com.opensim.gateway.gateway.TemplateRenderer.placeholders(body).sorted().forEach {
            add(kotlinx.serialization.json.JsonPrimitive(it))
        }
    })
}

fun WebhookEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("url", url)
    put("events", events)
    put("enabled", isEnabled)
    put("created_at", createdAt)
    put("last_attempt_at", lastAttemptAt)
    put("consecutive_failures", consecutiveFailures)
}

fun WebhookAttemptEntity.toApiJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("webhook_id", webhookId)
    put("event_id", eventId)
    put("event_type", eventType)
    put("response_code", responseCode)
    put("success", success)
    put("error", error)
    put("attempted_at", attemptedAt)
    put("attempt_number", attemptNumber)
    put("next_retry_at", nextRetryAt)
}

fun AuditEntity.toApiJson(): JsonObject = buildJsonObject {
    put("at", at)
    put("actor", actor)
    put("action", action)
    put("detail", detail)
    put("remote_address", remoteAddress)
}

fun listJson(items: List<JsonObject>): JsonObject = buildJsonObject {
    put("items", JsonArray(items))
}

fun buildJsonArrayOf(items: List<JsonObject>): JsonArray = buildJsonArray {
    items.forEach { add(it) }
}

fun metadata(): JsonObject = buildJsonObject { }

@Suppress("unused")
private fun unusedPutHelpers() {
    val unused = buildJsonObject { putJsonObject("x") { } }
    unused.toString()
}
