package io.github.reosam.rex.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import io.github.reosam.rex.App
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.rexColorScheme
import io.github.reosam.rex.ui.useDarkSystemBarIcons

class MainActivity : ComponentActivity() {
    private val platform = object : RexPlatform {
        override fun openUrl(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun share(title: String, url: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TITLE, title)
            }
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun shareText(subject: String, text: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TITLE, subject)
            }
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override val isDebugBuild: Boolean get() = (application as RexApplication).isDebuggable

        override fun onSignedIn() = SyncScheduler.schedulePeriodic(applicationContext)
        override fun onSignedOut() = SyncScheduler.cancelAll(applicationContext)
        override fun pushStatusSoon() = SyncScheduler.pushSoon(applicationContext)
    }

    override fun onStart() {
        super.onStart()
        // Opening the app syncs when the last sync is over 15 minutes old
        val rex = applicationContext.rex
        lifecycleScope.launch { rex.syncIfStale() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val rex = applicationContext.rex
        setContent {
            val dark = isSystemInDarkTheme()
            val view = LocalView.current
            // Bar icons follow the colour scheme the app actually draws, not a separate guess
            SideEffect {
                val darkIcons = useDarkSystemBarIcons(rexColorScheme(dark).background)
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = darkIcons
                    isAppearanceLightNavigationBars = darkIcons
                }
            }
            App(rex, platform)
        }
    }
}
