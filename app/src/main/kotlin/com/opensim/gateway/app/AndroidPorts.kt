package com.opensim.gateway.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.OpenSimDatabase
import com.opensim.gateway.core.database.RecordingEntity
import com.opensim.gateway.core.models.DeviceCapabilities
import com.opensim.gateway.core.models.MessageDirection
import com.opensim.gateway.core.models.SimInfo
import com.opensim.gateway.core.models.SmsDispatchResult
import com.opensim.gateway.core.security.KeystoreSecretStore
import com.opensim.gateway.gateway.ActiveCall
import com.opensim.gateway.gateway.CallHandle
import com.opensim.gateway.gateway.CallTransport
import com.opensim.gateway.gateway.ContactRecord
import com.opensim.gateway.gateway.ContactsPort
import com.opensim.gateway.gateway.DeviceInfoPort
import com.opensim.gateway.gateway.DeviceSnapshot
import com.opensim.gateway.gateway.InboxMessage
import com.opensim.gateway.gateway.MutableSecretStore
import com.opensim.gateway.gateway.RecordingPort
import com.opensim.gateway.gateway.RecordingSummary
import com.opensim.gateway.gateway.SmsInboxPort
import com.opensim.gateway.gateway.SmsTransport
import com.opensim.gateway.telephony.RoleHelper
import com.opensim.gateway.telephony.SimManager
import com.opensim.gateway.telephony.SmsReader
import com.opensim.gateway.telephony.SmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Binds the gateway's SMS port to the real SmsManager wrapper. */
class AndroidSmsTransport(private val sender: SmsSender) : SmsTransport {
    override fun canSend(): Boolean = sender.canSend()
    override fun canRead(): Boolean = true
    override fun estimateSegments(body: String): Int = sender.estimateSegments(body)
    override fun dispatch(to: String, body: String, subscriptionId: Int?, messageId: String): SmsDispatchResult =
        sender.dispatch(to, body, subscriptionId, messageId)
}

/** Binds the inbox port to the platform SMS provider (read-only). */
class AndroidSmsInbox(private val reader: SmsReader) : SmsInboxPort {
    override fun canRead(): Boolean = reader.canRead()

    override fun inbox(limit: Int, offset: Int): List<InboxMessage> =
        reader.inbox(limit, offset).map { it.toPort() }

    override fun sent(limit: Int, offset: Int): List<InboxMessage> =
        reader.sent(limit, offset).map { it.toPort() }

    override fun failed(limit: Int, offset: Int): List<InboxMessage> =
        reader.failed(limit, offset).map { it.toPort() }

    private fun com.opensim.gateway.telephony.ProviderMessage.toPort() = InboxMessage(
        platformRowId = rowId,
        address = address,
        body = body,
        direction = direction.name,
        status = status.name,
        timestamp = timestamp,
        subscriptionId = subscriptionId,
        isRead = isRead,
    )
}

/** Device snapshot and capability report. */
class AndroidDeviceInfo(
    private val context: Context,
    private val simManager: SimManager,
    private val roles: RoleHelper,
) : DeviceInfoPort {

    override fun snapshot(): DeviceSnapshot {
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryIntent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = connectivity?.activeNetwork
        val capabilities = activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val networkType = when {
            capabilities == null -> "offline"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        val stat = StatFs(Environment.getDataDirectory().path)
        return DeviceSnapshot(
            batteryPercent = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 },
            isCharging = charging,
            networkType = networkType,
            isNetworkConnected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            appVersion = BuildConfig.VERSION_NAME,
            serverStartedAt = 0,
            uptimeSeconds = android.os.SystemClock.elapsedRealtime() / 1000,
            storageFreeBytes = stat.availableBytes,
            storageTotalBytes = stat.totalBytes,
            thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                when (powerManager?.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> "nominal"
                    PowerManager.THERMAL_STATUS_LIGHT -> "light"
                    PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                    PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                    PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                    PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                    else -> null
                }
            } else {
                null
            },
            isIgnoringBatteryOptimizations = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true,
        )
    }

    override fun capabilities(): DeviceCapabilities {
        val canSend = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val canRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val sims = simManager.activeSims()
        return DeviceCapabilities(
            isDefaultSmsApp = roles.isDefaultSmsApp(),
            isDefaultDialer = roles.isDefaultDialer(),
            canSendSms = canSend,
            canReadSms = canRead,
            simCount = sims.size,
            canRecordCellularCalls = false,
            recordingLimitation = "Android does not expose two-sided cellular call audio to third-party apps. " +
                "A recording provider may be added only where the OEM explicitly supports it.",
            sipSupported = false,
            sipLimitation = "The SIP/VoIP media stack is not bundled in this build. Calls are cellular only; " +
                "SIP account records can be stored but cannot register or place calls yet.",
            gsmToSipBridgeSupported = false,
            gsmToSipLimitation = "Bridging cellular audio into SIP requires platform access this app does not have.",
        )
    }

    override fun sims(): List<SimInfo> = simManager.activeSims()
}

