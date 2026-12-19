package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeychainSecretStoreTest {
    /** errSecMissingEntitlement: the simulator can refuse the Keychain to a test that runs without an app. */
    private val missingEntitlement = -34018

    @Test
    fun theKeyIsWrittenReadReplacedAndCleared() {
        // A service of its own, so the test never touches a key the app saved
        val store = KeychainSecretStore(service = "io.github.reosam.rex.test")
        try {
            store.writeApiKey("first-key")
        } catch (e: KeychainException) {
            if (e.status == missingEntitlement) {
                println("KeychainSecretStoreTest: no Keychain for a test without an app (status ${e.status}); not checked")
                return
            }
            throw AssertionError("Keychain refused the key with status ${e.status}", e)
        }
        assertEquals("first-key", store.readApiKey())
        store.writeApiKey("second key ✓")
        assertEquals("second key ✓", store.readApiKey(), "a new key replaces the old one")
        store.clear()
        assertNull(store.readApiKey())
        store.clear()
        println("KeychainSecretStoreTest: Keychain written, read, replaced and cleared")
    }
}
