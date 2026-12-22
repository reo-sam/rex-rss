package io.github.reosam.rex.ui

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSSelectorFromString
import platform.UIKit.UIColor
import platform.UIKit.UIGestureRecognizer
import platform.UIKit.UIGestureRecognizerDelegateProtocol
import platform.UIKit.UIGestureRecognizerStateBegan
import platform.UIKit.UILongPressGestureRecognizer
import platform.UIKit.UIScrollView
import platform.UIKit.UITextInputProtocol
import platform.UIKit.UITextSelectionRect
import platform.UIKit.UIView
import platform.WebKit.WKFindConfiguration
import platform.WebKit.WKWebView
import platform.darwin.NSObject
import kotlin.math.abs

/**
 * The sentence being read aloud, shown in the reader on iPhone (M7 Part 4) with no script in the page. The
 * web view's own find selects the sentence, but on iPhone it doesn't scroll there (WebKit bug 227364), and
 * the selection comes with the handles for copying. So Rex hides that selection, asks the web view where the
 * selected text is, as iOS's text system does, tints it and scrolls to it. Pictures that load late push the
 * text down: the tint follows. Text that isn't found shows nothing.
 *
 * Find goes on from the text it selected last, so a sentence that appears twice lights up once, at the next
 * copy down the page. A selection the reader makes to copy something shows as usual, and is left alone while
 * it lasts.
 */
@OptIn(ExperimentalForeignApi::class)
internal class SentenceHighlight(private val view: WKWebView, private val scope: CoroutineScope, private val nowMs: () -> Long) {
    /** One line of the sentence, in the page's points. */
    private data class Line(val x: Double, val y: Double, val width: Double, val height: Double)

    private val scroll: UIScrollView get() = view.scrollView
    private val tints = mutableListOf<UIView>()
    private var following: Job? = null

    /** Where the last find's text is, as last read. */
    private var lines = emptyList<Line>()
    private var scrolledAt: Long? = null

    /** A sentence is to be tinted: from [show] until [clear]. */
    private var wanted = false

    /** The sentence is found and tinted; for the simulator check. */
    val tinted: Boolean get() = tints.isNotEmpty()

    /** The reader scrolled by hand since the sentence was shown. */
    var touched = false

    /** Shows [text] and tells [result] whether the page has it; [animated] glides there, as while reading aloud. */
    fun show(text: String, animated: Boolean, result: (Boolean) -> Unit) {
        val now = selection()
        if (now.isNotEmpty() && !sameText(now, lines)) {
            // The reader's own selection: this sentence goes unmarked rather than take it away
            untint()
            return
        }
        wanted = true
        touched = false
        hideSelection(true)
        following?.cancel()
        view.findString(text, WKFindConfiguration()) { found ->
            val matched = found?.matchFound == true
            result(matched)
            untint()
            if (!matched) wanted = false
            following?.cancel()
            following = scope.launch { follow(before = now, animated) }
        }
    }

    /**
     * Keeps the tint on the text the find just made selected, and that selection hidden, until something else
     * is selected or nothing is: the reader tapped the page, or selected text to copy.
     */
    private suspend fun follow(before: List<Line>, animated: Boolean) {
        // The page tells the web view where its new selection is a moment after the find answers
        var waited = 0L
        while (wanted && waited < SETTLE_MS && selection().let { it.isEmpty() || it == before }) {
            delay(STEP_MS)
            waited += STEP_MS
        }
        var first = true
        val found = nowMs()
        while (true) {
            val at = selection()
            // For a moment after the find the selection may still be settling; later, a change is the reader's
            if (nowMs() - found > SETTLE_MS && (at.isEmpty() || !sameText(at, lines))) break
            val moved = at != lines
            lines = at
            if (wanted && at.isNotEmpty() && (first || moved)) {
                tint(at)
                // Text pushed down is brought back, unless the reader has scrolled meanwhile
                if (first || !touched) scrollTo(at, animated && first)
            }
            if (at.isNotEmpty()) first = false
            delay(FOLLOW_MS)
        }
        untint()
        hideSelection(false)
    }

    /** Takes the highlight off. */
    fun clear() {
        wanted = false
        untint()
    }

    private fun untint() {
        tints.forEach { it.removeFromSuperview() }
        tints.clear()
    }

