package com.dpsmpx.dptasker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import com.dpsmpx.dptasker.ui.QuickAddBar

/** Маленькое окно поверх рабочего стола для «+» на виджете. */
class QuickAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colors) {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Новая задача") },
                    text = { QuickAddBar(onAdded = { finish() }) },
                    confirmButton = {},
                )
            }
        }
    }
}
