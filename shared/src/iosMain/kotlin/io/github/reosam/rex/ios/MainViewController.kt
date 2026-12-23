package io.github.reosam.rex.ios

import androidx.compose.ui.window.ComposeUIViewController
import io.github.reosam.rex.App
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ChosenFolder
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FilesAppFolder
import io.github.reosam.rex.data.IosCrashLog
import io.github.reosam.rex.data.KeychainSecretStore
import io.github.reosam.rex.data.installCrashHandler
import io.github.reosam.rex.data.iosDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.Foundation.NSBundle
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIDevice
import platform.UIKit.UIViewController
import platform.posix.uname
import platform.posix.utsname

/**
 * The iPhone app's one screen: the shared [App] in a Compose view controller, inside [RexHostController],
 * which sets the status bar. The Swift entry point (iosApp) shows it. Called once, when the window opens.
 */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    // CI's simulator check of the reader (debug builds only): a sample post, and nothing else of the app
    if (readerCheckRequested()) return RexHostController(ComposeUIViewController { ReaderCheck() })
    val rex = IosApp.rex
    lateinit var host: RexHostController
    val platform = IosPlatform(rex, IosApp.background) { host }
    host = RexHostController(ComposeUIViewController { App(rex, platform) })
    // CI's simulator check of listening (debug builds only)
    if (listenCheckRequested()) runListenCheck(rex, platform.listen)
    // Opening the app (or coming back to it) syncs when the last sync is over 15 minutes old, as on Android.
    // On iPhone this is where most new posts come from: iOS runs the background refresh only now and then.
    NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidBecomeActiveNotification, null,
        NSOperationQueue.mainQueue) { _ ->
        IosApp.background.launch {
            // The weekly copy of the settings, when it is on and a week old: iOS has nothing that would run it by date
            runCatching { rex.weeklyCopy.writeIfDue() }
            // What other devices shared meanwhile
            rex.weeklyCopy.share()
            NetworkWatch.awaitFirstAnswer()
            runCatching { rex.syncIfStale() }
        }
    }
    IosApp.background.launch { rex.followSharing() }
    // Leaving the app shares what changed here just now, and asks iOS for the next background refresh (BackgroundRefresh.kt)
    val refresh = IosApp.refresh
    NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidEnterBackgroundNotification, null,
        NSOperationQueue.mainQueue) { _ ->
        refresh.schedule()
        IosApp.background.launchFinishingInBackground("Share settings") { rex.weeklyCopy.share() }
    }
    return host
}

/** The app's one [RexApp], its crash log and its background work, made on first use. */
internal object IosApp {
    /** The version as Android names it (0.1.0-dev.57, or 0.5.0 on a release), from Info.plist. */
    val version: String = info("RexVersionName") ?: info("CFBundleShortVersionString") ?: "dev"
    private val build: String = info("CFBundleVersion") ?: "0"

    val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val rex: RexApp by lazy {
        // First, so a crash anywhere after this is saved for Settings → Crash reports
        val crashes = IosCrashLog()
        installCrashHandler(crashes, CrashInfo(
            appVersion = "$version ($build)",
            androidVersion = "iOS ${UIDevice.currentDevice.systemVersion}",
            deviceModel = machine(),
        ))
        NetworkWatch.start()
        RexApp(iosDatabase(), KeychainSecretStore(), crashReports = crashes, appVersion = version,
            onMobileData = { NetworkWatch.expensive }, copyFolders = { if (ChosenFolder.isAt(it)) ChosenFolder() else FilesAppFolder() })
    }

    /**
     * The background refresh, following the app from first use: from the window opening, or from iOS
     * starting Rex in the background to run it.
     */
    val refresh: BackgroundRefresh by lazy {
        BackgroundRefresh(rex, background, SystemRefreshScheduler, networkReady = { NetworkWatch.awaitFirstAnswer() })
            .also { it.follow() }
    }

    private fun info(key: String): String? =
        (NSBundle.mainBundle.objectForInfoDictionaryKey(key) as? String)?.takeIf { it.isNotBlank() }

    /** The model's code, such as iPhone15,2 (or arm64 on the simulator). */
    @OptIn(ExperimentalForeignApi::class)
    private fun machine(): String = memScoped {
        val name = alloc<utsname>()
        if (uname(name.ptr) == 0) name.machine.toKString() else UIDevice.currentDevice.model
    }
}
