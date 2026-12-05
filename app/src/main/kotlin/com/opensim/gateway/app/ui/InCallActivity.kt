package com.opensim.gateway.app.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize

/**
 * In-call UI.
 *
 * Android shows this activity through the calling notification's full-screen
 * intent while OpenSIM Gateway holds the dialer role. It is not exported: only
 * the notification can start it.
 */
class InCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContent {
            OpenSimTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    InCallScreen(onClose = { finish() })
                }
            }
        }
    }
}
