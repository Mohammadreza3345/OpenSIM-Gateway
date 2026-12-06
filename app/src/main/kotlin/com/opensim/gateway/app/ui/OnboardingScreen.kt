package com.opensim.gateway.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opensim.gateway.app.AppContainer
import com.opensim.gateway.app.R
import kotlinx.coroutines.launch

/**
 * Onboarding. Permissions and roles are requested only when the user presses
 * the corresponding button, and denials are reported rather than hidden.
 */
@Composable
fun OnboardingScreen(container: AppContainer, onFinished: () -> Unit) {
    var step by remember { mutableStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var passwordConfirm by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val denied = results.filterValues { !it }.keys
        message = if (denied.isEmpty()) {
            "All requested permissions were granted."
        } else {
            "Still missing: ${denied.joinToString { it.substringAfterLast('.') }}"
        }
    }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        message = "Role status is re-checked on the Home screen."
    }

    val steps = 5
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodyMedium)
        Text("Step ${step + 1} of $steps", style = MaterialTheme.typography.labelMedium)

        when (step) {
            0 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_welcome_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.onboarding_welcome_body))
                    Text(
                        "OpenSIM Gateway is free software. It needs no account, no cloud and no subscription. " +
                            "It can run standalone, or expose its server to your local network with authentication.",
                    )
                }
            }

            1 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_mode_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Standalone: the web panel and API are reachable only from this device (127.0.0.1). " +
                            "Local network: other devices on your Wi-Fi can connect, but every request still needs an API key or the administrator password.",
                    )
                    Text(
                        "Remote access through a relay is an optional, separate component and is not enabled by this build.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            2 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_permissions_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        "These permissions enable real SMS and calls. They are optional: you can skip this " +
                            "step and still use Sandbox Mode, the embedded server, the web panel and the API. " +
                            "Contact access is used only for the contact list you see in the app.",
                    )
                    Button(onClick = {
                        permissionLauncher.launch(container.roleHelper.missingPermissions().toTypedArray())
                    }) { Text(stringResource(R.string.action_grant)) }
                    val missing = container.roleHelper.missingPermissions()
                    Text(
                        if (missing.isEmpty()) "All runtime permissions are granted." else
                            "Missing: ${missing.joinToString { it.substringAfterLast('.') }}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            3 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_roles_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Making OpenSIM Gateway the default SMS app lets it receive and store messages directly. " +
                            "This is optional: the gateway can still send SMS without the role.",
                    )
                    OutlinedButton(onClick = {
                        val intent = container.roleHelper.smsRoleIntent()
                        if (intent != null) roleLauncher.launch(intent) else message = "This device does not support role requests."
                    }) { Text(stringResource(R.string.action_set_default)) }
                    Text(
                        "Default dialer role and full in-call control are not implemented yet; the app reports that honestly.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            4 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_security_title), style = MaterialTheme.typography.titleLarge)
                    Text("There is no default password. Choose one of at least 10 characters.")
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = passwordConfirm,
                        onValueChange = { passwordConfirm = it },
                        label = { Text("Repeat password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (password != passwordConfirm) {
                                message = "The passwords do not match."
                                return@Button
                            }
                            scope.launch {
                                when (val result = container.auth.createAdministrator(password.toCharArray())) {
                                    is com.opensim.gateway.core.common.ApiResult.Success -> {
                                        password = ""
                                        passwordConfirm = ""
                                        step = 5
                                        message = null
                                    }
                                    is com.opensim.gateway.core.common.ApiResult.Failure ->
                                        message = result.error.message
                                }
                            }
                        },
                        enabled = password.length >= 10,
                    ) { Text("Create administrator") }
                }
            }

            5 -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_done_title), style = MaterialTheme.typography.titleLarge)
                    Text("Next: open the Gateway tab, start the server and create an API key for your integration.")
                    Button(onClick = {
                        scope.launch {
                            container.putSetting(AppContainer.KEY_ONBOARDED, "true")
                            onFinished()
                        }
                    }) { Text(stringResource(R.string.action_finish)) }
                }
            }
        }

        if (message != null) {
            Text(message!!, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(8.dp))
        NavigationRow(
            onBack = { if (step > 0) step -= 1 },
            onNext = { if (step < 4) step += 1 },
            enableBack = step > 0 && step < 5,
            enableNext = step <= 3,
        )
    }
}

@Composable
private fun NavigationRow(
    onBack: () -> Unit,
    onNext: () -> Unit,
    enableBack: Boolean,
    enableNext: Boolean,
) {
    androidx.compose.foundation.layout.Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedButton(onClick = onBack, enabled = enableBack, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.action_back))
        }
        Button(onClick = onNext, enabled = enableNext, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.action_continue))
        }
    }
}
