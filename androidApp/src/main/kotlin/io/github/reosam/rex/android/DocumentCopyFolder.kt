package io.github.reosam.rex.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.reosam.rex.data.CopyFile
import io.github.reosam.rex.data.CopyFolder
import java.io.IOException

/**
 * A folder chosen in Android's folder picker, for the weekly copy of the settings: [tree] is the address the
 * picker gave, which Rex may use for as long as it holds the permission (see [keepOnly]).
 */
class DocumentCopyFolder(context: Context, private val tree: Uri) : CopyFolder {
    private val resolver = context.contentResolver
    private val folderId = DocumentsContract.getTreeDocumentId(tree)

    /** The folder's name as its app gives it, such as Rex; empty when it can't be asked. */
    val name: String
        get() = runCatching {
            val folder = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)
            resolver.query(folder, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty()

    private fun find(name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        // No answer at all is how a folder that's gone shows
        val found = resolver.query(children, columns, null, null) ?: throw IOException("No such folder")
        return found.use {
            while (it.moveToNext()) {
                if (it.getString(1) == name) return@use DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
            }
            null
        }
    }

    override fun list(): List<CopyFile> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        val found = resolver.query(children, columns, null, null) ?: throw IOException("No such folder")
        return found.use {
            // An app may leave out what it doesn't know: 0 then, which says so
            fun number(column: String): Long {
                val at = it.getColumnIndex(column)
                return if (at < 0 || it.isNull(at)) 0 else it.getLong(at)
            }
            val name = it.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
            buildList {
                while (it.moveToNext()) add(CopyFile(it.getString(name).orEmpty(), number(Document.COLUMN_LAST_MODIFIED), number(Document.COLUMN_SIZE)))
            }
        }
    }

    override fun read(name: String): String? {
        val file = find(name) ?: return null
        val input = resolver.openInputStream(file) ?: throw IOException("Can't read $name")
        return input.use { it.readBytes().decodeToString() }
    }

    override fun write(name: String, text: String) {
        val file = find(name) ?: DocumentsContract.createDocument(
            resolver, DocumentsContract.buildDocumentUriUsingTree(tree, folderId), "application/json", name,
        ) ?: throw IOException("Can't create $name")
        // "wt": what the file held goes, even when the new text is shorter
        val output = resolver.openOutputStream(file, "wt") ?: throw IOException("Can't write $name")
        output.use { it.write(text.encodeToByteArray()) }
    }

    companion object {
        private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Keeps Rex's permission for [tree] across restarts and gives back any other; null gives back all. */
        fun keepOnly(context: Context, tree: Uri?) {
            val resolver = context.contentResolver
            // Refused by an app that lends its folder only for now: the copy then says so once that ends
            if (tree != null) runCatching { resolver.takePersistableUriPermission(tree, READ_WRITE) }
            for (held in resolver.persistedUriPermissions) {
                if (held.uri != tree) runCatching { resolver.releasePersistableUriPermission(held.uri, READ_WRITE) }
            }
        }
    }
}
