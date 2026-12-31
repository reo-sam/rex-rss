package io.github.reosam.rex.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import io.github.reosam.rex.data.MAX_ICON_BYTES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Icon files as the desktop decodes them, and whether each can be seen on every theme. All are made up here. */
class IconPictureTest {
    private fun ImageBitmap.middle(): Color = toPixelMap()[width / 2, height / 2]

    @Test
    fun theKindsSitesUseAreDecoded() {
        val png = assertNotNull(iconPicture(MadeUpIcons.square()))
        assertEquals(32, png.bitmap.width)
        assertEquals(Color.White, png.bitmap.middle())
        assertEquals(32, assertNotNull(iconPicture(MadeUpIcons.ico(32, MadeUpIcons.square()))).bitmap.width, "an .ico holding a PNG")
        val old = assertNotNull(iconPicture(MadeUpIcons.ico(16, MadeUpIcons.bitmap(16, MadeUpIcons.ORANGE))), "an .ico holding a bitmap")
        assertEquals(Color(MadeUpIcons.ORANGE), old.bitmap.middle())
        val star = assertNotNull(iconPicture(MadeUpIcons.STAR_SVG.toByteArray()))
        assertEquals(ICON_PX, star.bitmap.width)
        assertEquals(Color(0xFF2A9D5C), star.bitmap.middle())
    }

    @Test
    fun aLargeOneIsMadeSmall() {
        val icon = assertNotNull(iconPicture(MadeUpIcons.square(size = 512)))
        assertEquals(ICON_PX to ICON_PX, icon.bitmap.width to icon.bitmap.height)
    }

    @Test
    fun whatWouldNotDoAsAnIconIsRefused() {
        assertNull(iconPicture(ByteArray(0)))
        assertNull(iconPicture("<html>Not found</html>".toByteArray()))
        assertNull(iconPicture(MadeUpIcons.dot), "a dot")
        assertNull(iconPicture(MadeUpIcons.banner), "a banner")
        assertNull(iconPicture(MadeUpIcons.blank), "nothing drawn")
        assertNull(iconPicture(MadeUpIcons.square().copyOf(60)), "cut short")
        assertNull(iconPicture(MadeUpIcons.square(size = 3000)), "too many dots")
        assertNull(iconPicture(MadeUpIcons.square().copyOf(MAX_ICON_BYTES + 1)), "too large a file")
        assertNull(iconPicture("<svg xmlns=\"http://www.w3.org/2000/svg\"><path d=\"".toByteArray()))
    }

    private val palettes = listOf(LightPalette, SepiaPalette, GruvboxLightPalette, DarkPalette, BlackPalette, GruvboxDarkPalette)
    private fun seen(ink: Int, on: RexPalette) = assertNotNull(iconPicture(MadeUpIcons.ring(ink))).showsOn(on.background)

    @Test
    fun aDarkDrawingIsLostOnDarkThemesOnlyAndALightOneOnLightThemesOnly() {
        for (p in palettes) {
            assertEquals(!p.isDark, seen(0xFF000000.toInt(), p), "black on ${p.name}")
            assertEquals(!p.isDark, seen(MadeUpIcons.NAVY, p), "navy on ${p.name}")
            assertEquals(p.isDark, seen(0xFFFFFFFF.toInt(), p), "white on ${p.name}")
            for (ink in listOf(MadeUpIcons.ORANGE, 0xFFCC2222.toInt(), 0xFF3377CC.toInt(), 0xFFFFCC00.toInt())) {
                assertTrue(seen(ink, p), "${ink.toUInt().toString(16)} on ${p.name}")
            }
        }
        // A dark square with a light drawing on it says enough
        val square = assertNotNull(iconPicture(MadeUpIcons.square(ink = 0xFF111111.toInt())))
        assertTrue(palettes.all { square.showsOn(it.background) })
        assertFalse(palettes.isEmpty())
    }
}
