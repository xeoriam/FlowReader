package com.flowreader.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Text
import com.flowreader.app.navigation.AppNavHost
import com.flowreader.app.ui.theme.FlowReaderTheme

/**
 * Single Activity for the whole app. Navigation is handled by
 * Navigation Compose (see navigation/AppNavHost.kt).
 *
 * No orientation lock: the Activity recreates on rotation and
 * ViewModels retain reading state across the change.
 *
 * Crash hardening (v1.2): if the first composition throws synchronously
 * (e.g. a corrupt theme / nav state), the process used to die with no
 * recourse. Now the failure is logged and a plain fallback screen is
 * shown instead, so the user sees what happened rather than a flash
 * back to the launcher. If even the fallback fails, the exception is
 * rethrown — a broken Activity cannot be faked into working.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            enableEdgeToEdge()
            setContent {
                FlowReaderTheme {
                    AppNavHost()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start UI; showing fallback screen", e)
            CrashContext.note("main: UI start failed ${e.javaClass.simpleName}")
            runCatching {
                setContent {
                    Text("FlowReader 无法启动，请重启应用。FlowReader failed to start — please restart the app.")
                }
            }.getOrElse { throw e }
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
