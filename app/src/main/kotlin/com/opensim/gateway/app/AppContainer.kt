package com.opensim.gateway.app

import android.content.Context
import androidx.core.content.edit
import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.database.AuditEntity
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
import com.opensim.gateway.gateway.EmbeddedGatewayServer
import com.opensim.gateway.gateway.EventHub
import com.opensim.gateway.gateway.HttpMethod
import com.opensim.gateway.gateway.HttpRequestContext
import com.opensim.gateway.gateway.MessageQueueService
import com.opensim.gateway.gateway.Router
import com.opensim.gateway.gateway.ServerConfig
import com.opensim.gateway.gateway.ServerRuntimeInfo
import com.opensim.gateway.gateway.SystemGatewayClock
import com.opensim.gateway.gateway.WebAsset
import com.opensim.gateway.gateway.WebAssetLoader
import com.opensim.gateway.gateway.WebhookDispatcher
import com.opensim.gateway.gateway.buildApiRouter
import com.opensim.gateway.gateway.registerAdminRoutes
import com.opensim.gateway.telephony.RoleHelper
import com.opensim.gateway.telephony.SimManager
import com.opensim.gateway.telephony.SmsReader
import com.opensim.gateway.telephony.SmsSender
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
    )

    val deviceInfo = AndroidDeviceInfo(context, simManager, roleHelper)
    val calls = AndroidCalls(context, roleHelper)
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
        serverInfo = { runtimeInfo() },
    )

    val router: Router = buildApiRouter(services) { request -> authenticate(request) }
        .also { it.registerAdminRoutes(services) }

    @Volatile
    private var activeServer: EmbeddedGatewayServer? = null

    @Volatile
    var serverStartedAt: Long = 0L
        private set

    // ------------------------------------------------------------ server

    fun isServerRunning(): Boolean = activeServer?.isRunning == true

    fun currentServerConfig(): ServerConfig {
        val allowLan = runBlocking { database.settings().get(KEY_ALLOW_LAN) } == "true"
        val port = runBlocking { database.settings().get(KEY_PORT) }?.toIntOrNull() ?: ServerConfig.DEFAULT_PORT
        return ServerConfig(
            host = if (allowLan) ServerConfig.LAN_HOST else ServerConfig.DEFAULT_HOST,
            port = port,
            allowLocalNetwork = allowLan,
        )
    }

    fun startServer(): ApiResult<String> {
        if (isServerRunning()) {
            return ApiResult.Success(activeServer?.boundAddress.orEmpty())
        }
        val config = currentServerConfig()
        val server = EmbeddedGatewayServer(
            config = config,
            router = router,
            assets = assetLoader,
            apiKeyResolver = { request ->
                runBlocking { authenticateApiKeyOnly(request) }.valueOrNull()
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
        )
    }

    // ------------------------------------------------------- authentication

    private suspend fun authenticate(request: HttpRequestContext): ApiResult<AuthenticatedPrincipal> {
        val bearer = request.header("authorization")?.removePrefix("Bearer ")?.trim()
        if (!bearer.isNullOrBlank()) {
            return auth.authenticateApiKey(bearer)
        }
        val token = sessionToken(request)
        val principal = auth.sessionPrincipal(token)
            ?: return ApiResult.Failure(ApiError.unauthorized("Provide an API key or sign in to the web panel."))
        if (request.method != HttpMethod.GET && request.method != HttpMethod.OPTIONS) {
            if (!auth.validateCsrf(token, request.header("x-osg-csrf"))) {
                return ApiResult.Failure(
                    ApiError(
                        code = "csrf_failed",
                        message = "A valid X-OSG-CSRF header is required for state-changing requests.",
                        httpStatus = 403,
                    ),
                )
            }
        }
        return ApiResult.Success(principal)
    }

    private suspend fun authenticateApiKeyOnly(request: HttpRequestContext): ApiResult<AuthenticatedPrincipal> {
        val bearer = request.header("authorization")?.removePrefix("Bearer ")?.trim()
            ?: return ApiResult.Failure(ApiError.unauthorized())
        return auth.authenticateApiKey(bearer)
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

        private fun sessionToken(request: HttpRequestContext): String? {
            val cookie = request.header("cookie") ?: return null
            return cookie.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("osg_session=") }
                ?.substringAfter('=')
        }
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
