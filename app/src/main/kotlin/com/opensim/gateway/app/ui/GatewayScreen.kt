package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.R
import com.opensim.gateway.app.service.GatewayForegroundService
import com.opensim.gateway.core.database.ApiKeyEntity
import com.opensim.gateway.core.security.Scope
import kotlinx.coroutines.launch

/** Server control, API keys and the web panel address. */
@Composable
fun GatewayScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var port by remember { mutableStateOf(container.currentServerConfig().port.toString()) }
    var allowLan by remember { mutableStateOf(container.currentServerConfig().allowLocalNetwork) }
    var running by remember { mutableStateOf(container.isServerRunning()) }
    var address by remember { mutableStateOf("") }
    var keys by remember { mutableStateOf<List<ApiKeyEntity>>(emptyList()) }
    var newKeyName by remember { mutableStateOf("integration") }
    var freshlyCreatedKey by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun reload() {
        running = container.isServerRunning()
        address = container.runtimeInfo().let { "${it.host}:${it.port}" }
        scope.launch { keys = container.database.security().allKeys() }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.nav_gateway), style = MaterialTheme.typography.headlineSmall)

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (running) R.string.home_server_running else R.string.home_server_stopped),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text("${stringResource(R.string.gateway_url)}: ${if (running) address else "—"}")
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.gateway_local_network), modifier = Modifier.weight(1f))
                    Switch(checked = allowLan, onCheckedChange = { allowLan = it })
                }
                Text(
                    "LAN access requires a TLS certificate unless you explicitly allow plaintext " +
                        "in Settings. Loopback HTTP is unaffected.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val tls = container.tlsStatus()
                Text(
                    if (tls.enabled) "HTTPS ready (${tls.fingerprintSha256?.take(23)}…)" else "HTTPS: not configured",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Changing these settings takes effect the next time the server starts.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = {
                        scope.launch {
                            container.putSetting(AppContainer.KEY_PORT, port)
                            container.putSetting(AppContainer.KEY_ALLOW_LAN, allowLan.toString())
                            val tls = container.tlsStatus()
                            if (allowLan && !tls.enabled && !container.allowInsecureLan()) {
                                if (running) GatewayForegroundService.stop(context)
                                message = "LAN access is off: add a TLS certificate in Settings, or allow plaintext " +
                                    "LAN explicitly. The server stays on loopback."
                                reload()
                                return@launch
                            }
                            if (running) GatewayForegroundService.stop(context)
                            GatewayForegroundService.start(context)
                            message = "Server settings saved."
                            reload()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save and restart") }
                OutlinedButton(
                    onClick = {
                        if (running) GatewayForegroundService.stop(context) else GatewayForegroundService.start(context)
                        reload()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(if (running) R.string.gateway_stop else R.string.gateway_start))
                }
                Text(
                    "The web panel is bundled in the APK and served at http://$address/ . " +
                        "It requires the administrator password; API clients require a key.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gateway_keys), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = newKeyName,
                    onValueChange = { newKeyName = it },
                    label = { Text("Key name") },
                    singleLine = true,
                )
                Button(
                    onClick = {
                        scope.launch {
                            val result = container.auth.createApiKey(
                                clientName = newKeyName.ifBlank { "integration" },
                                scopes = setOf(
                                    Scope.DEVICE_READ,
                                    Scope.SMS_READ,
                                    Scope.SMS_SEND,
                                    Scope.SMS_MANAGE,
                                    Scope.CALLS_READ,
                                ),
                                expiresAt = null,
                            )
                            when (result) {
                                is com.opensim.gateway.core.common.ApiResult.Success -> {
                                    freshlyCreatedKey = result.value.first
                                    message = null
                                }
                                is com.opensim.gateway.core.common.ApiResult.Failure -> message = result.error.message
                            }
                            reload()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.gateway_create_key)) }

                freshlyCreatedKey?.let { key ->
                    Text(stringResource(R.string.gateway_key_once), style = MaterialTheme.typography.labelLarge)
                    Text(key, style = MaterialTheme.typography.bodySmall)
                }

                if (keys.isEmpty()) {
                    Text("No API keys yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    keys.forEach { key ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("osg_${key.prefix}_…", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    key.scopes,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    if (key.revokedAt != null) "revoked" else "active",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (key.revokedAt == null) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        container.auth.revokeApiKey(key.id)
                                        reload()
                                    }
                                }) { Text("Revoke") }
                            }
                        }
                    }
                }
            }
        }

        if (message != null) {
            Text(message!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
