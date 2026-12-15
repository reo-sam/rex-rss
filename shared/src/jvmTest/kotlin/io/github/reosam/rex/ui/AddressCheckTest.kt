package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddressCheckTest {
    @Test
    fun privateAndTailscaleAddressesDontWarn() {
        listOf(
            "http://100.64.0.1:8080", "http://100.127.255.254", "http://192.168.1.10/", "http://10.0.0.2:8080",
            "http://172.20.1.1", "http://127.0.0.1:8080", "http://localhost:8080", "http://nas:8080",
            "http://miniflux.tail1234.ts.net", "http://rss.lan", "http://[fd7a:115c:a1e0::1]:8080",
            "https://rss.example.org", "100.64.0.1:8080",
        ).forEach { assertFalse(needsUnencryptedWarning(it), it) }
    }

    @Test
    fun plainHttpToPublicAddressesWarns() {
        listOf("http://rss.example.org", "http://100.128.0.1", "http://8.8.8.8:8080", "http://172.32.0.1", "rss.example.org")
            .forEach { assertTrue(needsUnencryptedWarning(it), it) }
    }
}
