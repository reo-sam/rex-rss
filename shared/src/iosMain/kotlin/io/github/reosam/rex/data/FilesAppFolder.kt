package io.github.reosam.rex.data

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile

/**
 * iPhone: Rex's own folder in the Files app (On My iPhone → Rex), where the weekly copy goes. It is the app's
 * Documents folder, which UIFileSharingEnabled and LSSupportsOpeningDocumentsInPlace in Info.plist show there,
 * so nothing else of Rex's may be kept in it: the database and crash reports are in Application Support.
 * iOS moves the folder when the app is updated, so its path is asked for each time and never stored.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class FilesAppFolder(private val dir: String = documentsDir()) : CopyFolder {
    override fun list(): List<CopyFile> {
        val files = NSFileManager.defaultManager
        val names = files.contentsOfDirectoryAtPath(dir, null) ?: error("No such folder")
        return names.filterIsInstance<String>().map { name ->
            val about = files.attributesOfItemAtPath("$dir/$name", null)
            CopyFile(name, milliseconds(about?.get(NSFileModificationDate) as? NSDate), (about?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0)
        }
    }

    override fun read(name: String): String? {
        val path = "$dir/$name"
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return null
        val data = NSData.dataWithContentsOfFile(path) ?: error("Can't read $name")
        // Not text at all: nothing worth keeping, which an empty file says too
        return NSString.create(data, NSUTF8StringEncoding)?.toString().orEmpty()
    }

    override fun write(name: String, text: String) {
        val written = NSString.create(string = text)
            .writeToFile("$dir/$name", atomically = true, encoding = NSUTF8StringEncoding, error = null)
        check(written) { "Can't write $name" }
    }
}

/** [date] in milliseconds since 1970; 0 for none. */
internal fun milliseconds(date: NSDate?): Long = date?.let { (it.timeIntervalSince1970 * 1000).toLong() } ?: 0

private fun documentsDir(): String =
    NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
        ?: error("No Documents folder")
