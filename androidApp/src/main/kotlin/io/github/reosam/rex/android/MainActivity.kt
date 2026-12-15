package io.github.reosam.rex.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.reosam.rex.App
import io.github.reosam.rex.ui.rexColorScheme
import io.github.reosam.rex.ui.useDarkSystemBarIcons

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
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
            App()
        }
    }
}
