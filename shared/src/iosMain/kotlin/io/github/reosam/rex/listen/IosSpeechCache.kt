package io.github.reosam.rex.listen

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask

/** Listening's audio files on iPhone: `speech/<entry>/<n>.wav` in the app's caches folder, as on Android. */
@OptIn(ExperimentalForeignApi::class)
internal class IosSpeechCache(private val root: String = "${cachesFolder()}/speech") : SpeechFiles {
    private val disk = NSFileManager.defaultManager

    override fun path(entryId: Long, sentence: Int): String {
        disk.createDirectoryAtPath("$root/$entryId", withIntermediateDirectories = true, attributes = null, error = null)
        return "$root/$entryId/$sentence.wav"
    }

    override fun delete(path: String) {
        disk.removeItemAtPath(path, null)
    }

    override fun deleteEntry(entryId: Long) = delete("$root/$entryId")

    override fun totalBytes(): Long = disk.subpathsOfDirectoryAtPath(root, null).orEmpty().sumOf { name ->
        if (!name.toString().endsWith(".wav")) return@sumOf 0L
        when (val size = disk.attributesOfItemAtPath("$root/$name", null)?.get(NSFileSize)) {
            is NSNumber -> size.longLongValue
            is Number -> size.toLong()
            else -> 0L
        }
    }

    /** Everything, as when listening first starts: files left by a listening that ended without cleaning up. */
    fun deleteAll() = delete(root)
}

private fun cachesFolder(): String =
    NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
        ?: NSTemporaryDirectory().trimEnd('/')
