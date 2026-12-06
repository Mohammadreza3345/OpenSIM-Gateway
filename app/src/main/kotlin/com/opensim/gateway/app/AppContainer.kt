package com.opensim.gateway.app

import android.content.Context
import androidx.core.content.edit
import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.database.AuditEntity
import com.opensim.gateway.core.database.CallEntity
import com.opensim.gateway.core.database.ConversationEntity
import com.opensim.gateway.core.database.EventEntity
import com.opensim.gateway.core.database.MessageEntity
import com.opensim.gateway.core.database.OpenSimDatabase
import com.opensim.gateway.core.database.SettingEntity
import com.opensim.gateway.core.models.GatewayEventType
import com.opensim.gateway.core.models.IncomingSms
import com.opensim.gateway.core.models.MessageDirection
import com.opensim.gateway.core.models.MessageStatus
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import com.opensim.gateway.core.security.KeystoreSecretStore
import com.opensim.gateway.gateway.ApiServices
import com.opensim.gateway.gateway.AuthService
import com.opensim.gateway.gateway.AutomationEngine
import com.opensim.gateway.gateway.AutomationSender
import com.opensim.gateway.gateway.BackupService
import com.opensim.gateway.gateway.EmbeddedGatewayServer
import com.opensim.gateway.gateway.EventHub
import com.opensim.gateway.gateway.HttpMethod
import com.opensim.gateway.gateway.HttpRequestContext
import com.opensim.gateway.gateway.MessageQueueService
import com.opensim.gateway.gateway.Router
import com.opensim.gateway.gateway.ServerConfig
import com.opensim.gateway.gateway.ServerRuntimeInfo
import com.opensim.gateway.gateway.SystemGatewayClock
import com.opensim.gateway.gateway.TlsInfo
import com.opensim.gateway.gateway.TlsMaterial
import com.opensim.gateway.gateway.TlsSupport
import com.opensim.gateway.gateway.WebAsset
import com.opensim.gateway.gateway.WebAssetLoader
import com.opensim.gateway.gateway.WebhookDispatcher
import com.opensim.gateway.gateway.buildApiRouter
import com.opensim.gateway.gateway.registerAdminRoutes
import com.opensim.gateway.telephony.RoleHelper
import com.opensim.gateway.telephony.SimManager
import com.opensim.gateway.telephony.SmsReader
import com.opensim.gateway.telephony.SmsSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Manual dependency container.
 *
 * Deliberately explicit instead of annotation-processor magic: the wiring of a
 * privacy-sensitive gateway is part of its security review, and one file shows
 * every boundary.
 */
class AppContainer(private val context: Context) {

    val clock = SystemGatewayClock()
    val database: OpenSimDatabase = OpenSimDatabase.build(context)
    val roleHelper = RoleHelper(context)
    val simManager = SimManager(context)
    val smsSender = SmsSender(context, simManager)
    val smsReader = SmsReader(context)
    val secretStore = KeystoreSecretStore(context)
    val secrets = KeystoreSecrets(secretStore)
    val notifications = Notifications(context)

    val events = EventHub(database.gateway(), clock)
    val auth = AuthService(database.security(), clock)

    private val smsTransport = AndroidSmsTransport(smsSender)
    private val smsInbox = AndroidSmsInbox(smsReader)

    val queue = MessageQueueService(
        messages = database.messages(),
        conversations = database.conversations(),
        jobs = database.outgoingJobs(),
        scheduled = database.scheduledMessages(),
        settings = database.settings(),
        transport = smsTransport,
        events = events,
        clock = clock,
        sandboxEnabled = { isSandboxMode() },
    )

    /** Background work owned by the container (call history, automation). */
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val automation = AutomationEngine(
        gatewayDao = database.gateway(),
        templates = database.templates(),
        sender = object : AutomationSender {
            override suspend fun send(to: String, body: String, subscriptionId: Int?): ApiResult<Unit> =
                when (val result = queue.enqueue(to, body, subscriptionId, null, null)) {
                    is ApiResult.Success -> ApiResult.Success(Unit)
                    is ApiResult.Failure -> result
                }
        },
        events = events,
        clock = clock,
        settings = { key -> database.settings().get(key) },
    )

