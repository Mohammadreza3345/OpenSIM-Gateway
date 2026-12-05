package com.opensim.gateway.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.app.PendingIntent
import android.content.Intent
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiException
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.models.SmsDispatchResult

/**
 * Thin, honest wrapper over [SmsManager].
 *
 * This class only reports what Android accepted. It never reports "delivered":
 * delivery is decided later by the carrier report handled in
 * [SmsStatusReceiver].
 */
class SmsSender(
    private val context: Context,
    private val simManager: SimManager,
) {

    fun canSend(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun estimateSegments(body: String): Int {
        val manager = SmsManager.getDefault()
        val parts = try {
            manager.divideMessage(body)
        } catch (_: Throwable) {
            null
        }
        return parts?.size?.coerceAtLeast(1) ?: 1
    }

    /**
     * Hands the message to the platform.
     *
     * @return dispatch result with `accepted = false` and a failure code when the
     *         platform refused the request (no permission, missing SIM, radio
     *         error). Queued messages must not be marked as sent afterwards.
     */
    fun dispatch(to: String, body: String, subscriptionId: Int?, messageId: String): SmsDispatchResult {
        if (!canSend()) {
            return failure("permission_denied", subscriptionId)
        }
        val resolved = simManager.resolveSubscription(subscriptionId)
        if (subscriptionId != null && resolved == null) {
            return failure("sim_unavailable", subscriptionId)
        }
        val manager = simManager.smsManager(resolved)
        val parts = try {
            manager.divideMessage(body)
        } catch (e: Exception) {
            return failure("invalid_message:${Redactor.text(e.message)}", resolved)
        }
        val sentIntent = PendingIntent.getBroadcast(
            context,
            SENT_REQUEST_BASE + (to.hashCode() and 0xFFFF),
            Intent(SmsStatusReceiver.ACTION_SMS_SENT)
                .setPackage(context.packageName)
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val deliveredIntent = PendingIntent.getBroadcast(
            context,
            DELIVERED_REQUEST_BASE + (to.hashCode() and 0xFFFF),
            Intent(SmsStatusReceiver.ACTION_SMS_DELIVERED)
                .setPackage(context.packageName)
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return try {
            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                val deliveredIntents = ArrayList<PendingIntent>(parts.size)
                repeat(parts.size) {
                    sentIntents.add(sentIntent)
                    deliveredIntents.add(deliveredIntent)
                }
                manager.sendMultipartTextMessage(to, null, parts, sentIntents, deliveredIntents)
            } else {
                manager.sendTextMessage(to, null, body, sentIntent, deliveredIntent)
            }
            SmsDispatchResult(
                accepted = true,
                parts = parts.size,
                subscriptionId = resolved ?: SubscriptionCompat.INVALID,
                platformMessageId = null,
            )
        } catch (e: SecurityException) {
            failure("permission_denied", resolved)
        } catch (e: IllegalArgumentException) {
            failure("invalid_recipient", resolved)
        } catch (e: Exception) {
            // The radio may or may not have transmitted: caller must treat this
            // as an ambiguous outcome, not as a retryable failure.
            failure("ambiguous_dispatch:${e.javaClass.simpleName}", resolved)
        }
    }

    private fun failure(code: String, subscriptionId: Int?) = SmsDispatchResult(
        accepted = false,
        parts = 0,
        subscriptionId = subscriptionId ?: SubscriptionCompat.INVALID,
        platformMessageId = null,
        failureCode = code,
    )

    companion object {
        private const val SENT_REQUEST_BASE = 1000
        private const val DELIVERED_REQUEST_BASE = 2000

        fun errorForCode(code: String): ApiError = when {
            code.startsWith("permission_denied") -> ApiError.unauthorized(
                "The SEND_SMS permission is not granted to OpenSIM Gateway.",
            ).copy(code = "permission_denied", httpStatus = 403)
            code.startsWith("sim_unavailable") -> ApiError(
                code = "sim_unavailable",
                message = "The requested SIM is not active on this device.",
                httpStatus = 409,
            )
            code.startsWith("invalid_recipient") -> ApiError.validation(
                "The destination number is not a valid SMS recipient.",
                field = "to",
            )
            else -> ApiError(code = code, message = "The device rejected the SMS dispatch.", httpStatus = 502)
        }
    }
}

/** Subscription id constant holder to avoid importing phone internals in tests. */
object SubscriptionCompat {
    const val INVALID = -1
}

fun apiErrorToException(error: ApiError): Nothing = throw ApiException(error)
