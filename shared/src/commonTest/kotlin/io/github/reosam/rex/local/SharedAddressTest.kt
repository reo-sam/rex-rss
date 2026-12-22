package io.github.reosam.rex.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SharedAddressTest {
    @Test
    fun theAddressAlone() {
        assertEquals("https://blog.example/", addressInSharedText("https://blog.example/"))
        assertEquals("http://blog.example/2026/post?id=3", addressInSharedText("  http://blog.example/2026/post?id=3\n"))
        assertEquals("HTTPS://Blog.example", addressInSharedText("HTTPS://Blog.example"))
    }

    @Test
    fun aTitleThenTheAddress() {
        assertEquals("https://blog.example/a-post", addressInSharedText("A post, and more https://blog.example/a-post"))
        assertEquals("https://blog.example/a-post", addressInSharedText("एक लेख\nhttps://blog.example/a-post"))
        assertEquals("https://blog.example/a-post", addressInSharedText("\"A quotation\"\n https://blog.example/a-post#:~:text=A%20quotation"))
    }

    @Test
    fun theFirstOfTwoAddresses() {
        assertEquals("https://one.example/", addressInSharedText("https://one.example/ and https://two.example/"))
        // Even after one written without its scheme
        assertEquals("https://two.example/", addressInSharedText("www.one.example, https://two.example/"))
    }

    @Test
    fun noAddress() {
        assertNull(addressInSharedText(""))
        assertNull(addressInSharedText("Just some words. And e.g. a full stop"))
        assertNull(addressInSharedText("https://"))
        assertNull(addressInSharedText("https:// blog"))
        assertNull(addressInSharedText("ftp://files.example/www.zip"))
        assertNull(addressInSharedText("write to me@www.example"))
    }

    @Test
    fun anAddressWithoutItsScheme() {
        assertEquals("www.blog.example/post", addressInSharedText("Read this: www.blog.example/post."))
    }

    @Test
    fun theSentenceAroundItIsLeftOut() {
        assertEquals("https://blog.example/post", addressInSharedText("See https://blog.example/post."))
        assertEquals("https://blog.example/post", addressInSharedText("(See https://blog.example/post)"))
        assertEquals("https://blog.example/post", addressInSharedText("<https://blog.example/post>, she said"))
        assertEquals("https://wiki.example/Rex_(dog)", addressInSharedText("https://wiki.example/Rex_(dog)"))
        assertEquals("https://wiki.example/Rex_(dog)", addressInSharedText("(https://wiki.example/Rex_(dog))"))
    }

    @Test
    fun theSamePageUnderTwoAddresses() {
        val key = addressKey("https://blog.example")
        for (same in listOf("http://blog.example/", "https://www.blog.example/", "blog.example", "https://BLOG.example:443/#top")) {
            assertEquals(key, addressKey(same), same)
        }
        for (other in listOf("https://blog.example/feed", "https://blog.example/?feed=rss2", "https://my.blog.example/", "https://blog.example:8080")) {
            assertNotEquals(key, addressKey(other), other)
        }
        assertNull(addressKey(""))
        assertNull(addressKey("not an address"))
    }
}
