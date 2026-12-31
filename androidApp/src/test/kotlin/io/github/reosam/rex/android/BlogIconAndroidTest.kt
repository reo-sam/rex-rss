package io.github.reosam.rex.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FeedResponse
import io.github.reosam.rex.local.IconFinder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** Icon files as Android's own decoder and AndroidSVG take them. All are made up here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlogIconAndroidTest {
    private fun png(side: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawCircle(side / 2f, side / 2f, side / 3f, Paint().apply { color = Color.RED })
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** What phone-only mode makes of a site whose icon is [file]. */
    private fun taken(file: ByteArray): Boolean = runBlocking {
        val site = FeedFetcher { url, _, _ -> FeedResponse.Fetched(url, null, null, null, if (url.endsWith(".ico")) file else "<html></html>".toByteArray()) }
        IconFinder(site, site).find("https://blog.example/", "https://blog.example/feed", "", emptyList()) is IconFinder.Result.Found
    }

    @Test
    fun picturesAndDrawingsAreTakenAndOtherFilesAreNot() {
        assertTrue("a PNG", taken(png(32)))
        assertTrue("a large one", taken(png(400)))
        assertTrue("an SVG", taken("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 9 9\"><circle cx=\"4\" cy=\"4\" r=\"3\" fill=\"green\"/></svg>".toByteArray()))
        assertEquals("a page", false, taken("<html>Not found</html>".toByteArray()))
        assertEquals("a dot", false, taken(png(1)))
        assertEquals("one cut short", false, taken(png(32).copyOf(50)))
        assertEquals("too many dots", false, taken(png(2100)))
    }
}
