package io.github.reosam.rex.data

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions

/** The user's config folder for Rex: XDG on Linux, Application Support on macOS, %APPDATA% on Windows. */
fun desktopConfigDir(): File {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val home = System.getProperty("user.home")
    val dir = when {
        os.contains("win") -> File(System.getenv("APPDATA") ?: "$home\\AppData\\Roaming", "Rex")
        os.contains("mac") -> File(home, "Library/Application Support/Rex")
        else -> File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.config", "rex")
    }
    dir.mkdirs()
    return dir
}

/**
 * Desktop: the API key in a file readable only by the user (mode 600 on Linux and macOS, an ACL with
 * only the owner on Windows).
 */
class FileSecretStore(private val file: File = File(desktopConfigDir(), "api-key")) : SecretStore {
    override fun readApiKey(): String? = file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    override fun writeApiKey(key: String) {
        file.parentFile?.mkdirs()
        val path = file.toPath()
        Files.deleteIfExists(path)
        val posix = path.fileSystem.supportedFileAttributeViews().contains("posix")
        if (posix) {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } else {
            Files.createFile(path)
            restrictToOwner(path)
        }
        file.writeText(key)
    }

    override fun clear() {
        file.delete()
    }

    private fun restrictToOwner(path: java.nio.file.Path) {
        val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: run {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
            return
        }
        val owner = view.owner
        val entry = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
            .setPermissions(AclEntryPermission.entries.toSet()).build()
        view.acl = listOf(entry)
    }
}
