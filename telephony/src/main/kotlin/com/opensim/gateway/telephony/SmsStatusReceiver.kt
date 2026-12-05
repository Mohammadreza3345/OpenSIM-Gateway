package com.opensim.gateway.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.opensim.gateway.core.common.Redactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Receives the platform sent/delivered callbacks.
 *
 * The result codes are translated into explicit message states. A radio error
 * is reported as a definite failure; an unknown result is treated as an
 * ambiguous outcome because re-sending could duplicate an SMS.
 */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SmsStatusHost ?: return
        val action = intent.action ?: return
        val resultCode = resultCode
        val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: return
        val parts = intent.getIntExtra(EXTRA_PART_COUNT, 1)
        if (resultCode != android.app.Activity.RESULT_OK) {
            val reason = when (resultCode) {
                SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "generic_failure"
                SmsManager.RESULT_ERROR_NO_SERVICE -> "no_service"
                SmsManager.RESULT_ERROR_NULL_PDU -> "null_pdu"
                SmsManager.RESULT_ERROR_RADIO_OFF -> "radio_off"
                else -> "unknown_result_$resultCode"
            }
            app.onSmsCallback(messageId, action, success = false, reason = Redactor.text(reason), parts = parts)
            return
        }
        app.onSmsCallback(messageId, action, success = true, reason = null, parts = parts)
    }

    companion object {
        const val ACTION_SMS_SENT = "com.opensim.gateway.SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.opensim.gateway.SMS_DELIVERED"
        const val EXTRA_MESSAGE_ID = "com.opensim.gateway.extra.MESSAGE_ID"
        const val EXTRA_PART_COUNT = "com.opensim.gateway.extra.PART_COUNT"
    }
}

/**
 * Implemented by the application layer. Keeping the receiver thin means the
 * callback handling (state machine + persistence) is unit testable.
 */
interface SmsStatusHost {
    fun onSmsCallback(messageId: String, action: String, success: Boolean, reason: String?, parts: Int)
}