/**
 * Cellular call control through the public Telecom APIs.
 *
 * Placing a call uses [TelecomManager.placeCall] while the app holds the dialer
 * role, so the registered InCallService receives it and API control works; it
 * falls back to `ACTION_CALL` otherwise. In-call commands are forwarded to
 * [com.opensim.gateway.app.telephony.CallRegistry], which returns an explicit
 * `capability_unsupported` (501) answer when the dialer role is not held.
 */
class AndroidCalls(
    private val context: Context,
    private val roles: RoleHelper,
) : CallTransport {

    override fun canControl(): Boolean = roles.hasCallPhone()

    override suspend fun dial(address: String, subscriptionId: Int?, speaker: Boolean): ApiResult<CallHandle> =
        withContext(Dispatchers.Main) {
            if (!canControl()) {
                return@withContext ApiResult.Failure(
                    ApiError(code = "permission_denied", message = "CALL_PHONE permission is not granted.", httpStatus = 403),
                )
            }
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            // `callCapablePhoneAccounts` needs READ_PHONE_STATE; without it a
            // specific SIM cannot be requested and the call uses the default.
            val canReadAccounts = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE,
            ) == PackageManager.PERMISSION_GRANTED
            val accounts = if (canReadAccounts) {
                runCatching { telecom?.callCapablePhoneAccounts.orEmpty() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val requested = subscriptionId?.let { id ->
                accounts.firstOrNull { account -> account.id.contains(id.toString()) }
            }
            // As the default dialer, Telecom shows a SIM chooser when no phone
            // account is passed, and the call stalls in STATE_SELECT_PHONE_ACCOUNT.
            // Resolve one up front: the requested SIM, else the default outgoing
            // account, else the first call-capable account.
            val fallback = if (roles.isDefaultDialer()) {
                runCatching { telecom?.getDefaultOutgoingPhoneAccount("tel") }.getOrNull()
                    ?: accounts.firstOrNull()
            } else {
                null
            }
            val handle = requested ?: fallback
            val uri = Uri.fromParts("tel", address, null)
            try {
                if (roles.isDefaultDialer() && telecom != null) {
                    val extras = android.os.Bundle().apply {
                        putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, speaker)
                        if (handle != null) putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                    }
                    telecom.placeCall(uri, extras)
                } else {
                    val intent = Intent(Intent.ACTION_CALL, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (handle != null) putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                    }
                    context.startActivity(intent)
                }
                // Telecom hands the call to the InCallService asynchronously and
                // assigns its own id. Return that id so answer/hold/hangup target
                // the real call instead of an id no registry knows about.
                val placedId = if (roles.isDefaultDialer()) {
                    var found: String? = null
                    repeat(15) {
                        found = com.opensim.gateway.app.telephony.CallRegistry.snapshot()
                            .firstOrNull { it.address == address && it.direction == "OUTGOING" }
                            ?.callId
                        if (found == null) delay(100)
                    }
                    found
                } else {
                    null
                }
                ApiResult.Success(CallHandle(placedId ?: Ids.newId("call")))
            } catch (e: SecurityException) {
                ApiResult.Failure(
                    ApiError(code = "permission_denied", message = "Calling is not permitted.", httpStatus = 403),
                )
            } catch (e: Exception) {
                ApiResult.Failure(
                    ApiError(code = "call_failed", message = "The dialer could not start the call.", httpStatus = 502),
                )
            }
        }

    override fun activeCalls(): List<ActiveCall> =
        com.opensim.gateway.app.telephony.CallRegistry.snapshot()

    override suspend fun answer(callId: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.answer(callId)

    override suspend fun reject(callId: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.reject(callId)

    override suspend fun hangup(callId: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.hangup(callId)

    override suspend fun hold(callId: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.hold(callId)

    override suspend fun resume(callId: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.resume(callId)

    override suspend fun sendDtmf(callId: String, digits: String): ApiResult<Unit> =
        com.opensim.gateway.app.telephony.CallRegistry.sendDtmf(callId, digits)
}

/**
 * Sandbox Mode wrapper for call control.
 *
 * While Sandbox Mode is on, `dial` records a clearly-labelled synthetic call row
 * and never touches Telecom. The in-call commands answer "not found" because no
 * real call exists; nothing pretends a live call is in progress.
 */
class SandboxCallTransport(
    private val delegate: CallTransport,
    private val enabled: () -> Boolean,
    private val database: OpenSimDatabase,
    private val clock: com.opensim.gateway.gateway.GatewayClock,
) : CallTransport {

    override fun canControl(): Boolean = if (enabled()) true else delegate.canControl()

    override suspend fun dial(address: String, subscriptionId: Int?, speaker: Boolean): ApiResult<CallHandle> {
        if (!enabled()) return delegate.dial(address, subscriptionId, speaker)
        return withContext(Dispatchers.IO) {
            val id = Ids.newId("call")
            val now = clock.now()
            database.telephony().upsertCall(
                com.opensim.gateway.core.database.CallEntity(
                    id = id,
                    address = address,
                    direction = "OUTGOING",
                    state = "ENDED",
                    startedAt = now,
                    endedAt = now,
                    durationSeconds = 0,
                    subscriptionId = subscriptionId,
                    outcome = "SANDBOX",
                    notes = "Recorded in Sandbox Mode. No call was placed.",
                    transport = "SANDBOX",
                ),
            )
            ApiResult.Success(CallHandle(id))
        }
    }

    override fun activeCalls(): List<ActiveCall> = if (enabled()) emptyList() else delegate.activeCalls()

    override suspend fun answer(callId: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.answer(callId)

    override suspend fun reject(callId: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.reject(callId)

    override suspend fun hangup(callId: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.hangup(callId)

    override suspend fun hold(callId: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.hold(callId)

    override suspend fun resume(callId: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.resume(callId)

    override suspend fun sendDtmf(callId: String, digits: String): ApiResult<Unit> =
        if (enabled()) sandboxFailure() else delegate.sendDtmf(callId, digits)

    private fun sandboxFailure(): ApiResult<Unit> = ApiResult.Failure(
        ApiError(
            code = "sandbox_no_active_call",
            message = "Sandbox Mode records synthetic calls only; there is no live call to control.",
            httpStatus = 409,
        ),
    )
}

/** Contacts through the platform provider. */
class AndroidContacts(private val context: Context) : ContactsPort {

    override fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    override fun canWrite(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    override fun list(limit: Int, offset: Int): List<ContactRecord> = query(null, null, limit, offset)

    override fun search(query: String, limit: Int): List<ContactRecord> =
        query("${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$query%"), limit, 0)

    override fun find(id: String): ContactRecord? {
        if (!canRead()) return null
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, id)
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val name = cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME))
            val starred = cursor.getInt(cursor.getColumnIndexOrThrow(ContactsContract.Contacts.STARRED)) == 1
            return ContactRecord(
                id = id,
                displayName = name ?: "Unknown",
                numbers = numbersFor(id),
                emails = emailsFor(id),
                starred = starred,
                tags = emptyList(),
            )
        }
        return null
    }

    override fun upsert(record: ContactRecord): ApiResult<String> {
        if (!canWrite()) {
            return ApiResult.Failure(
                ApiError(code = "permission_denied", message = "WRITE_CONTACTS permission is not granted.", httpStatus = 403),
            )
        }
        if (record.numbers.isEmpty()) {
            return ApiResult.Failure(ApiError.validation("At least one phone number is required.", field = "numbers"))
        }
        return try {
            val values = ContentValues().apply {
                put(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                put(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
            }
            val rawUri = context.contentResolver.insert(ContactsContract.RawContacts.CONTENT_URI, values)
                ?: return ApiResult.Failure(ApiError.internal("The contact provider rejected the insert."))
            val rawId = rawUri.lastPathSegment
            context.contentResolver.insert(
                ContactsContract.Data.CONTENT_URI,
                ContentValues().apply {
                    put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    put(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, record.displayName)
                },
            )
            record.numbers.forEach { number ->
                context.contentResolver.insert(
                    ContactsContract.Data.CONTENT_URI,
                    ContentValues().apply {
                        put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                        put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        put(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    },
                )
            }
            ApiResult.Success(rawId ?: record.id)
        } catch (e: SecurityException) {
            ApiResult.Failure(ApiError(code = "permission_denied", message = "Contacts write was denied.", httpStatus = 403))
        }
    }

    override fun delete(id: String): ApiResult<Unit> {
        if (!canWrite()) {
            return ApiResult.Failure(
                ApiError(code = "permission_denied", message = "WRITE_CONTACTS permission is not granted.", httpStatus = 403),
            )
        }
        val deleted = context.contentResolver.delete(
            Uri.withAppendedPath(ContactsContract.RawContacts.CONTENT_URI, "aggregate/$id"),
            null,
            null,
        )
        return if (deleted > 0) {
            ApiResult.Success(Unit)
        } else {
            ApiResult.Failure(ApiError.notFound("Contact"))
        }
    }

    private fun query(selection: String?, args: Array<String>?, limit: Int, offset: Int): List<ContactRecord> {
        if (!canRead()) return emptyList()
        val results = linkedMapOf<String, MutableContact>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
            ),
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC LIMIT $limit OFFSET $offset",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val entry = results.getOrPut(id) {
                    MutableContact(
                        id = id,
                        displayName = cursor.getString(1) ?: "Unknown",
                        starred = cursor.getInt(3) == 1,
                    )
                }
                cursor.getString(2)?.let { entry.numbers += it }
            }
        }
        return results.values.map { it.toRecord() }
    }

    private fun numbersFor(contactId: String): List<String> = readColumn(
        Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, "$contactId/data"),
        ContactsContract.CommonDataKinds.Phone.NUMBER,
    )

    private fun emailsFor(contactId: String): List<String> = readColumn(
        Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, "$contactId/data"),
        ContactsContract.CommonDataKinds.Email.ADDRESS,
    )

    private fun readColumn(uri: Uri, column: String): List<String> {
        val values = mutableListOf<String>()
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(column)
            while (cursor.moveToNext()) {
                if (index >= 0 && !cursor.isNull(index)) values += cursor.getString(index)
            }
        }
        return values
    }

    private class MutableContact(val id: String, val displayName: String, val starred: Boolean) {
        val numbers = mutableListOf<String>()
        fun toRecord() = ContactRecord(
            id = id,
            displayName = displayName,
            numbers = numbers,
            emails = emptyList(),
            starred = starred,
            tags = emptyList(),
        )
    }
}

/** Local recording library backed by app-private storage. */
class LocalRecordings(
    private val context: Context,
    private val database: OpenSimDatabase,
) : RecordingPort {

    override fun list(limit: Int, offset: Int): List<RecordingSummary> = emptyList()

    override fun find(id: String): RecordingSummary? = null

    override fun filePath(id: String): String? = null

    override fun delete(id: String): ApiResult<Unit> = ApiResult.Failure(
        ApiError(
            code = "capability_unsupported",
            message = "Call recording is not supported on this build; there is nothing to delete.",
            httpStatus = 501,
        ),
    )

    @Suppress("unused")
    fun recordDirectory(): File = File(context.filesDir, "recordings").apply { mkdirs() }

    @Suppress("unused")
    fun store(entity: RecordingEntity) = entity
}

/** Keystore-backed secret storage for webhook and SIP secrets. */
class KeystoreSecrets(private val store: KeystoreSecretStore) : MutableSecretStore {
    override fun put(ref: String, value: String) = store.put(ref, value)
    override fun get(ref: String): String? = store.get(ref)
    override fun remove(ref: String) = store.remove(ref)
}

/** Reads the platform SMS provider for the conversations list. */
fun SmsReader.directionOf(type: Int): MessageDirection =
    if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) MessageDirection.INCOMING else MessageDirection.OUTGOING
