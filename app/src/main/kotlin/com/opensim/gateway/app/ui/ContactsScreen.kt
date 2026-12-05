package com.opensim.gateway.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.opensim.gateway.gateway.ContactRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Contacts backed by the platform address book through
 * [com.opensim.gateway.gateway.ContactsPort].
 *
 * The screen is read-only by design: creating a contact writes into the user's
 * shared address book, so that stays an explicit API action rather than a stray
 * tap. Tapping a contact starts a new message.
 */
@Composable
fun ContactsScreen(container: AppContainer, onCompose: (String) -> Unit) {
    var contacts by remember { mutableStateOf<List<ContactRecord>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        contacts = withContext(Dispatchers.IO) {
            if (container.contacts.canRead()) container.contacts.list(500, 0) else emptyList()
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Contacts", style = MaterialTheme.typography.headlineSmall)
        if (!container.contacts.canRead()) {
            Text(
                "READ_CONTACTS is not granted, so the address book is not readable here. " +
                    "The API returns the same explicit permission error.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val filtered = remember(contacts, query) {
            if (query.isBlank()) {
                contacts
            } else {
                contacts.filter { contact ->
                    contact.displayName.contains(query, ignoreCase = true) ||
                        contact.numbers.any { it.contains(query) }
                }
            }
        }
        Text("${filtered.size} contact(s)", style = MaterialTheme.typography.labelSmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(filtered, key = { it.id }) { contact ->
                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(contact.displayName, style = MaterialTheme.typography.titleSmall)
                            contact.numbers.take(2).forEach {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedButton(onClick = {
                            val number = contact.numbers.firstOrNull()
                            if (number == null) {
                                error = "This contact has no phone number."
                            } else {
                                onCompose(number)
                            }
                        }) { Text("Message") }
                    }
                }
            }
        }
    }
}
