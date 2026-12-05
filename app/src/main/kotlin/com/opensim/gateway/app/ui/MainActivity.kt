package com.opensim.gateway.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.OpenSimApplication
import com.opensim.gateway.app.R
import com.opensim.gateway.app.service.WorkScheduler

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as OpenSimApplication).container
        WorkScheduler.schedule(this)
        setContent {
            OpenSimTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot(container)
                }
            }
        }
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
private fun AppRoot(container: AppContainer) {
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
        true -> MainScaffold(container)
    }
}

@Composable
private fun MainScaffold(container: AppContainer) {
    var tab by remember { mutableStateOf(Tab.Home) }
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
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.Home -> HomeScreen(container, onOpenGateway = { tab = Tab.Gateway })
                Tab.Messages -> MessagesScreen(container)
                Tab.Phone -> PhoneScreen(container)
                Tab.Gateway -> GatewayScreen(container)
                Tab.Settings -> SettingsScreen(container)
            }
        }
    }
}
