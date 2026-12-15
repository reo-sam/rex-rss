package io.github.reosam.rex

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.ui.RexDarkColors
import io.github.reosam.rex.ui.RexLightColors
import io.github.reosam.rex.ui.RexTheme
import io.github.reosam.rex.ui.contrastRatio
import io.github.reosam.rex.ui.rexColorScheme
import io.github.reosam.rex.ui.useDarkSystemBarIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ThemeTest {
    // Android draws system bar icons in one of these two colours
    private val darkIcon = Color(0xFF000000)
    private val lightIcon = Color(0xFFFFFFFF)

    private fun barIconColour(background: Color) = if (useDarkSystemBarIcons(background)) darkIcon else lightIcon

    @Test
    fun lightModeUsesDarkBarIconsThatAreReadable() {
        val bg = rexColorScheme(darkTheme = false).background
        assertTrue(useDarkSystemBarIcons(bg))
        assertTrue(contrastRatio(barIconColour(bg), bg) >= 7f, "contrast ${contrastRatio(barIconColour(bg), bg)}")
    }

    @Test
    fun darkModeUsesLightBarIconsThatAreReadable() {
        val bg = rexColorScheme(darkTheme = true).background
        assertFalse(useDarkSystemBarIcons(bg))
        assertTrue(contrastRatio(barIconColour(bg), bg) >= 7f, "contrast ${contrastRatio(barIconColour(bg), bg)}")
    }

    @Test
    fun themeFollowsTheSystemSetting() = runComposeUiTest {
        var light: Color? = null
        var dark: Color? = null
        setContent {
            RexTheme(darkTheme = false) { light = MaterialTheme.colorScheme.background }
            RexTheme(darkTheme = true) { dark = MaterialTheme.colorScheme.background }
        }
        waitForIdle()
        assertEquals(RexLightColors.background, light)
        assertEquals(RexDarkColors.background, dark)
    }
}
