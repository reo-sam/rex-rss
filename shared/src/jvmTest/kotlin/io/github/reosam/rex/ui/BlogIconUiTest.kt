package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Home and the Digest with icons and letters before the blogs' names. The blogs and their icons are made up. */
@OptIn(ExperimentalTestApi::class)
class BlogIconUiTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    /** Name, picture and site; the two on the platform have its one picture. */
    private val blogs = listOf(
        Triple("The Lantern Post", MadeUpIcons.square(), "https://lantern.example"),
        Triple("Ink & Iron", MadeUpIcons.ring(black), "https://ink.example"),
        Triple("Paper Moon", MadeUpIcons.ring(white), "https://moon.example"),
        Triple("Harbour Notes", MadeUpIcons.ring(MadeUpIcons.NAVY), "https://harbour.example"),
        Triple("Green Star", MadeUpIcons.STAR_SVG.toByteArray(), "https://star.example"),
        Triple("3 Rivers Review", null, "https://rivers.example"),
        Triple("On a platform", MadeUpIcons.square(0xFF3355CC.toInt()), "https://one.platform.example"),
        Triple("Another on it", MadeUpIcons.square(0xFF3355CC.toInt()), "https://two.platform.example"),
        Triple("\uD83E\uDD8A Fox Tales", null, "https://fox.example"),
        Triple("हिन्दी चिट्ठा", null, "https://hindi.example"),
        Triple("Slate", MadeUpIcons.ico(16, MadeUpIcons.bitmap(16, 0xFF557788.toInt())), "https://slate.example"),
    )

    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        blogs.forEachIndexed { i, (name, picture, site) ->
            val id = i + 1L
            val key = picture?.let { "miniflux-${it.contentHashCode()}" }
            if (key != null) icons[key] = picture
            addFeed(id, name, siteUrl = site, icon = key)
            addEntry(id * 10, id, published = now - id * hour, title = "What the tide left behind, part $id", read = i % 3 == 1)
        }
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.show(rex: RexApp) {
        setContent { Box(Modifier.requiredSize(400.dp, 760.dp).testTag("window")) { App(rex, RecordingPlatform()) } }
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    /** Every blog on screen has its icon or its letter: none is still being read. */
    private fun ComposeUiTest.settle() = waitUntil {
        val names = onAllNodesWithTag("homeList").fetchSemanticsNodes().isNotEmpty()
        val rows = (1..blogs.size).count { onAllNodesWithTag("blog-$it").fetchSemanticsNodes().isNotEmpty() }
        names && count("blogIcon") + count("blogLetter") == rows
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.has(blog: Int, tag: String) =
        onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("blog-$blog")), useUnmergedTree = true)
    private fun ComposeUiTest.bounds(blog: Int, tag: String): Rect = has(blog, tag).fetchSemanticsNode().boundsInRoot

    /** Kept with the run, to be looked at. */
    private fun ComposeUiTest.keep(name: String) {
        val folder = File("build/home-pictures").also { it.mkdirs() }
        val picture = Image.makeFromBitmap(onNodeWithTag("window").captureToImage().asSkiaBitmap())
        File(folder, "$name.png").writeBytes(picture.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun aBlogHasItsIconOrItsLetterAndAllNamesStartAtOneEdge() = runComposeUiTest {
        show(app())
        for (blog in listOf(1, 2, 3, 4, 5)) has(blog, "blogIcon").assertExists()
        // None of its own, or the platform's
        for (blog in listOf(6, 7, 8)) has(blog, "blogLetter").assertExists()
        val names = (1..8).map { bounds(it, "blogName-$it") }
        assertEquals(1, names.map { it.left }.distinct().size, "one left edge: $names")
        for (blog in 1..8) {
            val mark = bounds(blog, if (blog <= 5) "blogIcon" else "blogLetter")
            val name = bounds(blog, "blogName-$blog")
            assertTrue(mark.height < name.height, "lower than the name's line, so no row is taller for it")
            assertEquals(name.center.y, mark.center.y, 1f)
            assertEquals(mark.width, mark.height, 0.5f)
        }
        // The name is all a screen reader hears, and all of the row still opens the blog's page
        assertEquals(listOf("3 Rivers Review"),
            onNodeWithText("3 Rivers Review").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        has(6, "blogLetter").performClick()
        onNodeWithTag("back").assertExists()
    }

    @Test
    fun everyIconCanBeSeenOnEveryTheme() = runComposeUiTest {
        val rex = app()
        show(rex)
        for (theme in ThemeChoice.entries.filter { it != ThemeChoice.System }) {
            runOnUiThread { rex.setTheme(theme) }
            waitForIdle()
            val background = theme.palette(false).background
            val drawn = (1..8).map { blog ->
                val pixels = has(blog, if (blog <= 5) "blogIcon" else "blogLetter").captureToImage().toPixelMap()
                val all = (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }
                all.maxOf { contrastRatio(it, background) }
            }
            // The orange square on sepia is the lowest, and plain to see
            assertTrue(drawn.all { it >= 2.2f }, "${theme.key}: $drawn")
            keep("home-${theme.key}")
        }
        // Colours that show are left as the site made them
        runOnUiThread { rex.setTheme(ThemeChoice.Dark) }
        waitForIdle()
        val lantern = has(1, "blogIcon").captureToImage().toPixelMap()
        val ground = lantern[lantern.width / 2, 2]
        val orange = Color(MadeUpIcons.ORANGE)
        assertTrue(kotlin.math.abs(ground.red - orange.red) + kotlin.math.abs(ground.green - orange.green) + kotlin.math.abs(ground.blue - orange.blue) < 0.05f, "$ground")
    }

    @Test
    fun theDigestShowsThemAsHomeDoes() = runComposeUiTest {
        val rex = app()
        for (blog in listOf(2L, 6L, 7L)) rex.repo.setLevel(blog, Level.Digest)
        show(rex)
        onNodeWithTag("tabDigest").performClick()
        waitUntil { onAllNodesWithTag("digestPost-20").fetchSemanticsNodes().isNotEmpty() && count("blogIcon") == 1 }
        assertEquals(2, count("blogLetter"), "no icon, and the platform's")
        keep("digest-light")
    }

    @Test
    fun iconsThatArriveAfterThePostsAppearByThemselves() = runComposeUiTest {
        val server = FakeFeedSource().apply {
            addFeed(1, "The Lantern Post", icon = "miniflux-1")
            addEntry(10, 1, published = now - hour)
        }
        val rex = testApp(server, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY) } }
        server.iconProblem = io.github.reosam.rex.source.SourceException.Server(500, "not now")
        runBlocking { rex.sync() }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { count("blogLetter") == 1 }
        server.iconProblem = null
        server.icons["miniflux-1"] = MadeUpIcons.square()
        runBlocking { rex.sync() }
        waitUntil { count("blogIcon") == 1 }
        assertEquals(0, count("blogLetter"))
    }
}
