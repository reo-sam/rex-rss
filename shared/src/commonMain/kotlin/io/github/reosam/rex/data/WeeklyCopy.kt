package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The folder the weekly copy is kept in. Either call may throw: the folder can be deleted, or no longer Rex's to use. */
interface CopyFolder {
    /** The text of the file [name] in the folder, or null when there is no such file. */
    fun read(name: String): String?

    /** Writes [text] to the file [name], in place of what it held. */
    fun write(name: String, text: String)
}

/** Opens the folder at the address the platform gave when it was chosen. */
fun interface CopyFolders {
    fun open(address: String): CopyFolder
}

/** Where there's no folder to write to. */
val NoCopyFolders = CopyFolders { throw IllegalStateException("No folders here") }

/** How the weekly copy stands, for Settings. */
data class CopyState(
    /** The folder's address, as [CopyFolders] opens it. */
    val folder: String,
    /** What Settings calls the folder. */
    val folderName: String,
    /** When the last copy was written to this folder, in milliseconds since 1970; null before the first. */
    val last: Long? = null,
    /** True when the latest try failed; [last] is still the last that worked. */
    val failed: Boolean = false,
)

/**
 * Settings → Move or back up → "Keep a weekly copy" (M8): the file Export writes ([export]), kept as
 * [FILE_NAME] in a folder the user chose, with the copy before it as [PREVIOUS_NAME]. The folder is remembered
 * on this device only and is never in the file. When to write is the platform's to say: Android runs
 * [write] once a week, iPhone and the desktop call [writeIfDue] when Rex opens and when it syncs.
 */
class WeeklyCopy(
    private val db: RexDatabase,
    private val repo: RexRepository,
    private val folders: CopyFolders,
    private val now: () -> Long,
    private val export: () -> String,
) {
    private val writing = Mutex()
    private val _state = MutableStateFlow(stored())

    /** Null while the weekly copy is off. */
    val state: StateFlow<CopyState?> = _state.asStateFlow()

    private fun stored(): CopyState? {
        val folder = repo.value(KEY_FOLDER) ?: return null
        return CopyState(folder, repo.value(KEY_FOLDER_NAME).orEmpty(), repo.value(KEY_LAST)?.toLongOrNull(),
            repo.value(KEY_FAILED) == "1")
    }

    private fun forget() = listOf(KEY_FOLDER, KEY_FOLDER_NAME, KEY_LAST, KEY_FAILED).forEach { db.rexQueries.deleteValue(it) }

    /** Switches the copy on, or moves it to another folder, and writes the first one there. */
    suspend fun start(folder: String, folderName: String): Boolean {
        db.transaction {
            // The same folder chosen again keeps the date of its last copy
            if (repo.value(KEY_FOLDER) != folder) forget()
            repo.putValue(KEY_FOLDER, folder)
            repo.putValue(KEY_FOLDER_NAME, folderName)
        }
        _state.value = stored()
        return write()
    }

    /** Switches it off and forgets the folder. The copies in it stay. */
    fun stop() {
        db.transaction { forget() }
        _state.value = null
    }

    /** Follows the database after it was emptied (signing out, starting over). */
    internal fun reload() {
        _state.value = stored()
    }

    /** Writes a copy now: true when it is written, false when it couldn't be or the weekly copy is off. */
    suspend fun write(): Boolean = withContext(NonCancellable + Dispatchers.Default) {
        writing.withLock {
            val folder = repo.value(KEY_FOLDER) ?: return@withLock false
            val written = try {
                replace(folders.open(folder), export())
                true
            } catch (e: Exception) {
                false
            }
            db.transaction {
                // Switched off, or to another folder, while this was being written
                if (repo.value(KEY_FOLDER) != folder) return@transaction
                if (written) repo.putValue(KEY_LAST, now().toString())
                repo.putValue(KEY_FAILED, if (written) "0" else "1")
            }
            _state.value = stored()
            written
        }
    }

    /** Writes a copy if the last is a week old, or if the last try failed. Does nothing while it is off. */
    suspend fun writeIfDue(): Boolean = if (isDue()) write() else false

    private fun isDue(): Boolean {
        val state = stored() ?: return false
        val last = state.last ?: return true
        // A last copy from the future: the clock was set back
        return state.failed || now() - last >= WEEK_MS || last > now()
    }

    /**
     * Puts [text] in [folder], keeping the copy there now as the previous one. At every step one good copy is
     * in the folder, and what a write cut short left behind is never kept over the previous copy.
     */
    private fun replace(folder: CopyFolder, text: String) {
        val current = folder.read(FILE_NAME)
        if (current != null && SettingsTransfer.isSettingsFile(current)) folder.write(PREVIOUS_NAME, current)
        folder.write(FILE_NAME, text)
    }

    companion object {
        const val FILE_NAME = "rex-settings.json"
        const val PREVIOUS_NAME = "rex-settings-previous.json"
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

        internal const val KEY_FOLDER = "weeklyCopyFolder"
        internal const val KEY_FOLDER_NAME = "weeklyCopyFolderName"
        internal const val KEY_LAST = "weeklyCopyLast"
        internal const val KEY_FAILED = "weeklyCopyFailed"
    }
}
