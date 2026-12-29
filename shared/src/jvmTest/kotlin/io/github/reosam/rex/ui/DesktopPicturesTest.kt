package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pictures in the desktop's reader, and its viewer (M9 Part 2), with made-up pictures and no network. */
@OptIn(ExperimentalTestApi::class)
class DesktopPicturesTest {
    private val platform = RecordingPlatform(desktop = true)
    private val asked = CopyOnWriteArrayList<String>()

    /** A store with these pictures, by the end of their address; each waits for [gate]. */
    private fun store(vararg pictures: Pair<String, ByteArray>, gate: CompletableDeferred<Unit> = CompletableDeferred(Unit)) =
        PictureStore(null) { url, _ ->
            asked += url
            gate.await()
            pictures.firstOrNull { url.endsWith(it.first) }?.second ?: throw IOException("no such picture")
        }

    private fun ComposeUiTest.open(post: String, pictures: PictureStore) {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "A blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L, content = post)
        })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        val window = Modifier.requiredSize(800.dp, 700.dp).onPreviewKeyEvent(DesktopKeys::preview).onKeyEvent(DesktopKeys::handle)
        setContent { CompositionLocalProvider(LocalPictureStore provides pictures) { Box(window) { App(rex, platform) } } }
        waitUntil { count("post-5") > 0 }
        onNodeWithTag("post-5").performClick()
        waitUntil { count("postBody") > 0 }
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.bounds(tag: String): Rect =
        onAllNodesWithTag(tag, useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }

    @Test
    fun aPicturesPlaceIsKeptWhileItLoadsSoThePageDoesNotJump() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        open("<p>Before.</p><img src=\"https://i.example/wide.png\" alt=\"A hill\" width=\"1200\" height=\"600\"><p>After.</p>",
            store("wide.png" to testPicture(1200, 600), gate = gate))
        waitUntil { count("pictureComing") == 1 }
        onNodeWithContentDescription("A hill").assertIsDisplayed()
        val place = bounds("pictureComing")
        val after = onNodeWithText("After.").getUnclippedBoundsInRoot().top
        // The column's width at 18 pixels of text, and half that
        assertEquals(680f, place.width, 0.5f)
        assertEquals(340f, place.height, 0.5f)
        gate.complete(Unit)
        waitUntil { count("pictureDrawn") == 1 }
        assertEquals(place, bounds("pictureDrawn"))
        assertEquals(after, onNodeWithText("After.").getUnclippedBoundsInRoot().top)
    }

    @Test
    fun aSmallPictureIsDrawnAtItsOwnSizeAndOneThePostGivesNoSizeGetsItsShape() = runComposeUiTest {
        open("<img src=\"https://i.example/small.png\" alt=\"\"><p>After.</p>", store("small.png" to testPicture(200, 90)))
        waitUntil { count("pictureDrawn") == 1 }
        val drawn = bounds("pictureDrawn")
        assertEquals(200f, drawn.width, 0.5f)
        assertEquals(90f, drawn.height, 0.5f)
        assertEquals(400f, drawn.center.x, 1f)
    }

    @Test
    fun theLargestSizeAPostOffersThatTheColumnNeedsIsFetched() = runComposeUiTest {
        open("<img src=\"https://i.example/s.png\" srcset=\"https://i.example/s.png 300w, https://i.example/m.png 800w, https://i.example/l.png 2400w\">",
            store("m.png" to testPicture(800, 400)))
        waitUntil { count("pictureDrawn") == 1 }
        assertEquals(setOf("https://i.example/m.png"), asked.toSet())
    }

    @Test
    fun aClickOpensThePictureInTheViewerWhereTheWheelZoomsAndDraggingMovesIt() = runComposeUiTest {
        open("<p>Before.</p><img src=\"https://i.example/a.png\" alt=\"A hill\">" + "<p>After.</p>".repeat(60), store("a.png" to testPicture(800, 400)))
        waitUntil { count("pictureDrawn") == 1 }
        onNodeWithTag("picture").performClick()
        waitUntil { count("imageViewerImage") == 1 }
        // It was fetched for the post and isn't for the viewer (this store keeps no folder, so each asks once)
        assertEquals(setOf("https://i.example/a.png"), asked.toSet())
        assertEquals(emptyList<String>(), platform.opened)
        val image = onNodeWithTag("imageViewerImage")
        val fitted = image.fetchSemanticsNode().boundsInRoot
        val screen = onNodeWithTag("imageViewer")
        // Up on the wheel zooms in; what is under the pointer stays there
        screen.performMouseInput { moveTo(Offset(width * 0.75f, height * 0.5f)); scroll(-3f) }
        waitForIdle()
        val zoomed = image.fetchSemanticsNode().boundsInRoot
        assertTrue(zoomed.height > fitted.height * 1.5f, "$fitted then $zoomed")
        // Dragged far to the right, its left edge comes in no further than the window's
        screen.performMouseInput { moveTo(center); press(); for (i in 1..20) moveBy(Offset(100f, 0f)); release() }
        waitForIdle()
        onNodeWithTag("imageViewer").assertExists()
        val dragged = image.fetchSemanticsNode().boundsInRoot
        assertTrue(dragged.left <= 1f && dragged.height > fitted.height, "still filling the window: $dragged")
        // Down on the wheel, back to the whole picture
        screen.performMouseInput { moveTo(center); repeat(4) { scroll(3f) } }
        waitForIdle()
        assertEquals(fitted, image.fetchSemanticsNode().boundsInRoot)
        screen.performClick()
        waitUntil { count("imageViewer") == 0 }
        onNodeWithTag("postBody").assertExists()
    }

    @Test
    fun escClosesTheViewerAndThePostUnderItHasNotMoved() = runComposeUiTest {
        open("<img src=\"https://i.example/a.png\" alt=\"A hill\">" + (1..60).joinToString("") { "<p>Line $it.</p>" }, store("a.png" to testPicture(800, 100)))
        waitUntil { count("pictureDrawn") == 1 }
        val before = bounds("pictureDrawn")
        onNodeWithTag("picture").performClick()
        waitUntil { count("imageViewerImage") == 1 }
        onNodeWithTag("imageViewer").performKeyInput { pressKey(Key.PageDown); pressKey(Key.Escape) }
        waitUntil { count("imageViewer") == 0 }
        onNodeWithTag("postBody").assertExists()
        assertEquals(before, bounds("pictureDrawn"))
        // The post has its keys again
        waitForIdle()
        onNodeWithTag("reader").performKeyInput { pressKey(Key.PageDown) }
        waitUntil { onAllNodesWithTag("pictureDrawn").fetchSemanticsNodes().isEmpty() || bounds("pictureDrawn").top < before.top - 100 }
    }

    @Test
    fun aGifPlaysInThePostAndInTheViewer() = runComposeUiTest {
        open("<p>Before.</p><img src=\"https://i.example/a.gif\" alt=\"\"><p>After.</p>", store("a.gif" to flashing("rgb", 10)))
        waitUntil { count("pictureDrawn") == 1 }
        val place = bounds("pictureDrawn")
        for (c in "gbrg") waitUntil("the post's is $c", 10_000) { onNodeWithTag("pictureDrawn", useUnmergedTree = true).captureToImage().middle() == c }
        assertEquals(place, bounds("pictureDrawn"))
        onNodeWithTag("picture").performClick()
        waitUntil { count("imageViewerImage") == 1 }
        val screen = onNodeWithTag("imageViewer")
        screen.performMouseInput { moveTo(center); scroll(-2f) }
        waitForIdle()
        val zoomed = onNodeWithTag("imageViewerImage").fetchSemanticsNode().boundsInRoot
        for (c in "gbrg") waitUntil("the viewer's is $c", 10_000) { screen.captureToImage().middle() == c }
        // Each frame takes the place of the last, zoomed as it was
        assertEquals(zoomed, onNodeWithTag("imageViewerImage").fetchSemanticsNode().boundsInRoot)
        screen.performClick()
        waitUntil { count("imageViewer") == 0 }
        for (c in "gbr") waitUntil("the post's is $c again", 10_000) { onNodeWithTag("pictureDrawn", useUnmergedTree = true).captureToImage().middle() == c }
    }

    @Test
    fun aPictureThatCannotBeHadShowsItsDescriptionAndALinkToIt() = runComposeUiTest {
        open("<img src=\"https://i.example/gone.png\" alt=\"A lost hill\"><img src=\"https://i.example/page.png\" alt=\"Not one\">",
            store("page.png" to "<html>Sorry</html>".encodeToByteArray()))
        waitUntil { count("pictureMissing") == 2 }
        onNodeWithText("A lost hill").assertIsDisplayed()
        onNodeWithText("Not one").assertIsDisplayed()
        onAllNodes(hasText("Open image in browser")).onFirst().performClick()
        assertEquals(listOf("https://i.example/gone.png"), platform.opened)
    }

    @Test
    fun aSmallPictureStandsInItsSentence() = runComposeUiTest {
        open("<p>Rain <img src=\"https://i.example/drop.png\" alt=\"drop\" width=\"18\" height=\"18\"> and " +
            "<img src=\"https://i.example/gone.png\" alt=\"sun\" width=\"18\" height=\"18\"> too.</p>", store("drop.png" to testPicture(72, 72)))
        waitUntil { count("pictureDrawn") == 1 }
        val drop = bounds("pictureDrawn")
        assertEquals(18f, drop.width, 0.5f)
        val line = onNode(hasTestTag("paragraph")).getUnclippedBoundsInRoot()
        assertTrue(drop.top >= line.top.value && drop.bottom <= line.bottom.value, "$drop in $line")
        // The one that can't be had is its word, in the same line
        waitUntil { onAllNodes(hasText("sun", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(28.8f, line.bottom.value - line.top.value, 2f)
    }

    @Test
    fun aPictureInANoteOpensOverThePostWithoutTheSheet() = runComposeUiTest {
        open("<p>Words<sup><a href=\"#fn:1\">1</a></sup></p><ol><li id=\"fn:1\"><p>See <a href=\"#fn:1\">x</a></p><img src=\"https://i.example/n.png\" alt=\"In the note\"></li></ol>",
            store("n.png" to testPicture(300, 100)))
        onNode(hasText("Words", substring = true) and hasTestTag("paragraph")).performFirstLinkClick()
        waitUntil { count("noteText") == 1 }
        waitUntil { onAllNodes(hasTestTag("picture")).fetchSemanticsNodes().size == 2 }
        onAllNodesWithTag("picture")[1].performClick()
        waitUntil { count("imageViewerImage") == 1 && count("noteSheet") == 0 }
    }

    @Test
    fun aVideosCardShowsItsPictureAndOpensWhereItPlays() = runComposeUiTest {
        open("<iframe src=\"https://www.youtube.com/embed/abcdefghijk\"></iframe><iframe src=\"https://www.youtube.com/embed/zzzzzzzzzzz\"></iframe>",
            store("/abcdefghijk/hqdefault.jpg" to testPicture(480, 360)))
        waitUntil { count("pictureDrawn") == 1 }
        val frame = bounds("embedThumbnail")
        assertEquals(680f, frame.width, 0.5f)
        assertEquals(680f * 9 / 16, frame.height, 1f)
        // The second one's picture can't be had: its frame, mark and link are there all the same
        assertEquals(2, count("embedThumbnail"))
        onAllNodesWithTag("embedCard").onFirst().performClick()
        assertEquals(listOf("https://www.youtube.com/watch?v=abcdefghijk"), platform.opened)
    }

    @Test
    fun picturesFarDownALongPostAreNotFetchedUntilTheyAreNear() = runComposeUiTest {
        val many = (1..60).joinToString("") { "<p>Words $it.</p><img src=\"https://i.example/$it.png\" width=\"600\" height=\"400\">" }
        open(many, store(".png" to testPicture(600, 400)))
        waitUntil { count("pictureDrawn") > 0 }
        waitForIdle()
        assertTrue(asked.none { it.endsWith("/40.png") }, "asked for ${asked.size}")
        onNodeWithTag("reader").performKeyInput { pressKey(Key.MoveEnd) }
        waitUntil { asked.any { it.endsWith("/60.png") } }
    }
}
