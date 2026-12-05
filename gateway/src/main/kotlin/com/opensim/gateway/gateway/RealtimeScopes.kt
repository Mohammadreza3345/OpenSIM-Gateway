package com.opensim.gateway.gateway

import com.opensim.gateway.core.models.GatewayEventType
import com.opensim.gateway.core.security.Scope

/**
 * Which scope a realtime event requires.
 *
 * A WebSocket handshake is authenticated once, but the stream still carries
 * data from different domains: a client holding only `sms:read` must not
 * receive call events, recordings, or automation details. The server filters
 * every broadcast through this mapping.
 */
fun requiredScopeFor(type: GatewayEventType): Scope = when (type) {
    GatewayEventType.SMS_RECEIVED,
    GatewayEventType.SMS_QUEUED,
    GatewayEventType.SMS_SENDING,
    GatewayEventType.SMS_SENT,
    GatewayEventType.SMS_DELIVERED,
    GatewayEventType.SMS_FAILED,
    GatewayEventType.SMS_CANCELLED,
    -> Scope.SMS_READ

    GatewayEventType.CALL_INCOMING,
    GatewayEventType.CALL_RINGING,
    GatewayEventType.CALL_OUTGOING,
    GatewayEventType.CALL_ANSWERED,
    GatewayEventType.CALL_HELD,
    GatewayEventType.CALL_RESUMED,
    GatewayEventType.CALL_ENDED,
    GatewayEventType.CALL_MISSED,
    -> Scope.CALLS_READ

    GatewayEventType.RECORDING_AVAILABLE -> Scope.RECORDINGS_READ

    GatewayEventType.AUTOMATION_EXECUTED,
    GatewayEventType.AUTOMATION_FAILED,
    -> Scope.AUTOMATIONS_MANAGE

    GatewayEventType.SIM_CHANGED,
    GatewayEventType.DEVICE_ONLINE,
    GatewayEventType.DEVICE_OFFLINE,
    GatewayEventType.DEVICE_BATTERY_LOW,
    GatewayEventType.SERVER_STARTED,
    GatewayEventType.SERVER_STOPPED,
    -> Scope.DEVICE_READ
}
