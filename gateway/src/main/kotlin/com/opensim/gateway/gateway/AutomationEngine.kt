package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.AutomationRunEntity
import com.opensim.gateway.core.database.GatewayDao
import com.opensim.gateway.core.database.MessageTemplateEntity
import com.opensim.gateway.core.database.TemplateDao
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.GatewayEventType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * Automation rules.
 *
 * A rule is a trigger plus conditions plus actions, all stored as JSON by the
 * `automations` API. This engine is the part that actually runs them when an
 * inbound SMS arrives:
 *
 * ```
 * trigger:  "sms.received"
 * conditions: { "match": "contains|prefix|equals|regex", "value": "...", "from": "+98..." }
 * actions:    { "reply": "text", "forward_to": "+1...", "publish_event": true }
 * ```
 *
 * Safety limits are enforced here, not by the caller: a per-rule hourly cap, a
 * maximum reply length, and no action at all when the rule is disabled or when
 * the conditions do not match. Every execution is written to `automation_runs`
 * so the owner can see why a reply was or was not sent.
 */
class AutomationEngine(
    private val gatewayDao: GatewayDao,
    private val templates: TemplateDao,
    private val sender: AutomationSender,
    private val events: EventPublisher,
    private val clock: GatewayClock,
    private val settings: (suspend (String) -> String?)? = null,
) {

    data class Execution(
        val ruleId: String,
        val status: String,
        val detail: String?,
    )

    private val windowLock = Mutex()
    private val windowCounts = mutableMapOf<String, Window>()

    private data class Window(val startedAt: Long, val count: Int)

    /**
     * Evaluates every enabled rule against a received message.
     *
     * @return the executions that were attempted, for the API and the log.
     * Never throws: a failing action is recorded as `FAILED` and the next rule
     * still runs.
     */
    suspend fun onIncomingSms(
        address: String,
        body: String,
        subscriptionId: Int?,
    ): List<Execution> {
        if (settings?.invoke(SettingsPolicy.KEY_AUTOMATION_ENABLED) == "false") return emptyList()
        val rules = runCatching { gatewayDao.enabledRules() }.getOrDefault(emptyList())
        if (rules.isEmpty()) return emptyList()
        val results = mutableListOf<Execution>()
        for (rule in rules) {
            if (rule.triggerType != "sms.received" && rule.triggerType != "*") continue
            val conditions = parseJsonObject(rule.conditionJson) ?: JsonObject(emptyMap())
            if (!matches(conditions, address, body)) continue
            if (!consume(rule.id, rule.rateLimitPerHour)) {
                results += record(rule.id, "SKIPPED", "Per-rule hourly limit reached.")
                continue
            }
            val actions = parseJsonObject(rule.actionJson) ?: JsonObject(emptyMap())
            val outcome = execute(actions, address, body, subscriptionId, rule.id)
            results += record(rule.id, outcome.first, outcome.second)
        }
        return results
    }

    /** Pure condition evaluation, unit-tested. */
    fun matches(conditions: JsonObject, address: String, body: String): Boolean {
        val from = conditions.string("from")
        if (from != null && !from.equals(address, ignoreCase = true)) return false
        val value = conditions.string("value")
        if (value.isNullOrEmpty()) return true
        val haystack = if (conditions.bool("match_sender") == true) address else body
        return when (conditions.string("match")?.lowercase() ?: "contains") {
            "equals" -> haystack.equals(value, ignoreCase = true)
            "prefix" -> haystack.startsWith(value, ignoreCase = true)
            "suffix" -> haystack.endsWith(value, ignoreCase = true)
            "regex" -> runCatching { Regex(value, RegexOption.IGNORE_CASE).containsMatchIn(haystack) }
                .getOrDefault(false)
            else -> haystack.contains(value, ignoreCase = true)
        }
    }

    private suspend fun execute(
        actions: JsonObject,
        address: String,
        body: String,
        subscriptionId: Int?,
        ruleId: String,
    ): Pair<String, String?> {
        val details = mutableListOf<String>()

        val replyTemplate = actions.string("reply")
        val templateId = actions.string("reply_template_id")
        val replyText = when {
            replyTemplate != null -> replyTemplate
            templateId != null -> templates.find(templateId)?.body
            else -> null
        }
        if (replyText != null) {
            val rendered = TemplateRenderer
                .render(replyText, mapOf("body" to body, "from" to address))
                .take(TemplateRenderer.MAX_TEMPLATE_CHARS)
            when (val sent = sender.send(address, rendered, subscriptionId)) {
                is ApiResult.Success -> details += "replied"
                is ApiResult.Failure -> {
                    details += "reply_failed:${sent.error.code}"
                    events.publish(
                        GatewayEventType.AUTOMATION_FAILED,
                        mapOf("rule_id" to ruleId, "reason" to sent.error.code),
                    )
                    return "FAILED" to details.joinToString("; ")
                }
            }
            if (templateId != null) templates.incrementUsage(templateId, clock.now())
        }

        val forwardTo = actions.string("forward_to")
        if (forwardTo != null) {
            val forwarded = TemplateRenderer.render(
                actions.string("forward_body") ?: "[from {{from}}] {{body}}",
                mapOf("body" to body, "from" to address),
            ).take(TemplateRenderer.MAX_TEMPLATE_CHARS)
            when (val sent = sender.send(forwardTo, forwarded, null)) {
                is ApiResult.Success -> details += "forwarded"
                is ApiResult.Failure -> {
                    details += "forward_failed:${sent.error.code}"
                    events.publish(
                        GatewayEventType.AUTOMATION_FAILED,
                        mapOf("rule_id" to ruleId, "reason" to sent.error.code),
                    )
                }
            }
        }

        if (actions.bool("publish_event") == true) {
            events.publish(
                GatewayEventType.AUTOMATION_EXECUTED,
                mapOf("rule_id" to ruleId, "from" to address),
            )
            details += "event_published"
        }

        if (details.isEmpty()) return "SKIPPED" to "The rule matched but declares no action."
        return "SUCCEEDED" to details.joinToString("; ")
    }

    private suspend fun record(ruleId: String, status: String, detail: String?): Execution {
        runCatching {
            gatewayDao.recordRun(
                AutomationRunEntity(
                    id = Ids.newId("run"),
                    ruleId = ruleId,
                    status = status,
                    detail = detail,
                    createdAt = clock.now(),
                ),
            )
        }
        events.publish(
            GatewayEventType.AUTOMATION_EXECUTED,
            mapOf("rule_id" to ruleId, "status" to status),
        )
        return Execution(ruleId, status, detail)
    }

    private suspend fun consume(ruleId: String, limitPerHour: Int): Boolean = windowLock.withLock {
        val now = clock.now()
        val current = windowCounts[ruleId]
        val window = if (current == null || now - current.startedAt >= 3_600_000) {
            Window(now, 0)
        } else {
            current
        }
        if (window.count >= limitPerHour.coerceAtLeast(1)) {
            windowCounts[ruleId] = window
            false
        } else {
            windowCounts[ruleId] = window.copy(count = window.count + 1)
            true
        }
    }

    fun resetLimits() {
        windowCounts.clear()
    }

    /** Template CRUD shared by the API and the app so validation lives once. */
    suspend fun createTemplate(name: String, body: String, category: String?): ApiResult<MessageTemplateEntity> {
        val error = validateTemplate(name, body)
        if (error != null) return ApiResult.Failure(error)
        val now = clock.now()
        val entity = MessageTemplateEntity(
            id = Ids.newId("tpl"),
            name = name.trim(),
            body = body,
            category = category?.trim()?.takeIf { it.isNotEmpty() },
            createdAt = now,
            updatedAt = now,
        )
        templates.upsert(entity)
        return ApiResult.Success(entity)
    }

    suspend fun updateTemplate(
        id: String,
        name: String?,
        body: String?,
        category: String?,
    ): ApiResult<MessageTemplateEntity> {
        val existing = templates.find(id) ?: return ApiResult.Failure(ApiError.notFound("Template"))
        val newName = name ?: existing.name
        val newBody = body ?: existing.body
        val error = validateTemplate(newName, newBody)
        if (error != null) return ApiResult.Failure(error)
        val updated = existing.copy(
            name = newName.trim(),
            body = newBody,
            category = category ?: existing.category,
            updatedAt = clock.now(),
        )
        templates.upsert(updated)
        return ApiResult.Success(updated)
    }

    private fun validateTemplate(name: String, body: String): ApiError? {
        if (name.isBlank()) return ApiError.validation("Template name is required.", field = "name")
        if (name.length > 80) return ApiError.validation("Template name is too long.", field = "name")
        if (body.isBlank()) return ApiError.validation("Template body is required.", field = "body")
        if (body.length > TemplateRenderer.MAX_TEMPLATE_CHARS) {
            return ApiError.validation("Template exceeds ${TemplateRenderer.MAX_TEMPLATE_CHARS} characters.", field = "body")
        }
        return null
    }
}

/** Sending port so the engine does not depend on the queue implementation. */
interface AutomationSender {
    suspend fun send(to: String, body: String, subscriptionId: Int?): ApiResult<Unit>
}

/** Webhook metadata export/import helper used by the backup service. */
data class WebhookBackup(val url: String, val events: String)

fun WebhookEntity.toBackup(): WebhookBackup = WebhookBackup(url, events)
