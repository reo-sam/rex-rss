package io.github.reosam.rex.ui

/** Converts between a scroll offset and the stored scroll fraction (0 at the top, 1 at the end). */
object ReadingPosition {
    /** How often the position is saved while scrolling. */
    const val SAVE_EVERY_MS = 2_000L

    fun fraction(scrollY: Int, contentHeight: Int, viewHeight: Int): Double {
        val range = contentHeight - viewHeight
        if (range <= 0) return 0.0
        return (scrollY.toDouble() / range).coerceIn(0.0, 1.0)
    }

    fun scrollYFor(fraction: Double, contentHeight: Int, viewHeight: Int): Int {
        val range = contentHeight - viewHeight
        if (range <= 0) return 0
        return (fraction.coerceIn(0.0, 1.0) * range).toInt()
    }
}

/**
 * Decides when to write the position while the user scrolls: at most every [ReadingPosition.SAVE_EVERY_MS],
 * plus a final write when the post is left.
 */
class PositionSaver(private val save: (Double) -> Unit, private val clock: () -> Long) {
    private var lastSaved = Long.MIN_VALUE
    private var latest: Double? = null

    fun onScroll(fraction: Double) {
        latest = fraction
        val now = clock()
        if (lastSaved == Long.MIN_VALUE || now - lastSaved >= ReadingPosition.SAVE_EVERY_MS) {
            save(fraction); lastSaved = now
        }
    }

    /** Leaving the post (back, another app, screen off): write whatever is newest. */
    fun flush() {
        latest?.let { save(it); lastSaved = clock() }
    }
}
