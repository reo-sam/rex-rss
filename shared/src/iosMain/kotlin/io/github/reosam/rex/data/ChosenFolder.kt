package io.github.reosam.rex.data

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSFileCoordinator
import platform.Foundation.NSFileCoordinatorWritingForReplacing
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLContentModificationDateKey
import platform.Foundation.NSURLFileSizeKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToFile
import kotlin.random.Random

/**
 * iPhone: the folder other devices share through (M8 Part 3), chosen in the Files app's picker, in iCloud Drive or
 * another app's storage. Rex may use it for as long as it keeps the bookmark iOS made of it, which needs no iCloud
 * entitlement. There is one such folder at a time. Files are read and written through a file coordinator, which
 * has iCloud fetch a file that isn't on the phone yet and keeps Rex and the sync out of each other's way.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class ChosenFolder : CopyFolder {
    private fun <T> inFolder(use: (NSURL) -> T): T {
        val folder = kept() ?: error("No such folder")
        val lent = folder.startAccessingSecurityScopedResource()
        try {
            return use(folder)
        } finally {
            if (lent) folder.stopAccessingSecurityScopedResource()
        }
    }

    override fun list(): List<CopyFile> = inFolder { folder ->
        val keys = listOf(NSURLContentModificationDateKey, NSURLFileSizeKey)
        val files = NSFileManager.defaultManager.contentsOfDirectoryAtURL(folder, keys, 0u, null) ?: error("No such folder")
        files.filterIsInstance<NSURL>().map { file ->
            val about = file.resourceValuesForKeys(keys, null)
            CopyFile(realName(file.lastPathComponent.orEmpty()), milliseconds(about?.get(NSURLContentModificationDateKey) as? NSDate),
                (about?.get(NSURLFileSizeKey) as? NSNumber)?.longLongValue ?: 0)
        }
    }

    override fun read(name: String): String? {
        if (list().none { it.name == name }) return null
        return inFolder { folder ->
            var data: NSData? = null
            coordinated("read $name") { files, error ->
                files.coordinateReadingItemAtURL(file(folder, name), 0u, error) { at -> data = at?.let { NSData.dataWithContentsOfURL(it) } }
            }
            // Not text at all: nothing worth keeping, which an empty file says too
            NSString.create(data ?: error("Can't read $name"), NSUTF8StringEncoding)?.toString().orEmpty()
        }
    }

    override fun write(name: String, text: String) = inFolder { folder ->
        var written = false
        coordinated("write $name") { files, error ->
            files.coordinateWritingItemAtURL(file(folder, name), NSFileCoordinatorWritingForReplacing, error) { at ->
                written = at?.path?.let {
                    NSString.create(string = text).writeToFile(it, atomically = true, encoding = NSUTF8StringEncoding, error = null)
                } ?: false
            }
        }
        check(written) { "Can't write $name" }
    }

    /** Runs [use] with a file coordinator; fails with iOS's own reason when the coordinator wouldn't let it at the file. */
    private fun coordinated(what: String, use: (NSFileCoordinator, CPointer<ObjCObjectVar<NSError?>>) -> Unit) = memScoped {
        val reason = alloc<ObjCObjectVar<NSError?>>()
        use(NSFileCoordinator(filePresenter = null), reason.ptr)
        reason.value?.let { error("Can't $what: ${it.domain} ${it.code}") }
    }

    private fun file(folder: NSURL, name: String): NSURL = folder.URLByAppendingPathComponent(name) ?: error("Can't name $name")

    companion object {
        private const val KEY = "sharedFolder"
        private const val ADDRESS = "chosen-folder:"

        /** Whether [address] stands for the folder kept here, and not for Rex's own in the Files app. */
        fun isAt(address: String): Boolean = address.startsWith(ADDRESS)

        /** Keeps [folder], just chosen, across restarts, in place of any before it; returns the address that stands for it, or null when iOS won't lend it. */
        fun keep(folder: NSURL): String? {
            val lent = folder.startAccessingSecurityScopedResource()
            try {
                val bookmark = folder.bookmarkDataWithOptions(0u, null, null, null) ?: return null
                NSUserDefaults.standardUserDefaults.setObject(bookmark, KEY)
                return ADDRESS + Random.nextLong().toULong().toString(16)
            } finally {
                if (lent) folder.stopAccessingSecurityScopedResource()
            }
        }

        private fun kept(): NSURL? {
            val bookmark = NSUserDefaults.standardUserDefaults.dataForKey(KEY) ?: return null
            return memScoped {
                val stale = alloc<BooleanVar>()
                val folder = NSURL.URLByResolvingBookmarkData(bookmark, 0u, null, stale.ptr, null)
                // Moved or renamed, say: iOS found it, and asks for a new bookmark
                if (folder != null && stale.value) keep(folder)
                folder
            }
        }

        /** The name behind the stand-in iCloud leaves for a file that isn't on the phone: .rex-settings.json.icloud. */
        internal fun realName(name: String): String =
            if (name.startsWith(".") && name.endsWith(".icloud")) name.removePrefix(".").removeSuffix(".icloud") else name
    }
}
