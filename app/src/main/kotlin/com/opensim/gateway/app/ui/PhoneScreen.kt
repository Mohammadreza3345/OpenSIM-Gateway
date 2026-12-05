package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.R
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.database.CallEntity
import kotlinx.coroutines.launch

/**
 * Dialer.
 *
 * Cellular calls are placed through the platform (ACTION_CALL). In-call control
 * needs the default-dialer role plus an InCallService, which this build does not
 * include, so the screen says so instead of offering dead buttons.
 */
@Composable
fun PhoneScreen(
    container: AppContainer,
    initialNumber: String? = null,
    onConsumed: () -> Unit = {},
) {
    var number by remember { mutableStateOf(initialNumber.orEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var history by remember { mutableStateOf<List<CallEntity>>(emptyList()) }

    androidx.compose.runtime.LaunchedEffect(initialNumber) {
        if (initialNumber != null) {
            number = initialNumber
            onConsumed()
        }
        history = container.database.telephony().calls(50, 0)
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.nav_phone), style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = number,
            onValueChange = { number = it },
            label = { Text(stringResource(R.string.phone_number)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                scope.launch {
                    when (val result = container.calls.dial(number, null)) {
                        is ApiResult.Success -> message = "Call started."
                        is ApiResult.Failure -> message = result.error.message
                    }
                }
            },
            enabled = number.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.phone_dial)) }

        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }

        Card {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.phone_history), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (com.opensim.gateway.app.telephony.CallRegistry.isAvailable) {
                        "Answer, hold, resume, hang up and DTMF are available through the in-call screen."
                    } else {
                        "In-call controls need the default dialer role. Grant it in Android settings; until then " +
                            "the API returns 501 capability_unsupported instead of pretending."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(history, key = { it.id }) { call ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(call.address, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${call.direction} · ${call.outcome} · ${call.durationSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}
