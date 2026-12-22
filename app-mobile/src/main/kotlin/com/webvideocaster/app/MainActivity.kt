package com.webvideocaster.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.webvideocaster.app.shields.ShieldsScreen
import com.webvideocaster.app.ui.HomeScreen
import com.webvideocaster.app.ui.theme.WebVideoCasterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WebVideoCasterTheme {
                var showShields by rememberSaveable { mutableStateOf(false) }
                if (showShields) {
                    ShieldsScreen(onBack = { showShields = false })
                } else {
                    HomeScreen(onOpenShields = { showShields = true })
                }
            }
        }
    }
}
