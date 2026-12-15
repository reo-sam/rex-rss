package io.github.reosam.rex

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The app's name, shown as the title of Home and of the desktop window. */
const val APP_NAME = "Rex"

/** Home screen. Empty in M0; M1 fills it with blogs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text(APP_NAME) }) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding))
        }
    }
}
