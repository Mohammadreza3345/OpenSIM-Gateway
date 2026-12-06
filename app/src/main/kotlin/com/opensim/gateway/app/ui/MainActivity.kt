package com.opensim.gateway.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.OpenSimApplication
import com.opensim.gateway.app.R
import com.opensim.gateway.app.service.WorkScheduler

class MainActivity : ComponentActivity() {

    /**
     * A `tel:` URI arrives from `ACTION_DIAL`/`ACTION_VIEW` while this app holds
     * the dialer role. It only pre-fills the dialer; nothing is called without
     * the owner pressing the button.
     */
    private var pendingDial by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as OpenSimApplication).container
        WorkScheduler.schedule(this)
        pendingDial = dialNumberFrom(intent)
        setContent {
            OpenSimTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot(
                        container = container,
                        pendingDial = pendingDial,
                        onDialConsumed = { pendingDial = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDial = dialNumberFrom(intent)
    }

    private fun dialNumberFrom(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (!data.scheme.equals("tel", ignoreCase = true)) return null
        return data.schemeSpecificPart?.trim()?.takeIf { it.isNotEmpty() }
    }
}

private enum class Tab(val labelRes: Int, val icon: ImageVector) {
    Home(R.string.nav_home, Icons.Filled.Home),
    Messages(R.string.nav_messages, Icons.Filled.Message),
    Phone(R.string.nav_phone, Icons.Filled.Phone),
    Gateway(R.string.nav_gateway, Icons.Filled.Router),
    Settings(R.string.nav_settings, Icons.Filled.Settings),
}

@Composable
private fun AppRoot(container: AppContainer, pendingDial: String?, onDialConsumed: () -> Unit) {
    var onboarded by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        onboarded = container.setting(AppContainer.KEY_ONBOARDED) == "true"
    }
    when (onboarded) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        false -> OnboardingScreen(
            container = container,
            onFinished = { onboarded = true },
        )
        true -> MainScaffold(container, pendingDial, onDialConsumed)
    }
}

@Composable
private fun MainScaffold(container: AppContainer, pendingDial: String?, onDialConsumed: () -> Unit) {
    var tab by remember { mutableStateOf(if (pendingDial != null) Tab.Phone else Tab.Home) }
    var sandbox by remember { mutableStateOf(false) }
    // Re-read on tab change so the banner follows the Settings toggle.
    LaunchedEffect(tab) { sandbox = container.isSandboxMode() }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Icon(entry.icon, contentDescription = stringResource(entry.labelRes)) },
                        label = { Text(stringResource(entry.labelRes)) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (sandbox) {
                // Persistent and impossible to miss: nothing here is real.
                Text(
                    text = "SANDBOX MODE — no real SMS or calls are sent",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.tertiaryContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f)) {
                when (tab) {
                    Tab.Home -> HomeScreen(container, onOpenGateway = { tab = Tab.Gateway })
                    Tab.Messages -> MessagesScreen(container, initialRecipient = pendingDial, onRecipientConsumed = onDialConsumed)
                    Tab.Phone -> PhoneScreen(container, initialNumber = pendingDial, onConsumed = onDialConsumed)
                    Tab.Gateway -> GatewayScreen(container)
                    Tab.Settings -> SettingsScreen(container)
                }
            }
        }
    }
}
