package com.opensim.gateway.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.Notifications
import com.opensim.gateway.app.OpenSimApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service.
 *
 * Android does not guarantee permanent execution: a force-stop, a denied
 * foreground start or a vendor battery policy can end this at any time. The
 * service therefore does state recovery (the queue lives in SQLite) instead of
 * assuming it will stay alive.
 */
class GatewayForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null

    private val container: AppContainer
        get() = (application as OpenSimApplication).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopGateway()
            return START_NOT_STICKY
        }
        startInForeground()
        when (action) {
            ACTION_START -> startGateway()
            else -> {
                // Restart after process death: restore the previous state.
                scope.launch {
                    val wasEnabled = container.setting(AppContainer.KEY_SERVER_ENABLED) == "true"
                    if (wasEnabled) startGateway() else stopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val address = if (container.isServerRunning()) {
            container.runtimeInfo().let { "${it.host}:${it.port}" }
        } else {
            "stopped"
        }
        val notification = container.notifications.serviceNotification(address)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifications.NOTIFICATION_SERVICE_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(Notifications.NOTIFICATION_SERVICE_ID, notification)
        }
    }

    private fun startGateway() {
        container.startServer()
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                runCatching { container.queue.processDue(10) }
                runCatching { container.queue.sweepStaleSending() }
                runCatching { container.webhooks.retryPending() }
                delay(TICK_MILLIS)
            }
        }
    }

    private fun stopGateway() {
        loop?.cancel()
        loop = null
        container.stopServer()
        container.notifications.cancelService()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        scope.cancel()
    }

    override fun onDestroy() {
        loop?.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.opensim.gateway.action.START"
        const val ACTION_STOP = "com.opensim.gateway.action.STOP"
        private const val TICK_MILLIS = 20_000L

        fun start(context: Context) {
            val intent = Intent(context, GatewayForegroundService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, GatewayForegroundService::class.java).setAction(ACTION_STOP))
        }
    }
}
