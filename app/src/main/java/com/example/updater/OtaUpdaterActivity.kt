package com.example.updater

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.example.updater.ui.PowerOsUserTheme
import com.example.updater.ui.UserColors

class OtaUpdaterActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContent {
            PowerOsUserTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = UserColors.Obsidian
                ) {
                    OtaUpdaterScreen(onBack = { finish() })
                }
            }
        }
    }
}
