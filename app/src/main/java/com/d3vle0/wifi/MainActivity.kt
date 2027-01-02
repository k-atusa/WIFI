package com.d3vle0.wifi

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.d3vle0.wifi.service.AndroidSessionServiceController
import com.d3vle0.wifi.ui.navigation.RootViewModel
import com.d3vle0.wifi.ui.navigation.SessionTab
import com.d3vle0.wifi.ui.navigation.WifiNavHost
import com.d3vle0.wifi.ui.theme.WifiTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val rootViewModel: RootViewModel by viewModels()
    private var requestedTab by mutableStateOf<SessionTab?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        parseIntentNavigation(intent)

        setContent {
            val rootState by rootViewModel.rootState.collectAsStateWithLifecycle()
            WifiTheme(
                themeMode = rootState.themeMode,
                dynamicColor = rootState.dynamicColor
            ) {
                WifiNavHost(
                    rootState = rootState,
                    requestedSessionTab = requestedTab,
                    onConsumedRequestedTab = { requestedTab = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntentNavigation(intent)
    }

    private fun parseIntentNavigation(intent: Intent?) {
        when (intent?.getStringExtra(AndroidSessionServiceController.EXTRA_NAVIGATE_TAB)) {
            "files" -> requestedTab = SessionTab.FILES
            "participants" -> requestedTab = SessionTab.PARTICIPANTS
            "chat" -> requestedTab = SessionTab.CHAT
        }
    }
}
