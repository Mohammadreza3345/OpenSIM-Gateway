package com.opensim.gateway.app

import android.app.Application
import com.opensim.gateway.core.models.IncomingSms
import com.opensim.gateway.telephony.IncomingSmsHost
import com.opensim.gateway.telephony.MmsReceivedHost
import com.opensim.gateway.telephony.SmsStatusHost
import com.opensim.gateway.telephony.SmsStatusReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process entry point. The receivers stay dumb: they hand the event to the
 * container, which owns the state machine and persistence.
 */
class OpenSimApplication : Application(), SmsStatusHost, IncomingSmsHost, MmsReceivedHost {

    lateinit var container: AppContainer
        private set

    private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.events.addListener { event ->
            if (event.type.wireName == "sms.received" || event.type.wireName == "sms.failed") {
                container.notifications.notifyGatewayEvent(event)
            }
        }
    }

    override fun onSmsCallback(messageId: String, action: String, success: Boolean, reason: String?, parts: Int) {
        receiverScope.launch {
            if (action == SmsStatusReceiver.ACTION_SMS_DELIVERED) {
                container.queue.onPlatformDelivered(messageId)
            } else {
                container.queue.onPlatformSent(messageId, success, reason)
            }
        }
    }

    override fun onIncomingSms(message: IncomingSms) {
        receiverScope.launch {
            container.onIncomingSms(message)
        }
    }

    override fun onMmsReceived(intent: android.content.Intent) {
        receiverScope.launch {
            container.onMmsNotification(intent)
        }
    }
}