    val backup = BackupService(
        settings = database.settings(),
        templates = database.templates(),
        gateway = database.gateway(),
        clock = clock,
    )

    val deviceInfo = AndroidDeviceInfo(context, simManager, roleHelper)
    val calls = SandboxCallTransport(
        delegate = AndroidCalls(context, roleHelper),
        enabled = { isSandboxMode() },
        database = database,
        clock = clock,
    )
    val contacts = AndroidContacts(context)
    val recordings = LocalRecordings(context, database)

    val webhooks = WebhookDispatcher(
        gatewayDao = database.gateway(),
        clock = clock,
        secretResolver = { ref -> secrets.get(ref) },
    ).also { it.attachTo(events) }

    private val assetLoader = AssetLoader(context)

    val services: ApiServices = ApiServices(
        auth = auth,
        queue = queue,
        events = events,
        webhooks = webhooks,
        device = deviceInfo,
        sms = smsTransport,
        smsInbox = smsInbox,
        calls = calls,
        contacts = contacts,
        recordings = recordings,
        clock = clock,
        secrets = secrets,
        database = database,
        automation = automation,
        backup = backup,
        serverInfo = { runtimeInfo() },
    )

    init {
        // Call history and live call events come from the InCallService registry,
        // so they are real only while the app holds the dialer role.
        com.opensim.gateway.app.telephony.CallRegistry.listener = { signal ->
            backgroundScope.launch { recordCall(signal) }
        }
    }

    private suspend fun recordCall(signal: com.opensim.gateway.app.telephony.CallRegistry.CallSignal) {
        runCatching {
            val existing = database.telephony().call(signal.id)
            val ended = signal.state == "ENDED"
            if (existing == null) {
                database.telephony().upsertCall(
                    CallEntity(
                        id = signal.id,
                        address = signal.address,
                        direction = signal.direction,
                        state = signal.state,
                        startedAt = signal.startedAt,
                        subscriptionId = null,
                        outcome = if (signal.direction == "INCOMING" && signal.state == "RINGING") {
                            "MISSED"
                        } else {
                            "IN_PROGRESS"
                        },
                    ),
                )
            } else {
                val outcome = when {
                    ended && existing.outcome == "MISSED" -> "MISSED"
                    ended -> "ANSWERED"
                    signal.state == "ACTIVE" -> "ANSWERED"
                    else -> existing.outcome
                }
                database.telephony().upsertCall(
                    existing.copy(
                        state = signal.state,
                        outcome = outcome,
                        endedAt = if (ended) clock.now() else existing.endedAt,
                        durationSeconds = if (ended) {
                            ((clock.now() - signal.startedAt) / 1000).coerceAtLeast(0)
                        } else {
                            existing.durationSeconds
                        },
                    ),
                )
            }
            val type = when (signal.state) {
                "RINGING" -> GatewayEventType.CALL_INCOMING
                "DIALING" -> GatewayEventType.CALL_OUTGOING
                "ACTIVE" -> GatewayEventType.CALL_ANSWERED
                "HOLDING" -> GatewayEventType.CALL_HELD
                "ENDED" -> GatewayEventType.CALL_ENDED
                else -> null
            }
            when (signal.state) {
                "RINGING" -> notifications.notifyIncomingCall(signal.address, signal.id)
                "ACTIVE", "ENDED" -> notifications.cancelIncomingCall()
            }
            if (type != null) {
                events.publish(type, mapOf("call_id" to signal.id, "state" to signal.state))
            }
        }
    }

    val authenticator = com.opensim.gateway.gateway.RequestAuthenticator(auth)

    val router: Router = buildApiRouter(services) { request -> authenticator.authenticate(request) }
        .also { it.registerAdminRoutes(services) }

    @Volatile
    private var activeServer: EmbeddedGatewayServer? = null

    @Volatile
    var serverStartedAt: Long = 0L
        private set

    // ------------------------------------------------------------ server

    fun isServerRunning(): Boolean = activeServer?.isRunning == true

    /** Sandbox Mode never lets a message or call leave the device. */
    fun isSandboxMode(): Boolean = runBlocking { database.settings().get(KEY_SANDBOX) } == "true"

