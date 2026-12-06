package com.opensim.gateway.app

import com.opensim.gateway.core.models.MessageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Sanitized diagnostics for support requests.
 *
 * Deliberately excluded: message bodies, phone numbers, contact names, API keys,
 * session tokens, webhook URLs, TLS passwords and certificate private material.
 * SIM labels are shown only in their masked form provided by `SimInfo.safeLabel`.
 */
object DiagnosticReport {

    suspend fun build(container: AppContainer): String = withContext(Dispatchers.IO) {
        val snapshot = container.deviceInfo.snapshot()
        val capabilities = container.deviceInfo.capabilities()
        val info = container.runtimeInfo()
        val tls = container.tlsStatus()
        val settings = runCatching { container.database.settings().all() }.getOrDefault(emptyList())
        val tlsConfigured = container.tlsMaterial() != null

        fun setting(key: String): String? = settings.firstOrNull { it.key == key }?.value

        buildJsonObject {
            put("report", "opensim-gateway-diagnostics")
            put("report_version", 1)
            put("generated_at", container.clock.now())
            put("app_version", snapshot.appVersion)
            put("android_version", snapshot.androidVersion)
            put("model", snapshot.model)
            put("sandbox", container.isSandboxMode())
            put("onboarded", setting(AppContainer.KEY_ONBOARDED) == "true")
            put("battery_percent", snapshot.batteryPercent)
            put("is_charging", snapshot.isCharging)
            put("battery_optimization_ignored", snapshot.isIgnoringBatteryOptimizations)
            put("network_type", snapshot.networkType)
            put("network_connected", snapshot.isNetworkConnected)
            put("thermal_status", snapshot.thermalStatus)
            put("storage_free_bytes", snapshot.storageFreeBytes)
            put("storage_total_bytes", snapshot.storageTotalBytes)

            put("foreground_service_running", container.isServerRunning())
            put("server_running", container.isServerRunning())
            put("server_host", info.host)
            put("server_port", info.port)
            put("local_network_exposed", info.localNetworkExposed)
            put("tls_enabled", info.tlsEnabled)
            put("tls_configured", tlsConfigured)
            put("tls_fingerprint_sha256", info.tlsFingerprint ?: tls.fingerprintSha256)
            put("tls_problem", tls.problem)
            put("requests_served", info.requestCount)
            put("websocket_clients", info.activeConnections)

            put("default_sms_app", capabilities.isDefaultSmsApp)
            put("default_dialer", capabilities.isDefaultDialer)
            put("can_send_sms", capabilities.canSendSms)
            put("can_read_sms", capabilities.canReadSms)
            put("sim_count", capabilities.simCount)
            put("cellular_recording_supported", capabilities.canRecordCellularCalls)
            put("cellular_recording_note", capabilities.recordingLimitation)
            put("sip_supported", capabilities.sipSupported)
            put("sip_note", capabilities.sipLimitation)
            put("gsm_to_sip_supported", capabilities.gsmToSipBridgeSupported)
            put("gsm_to_sip_note", capabilities.gsmToSipLimitation)

            put("sims", buildJsonArray {
                capabilities.simCount.let { }
                container.deviceInfo.sims().forEach { sim ->
                    add(buildJsonObject {
                        put("slot", sim.slotIndex)
                        put("label", sim.safeLabel)
                        put("default_for_sms", sim.isDefaultForSms)
                        put("default_for_calls", sim.isDefaultForCalls)
                        put("is_active", sim.isActive)
                    })
                }
            })

            put("queue_depth", runCatching { container.queue.queueDepth() }.getOrDefault(0))
            put("queue_paused", runCatching { container.queue.isQueuePaused() }.getOrDefault(false))
            put("messages_total", runCatching { container.database.messages().countAll() }.getOrDefault(0))
            put(
                "messages_failed_or_unknown",
                runCatching {
                    container.database.messages().countByStatus(MessageStatus.FAILED.name) +
                        container.database.messages().countByStatus(MessageStatus.SEND_OUTCOME_UNKNOWN.name)
                }.getOrDefault(0),
            )
            put("conversations", runCatching { container.database.conversations().count() }.getOrDefault(0))
            put("calls_recorded", runCatching { container.database.telephony().calls(500, 0).size }.getOrDefault(0))
            put("templates", runCatching { container.database.templates().count() }.getOrDefault(0))
            put("automation_rules", runCatching { container.database.gateway().rules().size }.getOrDefault(0))
            put(
                "active_api_keys",
                runCatching { container.database.security().allKeys().count { it.revokedAt == null } }.getOrDefault(0),
            )
            put("webhooks", runCatching { container.database.gateway().webhooks().size }.getOrDefault(0))
            put(
                "webhook_recent_failures",
                runCatching { container.database.gateway().recentAttempts(200).count { !it.success } }.getOrDefault(0),
            )
        }.toString()
    }
}
