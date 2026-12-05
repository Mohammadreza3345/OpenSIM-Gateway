package com.opensim.gateway.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.opensim.gateway.app.ui.InCallActivity
import com.opensim.gateway.app.ui.MainActivity
import com.opensim.gateway.gateway.GatewayEvent

/**
 * Notification channels and builder.
 *
 * Message bodies are never placed in the public notification text: only a
 * masked sender. Quick-reply and full call actions are intentionally absent
 * until the default-SMS / InCallService work lands, and this is documented in
 * CAPABILITIES.md rather than faked.
 */
class Notifications(private val context: Context) {

    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createChannels()
    }

    private fun createChannels() {
        val channels = listOf(
            NotificationChannel(CHANNEL_SERVICE, context.getString(R.string.channel_gateway), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CHANNEL_MESSAGES, context.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_FAILURES, context.getString(R.string.channel_failures), NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(CHANNEL_CALLS, context.getString(R.string.channel_calls), NotificationManager.IMPORTANCE_HIGH),
        )
        channels.forEach { manager.createNotificationChannel(it) }
    }

    fun serviceNotification(address: String): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(context.getString(R.string.notification_service_title))
            .setContentText(context.getString(R.string.notification_service_text, address))
            .setOngoing(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun notifyIncomingSms(from: String, body: String) {
        val masked = maskAddress(from)
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(android.R.drawable.sym_action_email)
            .setContentTitle(masked)
            .setContentText(context.getString(R.string.messages_new))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(NOTIFICATION_MESSAGE, notification)
        @Suppress("UNUSED_EXPRESSION") body
    }

    /**
     * Incoming call. Only Android's Telecom stack can make us ring, and only
     * while we hold the dialer role; the full-screen intent opens
     * [InCallActivity] with real answer/decline controls.
     */
    fun notifyIncomingCall(address: String, callId: String) {
        val intent = Intent(context, InCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CALL_ID, callId)
        }
        val pending = PendingIntent.getActivity(
            context,
            2,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(context.getString(R.string.notification_incoming_call, maskAddress(address)))
            .setContentText(context.getString(R.string.notification_incoming_call_text))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(pending, true)
            .setContentIntent(pending)
            .build()
        manager.notify(NOTIFICATION_CALL, notification)
    }

    fun cancelIncomingCall() = manager.cancel(NOTIFICATION_CALL)

    fun notifyGatewayEvent(event: GatewayEvent) {
        val channel = if (event.type.wireName == "sms.failed") CHANNEL_FAILURES else CHANNEL_MESSAGES
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(event.type.wireName)
            .setContentText(event.payload["code"] ?: event.payload["message_id"] ?: "")
            .setAutoCancel(true)
            .build()
        manager.notify(event.id.hashCode(), notification)
    }

    fun cancelService() = manager.cancel(NOTIFICATION_SERVICE_ID)

    private fun maskAddress(address: String): String =
        if (address.length <= 4) "***" else address.take(3) + "***" + address.takeLast(2)

    companion object {
        const val CHANNEL_SERVICE = "gateway_service"
        const val CHANNEL_MESSAGES = "gateway_messages"
        const val CHANNEL_FAILURES = "gateway_failures"
        const val CHANNEL_CALLS = "gateway_calls"
        const val NOTIFICATION_SERVICE_ID = 1001
        const val NOTIFICATION_MESSAGE = 1002
        const val NOTIFICATION_CALL = 1003
        const val EXTRA_CALL_ID = "com.opensim.gateway.extra.CALL_ID"
    }
}

