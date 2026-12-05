package com.opensim.gateway.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.opensim.gateway.core.database.ConversationEntity
import com.opensim.gateway.core.database.MessageEntity
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Conversations and the composer.
 *
 * The list is the gateway's own store; the platform provider remains the source
 * of truth for messages the owner sent from another app, and `/api/v1/sms/inbox`
 * reads that provider directly.
 */
@Composable
fun MessagesScreen(
    container: AppContainer,
    initialRecipient: String? = null,
    onRecipientConsumed: () -> Unit = {},
) {
    var selected by remember { mutableStateOf<ConversationEntity?>(null) }
    var showComposer by remember { mutableStateOf(initialRecipient != null) }
    var composerRecipient by remember { mutableStateOf(initialRecipient.orEmpty()) }
    val conversations by container.database.conversations().observeAll()
        .collectAsState(initial = emptyList())

    LaunchedEffect(initialRecipient) {
        if (initialRecipient != null) {
            showComposer = true
            composerRecipient = initialRecipient
            onRecipientConsumed()
        }
    }

    if (selected != null) {
        ConversationDetail(container, selected!!) { selected = null }
    } else {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.nav_messages), style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { showComposer = true }) { Text(stringResource(R.string.messages_new)) }
            }
            if (conversations.isEmpty()) {
                Text(
                    stringResource(R.string.messages_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 24.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) {
                    items(conversations, key = { it.id }) { conversation ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { selected = conversation },
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        conversation.displayName ?: conversation.address,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        formatRelative(conversation.lastMessageAt),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                Text(
                                    conversation.lastMessagePreview.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                if (conversation.unreadCount > 0) {
                                    Text(
                                        "${conversation.unreadCount} unread",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showComposer) {
        ComposerDialog(container, composerRecipient) {
            showComposer = false
            composerRecipient = ""
        }
    }
}

@Composable
private fun ConversationDetail(
    container: AppContainer,
    conversation: ConversationEntity,
    onBack: () -> Unit,
) {
    val messages by container.database.messages().observeConversation(conversation.id)
        .collectAsState(initial = emptyList())
    var body by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val segments = remember(body) { container.smsSender.estimateSegments(body) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
            Text(
                conversation.displayName ?: conversation.address,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        LazyColumn(modifier = Modifier.weight(1f).padding(vertical = 12.dp)) {
            items(messages, key = { it.id }) { message -> MessageBubble(message) }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text(stringResource(R.string.messages_body)) },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            )
            Button(
                onClick = {
                    scope.launch {
                        when (val result = container.queue.enqueue(
                            to = conversation.address,
                            body = body,
                            subscriptionId = conversation.preferredSubscriptionId,
                            reference = null,
                            idempotencyKey = null,
                        )) {
                            is ApiResult.Success -> {
                                body = ""
                                error = null
                            }
                            is ApiResult.Failure -> error = result.error.message
                        }
                    }
                },
                enabled = body.isNotBlank(),
                modifier = Modifier.padding(start = 8.dp),
            ) { Text(stringResource(R.string.action_send)) }
        }
        Text(
            stringResource(R.string.messages_segments, body.length, segments),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun MessageBubble(message: MessageEntity) {
    val outgoing = message.direction == "OUTGOING"
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .background(
                    if (outgoing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    MaterialTheme.shapes.medium,
                )
                .padding(10.dp),
        ) {
            Text(message.body, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${message.status} · ${formatRelative(message.createdAt)}",
                style = MaterialTheme.typography.labelSmall,
            )
            message.errorMessage?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ComposerDialog(container: AppContainer, initialTo: String, onDismiss: () -> Unit) {
    var to by remember { mutableStateOf(initialTo) }
    var body by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.messages_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = to,
                    onValueChange = { to = it },
                    label = { Text(stringResource(R.string.messages_to)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(R.string.messages_body)) },
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        when (val result = container.queue.enqueue(to, body, null, null, null)) {
                            is ApiResult.Success -> onDismiss()
                            is ApiResult.Failure -> error = result.error.message
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_send)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun formatRelative(epochMillis: Long): String =
    DateUtils.getRelativeTimeSpanString(
        epochMillis,
        System.currentTimeMillis(),
        TimeUnit.MINUTES.toMillis(1),
    ).toString()
