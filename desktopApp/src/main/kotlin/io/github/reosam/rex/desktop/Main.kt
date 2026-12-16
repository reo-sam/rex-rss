package io.github.reosam.rex.desktop

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.reosam.rex.APP_NAME
import io.github.reosam.rex.App
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FileCrashLog
import io.github.reosam.rex.data.FileSecretStore
import io.github.reosam.rex.data.installCrashHandler
import io.github.reosam.rex.data.desktopConfigDir
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.ui.RexPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File
import java.net.URI

fun main() {
    val crashes = FileCrashLog(File(desktopConfigDir(), "crashes"))
    installCrashHandler(crashes, CrashInfo(
        appVersion = "desktop",
        androidVersion = "none (${System.getProperty("os.name")} ${System.getProperty("os.version")})",
        deviceModel = System.getProperty("os.arch").orEmpty(),
    ))
    val rex = RexApp(jvmDatabase(File(desktopConfigDir(), "rex.db").path), FileSecretStore(), crashReports = crashes)
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Sync on opening if the last one is over 15 minutes old, then hourly while the window is open
    background.launch {
        rex.syncIfStale()
        while (true) {
            delay(60 * 60 * 1000L)
            runCatching { rex.sync() }
        }
    }
    val platform = object : RexPlatform {
        override fun openUrl(url: String) {
            runCatching { Desktop.getDesktop().browse(URI(url)) }
        }

        override fun pushStatusSoon() {
            background.launch { runCatching { rex.pushOutbox() } }
        }
    }
    application {
        Window(onCloseRequest = ::exitApplication, title = APP_NAME, icon = windowIcon()) {
            App(rex, platform)
        }
    }
}

/** Rex's icon for the window and taskbar, drawn by tools/icon/make_icons.py. */
private fun windowIcon(): BitmapPainter? = Thread.currentThread().contextClassLoader.getResourceAsStream("rex.png")
    ?.use { BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(it.readAllBytes()).toComposeImageBitmap()) }
