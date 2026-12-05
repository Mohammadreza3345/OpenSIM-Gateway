package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.models.DeviceCapabilities
import com.opensim.gateway.core.models.SimInfo
import com.opensim.gateway.core.models.SmsDispatchResult

/**
 * Ports.
 *
 * The gateway layer contains the real protocol, queue and security logic and
 * depends on these interfaces instead of Android classes. The app module binds
 * them to Android services; unit tests bind them to fakes. Production wiring
 * never uses a fake.
 */

interface SmsTransport {
    fun canSend(): Boolean
    fun canRead(): Boolean
    fun estimateSegments(body: String): Int

    /**
     * Hands the message to the platform. Never claims delivery.
     * [messageId] is carried into the sent/delivered pending intents so the
     * callback handler can update the right row.
     */
    fun dispatch(to: String, body: String, subscriptionId: Int?, messageId: String): SmsDispatchResult
}

/** A row mirrored from the Android SMS provider (system source of truth). */
data class InboxMessage(
    val platformRowId: Long,
    val address: String,
    val body: String,
    val direction: String,
    val status: String,
    val timestamp: Long,
    val subscriptionId: Int?,
    val isRead: Boolean,
)

interface SmsInboxPort {
    fun canRead(): Boolean
    fun inbox(limit: Int, offset: Int): List<InboxMessage>
    fun sent(limit: Int, offset: Int): List<InboxMessage>
    fun failed(limit: Int, offset: Int): List<InboxMessage>
}

data class CallHandle(val callId: String)

data class ActiveCall(
    val callId: String,
    val address: String,
    val state: String,
    val direction: String,
    val startedAt: Long,
    val isHold: Boolean,
)

interface CallTransport {
    fun canControl(): Boolean
    suspend fun dial(address: String, subscriptionId: Int?, speaker: Boolean = false): ApiResult<CallHandle>
    fun activeCalls(): List<ActiveCall>
    suspend fun answer(callId: String): ApiResult<Unit>
    suspend fun reject(callId: String): ApiResult<Unit>
    suspend fun hangup(callId: String): ApiResult<Unit>
    suspend fun hold(callId: String): ApiResult<Unit>
    suspend fun resume(callId: String): ApiResult<Unit>
    suspend fun sendDtmf(callId: String, digits: String): ApiResult<Unit>
}

/** Secret storage port (Android Keystore in production). */
interface MutableSecretStore {
    fun put(ref: String, value: String)
    fun get(ref: String): String?
    fun remove(ref: String)
}

data class ContactRecord(
    val id: String,
    val displayName: String,
    val numbers: List<String>,
    val emails: List<String>,
    val starred: Boolean,
    val tags: List<String>,
)

interface ContactsPort {
    fun canRead(): Boolean
    fun canWrite(): Boolean
    fun list(limit: Int, offset: Int): List<ContactRecord>
    fun search(query: String, limit: Int): List<ContactRecord>
    fun find(id: String): ContactRecord?
    fun upsert(record: ContactRecord): ApiResult<String>
    fun delete(id: String): ApiResult<Unit>
}

data class DeviceSnapshot(
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val networkType: String,
    val isNetworkConnected: Boolean,
    val model: String,
    val androidVersion: String,
    val appVersion: String,
    val serverStartedAt: Long,
    val uptimeSeconds: Long,
    val storageFreeBytes: Long,
    val storageTotalBytes: Long,
    val thermalStatus: String?,
    val isIgnoringBatteryOptimizations: Boolean,
)

interface DeviceInfoPort {
    fun snapshot(): DeviceSnapshot
    fun capabilities(): DeviceCapabilities
    fun sims(): List<SimInfo>
}

data class RecordingSummary(
    val id: String,
    val callId: String?,
    val startedAt: Long,
    val durationSeconds: Long,
    val sizeBytes: Long,
    val state: String,
)

interface RecordingPort {
    fun list(limit: Int, offset: Int): List<RecordingSummary>
    fun find(id: String): RecordingSummary?
    /** Absolute path of the recording file, or null when it is unavailable. */
    fun filePath(id: String): String?
    fun delete(id: String): ApiResult<Unit>
}

/** Wall clock port so queue timing can be tested deterministically. */
interface GatewayClock {
    fun now(): Long
}

class SystemGatewayClock : GatewayClock {
    override fun now(): Long = System.currentTimeMillis()
}
