package io.github.reosam.rex.data

import app.cash.sqldelight.coroutines.asFlow
import io.github.reosam.rex.db.RexDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The folder the weekly copy is kept in. Every call may throw: the folder can be deleted, or no longer Rex's to use. */
interface CopyFolder {
    /** The files in the folder; others than Rex's may be among them. */
    fun list(): List<CopyFile>

    /** The text of the file [name] in the folder, or null when there is no such file. */
    fun read(name: String): String?

    /** Writes [text] to the file [name], in place of what it held. */
    fun write(name: String, text: String)
}

/** A file in the folder: when it was last [modified], in milliseconds (0 when the folder can't say), and its [size] in bytes. */
data class CopyFile(val name: String, val modified: Long, val size: Long)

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
    /** How sharing levels and rules through the folder stands; null while it is off. */
    val sharing: SharingState? = null,
)

/** Sharing, for Settings. */
data class SharingState(
    /** When this device and the folder's file last held the same; null before the first time. */
    val last: Long? = null,
    /** When a change from another device was last taken in; null when none was. */
    val taken: Long? = null,
    /** Why the latest try didn't share everything; null when it did. */
    val trouble: SharingTrouble? = null,
)

enum class SharingTrouble {
    /** The folder couldn't be read or written. */
    Folder,

    /** A file in it is cut short, or not Rex's: perhaps still arriving from another device. */
    Damaged,

    /** A file in it is from a newer Rex. */
    Newer,
}

/**
 * Settings → Move or back up → "Keep a weekly copy" (M8): the file Export writes, kept as [FILE_NAME] in a folder
 * the user chose, with the copy before it as [PREVIOUS_NAME]. The folder is remembered on this device only and is
 * never in the file. When to write is the platform's to say: Android runs [write] once a week, iPhone and the
 * desktop call [writeIfDue] when Rex opens and when it syncs.
 *
 * Two devices may use one folder, when the user's own sync tool keeps it in step. So whatever writes the file
 * first reads what is there and writes the merge of that and this device's own (see SharedItems.kt). With
 * "Share levels and rules through this folder" on, [share] also takes the merge into this device's database.
 * That database stays the only thing screens read; the file is a meeting point.
 */
