package com.flowreader.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.flowreader.app.navigation.AppNavHost
import com.flowreader.app.ui.theme.FlowReaderTheme

/**
 * Single Activity for the whole app. Navigation is handled by
 * Navigation Compose (see navigation/AppNavHost.kt).
 *
 * No orientation lock: the Activity recreates on rotation and
 * ViewModels retain reading state across the change.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FlowReaderTheme {
                AppNavHost()
            }
        }
    }
}
