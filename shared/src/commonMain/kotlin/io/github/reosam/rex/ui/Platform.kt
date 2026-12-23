package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/** What differs between the Android and desktop apps. */
interface RexPlatform {
    /** Opens a link in the system browser. */
    fun openUrl(url: String)

    /**
     * Shares a post: the phone's share sheet with its title and link, which on Android also offers the browser.
     * Not asked where there is a [copyLink].
     */
    fun share(title: String, url: String) = openUrl(url)

    /**
     * Where there is no share sheet (the desktop), Share copies the post's link with this: true once it is on the
     * clipboard. Null where [share] is used.
     */
    val copyLink: ((url: String) -> Boolean)? get() = null

    /** Shares plain text (a crash report): the Android share sheet. Not offered where there is none. */
    fun shareText(subject: String, text: String) {}

    /** True in debug builds, which show "Crash now" under Settings → Crash reports. */
    val isDebugBuild: Boolean get() = false

    /** A bundled licence file (e.g. "fonts/Literata-OFL.txt"), or null where the app has none. */
    fun licenceText(path: String): String? = null

    /** Called after sign-in succeeds and after sign-out, to start or stop background sync. */
    fun onSignedIn() {}
    fun onSignedOut() {}

    /** Asks for queued read status to be sent soon, retrying until online. */
    fun pushStatusSoon() {}

    /** Phone-only mode's "Fetch on mobile data" changed: the background schedule follows it. */
    fun fetchingRulesChanged() {}

    /** What the user calls this device in "Start on this phone" and the like: "phone", or "computer" on the desktop. */
    val deviceName: String get() = "phone"

    /** False where there's no mobile data to save (the desktop), which hides "Fetch on mobile data". */
    val hasMobileData: Boolean get() = true

    /** How to fetch now from Home: pull down on a phone; the desktop points to Settings' Sync now. */
    val refreshHint: String get() = "pull down"

    /** How a post's menu opens: a long press on a phone, a right click on the desktop. */
    val postMenuHint: String get() = "long-press"

    /** Whether other apps can share a page to Rex (Android's share sheet), which Add a blog then mentions. */
    val takesSharedPages: Boolean get() = false

    /** Whether [saveFile] and [openFile] work here; Settings hides export and import where they don't. */
    val canUseFiles: Boolean get() = false

    /** Asks where to save [text], offering [fileName]; [done] gets true once it is written. */
    fun saveFile(fileName: String, text: String, kind: FileKind = FileKind.Settings, done: (Boolean) -> Unit) = done(false)

    /** Settings → "Keep a weekly copy"; null, and hidden, where Rex can't. */
    val weeklyCopy: WeeklyCopyControls? get() = null

    /** Listening (M7): reading posts aloud with the phone's voices. Null where there's none (the desktop). */
    val listen: io.github.reosam.rex.listen.ListenControls? get() = null

    /** Asks for a file to open; [done] gets its text, or null if none was chosen or it couldn't be read. */
    fun openFile(kind: FileKind = FileKind.Settings, done: (String?) -> Unit) = done(null)
}

/** Switches the weekly copy of the settings on and off; how it stands is [io.github.reosam.rex.data.WeeklyCopy.state]. */
interface WeeklyCopyControls {
    /** False on iPhone, where the copy goes to Rex's own folder in the Files app. */
    val choosesFolder: Boolean get() = true

    /** Where the copy would go, said while it is off. */
    val where: String get() = "a folder you choose"

    /** Asks for the folder and starts there; nothing changes if none is chosen. Also chooses another later. */
    fun start()

    fun stop()

    /** "Share levels and rules through this folder", offered while the copy is on. On iPhone it asks for a folder first. */
    fun startSharing()

    fun stopSharing()

    /** Said under that switch: how other devices reach the folder. */
    val sharedThrough: String get() = "It needs a folder that a sync tool of yours, such as Syncthing, keeps in step between them; Rex moves no file itself."
}

/** What a saved or opened file holds, for the file picker's type and title. */
enum class FileKind(val mimeType: String, val extension: String, val what: String) {
    Settings("application/json", "json", "Rex settings"),
    Opml("text/x-opml", "opml", "subscriptions"),
}

/** Back gesture or button. No-op where the platform has none. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)
