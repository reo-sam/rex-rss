package io.github.reosam.rex.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import io.github.reosam.rex.App
import io.github.reosam.rex.android.listen.AndroidListenControls
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.ui.FileKind
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.WeeklyCopyControls

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val listenControls by lazy { AndroidListenControls(this) }

    // Saving and opening settings files through Android's own file picker, which reaches Drive,
    // OneDrive or Dropbox when their apps are installed. Registered here, before the activity starts.
    private var saveText: String? = null
    private var saveDone: ((Boolean) -> Unit)? = null
    private var openDone: ((String?) -> Unit)? = null

    private fun written(uri: Uri?) {
        val text = saveText
        val ok = uri != null && text != null && runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
        }.isSuccess
        saveDone?.invoke(ok)
        saveText = null; saveDone = null
    }

    // One per file type, so the file keeps its .json or .opml ending
    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument(FileKind.Settings.mimeType)) { written(it) }
    private val createOpml = registerForActivityResult(ActivityResultContracts.CreateDocument(FileKind.Opml.mimeType)) { written(it) }

    private val openFileResult = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val text = uri?.let { u ->
            runCatching { contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() } }.getOrNull()
        }
        openDone?.invoke(text)
        openDone = null
    }

    // The weekly copy's folder. Handled here and not by the screen that asked, which may be gone by then:
    // Android can close Rex's activity behind the picker and make it again
    private val copyFolderResult = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            DocumentCopyFolder.keepOnly(this, tree)
            CopyScheduler.start(applicationContext)
            val rex = applicationContext.rex
            lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) { DocumentCopyFolder(applicationContext, tree).name }
                rex.weeklyCopy.start(tree.toString(), name)
                rex.shareSettings()
            }
        }
    }

    private val copies = object : WeeklyCopyControls {
        override fun start() {
            // The picker opens in Documents: Android doesn't lend apps the whole storage, or Downloads itself
            val documents = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
            try {
                copyFolderResult.launch(documents)
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun stop() = stopCopies { applicationContext.rex.weeklyCopy.stop() }

        override fun startSharing() {
            (application as RexApplication).background.launch { applicationContext.rex.startSharing() }
        }

        override fun stopSharing() = applicationContext.rex.weeklyCopy.stopSharing()
    }

    private fun stopCopies(forget: () -> Unit = {}) {
        CopyScheduler.stop(applicationContext)
        forget()
        DocumentCopyFolder.keepOnly(this, null)
    }

    private val platform = object : RexPlatform {
        override fun openUrl(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun share(title: String, url: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TITLE, title)
            }
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun licenceText(path: String): String? =
            runCatching { assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

        override fun shareText(subject: String, text: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TITLE, subject)
            }
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override val isDebugBuild: Boolean get() = (application as RexApplication).isDebuggable

        override fun onSignedIn() = SyncScheduler.schedulePeriodic(applicationContext)
        override fun onSignedOut() {
            SyncScheduler.cancelAll(applicationContext)
            stopCopies()
        }
        override fun pushStatusSoon() = SyncScheduler.pushSoon(applicationContext)
        override fun fetchingRulesChanged() = SyncScheduler.schedulePeriodic(applicationContext)

        override val canUseFiles: Boolean get() = true
        override val weeklyCopy: WeeklyCopyControls get() = copies
        override val takesSharedPages: Boolean get() = true

        // A getter, not a value: this object is built with the activity, before Android attaches its
        // context, and AndroidListenControls asks for the application context as it's made.
        override val listen: ListenControls get() = listenControls

        override fun saveFile(fileName: String, text: String, kind: FileKind, done: (Boolean) -> Unit) {
            saveText = text; saveDone = done
            (if (kind == FileKind.Opml) createOpml else createFile).launch(fileName)
        }

        override fun openFile(kind: FileKind, done: (String?) -> Unit) {
            openDone = done
            // Some file apps label JSON and OPML as plain text, XML or unknown, so those are offered too
            openFileResult.launch(when (kind) {
                FileKind.Settings -> arrayOf("application/json", "text/plain", "application/octet-stream")
                FileKind.Opml -> arrayOf("text/x-opml", "application/xml", "text/xml", "text/plain", "application/octet-stream")
            })
        }
    }

    override fun onStart() {
        super.onStart()
        // Opening the app takes in what other devices share, and syncs when the last sync is over 15 minutes old
        val rex = applicationContext.rex
        lifecycleScope.launch { rex.syncIfStale() }
    }

    override fun onStop() {
        super.onStop()
        // Changed here just now: into the shared file before Android sets Rex aside
        val app = application as RexApplication
        app.background.launch { app.rex.weeklyCopy.share() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val rex = applicationContext.rex
        setContent {
            // The theme sets the bar icons, light or dark, to suit its own background
            App(rex, platform)
        }
    }
}
