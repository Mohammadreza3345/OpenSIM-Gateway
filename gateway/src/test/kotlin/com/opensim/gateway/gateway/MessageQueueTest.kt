package com.opensim.gateway.gateway

import com.opensim.gateway.core.models.MessageStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Queue behaviour against the real state machine with in-memory DAOs.
 *
 * These are the rules from `PROJECT_SPEC.md` §5 — which are exactly the rules
 * that must never regress, because getting them wrong sends a duplicate SMS to a
 * real person.
 */
class MessageQueueTest {

    private class Fixture {
        val clock = FakeClock()
        val messages = InMemoryMessageDao()
        val conversations = InMemoryConversationDao()
        val jobs = InMemoryOutgoingJobDao()
        val scheduled = InMemoryScheduledDao()
        val settings = InMemorySettingsDao()
        val events = RecordingEventPublisher()
        var transport = FakeSmsTransport()
        val queue = MessageQueueService(
            messages = messages,
            conversations = conversations,
            jobs = jobs,
            scheduled = scheduled,
            settings = settings,
            transport = transport,
            events = events,
            clock = clock,
        )
    }

    @Test
    fun enqueueStoresQueuedMessageAndJobWithoutClaimingDelivery() = runBlocking {
        val f = Fixture()
        val result = f.queue.enqueue("+15551234567", "hello", null, "ref-1", null)
        val accepted = (result as com.opensim.gateway.core.common.ApiResult.Success).value

        assertEquals(MessageStatus.QUEUED, accepted.status)
        val stored = f.messages.findById(accepted.messageId)
        assertNotNull(stored)
        assertEquals("QUEUED", stored!!.status)
        assertNull("a queued message must not have a sent timestamp", stored.sentAt)
        assertEquals(1, f.queue.queueDepth())
    }

    @Test
    fun idempotencyKeyReturnsTheOriginalMessage() = runBlocking {
        val f = Fixture()
        val first = f.queue.enqueue("+15551234567", "hello", null, null, "key-1")
        val second = f.queue.enqueue("+15551234567", "hello again", null, null, "key-1")

        val firstId = (first as com.opensim.gateway.core.common.ApiResult.Success).value.messageId
        val secondId = (second as com.opensim.gateway.core.common.ApiResult.Success).value.messageId
        assertEquals(firstId, secondId)
        assertEquals("only one message must exist", 1, f.messages.countAll())
        assertEquals(1, f.queue.queueDepth())
    }

    @Test
    fun optOutListBlocksSending() = runBlocking {
        val f = Fixture()
        f.settings.put(com.opensim.gateway.core.database.SettingEntity("sms.optout", "+15551234567", 0))
        val result = f.queue.enqueue("+15551234567", "hello", null, null, null)
        val failure = (result as com.opensim.gateway.core.common.ApiResult.Failure).error
        assertEquals("recipient_opted_out", failure.code)
        assertEquals(0, f.messages.countAll())
    }

    @Test
    fun invalidRecipientIsRejected() = runBlocking {
        val f = Fixture()
        val result = f.queue.enqueue("not a number", "hello", null, null, null)
        assertEquals(
            "validation_error",
            (result as com.opensim.gateway.core.common.ApiResult.Failure).error.code,
        )
    }

    @Test
    fun acceptedDispatchLeavesTheMessageInSending() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.queue.processDue()

