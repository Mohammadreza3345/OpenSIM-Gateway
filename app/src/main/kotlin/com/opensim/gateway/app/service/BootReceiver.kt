package com.opensim.gateway.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.OpenSimApplication

/**
 * Boot recovery.
 *
 * Android may refuse a foreground-service start from boot on some versions and
 * many vendors; the attempt is best effort and the in-app diagnostics screen
 * reports the actual state.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? OpenSimApplication ?: return
        val enabled = kotlinx.coroutines.runBlocking {
            app.container.setting(AppContainer.KEY_SERVER_ENABLED)
        } == "true"
        if (enabled) {
            runCatching { GatewayForegroundService.start(context) }
        }
    }
}
