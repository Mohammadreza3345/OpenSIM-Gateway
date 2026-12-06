package com.opensim.gateway.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.R
import com.opensim.gateway.core.common.ApiResult
import kotlinx.coroutines.launch

private enum class SettingsPage { MAIN, DIAGNOSTICS, CONTACTS, ANALYTICS }

/** Settings: credentials, tools, capability report and about. */
@Composable
fun SettingsScreen(container: AppContainer) {
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    when (page) {
        SettingsPage.MAIN -> SettingsMain(container) { page = it }
        else -> Column(Modifier.fillMaxSize()) {
            OutlinedButton(
                onClick = { page = SettingsPage.MAIN },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.action_back)) }
            Box(Modifier.weight(1f)) {
                when (page) {
                    SettingsPage.DIAGNOSTICS -> DiagnosticsScreen(container)
                    SettingsPage.CONTACTS -> ContactsScreen(container) { }
                    else -> AnalyticsScreen(container)
                }
            }
        }
    }
}

@Composable
private fun SettingsMain(container: AppContainer, onNavigate: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var sandbox by remember { mutableStateOf(container.isSandboxMode()) }
    var insecureLan by remember { mutableStateOf(container.allowInsecureLan()) }
    val capabilities = container.deviceInfo.capabilities()
    val snapshot = container.deviceInfo.snapshot()
    var tls by remember { mutableStateOf(container.tlsStatus()) }
    var tlsPassword by remember { mutableStateOf("") }
    var tlsMessage by remember { mutableStateOf<String?>(null) }

    val certificatePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val target = container.tlsKeyStoreFile()
            target.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: error("The selected file could not be read.")
            tlsMessage = "Certificate bundle imported. Store its password below, then restart the server."
            tls = container.tlsStatus()
        }.onFailure { tlsMessage = "Import failed: ${it.message}" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.nav_settings), style = MaterialTheme.typography.headlineSmall)

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_tools), style = MaterialTheme.typography.titleMedium)
                Button(onClick = { onNavigate(SettingsPage.DIAGNOSTICS) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_diagnostics))
                }
                OutlinedButton(onClick = { onNavigate(SettingsPage.CONTACTS) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_contacts))
                }
                OutlinedButton(onClick = { onNavigate(SettingsPage.ANALYTICS) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_analytics))
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_sandbox),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = sandbox,
                        onCheckedChange = { enabled ->
                            sandbox = enabled
                            container.setSandboxMode(enabled)
                        },
                    )
                }
                Text(stringResource(R.string.settings_sandbox_explainer), style = MaterialTheme.typography.bodySmall)
                if (sandbox) {
                    Text(
                        "SANDBOX MODE is on. Messages are recorded as synthetic and calls are not placed.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("HTTPS / TLS", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (tls.enabled) "Certificate loaded. The server can speak HTTPS." else "No usable certificate.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                tls.fingerprintSha256?.let { fingerprint ->
                    Text("SHA-256: $fingerprint", style = MaterialTheme.typography.bodySmall)
                }
                tls.problem?.let { problem ->
                    Text(problem, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Import a PKCS#12 (.p12) bundle that contains a certificate and its private key. " +
                        "The password is kept in the Android Keystore, never in the database or a backup. " +
                        "No certificate ships with the APK. See INSTALLATION_GUIDE.md for the keytool command.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = { certificatePicker.launch(arrayOf("application/x-pkcs12", "application/octet-stream")) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import certificate bundle") }
                OutlinedTextField(
                    value = tlsPassword,
                    onValueChange = { tlsPassword = it },
                    label = { Text("Certificate key-store password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        if (tlsPassword.isBlank()) {
                            tlsMessage = "Enter the key-store password first."
                        } else {
                            container.secrets.put(AppContainer.TLS_PASSWORD_SECRET_REF, tlsPassword)
                            tlsPassword = ""
                            tls = container.tlsStatus()
                            tlsMessage = if (tls.enabled) {
                                "Certificate loaded. Restart the server to serve HTTPS."
                            } else {
                                tls.problem ?: "The certificate could not be loaded."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save password and check certificate") }
                tlsMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Allow local-network access without TLS (not recommended)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = insecureLan,
                        onCheckedChange = { enabled ->
                            insecureLan = enabled
                            scope.launch {
                                container.putSetting(AppContainer.KEY_ALLOW_INSECURE_LAN, enabled.toString())
                                message = if (enabled) {
                                    "Plaintext LAN access is allowed. Session cookies and API keys will cross the " +
                                        "network unencrypted."
                                } else {
                                    "LAN access now requires TLS."
                                }
                            }
                        },
                    )
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_password), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = current,
                    onValueChange = { current = it },
                    label = { Text("Current password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = next,
                    onValueChange = { next = it },
                    label = { Text("New password (min 10 characters)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                Button(
                    onClick = {
                        scope.launch {
                            when (
                                val result = container.auth.changeAdministratorPassword(
                                    current.toCharArray(),
                                    next.toCharArray(),
                                )
                            ) {
                                is ApiResult.Success -> {
                                    current = ""
                                    next = ""
                                    message = "Password updated. Existing web sessions were signed out."
                                }
                                is ApiResult.Failure -> message = result.error.message
                            }
                        }
                    },
                    enabled = next.length >= 10,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Update password") }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleMedium)
                Text(
                    "The interface follows the system language (English and Persian are included). " +
                        "Per-app language selection is available from Android 13.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_LOCALE_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    }) { Text("Open app language settings") }
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.settings_capabilities), style = MaterialTheme.typography.titleMedium)
                Text("Device: ${snapshot.model}")
                Text("Android: ${snapshot.androidVersion}")
                Text("SIM count: ${capabilities.simCount}")
                Text("SMS send permission: ${capabilities.canSendSms}")
                Text("SMS read permission: ${capabilities.canReadSms}")
                Text("Default SMS app: ${capabilities.isDefaultSmsApp}")
                Text("Default dialer: ${capabilities.isDefaultDialer}")
                Text("In-call service bound: ${com.opensim.gateway.app.telephony.CallRegistry.isAvailable}")
                Text("Call recording: ${if (capabilities.canRecordCellularCalls) "supported" else "unsupported"}")
                Text(capabilities.recordingLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)
                Text("SIP: ${if (capabilities.sipSupported) "supported" else "not bundled"}")
                Text(capabilities.sipLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)
                Text("GSM→SIP bridge: unsupported")
                Text(capabilities.gsmToSipLimitation.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleMedium)
                Text("OpenSIM Gateway ${snapshot.appVersion}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Free software under the GNU GPL v3. No accounts, no tracking, no cloud dependency.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Local-first: the embedded server binds to 127.0.0.1 unless you enable local network access.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}
