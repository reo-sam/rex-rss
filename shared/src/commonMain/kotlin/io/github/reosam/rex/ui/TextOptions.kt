package io.github.reosam.rex.ui

import androidx.compose.runtime.staticCompositionLocalOf

/** The reader's text options, for the parts of it that draw the post themselves (the desktop's). */
val LocalReaderText = staticCompositionLocalOf { TextOptions() }

/** The reader's body fonts: three bundled with the app, so they look the same on every phone, and the phone's own two. */
enum class ReaderFont(val key: String, val label: String, val css: String, val serif: Boolean, val description: String = label) {
    Literata("literata", "Literata", "Literata, Georgia, \"Noto Serif\", serif", true),
    SourceSans("source-sans", "Source Sans", "\"Source Sans 3\", system-ui, Roboto, sans-serif", false),
    /** For low vision and tired eyes: every easily confused letter (I l 1, O 0) is drawn distinct. */
    Atkinson("atkinson", "Atkinson", "\"Atkinson Hyperlegible Next\", system-ui, Roboto, sans-serif", false, "Atkinson Hyperlegible Next"),
    PhoneSerif("phone-serif", "Serif", "Georgia, \"Noto Serif\", serif", true, "The phone's serif"),
    PhoneSans("phone-sans", "Sans", "system-ui, Roboto, \"Noto Sans\", sans-serif", false, "The phone's sans");

    companion object {
        /** M1 stored only serif or sans; each carries over to the bundled font of the same kind. */
        fun decode(key: String?): ReaderFont = when (key) {
            "serif" -> Literata
            "sans" -> SourceSans
            else -> entries.firstOrNull { it.key == key } ?: Literata
        }
    }
}

/**
 * How the reader sets text, chosen in the `Aa` sheet and used for every post.
 *
 * @param size index into [SIZES_PX], 0 (smallest) to 4
 * @param font the body font
 * @param spacing index into [LINE_HEIGHTS], 0 (tight) to 2 (loose)
 */
data class TextOptions(val size: Int = DEFAULT_SIZE, val font: ReaderFont = ReaderFont.Literata, val spacing: Int = DEFAULT_SPACING) {
    val sizePx: Int get() = SIZES_PX[size.coerceIn(SIZES_PX.indices)]
    val lineHeight: String get() = LINE_HEIGHTS[spacing.coerceIn(LINE_HEIGHTS.indices)]
    val fontFamily: String get() = font.css

    /** Stored as one short string, e.g. "2,literata,1". */
    fun encode(): String = "$size,${font.key},$spacing"

    companion object {
        /** Body text sizes in CSS pixels (dp in the WebView); M1's 18 px is the middle. */
        val SIZES_PX = listOf(15, 16, 18, 20, 23)
        val LINE_HEIGHTS = listOf("1.4", "1.6", "1.85")
        val SPACING_NAMES = listOf("Tight", "Normal", "Loose")
        const val DEFAULT_SIZE = 2
        const val DEFAULT_SPACING = 1

        /** Code blocks always use the bundled Source Code Pro, whatever the body font. */
        const val CODE = "\"Source Code Pro\", ui-monospace, \"Droid Sans Mono\", monospace"

        fun decode(value: String?): TextOptions {
            val parts = value?.split(',') ?: return TextOptions()
            return TextOptions(
                size = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(SIZES_PX.indices) ?: DEFAULT_SIZE,
                font = ReaderFont.decode(parts.getOrNull(1)),
                spacing = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(LINE_HEIGHTS.indices) ?: DEFAULT_SPACING,
            )
        }
    }
}
