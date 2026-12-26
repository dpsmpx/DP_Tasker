package com.dpsmpx.dptasker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.R

private const val SOURCE = "https://github.com/dpsmpx/DP_Tasker"

/** «О программе»: версия, лицензия, исходный код, компоненты и конфиденциальность. */
@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    var license by rememberSaveable { mutableStateOf(false) }
    if (license) {
        BackHandler { license = false }
        val parts = remember { context.assets.open("LICENSE").bufferedReader().use { it.readText() }.split("\n\n") }
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            items(parts) { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp)) }
        }
        return
    }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.ic_launcher), contentDescription = null, modifier = Modifier.size(72.dp))
                Text("DP Tasker", style = MaterialTheme.typography.headlineSmall)
                Text("Версия $version")
            }
        }
        Card(Modifier.fillMaxWidth()) {
            AboutRow("Лицензия", "GNU GPL 3.0 · открыть текст") { license = true }
            AboutRow("Исходный код", "github.com/dpsmpx/DP_Tasker") { links.openUri(SOURCE) }
            AboutRow("Автор", "dpsmpx") { links.openUri("https://github.com/dpsmpx") }
            AboutRow("Компоненты", "Kotlin, Jetpack Compose, AndroidX, Room · Apache 2.0", null)
        }
        Text("Конфиденциальность", style = MaterialTheme.typography.titleSmall)
        Card(Modifier.fillMaxWidth()) {
            Text(
                "У приложения нет доступа в интернет, оно ничего не собирает. Задачи и цели хранятся на телефоне; " +
                    "системное резервное копирование Android может сохранять их в вашем аккаунте Google. " +
                    "Автокопия пишется только в выбранную вами папку.",
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun AboutRow(title: String, text: String, onClick: (() -> Unit)?) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(text) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}
