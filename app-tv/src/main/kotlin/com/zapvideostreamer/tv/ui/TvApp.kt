package com.zapvideostreamer.tv.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.darkColorScheme
import com.zapvideostreamer.tv.receiver.TvReceiverViewModel

@Suppress("FunctionNaming")
@Composable
fun TvApp() {
    val viewModel: TvReceiverViewModel = viewModel()
    val session by viewModel.session.collectAsStateWithLifecycle()
    var route by rememberSaveable { mutableStateOf("connection") }
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
            val activeSession = session
            if (activeSession != null) {
                PlayerScreen(viewModel = viewModel, session = activeSession)
            } else {
                when (route) {
                    "settings" ->
                        TvSettingsScreen(
                            viewModel = viewModel,
                            onBack = { route = "connection" },
                        )
                    else ->
                        ConnectionScreen(
                            viewModel = viewModel,
                            onOpenSettings = { route = "settings" },
                        )
                }
            }
        }
    }
}
