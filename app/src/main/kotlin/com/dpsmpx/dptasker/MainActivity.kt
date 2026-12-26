package com.dpsmpx.dptasker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import com.dpsmpx.dptasker.ui.AppRoot

class MainActivity : ComponentActivity() {
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val graph = TaskerApp.graph(this)
        persistLater { graph.repository.rescheduleAll() }
        setContent {
            val context = LocalContext.current
            val prefs by graph.settings.state.collectAsStateWithLifecycle()
            val dark = when (prefs.theme) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            var colors = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            val seed = listOf(0xFF2E7D5B, 0xFF2962C9, 0xFF7B4FC9, 0xFFB85A0A).getOrNull(prefs.accent - 1)
            if (seed != null) {
                val main = if (dark) lerp(Color(seed), Color.White, 0.45f) else Color(seed)
                val soft = lerp(Color(seed), if (dark) Color.Black else Color.White, if (dark) 0.45f else 0.8f)
                val onSoft = if (dark) Color.White else Color.Black
                colors = colors.copy(
                    primary = main,
                    onPrimary = if (dark) Color.Black else Color.White,
                    primaryContainer = soft,
                    onPrimaryContainer = onSoft,
                    secondaryContainer = soft,
                    onSecondaryContainer = onSoft,
                )
            }
            MaterialTheme(colorScheme = colors) { AppRoot() }
        }
    }

    /** Уходим с экрана — обновить сегодняшнюю автокопию. */
    override fun onStop() {
        super.onStop()
        val graph = TaskerApp.graph(this)
        persistLater { graph.autoBackup.run() }
    }
}
