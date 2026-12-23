package io.github.reosam.rex.android

import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.reosam.rex.data.RuleKind
import io.github.reosam.rex.data.WeeklyCopy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/** The weekly copy on Android (M8 Part 2): the week's plan, the worker, and a folder from Android's picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = RexApplication::class)
class WeeklyCopyAndroidTest {
    private val app: RexApplication get() = ApplicationProvider.getApplicationContext()
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "Rex")
    private val folder get() = File(app.cacheDir, "lent/Rex")

    @Before
    fun startWorkManager() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    @Before
    fun lendAFolder() {
        folder.mkdirs()
        Robolectric.buildContentProvider(FolderProvider::class.java).create(ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
    }

    private fun planned(): List<WorkInfo> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWork(CopyScheduler.WEEKLY).get(20, TimeUnit.SECONDS)
            .filterNot { it.state.isFinished }

    @Test
    fun itIsPlannedOnceAWeekWhenThePhoneIsIdleAndUnplannedWhenSwitchedOff() {
        CopyScheduler.start(app)
        val work = planned().single()
        val week = TimeUnit.DAYS.toMillis(7)
        assertEquals(week, work.periodicityInfo?.repeatIntervalMillis)
        assertEquals("the first is written as the switch goes on", week, work.initialDelayMillis)
        assertTrue(work.constraints.requiresDeviceIdle())
        // Starting Rex again leaves the plan as it is
        CopyScheduler.keep(app)
        assertEquals(work.id, planned().single().id)
        CopyScheduler.stop(app)
        assertTrue(planned().isEmpty())
    }

    @Test
    fun theWorkerWritesTheCopyAndKeepsTheOneBefore() = runBlocking {
        app.rex.startOnThisPhone()
        assertTrue(app.rex.weeklyCopy.start(tree.toString(), DocumentCopyFolder(app, tree).name))
        assertEquals("Rex", app.rex.weeklyCopy.state.value?.folderName)
        val copy = File(folder, WeeklyCopy.FILE_NAME)
        val first = copy.readText()
        assertTrue(app.rex.previewSettings(first).toSubscribe.isEmpty())

        assertEquals(Result.success(), worker())
        assertEquals(first, File(folder, WeeklyCopy.PREVIOUS_NAME).readText())
        assertEquals(setOf(WeeklyCopy.FILE_NAME, WeeklyCopy.PREVIOUS_NAME), folder.list()!!.toSet())
    }

    @Test
    fun aShorterFileLeavesNothingOfTheLongerOne() {
        val lent = DocumentCopyFolder(app, tree)
        assertNull(lent.read("x.json"))
        lent.write("x.json", "a longer text")
        lent.write("x.json", "short")
        assertEquals("short", lent.read("x.json"))
        val listed = lent.list().single()
        assertEquals("x.json" to 5L, listed.name to listed.size)
        assertEquals(File(folder, "x.json").lastModified(), listed.modified)
    }

    @Test
    fun aDeletedFolderFailsAndIsNotAskedForForever() = runBlocking {
        app.rex.startOnThisPhone()
        app.rex.weeklyCopy.start(tree.toString(), "Rex")
        folder.deleteRecursively()
        assertEquals(Result.retry(), worker())
        assertTrue(app.rex.weeklyCopy.state.value!!.failed)
        assertEquals(Result.failure(), worker(attempt = 2))
        assertFalse(folder.exists())
        // Switched off, there's nothing to do
        app.rex.weeklyCopy.stop()
        assertEquals(Result.success(), worker())
    }

    @Test
    fun aRuleFromAnotherDeviceArrivesThroughAFolderFromThePicker() = runBlocking {
        app.rex.startOnThisPhone()
        assertTrue(app.rex.weeklyCopy.start(tree.toString(), "Rex"))
        app.rex.startSharing()
        app.rex.repo.addRule(null, RuleKind.Under, "50")
        app.rex.shareSettings()
        val file = File(folder, WeeklyCopy.FILE_NAME)
        val mine = app.rex.repo.deviceId
        val text = file.readText()
        assertTrue("\"value\": \"50\"" in text)
        // As a sync tool would leave it: written by another device, which made the limit 80 words
        val later = System.currentTimeMillis() + 60_000
        file.writeText(text.replace("\"device\": \"$mine\"", "\"device\": \"other\"")
            .replace(Regex("\"value\": \"50\",(\\s*)\"createdAt\": \\d+,(\\s*)\"fromSuggestion\": false,(\\s*)\"at\": \\d+,(\\s*)\"by\": \"$mine\""),
                "\"value\": \"80\", \"at\": $later, \"by\": \"other\""))
        assertTrue("\"value\": \"80\"" in file.readText())
        app.rex.shareSettings()
        assertEquals(setOf("80", "50"), app.rex.repo.rules().map { it.value }.toSet())
        assertNull(app.rex.weeklyCopy.state.value?.sharing?.trouble)
        assertTrue(app.rex.weeklyCopy.state.value?.sharing?.taken != null)
    }

    private suspend fun worker(attempt: Int = 0) =
        TestListenableWorkerBuilder<CopyWorker>(app).setRunAttemptCount(attempt).build().doWork()

    private companion object {
        const val AUTHORITY = "io.github.reosam.rex.test.documents"
    }
}

/** An app that lends the folders under the cache's "lent", as Android's own Files app lends the phone's. */
class FolderProvider : DocumentsProvider() {
    private val root get() = File(context!!.cacheDir, "lent")

    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf())
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith("$parentDocumentId/")

    // Only what was asked for, in that order, as a real provider answers
    private fun rows(files: List<File>, projection: Array<out String>?): Cursor {
        val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        return MatrixCursor(columns).apply {
            for (file in files) addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID -> file.relativeTo(root).path
                    Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                    Document.COLUMN_SIZE -> file.length()
                    else -> file.name
                }
            })
        }
    }

    // DocumentsProvider answers a query with no cursor at all when the file isn't there
    private fun file(id: String) = File(root, id).also { if (!it.exists()) throw java.io.FileNotFoundException(id) }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        return rows(listOf(file(documentId)), projection)
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        rows(file(parentDocumentId).listFiles()!!.toList(), projection)

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val file = File(file(parentDocumentId), displayName)
        check(file.createNewFile())
        return file.relativeTo(root).path
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
}
