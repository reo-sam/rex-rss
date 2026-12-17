package io.github.reosam.rex.android

import android.app.Application
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.os.Build
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FileCrashLog
import io.github.reosam.rex.data.androidDatabase
import io.github.reosam.rex.data.installCrashHandler
import java.io.File

class RexApplication : Application() {
    lateinit var rex: RexApp
        private set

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
        )
        if (rex.signedIn.value) SyncScheduler.schedulePeriodic(this)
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
}

val android.content.Context.rex: RexApp get() = (applicationContext as RexApplication).rex
