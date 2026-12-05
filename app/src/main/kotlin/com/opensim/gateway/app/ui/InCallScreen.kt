package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.telephony.CallRegistry
import com.opensim.gateway.gateway.ActiveCall
import kotlinx.coroutines.delay

/**
 * In-call screen.
 *
 * It is shown while the app holds the dialer role and a call exists. Every
 * button performs a real `Call` operation through [CallRegistry]; when the role
 * is not held the registry has no calls and the screen closes itself.
 */
@Composable
fun InCallScreen(onClose: () -> Unit) {
    var calls by remember { mutableStateOf(CallRegistry.snapshot()) }
    var dtmf by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            calls = CallRegistry.snapshot()
            if (calls.isEmpty()) onClose()
            delay(500)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Active call", style = MaterialTheme.typography.headlineSmall)
        if (!CallRegistry.isAvailable) {
            Text(
                "The in-call service is not bound. Grant the default dialer role to control calls.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        calls.forEach { call -> CallCard(call, dtmf, { dtmf = it }, { message = it }, onClose) }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Back to the app") }
    }
}

@Composable
private fun CallCard(
    call: ActiveCall,
    dtmf: String,
    onDtmfChange: (String) -> Unit,
    onMessage: (String?) -> Unit,
    onClose: () -> Unit,
) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(call.address, style = MaterialTheme.typography.titleLarge)
            Text("${call.state} · ${call.direction}${if (call.isHold) " · on hold" else ""}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (call.state) {
                    "RINGING" -> {
                        Button(onClick = {
                            CallRegistry.answer(call.callId).errorOrNull()?.let { onMessage(it.message) }
                        }) { Text("Answer") }
                        OutlinedButton(onClick = {
                            CallRegistry.reject(call.callId).errorOrNull()?.let { onMessage(it.message) }
                        }) { Text("Decline") }
                    }
                    "HOLDING" -> Button(onClick = {
                        CallRegistry.resume(call.callId).errorOrNull()?.let { onMessage(it.message) }
                    }) { Text("Resume") }
                    "ACTIVE" -> OutlinedButton(onClick = {
                        CallRegistry.hold(call.callId).errorOrNull()?.let { onMessage(it.message) }
                    }) { Text("Hold") }
                    else -> Unit
                }
                OutlinedButton(onClick = {
                    CallRegistry.hangup(call.callId).errorOrNull()?.let { onMessage(it.message) }
                    onClose()
                }) { Text("Hang up") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = dtmf,
                    onValueChange = { onDtmfChange(it.filter { ch -> ch.isDigit() || ch == '*' || ch == '#' }.take(16)) },
                    label = { Text("DTMF") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                Button(onClick = {
                    if (dtmf.isNotEmpty()) {
                        CallRegistry.sendDtmf(call.callId, dtmf).errorOrNull()?.let { onMessage(it.message) }
                        onDtmfChange("")
                    }
                }) { Text("Send") }
            }
        }
    }
}
