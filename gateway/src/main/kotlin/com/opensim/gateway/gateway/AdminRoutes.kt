package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.AutomationRuleEntity
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.MessageStatus
import com.opensim.gateway.core.security.Scope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Administrative surface: contacts, automations, webhooks, statistics.
 * Registered on the same [Router] so authentication and scopes behave
 * identically across the API.
 */
fun Router.registerAdminRoutes(services: ApiServices) {

    val contacts = services.contacts
    val db = services.database

    fun ok(data: JsonObject, status: Int = 200): HttpResponse = HttpResponse.json(status, successEnvelope(data))
    fun fail(error: ApiError): HttpResponse = HttpResponse.error(error.httpStatus, error)

    // ------------------------------------------------------------- contacts
    get("/contacts", setOf(Scope.CONTACTS_READ)) { request ->
        if (!contacts.canRead()) {
            return@get fail(
                ApiError(code = "permission_denied", message = "READ_CONTACTS permission is not granted.", httpStatus = 403),
            )
        }
        val limit = request.queryInt("limit", 100).coerceIn(1, 500)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val query = request.query["q"]
        val items = if (query.isNullOrBlank()) {
            contacts.list(limit, offset)
        } else {
            contacts.search(query, limit)
        }
        HttpResponse.json(200, successEnvelope(listJson(items.map { it.toApiJson() }), pageMeta(limit, offset, null)))
    }

    get("/contacts/{id}", setOf(Scope.CONTACTS_READ)) { request ->
        val contact = contacts.find(request.param("id")) ?: return@get fail(ApiError.notFound("Contact"))
        ok(contact.toApiJson())
    }

    post("/contacts", setOf(Scope.CONTACTS_WRITE)) { request ->
        if (!contacts.canWrite()) {
            return@post fail(
                ApiError(code = "permission_denied", message = "WRITE_CONTACTS permission is not granted.", httpStatus = 403),
            )
        }
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val record = json.toContactRecord(id = Ids.newId("contact"))
        when (val result = contacts.upsert(record)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(buildJsonObject { put("id", result.value) }, status = 201)
        }
    }

    patch("/contacts/{id}", setOf(Scope.CONTACTS_WRITE)) { request ->
        val existing = contacts.find(request.param("id")) ?: return@patch fail(ApiError.notFound("Contact"))
        val json = request.bodyJson() ?: return@patch fail(ApiError.validation("A JSON body is required."))
        val merged = json.toContactRecord(id = existing.id, fallback = existing)
        when (val result = contacts.upsert(merged)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(buildJsonObject { put("id", result.value) })
        }
    }

    delete("/contacts/{id}", setOf(Scope.CONTACTS_WRITE)) { request ->
        when (val result = contacts.delete(request.param("id"))) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(buildJsonObject { put("deleted", true) })
        }
    }

    get("/contacts/export", setOf(Scope.CONTACTS_READ)) {
        if (!contacts.canRead()) {
            return@get fail(
                ApiError(code = "permission_denied", message = "READ_CONTACTS permission is not granted.", httpStatus = 403),
            )
        }
        val all = contacts.list(5_000, 0)
        val csv = buildString {
            append("display_name,number,email,starred\n")
            all.forEach { contact ->
                contact.numbers.forEach { number ->
                    append(csvEscape(contact.displayName)).append(',')
                    append(csvEscape(number)).append(',')
                    append(csvEscape(contact.emails.firstOrNull().orEmpty())).append(',')
                    append(contact.starred).append('\n')
                }
            }
        }
        HttpResponse.binary(
            status = 200,
            contentType = "text/csv; charset=utf-8",
            bytes = csv.toByteArray(Charsets.UTF_8),
            filename = "opensim-contacts.csv",
        )
    }

    post("/contacts/import", setOf(Scope.CONTACTS_WRITE)) {
        // Bulk import into the platform contact provider is intentionally not
        // implemented: partial writes to the shared address book are hard to
        // roll back. The endpoint reports that honestly instead of pretending.
        fail(
            ApiError(
                code = "capability_unsupported",
                message = "Bulk contact import into the system address book is not implemented yet. Use CSV export and individual creates.",
                httpStatus = 501,
            ),
        )
    }

    // ---------------------------------------------------------- automations
    get("/automations", setOf(Scope.AUTOMATIONS_MANAGE)) {
        val rules = db.gateway().rules()
        ok(buildJsonObject { put("items", JsonArray(rules.map { it.toApiJson() })) })
    }

    post("/automations", setOf(Scope.AUTOMATIONS_MANAGE)) { request ->
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val name = json.string("name") ?: return@post fail(ApiError.validation("name is required."))
        val trigger = json.string("trigger") ?: return@post fail(ApiError.validation("trigger is required."))
        val rateLimit = (json.int("rate_limit_per_hour") ?: 30).coerceIn(1, 600)
        val rule = AutomationRuleEntity(
            id = Ids.newId("rule"),
            name = name,
            triggerType = trigger,
            conditionJson = (json.obj("conditions") ?: buildJsonObject { }).toString(),
            actionJson = (json.obj("actions") ?: buildJsonObject { }).toString(),
            isEnabled = json.bool("enabled") ?: true,
            priority = json.int("priority") ?: 100,
            rateLimitPerHour = rateLimit,
            createdAt = services.clock.now(),
        )
        db.gateway().upsertRule(rule)
        ok(rule.toApiJson(), status = 201)
    }

    patch("/automations/{id}", setOf(Scope.AUTOMATIONS_MANAGE)) { request ->
        val existing = db.gateway().rule(request.param("id")) ?: return@patch fail(ApiError.notFound("Automation"))
        val json = request.bodyJson() ?: return@patch fail(ApiError.validation("A JSON body is required."))
        val updated = existing.copy(
            name = json.string("name") ?: existing.name,
            triggerType = json.string("trigger") ?: existing.triggerType,
            conditionJson = json.obj("conditions")?.toString() ?: existing.conditionJson,
            actionJson = json.obj("actions")?.toString() ?: existing.actionJson,
            isEnabled = json.bool("enabled") ?: existing.isEnabled,
            priority = json.int("priority") ?: existing.priority,
            rateLimitPerHour = json.int("rate_limit_per_hour") ?: existing.rateLimitPerHour,
        )
        db.gateway().upsertRule(updated)
        ok(updated.toApiJson())
    }

    delete("/automations/{id}", setOf(Scope.AUTOMATIONS_MANAGE)) { request ->
        db.gateway().deleteRule(request.param("id"))
        ok(buildJsonObject { put("deleted", true) })
    }

    get("/automations/{id}/executions", setOf(Scope.AUTOMATIONS_MANAGE)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val runs = db.gateway().runs(request.param("id"), limit)
        ok(
            buildJsonObject {
                putJsonArray("items") {
                    runs.forEach { run ->
                        add(buildJsonObject {
                            put("id", run.id)
                            put("status", run.status)
                            put("detail", run.detail)
                            put("created_at", run.createdAt)
                        })
                    }
                }
            },
        )
    }

    // -------------------------------------------------------------- webhooks
    get("/webhooks", setOf(Scope.WEBHOOKS_MANAGE)) {
        val hooks = db.gateway().webhooks()
        ok(buildJsonObject { put("items", JsonArray(hooks.map { it.toApiJson() })) })
    }

    post("/webhooks", setOf(Scope.WEBHOOKS_MANAGE)) { request ->
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val url = json.string("url") ?: return@post fail(ApiError.validation("url is required."))
        val validationError = UrlValidator.validate(url, allowLoopback = json.bool("allow_loopback") == true)
        if (validationError != null) return@post fail(ApiError.validation(validationError, field = "url"))
        val events = json.string("events") ?: "*"
        val secretRef = "webhook:${Ids.newSecret(8)}"
        services.secrets.put(secretRef, Ids.newSecret(32))
        val hook = WebhookEntity(
            id = Ids.newId("wh"),
            url = url,
            secretRef = secretRef,
            events = events,
            isEnabled = json.bool("enabled") ?: true,
            createdAt = services.clock.now(),
        )
        db.gateway().upsertWebhook(hook)
        ok(hook.toApiJson(), status = 201)
    }

    patch("/webhooks/{id}", setOf(Scope.WEBHOOKS_MANAGE)) { request ->
        val existing = db.gateway().webhook(request.param("id")) ?: return@patch fail(ApiError.notFound("Webhook"))
        val json = request.bodyJson() ?: return@patch fail(ApiError.validation("A JSON body is required."))
        val url = json.string("url") ?: existing.url
        val validationError = UrlValidator.validate(url, allowLoopback = json.bool("allow_loopback") == true)
        if (validationError != null) return@patch fail(ApiError.validation(validationError, field = "url"))
        val updated = existing.copy(
            url = url,
            events = json.string("events") ?: existing.events,
            isEnabled = json.bool("enabled") ?: existing.isEnabled,
            consecutiveFailures = 0,
        )
        db.gateway().upsertWebhook(updated)
        ok(updated.toApiJson())
    }

    delete("/webhooks/{id}", setOf(Scope.WEBHOOKS_MANAGE)) { request ->
        val hook = db.gateway().webhook(request.param("id"))
        if (hook != null) {
            services.secrets.remove(hook.secretRef)
            db.gateway().deleteWebhook(hook.id)
        }
        ok(buildJsonObject { put("deleted", true) })
    }

    post("/webhooks/{id}/test", setOf(Scope.WEBHOOKS_MANAGE)) { request ->
        val hook = db.gateway().webhook(request.param("id")) ?: return@post fail(ApiError.notFound("Webhook"))
        val delivered = services.webhooks.sendTest(hook)
        ok(buildJsonObject { put("delivered", delivered) })
    }

    get("/webhooks/attempts", setOf(Scope.WEBHOOKS_MANAGE)) { request ->
        val limit = request.queryInt("limit", 100).coerceIn(1, 500)
        val attempts = db.gateway().recentAttempts(limit)
        ok(buildJsonObject { put("items", JsonArray(attempts.map { it.toApiJson() })) })
    }

    // ------------------------------------------------------------- templates
    get("/sms/templates", setOf(Scope.SMS_READ)) {
        val items = db.templates().all()
        ok(buildJsonObject { put("items", JsonArray(items.map { it.toApiJson() })) })
    }

    post("/sms/templates", setOf(Scope.SMS_MANAGE)) { request ->
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val name = json.string("name") ?: return@post fail(ApiError.validation("name is required."))
        val body = json.string("body") ?: return@post fail(ApiError.validation("body is required."))
        when (val result = services.automation.createTemplate(name, body, json.string("category"))) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(result.value.toApiJson(), status = 201)
        }
    }

    patch("/sms/templates/{id}", setOf(Scope.SMS_MANAGE)) { request ->
        val json = request.bodyJson() ?: return@patch fail(ApiError.validation("A JSON body is required."))
        when (
            val result = services.automation.updateTemplate(
                id = request.param("id"),
                name = json.string("name"),
                body = json.string("body"),
                category = json.string("category"),
            )
        ) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(result.value.toApiJson())
        }
    }

    delete("/sms/templates/{id}", setOf(Scope.SMS_MANAGE)) { request ->
        val id = request.param("id")
        db.templates().find(id) ?: return@delete fail(ApiError.notFound("Template"))
        db.templates().delete(id)
        ok(buildJsonObject { put("deleted", true) })
    }

    // ---------------------------------------------------------------- backup
    post("/backup/export", setOf(Scope.ADMIN)) { request ->
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val passphrase = json.string("passphrase")
            ?: return@post fail(ApiError.validation("passphrase is required.", field = "passphrase"))
        when (val result = services.backup.export(passphrase.toCharArray())) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(
                buildJsonObject {
                    put("format", "osgb1")
                    put("size_bytes", result.value.size)
                    put("created_at", services.clock.now())
                    put(
                        "payload_base64",
                        java.util.Base64.getEncoder().encodeToString(result.value),
                    )
                },
                status = 201,
            )
        }
    }

    post("/backup/restore", setOf(Scope.ADMIN)) { request ->
        val json = request.bodyJson() ?: return@post fail(ApiError.validation("A JSON body is required."))
        val passphrase = json.string("passphrase")
            ?: return@post fail(ApiError.validation("passphrase is required.", field = "passphrase"))
        val payload = json.string("payload_base64")
            ?: return@post fail(ApiError.validation("payload_base64 is required.", field = "payload_base64"))
        val bytes = runCatching { java.util.Base64.getDecoder().decode(payload) }.getOrNull()
            ?: return@post fail(ApiError.validation("payload_base64 is not valid base64.", field = "payload_base64"))
        if (bytes.size > BackupService.MAX_BACKUP_BYTES) {
            return@post fail(
                ApiError(code = "payload_too_large", message = "The backup exceeds the size limit.", httpStatus = 413),
            )
        }
        when (val result = services.backup.restore(bytes, passphrase.toCharArray())) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(services.backup.summaryJson(result.value))
        }
    }

    // ------------------------------------------------------------ statistics
    get("/statistics/overview", setOf(Scope.DEVICE_READ)) {
        val now = services.clock.now()
        val since24h = now - 86_400_000
        val sent24h = db.messages().countStatusSince(MessageStatus.SENT.name, since24h) +
            db.messages().countStatusSince(MessageStatus.DELIVERED.name, since24h)
        val failed24h = db.messages().countStatusSince(MessageStatus.FAILED.name, since24h) +
            db.messages().countStatusSince(MessageStatus.SEND_OUTCOME_UNKNOWN.name, since24h)
        val delivered24h = db.messages().countStatusSince(MessageStatus.DELIVERED.name, since24h)
        val incoming24h = db.messages().countSince("INCOMING", since24h)
        val calls24h = db.telephony().calls(200, 0).count { it.startedAt >= since24h }
        ok(
            buildJsonObject {
                put("sms_incoming_24h", incoming24h)
                put("sms_outgoing_24h", sent24h)
                put("sms_failed_24h", failed24h)
                put("sms_delivered_24h", delivered24h)
                put(
                    "delivery_rate",
                    if (sent24h == 0) 0.0 else delivered24h.toDouble() / sent24h.toDouble(),
                )
                put("calls_24h", calls24h)
                put("queue_depth", services.queue.queueDepth())
                put("generated_at", now)
            },
        )
    }

    get("/statistics/sms", setOf(Scope.SMS_READ)) { request ->
        val days = request.queryInt("days", 7).coerceIn(1, 90)
        val entries = buildJsonArray {
            repeat(days) { index ->
                val dayStart = services.clock.now() - (index.toLong() + 1) * 86_400_000
                val dayEnd = dayStart + 86_400_000
                val items = db.messages().page(500, 0).filter { it.createdAt in dayStart until dayEnd }
                add(buildJsonObject {
                    put("date", java.time.Instant.ofEpochMilli(dayStart).toString())
                    put("incoming", items.count { it.direction == "INCOMING" })
                    put("outgoing", items.count { it.direction == "OUTGOING" })
                    put("failed", items.count { it.status == MessageStatus.FAILED.name })
                })
            }
        }
        ok(buildJsonObject { put("days", entries) })
    }

    get("/statistics/calls", setOf(Scope.CALLS_READ)) {
        val calls = db.telephony().calls(500, 0)
        val totalDuration = calls.sumOf { it.durationSeconds }
        ok(
            buildJsonObject {
                put("total_calls", calls.size)
                put("missed", calls.count { it.outcome == "MISSED" })
                put("answered", calls.count { it.outcome == "ANSWERED" })
                put("incoming", calls.count { it.direction == "INCOMING" })
                put("outgoing", calls.count { it.direction == "OUTGOING" })
                put("total_duration_seconds", totalDuration)
                put("average_duration_seconds", if (calls.isEmpty()) 0 else totalDuration / calls.size)
            },
        )
    }

    get("/statistics/sims", setOf(Scope.DEVICE_READ)) {
        ok(
            buildJsonObject {
                putJsonArray("items") {
                    services.device.sims().forEach { sim ->
                        add(buildJsonObject {
                            put("subscription_id", sim.subscriptionId)
                            put("slot", sim.slotIndex)
                            put("label", sim.safeLabel)
                            put("default_for_sms", sim.isDefaultForSms)
                            put("default_for_calls", sim.isDefaultForCalls)
                        })
                    }
                }
            },
        )
    }
}

private fun JsonObject.toContactRecord(id: String, fallback: ContactRecord? = null): ContactRecord {
    val numbers = array("numbers")
        ?.mapNotNull { runCatching { it.toString().trim('"') }.getOrNull() }
        ?.filter { it.isNotBlank() }
        ?: fallback?.numbers
        ?: emptyList()
    val emails = array("emails")
        ?.mapNotNull { runCatching { it.toString().trim('"') }.getOrNull() }
        ?: fallback?.emails
        ?: emptyList()
    return ContactRecord(
        id = id,
        displayName = string("display_name") ?: fallback?.displayName ?: "Unnamed contact",
        numbers = numbers,
        emails = emails,
        starred = bool("starred") ?: fallback?.starred ?: false,
        tags = fallback?.tags ?: emptyList(),
    )
}

private fun csvEscape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
