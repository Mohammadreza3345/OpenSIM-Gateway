package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.AutomationRuleEntity
import com.opensim.gateway.core.database.MessageEntity
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.MessageDirection
import com.opensim.gateway.core.models.MessageStatus
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import com.opensim.gateway.core.security.Scope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * REST API v1.
 *
 * Every response is an envelope: `{"success":true,"data":{...},"meta":{...}}` or
 * `{"success":false,"error":{"code":...,"message":...}}`. Unsupported device
 * capabilities return 501 with `capability_unsupported` instead of a fake
 * success payload.
 */
fun buildApiRouter(
    services: ApiServices,
    authenticator: suspend (HttpRequestContext) -> ApiResult<AuthenticatedPrincipal>,
): Router {
    val router = Router(authenticator)
    val db = services.database
    val clock = services.clock
    // Sending has its own budget: authentication allows far more requests than
    // a client should ever spend on real messages.
    val sendThrottle = SendThrottle(clock)

    fun ok(data: JsonObject, status: Int = 200): HttpResponse = HttpResponse.json(status, successEnvelope(data))

    fun fail(error: ApiError): HttpResponse = HttpResponse.error(error.httpStatus, error)

    fun fromResult(result: ApiResult<*>, status: Int = 200, data: JsonObject): HttpResponse = when (result) {
        is ApiResult.Success -> HttpResponse.json(status, successEnvelope(data))
        is ApiResult.Failure -> fail(result.error)
    }

    fun badRequest(message: String): HttpResponse = fail(ApiError.validation(message))

    // ---------------------------------------------------------------- health
    router.get("/health", emptySet()) {
        val info = services.serverInfo()
        ok(
            buildJsonObject {
                put("status", "ok")
                put("uptime_seconds", (clock.now() - info.startedAt) / 1000)
                put("version", services.device.snapshot().appVersion)
            },
        )
    }

    // ---------------------------------------------------------------- device
    router.get("/device/status", setOf(Scope.DEVICE_READ)) {
        val snapshot = services.device.snapshot()
        val capabilities = services.device.capabilities()
        val info = services.serverInfo()
        val queueDepth = services.queue.queueDepth()
        ok(
            buildJsonObject {
                put("battery_percent", snapshot.batteryPercent)
                put("is_charging", snapshot.isCharging)
                put("network_type", snapshot.networkType)
                put("network_connected", snapshot.isNetworkConnected)
                put("thermal_status", snapshot.thermalStatus)
                put("server_started_at", info.startedAt)
                put("server_uptime_seconds", (clock.now() - info.startedAt) / 1000)
                put("server_bind", "${info.host}:${info.port}")
                put("local_network_exposed", info.localNetworkExposed)
                put("tls_enabled", info.tlsEnabled)
                put("tls_fingerprint", info.tlsFingerprint)
                put("sandbox", info.sandbox)
                put("active_connections", info.activeConnections)
                put("requests_served", info.requestCount)
                put("queue_depth", queueDepth)
                put("queue_paused", services.queue.isQueuePaused())
                put("is_default_sms_app", capabilities.isDefaultSmsApp)
                put("is_default_dialer", capabilities.isDefaultDialer)
                putJsonArray("sims") { services.device.sims().forEach { add(it.toApiJson()) } }
            },
        )
    }

    router.get("/device/capabilities", setOf(Scope.DEVICE_READ)) {
        val c = services.device.capabilities()
        val info = services.serverInfo()
        ok(
            buildJsonObject {
                put("sandbox", info.sandbox)
                put("default_sms_app", c.isDefaultSmsApp)
                put("default_dialer", c.isDefaultDialer)
                put("can_send_sms", c.canSendSms)
                put("can_read_sms", c.canReadSms)
                put("sim_count", c.simCount)
                put("call_recording_supported", c.canRecordCellularCalls)
                put("call_recording_note", c.recordingLimitation)
                put("sip_supported", c.sipSupported)
                put("sip_note", c.sipLimitation)
                put("gsm_to_sip_bridge_supported", c.gsmToSipBridgeSupported)
                put("gsm_to_sip_note", c.gsmToSipLimitation)
            },
        )
    }

    router.get("/device/sims", setOf(Scope.DEVICE_READ)) {
        ok(buildJsonObject { put("sims", kotlinx.serialization.json.JsonArray(services.device.sims().map { it.toApiJson() })) })
    }

    router.get("/device/network", setOf(Scope.DEVICE_READ)) {
        val s = services.device.snapshot()
        ok(
            buildJsonObject {
                put("type", s.networkType)
                put("connected", s.isNetworkConnected)
            },
        )
    }

    router.get("/device/storage", setOf(Scope.DEVICE_READ)) {
        val s = services.device.snapshot()
        val recordingBytes = runCatching { db.telephony().recordingBytes() ?: 0L }.getOrDefault(0L)
        ok(
            buildJsonObject {
                put("free_bytes", s.storageFreeBytes)
                put("total_bytes", s.storageTotalBytes)
                put("recordings_bytes", recordingBytes)
            },
        )
    }

    router.get("/device/version", emptySet()) {
        val s = services.device.snapshot()
        ok(
            buildJsonObject {
                put("app_version", s.appVersion)
                put("android_version", s.androidVersion)
                put("model", s.model)
                put("api", "v1")
            },
        )
    }

    // ------------------------------------------------------------------ auth
    router.post("/auth/login", emptySet()) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val password = json.string("password") ?: return@post badRequest("password is required.")
        when (val result = services.auth.login(password.toCharArray(), request.remoteAddress)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> {
                val ticket = result.value
                HttpResponse.json(
                    status = 200,
                    payload = successEnvelope(
                        buildJsonObject {
                            put("expires_at", ticket.expiresAt)
                            put("csrf_token", ticket.csrfToken)
                        },
                    ),
                    extraHeaders = mapOf(
                        "Set-Cookie" to "osg_session=${ticket.token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=43200",
                    ),
                )
            }
        }
    }

    router.post("/auth/logout", emptySet(), sessionOnly = true) { request ->
        services.auth.logout(sessionToken(request))
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("logged_out", true) }))
    }

    router.get("/auth/session", emptySet(), sessionOnly = true) { request ->
        ok(
            buildJsonObject {
                put("client", "web-panel")
                put("csrf_token", services.auth.csrfTokenFor(sessionToken(request)))
                put("scopes", kotlinx.serialization.json.JsonArray(Scope.all().map { kotlinx.serialization.json.JsonPrimitive(it.wireName) }))
            },
        )
    }

    // ------------------------------------------------------------------- sms
    router.post("/sms/send", setOf(Scope.SMS_SEND)) { request ->
        val throttleKey = request.principal?.clientId ?: "unknown"
        if (!sendThrottle.allow(throttleKey)) {
            return@post fail(ApiError.rateLimited(sendThrottle.retryAfterSeconds(throttleKey)))
        }
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val to = json.string("to") ?: return@post badRequest("to is required.")
        val message = resolveMessageBody(json, services)
            ?: return@post badRequest("message or template_id is required.")
        val sim = resolveSim(json, services)
        if (sim.error != null) return@post fail(sim.error)
        when (val result = services.queue.enqueue(
            to = to,
            body = message,
            subscriptionId = sim.value,
            reference = json.string("reference"),
            idempotencyKey = request.header("idempotency-key"),
        )) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(
                buildJsonObject {
                    put("id", result.value.messageId)
                    put("status", result.value.status.name)
                    put("segments", result.value.segments)
                    put("sandbox", result.value.sandbox)
                },
                status = 202,
            )
        }
    }

    router.post("/sms/bulk", setOf(Scope.SMS_SEND)) { request ->
        val throttleKey = request.principal?.clientId ?: "unknown"
        if (!sendThrottle.allow(throttleKey)) {
            return@post fail(ApiError.rateLimited(sendThrottle.retryAfterSeconds(throttleKey)))
        }
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val items = json.array("messages") ?: return@post badRequest("messages[] is required.")
        if (items.size > 100) return@post badRequest("At most 100 messages per batch.")
        val accepted = mutableListOf<JsonObject>()
        val rejected = mutableListOf<JsonObject>()
        items.forEachIndexed { index, element ->
            val item = runCatching { element as JsonObject }.getOrNull()
            if (item == null) {
                rejected += buildJsonObject { put("index", index); put("error", "invalid_item") }
                return@forEachIndexed
            }
            val to = item.string("to").orEmpty()
            val body = item.string("message").orEmpty()
        val subscription = resolveSim(item, services)
            if (subscription.error != null) {
                rejected += buildJsonObject {
                    put("index", index)
                    put("error", subscription.error.code)
                }
                return@forEachIndexed
            }
            when (val result = services.queue.enqueue(to, body, subscription.value, item.string("reference"), null)) {
                is ApiResult.Success -> accepted += buildJsonObject {
                    put("index", index)
                    put("id", result.value.messageId)
                    put("status", result.value.status.name)
                }
                is ApiResult.Failure -> rejected += buildJsonObject {
                    put("index", index)
                    put("error", result.error.code)
                }
            }
        }
        ok(
            buildJsonObject {
                put("accepted", kotlinx.serialization.json.JsonArray(accepted))
                put("rejected", kotlinx.serialization.json.JsonArray(rejected))
            },
            status = 202,
        )
    }

    router.post("/sms/schedule", setOf(Scope.SMS_SEND)) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val to = json.string("to") ?: return@post badRequest("to is required.")
        val message = json.string("message") ?: return@post badRequest("message is required.")
        val scheduledAt = json.long("scheduled_at")
            ?: return@post badRequest("scheduled_at (epoch millis) is required.")
        if (scheduledAt <= clock.now()) return@post badRequest("scheduled_at must be in the future.")
        val subscription = resolveSim(json, services)
        if (subscription.error != null) return@post fail(subscription.error)
        when (val result = services.queue.enqueue(to, message, subscription.value, json.string("reference"), null, scheduledAt)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(
                buildJsonObject {
                    put("id", result.value.messageId)
                    put("status", result.value.status.name)
                    put("scheduled_at", scheduledAt)
                },
                status = 202,
            )
        }
    }

    router.get("/sms/inbox", setOf(Scope.SMS_READ)) { request ->
        if (!services.smsInbox.canRead()) {
            return@get fail(
                ApiError(code = "permission_denied", message = "READ_SMS permission is not granted.", httpStatus = 403),
            )
        }
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = services.smsInbox.inbox(limit, offset).map { it.toApiJson() }
        HttpResponse.json(
            200,
            successEnvelope(listJson(items), pageMeta(limit, offset, null)),
        )
    }

    router.get("/sms/sent", setOf(Scope.SMS_READ)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = if (services.smsInbox.canRead()) {
            services.smsInbox.sent(limit, offset).map { it.toApiJson() }
        } else {
            db.messages().byStatus(MessageStatus.SENT.name, limit, offset).map { it.toApiJson() }
        }
        HttpResponse.json(200, successEnvelope(listJson(items), pageMeta(limit, offset, null)))
    }

    router.get("/sms/failed", setOf(Scope.SMS_READ)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = db.messages()
            .byStatus(MessageStatus.FAILED.name, limit, offset)
            .map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items), pageMeta(limit, offset, null)))
    }

    router.get("/sms/scheduled", setOf(Scope.SMS_READ)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = db.scheduledMessages().page(limit, offset).map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items), pageMeta(limit, offset, null)))
    }

    router.get("/sms/conversations", setOf(Scope.SMS_READ)) {
        val items = db.conversations().let { dao ->
            runCatching { dao.observeAll().first() }.getOrDefault(emptyList())
        }
        ok(buildJsonObject { put("items", kotlinx.serialization.json.JsonArray(items.map { it.toApiJson() })) })
    }

    router.get("/sms/messages/{id}", setOf(Scope.SMS_READ)) { request ->
        val message = db.messages().findById(request.param("id"))
            ?: return@get fail(ApiError.notFound("Message"))
        ok(message.toApiJson())
    }

    router.delete("/sms/messages/{id}", setOf(Scope.SMS_MANAGE)) { request ->
        val id = request.param("id")
        db.messages().findById(id) ?: return@delete fail(ApiError.notFound("Message"))
        db.messages().delete(id)
        services.events.publish(
            com.opensim.gateway.core.models.GatewayEventType.SMS_CANCELLED,
            mapOf("message_id" to id, "reason" to "deleted"),
        )
        ok(buildJsonObject { put("deleted", true) })
    }

    router.post("/sms/messages/{id}/retry", setOf(Scope.SMS_SEND)) { request ->
        fromResult(
            services.queue.retry(request.param("id")),
            data = buildJsonObject { put("status", MessageStatus.QUEUED.name) },
        )
    }

    router.post("/sms/messages/{id}/cancel", setOf(Scope.SMS_SEND)) { request ->
        fromResult(
            services.queue.cancel(request.param("id")),
            data = buildJsonObject { put("status", MessageStatus.CANCELLED.name) },
        )
    }

    router.get("/sms/queue", setOf(Scope.SMS_READ)) {
        val paused = services.queue.isQueuePaused()
        ok(
            buildJsonObject {
                put("depth", services.queue.queueDepth())
                put("paused", paused)
            },
        )
    }

    router.post("/sms/queue/pause", setOf(Scope.SMS_MANAGE)) {
        services.queue.pauseQueue()
        ok(buildJsonObject { put("paused", true) })
    }

    router.post("/sms/queue/resume", setOf(Scope.SMS_MANAGE)) {
        services.queue.resumeQueue()
        ok(buildJsonObject { put("paused", false) })
    }

    // ----------------------------------------------------------------- calls
    router.post("/calls/dial", setOf(Scope.CALLS_CONTROL)) { request ->
        if (!services.calls.canControl()) {
            return@post fail(
                ApiError(code = "capability_unsupported", message = "CALL_PHONE permission is not granted.", httpStatus = 501),
            )
        }
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val to = json.string("to") ?: return@post badRequest("to is required.")
        if (EmergencyNumbers.isEmergency(to)) {
            return@post fail(
                ApiError(
                    code = "emergency_call_blocked",
                    message = "Emergency numbers can never be dialled by a remote client.",
                    httpStatus = 403,
                ),
            )
        }
        val subscription = resolveSim(json, services)
        if (subscription.error != null) return@post fail(subscription.error)
        when (val result = services.calls.dial(to, subscription.value)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> ok(
                buildJsonObject {
                    put("call_id", result.value.callId)
                    put("state", "DIALING")
                },
                status = 202,
            )
        }
    }

    router.get("/calls/active", setOf(Scope.CALLS_READ)) {
        ok(
            buildJsonObject {
                putJsonArray("items") {
                    services.calls.activeCalls().forEach { call ->
                        add(buildJsonObject {
                            put("call_id", call.callId)
                            put("address", call.address)
                            put("state", call.state)
                            put("direction", call.direction)
                            put("started_at", call.startedAt)
                            put("on_hold", call.isHold)
                        })
                    }
                }
            },
        )
    }

    router.get("/calls/history", setOf(Scope.CALLS_READ)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = db.telephony().calls(limit, offset).map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items), pageMeta(limit, offset, null)))
    }

    router.get("/calls/missed", setOf(Scope.CALLS_READ)) {
        val items = db.telephony().callsByOutcome("MISSED", 100).map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items)))
    }

    router.get("/calls/{id}", setOf(Scope.CALLS_READ)) { request ->
        val call = db.telephony().call(request.param("id")) ?: return@get fail(ApiError.notFound("Call"))
        ok(call.toApiJson())
    }

    router.post("/calls/{id}/answer", setOf(Scope.CALLS_CONTROL)) { request ->
        fromResult(services.calls.answer(request.param("id")), data = buildJsonObject { put("state", "ANSWERED") })
    }

    router.post("/calls/{id}/reject", setOf(Scope.CALLS_CONTROL)) { request ->
        fromResult(services.calls.reject(request.param("id")), data = buildJsonObject { put("state", "REJECTED") })
    }

    router.post("/calls/{id}/hangup", setOf(Scope.CALLS_CONTROL)) { request ->
        fromResult(services.calls.hangup(request.param("id")), data = buildJsonObject { put("state", "ENDED") })
    }

    router.post("/calls/{id}/hold", setOf(Scope.CALLS_CONTROL)) { request ->
        fromResult(services.calls.hold(request.param("id")), data = buildJsonObject { put("on_hold", true) })
    }

    router.post("/calls/{id}/resume", setOf(Scope.CALLS_CONTROL)) { request ->
        fromResult(services.calls.resume(request.param("id")), data = buildJsonObject { put("on_hold", false) })
    }

    router.post("/calls/{id}/dtmf", setOf(Scope.CALLS_CONTROL)) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val digits = json.string("digits") ?: return@post badRequest("digits is required.")
        if (!digits.matches(Regex("^[0-9*#]{1,32}$"))) return@post badRequest("digits must be 0-9, * or #.")
        fromResult(services.calls.sendDtmf(request.param("id"), digits), data = buildJsonObject { put("sent", true) })
    }

    router.post("/calls/{id}/notes", setOf(Scope.CALLS_CONTROL)) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val notes = json.string("notes").orEmpty()
        val id = request.param("id")
        db.telephony().call(id) ?: return@post fail(ApiError.notFound("Call"))
        db.telephony().setCallNotes(id, notes)
        ok(buildJsonObject { put("notes", notes) })
    }

    // ------------------------------------------------------------ recordings
    router.get("/recordings", setOf(Scope.RECORDINGS_READ)) { request ->
        val limit = request.queryInt("limit", 50).coerceIn(1, 200)
        val offset = request.queryInt("offset", 0).coerceAtLeast(0)
        val items = services.recordings.list(limit, offset).map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items), pageMeta(limit, offset, null)))
    }

    router.get("/recordings/{id}", setOf(Scope.RECORDINGS_READ)) { request ->
        val recording = services.recordings.find(request.param("id"))
            ?: return@get fail(ApiError.notFound("Recording"))
        ok(recording.toApiJson())
    }

    router.get("/recordings/{id}/download", setOf(Scope.RECORDINGS_MANAGE)) { request ->
        val id = request.param("id")
        val recording = services.recordings.find(id) ?: return@get fail(ApiError.notFound("Recording"))
        val path = services.recordings.filePath(id)
            ?: return@get fail(
                ApiError(code = "recording_unavailable", message = "The recording file is not available.", httpStatus = 409),
            )
        val file = java.io.File(path)
        if (!file.exists()) {
            return@get fail(ApiError.notFound("Recording file"))
        }
        HttpResponse.Stream(
            status = 200,
            contentType = "audio/mp4",
            stream = file.inputStream(),
            contentLength = file.length(),
            headers = mapOf(
                "Content-Disposition" to "attachment; filename=\"${recording.id}.m4a\"",
                "Cache-Control" to "no-store",
            ),
        )
    }

    router.delete("/recordings/{id}", setOf(Scope.RECORDINGS_MANAGE)) { request ->
        fromResult(services.recordings.delete(request.param("id")), data = buildJsonObject { put("deleted", true) })
    }

    // ----------------------------------------------------------------- events
    router.get("/events", setOf(Scope.DEVICE_READ)) { request ->
        val limit = request.queryInt("limit", 100).coerceIn(1, 500)
        val items = services.events.recent(limit).map { entity ->
            buildJsonObject {
                put("id", entity.eventId)
                put("type", entity.type)
                put("created_at", entity.createdAt)
                put("payload", parseJsonObject(entity.payloadJson) ?: buildJsonObject { })
            }
        }
        HttpResponse.json(200, successEnvelope(listJson(items)))
    }

    // ------------------------------------------------------------------ misc
    router.get("/settings", setOf(Scope.SETTINGS_MANAGE)) {
        val settings = db.settings().all().filterNot { it.key.contains("secret", ignoreCase = true) }
        ok(
            buildJsonObject {
                putJsonArray("items") {
                    settings.forEach { setting ->
                        add(buildJsonObject {
                            put("key", setting.key)
                            put("value", setting.value)
                            put("updated_at", setting.updatedAt)
                        })
                    }
                }
            },
        )
    }

    router.patch("/settings", setOf(Scope.SETTINGS_MANAGE)) { request ->
        val json = request.bodyJson() ?: return@patch badRequest("A JSON body is required.")
        val updated = mutableListOf<String>()
        val rejected = mutableListOf<kotlinx.serialization.json.JsonObject>()
        json.entries.forEach { (key, value) ->
            val text = runCatching { value.toString().trim('"') }.getOrDefault("")
            val error = SettingsPolicy.validate(key, text)
            if (error != null) {
                rejected += buildJsonObject {
                    put("key", key)
                    put("reason", error)
                }
                return@forEach
            }
            db.settings().put(com.opensim.gateway.core.database.SettingEntity(key, text, clock.now()))
            updated += key
        }
        if (updated.isEmpty() && rejected.isNotEmpty()) {
            return@patch fail(ApiError.validation("No setting was accepted. See rejected[].", field = "settings"))
        }
        ok(
            buildJsonObject {
                put("updated", kotlinx.serialization.json.JsonArray(updated.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("rejected", kotlinx.serialization.json.JsonArray(rejected))
            },
        )
    }

    // ---------------------------------------------------------- diagnostics
    router.get("/device/diagnostics", setOf(Scope.DEVICE_READ)) {
        val snapshot = services.device.snapshot()
        val c = services.device.capabilities()
        val info = services.serverInfo()
        val messageCount = runCatching { db.messages().countAll() }.getOrDefault(0)
        val failedSends = runCatching {
            db.messages().countByStatus(MessageStatus.FAILED.name) +
                db.messages().countByStatus(MessageStatus.SEND_OUTCOME_UNKNOWN.name)
        }.getOrDefault(0)
        val hooks = runCatching { db.gateway().webhooks() }.getOrDefault(emptyList())
        val hookFailures = runCatching { db.gateway().recentAttempts(200).count { !it.success } }.getOrDefault(0)
        val templates = runCatching { db.templates().count() }.getOrDefault(0)
        ok(
            buildJsonObject {
                put("app_version", snapshot.appVersion)
                put("android_version", snapshot.androidVersion)
                put("model", snapshot.model)
                put("battery_percent", snapshot.batteryPercent)
                put("is_charging", snapshot.isCharging)
                put("network_type", snapshot.networkType)
                put("network_connected", snapshot.isNetworkConnected)
                put("thermal_status", snapshot.thermalStatus)
                put("battery_optimization_ignored", snapshot.isIgnoringBatteryOptimizations)
                put("storage_free_bytes", snapshot.storageFreeBytes)
                put("storage_total_bytes", snapshot.storageTotalBytes)
                put("default_sms_app", c.isDefaultSmsApp)
                put("default_dialer", c.isDefaultDialer)
                put("can_send_sms", c.canSendSms)
                put("can_read_sms", c.canReadSms)
                put("sim_count", c.simCount)
                put("server_running", info.startedAt > 0)
                put("server_bind", "${info.host}:${info.port}")
                put("local_network_exposed", info.localNetworkExposed)
                put("tls_enabled", info.tlsEnabled)
                put("tls_fingerprint", info.tlsFingerprint)
                put("sandbox", info.sandbox)
                put("requests_served", info.requestCount)
                put("websocket_connections", info.activeConnections)
                put("queue_depth", services.queue.queueDepth())
                put("queue_paused", services.queue.isQueuePaused())
                put("messages_stored", messageCount)
                put("messages_failed", failedSends)
                put("templates", templates)
                put("webhooks", hooks.size)
                put("webhook_failures", hookFailures)
                put("call_recording_supported", c.canRecordCellularCalls)
                put("sip_supported", c.sipSupported)
                put("gsm_to_sip_bridge_supported", c.gsmToSipBridgeSupported)
            },
        )
    }

    router.get("/audit", setOf(Scope.ADMIN)) { request ->
        val limit = request.queryInt("limit", 100).coerceIn(1, 500)
        val items = db.security().recentAudit(limit).map { it.toApiJson() }
        HttpResponse.json(200, successEnvelope(listJson(items)))
    }

    router.get("/api-keys", setOf(Scope.ADMIN)) {
        val keys = db.security().allKeys()
        ok(
            buildJsonObject {
                putJsonArray("items") {
                    keys.forEach { key ->
                        add(buildJsonObject {
                            put("id", key.id)
                            put("client_id", key.clientId)
                            put("prefix", key.prefix)
                            put("scopes", key.scopes)
                            put("created_at", key.createdAt)
                            put("expires_at", key.expiresAt)
                            put("last_used_at", key.lastUsedAt)
                            put("revoked", key.revokedAt != null)
                        })
                    }
                }
            },
        )
    }

    router.post("/api-keys", setOf(Scope.ADMIN)) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val name = json.string("name") ?: return@post badRequest("name is required.")
        val scopes = json.array("scopes")
            ?.mapNotNull { runCatching { it.toString().trim('"') }.getOrNull() }
            ?.let { Scope.parseAll(it.joinToString(",")) }
            ?.takeIf { it.isNotEmpty() }
            ?: return@post badRequest("scopes[] is required.")
        val expiresAt = json.long("expires_at")
        when (val result = services.auth.createApiKey(name, scopes, expiresAt)) {
            is ApiResult.Failure -> fail(result.error)
            is ApiResult.Success -> {
                val (plaintext, record) = result.value
                ok(
                    buildJsonObject {
                        put("id", record.id)
                        put("api_key", plaintext)
                        put("prefix", record.prefix)
                        put("scopes", record.scopes)
                        put("note", "Store this key now. It is shown once and never stored in plaintext.")
                    },
                    status = 201,
                )
            }
        }
    }

    router.delete("/api-keys/{id}", setOf(Scope.ADMIN)) { request ->
        fromResult(services.auth.revokeApiKey(request.param("id")), data = buildJsonObject { put("revoked", true) })
    }

    router.post("/admin/password", emptySet(), sessionOnly = true) { request ->
        val json = request.bodyJson() ?: return@post badRequest("A JSON body is required.")
        val current = json.string("current_password") ?: return@post badRequest("current_password is required.")
        val next = json.string("new_password") ?: return@post badRequest("new_password is required.")
        fromResult(
            services.auth.changeAdministratorPassword(current.toCharArray(), next.toCharArray()),
            data = buildJsonObject { put("changed", true) },
        )
    }

    return router
}

/** Reads `sim.slot` or `sim.subscription_id` and maps it to a subscription id. */
fun resolveSim(json: JsonObject, services: ApiServices): ResolvedSim =
    SimResolver.resolve(json, services.device.sims())

/**
 * Resolves the outgoing body either from `message` or from a stored template
 * rendered with `variables`. Returns null when neither is present.
 */
private suspend fun resolveMessageBody(json: JsonObject, services: ApiServices): String? {
    json.string("message")?.let { return it }
    val templateId = json.string("template_id") ?: return null
    val template = services.database.templates().find(templateId) ?: return null
    val variables = json.obj("variables")?.entries?.associate { (key, value) ->
        key to value.toString().trim('"')
    }.orEmpty()
    services.database.templates().incrementUsage(templateId, services.clock.now())
    return TemplateRenderer.render(template.body, variables)
}

private fun sessionToken(request: HttpRequestContext): String? {
    val cookie = request.header("cookie") ?: return null
    return cookie.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("osg_session=") }
        ?.substringAfter('=')
}
