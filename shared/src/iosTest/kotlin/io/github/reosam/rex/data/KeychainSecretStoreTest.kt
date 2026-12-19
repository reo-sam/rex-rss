package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeychainSecretStoreTest {
    /**
     * The simulator has no Keychain for a test that runs without an app around it: errSecNotAvailable
     * (-25291, what CI's simulator answers) or errSecMissingEntitlement (-34018). The app itself has one, so
     * the store is checked on a phone from Part 3 on.
     */
    private val noKeychainHere = setOf(-25291, -34018)

    @Test
    fun theKeyIsWrittenReadReplacedAndCleared() {
        // A service of its own, so the test never touches a key the app saved
        val store = KeychainSecretStore(service = "io.github.reosam.rex.test")
        try {
            store.writeApiKey("first-key")
        } catch (e: KeychainException) {
            if (e.status in noKeychainHere) {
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
