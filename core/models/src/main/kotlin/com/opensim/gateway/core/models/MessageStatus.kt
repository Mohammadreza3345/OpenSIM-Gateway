package com.opensim.gateway.core.models

/**
 * Lifecycle of an outgoing message.
 *
 * The distinction between "Android accepted the request", "the platform
 * reported sent" and "the carrier reported delivery" is deliberate: the gateway
 * must never present an accepted queue entry as delivered.
 */
enum class MessageStatus {
    /** Stored locally, waiting for the sender. */
    QUEUED,

    /** Waiting for its scheduled time. */
    SCHEDULED,

    /** Handed to SmsManager, waiting for the sent/delivered callbacks. */
    SENDING,

    /** SmsManager reported that the network accepted the message. */
    SENT,

    /** A delivery report was received. */
    DELIVERED,

    /** A definite failure with a known error code; retry may be safe. */
    FAILED,

    /** Cancelled before being handed to the platform. */
    CANCELLED,

    /** Accepted by the platform but no delivery report arrived. */
    DELIVERY_UNKNOWN,

    /**
     * We do not know whether the radio actually transmitted the message
     * (process death, reboot mid-send, ambiguous platform error).
     * Automatic retry is forbidden for this state: it can duplicate an SMS.
     */
    SEND_OUTCOME_UNKNOWN,

    /**
     * Recorded in Sandbox Mode. Nothing was handed to the radio: this row exists
     * so developers can exercise the API, panel, webhooks and automations
     * without sending a real message. It is never rewritten to SENT/DELIVERED.
     */
    SANDBOXED,
    ;

    val isTerminal: Boolean
        get() = this == DELIVERED || this == FAILED || this == CANCELLED || this == SANDBOXED

    /** True when this row is synthetic test data, not a real transmission. */
    val isSandbox: Boolean
        get() = this == SANDBOXED

    /** Only these states may be re-sent automatically. */
    val isRetryable: Boolean
        get() = this == FAILED

    companion object {
        fun fromStorage(value: String?): MessageStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: QUEUED
    }
}

enum class MessageDirection { INCOMING, OUTGOING }

enum class CallDirection { INCOMING, OUTGOING, UNKNOWN }

enum class CallOutcome { ANSWERED, MISSED, REJECTED, CANCELLED, FAILED, UNKNOWN }

enum class Transport(val label: String) {
    CELLULAR("Cellular"),
    SIP("SIP / VoIP"),
}
