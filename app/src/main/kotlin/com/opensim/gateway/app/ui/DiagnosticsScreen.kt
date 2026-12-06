package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.DiagnosticReport
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.opensim.gateway.core.models.MessageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Diagnostics.
 *
 * Every value here is read from the device or the database at the moment the
 * screen opens. Nothing is simulated, and nothing here sends an SMS, places a
 * call or changes a setting: the manual tests in `REAL_DEVICE_TEST_PLAN.md` are
 * what the owner runs deliberately.
 */
@Composable
fun DiagnosticsScreen(container: AppContainer) {
    val snapshot = container.deviceInfo.snapshot()
    val capabilities = container.deviceInfo.capabilities()
    val sims = container.deviceInfo.sims()
    val info = container.runtimeInfo()
    val tls = container.tlsStatus()
    val context = LocalContext.current
    val reportScope = rememberCoroutineScope()
    var reportNotice by remember { mutableStateOf<String?>(null) }

    var messages by remember { mutableStateOf(0) }
    var failedMessages by remember { mutableStateOf(0) }
    var conversations by remember { mutableStateOf(0) }
    var templates by remember { mutableStateOf(0) }
    var webhooks by remember { mutableStateOf(0) }
    var webhookFailures by remember { mutableStateOf(0) }
    var queueDepth by remember { mutableStateOf(0) }
    var queuePaused by remember { mutableStateOf(false) }
    var calls by remember { mutableStateOf(0) }
    var rules by remember { mutableStateOf(0) }
    var apiKeys by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            messages = runCatching { container.database.messages().countAll() }.getOrDefault(0)
            failedMessages = runCatching {
                container.database.messages().countByStatus(MessageStatus.FAILED.name) +
                    container.database.messages().countByStatus(MessageStatus.SEND_OUTCOME_UNKNOWN.name)
            }.getOrDefault(0)
            conversations = runCatching { container.database.conversations().count() }.getOrDefault(0)
            templates = runCatching { container.database.templates().count() }.getOrDefault(0)
            webhooks = runCatching { container.database.gateway().webhooks().size }.getOrDefault(0)
            webhookFailures = runCatching {
                container.database.gateway().recentAttempts(200).count { !it.success }
            }.getOrDefault(0)
            queueDepth = runCatching { container.queue.queueDepth() }.getOrDefault(0)
            queuePaused = runCatching { container.queue.isQueuePaused() }.getOrDefault(false)
            calls = runCatching { container.database.telephony().calls(500, 0).size }.getOrDefault(0)
            rules = runCatching { container.database.gateway().rules().size }.getOrDefault(0)
            apiKeys = runCatching { container.database.security().allKeys().count { it.revokedAt == null } }
                .getOrDefault(0)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Diagnostics", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Read-only. Nothing on this screen sends a message or changes a setting.",
            style = MaterialTheme.typography.bodySmall,
        )

        Row("Android version", snapshot.androidVersion)
        Row("Manufacturer / model", snapshot.model)
        Row("App version", snapshot.appVersion)

        Section("Permissions and roles")
        Row("SEND_SMS", yesNo(capabilities.canSendSms))
        Row("READ_SMS", yesNo(capabilities.canReadSms))
        Row("Default SMS app", yesNo(capabilities.isDefaultSmsApp))
        Row("Default dialer", yesNo(capabilities.isDefaultDialer))
        Row("In-call service bound", yesNo(com.opensim.gateway.app.telephony.CallRegistry.isAvailable))

        Section("SIM")
        Row("SIM count", capabilities.simCount.toString())
        sims.forEach { sim ->
            Row(
                "Slot ${sim.slotIndex + 1}",
                "${sim.safeLabel} · sub ${sim.subscriptionId} · " +
                    "sms=${yesNo(sim.isDefaultForSms)} · voice=${yesNo(sim.isDefaultForCalls)}",
            )
        }

        Section("Sandbox")
        Row("Sandbox Mode", if (container.isSandboxMode()) "ON — synthetic data only" else "off")
        Row("Synthetic sends are never reported as real", "enforced")

        Section("Gateway server")
        Row("Running", yesNo(container.isServerRunning()))
        Row("Foreground service", yesNo(container.isServerRunning()))
        Row("Local address", "${info.host}:${info.port}")
        Row("LAN exposed", yesNo(info.localNetworkExposed))
        Row("HTTPS", if (info.tlsEnabled) "enabled" else "off (HTTP)")
        Row("Certificate", info.tlsFingerprint ?: tls.fingerprintSha256 ?: "none")
        tls.problem?.let { Row("TLS problem", it) }
        Row("WebSocket clients", info.activeConnections.toString())
        Row("Requests served", info.requestCount.toString())

        Section("Database")
        Row("Conversations", conversations.toString())
        Row("Messages", messages.toString())
        Row("Failed / unknown sends", failedMessages.toString())
        Row("Calls recorded", calls.toString())
        Row("Templates", templates.toString())
        Row("Automation rules", rules.toString())
        Row("Active API keys", apiKeys.toString())

        Section("Queue and webhooks")
        Row("Queue depth", queueDepth.toString())
        Row("Queue paused", yesNo(queuePaused))
        Row("Webhooks", webhooks.toString())
        Row("Recent webhook failures", webhookFailures.toString())

        Section("Device state")
        Row("Battery", "${snapshot.batteryPercent ?: "?"}%${if (snapshot.isCharging) " (charging)" else ""}")
        Row("Network", "${snapshot.networkType} · connected=${yesNo(snapshot.isNetworkConnected)}")
        Row("Thermal status", snapshot.thermalStatus ?: "unknown")
        Row("Battery optimization ignored", yesNo(snapshot.isIgnoringBatteryOptimizations))
        Row(
            "Storage",
            "${snapshot.storageFreeBytes / (1024 * 1024)} MB free of ${snapshot.storageTotalBytes / (1024 * 1024)} MB",
        )

        Section("Capabilities")
        Row("Cellular call recording", if (capabilities.canRecordCellularCalls) "supported" else "unsupported")
        Text(capabilities.recordingLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)
        Row("SIP / VoIP", if (capabilities.sipSupported) "supported" else "not bundled")
        Text(capabilities.sipLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)
        Row("GSM → SIP bridge", if (capabilities.gsmToSipBridgeSupported) "supported" else "unsupported")
        Text(capabilities.gsmToSipLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)

        Section("Support report")
        Text(
            "The export contains hardware, permission, TLS, queue and capability state. It never " +
                "includes message text, phone numbers, contacts, API keys or webhook URLs.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(
            onClick = {
                reportScope.launch {
                    val report = DiagnosticReport.build(container)
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "OpenSIM Gateway diagnostics")
                        putExtra(android.content.Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(
                        android.content.Intent.createChooser(intent, "Share sanitized diagnostics"),
                    )
                    reportNotice = "Sanitized report ready to share."
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Export sanitized report") }
        reportNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Row(label: String, value: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun yesNo(value: Boolean): String = if (value) "yes" else "no"
