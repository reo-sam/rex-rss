package io.github.reosam.rex.android

import android.app.Application
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FileCrashLog
import io.github.reosam.rex.data.androidDatabase
import io.github.reosam.rex.data.installCrashHandler
import androidx.media3.common.util.UnstableApi
import io.github.reosam.rex.android.listen.ListenHost
import io.github.reosam.rex.data.QueuedPost
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.ListenState
import io.github.reosam.rex.listen.SAMPLE_ENTRY
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

@UnstableApi
class RexApplication : Application(), ListenHost {
    lateinit var rex: RexApp
        private set

    /** For work that outlives the screen that started it. */
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after this is saved for Settings → Crash reports
        val crashes = FileCrashLog(File(filesDir, "crashes"))
        installCrashHandler(crashes, crashInfo())
        val connectivity = getSystemService(ConnectivityManager::class.java)
        rex = RexApp(
            androidDatabase(this), KeystoreSecretStore(this), crashReports = crashes,
            appVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "dev",
            onMobileData = { connectivity?.isActiveNetworkMetered == true },
            copyFolders = { DocumentCopyFolder(this, Uri.parse(it)) },
        )
        if (rex.signedIn.value) SyncScheduler.schedulePeriodic(this)
        if (rex.weeklyCopy.state.value != null) CopyScheduler.keep(this)
        background.launch { rex.followSharing() }
    }

    /** What a crash report says about the app and the phone: versions and model, nothing else. */
    private fun crashInfo(): CrashInfo {
        val pkg = packageManager.getPackageInfo(packageName, 0)
        return CrashInfo(
            appVersion = "${pkg.versionName} (${pkg.longVersionCode})",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
        )
    }

    val isDebuggable: Boolean get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    // Listening (M7): what the listening service needs from the app

    override val listenState: ListenState get() = rex.listening

    override val listenSettings: ListenSettings get() = rex.repo.listenSettings

    override fun speedChanged(speed: Float) {
        rex.repo.listenSettings = rex.repo.listenSettings.copy(speed = speed)
    }

    override fun listenPost(entryId: Long, full: Boolean?): ListenPost? = rex.speechScriptFor(entryId, full)

    override fun listened(entryId: Long, sentence: Int, full: Boolean) = rex.listened(entryId, sentence, full)

    override fun nextToListen(finished: Long?): Pair<ListenPost, Int>? = rex.nextToListen(finished)

    override fun resumeSentence(post: ListenPost): Int = rex.resumeSentence(post)

    override fun queuedPosts(): List<QueuedPost> = rex.listenQueue.value

    override fun latestPosts(): List<QueuedPost> = rex.repo.latestForListening(LATEST_FOR_LISTENING)

    override fun startedListening(entryId: Long) {
        rex.startedListening(entryId)
        if (entryId != SAMPLE_ENTRY) SyncScheduler.pushSoon(this)
    }
}

/** How many of the newest Front and Shelf posts Android Auto lists. */
private const val LATEST_FOR_LISTENING = 30

@get:androidx.annotation.OptIn(UnstableApi::class)
val android.content.Context.rex: RexApp get() = (applicationContext as RexApplication).rex
