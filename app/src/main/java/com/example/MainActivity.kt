package com.example

import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import com.example.core.receiver.OtaSyncReceiver
import com.example.updater.ui.PowerOsPortalScreen
import com.example.updater.ui.PowerOsUserTheme
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val syncReceiver = OtaSyncReceiver()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // Dynamic registration for instant inter-app sync with Power OS Admin
        val syncFilter = IntentFilter(OtaSyncReceiver.ACTION_OTA_SYNC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(syncReceiver, syncFilter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(syncReceiver, syncFilter)
        }

        viewModel.updateDisplayMetrics(detectDisplayRefreshRate())
        viewModel.restorePersistedState(applicationContext)
        viewModel.checkForUpdates(applicationContext)
        viewModel.startRealtimePolling(applicationContext)
        viewModel.updateLifecycleState("Created")

        setContent {
            PowerOsUserTheme {
                PowerOsPortalScreen(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.updateLifecycleState("Resumed")
    }

    override fun onPause() {
        super.onPause()
        viewModel.updateLifecycleState("Paused")
        viewModel.saveCurrentState(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(syncReceiver)
        } catch (_: Exception) {}
    }

    private fun detectDisplayRefreshRate(): Float {
        return try {
            val d = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                (getSystemService(WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
            }
            d?.supportedModes?.maxByOrNull { it.refreshRate }?.refreshRate ?: d?.refreshRate ?: 60.0f
        } catch (_: Exception) {
            60.0f
        }
    }
}
