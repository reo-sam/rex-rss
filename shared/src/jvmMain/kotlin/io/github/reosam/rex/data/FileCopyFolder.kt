package io.github.reosam.rex.data

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.swing.filechooser.FileSystemView

/** Desktop: the weekly copy's folder on disk. It is never made again when it's gone, so a drive that isn't there shows. */
class FileCopyFolder(private val dir: File) : CopyFolder {
    private fun file(name: String): File {
        if (!dir.isDirectory) throw IOException("No such folder")
        return File(dir, name)
    }

    override fun list(): List<CopyFile> =
        (dir.listFiles() ?: throw IOException("No such folder")).filter { it.isFile }.map { CopyFile(it.name, it.lastModified(), it.length()) }

    override fun read(name: String): String? = file(name).takeIf { it.exists() }?.readText()

    /** Written beside the file and then put in its place, so the file is always whole. */
    override fun write(name: String, text: String) {
        val file = file(name)
        val new = File(dir, "$name.new")
        try {
            new.writeText(text)
            try {
                Files.move(new.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(new.toPath(), file.toPath(), REPLACE_EXISTING)
            }
        } finally {
            new.delete()
        }
    }
}

/**
 * The user's Documents folder, for suggesting Documents/Rex: on Windows wherever Windows keeps it (OneDrive,
 * often); on Linux the one the desktop names in user-dirs.dirs under [config], or Documents under [home].
 */
fun documentsDir(
    windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows"),
    home: File = File(System.getProperty("user.home")),
    config: File = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() }?.let(::File) ?: File(home, ".config"),
): File {
    if (windows) return FileSystemView.getFileSystemView().defaultDirectory
    // XDG_DOCUMENTS_DIR="$HOME/Dokumente"
    val named = runCatching { File(config, "user-dirs.dirs").readLines() }.getOrNull().orEmpty()
        .firstNotNullOfOrNull { Regex("""^\s*XDG_DOCUMENTS_DIR="(.+)"\s*$""").find(it)?.groupValues?.get(1) }
        ?.replace("\$HOME", home.path)?.let(::File)
    return named?.takeIf { it.isAbsolute && it.isDirectory } ?: File(home, "Documents")
}
