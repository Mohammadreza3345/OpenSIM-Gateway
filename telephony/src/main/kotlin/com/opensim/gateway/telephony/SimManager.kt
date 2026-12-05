package com.opensim.gateway.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.opensim.gateway.core.models.SimInfo

/**
 * SIM inventory.
 *
 * Android does not guarantee that subscription ids are stable forever, and it
 * does not guarantee that a phone number is readable from a SIM. Callers must
 * therefore select a SIM by the current [SubscriptionInfo] list and tolerate a
 * null number.
 */
class SimManager(private val context: Context) {

    fun hasReadPhoneState(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun activeSims(): List<SimInfo> {
        if (!hasReadPhoneState()) return emptyList()
        val subscriptionManager =
            context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                ?: return emptyList()
        val defaultSms = try {
            SubscriptionManager.getDefaultSmsSubscriptionId()
        } catch (_: SecurityException) {
            SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        val defaultVoice = try {
            SubscriptionManager.getDefaultVoiceSubscriptionId()
        } catch (_: SecurityException) {
            SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        return try {
            subscriptionManager.activeSubscriptionInfoList.orEmpty().map { info ->
                info.toSimInfo(defaultSms, defaultVoice)
            }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun SubscriptionInfo.toSimInfo(defaultSms: Int, defaultVoice: Int): SimInfo {
        val number = try {
            @Suppress("DEPRECATION")
            this.number
        } catch (_: SecurityException) {
            null
        }
        return SimInfo(
            subscriptionId = subscriptionId,
            slotIndex = simSlotIndex,
            displayName = displayName?.toString().orEmpty(),
            carrierName = carrierName?.toString(),
            phoneNumber = number?.takeIf { it.isNotBlank() },
            isActive = true,
            isDefaultForSms = subscriptionId == defaultSms,
            isDefaultForCalls = subscriptionId == defaultVoice,
        )
    }

    /**
     * Resolves the subscription that should be used for a send.
     * Returns null when the requested SIM is not present, so the caller can
     * fail explicitly instead of silently sending from another SIM.
     */
    fun resolveSubscription(requestedSubscriptionId: Int?): Int? {
        if (requestedSubscriptionId == null) {
            val sims = activeSims()
            return sims.firstOrNull { it.isDefaultForSms }?.subscriptionId ?: sims.firstOrNull()?.subscriptionId
        }
        return activeSims().firstOrNull { it.subscriptionId == requestedSubscriptionId }?.subscriptionId
    }

    fun smsManager(subscriptionId: Int?): SmsManager = if (subscriptionId == null) {
        SmsManager.getDefault()
    } else {
        SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
    }
}