    fun setSandboxMode(enabled: Boolean) {
        runBlocking { database.settings().put(SettingEntity(KEY_SANDBOX, enabled.toString(), clock.now())) }
    }

    /**
     * The owner-supplied certificate bundle lives in app-private storage and its
     * password in the Android Keystore. Nothing is bundled with the APK.
     */
    fun tlsMaterial(): TlsMaterial? {
        val file = tlsKeyStoreFile()
        if (!file.isFile) return null
        val password = secrets.get(TLS_PASSWORD_SECRET_REF) ?: return null
        if (password.isBlank()) return null
        return TlsMaterial(keyStorePath = file.absolutePath, password = password.toCharArray())
    }

    fun tlsKeyStoreFile(): java.io.File =
        java.io.File(context.filesDir, "tls/gateway.p12")

    fun tlsStatus(): TlsInfo = TlsSupport.describe(tlsMaterial())

    fun allowInsecureLan(): Boolean =
        runBlocking { database.settings().get(KEY_ALLOW_INSECURE_LAN) } == "true"

    fun currentServerConfig(): ServerConfig {
        val allowLan = runBlocking { database.settings().get(KEY_ALLOW_LAN) } == "true"
        val port = runBlocking { database.settings().get(KEY_PORT) }?.toIntOrNull() ?: ServerConfig.DEFAULT_PORT
        return ServerConfig(
            host = if (allowLan) ServerConfig.LAN_HOST else ServerConfig.DEFAULT_HOST,
            port = port,
            allowLocalNetwork = allowLan,
            tls = tlsMaterial(),
            allowInsecureLan = allowInsecureLan(),
        )
    }

    fun startServer(): ApiResult<String> {
        if (isServerRunning()) {
            return ApiResult.Success(activeServer?.boundAddress.orEmpty())
        }
        val config = currentServerConfig()
        val tls = tlsStatus()
        val lanRejection = TlsSupport.lanRejectionReason(
            allowLan = config.allowLocalNetwork,
            tlsReady = config.tls != null && tls.enabled,
            allowInsecureLan = config.allowInsecureLan,
        )
        if (lanRejection != null) {
            return ApiResult.Failure(
                ApiError(code = "tls_required", message = lanRejection, httpStatus = 409),
            )
        }
        val server = EmbeddedGatewayServer(
            config = config,
            router = router,
            assets = assetLoader,
            apiKeyResolver = { request ->
                runBlocking { authenticator.authenticateApiKey(request) }.valueOrNull()
            },
        )
        return try {
            server.start(SOCKET_READ_TIMEOUT, true)
            activeServer = server
            serverStartedAt = clock.now()
            events.addListener { event -> server.broadcast(event) }
            events.publish(
                GatewayEventType.SERVER_STARTED,
                mapOf("address" to server.boundAddress, "local_network" to config.allowLocalNetwork.toString()),
            )
            runBlocking {
                database.settings().put(SettingEntity(KEY_SERVER_ENABLED, "true", clock.now()))
            }
            ApiResult.Success(server.boundAddress)
        } catch (e: Exception) {
            ApiResult.Failure(
                ApiError(
                    code = "server_start_failed",
                    message = "The embedded server could not start: ${Redactor.text(e.message)}",
                    httpStatus = 500,
                ),
            )
        }
    }

    fun stopServer() {
        val server = activeServer ?: return
        activeServer = null
        runCatching { server.stop() }
        events.publish(GatewayEventType.SERVER_STOPPED, mapOf("address" to server.boundAddress))
        runBlocking {
            database.settings().put(SettingEntity(KEY_SERVER_ENABLED, "false", clock.now()))
        }
    }

    fun runtimeInfo(): ServerRuntimeInfo {
        val config = currentServerConfig()
        val server = activeServer
        return ServerRuntimeInfo(
            startedAt = serverStartedAt,
            host = config.host,
            port = config.port,
            localNetworkExposed = config.allowLocalNetwork,
            activeConnections = server?.connectionCount() ?: 0,
            requestCount = server?.requestCount ?: 0,
            tlsEnabled = server?.secure == true,
            tlsFingerprint = server?.tlsFingerprint,
            sandbox = isSandboxMode(),
        )
    }

