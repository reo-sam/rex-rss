package io.github.reosam.rex.data

/** Where the API key lives: the Android Keystore on phones, a private file on desktop. */
interface SecretStore {
    fun readApiKey(): String?
    fun writeApiKey(key: String)
    fun clear()
}

/** For tests and previews. */
class MemorySecretStore(private var key: String? = null) : SecretStore {
    override fun readApiKey() = key
    override fun writeApiKey(key: String) { this.key = key }
    override fun clear() { key = null }
}
