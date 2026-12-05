package com.opensim.gateway.gateway

import com.opensim.gateway.core.database.OpenSimDatabase

data class ServerRuntimeInfo(
    val startedAt: Long,
    val host: String,
    val port: Int,
    val localNetworkExposed: Boolean,
    val activeConnections: Int,
    val requestCount: Long,
)

/**
 * Everything the REST routes need. Constructed once by the application layer
 * and shared with the foreground service.
 */
class ApiServices(
    val auth: AuthService,
    val queue: MessageQueueService,
    val events: EventHub,
    val webhooks: WebhookDispatcher,
    val device: DeviceInfoPort,
    val sms: SmsTransport,
    val smsInbox: SmsInboxPort,
    val calls: CallTransport,
    val contacts: ContactsPort,
    val recordings: RecordingPort,
    val clock: GatewayClock,
    val secrets: MutableSecretStore,
    val database: OpenSimDatabase,
    val automation: AutomationEngine,
    val backup: BackupService,
    val serverInfo: () -> ServerRuntimeInfo,
)
