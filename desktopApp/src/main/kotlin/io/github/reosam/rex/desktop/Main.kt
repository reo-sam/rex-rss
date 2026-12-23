package io.github.reosam.rex.desktop

import java.awt.Frame
import java.awt.FileDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.reosam.rex.APP_NAME
import io.github.reosam.rex.App
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FileCopyFolder
import io.github.reosam.rex.data.FileCrashLog
import io.github.reosam.rex.data.FileSecretStore
import io.github.reosam.rex.data.installCrashHandler
import io.github.reosam.rex.data.desktopConfigDir
import io.github.reosam.rex.data.documentsDir
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.ui.DesktopKeys
import io.github.reosam.rex.ui.FileKind
import io.github.reosam.rex.ui.LocalPictureStore
import io.github.reosam.rex.ui.PictureStore
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.WeeklyCopyControls
import io.github.reosam.rex.ui.WindowShape
import io.github.reosam.rex.ui.desktopCacheDir
import io.github.reosam.rex.ui.desktopLicenceText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.UIManager
import kotlin.math.roundToInt
import kotlin.system.exitProcess

fun main() {
    // The installed app's launcher says its version; run from the build, it's a test copy
    val version = System.getProperty("jpackage.app-version") ?: "dev"
    val crashes = FileCrashLog(File(desktopConfigDir(), "crashes"))
    installCrashHandler(crashes, CrashInfo(
        appVersion = version,
        androidVersion = "none (${System.getProperty("os.name")} ${System.getProperty("os.version")})",
        deviceModel = System.getProperty("os.arch").orEmpty(),
    ))
    val rex = RexApp(jvmDatabase(File(desktopConfigDir(), "rex.db").path), FileSecretStore(), crashReports = crashes,
        appVersion = version, copyFolders = { FileCopyFolder(File(it)) })
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Sync on opening if the last one is over 15 minutes old, then hourly while the window is open. In
    // phone-only mode a sync is the fetch: each blog that's due is fetched from its own site. The weekly copy of
    // the settings, when it is on, is written at the same times once the last is a week old
    background.launch {
        runCatching { rex.weeklyCopy.writeIfDue() }
        rex.syncIfStale()
        while (true) {
            delay(60 * 60 * 1000L)
            runCatching { rex.weeklyCopy.writeIfDue() }
            runCatching { rex.sync() }
        }
    }
    background.launch { rex.followSharing() }
    val pictures = PictureStore(File(desktopCacheDir(), "pictures"))
    val platform = object : RexPlatform {
        // The pictures kept from the blogs go with them
        override fun onSignedOut() {
            background.launch { pictures.clear() }
        }

        override fun openUrl(url: String) {
            runCatching { Desktop.getDesktop().browse(URI(url)) }
        }

        override fun pushStatusSoon() {
            background.launch { runCatching { rex.pushOutbox() } }
        }

        override val copyLink: (String) -> Boolean = ::copy

        override fun licenceText(path: String): String? = desktopLicenceText(path)

        // Phone-only mode works here too: the same first screen, worded for a computer, fetching each blog
        // while the window is open (the loop above); there's no mobile data to save
        override val deviceName: String get() = "computer"

        override val hasMobileData: Boolean get() = false

        override val refreshHint: String get() = "use Sync now in Settings"
        override val postMenuHint: String get() = "right-click"

        override val canUseFiles: Boolean get() = true

        override val weeklyCopy = object : WeeklyCopyControls {
            override fun start() {
                val folder = chooseCopyFolder(rex.weeklyCopy.state.value?.folder?.let(::File)) ?: return
                background.launch {
                    rex.weeklyCopy.start(folder.path, folder.path)
                    rex.shareSettings()
                }
            }

            override fun stop() = rex.weeklyCopy.stop()

            override fun startSharing() {
                background.launch { rex.startSharing() }
            }

            override fun stopSharing() = rex.weeklyCopy.stopSharing()

            override val sharedThrough: String get() = "It needs a folder that a sync tool of yours, such as OneDrive or " +
                "Syncthing, keeps in step between them; Rex moves no file itself."
        }

        override fun saveFile(fileName: String, text: String, kind: FileKind, done: (Boolean) -> Unit) {
            val dialog = FileDialog(null as Frame?, "Export ${kind.what}", FileDialog.SAVE).apply { file = fileName }
            dialog.isVisible = true
            val name = dialog.file ?: return done(false)
            done(runCatching { File(dialog.directory, name).writeText(text) }.isSuccess)
        }

        override fun openFile(kind: FileKind, done: (String?) -> Unit) {
            val dialog = FileDialog(null as Frame?, "Import ${kind.what}", FileDialog.LOAD).apply { file = "*.${kind.extension}" }
            dialog.isVisible = true
            val name = dialog.file ?: return done(null)
            done(runCatching { File(dialog.directory, name).readText() }.getOrNull())
        }
    }
    val shape = WindowShape.decode(rex.repo.value(WindowShape.KEY)).within(GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.size)
    application {
        val window = rememberWindowState(
            placement = if (shape.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            size = DpSize(shape.width.dp, shape.height.dp),
        )
        // The window opens next time at the size it has now, kept as it changes: Windows may end the app without closing it
        LaunchedEffect(window) {
            var kept = shape
            // As it stood last; null until it has opened, when the system may give it a few pixels more or less than asked,
            // which kept would add up from one start to the next
            var last: WindowShape? = null
            snapshotFlow { window.placement to window.size }.collectLatest { (placement, size) ->
                val next = when (placement) {
                    WindowPlacement.Floating -> WindowShape(size.width.value.roundToInt(), size.height.value.roundToInt())
                    // The size it goes back to stays what it was
                    WindowPlacement.Maximized -> kept.copy(maximized = true)
                    WindowPlacement.Fullscreen -> return@collectLatest
                }
                // Once it has settled, not at every step of a drag
                delay(if (last == null) 1_000 else 300)
                if (last != null && next != last) {
                    kept = next
                    rex.repo.putValue(WindowShape.KEY, next.encode())
                }
                last = next
            }
        }
        // Closing first puts what changed here into the shared file, out of sight and without waiting long for a slow drive
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(closing) {
            if (!closing) return@LaunchedEffect
            withTimeoutOrNull(5_000) { background.launch { rex.weeklyCopy.share() }.join() }
            exitApplication()
        }
        Window(onCloseRequest = { closing = true }, visible = !closing, state = window, title = APP_NAME, icon = windowIcon(),
            onPreviewKeyEvent = DesktopKeys::preview, onKeyEvent = DesktopKeys::handle) {
            // Coming back to Rex takes in what other devices shared meanwhile; leaving it shares what changed here
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(focused) {
                background.launch { if (focused) rex.shareSettings() else rex.weeklyCopy.share() }
            }
            CompositionLocalProvider(LocalPictureStore provides pictures) { App(rex, platform) }
        }
    }
    // The window is closed and the shared file written: end here, or a thread an HTTP client or a library left
    // running keeps Rex alive with no window, still fetching on its timers
    exitProcess(0)
}

/**
 * Asks for the weekly copy's folder in Java's folder chooser, drawn as the system's: the file dialogs above can't
 * choose one. It opens on the folder in use, [current], or on Documents/Rex, which is made for the chooser to
 * offer and taken away again if it isn't the one chosen.
 */
private fun chooseCopyFolder(current: File?): File? {
    val suggested = current?.takeIf { it.isDirectory } ?: File(documentsDir(), "Rex")
    val made = !suggested.exists() && suggested.mkdirs()
    val look = UIManager.getLookAndFeel()
    val chosen = try {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val chooser = JFileChooser(suggested.parentFile).apply {
            dialogTitle = "Folder for the weekly copy"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            selectedFile = suggested
        }
        val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        if (chooser.showDialog(window, "Use this folder") == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    } finally {
        runCatching { UIManager.setLookAndFeel(look) }
    }
    // Only an empty folder can be deleted this way
    if (made && chosen != suggested) suggested.delete()
    // A name typed for a folder that isn't there yet
    chosen?.mkdirs()
    return chosen
}

/** Puts [text] on the clipboard: false if another program holds it for longer than a moment, as Windows lets one do. */
private fun copy(text: String): Boolean {
    repeat(5) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
            .onSuccess { return true }
        Thread.sleep(20)
    }
    return false
}

/** Rex's icon for the window and taskbar, drawn by tools/icon/make_icons.py. */
private fun windowIcon(): BitmapPainter? = Thread.currentThread().contextClassLoader.getResourceAsStream("rex.png")
    ?.use { BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(it.readAllBytes()).toComposeImageBitmap()) }
