package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import io.github.reosam.rex.ios.currentHost

/** The status bar's text follows the colours the app actually draws, as on Android. */
@Composable
actual fun SystemBarsEffect(background: Color) {
    SideEffect { currentHost?.darkStatusBar = useDarkSystemBarIcons(background) }
}
