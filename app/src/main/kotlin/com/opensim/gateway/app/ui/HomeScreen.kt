package com.opensim.gateway.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.R
import com.opensim.gateway.app.service.GatewayForegroundService
import kotlinx.coroutines.launch

/** Dashboard: real state only, refreshed from the device and the database. */
@Composable
fun HomeScreen(container: AppContainer, onOpenGateway: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(container.isServerRunning()) }
    var queueDepth by remember { mutableStateOf(0) }
    var address by remember { mutableStateOf("") }
    var sims by remember { mutableStateOf(container.deviceInfo.sims()) }
    val capabilities = container.deviceInfo.capabilities()
    val snapshot = container.deviceInfo.snapshot()

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { }

    fun refresh() {
        running = container.isServerRunning()
        address = container.runtimeInfo().let { "${it.host}:${it.port}" }
        scope.launch {
            queueDepth = container.queue.queueDepth()
            sims = container.deviceInfo.sims()
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodyMedium)

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(if (running) R.string.home_server_running else R.string.home_server_stopped),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(if (running) address else "—", style = MaterialTheme.typography.bodySmall)
                Text("${stringResource(R.string.home_queue)}: $queueDepth")
                Button(
                    onClick = {
                        if (running) {
                            GatewayForegroundService.stop(context)
                        } else {
                            GatewayForegroundService.start(context)
                        }
                        refresh()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(if (running) R.string.gateway_stop else R.string.gateway_start))
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.home_sims), style = MaterialTheme.typography.titleMedium)
                if (sims.isEmpty()) {
                    Text("No SIM detected (or READ_PHONE_STATE was not granted).")
                } else {
                    sims.forEach { sim ->
                        Text("SIM ${sim.slotIndex + 1} · ${sim.safeLabel} · sub ${sim.subscriptionId}")
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    "${stringResource(R.string.home_default_sms)}: " +
                        stringResource(if (capabilities.isDefaultSmsApp) R.string.state_yes else R.string.state_no),
                )
                Text(
                    "${stringResource(R.string.home_default_dialer)}: " +
                        stringResource(if (capabilities.isDefaultDialer) R.string.state_yes else R.string.state_no),
                )
                OutlinedButton(onClick = {
                    val intent = container.roleHelper.smsRoleIntent()
                    if (intent != null) roleLauncher.launch(intent)
                }) { Text(stringResource(R.string.action_set_default)) }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Device", style = MaterialTheme.typography.titleMedium)
                Text("Battery: ${snapshot.batteryPercent ?: "?"}%${if (snapshot.isCharging) " (charging)" else ""}")
                Text("Network: ${snapshot.networkType}")
                Text("Thermal: ${snapshot.thermalStatus ?: "unknown"}")
                Text("Storage free: ${snapshot.storageFreeBytes / (1024 * 1024)} MB")
                Text("Battery optimization ignored: ${snapshot.isIgnoringBatteryOptimizations}")
                Text("App version: ${snapshot.appVersion} · ${snapshot.androidVersion}")
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.settings_capabilities), style = MaterialTheme.typography.titleMedium)
                Text("SMS send: ${capabilities.canSendSms} · SMS read: ${capabilities.canReadSms}")
                Text(stringResource(R.string.capability_recording), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.capability_sip), style = MaterialTheme.typography.bodySmall)
            }
        }

        OutlinedButton(onClick = onOpenGateway, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.nav_gateway))
        }
    }
}
