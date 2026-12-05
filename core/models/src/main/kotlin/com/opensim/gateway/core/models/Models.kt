package com.opensim.gateway.core.models

/** A SIM slot as reported by the Android SubscriptionManager. */
data class SimInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String?,
    val phoneNumber: String?,
    val isActive: Boolean,
    val isDefaultForSms: Boolean,
    val isDefaultForCalls: Boolean,
) {
    val safeLabel: String
        get() = displayName.ifBlank { carrierName?.takeIf { it.isNotBlank() } ?: "SIM ${slotIndex + 1}" }
}

/** Result of an SmsManager dispatch. */
data class SmsDispatchResult(
    val accepted: Boolean,
    val parts: Int,
    val subscriptionId: Int,
    val platformMessageId: Long?,
    val failureCode: String? = null,
) 

/** A message queued by the gateway, before it reaches SmsManager. */
data class OutgoingSms(
    val id: String,
    val to: String,
    val body: String,
    val subscriptionId: Int?,
    val reference: String? = null,
    val idempotencyKey: String? = null,
    val scheduledAtEpochMillis: Long? = null,
    val createdAtEpochMillis: Long,
)

/** An inbound SMS assembled from one or more platform parts. */
data class IncomingSms(
    val address: String,
    val body: String,
    val receivedAt: Long,
    val subscriptionId: Int?,
    val segmentCount: Int = 1,
)

/** Device capabilities that the gateway may or may not be allowed to use. */
data class DeviceCapabilities(
    val isDefaultSmsApp: Boolean,
    val isDefaultDialer: Boolean,
    val canSendSms: Boolean,
    val canReadSms: Boolean,
    val simCount: Int,
    val canRecordCellularCalls: Boolean,
    val recordingLimitation: String?,
    val sipSupported: Boolean,
    val sipLimitation: String?,
    val gsmToSipBridgeSupported: Boolean,
    val gsmToSipLimitation: String?,
)

/** Events published to WebSocket clients and webhooks. */
enum class GatewayEventType(val wireName: String) {
    SMS_RECEIVED("sms.received"),
    SMS_QUEUED("sms.queued"),
    SMS_SENDING("sms.sending"),
    SMS_SENT("sms.sent"),
    SMS_DELIVERED("sms.delivered"),
    SMS_FAILED("sms.failed"),
    SMS_CANCELLED("sms.cancelled"),
    CALL_INCOMING("call.incoming"),
    CALL_RINGING("call.ringing"),
    CALL_OUTGOING("call.outgoing"),
    CALL_ANSWERED("call.answered"),
    CALL_HELD("call.held"),
    CALL_RESUMED("call.resumed"),
    CALL_ENDED("call.ended"),
    CALL_MISSED("call.missed"),
    RECORDING_AVAILABLE("recording.available"),
    SIM_CHANGED("sim.changed"),
    DEVICE_ONLINE("device.online"),
    DEVICE_OFFLINE("device.offline"),
    DEVICE_BATTERY_LOW("device.battery_low"),
    SERVER_STARTED("server.started"),
    SERVER_STOPPED("server.stopped"),
    AUTOMATION_EXECUTED("automation.executed"),
    AUTOMATION_FAILED("automation.failed"),
    ;

    companion object {
        fun fromWire(value: String?): GatewayEventType? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}
