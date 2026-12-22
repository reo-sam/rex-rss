package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/** What differs between the Android and desktop apps. */
interface RexPlatform {
    /** Opens a link in the system browser. */
    fun openUrl(url: String)

    /**
     * Shares a post: on Android the system share sheet with its title and link, which also offers the
     * browser. Elsewhere it opens the link.
     */
    fun share(title: String, url: String) = openUrl(url)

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

    /** False where the reader can't show posts yet (the desktop), which hides the Full article button. */
    val showsPostsInApp: Boolean get() = true

    /** Whether Settings offers "Add a blog" with Miniflux too, not only in phone-only mode: Android, since M8. */
    val canAddToServer: Boolean get() = false

    /** Whether other apps can share a page to Rex (Android's share sheet), which Add a blog then mentions. */
    val takesSharedPages: Boolean get() = false

    /** Whether [saveFile] and [openFile] work here; Settings hides export and import where they don't. */
    val canUseFiles: Boolean get() = false

    /** Asks where to save [text], offering [fileName]; [done] gets true once it is written. */
    fun saveFile(fileName: String, text: String, kind: FileKind = FileKind.Settings, done: (Boolean) -> Unit) = done(false)

    /** Listening (M7): reading posts aloud with the phone's voices. Null where there's none (the desktop). */
    val listen: io.github.reosam.rex.listen.ListenControls? get() = null

    /** Asks for a file to open; [done] gets its text, or null if none was chosen or it couldn't be read. */
    fun openFile(kind: FileKind = FileKind.Settings, done: (String?) -> Unit) = done(null)
}

/** What a saved or opened file holds, for the file picker's type and title. */
enum class FileKind(val mimeType: String, val extension: String, val what: String) {
    Settings("application/json", "json", "Rex settings"),
    Opml("text/x-opml", "opml", "subscriptions"),
}

/** Back gesture or button. No-op where the platform has none. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)
