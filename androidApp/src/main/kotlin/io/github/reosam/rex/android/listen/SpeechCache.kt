package io.github.reosam.rex.android.listen

import io.github.reosam.rex.listen.SpeechFiles
import java.io.File

/** Listening's audio files: `speech/<entry>/<n>.wav` in the app's cache folder. */
class SpeechCache(private val root: File) : SpeechFiles {
    override fun path(entryId: Long, sentence: Int): String {
        val folder = File(root, entryId.toString())
        folder.mkdirs()
        return File(folder, "$sentence.wav").path
    }

    override fun delete(path: String) {
        File(path).delete()
    }

    override fun deleteEntry(entryId: Long) {
        File(root, entryId.toString()).deleteRecursively()
    }

    override fun totalBytes(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Everything, as when the service starts: files left by a listening that ended without cleaning up. */
    fun deleteAll() {
        root.deleteRecursively()
    }
}
