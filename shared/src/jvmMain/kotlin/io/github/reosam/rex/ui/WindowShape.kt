package io.github.reosam.rex.ui

import java.awt.Dimension

/** The desktop window's size, in dp, and whether it fills the screen: it opens as it was last left (M9 Part 3). */
data class WindowShape(val width: Int = 800, val height: Int = 600, val maximized: Boolean = false) {
    /** Stored as one short string, e.g. "1100,800,0". */
    fun encode(): String = "$width,$height,${if (maximized) 1 else 0}"

    /** No larger than [screen], which may be a smaller one than last time, and never too small to use. */
    fun within(screen: Dimension): WindowShape =
        copy(width = minOf(width, screen.width).coerceAtLeast(SMALLEST), height = minOf(height, screen.height).coerceAtLeast(SMALLEST))

    companion object {
        /** Its name among the app's stored values. */
        const val KEY = "desktopWindow"
        private const val SMALLEST = 300

        fun decode(value: String?): WindowShape {
            val parts = value?.split(',').orEmpty()
            val (width, height) = (parts.getOrNull(0)?.toIntOrNull() ?: 0) to (parts.getOrNull(1)?.toIntOrNull() ?: 0)
            if (width <= 0 || height <= 0) return WindowShape()
            return WindowShape(width, height, parts.getOrNull(2) == "1")
        }
    }
}
