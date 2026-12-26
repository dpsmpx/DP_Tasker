package com.dpsmpx.dptasker

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import com.dpsmpx.dptasker.model.QuickAdd
import com.dpsmpx.dptasker.ui.QuickAddBar

/** Маленькое окно для «+» на виджете и для «Поделиться → DP Tasker». */
class QuickAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Присланный текст подставляется в поле: перед добавлением его можно поправить.
        val shared = intent.takeIf { it.action == Intent.ACTION_SEND }?.let {
            QuickAdd.shared(it.getStringExtra(Intent.EXTRA_SUBJECT), it.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
        }
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colors) {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Новая задача") },
                    text = {
                        QuickAddBar(
                            initial = shared?.first.orEmpty(),
                            note = shared?.second.orEmpty(),
                            onAdded = {
                                Toast.makeText(context, "Задача добавлена", Toast.LENGTH_SHORT).show()
                                finish()
                            },
                        )
                    },
                    confirmButton = {},
                )
            }
        }
    }
}
