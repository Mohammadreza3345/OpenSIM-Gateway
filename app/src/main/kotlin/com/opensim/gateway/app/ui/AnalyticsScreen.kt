package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.core.models.MessageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Local analytics.
 *
 * Counts come from the gateway's own tables only; no analytics service, no
 * telemetry and no network call is involved.
 */
@Composable
fun AnalyticsScreen(container: AppContainer) {
    var incoming24h by remember { mutableStateOf(0) }
    var outgoing24h by remember { mutableStateOf(0) }
    var delivered24h by remember { mutableStateOf(0) }
    var failedTotal by remember { mutableStateOf(0) }
    var unknownTotal by remember { mutableStateOf(0) }
    var totalMessages by remember { mutableStateOf(0) }
    var calls by remember { mutableStateOf(0) }
    var callSeconds by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis() - 86_400_000
            incoming24h = runCatching { container.database.messages().countSince("INCOMING", since) }.getOrDefault(0)
            outgoing24h = runCatching { container.database.messages().countSince("OUTGOING", since) }.getOrDefault(0)
            delivered24h = runCatching {
                container.database.messages().countStatusSince(MessageStatus.DELIVERED.name, since)
            }.getOrDefault(0)
            failedTotal = runCatching {
                container.database.messages().countByStatus(MessageStatus.FAILED.name)
            }.getOrDefault(0)
            unknownTotal = runCatching {
                container.database.messages().countByStatus(MessageStatus.SEND_OUTCOME_UNKNOWN.name)
            }.getOrDefault(0)
            totalMessages = runCatching { container.database.messages().countAll() }.getOrDefault(0)
            val history = runCatching { container.database.telephony().calls(500, 0) }.getOrDefault(emptyList())
            calls = history.size
            callSeconds = history.sumOf { it.durationSeconds }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Analytics", style = MaterialTheme.typography.headlineSmall)
        Metric("Incoming SMS (24h)", incoming24h.toString())
        Metric("Outgoing SMS (24h)", outgoing24h.toString())
        Metric("Delivered (24h)", delivered24h.toString())
        Metric("Failed (all time)", failedTotal.toString())
        Metric("Outcome unknown (all time)", unknownTotal.toString())
        Metric(
            "Delivery rate (24h)",
            if (outgoing24h == 0) "—" else "${(delivered24h * 100 / outgoing24h)}%",
        )
        Metric("Messages stored", totalMessages.toString())
        Metric("Calls in history", calls.toString())
        Metric("Call minutes recorded", (callSeconds / 60).toString())
        Text(
            "Delivery rate is only the share of sends that received a carrier delivery report. " +
                "A missing report is never counted as delivered.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.headlineSmall)
        }
    }
}
