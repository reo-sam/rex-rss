package io.github.reosam.rex.ui

/**
 * How the reader sets text, chosen in the `Aa` sheet and used for every post.
 *
 * @param size index into [SIZES_PX], 0 (smallest) to 4
 * @param serif serif body text, or sans-serif
 * @param spacing index into [LINE_HEIGHTS], 0 (tight) to 2 (loose)
 */
data class TextOptions(val size: Int = DEFAULT_SIZE, val serif: Boolean = true, val spacing: Int = DEFAULT_SPACING) {
    val sizePx: Int get() = SIZES_PX[size.coerceIn(SIZES_PX.indices)]
    val lineHeight: String get() = LINE_HEIGHTS[spacing.coerceIn(LINE_HEIGHTS.indices)]
    val fontFamily: String get() = if (serif) SERIF else SANS

    /** Stored as one short string, e.g. "2,serif,1". */
    fun encode(): String = "$size,${if (serif) "serif" else "sans"},$spacing"

    companion object {
        /** Body text sizes in CSS pixels (dp in the WebView); M1's 18 px is the middle. */
        val SIZES_PX = listOf(15, 16, 18, 20, 23)
        val LINE_HEIGHTS = listOf("1.4", "1.6", "1.85")
        val SPACING_NAMES = listOf("Tight", "Normal", "Loose")
        const val DEFAULT_SIZE = 2
        const val DEFAULT_SPACING = 1
        const val SERIF = "Georgia, \"Noto Serif\", serif"
        const val SANS = "system-ui, Roboto, \"Noto Sans\", sans-serif"

        fun decode(value: String?): TextOptions {
            val parts = value?.split(',') ?: return TextOptions()
            return TextOptions(
                size = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(SIZES_PX.indices) ?: DEFAULT_SIZE,
                serif = parts.getOrNull(1) != "sans",
                spacing = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(LINE_HEIGHTS.indices) ?: DEFAULT_SPACING,
            )
        }
    }
}