class WeeklyCopy(
    private val db: RexDatabase,
    private val repo: RexRepository,
    private val folders: CopyFolders,
    private val now: () -> Long,
    private val transfer: SettingsTransfer,
    /** Called once another device's changes are in the database. */
    private val onTaken: () -> Unit = {},
    private val server: () -> String,
) {
    private val shared get() = transfer.shared
    private val writing = Mutex()
    private val _state = MutableStateFlow(stored())

    /** Null while the weekly copy is off. */
    val state: StateFlow<CopyState?> = _state.asStateFlow()

    private fun stored(): CopyState? {
        val folder = repo.value(KEY_FOLDER) ?: return null
        return CopyState(folder, repo.value(KEY_FOLDER_NAME).orEmpty(), repo.value(KEY_LAST)?.toLongOrNull(),
            repo.value(KEY_FAILED) == "1", if (!isSharing) null else SharingState(repo.value(KEY_SHARED_LAST)?.toLongOrNull(),
                repo.value(KEY_SHARED_TAKEN)?.toLongOrNull(),
                repo.value(KEY_SHARED_TROUBLE)?.let { t -> SharingTrouble.entries.firstOrNull { it.name == t } }))
    }

    private val isSharing get() = repo.value(KEY_SHARING) == "1"

    private fun forget(keys: List<String>) = keys.forEach { db.rexQueries.deleteValue(it) }

    /**
     * Switches the copy on, or moves it to another folder, and writes the first one there. Sharing stays as it is,
     * or is switched on too with [share] (iPhone, where sharing needs a folder of its own).
     */
    suspend fun start(folder: String, folderName: String, share: Boolean = false): Boolean {
        db.transaction {
            // The same folder chosen again keeps the date of its last copy
            if (repo.value(KEY_FOLDER) != folder) {
                forget(OF_THE_COPY)
                forget(OF_ITS_FOLDER)
            }
            repo.putValue(KEY_FOLDER, folder)
            repo.putValue(KEY_FOLDER_NAME, folderName)
            if (share) repo.putValue(KEY_SHARING, "1")
        }
        _state.value = stored()
        return write()
    }

    /** Switches it off, sharing with it, and forgets the folder. The copies in it stay. */
    fun stop() {
        db.transaction { forget(OF_THE_COPY + OF_ITS_FOLDER + KEY_SHARING) }
        _state.value = null
    }

    /** "Share levels and rules through this folder": this device joins the others that use the folder. Nothing happens while the copy is off. */
    suspend fun startSharing() {
        if (repo.value(KEY_FOLDER) == null) return
        repo.putValue(KEY_SHARING, "1")
        _state.value = stored()
        share()
    }

    /** This device keeps the levels and rules it has, and from now on only backs up into the folder. */
    fun stopSharing() {
        db.transaction { forget(OF_ITS_FOLDER + KEY_SHARING) }
        _state.value = stored()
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
                meet(folder, weekly = true)
                true
            } catch (e: Exception) {
                false
            }
            db.transaction {
                // Switched off, or to another folder, while this was being written
                if (repo.value(KEY_FOLDER) != folder) return@transaction
                if (written) repo.putValue(KEY_LAST, now().toString())
                else if (isSharing) repo.putValue(KEY_SHARED_TROUBLE, SharingTrouble.Folder.name)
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
     * With sharing on, brings this device and the folder's files together: takes in what other devices changed,
     * and writes what they don't have yet. When neither side changed since the last time, it only looks at the
     * files' dates and sizes. Never throws; what went wrong is in [state], and the next call tries again.
     *
     * A folder on a network drive or in iCloud can keep an app waiting. So this waits [PATIENCE_MS] at most, and
     * what was begun goes on meanwhile: a sync is never held up for longer.
     */
    suspend fun share() {
        if (repo.value(KEY_FOLDER) == null || !isSharing) return
        withTimeoutOrNull(PATIENCE_MS) {
            sharingNow?.join()
            meeting.launch { shareNow() }.also { sharingNow = it }.join()
        }
    }

    private val meeting = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sharingNow: Job? = null

    private suspend fun shareNow() {
        writing.withLock {
            val folder = repo.value(KEY_FOLDER) ?: return
            if (!isSharing) return
            try {
                if (inStep(folder)) repo.putValue(KEY_SHARED_LAST, now().toString()) else meet(folder, weekly = false)
            } catch (e: Exception) {
                db.transaction { if (repo.value(KEY_FOLDER) == folder && isSharing) repo.putValue(KEY_SHARED_TROUBLE, SharingTrouble.Folder.name) }
            }
            _state.value = stored()
        }
    }

    /** Emits when something shared may have changed here; most of the time nothing has, which [share] finds out at once. */
    internal fun changes(): Flow<Unit> = db.rexQueries.run {
        merge(sharedLevels().asFlow(), sharedFeedSettings().asFlow(), allRules().asFlow(), allDislikes().asFlow(),
            sharedLevelAnswers().asFlow(), sharedRuleAnswers().asFlow(), removedItems().asFlow(), allFeeds().asFlow(), localFeeds().asFlow(),
            // Sharing keeps its own notes in the same table: only a change of these counts
            valuesOf(SharedSetting.entries.flatMap { listOf(it.key, it.stampKey) }).asFlow().map { it.executeAsList() }.distinctUntilChanged())
    }.map { }

    /** Whether the files are the ones read last, and nothing shared changed here since. */
    private fun inStep(folder: String): Boolean {
        val seen = repo.value(KEY_SEEN)?.ifEmpty { null } ?: return false
        if (seenAs(sharedFiles(folders.open(folder))) != seen) return false
        return db.transactionWithResult { shared.print(shared.own(), waiting()) } == repo.value(KEY_PRINT)
    }

    private fun waiting() = repo.value(KEY_WAITING) == "1"

    private fun sharedFiles(place: CopyFolder): List<CopyFile> = place.list().filter { isSharedFile(it.name) }.sortedBy { it.name }

    /** The files' dates and sizes, to tell later whether any changed; empty, which never matches, where the folder gives no dates. */
    private fun seenAs(files: List<CopyFile>): String =
        if (files.any { it.modified <= 0L }) "" else files.joinToString("\n") { "${it.name}/${it.modified}/${it.size}" }

    /** Reads the folder's files, merges them with what is here, and writes the merge: always when [weekly], otherwise when the file lacks something. */
    private fun meet(folder: String, weekly: Boolean) {
        val place = folders.open(folder)
        val listed = sharedFiles(place)
        var seen = seenAs(listed)
        var trouble: SharingTrouble? = null
        var main: SharedSet? = null
        var mainText: String? = null
        var mainNow: SettingsTransfer.FolderFile? = null
        val sets = mutableListOf<SharedSet>()
        for (file in listed) {
            val text = place.read(file.name) ?: continue
            val read = transfer.readFolderFile(text)
            when (read) {
                is SettingsTransfer.FolderFile.Shared -> sets += read.set
                SettingsTransfer.FolderFile.WithoutTimes -> {}
                SettingsTransfer.FolderFile.Damaged -> trouble = trouble ?: SharingTrouble.Damaged
                SettingsTransfer.FolderFile.Newer -> trouble = SharingTrouble.Newer
            }
            if (file.name == FILE_NAME) {
                main = (read as? SettingsTransfer.FolderFile.Shared)?.set
                mainText = text
                mainNow = read
            }
        }
        var sharing = false
        val (merged, taken) = db.transactionWithResult {
            // Reading can take a while. Rex signed out or moved to another folder meanwhile: these files aren't its any more
            check(repo.value(KEY_FOLDER) == folder) { "Another folder by now" }
            sharing = isSharing
            val own = shared.own()
            val merged = mergeShared(own, sets, now())
            merged to if (sharing) shared.apply(own, merged) else Taken()
        }
        if (taken.changed) onTaken()
        val mayWrite = weekly || when (mainNow) {
            SettingsTransfer.FolderFile.Newer -> false
            // Half of it may have arrived so far; one that stays this way is written over in the end
            SettingsTransfer.FolderFile.Damaged -> staysDamaged(listed.first { it.name == FILE_NAME })
            else -> true
        }
        if (weekly || mayWrite && (main == null || merged.addsTo(main))) {
            val text = transfer.export(server(), merged)
            // The week-old copy stays through the week's changes, so it is there when a change was a mistake. At every
            // step one good copy is in the folder, and what a write cut short left behind is never kept over it
            if (weekly && mainText != null && SettingsTransfer.isSettingsFile(mainText)) place.write(PREVIOUS_NAME, mainText)
            place.write(FILE_NAME, text)
            if (trouble == SharingTrouble.Damaged && sets.size + 1 == listed.size && mainNow == SettingsTransfer.FolderFile.Damaged) trouble = null
            val after = sharedFiles(place)
            // Another device's file put in its place meanwhile must be read, not taken for this one
            val ours = after.firstOrNull { it.name == FILE_NAME }?.size == text.encodeToByteArray().size.toLong()
            seen = if (ours && after.filter { it.name != FILE_NAME } == listed.filter { it.name != FILE_NAME }) seenAs(after) else ""
        }
        if (!sharing) return
        db.transaction {
            if (repo.value(KEY_FOLDER) != folder || !isSharing) return@transaction
            repo.putValue(KEY_SEEN, if (trouble == null) seen else "")
            repo.putValue(KEY_WAITING, if (taken.waiting) "1" else "0")
            repo.putValue(KEY_PRINT, shared.print(shared.own(), taken.waiting))
            if (taken.changed) repo.putValue(KEY_SHARED_TAKEN, now().toString())
            if (trouble == null) {
                repo.putValue(KEY_SHARED_LAST, now().toString())
                forget(listOf(KEY_SHARED_TROUBLE, KEY_DAMAGED))
            } else {
                repo.putValue(KEY_SHARED_TROUBLE, trouble.name)
            }
        }
    }

    /** Whether the damaged [file] has stood unchanged for a while, which one still arriving wouldn't. */
    private fun staysDamaged(file: CopyFile): Boolean {
        val stands = "${file.modified}/${file.size}"
        val (was, since) = repo.value(KEY_DAMAGED)?.split(' ')?.takeIf { it.size == 2 } ?: listOf("", "")
        if (was == stands) return now() - (since.toLongOrNull() ?: now()) >= DAMAGED_FOR_MS
        repo.putValue(KEY_DAMAGED, "$stands ${now()}")
        return false
    }

    companion object {
        const val FILE_NAME = "rex-settings.json"
        const val PREVIOUS_NAME = "rex-settings-previous.json"
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

        /** How long after the last change here the file is written. */
        const val SHARE_AFTER_MS = 30_000L

        /** How long [share] keeps its caller waiting for the folder. */
        const val PATIENCE_MS = 10_000L

        /** How long the shared file must have been unreadable, unchanged, before it is written over. */
        const val DAMAGED_FOR_MS = 10L * 60 * 1000

        private val exported = Regex("""rex-settings-\d{4}-\d{2}-\d{2}( ?\(\d+\))?\.json""")

        /**
         * Whether the file [name] is part of sharing: [FILE_NAME], or the copy a sync tool makes of it when two
         * devices write at once, such as rex-settings-PC-NAME.json. The week-old copy isn't, nor is a file Export
         * saved, which is named for its day.
         */
        internal fun isSharedFile(name: String): Boolean = name.startsWith("rex-settings") && name.endsWith(".json") &&
            !name.startsWith("rex-settings-previous") && !exported.matches(name)

        internal const val KEY_FOLDER = "weeklyCopyFolder"
        internal const val KEY_FOLDER_NAME = "weeklyCopyFolderName"
        internal const val KEY_LAST = "weeklyCopyLast"
        internal const val KEY_FAILED = "weeklyCopyFailed"
        internal const val KEY_SHARING = "sharing"
        internal const val KEY_SHARED_LAST = "sharedLast"
        internal const val KEY_SHARED_TAKEN = "sharedTaken"
        internal const val KEY_SHARED_TROUBLE = "sharedTrouble"
        /** The files as they were when last read, and what was shared here then. */
        internal const val KEY_SEEN = "sharedSeen"
        internal const val KEY_PRINT = "sharedPrint"
        /** "1" when a file holds something for a blog or post this device doesn't have yet. */
        internal const val KEY_WAITING = "sharedWaiting"
        internal const val KEY_DAMAGED = "sharedDamaged"

        private val OF_THE_COPY = listOf(KEY_FOLDER, KEY_FOLDER_NAME, KEY_LAST, KEY_FAILED)
        private val OF_ITS_FOLDER = listOf(KEY_SHARED_LAST, KEY_SHARED_TAKEN, KEY_SHARED_TROUBLE, KEY_SEEN, KEY_PRINT, KEY_WAITING, KEY_DAMAGED)
    }
}
