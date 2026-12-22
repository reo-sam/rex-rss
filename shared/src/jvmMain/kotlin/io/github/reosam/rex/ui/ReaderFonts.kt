package io.github.reosam.rex.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import org.jetbrains.skia.FontMgr

/**
 * The reader's fonts on the desktop: the same families as the phone's, as whole TrueType files, since the
 * desktop's text engine can't put one font together from the phone's per-script WOFF2 pieces. They are
 * Google Fonts' own static builds, unchanged, from the npm packages @expo-google-fonts/literata 0.4.3,
 * source-sans-3 0.4.2, atkinson-hyperlegible-next 0.4.1 and source-code-pro 0.4.2 (SIL OFL 1.1; the licences
 * are copied beside them from the Android app's assets when Rex is built). Characters a font doesn't have,
 * Hindi and Urdu among them, are drawn in the computer's own fonts.
 */
@OptIn(ExperimentalTextApi::class)
internal object ReaderFonts {
    private val literata = family("Literata")
    private val sourceSans = family("SourceSans3")
    private val atkinson = family("AtkinsonHyperlegibleNext")

    /** The computer's own serif, Georgia first, as the phone's stylesheet asks. */
    private val systemSerif: FontFamily by lazy {
        if (FontMgr.default.matchFamily("Georgia").use { it.count() } > 0) FontFamily("Georgia") else FontFamily.Serif
    }

    /** Code, whatever the body font. */
    val code: FontFamily = FontFamily(
        font("SourceCodePro_400Regular", FontWeight.Normal, FontStyle.Normal),
        font("SourceCodePro_700Bold", FontWeight.Bold, FontStyle.Normal),
    )

    /** The title, the byline and Rex's own words on the page, as `system-ui` is on the phone. */
    val plain: FontFamily get() = FontFamily.SansSerif

    fun of(font: ReaderFont): FontFamily = when (font) {
        ReaderFont.Literata -> literata
        ReaderFont.SourceSans -> sourceSans
        ReaderFont.Atkinson -> atkinson
        ReaderFont.PhoneSerif -> systemSerif
        ReaderFont.PhoneSans -> FontFamily.SansSerif
    }

    private fun family(name: String) = FontFamily(
        font("${name}_400Regular", FontWeight.Normal, FontStyle.Normal),
        font("${name}_400Regular_Italic", FontWeight.Normal, FontStyle.Italic),
        font("${name}_700Bold", FontWeight.Bold, FontStyle.Normal),
        font("${name}_700Bold_Italic", FontWeight.Bold, FontStyle.Italic),
    )

    private fun font(file: String, weight: FontWeight, style: FontStyle): Font =
        Font(identity = file, getData = { bytes("$FOLDER/$file.ttf") }, weight = weight, style = style)

    private fun bytes(path: String): ByteArray =
        checkNotNull(ReaderFonts::class.java.classLoader.getResourceAsStream(path)) { "Missing $path" }.use { it.readBytes() }

    /** A bundled font's licence, such as "fonts/Literata-OFL.txt", for the About screen; null when there is none. */
    fun licence(path: String): String? =
        if (!path.startsWith("$FOLDER/")) null else runCatching { bytes(path).decodeToString() }.getOrNull()

    private const val FOLDER = "fonts"
}

/** The text of a licence the desktop app carries (its fonts'), for the platform's `licenceText`. */
fun desktopLicenceText(path: String): String? = ReaderFonts.licence(path)
