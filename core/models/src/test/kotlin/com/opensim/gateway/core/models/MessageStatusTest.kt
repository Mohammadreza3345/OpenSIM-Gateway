package com.opensim.gateway.core.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageStatusTest {

    @Test
    fun terminalStatesAreDeliveredFailedAndCancelled() {
        assertTrue(MessageStatus.DELIVERED.isTerminal)
        assertTrue(MessageStatus.FAILED.isTerminal)
        assertTrue(MessageStatus.CANCELLED.isTerminal)

        assertFalse(MessageStatus.QUEUED.isTerminal)
        assertFalse(MessageStatus.SCHEDULED.isTerminal)
        assertFalse(MessageStatus.SENDING.isTerminal)
        assertFalse(MessageStatus.SENT.isTerminal)
        assertFalse(MessageStatus.DELIVERY_UNKNOWN.isTerminal)
        assertFalse(MessageStatus.SEND_OUTCOME_UNKNOWN.isTerminal)
    }

    @Test
    fun onlyFailedIsRetryable() {
        assertTrue(MessageStatus.FAILED.isRetryable)

        // An SMS must never be re-sent from any other state.
        MessageStatus.entries.filter { it != MessageStatus.FAILED }.forEach {
            assertFalse("$it must not be retryable", it.isRetryable)
        }
    }

    @Test
    fun ambiguousSendOutcomeIsNeverAutoRetried() {
        val unknown = MessageStatus.SEND_OUTCOME_UNKNOWN
        assertFalse(unknown.isRetryable)
        assertFalse(unknown.isTerminal)
    }

    @Test
    fun sentIsNotDelivery() {
        // "Sent" only means the platform accepted the message; it says nothing
        // about the recipient, so it must not be terminal.
        assertFalse(MessageStatus.SENT.isTerminal)
        assertFalse(MessageStatus.SENT.isRetryable)
    }

    @Test
    fun fromStorageIsCaseInsensitiveAndDefaultsToQueued() {
        assertEquals(MessageStatus.DELIVERED, MessageStatus.fromStorage("delivered"))
        assertEquals(MessageStatus.SEND_OUTCOME_UNKNOWN, MessageStatus.fromStorage("Send_Outcome_Unknown"))
        assertEquals(MessageStatus.QUEUED, MessageStatus.fromStorage(null))
        assertEquals(MessageStatus.QUEUED, MessageStatus.fromStorage("nonsense"))
    }
}
