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
}

/** Back gesture or button. No-op where the platform has none. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)
