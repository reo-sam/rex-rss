package io.github.reosam.rex.data

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileSecretStoreTest {
    @Test
    fun keyFileIsReadableOnlyByTheUser() {
        val file = createTempDirectory("rex").resolve("api-key").toFile()
        val store = FileSecretStore(file)
        assertNull(store.readApiKey())
        store.writeApiKey("abc123")
        assertEquals("abc123", store.readApiKey())
        if (file.toPath().fileSystem.supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        }
        store.clear()
        assertNull(store.readApiKey())
    }
}