        assertEquals("SENDING", f.messages.findById(accepted.messageId)!!.status)
        assertTrue(f.events.types().contains(com.opensim.gateway.core.models.GatewayEventType.SMS_SENDING))
    }

    @Test
    fun ambiguousDispatchIsNeverRetriedAutomatically() = runBlocking {
        val f = Fixture()
        f.transport = FakeSmsTransport(accepted = false, failureCode = "ambiguous_dispatch:IOException")
        val queue = MessageQueueService(
            messages = f.messages,
            conversations = f.conversations,
            jobs = f.jobs,
            scheduled = f.scheduled,
            settings = f.settings,
            transport = f.transport,
            events = f.events,
            clock = f.clock,
        )
        val accepted = (queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        queue.processDue()

        assertEquals("SEND_OUTCOME_UNKNOWN", f.messages.findById(accepted.messageId)!!.status)
        assertEquals("the job must not be queued again", 0, queue.queueDepth())
        f.clock.current += 3_600_000
        assertEquals("no automatic retry", 0, queue.processDue())
    }

    @Test
    fun definitiveFailureRetriesWithBackoffThenFails() = runBlocking {
        val f = Fixture()
        f.transport = FakeSmsTransport(accepted = false, failureCode = "generic_failure")
        val queue = MessageQueueService(
            messages = f.messages,
            conversations = f.conversations,
            jobs = f.jobs,
            scheduled = f.scheduled,
            settings = f.settings,
            transport = f.transport,
            events = f.events,
            clock = f.clock,
        )
        queue.enqueue("+15551234567", "hello", null, null, null)
        queue.processDue()

        assertEquals("a retryable failure goes back to QUEUED", 1, queue.queueDepth())
        repeat(MessageQueueService.MAX_ATTEMPTS + 1) {
            f.clock.current += 4_000_000
            queue.processDue()
        }
        assertEquals(0, queue.queueDepth())
        val failed = f.messages.byStatus("FAILED", 10, 0)
        assertEquals(1, failed.size)
    }

    @Test
    fun staleSendingBecomesDeliveryUnknownNotDelivered() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.queue.processDue()
        f.clock.current += 20 * 60_000
        val swept = f.queue.sweepStaleSending()

        assertEquals(1, swept)
        assertEquals("DELIVERY_UNKNOWN", f.messages.findById(accepted.messageId)!!.status)
        assertNull(f.messages.findById(accepted.messageId)!!.deliveredAt)
    }

    @Test
    fun platformCallbackSetsSentThenDelivered() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.queue.processDue()
        f.queue.onPlatformSent(accepted.messageId, success = true, reason = null)
        assertEquals("SENT", f.messages.findById(accepted.messageId)!!.status)

        f.queue.onPlatformDelivered(accepted.messageId)
        val delivered = f.messages.findById(accepted.messageId)!!
        assertEquals("DELIVERED", delivered.status)
        assertNotNull(delivered.deliveredAt)
    }

    @Test
    fun unknownPlatformResultIsNotTreatedAsSuccess() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.queue.processDue()
        f.queue.onPlatformSent(accepted.messageId, success = false, reason = "unknown_result_42")

        assertEquals("SEND_OUTCOME_UNKNOWN", f.messages.findById(accepted.messageId)!!.status)
    }

    @Test
    fun cancelAndRetryRespectTheStateMachine() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value

        assertTrue(f.queue.cancel(accepted.messageId).isSuccess)
        assertEquals("CANCELLED", f.messages.findById(accepted.messageId)!!.status)
        assertTrue("a cancelled message may be retried", f.queue.retry(accepted.messageId).isSuccess)
        assertEquals("QUEUED", f.messages.findById(accepted.messageId)!!.status)
    }

    @Test
    fun sendOutcomeUnknownCannotBeRetried() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue("+15551234567", "hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.messages.updateStatus(accepted.messageId, "SEND_OUTCOME_UNKNOWN")
        val job = f.jobs.findByMessageId(accepted.messageId)!!
        f.jobs.updateState(job.id, "SEND_OUTCOME_UNKNOWN", 1, 0, 0, null, true)

        val result = f.queue.retry(accepted.messageId)
        assertEquals(
            "conflict",
            (result as com.opensim.gateway.core.common.ApiResult.Failure).error.code,
        )
    }

    @Test
    fun scheduledMessageIsReleasedOnlyWhenDue() = runBlocking {
        val f = Fixture()
        val accepted = (f.queue.enqueue(
            "+15551234567",
            "later",
            null,
            null,
            null,
            scheduledAt = f.clock.current + 60_000,
        ) as com.opensim.gateway.core.common.ApiResult.Success).value
        assertEquals("SCHEDULED", f.messages.findById(accepted.messageId)!!.status)

        f.queue.processDue()
        assertEquals("not due yet", 0, f.queue.queueDepth())

        f.clock.current += 120_000
        f.queue.processDue()
        assertEquals("released when due", 1, f.queue.queueDepth())
    }

    @Test
    fun hourlyLimitBlocksFurtherSends() = runBlocking {
        val f = Fixture()
        f.settings.put(com.opensim.gateway.core.database.SettingEntity("limits.hourly", "1", 0))
        val first = (f.queue.enqueue("+15550000001", "one", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        f.messages.updateStatus(first.messageId, "SENT")

        val second = f.queue.enqueue("+15550000002", "two", null, null, null)
        assertEquals(
            "hourly_limit_reached",
            (second as com.opensim.gateway.core.common.ApiResult.Failure).error.code,
        )
    }

    @Test
    fun pausedQueueProcessesNothing() = runBlocking {
        val f = Fixture()
        f.queue.enqueue("+15551234567", "hello", null, null, null)
        f.queue.pauseQueue()
        assertEquals(0, f.queue.processDue())
        assertEquals(1, f.queue.queueDepth())
        f.queue.resumeQueue()
        assertEquals(1, f.queue.processDue())
    }

    @Test
    fun sandboxModeRecordsSyntheticMessagesAndNeverSends() = runBlocking {
        val f = Fixture()
        val queue = MessageQueueService(
            messages = f.messages,
            conversations = f.conversations,
            jobs = f.jobs,
            scheduled = f.scheduled,
            settings = f.settings,
            transport = f.transport,
            events = f.events,
            clock = f.clock,
            sandboxEnabled = { true },
        )
        val accepted = (queue.enqueue("+15551234567", "sandbox hello", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value

        assertTrue("the API must say this response is synthetic", accepted.sandbox)
        assertEquals(MessageStatus.SANDBOXED, accepted.status)
        assertEquals("SANDBOXED", f.messages.findById(accepted.messageId)!!.status)
        assertEquals("a sandbox message must never enter the send queue", 0, queue.queueDepth())
        assertEquals("nothing may be handed to the radio", 0, f.transport.dispatched.size)
        assertEquals(0, queue.processDue())

        val retry = queue.retry(accepted.messageId)
        assertEquals(
            "conflict",
            (retry as com.opensim.gateway.core.common.ApiResult.Failure).error.code,
        )
    }

    @Test
    fun sandboxModeWorksWithoutSmsPermissionOrLimits() = runBlocking {
        val f = Fixture()
        f.settings.put(com.opensim.gateway.core.database.SettingEntity("limits.hourly", "1", 0))
        val queue = MessageQueueService(
            messages = f.messages,
            conversations = f.conversations,
            jobs = f.jobs,
            scheduled = f.scheduled,
            settings = f.settings,
            transport = object : SmsTransport {
                override fun canSend(): Boolean = false
                override fun canRead(): Boolean = false
                override fun estimateSegments(body: String): Int = 1
                override fun dispatch(
                    to: String,
                    body: String,
                    subscriptionId: Int?,
                    messageId: String,
                ): com.opensim.gateway.core.models.SmsDispatchResult =
                    com.opensim.gateway.core.models.SmsDispatchResult(
                        accepted = false,
                        parts = 1,
                        subscriptionId = subscriptionId ?: -1,
                        platformMessageId = null,
                        failureCode = "permission_denied",
                    )
            },
            events = f.events,
            clock = f.clock,
            sandboxEnabled = { true },
        )
        val accepted = (queue.enqueue("+15550000009", "one", null, null, null)
            as com.opensim.gateway.core.common.ApiResult.Success).value
        assertEquals(MessageStatus.SANDBOXED, accepted.status)
    }
}
