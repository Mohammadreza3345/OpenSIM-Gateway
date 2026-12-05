package com.opensim.gateway.telephony

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Role and permission helpers.
 *
 * OpenSIM Gateway never bypasses Android's role model: the user selects the
 * default SMS app and default dialer through the platform dialogs.
 */
class RoleHelper(private val context: Context) {

    private val roleManager: RoleManager?
        get() = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager

    fun isDefaultSmsApp(): Boolean =
        context.packageName == android.provider.Telephony.Sms.getDefaultSmsPackage(context)

    fun isDefaultDialer(): Boolean {
        val manager = context.getSystemService(Context.TELECOM_SERVICE) as? android.telecom.TelecomManager
            ?: return false
        return manager.defaultDialerPackage == context.packageName
    }

    fun smsRoleIntent(): Intent? =
        roleManager?.createRequestRoleIntent(RoleManager.ROLE_SMS)

    fun dialerRoleIntent(): Intent? =
        roleManager?.createRequestRoleIntent(RoleManager.ROLE_DIALER)

    fun permissionsForMessaging(): List<String> = listOf(
        Manifest.permission.SEND_SMS,
        Manifest.permission.READ_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.RECEIVE_MMS,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_PHONE_NUMBERS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    fun missingPermissions(): List<String> = permissionsForMessaging().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    fun hasCallPhone(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    fun sdkInt(): Int = Build.VERSION.SDK_INT
}
