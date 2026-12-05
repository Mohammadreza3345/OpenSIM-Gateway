package com.opensim.gateway.app.telephony

import android.telecom.Call
import android.telecom.InCallService

/**
 * In-call service.
 *
 * Android binds this service only while OpenSIM Gateway holds the default
 * dialer role. It forwards every call to [CallRegistry], which is the single
 * owner of `Call` objects; the rest of the app (Compose UI, REST API) talks to
 * the registry and never to a `Call` directly.
 */
class OpenSimInCallService : InCallService() {

    override fun onCreate() {
        super.onCreate()
        CallRegistry.attach(this)
    }

    override fun onDestroy() {
        CallRegistry.detach(this)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallRegistry.onCallAdded(call)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        CallRegistry.onCallRemoved(call)
    }
}
