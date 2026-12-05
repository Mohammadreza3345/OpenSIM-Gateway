package com.opensim.gateway.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.opensim.gateway.core.models.MessageDirection
import com.opensim.gateway.core.models.MessageStatus

/** A row read from the Android SMS provider. */
data class ProviderMessage(
    val rowId: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val direction: MessageDirection,
    val status: MessageStatus,
    val timestamp: Long,
    val isRead: Boolean,
    val subscriptionId: Int?,
)

/**
 * Read-only access to the platform SMS store.
 *
 * The provider remains the source of truth for system messages; the gateway
 * mirrors only what it needs and deduplicates by provider row id.
 */
class SmsReader(private val context: Context) {

    fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun inbox(limit: Int = 50, offset: Int = 0): List<ProviderMessage> =
        query(
            selection = "${Telephony.Sms.TYPE} = ?",
            selectionArgs = arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
            limit = limit,
            offset = offset,
        )

    fun sent(limit: Int = 50, offset: Int = 0): List<ProviderMessage> =
        query(
            selection = "${Telephony.Sms.TYPE} = ?",
            selectionArgs = arrayOf(Telephony.Sms.MESSAGE_TYPE_SENT.toString()),
            limit = limit,
            offset = offset,
        )

    fun failed(limit: Int = 50, offset: Int = 0): List<ProviderMessage> =
        query(
            selection = "${Telephony.Sms.TYPE} = ?",
            selectionArgs = arrayOf(Telephony.Sms.MESSAGE_TYPE_FAILED.toString()),
            limit = limit,
            offset = offset,
        )

    fun thread(threadId: Long): List<ProviderMessage> = query(
        selection = "${Telephony.Sms.THREAD_ID} = ?",
        selectionArgs = arrayOf(threadId.toString()),
        limit = 500,
        offset = 0,
    )

    private fun query(selection: String, selectionArgs: Array<String>, limit: Int, offset: Int): List<ProviderMessage> {
        if (!canRead()) return emptyList()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.TYPE,
            Telephony.Sms.DATE,
            Telephony.Sms.READ,
            Telephony.Sms.SUBSCRIPTION_ID,
        )
        val results = mutableListOf<ProviderMessage>()
        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${Telephony.Sms.DATE} DESC LIMIT $limit OFFSET $offset",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val type = cursor.getInt(4)
                    val direction = if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
                        MessageDirection.INCOMING
                    } else {
                        MessageDirection.OUTGOING
                    }
                    val status = when (type) {
                        Telephony.Sms.MESSAGE_TYPE_FAILED -> MessageStatus.FAILED
                        Telephony.Sms.MESSAGE_TYPE_OUTBOX,
                        Telephony.Sms.MESSAGE_TYPE_QUEUED,
                        -> MessageStatus.QUEUED
                        else -> if (direction == MessageDirection.INCOMING) {
                            MessageStatus.DELIVERED
                        } else {
                            MessageStatus.SENT
                        }
                    }
                    results += ProviderMessage(
                        rowId = cursor.getLong(0),
                        threadId = cursor.getLong(1),
                        address = cursor.getString(2).orEmpty(),
                        body = cursor.getString(3).orEmpty(),
                        direction = direction,
                        status = status,
                        timestamp = cursor.getLong(5),
                        isRead = cursor.getInt(6) == 1,
                        subscriptionId = cursor.getInt(7).takeIf { it >= 0 },
                    )
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        }
        return results
    }
}
