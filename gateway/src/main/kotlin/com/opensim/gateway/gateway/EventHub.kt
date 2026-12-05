package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.EventEntity
import com.opensim.gateway.core.database.GatewayDao
import com.opensim.gateway.core.models.GatewayEventType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.CopyOnWriteArrayList

/** A delivered gateway event. */
data class GatewayEvent(
    val id: String,
    val type: GatewayEventType,
    val createdAt: Long,
    val payload: Map<String, String>,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("type", type.wireName)
        put("created_at", createdAt)
        putJsonObject("data") {
            payload.forEach { (key, value) -> put(key, value) }
        }
    }
}

/**
 * Publishes gateway events to three sinks: in-process listeners (WebSocket
 * clients and the UI), the durable events table (so a reconnecting client can
 * replay what it missed) and the webhook dispatcher.
 */
class EventHub(
    private val gatewayDao: GatewayDao,
    private val clock: GatewayClock,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : EventPublisher {

    private val listeners = CopyOnWriteArrayList<(GatewayEvent) -> Unit>()
    private val webhookSinks = CopyOnWriteArrayList<(GatewayEvent) -> Unit>()

    fun addListener(listener: (GatewayEvent) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (GatewayEvent) -> Unit) {
        listeners -= listener
    }

    fun addWebhookSink(sink: (GatewayEvent) -> Unit) {
        webhookSinks += sink
    }

    override fun publish(type: GatewayEventType, payload: Map<String, String>) {
        val event = GatewayEvent(
            id = Ids.newId("evt"),
            type = type,
            createdAt = clock.now(),
            payload = payload,
        )
        listeners.forEach { runCatching { it(event) } }
        webhookSinks.forEach { runCatching { it(event) } }
        scope.launch {
            runCatching {
                gatewayDao.insertEvent(
                    EventEntity(
                        eventId = event.id,
                        type = event.type.wireName,
                        payloadJson = event.toJson().toString(),
                        createdAt = event.createdAt,
                    ),
                )
            }
        }
    }

    suspend fun recent(limit: Int = 100): List<EventEntity> = gatewayDao.recentEvents(limit)

    suspend fun pruneOlderThan(days: Int = 7) {
        gatewayDao.pruneEvents(clock.now() - days * 86_400_000L)
    }
}
