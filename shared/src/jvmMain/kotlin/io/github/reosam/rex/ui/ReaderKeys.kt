package io.github.reosam.rex.ui

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Keys the window got and nothing in it used, given to the post on screen: after a click on the top bar or on
 * empty space the post no longer has the keyboard, and Page Down should still turn the page.
 */
object DesktopKeys {
    internal var post: ((KeyEvent) -> Boolean)? = null

    /** The picture open over the post, which has the keys first. */
    internal var viewer: ((KeyEvent) -> Boolean)? = null

    /** For the window's `onKeyEvent`: true when the open post, or the picture over it, used the key. */
    fun handle(event: KeyEvent): Boolean = viewer?.invoke(event) ?: post?.invoke(event) ?: false

    /**
     * For the window's `onPreviewKeyEvent`: Esc goes to the open post before anything else, since a button
     * just clicked would use it up closing its own tooltip.
     */
    fun preview(event: KeyEvent): Boolean = event.key == Key.Escape && handle(event)
}

/**
 * The reader's keys: Space and Page Down a screen down, Shift+Space and Page Up a screen up, the arrows a line,
 * Home and End to the post's ends, Esc back, Ctrl+plus and Ctrl+minus the text's size. Keys pressed quickly add up rather than cut each other short.
 */
internal class ReaderKeys(
    private val list: LazyListState,
    private val scope: CoroutineScope,
    /** One line of the body text, in pixels. */
    private val line: () -> Float,
    private val back: () -> Unit,
    /** The text a step larger, or smaller. */
    private val resizeText: (Int) -> Unit = {},
    /** The reader has pressed a key that moves the post. */
    private val moving: () -> Unit = {},
) {
    fun handle(e: KeyEvent): Boolean {
        if (e.isAltPressed || e.isMetaPressed) return false
        if (e.isCtrlPressed) {
            val by = when (e.key) {
                // The plus is on the equals sign's key on many keyboards, and is meant with or without Shift
                Key.Plus, Key.Equals, Key.NumPadAdd -> 1
                Key.Minus, Key.NumPadSubtract -> -1
                else -> return false
            }
            if (e.type == KeyEventType.KeyDown) resizeText(by)
            return true
        }
        val move: () -> Unit = when (e.key) {
            Key.Spacebar -> { { by(if (e.isShiftPressed) -screen() else screen()) } }
            Key.PageDown -> { { by(screen()) } }
            Key.PageUp -> { { by(-screen()) } }
            // With Shift, the arrows are left to the selection
            Key.DirectionDown -> if (e.isShiftPressed) return false else { { by(line()) } }
            Key.DirectionUp -> if (e.isShiftPressed) return false else { { by(-line()) } }
            Key.MoveHome -> { { to { list.scrollToItem(0) } } }
            Key.MoveEnd -> { { to { list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), PAST_THE_END) } } }
            Key.Escape -> back
            else -> return false
        }
        // The key going up again is the post's too, so nothing else takes it for a press
        if (e.type == KeyEventType.KeyDown) {
            if (e.key != Key.Escape) moving()
            move()
        }
        return true
    }

    /** A screen, less what a browser leaves of the last one to read on from. */
    private fun screen(): Float = list.layoutInfo.viewportSize.height * SCREEN

    /** Still to scroll. */
    private var left = 0f
    private var going: Job? = null

    private fun by(pixels: Float) {
        // Turning round starts from here, not from where the last keys were heading
        left = if (left * pixels < 0) pixels else left + pixels
        if (going?.isActive == true) return
        going = scope.launch {
            try {
                list.scroll(MutatePriority.UserInput) {
                    while (abs(left) >= 0.5f) {
                        withFrameNanos { }
                        val step = if (abs(left) < 2f) left else left * EACH_FRAME
                        left -= step
                        // Nothing left to scroll that way
                        if (scrollBy(step) == 0f) left = 0f
                    }
                }
            } finally {
                left = 0f
            }
        }
    }

    private fun to(place: suspend () -> Unit) {
        going?.cancel()
        left = 0f
        going = scope.launch { place() }
    }

    private companion object {
        const val SCREEN = 0.875f
        const val EACH_FRAME = 0.3f
        const val PAST_THE_END = 1_000_000
    }
}
