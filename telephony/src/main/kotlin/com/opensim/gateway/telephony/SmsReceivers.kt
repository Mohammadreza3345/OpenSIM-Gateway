package com.opensim.gateway.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import com.opensim.gateway.core.models.IncomingSms

/**
 * Default-SMS-app delivery receiver.
 *
 * Android only delivers `SMS_DELIVER_ACTION` to the user-selected default SMS
 * application. When OpenSIM Gateway does not hold that role this receiver is
 * simply never invoked; the API reports the capability as unsupported instead
 * of pretending to receive messages.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val host = context.applicationContext as? IncomingSmsHost ?: return
        val messages: List<SmsMessage> = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        if (messages.isEmpty()) return

        val sender = messages.first().originatingAddress.orEmpty()
        if (sender.isBlank()) return

        // getMessagesFromIntent already returns multipart parts in order.
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val timestamp = messages.first().timestampMillis
        val subscriptionId = intent.getIntExtra("subscription", SubscriptionCompat.INVALID)
        val incoming = IncomingSms(
            address = sender,
            body = body,
            receivedAt = timestamp.takeIf { it > 0 } ?: System.currentTimeMillis(),
            subscriptionId = subscriptionId.takeIf { it >= 0 },
            segmentCount = messages.size,
        )
        host.onIncomingSms(incoming)
    }
}

interface IncomingSmsHost {
    fun onIncomingSms(message: IncomingSms)
}

/** WMMS download notification for a received multimedia message. */
class MmsReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val host = context.applicationContext as? MmsReceivedHost ?: return
        host.onMmsReceived(intent)
    }
}

interface MmsReceivedHost {
    fun onMmsReceived(intent: Intent)
}
