package io.github.reosam.rex.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The desktop's reader (M9 Part 1): a post opened in the whole app, drawn from its blocks. */
@OptIn(ExperimentalTestApi::class)
class DesktopReaderTest {
    private val filler = (1..60).joinToString("") { "<p>Paragraph $it of the long middle, there to be scrolled past.</p>" }
    private val post = "<p>The opening words, with <b>weight</b><sup id=\"fnref:1\"><a href=\"#fn:1\">1</a></sup> and " +
        "<a href=\"#later\">see below</a> or <a href=\"https://elsewhere.example/page\">elsewhere</a>.</p>" +
        "<figure><img src=\"https://cdn.example/hill.jpg\" alt=\"A hill\"></figure>" + filler +
        "<h2 id=\"later\">The later part</h2><p>Its text.</p>" + filler +
        "<ol><li id=\"fn:1\"><p>The note's own words, <a href=\"#later\">and a way back</a>. <a href=\"#fnref:1\">↩</a></p></li></ol>"

    private val platform = RecordingPlatform(desktop = true)

    private fun app(content: String = post): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "A blog")
        addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L, title = "The title", content = content)
        addEntry(6, 1, published = 1_800_000_000_000L - 7_200_000L, title = "The next one")
    }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.open(rex: RexApp) {
        setContent { App(rex, platform) }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        waitUntil { onAllNodesWithTag("postBody").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.clickLink(inText: String, address: String) =
        onNode(hasText(inText, substring = true) and hasTestTag("paragraph"))
            .performFirstLinkClick { (it.item as? LinkAnnotation.Clickable)?.tag == address }

    @Test
    fun aPostOpensInRexWithItsParagraphs() = runComposeUiTest {
        val rex = app()
        open(rex)
        onNodeWithTag("postTitle").assertIsDisplayed()
        onNodeWithText("The opening words, with weight1 and see below or elsewhere.").assertIsDisplayed()
        onNodeWithText("Paragraph 1 of the long middle, there to be scrolled past.").assertIsDisplayed()
        // Only what is near the window is laid out: the end of the post isn't yet
        assertEquals(0, onAllNodesWithTag("heading").fetchSemanticsNodes().size)
        assertEquals(1L, rex.db.rexQueries.entryById(5).executeAsOne().read)
        assertEquals(emptyList<String>(), platform.opened)
    }

    @Test
    fun linksAndTheTitleOpenInTheBrowser() = runComposeUiTest {
        open(app())
        clickLink("The opening words", "https://elsewhere.example/page")
        onNodeWithTag("postTitle").performFirstLinkClick()
        onNodeWithTag("openInBrowser").performClick()
        assertEquals(listOf("https://elsewhere.example/page", "https://blog1.example/5", "https://blog1.example/5"),
            platform.opened)
        // The bar's other buttons wait for Part 3
        assertEquals(0, onAllNodesWithTag("fullArticle").fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithTag("share").fetchSemanticsNodes().size)
    }

    @Test
    fun aLinkWithinThePostGoesThereAndBackReturns() = runComposeUiTest {
        open(app())
        clickLink("The opening words", "rex-jump:later")
        waitUntil { onAllNodesWithTag("heading").fetchSemanticsNodes().isNotEmpty() }
        val heading = onNodeWithTag("heading").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val body = onNodeWithTag("postBody").fetchSemanticsNode().boundsInRoot
        assertTrue(heading.top - body.top < 80f, "the heading is at the top of the post's window: $heading in $body")
        onNodeWithTag("jumpBack").performClick()
        waitForIdle()
        onNodeWithText("The opening words", substring = true).assertIsDisplayed()
        waitUntil { onAllNodesWithTag("jumpBack").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun aFootnoteOpensInASheetWhoseLinksWork() = runComposeUiTest {
        open(app())
        clickLink("The opening words", "rex-note:fn%3A1")
        waitUntil { onAllNodesWithTag("noteText").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("noteSheet").assertExists()
        onNodeWithText("Note 1").assertExists()
        // A link in the note to a place in the post closes the sheet and goes there
        clickLink("The note's own words", "rex-jump:later")
        waitUntil { onAllNodesWithTag("noteSheet").fetchSemanticsNodes().isEmpty() }
        waitUntil { onAllNodesWithTag("heading").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("heading").assertIsDisplayed()
    }

    @Test
    fun everyKindOfBlockIsDrawn() = runComposeUiTest {
        open(app("<h3>Head</h3><ul><li>Bullet</li></ul><ol><li>Counted</li></ol><blockquote>Quoted</blockquote><pre>coded</pre><hr>" +
            "<table><tr><th>Top</th><th>Two</th></tr><tr><td>Cell</td><td><ul><li>In a cell</li></ul></td></tr></table>" +
            "<details open><summary>Summed</summary><p>Boxed</p></details><iframe src=\"https://player.vimeo.com/video/1234\"></iframe>" +
            "<math display=\"block\"><msup><mi>x</mi><mn>2</mn></msup></math><dl><dt>Term</dt><dd>Meaning</dd></dl>"))
        for (text in listOf("Head", "Bullet", "•", "Counted", "1.", "Quoted", "coded", "Top", "Cell", "In a cell", "Summed", "Boxed", "x2", "Term", "Meaning")) {
            // Each is near enough to the window to be laid out, or a scroll away
            if (onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) onNodeWithTag("postBody").performScrollToIndex(12)
            onAllNodesWithText(text).onFirst().assertExists("$text isn't drawn")
        }
        onNodeWithTag("embedCard").performClick()
        assertEquals(listOf("https://vimeo.com/1234"), platform.opened)
    }

    @Test
    fun aBoxOpensAndClosesAndStaysAsItWasLeft() = runComposeUiTest {
        open(app("<details><summary>More</summary><p>Inside</p></details><details><summary>More</summary><p>Inside too</p></details>" +
            "<details open><summary>Open already</summary><p>In view</p></details>" + filler))
        onNodeWithText("In view").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Inside").fetchSemanticsNodes().size)
        onAllNodesWithTag("detailsSummary").onFirst().performClick()
        waitForIdle()
        onNodeWithText("Inside").assertIsDisplayed()
        // The other box, though it reads the same, is another
        assertEquals(0, onAllNodesWithText("Inside too").fetchSemanticsNodes().size)
        onNodeWithTag("postBody").performScrollToIndex(50)
        onNodeWithTag("postBody").performScrollToIndex(0)
        onNodeWithText("Inside").assertIsDisplayed()
        onAllNodesWithTag("detailsSummary").onFirst().performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithText("Inside").fetchSemanticsNodes().size)
    }

    @Test
    fun aLinkIntoAClosedBoxOpensIt() = runComposeUiTest {
        open(app("<p>See <a href=\"#deep\">inside</a>.</p>" + filler +
            "<details><summary>Outer</summary>$filler<details><summary>Inner</summary><p id=\"deep\">Deep inside</p></details></details>" + filler))
        clickLink("See", "rex-jump:deep")
        waitUntil { onAllNodesWithText("Deep inside").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        val top = onNodeWithText("Deep inside").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertTrue(top - onNodeWithTag("postBody").fetchSemanticsNode().boundsInRoot.top < 80f, "$top")
    }

    @Test
    fun aPostWithNothingInItStillHasItsTitle() = runComposeUiTest {
        open(app(""))
        onNodeWithTag("postTitle").assertIsDisplayed()
        onNodeWithTag("nextPost").performClick()
        waitForIdle()
        onNodeWithText("Words in post 6").assertIsDisplayed()
    }

    private fun ComposeUiTest.onAllNodesWithText(text: String) = onAllNodes(hasText(text))
}
