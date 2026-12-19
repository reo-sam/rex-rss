package io.github.reosam.rex.local

import io.github.reosam.rex.article.allowedProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebAddressTest {
    private val base = "http://a/b/c/d;p?q"

    /** RFC 3986, 5.4.1 and 5.4.2: every example, normal and abnormal. */
    @Test
    fun resolvesTheRfcExamples() {
        val cases = listOf(
            "g:h" to "g:h", "g" to "http://a/b/c/g", "./g" to "http://a/b/c/g", "g/" to "http://a/b/c/g/",
            "/g" to "http://a/g", "//g" to "http://g", "?y" to "http://a/b/c/d;p?y", "g?y" to "http://a/b/c/g?y",
            "#s" to "http://a/b/c/d;p?q#s", "g#s" to "http://a/b/c/g#s", "g?y#s" to "http://a/b/c/g?y#s",
            ";x" to "http://a/b/c/;x", "g;x" to "http://a/b/c/g;x", "g;x?y#s" to "http://a/b/c/g;x?y#s",
            "" to "http://a/b/c/d;p?q", "." to "http://a/b/c/", "./" to "http://a/b/c/", ".." to "http://a/b/",
            "../" to "http://a/b/", "../g" to "http://a/b/g", "../.." to "http://a/", "../../" to "http://a/",
            "../../g" to "http://a/g",
            "../../../g" to "http://a/g", "../../../../g" to "http://a/g", "/./g" to "http://a/g",
            "/../g" to "http://a/g", "g." to "http://a/b/c/g.", ".g" to "http://a/b/c/.g",
            "g.." to "http://a/b/c/g..", "..g" to "http://a/b/c/..g", "./../g" to "http://a/b/g",
            "./g/." to "http://a/b/c/g/", "g/./h" to "http://a/b/c/g/h", "g/../h" to "http://a/b/c/h",
            "g;x=1/./y" to "http://a/b/c/g;x=1/y", "g;x=1/../y" to "http://a/b/c/y",
            "g?y/./x" to "http://a/b/c/g?y/./x", "g?y/../x" to "http://a/b/c/g?y/../x",
            "g#s/./x" to "http://a/b/c/g#s/./x", "g#s/../x" to "http://a/b/c/g#s/../x",
            // The RFC's strict reading gives "http:g"; browsers, and the RFC's note on older parsers, read it as relative
            "http:g" to "http://a/b/c/g",
        )
        for ((reference, expected) in cases) {
            assertEquals(expected, WebAddress.resolve(base, reference), "\"$reference\"")
        }
    }

    @Test
    fun readsTheParts() {
        val a = WebAddress.parse("https://me@www.example.com:8443/a%20b/c?x=1&y=2#top")
        assertEquals("https", a.scheme)
        assertEquals("www.example.com", a.host)
        assertEquals("/a b/c", a.path)
        assertEquals("x=1&y=2", a.rawQuery)
        assertEquals("top", a.fragment)
        assertEquals("[::1]", WebAddress.parse("http://[::1]:8080/").host)
        assertNull(WebAddress.parse("/just/a/path").host)
        assertNull(WebAddress.parse("file:///etc/hosts").host)
    }

    @Test
    fun readsAddressesAsABrowserDoes() {
        // Tabs and line breaks inside are dropped, spaces around are trimmed
        assertEquals("https://example.com/a", WebAddress.resolve(base, "  https://exam\tple.com/\na  "))
        // Not a scheme name, so a relative path
        assertEquals("http://a/b/c/a%20b:c", WebAddress.resolve(base, "a b:c"))
        // No base to resolve against
        assertNull(WebAddress.resolve("", "g"))
        assertNull(WebAddress.resolve("/relative", "g"))
        // An absolute address needs no base
        assertEquals("https://x.example/a", WebAddress.resolve("", "https://x.example/./a"))
        // Backslashes read as slashes in web addresses, not in others
        assertEquals("https://blog.example/a/b", WebAddress.resolve("https://blog.example/x", "/a\\b"))
        assertEquals("https://blog.example/x?a\\b", WebAddress.resolve("https://blog.example/x", "?a\\b"))
        // Spaces and quotes escaped, as a browser would send them
        assertEquals("https://blog.example/a%20b/c%22d?q=x%20y", WebAddress.resolve("https://blog.example/", "a b/c\"d?q=x y"))
        // No host, or one no browser accepts
        assertNull(WebAddress.resolve("https://blog.example/", "///triple"))
        assertNull(WebAddress.resolve("https://blog.example/", "https://ex ample.com/"))
        assertNull(WebAddress.resolve("https://blog.example/", "https://ex%20ample.com/"))
        assertEquals("mailto:a@b.example", WebAddress.resolve("https://blog.example/", "mailto:a@b.example"))
    }

    @Test
    fun checksSchemesAfterResolving() {
        val web = listOf("http", "https")
        val page = "https://blog.example/post"
        assertTrue(allowedProtocol(page, "https://x.example/", web))
        assertTrue(allowedProtocol(page, "/images/a.png", web))
        assertTrue(allowedProtocol(page, "HTTPS://x.example/", web))
        assertFalse(allowedProtocol(page, "javascript:alert(1)", web))
        assertFalse(allowedProtocol(page, " javascript:alert(1)", web))
        assertFalse(allowedProtocol(page, "java\tscript:alert(1)", web))
        assertFalse(allowedProtocol(page, "java\nscript:alert(1)", web))
        assertFalse(allowedProtocol(page, "JaVaScRiPt:alert(1)", web))
        assertFalse(allowedProtocol(page, "data:text/html,hi", web))
        assertFalse(allowedProtocol(page, "vbscript:x", web))
        assertTrue(allowedProtocol(page, "data:image/png;base64,AAAA", web + "data"))
        assertTrue(allowedProtocol(page, "mailto:me@example.com", web + "mailto"))
        // Relative, with no page to resolve it against
        assertFalse(allowedProtocol("", "a.png", web))
        // A place in the page
        assertTrue(allowedProtocol("", "#fn1", web + "#"))
        assertFalse(allowedProtocol("", "#fn 1", web + "#"))
        assertFalse(allowedProtocol("", "#fn1", web))
    }
}
