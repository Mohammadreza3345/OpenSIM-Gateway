package com.opensim.gateway.app.telephony

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.gateway.ActiveCall
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The only place that holds `android.telecom.Call` references.
 *
 * Android only hands out [Call] objects to an [InCallService], and only the
 * default dialer can register one. This registry therefore exists only while
 * the owner has granted the dialer role: when the role is revoked the service is
 * unbound, the registry empties, and every control call returns
 * `capability_unsupported` (HTTP 501) instead of pretending to work.
 *
 * Nothing here bypasses the platform: answer/hold/DTMF go through the official
 * `Call` methods, and an emergency call is never touched.
 */
object CallRegistry {

    /** A state change the app persists and broadcasts. */
    data class CallSignal(
        val id: String,
        val address: String,
        val state: String,
        val direction: String,
        val startedAt: Long,
    )

    private val main = Handler(Looper.getMainLooper())
    private val live = CopyOnWriteArrayList<Call>()
    private val ids = Collections.synchronizedMap(IdentityHashMap<Call, String>())
    private val startedAt = ConcurrentHashMap<String, Long>()
    private var serviceBound = false

    /** Set by the application container; invoked from the telecom thread. */
    @Volatile
    var listener: ((CallSignal) -> Unit)? = null

    val isAvailable: Boolean get() = serviceBound

    fun attach(service: InCallService) {
        serviceBound = true
        service.calls.orEmpty().forEach { call -> onCallAdded(call) }
    }

    fun detach(service: InCallService) {
        @Suppress("UNUSED_EXPRESSION")
        service
        serviceBound = false
        live.clear()
        ids.clear()
        startedAt.clear()
    }

    fun onCallAdded(call: Call) {
        if (ids.containsKey(call)) return
        val id = Ids.newId("call")
        ids[call] = id
        startedAt[id] = System.currentTimeMillis()
        live += call
        call.registerCallback(object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) = publish(call)

            override fun onDetailsChanged(call: Call, details: Call.Details) = publish(call)
        })
        publish(call)
    }

    fun onCallRemoved(call: Call) {
        val id = ids.remove(call) ?: return
        live -= call
        listener?.invoke(
            CallSignal(
                id = id,
                address = addressOf(call),
                state = "ENDED",
                direction = directionOf(call),
                startedAt = startedAt[id] ?: System.currentTimeMillis(),
            ),
        )
        startedAt.remove(id)
    }

    fun snapshot(): List<ActiveCall> = live.mapNotNull { call ->
        val id = ids[call] ?: return@mapNotNull null
        ActiveCall(
            callId = id,
            address = addressOf(call),
            state = stateName(call.state),
            direction = directionOf(call),
            startedAt = startedAt[id] ?: 0L,
            isHold = call.state == Call.STATE_HOLDING,
        )
    }

    fun answer(id: String): ApiResult<Unit> = control(id) { call ->
        call.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun reject(id: String): ApiResult<Unit> = control(id) { call ->
        call.reject(false, null)
    }

    fun hangup(id: String): ApiResult<Unit> = control(id) { call ->
        call.disconnect()
    }

    fun hold(id: String): ApiResult<Unit> = control(id) { call ->
        call.hold()
    }

    fun resume(id: String): ApiResult<Unit> = control(id) { call ->
        call.unhold()
    }

    fun sendDtmf(id: String, digits: String): ApiResult<Unit> = control(id) { call ->
        for (digit in digits) {
            call.playDtmfTone(digit)
            call.stopDtmfTone()
        }
    }

    private fun control(id: String, action: (Call) -> Unit): ApiResult<Unit> {
        if (!serviceBound) return unsupported()
        val call = live.firstOrNull { ids[it] == id } ?: return ApiResult.Failure(
            ApiError.notFound("Active call"),
        )
        return try {
            main.post { runCatching { action(call) } }
            ApiResult.Success(Unit)
        } catch (e: SecurityException) {
            ApiResult.Failure(
                ApiError(code = "permission_denied", message = "Call control was denied by the platform.", httpStatus = 403),
            )
        } catch (e: Exception) {
            ApiResult.Failure(
                ApiError(code = "call_control_failed", message = "The platform rejected the call command.", httpStatus = 502),
            )
        }
    }

    private fun unsupported() = ApiResult.Failure(
        ApiError(
            code = "capability_unsupported",
            message = "In-call control needs OpenSIM Gateway to be the default dialer with a bound InCallService. " +
                "Grant the dialer role in Android settings first.",
            httpStatus = 501,
        ),
    )

    private fun publish(call: Call) {
        val id = ids[call] ?: return
        val signal = CallSignal(
            id = id,
            address = addressOf(call),
            state = stateName(call.state),
            direction = directionOf(call),
            startedAt = startedAt[id] ?: System.currentTimeMillis(),
        )
        listener?.invoke(signal)
    }

    private fun addressOf(call: Call): String =
        call.details?.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: "unknown"

    private fun directionOf(call: Call): String {
        val incoming = call.details?.callDirection == Call.Details.DIRECTION_INCOMING
        return if (incoming) "INCOMING" else "OUTGOING"
    }

    private fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "NEW"
        Call.STATE_CONNECTING -> "CONNECTING"
        Call.STATE_DIALING -> "DIALING"
        Call.STATE_RINGING -> "RINGING"
        Call.STATE_ACTIVE -> "ACTIVE"
        Call.STATE_HOLDING -> "HOLDING"
        Call.STATE_DISCONNECTED -> "ENDED"
        Call.STATE_DISCONNECTING -> "DISCONNECTING"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "SELECTING_ACCOUNT"
        Call.STATE_AUDIO_PROCESSING -> "AUDIO_PROCESSING"
        else -> "STATE_$state"
    }
}