    /**
     * iOS draws the handles at the ends of selected text in the view's tint colour, and a wash over the text in
     * the same colour without its transparency: the page's own colour, all but transparent, shows neither.
     */
    private fun hideSelection(hide: Boolean) {
        view.tintColor = if (hide) view.backgroundColor?.colorWithAlphaComponent(0.01) ?: UIColor.clearColor else shownTint
    }

    private val shownTint = view.tintColor

    private val press = PressWatch { pressed() }

    init {
        // Long enough for a scroll to have moved, and well before iOS selects the word under a resting finger
        val recognizer = UILongPressGestureRecognizer(target = press, action = NSSelectorFromString("press:"))
        recognizer.minimumPressDuration = 0.15
        recognizer.cancelsTouchesInView = false
        recognizer.delegate = press
        view.addGestureRecognizer(recognizer)
    }

    /**
     * A finger rests on the page, perhaps to select text to copy: that selection must show as usual. The web view
     * takes a new tint colour only as the selection changes, so it is given back before that.
     */
    fun pressed() = hideSelection(false)

    /** Rex scrolled to a sentence in the last moment, so the scrolling now isn't the reader's. */
    fun scrolling(): Boolean = scrolledAt?.let { nowMs() - it < SCROLL_MS } == true

    /** The selected text's lines; empty when nothing is selected. */
    private fun selection(): List<Line> {
        val content = scroll.subviews.firstOrNull { it is UITextInputProtocol } as? UIView ?: return emptyList()
        val input = content as UITextInputProtocol
        val range = input.selectedTextRange() ?: return emptyList()
        return input.selectionRectsForRange(range).filterIsInstance<UITextSelectionRect>()
            .map { line(content.convertRect(it.rect(), toView = scroll)) }
            .filter { it.width > 0 && it.height > 0 }
    }

    private fun line(rect: CValue<CGRect>) = rect.useContents { Line(origin.x, origin.y, size.width, size.height) }

    /** The same text, perhaps moved down by a picture above it. */
    private fun sameText(a: List<Line>, b: List<Line>): Boolean =
        a.size == b.size && a.indices.all { abs(a[it].x - b[it].x) < 1 && abs(a[it].width - b[it].width) < 1 }

    private fun tint(at: List<Line>) {
        while (tints.size > at.size) tints.removeAt(tints.lastIndex).removeFromSuperview()
        at.forEachIndexed { i, line ->
            val tint = tints.getOrNull(i) ?: UIView().apply {
                backgroundColor = UIColor.colorWithRed(1.0, 0.75, 0.0, 0.32)
                layer.cornerRadius = 3.0
                // Taps go through to the page
                userInteractionEnabled = false
                scroll.addSubview(this)
                tints += this
            }
            tint.setFrame(CGRectMake(line.x, line.y, line.width, line.height))
        }
    }

    /** Scrolls when the sentence isn't well on screen, putting it a third of the way down, clear of the reader's bar. */
    private fun scrollTo(at: List<Line>, animated: Boolean) {
        val top = at.minOf { it.y }
        val bottom = at.maxOf { it.y + it.height }
        val y = scroll.offsetY
        val height = scroll.viewHeight
        if (height <= 0 || (top >= y + height * 0.1 && bottom <= y + height * 0.8)) return
        val to = (top - height / 3).coerceIn(0.0, maxOf(0.0, scroll.contentHeight - height))
        scrolledAt = nowMs()
        scroll.setContentOffset(CGPointMake(0.0, to), animated = animated)
    }

    /** Hears a finger rest on the page without taking the touch from it. */
    @OptIn(BetaInteropApi::class)
    private class PressWatch(private val onPress: () -> Unit) : NSObject(), UIGestureRecognizerDelegateProtocol {
        @ObjCAction
        fun press(recognizer: UILongPressGestureRecognizer) {
            if (recognizer.state == UIGestureRecognizerStateBegan) onPress()
        }

        override fun gestureRecognizer(
            gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWithGestureRecognizer: UIGestureRecognizer,
        ): Boolean = true
    }

    private companion object {
        const val STEP_MS = 50L
        const val SETTLE_MS = 2_000L
        const val FOLLOW_MS = 300L
        const val SCROLL_MS = 1_000L
    }
}

/** Called with each reader's highlight as it is made; only the simulator check sets it. */
internal var readerHighlightMade: ((SentenceHighlight) -> Unit)? = null