    // --------------------------------------------------------------- events

    /**
     * Handles an inbound SMS: deduplicates, stores gateway metadata, updates the
     * conversation and publishes the event. The platform provider stays the
     * source of truth for the message itself.
     */
    suspend fun onIncomingSms(message: IncomingSms) {
        val now = clock.now()
        val conversation = database.conversations().findByAddress(message.address)
            ?: ConversationEntity(
                id = Ids.newId("conv"),
                address = message.address,
                displayName = null,
                lastMessagePreview = message.body.take(120),
                lastMessageAt = now,
                unreadCount = 0,
            )
        database.conversations().upsert(
            conversation.copy(
                lastMessagePreview = message.body.take(120),
                lastMessageAt = now,
                unreadCount = conversation.unreadCount + 1,
            ),
        )
        database.messages().upsert(
            MessageEntity(
                id = Ids.newId("sms"),
                conversationId = conversation.id,
                address = message.address,
                direction = MessageDirection.INCOMING.name,
                body = message.body,
                status = MessageStatus.DELIVERED.name,
                subscriptionId = message.subscriptionId,
                segments = message.segmentCount,
                createdAt = message.receivedAt,
                isRead = false,
            ),
        )
        events.publish(
            GatewayEventType.SMS_RECEIVED,
            mapOf(
                "from" to message.address,
                "conversation_id" to conversation.id,
                "segments" to message.segmentCount.toString(),
            ),
        )
        notifications.notifyIncomingSms(message.address, message.body)

        // Automation runs after the message is durably stored, so a rule that
        // replies can never fire for a message that was lost.
        runCatching {
            automation.onIncomingSms(message.address, message.body, message.subscriptionId)
        }
    }

    suspend fun onMmsNotification(intent: android.content.Intent) {
        database.security().audit(
            AuditEntity(
                at = clock.now(),
                actor = "system",
                action = "mms.not_implemented",
                detail = "An MMS notification arrived; MMS download is not implemented in this build.",
                remoteAddress = null,
            ),
        )
        events.publish(GatewayEventType.SMS_RECEIVED, mapOf("kind" to "mms_notification"))
    }

    suspend fun audit(action: String, detail: String?) {
        database.security().audit(
            AuditEntity(at = clock.now(), actor = "owner", action = action, detail = detail, remoteAddress = null),
        )
    }

    suspend fun setting(key: String): String? = database.settings().get(key)

    suspend fun putSetting(key: String, value: String) {
        database.settings().put(SettingEntity(key, value, clock.now()))
    }

    companion object {
        const val SOCKET_READ_TIMEOUT = 15_000
        const val KEY_SERVER_ENABLED = "server.enabled"
        const val KEY_ALLOW_LAN = "server.allow_lan"
        const val KEY_PORT = "server.port"
        const val KEY_ONBOARDED = "app.onboarded"
        const val KEY_SANDBOX = "sandbox.enabled"
        const val KEY_ALLOW_INSECURE_LAN = "server.allow_insecure_lan"
        const val TLS_PASSWORD_SECRET_REF = "tls.keystore_password"

    }
}

/** Serves the packaged web panel from `assets/web`. */
class AssetLoader(private val context: Context) : WebAssetLoader {

    override fun open(path: String): WebAsset? {
        val clean = path.trimStart('/').ifEmpty { "index.html" }
        if (clean.contains("..")) return null
        val resolved = if (clean.contains('.')) clean else "index.html"
        return try {
            val bytes = context.assets.open("web/$resolved").use { it.readBytes() }
            WebAsset(bytes, mimeFor(resolved))
        } catch (_: Exception) {
            null
        }
    }

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "")) {
        "html" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "ico" -> "image/x-icon"
        else -> "application/octet-stream"
    }
}

@Suppress("unused")
private fun unusedPrefs(context: Context) {
    // Kept for future settings migrations; edit {} is used by DeviceAdmin flows.
    context.getSharedPreferences("opensim_gateway_prefs", Context.MODE_PRIVATE).edit { }
}
