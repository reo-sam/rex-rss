package io.github.reosam.rex.desktop

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.reosam.rex.APP_NAME
import io.github.reosam.rex.App

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = APP_NAME) {
        App()
    }
}
