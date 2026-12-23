package io.github.reosam.rex.ios

import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ChosenFolder
import io.github.reosam.rex.ui.FileKind
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.WeeklyCopyControls
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.UniformTypeIdentifiers.UTTypeXML
import platform.darwin.NSObject
import kotlin.experimental.ExperimentalNativeApi

/**
 * What the shared app needs from iPhone: Safari for links, the share sheet, the Files app's picker for
 * settings and OPML files, and the licence texts bundled with the app. [host] is the screen that shows
 * the share sheet and picker. Background fetching is BackgroundRefresh's, which follows sign-in by itself.
 */
internal class IosPlatform(
    private val rex: RexApp,
    private val background: CoroutineScope,
    private val host: () -> UIViewController,
) : RexPlatform {
    override fun openUrl(url: String) {
        val link = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(link, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    override fun share(title: String, url: String) {
        val link = NSURL.URLWithString(url) ?: return
        present(UIActivityViewController(activityItems = listOf(link), applicationActivities = null))
    }

    override fun shareText(subject: String, text: String) =
        present(UIActivityViewController(activityItems = listOf(text), applicationActivities = null))

    @OptIn(ExperimentalNativeApi::class)
    override val isDebugBuild: Boolean get() = Platform.isDebugBinary

    @OptIn(ExperimentalForeignApi::class)
    override fun licenceText(path: String): String? {
        val dir = NSBundle.mainBundle.resourcePath ?: return null
        return NSString.stringWithContentsOfFile("$dir/$path", NSUTF8StringEncoding, null)
    }

    /** Sends read status now, finishing even if Rex is left at once; what can't be sent waits for the next sync. */
    override fun pushStatusSoon() {
        background.launchFinishingInBackground("Send read status") { runCatching { rex.pushOutbox() } }
    }

    /** Listening (M7 Part 4); a post that starts playing is marked read, which is sent as when one is opened. */
    override val listen: IosListening = IosListening(rex, onStarted = ::pushStatusSoon)

    override val deviceName: String get() = "iPhone"
    override val refreshHint: String get() = "pull down"
    override val postMenuHint: String get() = "long-press"

    override val canUseFiles: Boolean get() = true

    /**
     * The weekly copy goes to Rex's own folder in the Files app, with nothing to ask. No other device reaches that
     * one, so sharing asks for a folder, and the copy goes there from then on.
     */
    override val weeklyCopy = object : WeeklyCopyControls {
        private val folder get() = rex.weeklyCopy.state.value?.folder
        override val choosesFolder: Boolean get() = folder?.let(ChosenFolder::isAt) ?: false
        override val where: String get() = "the Files app, under On My ${UIDevice.currentDevice.model} → Rex"

        override fun start() {
            // Asked again, after sharing's folder failed
            if (choosesFolder) return chooseFolder(share = rex.weeklyCopy.state.value?.sharing != null)
            val name = where
            background.launchFinishingInBackground("Weekly copy") { rex.weeklyCopy.start(FILES_APP, name) }
        }

        override fun stop() = rex.weeklyCopy.stop()

        override fun startSharing() {
            // Off and on again: the folder is still there
            if (choosesFolder) background.launchFinishingInBackground("Share settings") { rex.startSharing() }
            else chooseFolder(share = true)
        }

        override fun stopSharing() = rex.weeklyCopy.stopSharing()

        override val sharedThrough: String get() = "Rex asks for a folder that they reach too, such as one in iCloud Drive, " +
            "and the weekly copy then goes there; Rex moves no file itself."
    }

    /** Asks for the folder to share through, or only to keep the copy in; nothing changes if none is chosen. */
    private fun chooseFolder(share: Boolean) {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder), asCopy = false)
        picking = PickerDelegate(
            picked = { urls ->
                picking = null
                val folder = urls.firstOrNull()
                val address = folder?.let(ChosenFolder::keep)
                if (address != null) {
                    background.launchFinishingInBackground("Share settings") {
                        rex.weeklyCopy.start(address, folder.lastPathComponent.orEmpty(), share)
                        rex.shareSettings()
                    }
                }
            },
            cancelled = { picking = null },
        )
        picker.delegate = picking
        picker.allowsMultipleSelection = false
        present(picker)
    }

    /** Keeps the picker's delegate alive while it's open: the picker holds it only weakly. */
    private var picking: PickerDelegate? = null

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    override fun saveFile(fileName: String, text: String, kind: FileKind, done: (Boolean) -> Unit) {
        // Written to a temporary file first, which the picker copies where the user chooses
        val safeName = fileName.replace('/', '-').ifBlank { "rex.${kind.extension}" }
        val path = NSTemporaryDirectory().trimEnd('/') + "/" + safeName
        val written = NSString.create(string = text).writeToFile(path, atomically = true,
            encoding = NSUTF8StringEncoding, error = null)
        if (!written) return done(false)
        val finish = { ok: Boolean ->
            picking = null
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            done(ok)
        }
        val picker = UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(path)), asCopy = true)
        picking = PickerDelegate(picked = { finish(it.isNotEmpty()) }, cancelled = { finish(false) })
        picker.delegate = picking
        present(picker)
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun openFile(kind: FileKind, done: (String?) -> Unit) {
        // Files apps label JSON and OPML loosely, so any file can be picked; reading it decides
        val types = listOfNotNull(
            if (kind == FileKind.Settings) UTTypeJSON else UTType.typeWithFilenameExtension(kind.extension),
            UTTypeXML, UTTypePlainText, UTTypeData,
        )
        val finish = { text: String? -> picking = null; done(text) }
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        picking = PickerDelegate(
            picked = { urls ->
                val path = urls.firstOrNull()?.path
                finish(path?.let { NSString.stringWithContentsOfFile(it, NSUTF8StringEncoding, null) })
            },
            cancelled = { finish(null) },
        )
        picker.delegate = picking
        picker.allowsMultipleSelection = false
        present(picker)
    }

    /** Shows [screen] over whatever is showing now. */
    private fun present(screen: UIViewController) {
        var top = host()
        while (true) top = top.presentedViewController ?: break
        // iPad shows share sheets as popovers, which need an anchor; iPhone ignores it
        screen.popoverPresentationController?.sourceView = top.view
        top.presentViewController(screen, animated = true, completion = null)
    }
}

/** What stands for Rex's folder in the Files app where a chosen folder's address is kept (see FilesAppFolder). */
internal const val FILES_APP = "files-app"

private class PickerDelegate(
    private val picked: (List<NSURL>) -> Unit,
    private val cancelled: () -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        picked(didPickDocumentsAtURLs.filterIsInstance<NSURL>())

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = cancelled()
}
