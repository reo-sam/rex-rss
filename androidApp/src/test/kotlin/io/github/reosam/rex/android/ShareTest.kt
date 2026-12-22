package io.github.reosam.rex.android

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Sharing a page to Rex (M8), with the whole app as Android starts it. No address here can be reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = RexApplication::class)
class ShareTest {
    private val app: RexApplication get() = ApplicationProvider.getApplicationContext()

    private fun send(text: CharSequence?) = Intent(Intent.ACTION_SEND).setType("text/plain")
        .apply { if (text != null) putExtra(Intent.EXTRA_TEXT, text) }

    /** Shares [text] as another app would, and returns what Rex then asks Android to open. */
    private fun share(text: CharSequence?): Intent {
        val activity = Robolectric.buildActivity(ShareActivity::class.java, send(text).setClass(app, ShareActivity::class.java)).create().get()
        assertTrue("it shows nothing itself", activity.isFinishing)
        return shadowOf(activity).nextStartedActivity
    }

    /** What the screen says: every text and editable text in the composition. */
    private fun texts(view: View): List<String> = when {
        view is RootForTest -> texts(view.semanticsOwner.unmergedRootSemanticsNode)
        view is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text) + node.children.flatMap { texts(it) }

    private fun waitFor(what: String, done: () -> Boolean) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (done()) return
            Thread.sleep(20)
        }
        throw AssertionError("Never saw $what")
    }

    @Test
    fun rexIsInTheShareSheetForText() {
        val found = app.packageManager.queryIntentActivities(send("https://blog.example/"), 0)
        assertEquals(listOf(ShareActivity::class.java.name), found.map { it.activityInfo.name })
        val image = Intent(Intent.ACTION_SEND).setType("image/png")
        assertTrue(app.packageManager.queryIntentActivities(image, 0).isEmpty())
    }

    @Test
    fun aShareOpensAddABlogWithTheAddress() {
        app.rex.startOnThisPhone()
        val open = share("A post https://blog.invalid/a-post")
        // As the launcher icon does, onto the screen already there: no second Rex, and nothing for Recents to repeat
        assertEquals(MainActivity::class.java.name, open.component?.className)
        assertEquals(Intent.ACTION_MAIN, open.action)
        assertNull(open.extras)
        assertNotNull(app.rex.sharedPage.value)

        val main = Robolectric.buildActivity(MainActivity::class.java, open).setup()
        val content = main.get().window.decorView
        waitFor("Add a blog with the address: ${texts(content)}") { "https://blog.invalid/a-post" in texts(content) }
        assertTrue("Add a blog" in texts(content))
        assertNull(app.rex.sharedPage.value)

        // With Rex already open, the next share arrives in the same screen
        share("https://other.invalid/")
        waitFor("the second address") { "https://other.invalid/" in texts(content) }
        assertFalse("https://blog.invalid/a-post" in texts(content))
        main.pause().stop().destroy()
    }

    @Test
    fun aShareWithoutAnAddressOrTextIsSafe() {
        app.rex.startOnThisPhone()
        share(null)
        assertNull(app.rex.sharedPage.value!!.address)
        share(android.text.SpannableString("Styled https://blog.invalid/"))
        assertEquals("https://blog.invalid/", app.rex.sharedPage.value!!.address)
    }
}
